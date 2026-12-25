package com.webmini.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

internal data class ModelOption(val name: String, val subtitle: String = "", val locked: Boolean = false)

internal data class ThinkingOption(val name: String, val subtitle: String = "")

internal data class ModeCatalog(
    val currentModel: String = "",
    val currentThinking: String = "",
    val hasThinkingMenu: Boolean = false,
    val models: List<ModelOption> = emptyList(),
    val thinkingLevels: List<ThinkingOption> = emptyList(),
)

internal data class ModelCatalog(
    val hasTaskMode: Boolean = false,
    val currentMode: String = MODE_CHAT,
    val chatTabLabel: String = "对话",
    val taskTabLabel: String = "任务",
    val chat: ModeCatalog = ModeCatalog(),
    val task: ModeCatalog = ModeCatalog(),
    val updatedAtMs: Long = 0L,
) {
    companion object {
        const val MODE_CHAT = "chat"
        const val MODE_TASK = "task"
    }

    fun forMode(mode: String): ModeCatalog = if (mode == MODE_TASK) task else chat
}

/**
 * Safely persists and broadcasts the live Gemini dual-mode (Chat / Task) model &
 * thinking-level catalogs synced from the user's actual Gemini web DOM (zero hardcoding).
 */
internal object ModelCatalogStore {

    private const val MAX_JSON_CHARS = 12_288
    private const val MAX_NAME_CHARS = 32
    private const val MAX_TAB_LABEL_CHARS = 12
    private const val MAX_SUBTITLE_CHARS = 48
    private const val MAX_MODELS = 12
    private const val MAX_THINKING_LEVELS = 8

    private val controlCharsRegex = Regex("""[\r\n\t\u0000-\u001F]""")
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(ModelCatalog) -> Unit>()
    private val storeLock = Any()

    @Volatile
    private var cached: ModelCatalog? = null

    fun sanitizeName(raw: String?): String = raw.orEmpty()
        .replace(controlCharsRegex, "")
        .trim()
        .take(MAX_NAME_CHARS)

    fun sanitizeTabLabel(raw: String?, fallback: String): String = raw.orEmpty()
        .replace(controlCharsRegex, "")
        .trim()
        .take(MAX_TAB_LABEL_CHARS)
        .ifEmpty { fallback }

    fun sanitizeSubtitle(raw: String?): String = raw.orEmpty()
        .replace(controlCharsRegex, " ")
        .trim()
        .replace(Regex("""\s{2,}"""), " ")
        .take(MAX_SUBTITLE_CHARS)

    fun sanitizeMode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        ModelCatalog.MODE_CHAT -> ModelCatalog.MODE_CHAT
        ModelCatalog.MODE_TASK -> ModelCatalog.MODE_TASK
        else -> ""
    }

    fun addListener(listener: (ModelCatalog) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (ModelCatalog) -> Unit) {
        listeners.remove(listener)
    }

    fun load(context: Context): ModelCatalog {
        cached?.let { return it }
        synchronized(storeLock) {
            cached?.let { return it }
            val appCtx = context.applicationContext
            val raw = appCtx.appPrefs.getString(PREF_MODEL_CATALOG_JSON, null)
            val parsed = if (raw.isNullOrBlank() || raw.length > MAX_JSON_CHARS) {
                ModelCatalog()
            } else {
                parsePersistedJson(raw)
            }
            cached = parsed
            return parsed
        }
    }

    /**
     * Merges a single-mode incremental report OR a full dual-mode probe report (`chatCatalog` +
     * `taskCatalog`) into the persisted catalog without wiping previously discovered buckets.
     */
    fun mergeFromJsJson(
        context: Context,
        rawJson: String?,
        allowUpdateCurrentMode: Boolean = true,
    ): ModelCatalog? {
        if (rawJson.isNullOrBlank() || rawJson.length > MAX_JSON_CHARS) return null
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val appCtx = context.applicationContext
        val isOffscreenProbe = obj.optString("source", "").equals("offscreen_probe", ignoreCase = true)
        val updatedToNotify: ModelCatalog? = synchronized(storeLock) {
            val old = load(appCtx)

            val hasExplicitTaskFlag = obj.has("hasTaskMode") && !obj.isNull("hasTaskMode")
            val finalHasTask = if (hasExplicitTaskFlag) {
                obj.optBoolean("hasTaskMode", false)
            } else {
                old.hasTaskMode
            }

            val reportedMode = sanitizeMode(obj.optString("mode", ""))
            val finalMode = when {
                !finalHasTask -> ModelCatalog.MODE_CHAT
                allowUpdateCurrentMode && reportedMode.isNotEmpty() -> reportedMode
                else -> old.currentMode
            }

            val finalChatLabel = sanitizeTabLabel(obj.optString("chatTabLabel", ""), old.chatTabLabel)
            val finalTaskLabel = sanitizeTabLabel(obj.optString("taskTabLabel", ""), old.taskTabLabel)

            val chatObj = obj.optJSONObject("chatCatalog")
            val taskObj = obj.optJSONObject("taskCatalog")

            var finalChat = old.chat
            var finalTask = old.task

            if (chatObj != null) {
                finalChat = mergeModeBucket(finalChat, chatObj, isOffscreenProbe)
            }
            if (taskObj != null) {
                finalTask = mergeModeBucket(finalTask, taskObj, isOffscreenProbe)
            }
            // Single-mode top-level report (e.g. passive sync or single-mode probe)
            if (chatObj == null && taskObj == null) {
                val targetMode = if (!finalHasTask) ModelCatalog.MODE_CHAT else reportedMode.ifEmpty { old.currentMode }
                if (targetMode == ModelCatalog.MODE_TASK) {
                    finalTask = mergeModeBucket(finalTask, obj, isOffscreenProbe)
                } else {
                    finalChat = mergeModeBucket(finalChat, obj, isOffscreenProbe)
                }
            }

            val updated = ModelCatalog(
                hasTaskMode = finalHasTask,
                currentMode = finalMode,
                chatTabLabel = finalChatLabel,
                taskTabLabel = finalTaskLabel,
                chat = finalChat,
                task = finalTask,
                updatedAtMs = System.currentTimeMillis(),
            )
            if (isSameContent(old, updated)) {
                return@synchronized null
            }
            persistLocked(appCtx, updated)
            updated
        }
        if (updatedToNotify != null) {
            notifyListeners(updatedToNotify)
            return updatedToNotify
        }
        return load(appCtx)
    }

    /** Updates cached current selections immediately after a confirmed switch. */
    fun updateSelectedLocally(context: Context, mode: String, model: String, thinking: String) {
        val appCtx = context.applicationContext
        val updatedToNotify: ModelCatalog? = synchronized(storeLock) {
            val old = load(appCtx)
            val cleanMode = if (!old.hasTaskMode) {
                ModelCatalog.MODE_CHAT
            } else {
                sanitizeMode(mode).ifEmpty { old.currentMode }
            }
            val cleanModel = sanitizeName(model)
            val cleanThinking = sanitizeName(thinking)
            val oldBucket = old.forMode(cleanMode)
            val newBucket = oldBucket.copy(
                currentModel = cleanModel.ifEmpty { oldBucket.currentModel },
                currentThinking = when {
                    cleanThinking.isNotEmpty() -> cleanThinking
                    !oldBucket.hasThinkingMenu -> ""
                    else -> oldBucket.currentThinking
                },
            )
            val updated = if (cleanMode == ModelCatalog.MODE_TASK) {
                old.copy(currentMode = cleanMode, task = newBucket, updatedAtMs = System.currentTimeMillis())
            } else {
                old.copy(currentMode = cleanMode, chat = newBucket, updatedAtMs = System.currentTimeMillis())
            }
            if (isSameContent(old, updated)) return@synchronized null
            persistLocked(appCtx, updated)
            updated
        }
        if (updatedToNotify != null) {
            notifyListeners(updatedToNotify)
        }
    }

    private fun mergeModeBucket(old: ModeCatalog, obj: JSONObject, isOffscreenProbe: Boolean): ModeCatalog {
        val newModel = sanitizeName(obj.optString("currentModel", ""))
        val finalModel = newModel.ifEmpty { old.currentModel }

        val newModels = parseModelOptions(obj.optJSONArray("models"))
        val finalModels = when {
            newModels.isEmpty() -> old.models
            isOffscreenProbe && newModels.size < old.models.size -> {
                // Guard against early offscreen probes missing late-hydrated locked tiers (e.g. Carbon):
                // if all newly probed models exist in old unlocked models and old had locked tiers, preserve those locked tiers.
                val newNamesLower = newModels.map { it.name.lowercase() }.toSet()
                val oldLockedMissing = old.models.filter { it.locked && it.name.lowercase() !in newNamesLower }
                val oldNamesLower = old.models.map { it.name.lowercase() }.toSet()
                if (oldLockedMissing.isNotEmpty() && newNamesLower.all { it in oldNamesLower }) {
                    (newModels + oldLockedMissing).take(MAX_MODELS)
                } else {
                    newModels
                }
            }
            else -> newModels
        }

        val newThinkingLevels = parseThinkingOptions(obj.optJSONArray("thinkingLevels"))

        val hasExplicitFlag = obj.has("hasThinkingMenu") && !obj.isNull("hasThinkingMenu")
        val finalHasThinking = if (hasExplicitFlag) {
            obj.optBoolean("hasThinkingMenu", false)
        } else {
            old.hasThinkingMenu || newThinkingLevels.isNotEmpty()
        }

        val finalThinkingLevels = when {
            newThinkingLevels.isNotEmpty() -> newThinkingLevels
            hasExplicitFlag && !finalHasThinking -> emptyList()
            else -> old.thinkingLevels
        }

        val reportedThinking = sanitizeName(obj.optString("currentThinking", ""))
        val finalThinking = when {
            hasExplicitFlag && !finalHasThinking -> ""
            reportedThinking.isNotEmpty() -> reportedThinking
            else -> old.currentThinking
        }

        return ModeCatalog(
            currentModel = finalModel,
            currentThinking = finalThinking,
            hasThinkingMenu = finalHasThinking,
            models = finalModels,
            thinkingLevels = finalThinkingLevels,
        )
    }

    private fun isSameContent(a: ModelCatalog, b: ModelCatalog): Boolean =
        a.hasTaskMode == b.hasTaskMode &&
            a.currentMode == b.currentMode &&
            a.chatTabLabel == b.chatTabLabel &&
            a.taskTabLabel == b.taskTabLabel &&
            a.chat == b.chat &&
            a.task == b.task

    private fun stripSubtitles(catalog: ModelCatalog): ModelCatalog = catalog.copy(
        chat = catalog.chat.copy(
            models = catalog.chat.models.map { it.copy(subtitle = "") },
            thinkingLevels = catalog.chat.thinkingLevels.map { it.copy(subtitle = "") },
        ),
        task = catalog.task.copy(
            models = catalog.task.models.map { it.copy(subtitle = "") },
            thinkingLevels = catalog.task.thinkingLevels.map { it.copy(subtitle = "") },
        ),
    )

    private fun persistLocked(appCtx: Context, catalog: ModelCatalog) {
        cached = catalog
        var json = toJsonString(catalog)
        if (json.length > MAX_JSON_CHARS) {
            android.util.Log.w(SiteConfig.LOG_TAG, "ModelCatalog JSON exceeded $MAX_JSON_CHARS chars (${json.length}); compacting subtitles")
            json = toJsonString(stripSubtitles(catalog))
        }
        if (json.length <= MAX_JSON_CHARS) {
            appCtx.appPrefs.edit().putString(PREF_MODEL_CATALOG_JSON, json).apply()
        } else {
            android.util.Log.w(SiteConfig.LOG_TAG, "ModelCatalog JSON still too large (${json.length}); skipped disk write")
        }
        android.util.Log.i(
            SiteConfig.LOG_TAG,
            "ModelCatalog synced: hasTask=${catalog.hasTaskMode}, mode=${catalog.currentMode}, " +
                "chat=${catalog.chat.currentModel}/${catalog.chat.currentThinking}" +
                "(m=${catalog.chat.models.size},l=${catalog.chat.models.count { it.locked }},t=${catalog.chat.thinkingLevels.size}), " +
                "task=${catalog.task.currentModel}" +
                "(m=${catalog.task.models.size},l=${catalog.task.models.count { it.locked }},t=${catalog.task.thinkingLevels.size})",
        )
    }

    private fun notifyListeners(catalog: ModelCatalog) {
        if (listeners.isEmpty()) return
        val notifyRunnable = Runnable {
            for (listener in listeners) {
                runCatching { listener(catalog) }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyRunnable.run()
        } else {
            mainHandler.post(notifyRunnable)
        }
    }

    private fun parsePersistedJson(raw: String): ModelCatalog = runCatching {
        val obj = JSONObject(raw)
        val chatObj = obj.optJSONObject("chat")
        val taskObj = obj.optJSONObject("task")
        val chat = if (chatObj != null) {
            parseModeBucket(chatObj)
        } else {
            // Backward-compatible migration from single-mode v6.2 draft cache
            parseModeBucket(obj)
        }
        val task = if (taskObj != null) parseModeBucket(taskObj) else ModeCatalog()
        ModelCatalog(
            hasTaskMode = obj.optBoolean("hasTaskMode", task.models.isNotEmpty()),
            currentMode = sanitizeMode(obj.optString("currentMode", "")).ifEmpty { ModelCatalog.MODE_CHAT },
            chatTabLabel = sanitizeTabLabel(obj.optString("chatTabLabel", ""), "对话"),
            taskTabLabel = sanitizeTabLabel(obj.optString("taskTabLabel", ""), "任务"),
            chat = chat,
            task = task,
            updatedAtMs = obj.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
        )
    }.getOrDefault(ModelCatalog())

    private fun parseModeBucket(obj: JSONObject): ModeCatalog {
        val models = parseModelOptions(obj.optJSONArray("models"))
        val thinkingLevels = parseThinkingOptions(obj.optJSONArray("thinkingLevels"))
        return ModeCatalog(
            currentModel = sanitizeName(obj.optString("currentModel", "")),
            currentThinking = sanitizeName(obj.optString("currentThinking", "")),
            hasThinkingMenu = obj.optBoolean("hasThinkingMenu", thinkingLevels.isNotEmpty()),
            models = models,
            thinkingLevels = thinkingLevels,
        )
    }

    private fun parseModelOptions(arr: JSONArray?): List<ModelOption> {
        if (arr == null || arr.length() == 0) return emptyList()
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<ModelOption>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_MODELS) break
            val item = arr.optJSONObject(i) ?: continue
            val name = sanitizeName(item.optString("name", ""))
            if (name.isEmpty() || !seen.add(name.lowercase())) continue
            val subtitle = sanitizeSubtitle(item.optString("subtitle", ""))
            val locked = item.optBoolean("locked", false)
            out.add(ModelOption(name = name, subtitle = subtitle, locked = locked))
        }
        return out
    }

    private fun parseThinkingOptions(arr: JSONArray?): List<ThinkingOption> {
        if (arr == null || arr.length() == 0) return emptyList()
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<ThinkingOption>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_THINKING_LEVELS) break
            val item = arr.optJSONObject(i) ?: continue
            val name = sanitizeName(item.optString("name", ""))
            if (name.isEmpty() || !seen.add(name.lowercase())) continue
            val subtitle = sanitizeSubtitle(item.optString("subtitle", ""))
            out.add(ThinkingOption(name = name, subtitle = subtitle))
        }
        return out
    }

    private fun toModeJson(bucket: ModeCatalog): JSONObject {
        val obj = JSONObject()
        obj.put("currentModel", bucket.currentModel)
        obj.put("currentThinking", bucket.currentThinking)
        obj.put("hasThinkingMenu", bucket.hasThinkingMenu)
        val modelsArr = JSONArray()
        for (m in bucket.models) {
            modelsArr.put(
                JSONObject()
                    .put("name", m.name)
                    .put("subtitle", m.subtitle)
                    .put("locked", m.locked),
            )
        }
        obj.put("models", modelsArr)
        val thinkArr = JSONArray()
        for (t in bucket.thinkingLevels) {
            thinkArr.put(JSONObject().put("name", t.name).put("subtitle", t.subtitle))
        }
        obj.put("thinkingLevels", thinkArr)
        return obj
    }

    private fun toJsonString(catalog: ModelCatalog): String {
        val obj = JSONObject()
        obj.put("hasTaskMode", catalog.hasTaskMode)
        obj.put("currentMode", catalog.currentMode)
        obj.put("chatTabLabel", catalog.chatTabLabel)
        obj.put("taskTabLabel", catalog.taskTabLabel)
        obj.put("chat", toModeJson(catalog.chat))
        obj.put("task", toModeJson(catalog.task))
        obj.put("updatedAtMs", catalog.updatedAtMs)
        return obj.toString()
    }
}

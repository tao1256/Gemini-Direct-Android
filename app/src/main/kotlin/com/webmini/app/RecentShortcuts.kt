package com.webmini.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Maintains up to [MAX_RECENT] dynamic launcher shortcuts pointing to the user's most
 * recently visited Gemini conversations (long-press the app icon to jump straight back).
 *
 * Strictly allowlists https://gemini.google.com conversation URLs before persisting or
 * publishing shortcuts.
 */
internal object RecentShortcuts {

    private const val TAG = SiteConfig.LOG_TAG
    private const val MAX_RECENT = 2
    private const val MAX_LABEL_LEN = 22
    private val CHAT_PATH_REGEX = Regex("^/(app|gem/[^/]+)/[A-Za-z0-9_-]{6,}")
    private val TITLE_SUFFIX_REGEX = Regex("\\s*[-–—|]\\s*Google\\s+Gemini\\s*$", RegexOption.IGNORE_CASE)
    private val TITLE_GOOGLE_GEMINI_REGEX = Regex("^Google\\s+Gemini\\s*$", RegexOption.IGNORE_CASE)
    private val TITLE_GEMINI_ONLY_REGEX = Regex("^Gemini\\s*$", RegexOption.IGNORE_CASE)
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastQueuedKey: String? = null

    data class RecentChat(val url: String, val title: String)

    fun isValidChatUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host ?: return false
        if (!NavigationPolicy.isSiteHost(host)) return false
        val path = uri.path.orEmpty()
        return CHAT_PATH_REGEX.containsMatchIn(path)
    }

    fun recordVisit(context: Context, rawUrl: String?, rawTitle: String?) {
        val url = normalizeUrl(rawUrl) ?: return
        val cleanTitle = sanitizeTitle(rawTitle) ?: return
        val key = "$url|$cleanTitle"
        if (key == lastQueuedKey) return
        lastQueuedKey = key

        val appCtx = context.applicationContext
        worker.execute {
            try {
                val current = load(appCtx).toMutableList()
                val existingIdx = current.indexOfFirst { it.url == url }
                if (existingIdx == 0 && current[0].title == cleanTitle) {
                    return@execute
                }
                if (existingIdx >= 0) current.removeAt(existingIdx)
                current.add(0, RecentChat(url, cleanTitle))
                while (current.size > MAX_RECENT) current.removeAt(current.lastIndex)

                save(appCtx, current)
                publish(appCtx, current)
            } catch (t: Throwable) {
                lastQueuedKey = null
                Log.w(TAG, "RecentShortcuts.recordVisit failed", t)
            }
        }
    }

    private fun normalizeUrl(rawUrl: String?): String? {
        if (!isValidChatUrl(rawUrl)) return null
        val uri = Uri.parse(rawUrl)
        val path = uri.path.orEmpty().trimEnd('/')
        return "https://${uri.host}$path"
    }

    private fun sanitizeTitle(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = raw
            .replace(TITLE_SUFFIX_REGEX, "")
            .replace(TITLE_GOOGLE_GEMINI_REGEX, "")
            .replace(TITLE_GEMINI_ONLY_REGEX, "")
            .trim()
        if (stripped.length < 2) return null
        return if (stripped.length > MAX_LABEL_LEN) stripped.take(MAX_LABEL_LEN - 1) + "…" else stripped
    }

    private fun load(context: Context): List<RecentChat> {
        val raw = context.appPrefs.getString(PREF_RECENT_CHATS, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<RecentChat>(MAX_RECENT)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val u = obj.optString("u")
            val t = obj.optString("t")
            if (isValidChatUrl(u) && t.isNotBlank()) {
                out.add(RecentChat(u, t))
            }
        }
        return out
    }

    private fun save(context: Context, list: List<RecentChat>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().put("u", item.url).put("t", item.title))
        }
        context.appPrefs.edit().putString(PREF_RECENT_CHATS, arr.toString()).apply()
    }

    private fun publish(context: Context, list: List<RecentChat>) {
        val icon = IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        val shortcuts = list.mapIndexed { idx, chat ->
            val intent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_OPEN_CHAT
                putExtra(MainActivity.EXTRA_CHAT_URL, chat.url)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            ShortcutInfoCompat.Builder(context, "recent_chat_$idx")
                .setShortLabel(chat.title)
                .setLongLabel(chat.title)
                .setIcon(icon)
                .setIntent(intent)
                .setRank(idx + 1)
                .build()
        }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }
}

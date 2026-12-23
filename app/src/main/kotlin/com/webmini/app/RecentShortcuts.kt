package com.webmini.app

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.pm.ShortcutManagerCompat
import kotlin.concurrent.thread

/**
 * Keeps launcher long-press shortcuts strictly minimal: only the two static shortcuts
 * ("发起新对话" & "Gemini 设置" defined in `res/xml/shortcuts.xml`) are shown.
 *
 * Runs immediately in [App.onCreate] on a daemon thread to remove and disable all legacy
 * dynamic/cached recent-chat shortcuts (`recent_chat_0..3`) left over from older versions.
 */
internal object RecentShortcuts {

    private const val TAG = SiteConfig.LOG_TAG
    private val CHAT_PATH_REGEX = Regex("^/(app|gem/[^/]+)/[A-Za-z0-9_-]{6,}")
    private val LEGACY_SHORTCUT_IDS = listOf("recent_chat_0", "recent_chat_1", "recent_chat_2", "recent_chat_3")

    @Volatile
    private var clearedLegacy = false

    fun isValidChatUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        val host = uri.host ?: return false
        if (!NavigationPolicy.isSiteHost(host)) return false
        val path = uri.path.orEmpty()
        return CHAT_PATH_REGEX.containsMatchIn(path)
    }

    /** Aggressively clears all dynamic, cached, and long-lived legacy recent-chat shortcuts. */
    fun clearLegacyDynamicShortcuts(context: Context) {
        if (clearedLegacy) return
        clearedLegacy = true
        val appCtx = context.applicationContext
        thread(name = "clear-legacy-shortcuts", isDaemon = true) {
            try {
                val liveIds = runCatching {
                    ShortcutManagerCompat.getDynamicShortcuts(appCtx).map { it.id }
                }.getOrDefault(emptyList())
                val allIds = (LEGACY_SHORTCUT_IDS + liveIds).distinct()
                ShortcutManagerCompat.removeAllDynamicShortcuts(appCtx)
                if (allIds.isNotEmpty()) {
                    ShortcutManagerCompat.removeDynamicShortcuts(appCtx, allIds)
                    ShortcutManagerCompat.removeLongLivedShortcuts(appCtx, allIds)
                    ShortcutManagerCompat.disableShortcuts(appCtx, allIds, null)
                }
                appCtx.appPrefs.edit().remove(PREF_RECENT_CHATS).apply()
            } catch (t: Throwable) {
                Log.w(TAG, "RecentShortcuts cleanup failed", t)
            }
        }
    }

    /** Compatibility entry point; delegates to [clearLegacyDynamicShortcuts]. */
    fun recordVisit(context: Context, rawUrl: String?, rawTitle: String?) {
        clearLegacyDynamicShortcuts(context)
    }
}

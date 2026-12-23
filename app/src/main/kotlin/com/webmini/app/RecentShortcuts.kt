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
 * Any legacy dynamic recent-chat shortcuts from older installs are cleared once on startup.
 */
internal object RecentShortcuts {

    private const val TAG = SiteConfig.LOG_TAG
    private val CHAT_PATH_REGEX = Regex("^/(app|gem/[^/]+)/[A-Za-z0-9_-]{6,}")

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

    /** Clears any legacy dynamic shortcuts once so long-press shows ONLY Settings & New Chat. */
    fun recordVisit(context: Context, rawUrl: String?, rawTitle: String?) {
        if (clearedLegacy) return
        clearedLegacy = true
        val appCtx = context.applicationContext
        thread(name = "clear-legacy-shortcuts", isDaemon = true) {
            try {
                ShortcutManagerCompat.removeAllDynamicShortcuts(appCtx)
                appCtx.appPrefs.edit().remove(PREF_RECENT_CHATS).apply()
            } catch (t: Throwable) {
                Log.w(TAG, "RecentShortcuts cleanup failed", t)
            }
        }
    }
}

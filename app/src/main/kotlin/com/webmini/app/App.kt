package com.webmini.app

import android.app.Application
import android.util.Log
import com.webmini.app.webview.CrashTracker
import com.webmini.app.webview.Hooker
import com.webmini.app.webview.WebViewUtil

/**
 * Application subclass.
 *
 * The WebView switcher MUST be initialized here, before any Activity can
 * construct a WebView. Android's WebViewFactory loads the WebView
 * implementation lazily on the first `WebView(ctx)` call. After that the
 * provider is locked in for the process and only a process kill can change it.
 *
 * Boot order:
 *  1. [WebViewUtil.init] captures the default provider, reads the user's choice
 *     and installs the ServiceManager hook if a custom provider is selected.
 *  2. [Hooker.hookPackageManager] is always installed.
 *  3. [Hooker.hookInstallContentProviders] runs when "Optimize WebView
 *     performance" is on (default ON since v4.6), so the chosen WebView gets
 *     GPU blocklist bypass and zero-copy SurfaceControl compositing.
 *  4. [CrashTracker.init] bumps the crash counter. It is reset after the first
 *     successful page load.
 *
 * The hooks never throw: each returns a Boolean result, and failures are logged
 * here without blocking startup.
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()

        // Skip reflection hooks & preloads in non-main helper processes (Android 9+ getProcessName).
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val proc = Application.getProcessName()
            if (!proc.isNullOrEmpty() && proc != packageName) return
        }

        // No-op below API 26: WebView.getCurrentWebViewPackage() does not exist there.
        runCatching { WebViewUtil.init(applicationContext) }
            .onFailure { Log.e(TAG, "WebViewUtil.init failed", it) }

        if (!Hooker.hookPackageManager(applicationContext)) {
            Log.w(TAG, "Hooker.hookPackageManager skipped (SDK=${android.os.Build.VERSION.SDK_INT})")
        }

        if (appPrefs.getBoolean(PREF_WEBVIEW_OPTIMIZE, DEFAULT_WEBVIEW_OPTIMIZE)) {
            if (!Hooker.hookInstallContentProviders(applicationContext)) {
                Log.w(TAG, "Hooker.hookInstallContentProviders skipped (SDK=${android.os.Build.VERSION.SDK_INT})")
            }
        }

        CrashTracker.init(applicationContext)
        PageScripts.preloadAsync(applicationContext)
        RecentShortcuts.clearLegacyDynamicShortcuts(applicationContext)
    }

    companion object {
        private const val TAG = SiteConfig.LOG_TAG
        const val PREFS_NAME = "webmini_prefs"
        const val PREF_WEBVIEW_OPTIMIZE = "webview_optimize"
        const val DEFAULT_WEBVIEW_OPTIMIZE = true
        const val PREF_LOADING_PROGRESS = "loading_progress"
    }
}

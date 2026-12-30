package com.webmini.app

import android.content.Context
import android.util.Log
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webmini.app.webview.WebViewUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.WeakHashMap
import kotlin.concurrent.thread

/**
 * The JavaScript the app injects into the site. The sources live in
 * assets/js so they can be edited and diffed as JavaScript instead of as
 * escaped Kotlin strings.
 */
internal object PageScripts {

    private const val TAG = SiteConfig.LOG_TAG

    /** Patches clipboard, share, blob downloads and window.open for the WebView. */
    private const val PAGE_OVERRIDES = "js/page_overrides.js"

    /** Reports to the app when the site's composer has really rendered. */
    private const val PAGE_READY_WATCHER = "js/page_ready_watcher.js"

    /** Stops the site from focusing the composer (and opening the keyboard) by itself. Off for Gemini. */
    private const val FOCUS_GUARD = "js/focus_guard.js"

    /** Hides the Play promo banner and fixes Gemini page layout / scroll-lock glitches. */
    private const val GEMINI_UI_FIXES = "js/gemini_ui_fixes.js"

    private val cache = ConcurrentHashMap<String, String>()

    /** Main-thread owned handles for the hot-swappable document_start UI-fixes script. */
    private val uiFixesHandlers = WeakHashMap<WebView, ScriptHandler>()

    // API 21-safe lock-free cache read/populate (avoids API 24+ computeIfAbsent).
    private fun load(context: Context, path: String): String {
        cache[path]?.let { return it }
        val text = context.applicationContext.assets.open(path).bufferedReader().use { it.readText() }
        return cache.putIfAbsent(path, text) ?: text
    }

    /** Pre-warms enabled JS assets off the UI thread during Application.onCreate() so cold start has 0ms asset IO. */
    fun preloadAsync(context: Context) {
        val appCtx = context.applicationContext
        thread(name = "preload-js", isDaemon = true) {
            runCatching { load(appCtx, PAGE_OVERRIDES) }
            runCatching { load(appCtx, PAGE_READY_WATCHER) }
            if (!appCtx.isSafeModeEnabled()) {
                runCatching { load(appCtx, GEMINI_UI_FIXES) }
            }
            if (SiteConfig.FOCUS_GUARD_ENABLED) {
                runCatching { load(appCtx, FOCUS_GUARD) }
            }
        }
    }

    fun pageOverrides(context: Context): String = load(context, PAGE_OVERRIDES)

    fun pageReadyWatcher(context: Context): String = load(context, PAGE_READY_WATCHER)

    fun focusGuard(context: Context): String = load(context, FOCUS_GUARD)

    fun geminiUiFixes(context: Context): String = load(context, GEMINI_UI_FIXES)

    /**
     * Synchronizes the document_start UI-fixes script with the current safe-mode preference.
     * Idempotent: safe mode removes an existing handle; leaving safe mode re-registers it.
     */
    fun syncDocumentStartUiFixes(webView: WebView, context: Context) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val safeMode = context.isSafeModeEnabled()
        val existing = uiFixesHandlers[webView]
        if (safeMode) {
            if (existing != null) {
                runCatching { existing.remove() }
                uiFixesHandlers.remove(webView)
            }
        } else if (existing == null) {
            try {
                val geminiOnly = setOf("https://${SiteConfig.HOME_HOST}")
                val handler = WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    geminiUiFixes(context),
                    geminiOnly,
                )
                uiFixesHandlers[webView] = handler
            } catch (t: Throwable) {
                Log.e(TAG, "addDocumentStartJavaScript(uiFixes) failed", t)
            }
        }
    }

    /**
     * Registers the scripts to run at document start in every frame (main frame
     * and iframes) before any site script, on every navigation. This matters
     * for the site's export and share features, which run inside iframes:
     * evaluateJavascript at page finish only reaches the main frame.
     *
     * The order is significant. The ready watcher's fallback reads
     * window.__webminiLoad, which the overrides script installs, and document
     * start scripts run in registration order.
     */
    fun installAtDocumentStart(webView: WebView, mainWindow: Boolean = true) {
        if (!WebViewUtil.isSupported()) return
        val context = webView.context
        try {
            val everywhere = setOf("*")
            WebViewCompat.addDocumentStartJavaScript(webView, pageOverrides(context), everywhere)
            if (mainWindow) {
                WebViewCompat.addDocumentStartJavaScript(webView, pageReadyWatcher(context), everywhere)
                // Scope UI fixes strictly to gemini.google.com and honor safe mode (hot-swappable).
                syncDocumentStartUiFixes(webView, context)
                if (SiteConfig.FOCUS_GUARD_ENABLED) {
                    WebViewCompat.addDocumentStartJavaScript(webView, focusGuard(context), everywhere)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "addDocumentStartJavaScript failed", t)
        }
    }
}

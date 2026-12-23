package com.webmini.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webmini.app.webview.CrashTracker
import com.webmini.app.webview.WebViewUtil
import java.util.concurrent.atomic.AtomicLong

/**
 * Activity-free proxy for `window.AndroidBridge` registered BEFORE the pre-warmed WebView loads
 * `HOME_URL` (Chromium only injects `addJavascriptInterface` objects on subsequent page loads).
 * Once [MainActivity] adopts the WebView, it binds [delegate] to a real [WebAppBridge], and clears
 * [delegate] in `onDestroy()` / `recreateMainWebView()` so no Activity reference ever leaks.
 */
internal class DelegatingWebAppBridge {

    @Volatile
    var delegate: WebAppBridge? = null

    @JavascriptInterface fun pageReady() { delegate?.pageReady() }
    @JavascriptInterface fun onPageTheme(dark: Boolean) { delegate?.onPageTheme(dark) }
    @JavascriptInterface fun onChatMeta(title: String?, url: String?) { delegate?.onChatMeta(title, url) }
    @JavascriptInterface fun onBackgroundEvent(kind: String?) { delegate?.onBackgroundEvent(kind) }
    @JavascriptInterface fun copyToClipboard(text: String?) { delegate?.copyToClipboard(text) }
    @JavascriptInterface fun shareText(text: String?, url: String?) { delegate?.shareText(text, url) }
    @JavascriptInterface fun shareFile(title: String?, dataUrl: String?, fileName: String?, mime: String?) {
        delegate?.shareFile(title, dataUrl, fileName, mime)
    }
    @JavascriptInterface fun onBlobResult(dataUrl: String?) { delegate?.onBlobResult(dataUrl) }
    @JavascriptInterface fun onBlobFailed() { delegate?.onBlobFailed() }
    @JavascriptInterface fun onBlobDownload(name: String?, dataUrl: String?) { delegate?.onBlobDownload(name, dataUrl) }
    @JavascriptInterface fun onBlobChunk(
        transferId: String?,
        name: String?,
        mime: String?,
        index: Int,
        total: Int,
        data: String?,
    ) {
        delegate?.onBlobChunk(transferId, name, mime, index, total, data)
    }
    @JavascriptInterface fun onPrintRequested() { delegate?.onPrintRequested() }
    @JavascriptInterface fun onFileDropResult(ok: Boolean, detail: String?) { delegate?.onFileDropResult(ok, detail) }
    @JavascriptInterface fun debugLog(msg: String?) { delegate?.debugLog(msg) }
}

/**
 * Silently pre-warms a headless offscreen [WebView] + loads [SiteConfig.HOME_URL] while the user
 * is typing or attaching files in [QuickAskOverlayActivity].
 *
 * When the user taps Send, a cold-starting [MainActivity] adopts this already-warm WebView via
 * [MutableContextWrapper] with zero Chromium startup wait and near-zero page load delay.
 *
 * Safety & power invariants:
 * - Never attaches to any Window -> 0% chance of stealing EditText focus or dismissing the IME.
 * - Registers [DelegatingWebAppBridge] BEFORE `loadUrl` so `window.AndroidBridge` works immediately.
 * - Skips pre-warming if [MainActivity] is already alive, WebView is unsupported, or CrashTracker
 *   flagged repeated crashes (preserves crash-recovery safety net).
 * - Uses monotonic [prewarmToken] so cancelled async proxy callbacks can never leak an orphan WebView.
 * - Automatically destroys the unused WebView after timeout (10s on overlay cancel, 30s hard cap).
 */
internal object WebViewPrewarmer {

    private const val TAG = SiteConfig.LOG_TAG
    private const val PICKER_SAFETY_TTL_MS = 300_000L
    private const val CANCEL_TTL_MS = 10_000L

    data class PrewarmedHandle(
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val bridge: DelegatingWebAppBridge,
        val proxyPortAtStart: Int = 0,
        var loadStarted: Boolean = false,
        var pageFinished: Boolean = false,
        var loadFailed: Boolean = false,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prewarmToken = AtomicLong(0L)
    private var current: PrewarmedHandle? = null
    private var prewarmingInProgress = false

    private val releaseRunnable = Runnable {
        releaseUnused("idle-timeout")
    }

    /**
     * Starts silent background pre-warming from [QuickAskOverlayActivity] after the keyboard has settled.
     * Must be called on the main thread.
     */
    /**
     * Starts silent background pre-warming from [QuickAskOverlayActivity] after the keyboard has settled.
     * Kept alive indefinitely while [QuickAskOverlayActivity] remains open; destroyed 10s after exiting it.
     * Must be called on the main thread.
     */
    fun prewarmForQuickAsk(context: Context) {
        val appCtx = context.applicationContext
        if (MainActivity.isAlive()) {
            if (EmbeddedProxyManager.shouldUseEmbedded(appCtx)) {
                // Bind ProxyController proactively too so MainActivity wakes with zero proxy setup delay!
                EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = true)
            }
            return
        }
        // Cancel any pending 10s exit countdown while the overlay is active.
        mainHandler.removeCallbacks(releaseRunnable)
        if (current != null || prewarmingInProgress) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!WebViewUtil.isSupported() || CrashTracker.hasCrashes()) return
        }

        val myToken = prewarmToken.incrementAndGet()
        prewarmingInProgress = true

        if (EmbeddedProxyManager.shouldUseEmbedded(appCtx)) {
            EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = true) { ok ->
                if (myToken != prewarmToken.get()) return@ensureStarted
                prewarmingInProgress = false
                if (MainActivity.isAlive() || current != null) return@ensureStarted
                createAndLoadOnMain(appCtx, myToken, shouldLoadHome = ok, proxyPort = EmbeddedProxyManager.activePort)
            }
        } else {
            val deferForClash = ClashAutoBridge.willAutoStart(appCtx)
            prewarmingInProgress = false
            createAndLoadOnMain(appCtx, myToken, shouldLoadHome = !deferForClash, proxyPort = 0)
        }
    }

    /**
     * Pins the pre-warmed WebView alive with NO timeout while [QuickAskOverlayActivity] is on screen,
     * or restarts pre-warming if it was previously released.
     */
    fun keepAlive(context: Context) {
        mainHandler.removeCallbacks(releaseRunnable)
        if (MainActivity.isAlive()) {
            // Pure in-memory cancel (0 syscall / 0 Binder IPC on UI thread).
            EmbeddedProxyManager.cancelIdleStop()
            return
        }
        if (current == null && !prewarmingInProgress) {
            prewarmForQuickAsk(context)
        }
    }

    /** Safety-net cap ONLY while the user is temporarily away in the system Gallery/Camera/File picker. */
    fun armPickerSafetyTimeout() {
        if (current != null || prewarmingInProgress) {
            scheduleRelease(PICKER_SAFETY_TTL_MS)
        }
    }

    /**
     * Hands over the pre-warmed [WebView] to a cold-starting [MainActivity], rebinding its
     * [MutableContextWrapper] to [activity]. Returns null if none is ready.
     */
    fun takeFor(activity: Activity): PrewarmedHandle? {
        prewarmToken.incrementAndGet()
        mainHandler.removeCallbacks(releaseRunnable)
        prewarmingInProgress = false
        val handle = current ?: return null
        current = null
        // Guard against stale/dead proxy port mismatch during long idle or VPN toggle:
        // keep the warm Chromium WebView shell, but mark loadFailed so MainActivity reloads cleanly.
        val wantsEmbedded = EmbeddedProxyManager.shouldUseEmbedded(activity)
        if (wantsEmbedded) {
            val portMatch = handle.proxyPortAtStart > 0 &&
                handle.proxyPortAtStart == EmbeddedProxyManager.activePort &&
                EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()
            if (!portMatch) {
                Log.i(TAG, "WebViewPrewarmer: proxy port changed (${handle.proxyPortAtStart} -> ${EmbeddedProxyManager.activePort}); forcing fresh reload on adopted WebView")
                handle.loadFailed = true
                handle.pageFinished = false
            }
        } else if (handle.proxyPortAtStart > 0) {
            handle.loadFailed = true
            handle.pageFinished = false
        }
        handle.contextWrapper.baseContext = activity
        val parent = handle.webView.parent as? ViewGroup
        parent?.removeView(handle.webView)
        Log.i(
            TAG,
            "WebViewPrewarmer: adopted prewarmed WebView (started=${handle.loadStarted}, finished=${handle.pageFinished}, failed=${handle.loadFailed})",
        )
        return handle
    }

    /** Shortens TTL when the user dismisses [QuickAskOverlayActivity] without sending. */
    fun scheduleReleaseAfterCancel() {
        if (current != null || prewarmingInProgress) {
            scheduleRelease(CANCEL_TTL_MS)
        }
    }

    /** Immediately destroys any un-adopted prewarmed WebView and invalidates in-flight callbacks. */
    fun releaseUnused(reason: String = "manual") {
        prewarmToken.incrementAndGet()
        mainHandler.removeCallbacks(releaseRunnable)
        prewarmingInProgress = false
        val handle = current ?: return
        current = null
        Log.i(TAG, "WebViewPrewarmer: releasing unused prewarmed WebView ($reason)")
        try {
            handle.bridge.delegate = null
            handle.webView.stopLoading()
            handle.webView.webViewClient = WebViewClient()
            handle.webView.destroy()
        } catch (t: Throwable) {
            Log.w(TAG, "WebViewPrewarmer destroy failed", t)
        }
        if (reason == "idle-timeout" && !MainActivity.isCurrentlyForeground()) {
            EmbeddedProxyManager.stopNow(clearWebView = false)
        }
    }

    private fun scheduleRelease(delayMs: Long) {
        mainHandler.removeCallbacks(releaseRunnable)
        mainHandler.postDelayed(releaseRunnable, delayMs)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createAndLoadOnMain(appCtx: Context, myToken: Long, shouldLoadHome: Boolean, proxyPort: Int) {
        if (myToken != prewarmToken.get() || MainActivity.isAlive() || current != null) return
        try {
            val wrapper = MutableContextWrapper(appCtx)
            val bridge = DelegatingWebAppBridge()
            val dm = appCtx.resources.displayMetrics
            val vw = dm.widthPixels.coerceAtLeast(720)
            val vh = dm.heightPixels.coerceAtLeast(1280)
            val wv = WebView(wrapper).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                isFocusable = false
                isFocusableInTouchMode = false
                // Pre-size offscreen WebView to real viewport dimensions BEFORE loadUrl so Gemini's
                // SPA layout/virtual-DOM never initializes inside a 0x0 viewport!
                measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(vw, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(vh, android.view.View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, vw, vh)
            }
            configurePrewarmSettings(wv, appCtx, bridge)
            PageScripts.installAtDocumentStart(wv, mainWindow = true)

            val handle = PrewarmedHandle(
                webView = wv,
                contextWrapper = wrapper,
                bridge = bridge,
                proxyPortAtStart = proxyPort,
            )
            wv.webViewClient = object : WebViewClient() {
                @Deprecated("Legacy callback for API < 23")
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onReceivedError(
                    view: WebView,
                    errorCode: Int,
                    description: String?,
                    failingUrl: String?,
                ) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                        handle.loadFailed = true
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame) {
                        val desc = error.description?.toString()
                        if (desc?.contains("ERR_ABORTED", ignoreCase = true) == true) return
                        handle.loadFailed = true
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    // Mark finished for ANY non-failed page (including accounts.google.com sign-in or /sorry/)
                    // so adopting MainActivity always dismisses the splash overlay cleanly.
                    if (!handle.loadFailed && !url.isNullOrBlank() && url != "about:blank") {
                        handle.pageFinished = true
                        Log.i(TAG, "WebViewPrewarmer: page preloaded silently in background!")
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                    if (current === handle) {
                        releaseUnused("renderer-gone")
                    }
                    return true
                }
            }

            current = handle
            if (shouldLoadHome) {
                handle.loadStarted = true
                wv.loadUrl(SiteConfig.HOME_URL, SiteConfig.EXTRA_HEADERS)
                Log.i(TAG, "WebViewPrewarmer: preloading ${SiteConfig.HOME_URL} silently")
            } else {
                Log.i(TAG, "WebViewPrewarmer: Chromium WebView shell warmed silently")
            }

            runCatching {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
                    WebViewCompat.startSafeBrowsing(appCtx, null)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "WebViewPrewarmer init failed", t)
            releaseUnused("init-error")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configurePrewarmSettings(wv: WebView, appCtx: Context, bridge: DelegatingWebAppBridge) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = SiteConfig.USER_AGENT
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            setSupportZoom(true)
            displayZoomControls = false
        }
        wv.applyWebKitEnhancements()
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cm.setAcceptThirdPartyCookies(wv, SiteConfig.MAIN_THIRD_PARTY_COOKIES)
        }
        if (BuildConfig.EXPERIMENTAL) WebView.setWebContentsDebuggingEnabled(true)
        wv.addJavascriptInterface(bridge, WebAppBridge.NAME)
        val isDark = appCtx.getLastPageIsDark()
        wv.setBackgroundColor(if (isDark) android.graphics.Color.BLACK else MainActivity.LIGHT_PAGE_BAR_COLOR)
    }
}

package com.webmini.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Message
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.webkit.WebViewFeature
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.webmini.app.webview.CrashTracker

/**
 * The WebChromeClient and WebViewClient of the main WebView. Popup WebViews get
 * their own clients from [PopupManager]; this class only serves the main one.
 */
internal class WebClients(private val activity: MainActivity) {

    private var offlineDialog: AlertDialog? = null

    /**
     * The last page of the site (not a sign-in page) the main WebView showed, kept so a
     * dead renderer can reopen the chat the user had instead of the home page. Written
     * on the UI thread only.
     */
    private var lastSiteUrl: String? = null

    /** True from a recovery reload until a page finishes, so a page that keeps killing the renderer cannot loop. */
    private var recoveryReloadPending = false

    /** True when the current main-frame navigation failed with a network error (Chromium error page). */
    internal var mainFrameLoadFailed = false

    private var showOverlayRunnable: Runnable? = null
    private var fallbackHideRunnable: Runnable? = null
    private var lastCookieFlushMs = 0L

    private fun rememberSiteUrl(url: String?) {
        if (url != null && NavigationPolicy.isLoginFinishedUrl(url)) lastSiteUrl = url
    }

    private fun updateMainFrameAllowed(url: String?) {
        if (url == null) return
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        activity.isMainFrameAllowed = scheme == "https" && NavigationPolicy.isAllowedHost(uri.host)
        activity.mainBridge?.updateHostOrigin(url)
    }

    /** Cancels pending delayed overlay runnables bound to [view]. */
    fun cancelPendingCallbacks(view: WebView?) {
        showOverlayRunnable?.let { view?.removeCallbacks(it) }
        showOverlayRunnable = null
        fallbackHideRunnable?.let { view?.removeCallbacks(it) }
        fallbackHideRunnable = null
    }

    /** Dismisses the offline dialog if it is up (the activity is being destroyed). */
    fun dismissOfflineDialog() {
        offlineDialog?.dismiss()
        offlineDialog = null
    }

    /** Installs both clients on [webView] (the initial instance or the one rebuilt after a renderer crash). */
    fun attachTo(webView: WebView) {
        webView.webChromeClient = chromeClient()
        webView.webViewClient = viewClient()
    }

    private fun chromeClient() = object : WebChromeClient() {

        override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
            // The site's console can contain chat fragments, so release builds
            // must not mirror it into logcat.
            if (BuildConfig.EXPERIMENTAL) {
                Log.d(TAG, "${cm.message()} -- line ${cm.lineNumber()} of ${cm.sourceId()}")
            }
            return true
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            activity.loadingScreen.onPageProgress(newProgress.coerceIn(0, 100))
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            activity.webPermissions.handle(request)
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            activity.webPermissions.cancel(request)
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = activity.fileChooser.open(webView, filePathCallback)

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            // Routing happens in the popup's own shouldOverrideUrlLoading:
            // internal pages load in the popup, external hosts go to the browser.
            return activity.popups.create(resultMsg)
        }
    }

    private fun viewClient() = object : WebViewClient() {

        @Deprecated("Legacy callback for API < 24")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            // Legacy callback (fires for all frames): URLs without a host
            // (blob:, data:) must load, or iframe apps break.
            return NavigationPolicy.decideFrame(url).apply(activity, url)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !request.isForMainFrame) {
                return NavigationPolicy.decideFrame(url).apply(activity, url)
            }
            val signInContext = NavigationPolicy.isSignInContextUrl(view.url)
            return NavigationPolicy.decideMainFrame(url, signInContext).apply(activity, url)
        }

        @Deprecated("Legacy callback for API < 23")
        @Suppress("OVERRIDE_DEPRECATION")
        override fun onReceivedError(
            view: WebView,
            errorCode: Int,
            description: String?,
            failingUrl: String?,
        ) {
            // The legacy callback fires for the main frame only.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                mainFrameLoadFailed = true
                showOfflineDialog()
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            // Main frame only, so a failed subresource of the SPA does not raise the dialog.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame) {
                val desc = error.description?.toString()
                if (desc?.contains("ERR_ABORTED", ignoreCase = true) == true) return
                mainFrameLoadFailed = true
                showOfflineDialog()
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            if (activity.isFinishing || activity.isDestroyed) return true
            val isMain = view === activity.webViewOrNull
            val reason = if (detail?.didCrash() == true) "CRASH" else "OOM_KILL"
            Log.e(TAG, "WebView renderer gone; recreating WebView (main=$isMain, reason=$reason)")
            if (isMain) {
                cancelPendingCallbacks(view)
                activity.downloads.cancelBlobTransfers(shutdown = false)
                activity.share.cancelPendingDrop()
                activity.clearRuntimeSyncCache()
                activity.initialLoadComplete = false
                // The overlay is not shown here. onPageStarted shows it after
                // 200 ms, so a reload from cache never flashes the loading screen.
                activity.recreateMainWebView()
                // Reopen the chat that was showing. If the recovery reload itself lost the
                // renderer before finishing, the page is the likely cause: go home instead.
                val target = lastSiteUrl.takeUnless { recoveryReloadPending } ?: SiteConfig.HOME_URL
                if (target == SiteConfig.HOME_URL) lastSiteUrl = null
                recoveryReloadPending = target != SiteConfig.HOME_URL
                activity.ensureProxyReadyThen(fallbackUrlForAutoClash = target) {
                    activity.webView.loadSiteUrl(target)
                }
            }
            // Popups have their own client in PopupManager.
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            mainFrameLoadFailed = false
            updateMainFrameAllowed(url)
            activity.share.cancelPendingDrop()
            activity.clearRuntimeSyncCache()
            rememberSiteUrl(url)
            showOverlayRunnable?.let { view.removeCallbacks(it) }
            showOverlayRunnable = null
            // Only the initial load shows the overlay. SPA navigations fire
            // onPageStarted too and must not bring it back.
            val loadingScreen = activity.loadingScreen
            if (activity.initialLoadComplete || loadingScreen.overlay.visibility == android.view.View.VISIBLE) return
            // Delayed by 200 ms: a page that loads from cache within that
            // window never shows the loading screen.
            val task = Runnable {
                if (view === activity.webViewOrNull &&
                    activity.isForeground &&
                    !activity.isFinishing &&
                    !activity.isDestroyed &&
                    !activity.initialLoadComplete &&
                    loadingScreen.overlay.visibility != android.view.View.VISIBLE
                ) {
                    loadingScreen.overlay.visibility = android.view.View.VISIBLE
                    loadingScreen.updateLogoForTheme()
                    loadingScreen.startLogoAnimation()
                    loadingScreen.syncProgressBar()
                }
            }
            showOverlayRunnable = task
            view.postDelayed(task, OVERLAY_SHOW_DELAY_MS)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            updateMainFrameAllowed(url)
            // The chat URL changes by history.pushState, which fires this and not onPageStarted.
            rememberSiteUrl(url)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            if (mainFrameLoadFailed) {
                // Chromium finished rendering its built-in error page: never hide the splash
                // while waiting for auto-Clash and NEVER consume pending Quick-Ask payloads!
                fallbackHideRunnable?.let { view.removeCallbacks(it) }
                fallbackHideRunnable = null
                return
            }
            updateMainFrameAllowed(url)
            dismissOfflineDialog()
            recoveryReloadPending = false
            // A finished load marks this launch as non-crashing.
            CrashTracker.reset()
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (nowMs - lastCookieFlushMs >= COOKIE_FLUSH_MIN_INTERVAL_MS) {
                lastCookieFlushMs = nowMs
                CookieManager.getInstance().flush()
            }
            RecentShortcuts.recordVisit(activity, url, view.title)
            injectAllOverrides(view, url)
            if (MainActivity.isHomeOriginUrl(url)) activity.onMainPageFinishedForCatalogProbe(view, url)
            activity.share.kickPendingSharePipelines()
            if (activity.initialLoadComplete) {
                activity.dispatchPendingQuickAskIfHealthy(view)
                return
            }
            fallbackHideRunnable?.let { view.removeCallbacks(it) }
            fallbackHideRunnable = null
            // Fallback only. The primary signal is the DOM-ready watcher
            // (WebAppBridge.pageReady). This timer keeps the overlay from
            // getting stuck if the watcher never ran.
            val task = Runnable {
                if (view === activity.webViewOrNull &&
                    !activity.isFinishing &&
                    !activity.isDestroyed &&
                    !activity.initialLoadComplete &&
                    !mainFrameLoadFailed
                ) {
                    activity.loadingScreen.hideNow()
                    activity.dispatchPendingQuickAskIfHealthy(view)
                }
            }
            fallbackHideRunnable = task
            view.postDelayed(task, OVERLAY_FALLBACK_HIDE_MS)
        }
    }

    /**
     * Called when [MainActivity] adopts a pre-warmed [WebView] that already finished loading
     * Gemini home while the user typed in [QuickAskOverlayActivity].
     */
    internal fun onAdoptedPrewarmedPage(view: WebView, url: String) {
        mainFrameLoadFailed = false
        updateMainFrameAllowed(url)
        rememberSiteUrl(url)
        CrashTracker.reset()
        injectAllOverrides(view, url)
        // Do NOT set initialLoadComplete=true before hideNow(); hideNow() itself checks and sets it!
        activity.loadingScreen.hideNow()
        activity.dispatchPendingQuickAskIfHealthy(view)
        if (MainActivity.isHomeOriginUrl(url)) activity.onMainPageFinishedForCatalogProbe(view, url)
    }

    /** onPageFinished fallback, and re-injection after SPA navigations. */
    private fun injectAllOverrides(view: WebView, url: String?) {
        // Main WebView only: the watcher must never run in OAuth or share popups.
        if (view !== activity.webViewOrNull) {
            view.evaluateJavascript(PageScripts.pageOverrides(activity), null)
            return
        }
        val safeMode = activity.isSafeModeEnabled()
        val parsed = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val allowed = parsed != null &&
            "https".equals(parsed.scheme, ignoreCase = true) &&
            NavigationPolicy.isAllowedHost(parsed.host)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val probeJs = if (safeMode) {
                "Boolean(window._webminiReadyWatch)"
            } else {
                "Boolean(window.__geminiUiFixesInstalled)"
            }
            view.evaluateJavascript(probeJs) { raw ->
                if (view !== activity.webViewOrNull || activity.isFinishing || activity.isDestroyed) {
                    return@evaluateJavascript
                }
                if (raw != "true" && allowed) {
                    view.evaluateJavascript(PageScripts.pageOverrides(activity), null)
                    view.evaluateJavascript(PageScripts.pageReadyWatcher(activity), null)
                    if (!safeMode) {
                        view.evaluateJavascript(PageScripts.geminiUiFixes(activity), null)
                    }
                }
                if (!safeMode) {
                    activity.syncIosAmbientToWebView(view, force = true)
                }
            }
        } else {
            view.evaluateJavascript(PageScripts.pageOverrides(activity), null)
            if (allowed) {
                view.evaluateJavascript(PageScripts.pageReadyWatcher(activity), null)
                if (!safeMode) {
                    view.evaluateJavascript(PageScripts.geminiUiFixes(activity), null)
                }
            }
            if (!safeMode) {
                activity.syncIosAmbientToWebView(view, force = true)
            }
        }
    }

    /** Offline dialog with retry, shown for main-frame load failures. */
    internal fun showOfflineDialog() {
        activity.runOnUiThread {
            if (!activity.isForeground) return@runOnUiThread
            if (activity.isFinishing || activity.isDestroyed || offlineDialog != null) return@runOnUiThread
            // While Clash Meta is actively booting up on cold start, keep the aurora splash instead
            // of flashing a premature offline error dialog before tun0/DNS finishes warming up.
            if (activity.isWaitingForAutoClash()) {
                if (activity.isPendingAutoClashNav()) return@runOnUiThread
                if (!activity.autoClashSilentRetried && ClashAutoBridge.isVpnActive(activity)) {
                    activity.autoClashSilentRetried = true
                    val view = activity.webViewOrNull
                    view?.postDelayed({
                        if (!activity.isFinishing && !activity.isDestroyed && activity.isForeground && mainFrameLoadFailed) {
                            mainFrameLoadFailed = false
                            view.loadSiteUrl(lastSiteUrl ?: SiteConfig.HOME_URL)
                        }
                    }, 450L)
                    return@runOnUiThread
                }
            }
            val loadingScreen = activity.loadingScreen
            loadingScreen.overlay.visibility = android.view.View.GONE
            // The overlay is hidden, so its infinite animators would only tick under the dialog.
            loadingScreen.stopLogoAnimation()
            offlineDialog = MaterialAlertDialogBuilder(activity)
                .setTitle("连接出现问题")
                .setMessage("无法加载 ${SiteConfig.HOME_HOST}，请检查网络连接后重试。")
                .setCancelable(false)
                .setPositiveButton("重试") { _, _ ->
                    offlineDialog = null
                    activity.initialLoadComplete = false
                    mainFrameLoadFailed = false
                    // The overlay was hidden while the dialog was up: restart
                    // the logo animation and re-sync the progress bar.
                    loadingScreen.overlay.visibility = android.view.View.VISIBLE
                    loadingScreen.startLogoAnimation()
                    loadingScreen.syncProgressBar()
                    // Re-verify embedded/VPN proxy state before retrying so a stale port heals itself.
                    val retryUrl = lastSiteUrl ?: SiteConfig.HOME_URL
                    activity.ensureProxyReadyThen(fallbackUrlForAutoClash = retryUrl) {
                        activity.webView.loadSiteUrl(retryUrl)
                    }
                }
                .setNegativeButton("退出应用") { _, _ ->
                    offlineDialog = null
                    if (!com.webmini.app.webview.UpdateChecker.isDownloading()) {
                        EmbeddedProxyManager.stopNow(activity.applicationContext, clearWebView = false)
                    }
                    ClashAutoBridge.maybeStopOnExit(activity)
                    activity.finishAffinity()
                }
                .show()
        }
    }

    private companion object {
        const val TAG = SiteConfig.LOG_TAG
        const val OVERLAY_SHOW_DELAY_MS = 200L
        const val OVERLAY_FALLBACK_HIDE_MS = 3_500L
        const val COOKIE_FLUSH_MIN_INTERVAL_MS = 15_000L
    }
}

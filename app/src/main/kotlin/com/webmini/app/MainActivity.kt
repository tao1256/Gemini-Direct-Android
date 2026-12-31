package com.webmini.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import org.json.JSONObject
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.splashscreen.SplashScreenViewProvider
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webmini.app.webview.CrashTracker
import com.webmini.app.webview.WebViewManagerDialog
import com.webmini.app.webview.WebViewUtil
import com.webmini.app.webview.WelcomeDialog
import org.json.JSONTokener
import java.lang.ref.WeakReference
import java.util.Locale

class MainActivity : Activity() {

    @Volatile
    internal lateinit var webView: WebView
        private set

    /** Null until onCreate has built the UI (the activity can receive intents before that). */
    internal val webViewOrNull: WebView?
        get() = if (::webView.isInitialized) webView else null

    internal lateinit var rootLayout: ViewGroup
        private set

    internal lateinit var loadingScreen: LoadingScreen
        private set

    /** Masks the black flash when the GPU surface is recreated on resume. Null if it could not be attached. */
    internal var resumeSnapshot: ResumeSnapshot? = null
        private set

    /**
     * True once the initial page load has completed and the loading overlay has
     * started fading out. After that, SPA navigations (which still fire
     * onPageStarted/onPageFinished) must NOT show
     * the loading overlay again.
     */
    internal var initialLoadComplete = false

    /** Tracks whether the main frame is currently on an allowed host (updated by WebClients on UI thread). */
    @Volatile
    internal var isMainFrameAllowed = true

    /** Timestamp (elapsedRealtime) of the first back press that armed the exit confirmation. */
    private var lastBackPressTime = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    internal var isForeground = false
        private set
    private var isWebViewPaused = false
    private var timersPaused = false
    private var powerReceiverRegistered = false
    private var lastPersistedDark: Boolean? = null
    private var lastAppliedBarDark: Boolean? = null
    private var lastSyncedAmbient: Boolean? = null
    private var lastSyncedSaver: Boolean? = null
    private var lastSyncedActive: Boolean? = null
    private var lastSyncedMcpChip: Boolean? = null
    private var lastSyncedMcpName: String? = null
    private var lastSyncedMcpAutoAllow: Boolean? = null
    private var adoptedContextWrapper: android.content.MutableContextWrapper? = null
    private var adoptedBridge: DelegatingWebAppBridge? = null
    private var adoptedFromPrewarmer = false
    internal var mainBridge: WebAppBridge? = null
    private var pendingQuickAskText: String? = null
    private var pendingQuickAskMountMcp = false
    private var pendingQuickAskAutoFocus = false
    private var pendingQuickAskAutoSend = false
    private var pendingQuickAskAction: String? = null
    private var pendingQuickAskAttachReady = false
    private var pendingQuickAskAttachLoading = false
    private var pendingQuickAskAttachCount = 0
    private var pendingQuickAskPreuploadedCount = 0
    private var pendingQuickAskMode: String? = null
    private var pendingQuickAskModel: String? = null
    private var pendingQuickAskThinking: String? = null
    private var pendingQuickAskFallbackAttachUris: List<android.net.Uri> = emptyList()
    private var pendingAutoClashUrl: String? = null
    private var postClashPollToken = 0
    private var vpnWaitCallback: ConnectivityManager.NetworkCallback? = null
    internal var autoClashSilentRetried = false
    private var clashAutoStartGraceUntilMs = 0L
    private var lastPauseCookieFlushMs = 0L
    private var domHealthReloadScheduled = false
    private var initialCatalogProbeScheduled = false
    private var initialCatalogProbeRunnable: Runnable? = null
    private var bgProbeRepauseRunnable: Runnable? = null
    private var bgLifecycleEpoch = 0L
    private var bgWatchUntilMs = 0L
    private var mainCatalogProbeActive = false
    private var pendingBgProbeAfterReload = false

    private fun hasPendingQuickAsk(): Boolean =
        pendingQuickAskText != null ||
            pendingQuickAskMountMcp ||
            pendingQuickAskAutoFocus ||
            pendingQuickAskAutoSend ||
            pendingQuickAskAction != null ||
            pendingQuickAskAttachReady ||
            pendingQuickAskAttachLoading ||
            pendingQuickAskPreuploadedCount > 0

    internal fun isWaitingForAutoClash(): Boolean =
        pendingAutoClashUrl != null || SystemClock.elapsedRealtime() < clashAutoStartGraceUntilMs

    internal fun isPendingAutoClashNav(): Boolean = pendingAutoClashUrl != null

    private val pauseFallbackRunnable = Runnable {
        finalizeBackgroundPause()
    }

    private val pauseTimersRunnable = Runnable {
        if (!isForeground && !isDestroyed) {
            try {
                webViewOrNull?.pauseTimers()
                timersPaused = true
            } catch (t: Throwable) {
                Log.w(TAG, "pauseTimers failed", t)
            }
        }
    }

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (isFinishing || isDestroyed) return
            webViewOrNull?.let { syncRuntimeStateToWebView(it) }
        }
    }

    internal val share = ShareHandler(this)

    /** Popup windows (sign-in chain, share menus, external links). */
    internal val popups = PopupManager(this)

    /** File picker, camera capture and the permission prompts that go with them. */
    internal val fileChooser = FileChooser(this)

    /** Camera and microphone requests from the site. */
    internal val webPermissions = WebPermissions(this)

    // These keep state across a renderer crash, so they are created once and
    // re-attached to the replacement WebView.
    internal val webClients = WebClients(this)
    internal val downloads = Downloads(this)
    internal val pagePrint = PagePrint(this)
    private val imageActions = ImageActions(this)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        installSplash()
        if (isFinishing) return
        if (relayForeignTaskShare()) return
        if (!passesWebViewPreLaunchChecks()) return

        // Start proxy core BEFORE inflating WebView so proxy startup runs in parallel with ~350ms Chromium init!
        // Embedded core (~80ms, zero VPN) takes precedence when configured; otherwise fall back to external Clash Meta.
        val useEmbeddedEarly = EmbeddedProxyManager.shouldUseEmbedded(this)
        val clashBootedEarly = if (useEmbeddedEarly) {
            EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = false)
            false
        } else {
            ClashAutoBridge.maybeStartOnForeground(this)
        }

        setContentView(R.layout.activity_main)

        activeInstance = WeakReference(this)
        pageDark = getLastPageIsDark()
        lastPersistedDark = pageDark
        registerPowerSaveReceiver()

        val container = findViewById<FrameLayout>(R.id.webview_container)
        val isQuickAskLaunch = intent?.action == LocalNotifier.ACTION_QUICK_ASK &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0 &&
            intent.getStringExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN) == getOrCreateInternalIntentToken()
        val adoptedHandle = if (savedInstanceState == null) {
            WebViewPrewarmer.takeFor(this, forQuickAsk = isQuickAskLaunch)
        } else {
            null
        }
        adoptedFromPrewarmer = adoptedHandle != null
        if (adoptedHandle != null) {
            adoptedContextWrapper = adoptedHandle.contextWrapper
            adoptedBridge = adoptedHandle.bridge
            webView = adoptedHandle.webView.apply {
                isFocusable = true
                isFocusableInTouchMode = true
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            val adoptedMainBridge = WebAppBridge(this, webView)
            adoptedHandle.bridge.delegate = adoptedMainBridge
            mainBridge = adoptedMainBridge
            container.addView(webView, 0)
        } else {
            WebViewPrewarmer.releaseUnused("cold-non-adopted")
            webView = WebView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            container.addView(webView, 0)
        }
        rootLayout = container
        loadingScreen = LoadingScreen(this)
        // Bar visibility follows the Settings toggle; re-synced whenever the loading screen appears.
        loadingScreen.syncProgressBar()

        // Pin window and root backgrounds to the colors the page uses. Without
        // this, the one-frame GPU-surface gap on resume shows the theme's pure
        // black colorBackground through the transparent root: the "black flash".
        // The snapshot overlay is a stronger mask but races PixelCopy's async callback.
        applyBackgroundColors()
        applySystemBarColors()

        logDisplayModes()
        resumeSnapshot = ResumeSnapshot.attachTo(this)

        loadingScreen.updateLogoForTheme()
        loadingScreen.startLogoAnimation()

        // Arm any Track B pre-staged large file URI STRICTLY BEFORE webClients.attachTo(webView)!
        val adoptedTrackBHandoff = adoptedHandle?.pendingChooserHandOff
        if (adoptedTrackBHandoff != null) {
            adoptedHandle.pendingChooserHandOff = null
            fileChooser.armAdoptPendingUri(adoptedTrackBHandoff.contentUri, adoptedTrackBHandoff.leaseId)
        }

        // Also called again if the renderer ever dies (see recreateMainWebView).
        setupMainWebView(skipDocumentStartScripts = adoptedHandle != null)

        CacheCleaner.sweep(this)
        WelcomeDialog.showIfNeeded(this)

        // Launcher shortcut "发起新对话", notification Quick-Ask banner, or recent-chat shortcut.
        val prewarmPageUsable = adoptedHandle != null && !adoptedHandle.loadFailed && adoptedHandle.pageFinished
        val quickAskLaunch = consumeQuickAskIntent(
            intent,
            prewarmPageUsable = prewarmPageUsable,
            adoptedTrackBHandoff = adoptedTrackBHandoff,
        )
        val newChatShortcut = !quickAskLaunch && consumeNewChatAction(intent)
        val openChatUrl = if (quickAskLaunch || newChatShortcut) null else consumeOpenChatUrl(intent)
        val deferForAutoClash = !useEmbeddedEarly && (clashBootedEarly || ClashAutoBridge.willAutoStart(this))
        val restoredUrl = if (quickAskLaunch || newChatShortcut || openChatUrl != null) {
            null
        } else if (savedInstanceState != null) {
            restoreWebViewHistoryUrl(savedInstanceState)
        } else {
            null
        }
        val restored = restoredUrl != null
        val initialTargetUrl = when {
            quickAskLaunch || newChatShortcut -> SiteConfig.HOME_URL
            openChatUrl != null -> openChatUrl
            restoredUrl != null -> restoredUrl
            else -> SiteConfig.HOME_URL
        }
        val targetIsHome = initialTargetUrl == SiteConfig.HOME_URL
        val prewarmUrl = webView.url ?: ""
        val prewarmHasNonBlankUrl = prewarmUrl.isNotBlank() && prewarmUrl != "about:blank"
        val prewarmAdoptedReady = adoptedHandle != null && targetIsHome && !adoptedHandle.loadFailed &&
            (adoptedHandle.pageFinished || (adoptedHandle.loadStarted && webView.progress >= 100 && prewarmHasNonBlankUrl))
        val prewarmAdoptedLoading = adoptedHandle != null && targetIsHome && !adoptedHandle.loadFailed && adoptedHandle.loadStarted && !prewarmAdoptedReady

        if (prewarmAdoptedReady) {
            // Pre-warmed WebView already finished loading: sync layout, verify #app-root health & show!
            webView.requestLayout()
            webView.evaluateJavascript("try{window.dispatchEvent(new Event('resize'));}catch(e){}", null)
            webClients.onAdoptedPrewarmedPage(webView, prewarmUrl.ifEmpty { SiteConfig.HOME_URL })
            verifyDomHealthOrReload(webView, fallbackUrl = SiteConfig.HOME_URL, delayMs = 250L)
        } else if (prewarmAdoptedLoading) {
            // Pre-warmed WebView is already mid-flight loading: let it finish without restarting!
            Log.i(TAG, "Adopting in-flight prewarmed Gemini home load")
            webView.requestLayout()
            webView.postDelayed({
                if (!isFinishing && !isDestroyed && !initialLoadComplete && !webClients.mainFrameLoadFailed) {
                    val cur = webView.url ?: ""
                    if (cur.isNotBlank() && cur != "about:blank" && webView.progress >= 100) {
                        webClients.onAdoptedPrewarmedPage(webView, cur)
                        verifyDomHealthOrReload(webView, fallbackUrl = SiteConfig.HOME_URL, delayMs = 250L)
                    } else if (cur.isBlank() || cur == "about:blank") {
                        ensureProxyReadyThen(fallbackUrlForAutoClash = initialTargetUrl) {
                            webView.loadSiteUrl(initialTargetUrl)
                        }
                    }
                }
            }, 3_500L)
        } else if (useEmbeddedEarly) {
            // Core was launched before setContentView (~55ms); apply ProxyController and navigate immediately.
            ensureProxyReadyThen(
                fallbackUrlForAutoClash = initialTargetUrl,
                onReady = { webView.loadSiteUrl(initialTargetUrl) },
            )
        } else if (deferForAutoClash) {
            // Keep the aurora splash up and defer the first navigation until Clash tun0 + DNS
            // finishes warming up, preventing Chromium's pre-VPN error page from flashing or
            // consuming pending Quick-Ask payloads.
            pendingAutoClashUrl = initialTargetUrl
            autoClashSilentRetried = false
            clashAutoStartGraceUntilMs = SystemClock.elapsedRealtime() + 8_500L
        } else {
            EmbeddedProxyManager.clearWebViewProxy {
                if (!isFinishing && !isDestroyed) webView.loadSiteUrl(initialTargetUrl)
            }
        }
        if (!quickAskLaunch && !newChatShortcut && openChatUrl == null && !restored) {
            share.handleShareIntent(intent)
        }
        // Check 7-day subscription auto-refresh a few seconds after launch so cold start is never impacted.
        val appCtx = applicationContext
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                ProxySubscriptionFetcher.maybeAutoRefreshSubscription(appCtx)
            }
        }, 4_500L)
    }

    /**
     * Android 12+ shows a system splash screen. Its exit is a 300 ms crossfade
     * into the loading screen, which is painted in the same background color, so
     * the only visible change is the logo fading in. Without a listener some OEMs
     * play their own exit animation (an icon that zooms to fill the screen).
     * Below Android 12 only the theme swap from Theme.AppSplash to AppTheme applies.
     */
    private fun installSplash() {
        val splash = installSplashScreen()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        splash.setOnExitAnimationListener(object : SplashScreen.OnExitAnimationListener {
            override fun onSplashScreenExit(splashScreenViewProvider: SplashScreenViewProvider) {
                ObjectAnimator.ofFloat(splashScreenViewProvider.view, View.ALPHA, 1f, 0f).apply {
                    duration = SPLASH_FADE_MS
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            // The system expects the app to remove the view itself.
                            splashScreenViewProvider.remove()
                        }
                    })
                    start()
                }
            }
        })
    }

    /**
     * Safety net. Shares arrive at [ShareRelayActivity] directly (it holds the share
     * intent filters), so none should reach this activity inside another task. One
     * that still does, such as an explicit start or a stale share shortcut, is
     * detected by "not the root of our task" and handed to the relay, which forwards
     * it into our own task once it is resumed (see its documentation for why the
     * order matters).
     * Shares with a file stream are excluded: the intent wrapped here carries no
     * URI grant for the relay to forward.
     *
     * @return true if the relay took over and this instance finished.
     */
    private fun relayForeignTaskShare(): Boolean {
        val boot = intent ?: return false
        if (boot.getBooleanExtra(ShareRelayActivity.EXTRA_RELAUNCHED, false) ||
            isTaskRoot ||
            boot.action == Intent.ACTION_SEND_MULTIPLE ||
            boot.streamUri() != null
        ) {
            return false
        }
        return try {
            // Same task, no flags: a plain start the system always honors.
            startActivity(
                Intent(this, ShareRelayActivity::class.java)
                    .putExtra(ShareRelayActivity.EXTRA_SHARE_INTENT, boot)
                    .putExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN, getOrCreateInternalIntentToken())
            )
            finish()
            true
        } catch (t: Throwable) {
            // Never expected. Boot normally in this task: visible and functional, if in the wrong task.
            Log.e(TAG, "share relay start failed; booting in place", t)
            false
        }
    }

    /**
     * WebView switcher checks that run before any UI is built.
     *  1. A WebView too old for DOCUMENT_START_SCRIPT opens the WebView Manager
     *     non-cancelable. The user must pick or install a newer one.
     *  2. If the last launches all crashed, the chosen WebView is assumed broken
     *     on this device and the user is sent to Settings to pick another.
     *
     * @return false if the checks took over and onCreate must stop.
     */
    private fun passesWebViewPreLaunchChecks(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true

        if (!WebViewUtil.isSupported()) {
            lateinit var dialog: WebViewManagerDialog
            dialog = WebViewManagerDialog(this) {
                if (dialog.changedWebView()) restartApp() else finish()
            }
            dialog.setCancelable(false)
            dialog.show()
            return false
        }

        if (CrashTracker.hasCrashes()) {
            Log.w(TAG, "Crash threshold reached; bouncing to WebView Manager")
            Toast.makeText(this, R.string.webview_pick_another, Toast.LENGTH_LONG).show()
            CrashTracker.reset()
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return false
        }
        // Count only actual MainActivity WebView launches (not widget/settings/overlay process wakeups).
        CrashTracker.increase()
        return true
    }

    /**
     * Restores the WebView's back/forward list after the activity was recreated
     * or the process killed, returning the URL to navigate once proxy routing is ready.
     */
    private fun restoreWebViewHistoryUrl(saved: Bundle): String? = try {
        val history = webView.restoreState(saved)
        val url = history?.currentItem?.url
        // A blob:, about: or data: current entry cannot be loaded again, so fall back to home.
        if (history != null && history.size > 0 && url != null &&
            (url.startsWith("http://") || url.startsWith("https://"))
        ) {
            url
        } else {
            null
        }
    } catch (t: Throwable) {
        Log.e(TAG, "WebView state restore failed", t)
        null
    }

    /**
     * Ensures WebView proxy state matches current preferences & system VPN state before running [onReady].
     * - Embedded mode: starts/rebinds `libmihomo.so` + `ProxyController`; falls back cleanly if startup fails.
     * - Non-embedded / external VPN mode: stops any leftover core and clears `ProxyController` before navigating.
     */
    internal fun ensureProxyReadyThen(
        fallbackUrlForAutoClash: String? = null,
        onReady: () -> Unit,
    ) {
        if (isFinishing || isDestroyed) return
        if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
            EmbeddedProxyManager.cancelIdleStop()
            if (EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()) {
                onReady()
                return
            }
            EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = true) { ok ->
                if (isFinishing || isDestroyed) return@ensureStarted
                if (ok) {
                    onReady()
                } else {
                    Log.w(TAG, "Embedded core failed (${EmbeddedProxyManager.lastError}); falling back to direct/Clash")
                    EmbeddedProxyManager.clearWebViewProxy {
                        if (isFinishing || isDestroyed) return@clearWebViewProxy
                        if (fallbackUrlForAutoClash != null && ClashAutoBridge.maybeStartOnForeground(this)) {
                            pendingAutoClashUrl = fallbackUrlForAutoClash
                            autoClashSilentRetried = false
                            clashAutoStartGraceUntilMs = SystemClock.elapsedRealtime() + 8_500L
                            startWaitingForAutoClashVpn()
                        } else {
                            onReady()
                        }
                    }
                }
            }
        } else {
            if (EmbeddedProxyManager.isRunning() || EmbeddedProxyManager.isWebViewProxyApplied) {
                EmbeddedProxyManager.stopNow(applicationContext, clearWebView = true) {
                    if (!isFinishing && !isDestroyed) onReady()
                }
            } else {
                EmbeddedProxyManager.clearWebViewProxy {
                    if (!isFinishing && !isDestroyed) onReady()
                }
            }
        }
    }

    /**
     * Logcat-only: the panel's refresh-rate situation, to tell whether an OEM
     * throttles third-party apps to 60 Hz while Chrome runs at 90/120 Hz.
     */
    @Suppress("DEPRECATION")
    private fun logDisplayModes() {
        if (!BuildConfig.EXPERIMENTAL || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val display = windowManager.defaultDisplay
            val current = display.mode
            val supported = display.supportedModes.joinToString(" ") {
                String.format(Locale.US, "%dx%d@%.0f", it.physicalWidth, it.physicalHeight, it.refreshRate)
            }
            Log.d(
                TAG,
                String.format(
                    Locale.US, "display: current mode %dx%d@%.0fHz, supported: %s",
                    current.physicalWidth, current.physicalHeight, current.refreshRate, supported
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "display mode query failed", t)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        domHealthReloadScheduled = false
        if (consumeQuickAskIntent(intent)) {
            val view = webViewOrNull
            if (view != null) {
                val cleanCur = (view.url ?: "").substringBefore('#').substringBefore('?').trimEnd('/')
                val alreadyOnHome = Regex(
                    "^https://${Regex.escape(SiteConfig.HOME_HOST)}(?:/u/\\d+)?(?:/app)?$",
                    RegexOption.IGNORE_CASE,
                ).matches(cleanCur)
                if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
                    ensureProxyReadyThen(fallbackUrlForAutoClash = SiteConfig.HOME_URL) {
                        if (initialLoadComplete && !webClients.mainFrameLoadFailed && alreadyOnHome) {
                            if (isForeground && !isWebViewPaused && !timersPaused) {
                                dispatchPendingQuickAskIfHealthy(view)
                            }
                        } else {
                            reloadWithSplash(view, SiteConfig.HOME_URL)
                        }
                    }
                } else if (ClashAutoBridge.willAutoStart(this)) {
                    // VPN is currently off: start Clash immediately here as well (translucent
                    // QuickAskOverlayActivity or RemoteInput replies only pause/resume MainActivity
                    // without firing onStart(), so relying on onStart() alone would stall on splash!).
                    EmbeddedProxyManager.stopNow(applicationContext, clearWebView = true)
                    initialLoadComplete = false
                    webClients.mainFrameLoadFailed = false
                    pendingAutoClashUrl = SiteConfig.HOME_URL
                    autoClashSilentRetried = false
                    clashAutoStartGraceUntilMs = SystemClock.elapsedRealtime() + 8_500L
                    if (::loadingScreen.isInitialized) {
                        loadingScreen.overlay.visibility = View.VISIBLE
                        loadingScreen.updateLogoForTheme()
                        loadingScreen.startLogoAnimation()
                    }
                    ClashAutoBridge.maybeStartOnForeground(this)
                    startWaitingForAutoClashVpn()
                } else {
                    ensureProxyReadyThen {
                        if (initialLoadComplete && !webClients.mainFrameLoadFailed && alreadyOnHome) {
                            // Only dispatch immediately if WebView is already live & foregrounded;
                            // otherwise onStart() will dispatch right after resuming WebView & timers!
                            if (isForeground && !isWebViewPaused && !timersPaused) {
                                dispatchPendingQuickAskIfHealthy(view)
                            }
                        } else {
                            reloadWithSplash(view, SiteConfig.HOME_URL)
                        }
                    }
                }
            }
            return
        }
        if (consumeNewChatAction(intent)) {
            ensureProxyReadyThen(fallbackUrlForAutoClash = SiteConfig.HOME_URL) {
                webClients.dismissOfflineDialog()
                webViewOrNull?.loadSiteUrl(SiteConfig.HOME_URL)
            }
            return
        }
        consumeOpenChatUrl(intent)?.let { chatUrl ->
            ensureProxyReadyThen(fallbackUrlForAutoClash = chatUrl) {
                webClients.dismissOfflineDialog()
                webViewOrNull?.loadSiteUrl(chatUrl)
            }
            return
        }
        ensureProxyReadyThen {
            share.handleShareIntent(intent)
        }
    }

    private fun reloadWithSplash(view: WebView, url: String) {
        webClients.dismissOfflineDialog()
        mainCatalogProbeActive = false
        if (pendingQuickAskPreuploadedCount > 0 && pendingQuickAskFallbackAttachUris.isNotEmpty()) {
            val fallbackUris = pendingQuickAskFallbackAttachUris
            pendingQuickAskPreuploadedCount = 0
            pendingQuickAskFallbackAttachUris = emptyList()
            pendingQuickAskAttachReady = false
            pendingQuickAskAttachCount = fallbackUris.size
            pendingQuickAskAttachLoading = true
            share.cancelOverlayStaging()
            share.stageOverlayFiles(fallbackUris) { ok ->
                pendingQuickAskAttachLoading = false
                pendingQuickAskAttachReady = ok
                if (initialLoadComplete && isForeground && !isWebViewPaused && !timersPaused) {
                    webViewOrNull?.let { dispatchPendingQuickAskIfHealthy(it) }
                }
            }
        }
        initialLoadComplete = false
        webClients.mainFrameLoadFailed = false
        if (::loadingScreen.isInitialized) {
            loadingScreen.overlay.visibility = View.VISIBLE
            loadingScreen.updateLogoForTheme()
            loadingScreen.startLogoAnimation()
        }
        view.loadSiteUrl(url)
    }

    /**
     * Checks `#app-root` before consuming any pending Quick-Ask payload. If the SPA root was
     * emptied by an interrupted load or crash, reloads [SiteConfig.HOME_URL] while keeping
     * pending text & staged attachments intact so `onPageFinished` delivers them cleanly.
     */
    internal fun dispatchPendingQuickAskIfHealthy(view: WebView) {
        if (!isForeground) return
        if (pendingQuickAskAttachLoading) return
        if (!initialLoadComplete || webClients.mainFrameLoadFailed || pendingAutoClashUrl != null) return
        checkAppRootHealthy(view) { healthy ->
            if (isFinishing || isDestroyed || view !== webViewOrNull) return@checkAppRootHealthy
            if (healthy) {
                domHealthReloadScheduled = false
                dispatchPendingQuickAsk()
            } else if (!domHealthReloadScheduled) {
                domHealthReloadScheduled = true
                Log.w(TAG, "Empty #app-root detected before Quick-Ask dispatch; reloading home cleanly")
                reloadWithSplash(view, SiteConfig.HOME_URL)
            }
        }
    }

    /**
     * Fast 1ms check that Gemini's `#app-root` actually has mounted children (guards against
     * blank-black screen caused by interrupted chunk loads or SPA unmount crashes).
     */
    private fun checkAppRootHealthy(view: WebView, onResult: (Boolean) -> Unit) {
        if (!isHomeOriginUrl(view.url)) {
            onResult(true)
            return
        }
        try {
            view.evaluateJavascript(
                "(function(){try{var r=document.getElementById('app-root');if(!r)return 'ok';return r.childElementCount>0?'ok':'empty';}catch(e){return 'ok';}})()",
            ) { raw ->
                onResult(raw != "\"empty\"")
            }
        } catch (_: Throwable) {
            onResult(true)
        }
    }

    /** Schedules a one-shot self-healing reload if `#app-root` ever becomes completely empty. */
    private fun verifyDomHealthOrReload(view: WebView, fallbackUrl: String? = null, delayMs: Long = 350L) {
        view.postDelayed({
            if (isFinishing || isDestroyed || !isForeground || view !== webViewOrNull) return@postDelayed
            if (!initialLoadComplete || webClients.mainFrameLoadFailed) return@postDelayed
            checkAppRootHealthy(view) { healthy ->
                if (healthy) {
                    domHealthReloadScheduled = false
                } else if (!domHealthReloadScheduled && !isFinishing && !isDestroyed && isForeground && view === webViewOrNull) {
                    domHealthReloadScheduled = true
                    val target = fallbackUrl ?: view.url
                        ?.takeIf { isHomeOriginUrl(it) }
                        ?: SiteConfig.HOME_URL
                    Log.w(TAG, "Self-healing empty #app-root by reloading $target")
                    ensureProxyReadyThen(fallbackUrlForAutoClash = target) {
                        reloadWithSplash(view, target)
                    }
                }
            }
        }, delayMs)
    }

    /** Extracts Quick-Ask overlay / widget / RemoteInput prompt and refreshes the notification banner. */
    private var lastQuickAskFingerprint: String? = null
    private var lastQuickAskConsumedAtMs: Long = 0L

    @Suppress("DEPRECATION")
    private fun consumeQuickAskIntent(
        intent: Intent?,
        prewarmPageUsable: Boolean = false,
        adoptedTrackBHandoff: WebViewPrewarmer.PendingChooserHandOff? = null,
    ): Boolean {
        val target = intent ?: return false
        if (target.action != LocalNotifier.ACTION_QUICK_ASK) return false
        // Never replay a saved ACTION_QUICK_ASK base intent when Android relaunches the task from Recents!
        if ((target.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            Log.i(TAG, "Ignored ACTION_QUICK_ASK replayed from Recents history")
            target.action = null
            target.removeExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN)
            target.removeExtra(LocalNotifier.EXTRA_SUBMIT_ID)
            target.removeExtra(LocalNotifier.EXTRA_DIRECT_PROMPT)
            return false
        }
        val token = target.getStringExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN)
        target.removeExtra(LocalNotifier.EXTRA_INTERNAL_TOKEN)
        if (token.isNullOrBlank() || token != getOrCreateInternalIntentToken()) {
            Log.w(TAG, "Rejected unauthenticated ACTION_QUICK_ASK intent")
            target.action = null
            return false
        }
        val submitId = target.getStringExtra(LocalNotifier.EXTRA_SUBMIT_ID)?.trim().orEmpty()
        target.removeExtra(LocalNotifier.EXTRA_SUBMIT_ID)
        if (submitId.isNotEmpty() && submitId == getLastConsumedQuickAskId()) {
            Log.i(TAG, "Ignored already-consumed ACTION_QUICK_ASK submitId=$submitId")
            target.action = null
            target.data = null
            target.clipData = null
            target.removeExtra(LocalNotifier.EXTRA_DIRECT_PROMPT)
            return false
        }
        val remoteReply = RemoteInput.getResultsFromIntent(target)
            ?.getCharSequence(LocalNotifier.KEY_QUICK_ASK_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()
        val directPrompt = target.getStringExtra(LocalNotifier.EXTRA_DIRECT_PROMPT)?.trim().orEmpty()
        val reply = remoteReply.ifEmpty { directPrompt }
        val mountMcp = target.getBooleanExtra(LocalNotifier.EXTRA_MOUNT_MCP, false)
        val autoFocus = target.getBooleanExtra(LocalNotifier.EXTRA_AUTO_FOCUS, false)
        val autoSend = target.getBooleanExtra(LocalNotifier.EXTRA_AUTO_SEND, false) && reply.isNotEmpty()
        val widgetAction = target.getStringExtra(LocalNotifier.EXTRA_WIDGET_ACTION)
            ?.takeIf { it == LocalNotifier.WIDGET_ACTION_ATTACH || it == LocalNotifier.WIDGET_ACTION_VOICE }
        val targetMode = ModelCatalogStore.sanitizeMode(target.getStringExtra(LocalNotifier.EXTRA_TARGET_MODE))
        val targetModel = ModelCatalogStore.sanitizeName(target.getStringExtra(LocalNotifier.EXTRA_TARGET_MODEL))
        val targetThinking = ModelCatalogStore.sanitizeName(target.getStringExtra(LocalNotifier.EXTRA_TARGET_THINKING))
        var preuploadedCount = target.getIntExtra(LocalNotifier.EXTRA_PREUPLOADED_COUNT, 0).coerceAtLeast(0)
        val fallbackClipOnly = target.getBooleanExtra(LocalNotifier.EXTRA_FALLBACK_CLIP_ONLY, false)
        val remainingAttachUris = target.getParcelableArrayListExtra<android.net.Uri>(LocalNotifier.EXTRA_REMAINING_ATTACH_URIS)
            ?.toList().orEmpty()
        val fallbackAllUris = target.getParcelableArrayListExtra<android.net.Uri>(LocalNotifier.EXTRA_FALLBACK_ALL_ATTACH_URIS)
            ?.toList().orEmpty()
        val attachUris = mutableListOf<android.net.Uri>()
        if (fallbackClipOnly) {
            attachUris.addAll(remainingAttachUris)
        } else {
            val clip = target.clipData
            if (clip != null && clip.itemCount > 0) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { attachUris.add(it) }
                }
            } else {
                target.data?.let { attachUris.add(it) }
            }
        }
        if (preuploadedCount > 0 && !prewarmPageUsable) {
            // Prewarmed page was reloaded / discarded / proxy-drifted before handoff: fall back to full attachment list!
            Log.w(TAG, "Prewarmed page unusable at Quick-Ask handoff; falling back to ${fallbackAllUris.size} full attachment(s)")
            preuploadedCount = 0
            if (fallbackAllUris.isNotEmpty()) {
                attachUris.clear()
                attachUris.addAll(fallbackAllUris)
            }
        }
        target.action = null
        target.data = null
        target.clipData = null
        target.removeExtra(LocalNotifier.EXTRA_DIRECT_PROMPT)
        target.removeExtra(LocalNotifier.EXTRA_MOUNT_MCP)
        target.removeExtra(LocalNotifier.EXTRA_AUTO_FOCUS)
        target.removeExtra(LocalNotifier.EXTRA_AUTO_SEND)
        target.removeExtra(LocalNotifier.EXTRA_WIDGET_ACTION)
        target.removeExtra(LocalNotifier.EXTRA_PREUPLOADED_COUNT)
        target.removeExtra(LocalNotifier.EXTRA_FALLBACK_CLIP_ONLY)
        target.removeExtra(LocalNotifier.EXTRA_REMAINING_ATTACH_URIS)
        target.removeExtra(LocalNotifier.EXTRA_FALLBACK_ALL_ATTACH_URIS)
        target.removeExtra(LocalNotifier.EXTRA_TARGET_MODE)
        target.removeExtra(LocalNotifier.EXTRA_TARGET_MODEL)
        target.removeExtra(LocalNotifier.EXTRA_TARGET_THINKING)

        // Persist consumed submitId (survives process death / Recents replay) + short-window content dedup.
        if (submitId.isNotEmpty()) {
            setLastConsumedQuickAskId(submitId)
        }
        val nowMs = SystemClock.elapsedRealtime()
        val fp = "$reply|$mountMcp|$autoSend|${widgetAction.orEmpty()}|${attachUris.joinToString(",")}|$preuploadedCount|$targetMode|$targetModel|$targetThinking"
        if (fp == lastQuickAskFingerprint && nowMs - lastQuickAskConsumedAtMs < 3_000L) {
            Log.i(TAG, "Suppressed duplicate ACTION_QUICK_ASK within 3s window")
            return false
        }
        lastQuickAskFingerprint = fp
        lastQuickAskConsumedAtMs = nowMs

        val hasAnyAttach = attachUris.isNotEmpty() || preuploadedCount > 0
        if (reply.isNotEmpty() || mountMcp || autoFocus || widgetAction != null || hasAnyAttach) {
            share.cancelOverlayStaging()
            pendingQuickAskText = reply.take(8_000)
            pendingQuickAskMountMcp = mountMcp
            pendingQuickAskAutoFocus = autoFocus && !autoSend && widgetAction == null && !hasAnyAttach
            pendingQuickAskAutoSend = autoSend && widgetAction == null
            pendingQuickAskAction = widgetAction
            pendingQuickAskAttachReady = false
            pendingQuickAskAttachCount = attachUris.size
            pendingQuickAskAttachLoading = attachUris.isNotEmpty()
            pendingQuickAskPreuploadedCount = preuploadedCount
            pendingQuickAskMode = targetMode.ifEmpty { null }
            pendingQuickAskModel = targetModel.ifEmpty { null }
            pendingQuickAskThinking = targetThinking.ifEmpty { null }
            pendingQuickAskFallbackAttachUris = if (preuploadedCount > 0) fallbackAllUris else emptyList()
            if (attachUris.isNotEmpty()) {
                // SF-04: Track B single-attachment fast path — reuse the already-armed handoff directly
                // instead of re-compressing a no-lastModified WeChat/QQ URI and blowing past the 8s TTL!
                if (prewarmPageUsable && adoptedTrackBHandoff != null && attachUris.size == 1 && preuploadedCount == 0) {
                    Log.i(TAG, "consumeQuickAskIntent: reusing Track B armed handoff (${adoptedTrackBHandoff.displayName}), skipping duplicate staging")
                    pendingQuickAskAttachLoading = false
                    pendingQuickAskAttachReady = true
                } else {
                    share.stageOverlayFiles(attachUris) { ok ->
                        pendingQuickAskAttachLoading = false
                        pendingQuickAskAttachReady = ok
                        if (initialLoadComplete && isForeground && !isWebViewPaused && !timersPaused) {
                            webViewOrNull?.let { dispatchPendingQuickAskIfHealthy(it) }
                        }
                    }
                }
            }
        }
        // Re-post immediately so Android clears any RemoteInput spinner on the notification banner.
        LocalNotifier.syncQuickAskBanner(this, force = true)
        return true
    }

    /** Delivers a queued Quick-Ask prompt / attachment / composer action / user-confirmed send into Gemini. */
    internal fun dispatchPendingQuickAsk() {
        if (pendingQuickAskAttachLoading) return
        if (!initialLoadComplete || webClients.mainFrameLoadFailed || pendingAutoClashUrl != null) return
        val text = pendingQuickAskText
        val mountMcp = pendingQuickAskMountMcp
        val autoFocus = pendingQuickAskAutoFocus
        val autoSend = pendingQuickAskAutoSend
        val widgetAction = pendingQuickAskAction
        val hasAttach = pendingQuickAskAttachReady
        val expectedNewAttachCount = if (hasAttach) pendingQuickAskAttachCount.coerceAtLeast(1) else 0
        val preuploadedCount = pendingQuickAskPreuploadedCount
        val targetMode = pendingQuickAskMode
        val targetModel = pendingQuickAskModel
        val targetThinking = pendingQuickAskThinking
        val hasFallbackAttach = pendingQuickAskFallbackAttachUris.isNotEmpty()
        if (text == null && !mountMcp && !autoFocus && widgetAction == null && !hasAttach && preuploadedCount <= 0) return
        val view = webViewOrNull ?: return
        if (isFinishing || isDestroyed) return
        if (!isHomeOriginUrl(view.url)) return

        val hadActiveProbe = mainCatalogProbeActive
        mainCatalogProbeActive = false
        pendingQuickAskText = null
        pendingQuickAskMountMcp = false
        pendingQuickAskAutoFocus = false
        pendingQuickAskAutoSend = false
        pendingQuickAskAction = null
        pendingQuickAskAttachReady = false
        pendingQuickAskAttachCount = 0
        pendingQuickAskPreuploadedCount = 0
        pendingQuickAskMode = null
        pendingQuickAskModel = null
        pendingQuickAskThinking = null
        pendingQuickAskFallbackAttachUris = emptyList()
        share.markShareActive()
        if (isSafeModeEnabled()) {
            val hadAttach = hasAttach || preuploadedCount > 0 || hasFallbackAttach
            share.clearOverlayLocalFiles()
            if (widgetAction != null) {
                Toast.makeText(this, "安全模式已停用快捷注入，请直接在页面操作", Toast.LENGTH_LONG).show()
                return
            }
            val safeText = (text ?: "").trim()
            if (safeText.isNotEmpty()) {
                copyShareToClipboard(safeText)
            }
            if (safeText.isNotEmpty() || autoFocus) {
                share.settleComposerAfterAutoAttach()
            }
            if (safeText.isNotEmpty() && hadAttach) {
                Toast.makeText(this, "安全模式：文本已复制，请粘贴并点 + 号附加文件", Toast.LENGTH_LONG).show()
            } else if (hadAttach) {
                Toast.makeText(this, "安全模式：请点页面 + 号附加文件", Toast.LENGTH_LONG).show()
            } else if (safeText.isNotEmpty()) {
                Toast.makeText(this, "安全模式：内容已复制到剪贴板，请直接粘贴发送", Toast.LENGTH_LONG).show()
            } else if (mountMcp) {
                Toast.makeText(this, "安全模式已停用快捷注入，请直接在页面操作", Toast.LENGTH_LONG).show()
            }
            return
        }
        // Ensure the latest custom MCP connector name is pushed to JS before any prefill/mount runs.
        syncRuntimeStateToWebView(view, force = true)

        if (widgetAction != null) {
            val jsAction = JSONObject.quote(widgetAction)
            val abortProbeJs = if (hadActiveProbe) {
                "try{window.__geminiAbortModelProbe&&window.__geminiAbortModelProbe(true);}catch(e){}"
            } else {
                ""
            }
            view.evaluateJavascript(
                "${abortProbeJs}try{window.__geminiTriggerComposerAction&&window.__geminiTriggerComposerAction($jsAction)}catch(e){}",
                null,
            )
            return
        }

        val effectiveTargetMode = if (targetMode.isNullOrEmpty() && hadActiveProbe) {
            ModelCatalogStore.load(this).let { if (it.hasTaskMode) it.currentMode else ModelCatalog.MODE_CHAT }
        } else {
            targetMode
        }
        val jsText = JSONObject.quote(text ?: "")
        val jsMount = if (mountMcp) "true" else "false"
        val jsFocus = if (autoFocus) "true" else "false"
        val jsSend = if (autoSend) "true" else "false"
        val jsTargetModel = JSONObject.quote(targetModel ?: "")
        val jsTargetThinking = JSONObject.quote(targetThinking ?: "")
        val jsTargetMode = JSONObject.quote(effectiveTargetMode ?: "")

        if (hasAttach) {
            share.pumpOverlayFilesToWebView { pumped ->
                if (isFinishing || isDestroyed) return@pumpOverlayFilesToWebView
                val targetView = webViewOrNull ?: return@pumpOverlayFilesToWebView
                val jsHasPumped = if (pumped) "true" else "false"
                targetView.evaluateJavascript(
                    "try{window.__geminiPrefillPrompt&&window.__geminiPrefillPrompt($jsText,$jsMount,$jsFocus,$jsSend,true,$jsHasPumped,$preuploadedCount,$jsTargetModel,$jsTargetThinking,$jsTargetMode,$expectedNewAttachCount)}catch(e){}",
                    null,
                )
            }
            return
        }

        view.evaluateJavascript(
            "try{window.__geminiPrefillPrompt&&window.__geminiPrefillPrompt($jsText,$jsMount,$jsFocus,$jsSend,false,false,$preuploadedCount,$jsTargetModel,$jsTargetThinking,$jsTargetMode,0)}catch(e){}",
            null,
        )
        if (autoFocus && !autoSend && !hasAttach && preuploadedCount <= 0) {
            view.postDelayed({
                if (isFinishing || isDestroyed || !isForeground) return@postDelayed
                try {
                    view.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                } catch (_: Throwable) {
                }
            }, 320L)
        }
    }

    internal fun onJsOverlayUploadFailed(reason: String) {
        if (isFinishing || isDestroyed) return
        Log.w(TAG, "Quick-Ask overlay upload fallback failed: $reason")
        Toast.makeText(this, "未能自动打开文件上传入口，请点页面 + 号手动附加文件", Toast.LENGTH_LONG).show()
    }

    internal fun onJsPreuploadStreamDone(uploadKey: Long, ok: Boolean, detail: String) {
        if (isFinishing || isDestroyed) return
        Log.i(TAG, "MainActivity stream preupload ack key=$uploadKey ok=$ok detail=$detail")
    }

    internal fun onJsMcpMountDegraded() {
        if (isFinishing || isDestroyed) return
        Log.w(TAG, "MCP connector auto-mount degraded; aborted auto-send to protect draft")
        Toast.makeText(this, "MCP 连接器未能自动挂载，已中止自动发送，请确认后手动发送", Toast.LENGTH_LONG).show()
    }

    internal fun onJsRequestNativeTapAt(cssX: Float, cssY: Float) {
        if (isSafeModeEnabled() || isFinishing || isDestroyed) return
        if (!fileChooser.hasArmedAdoptedUri() && !share.store.snapshot().hasFiles) {
            Log.w(TAG, "onJsRequestNativeTapAt: blocked (no armed adopted URI or pending shared files)")
            return
        }
        val wv = webViewOrNull ?: return
        val density = wv.resources.displayMetrics.density
        val coords = WebViewPrewarmer.computeMotionEventCoords(cssX, cssY, density, wv.width, wv.height)
        if (coords == null) {
            Log.w(
                TAG,
                "onJsRequestNativeTapAt: coords out of bounds (css=$cssX,$cssY density=$density view=${wv.width}x${wv.height})",
            )
            return
        }
        val (px, py) = coords
        Log.i(TAG, "onJsRequestNativeTapAt: dispatching native tap at px=($px, $py) css=($cssX, $cssY) view=${wv.width}x${wv.height}")
        val downTime = SystemClock.uptimeMillis()
        var downEvent: MotionEvent? = null
        try {
            downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
            wv.dispatchTouchEvent(downEvent)
        } catch (t: Throwable) {
            Log.w(TAG, "onJsRequestNativeTapAt: ACTION_DOWN failed", t)
            return
        } finally {
            downEvent?.recycle()
        }
        wv.postDelayed({
            if (isFinishing || isDestroyed || webViewOrNull !== wv) return@postDelayed
            var upEvent: MotionEvent? = null
            try {
                upEvent = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, px, py, 0)
                wv.dispatchTouchEvent(upEvent)
            } catch (t: Throwable) {
                Log.w(TAG, "onJsRequestNativeTapAt: ACTION_UP failed", t)
            } finally {
                upEvent?.recycle()
            }
        }, 35L)
    }

    /**
     * Returns true when [intent] is the launcher shortcut "发起新对话" and clears its
     * action so the next recreation cannot replay it.
     */
    private fun consumeNewChatAction(intent: Intent?): Boolean {
        val target = intent ?: return false
        if (target.action != ACTION_NEW_CHAT) return false
        target.action = null
        return true
    }

    /** Returns a validated recent-conversation URL when launched from a dynamic shortcut. */
    private fun consumeOpenChatUrl(intent: Intent?): String? {
        val target = intent ?: return null
        if (target.action != ACTION_OPEN_CHAT) return null
        val url = target.getStringExtra(EXTRA_CHAT_URL)
        target.action = null
        target.removeExtra(EXTRA_CHAT_URL)
        return url?.takeIf { RecentShortcuts.isValidChatUrl(it) }
    }

    private fun unregisterVpnWaitCallback() {
        val cb = vpnWaitCallback ?: return
        vpnWaitCallback = null
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
    }

    private fun startWaitingForAutoClashVpn() {
        val token = ++postClashPollToken
        unregisterVpnWaitCallback()
        if (ClashAutoBridge.isVpnActive(this)) {
            onAutoClashVpnReady(token)
            return
        }
        // Instant event-driven callback the exact millisecond tun0 comes online (API 21+).
        // Must remove NET_CAPABILITY_NOT_VPN (added by default by Builder) or VPN networks never match!
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        mainHandler.post { onAutoClashVpnReady(token) }
                    }
                }
                cm.registerNetworkCallback(req, cb)
                vpnWaitCallback = cb
            }
        }
        // Fast 150ms fallback poll in case an OEM delays NetworkCallback delivery for VPN interfaces.
        schedulePostClashReload(attempt = 0, token = token)
    }

    private fun onAutoClashVpnReady(token: Int) {
        if (isFinishing || isDestroyed || token != postClashPollToken) return
        val nextToken = ++postClashPollToken
        unregisterVpnWaitCallback()
        // Short 180ms grace for Clash Meta DNS + route table warmup (with 1 silent auto-retry safety net).
        mainHandler.postDelayed({
            if (isFinishing || isDestroyed || nextToken != postClashPollToken) return@postDelayed
            if (!isForeground) {
                // User switched away while Clash was booting: keep pendingAutoClashUrl so next onStart()
                // loads immediately without restarting 60fps splash animations or loading in background!
                return@postDelayed
            }
            webClients.dismissOfflineDialog()
            val deferredUrl = pendingAutoClashUrl
            pendingAutoClashUrl = null
            autoClashSilentRetried = false
            clashAutoStartGraceUntilMs = SystemClock.elapsedRealtime() + 4_000L
            val view = webViewOrNull
            if (view != null && (deferredUrl != null || !initialLoadComplete || webClients.mainFrameLoadFailed)) {
                initialLoadComplete = false
                webClients.mainFrameLoadFailed = false
                if (::loadingScreen.isInitialized) {
                    loadingScreen.overlay.visibility = View.VISIBLE
                    loadingScreen.startLogoAnimation()
                }
                val target = deferredUrl ?: view.url
                    ?.takeIf { isHomeOriginUrl(it) }
                    ?: SiteConfig.HOME_URL
                view.loadSiteUrl(target)
            }
        }, 180L)
    }

    private fun schedulePostClashReload(attempt: Int, token: Int) {
        if (isFinishing || isDestroyed || token != postClashPollToken) return
        if (attempt >= 50) {
            // Safety valve (~7.5s): never hang forever on splash if VPN failed to come up.
            unregisterVpnWaitCallback()
            if (!isForeground) return
            val fallbackUrl = pendingAutoClashUrl
            pendingAutoClashUrl = null
            clashAutoStartGraceUntilMs = 0L
            val view = webViewOrNull
            if (view != null && (fallbackUrl != null || !initialLoadComplete || webClients.mainFrameLoadFailed)) {
                webClients.mainFrameLoadFailed = false
                view.loadSiteUrl(fallbackUrl ?: SiteConfig.HOME_URL)
            }
            return
        }
        mainHandler.postDelayed({
            if (isFinishing || isDestroyed || token != postClashPollToken) return@postDelayed
            if (ClashAutoBridge.isVpnActive(this)) {
                onAutoClashVpnReady(token)
            } else {
                schedulePostClashReload(attempt + 1, token)
            }
        }, 150L)
    }

    private fun finalizeBackgroundPause() {
        mainHandler.removeCallbacks(pauseFallbackRunnable)
        bgWatchUntilMs = 0L
        if (isForeground || isDestroyed) return
        if (!isWebViewPaused) {
            isWebViewPaused = true
            try {
                webViewOrNull?.onPause()
                popups.pauseAll()
            } catch (t: Throwable) {
                Log.w(TAG, "finalizeBackgroundPause failed", t)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isForeground = true
        bgLifecycleEpoch++
        bgWatchUntilMs = 0L
        if (pendingBgProbeAfterReload) {
            pendingBgProbeAfterReload = false
            initialCatalogProbeRunnable?.let { mainHandler.removeCallbacks(it) }
            initialCatalogProbeRunnable = null
        }
        // Defer non-critical Binder IPC (notifications & widget sync) until after the first UI frame draws.
        Looper.myQueue().addIdleHandler {
            if (!isFinishing && !isDestroyed && isForeground) {
                LocalNotifier.cancelAll(this)
                LocalNotifier.syncQuickAskBanner(this)
                GeminiWidgetProvider.refreshAll(this)
                RecentShortcuts.recordVisit(this, null, null)
            }
            false
        }
        mainHandler.removeCallbacks(pauseFallbackRunnable)
        mainHandler.removeCallbacks(pauseTimersRunnable)
        bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
        bgProbeRepauseRunnable = null

        val resumeWebViewAndTimers = {
            if (!isFinishing && !isDestroyed && isForeground) {
                try {
                    popups.resumeAll()
                } catch (t: Throwable) {
                    Log.w(TAG, "onStart popups resume failed", t)
                }
                if (isWebViewPaused) {
                    isWebViewPaused = false
                    try {
                        webViewOrNull?.onResume()
                    } catch (t: Throwable) {
                        Log.w(TAG, "onStart webView resume failed", t)
                    }
                }
                if (timersPaused) {
                    try {
                        webViewOrNull?.resumeTimers()
                    } catch (t: Throwable) {
                        Log.w(TAG, "resumeTimers failed", t)
                    }
                    timersPaused = false
                }
                if (!initialLoadComplete && ::loadingScreen.isInitialized && loadingScreen.overlay.visibility == View.VISIBLE) {
                    loadingScreen.startLogoAnimation()
                }
                applyRendererPriority(foreground = true)
                webViewOrNull?.let { view ->
                    syncRuntimeStateToWebView(view)
                    if (initialLoadComplete && (pendingQuickAskText != null || pendingQuickAskMountMcp || pendingQuickAskAutoFocus || pendingQuickAskAction != null || pendingQuickAskAttachReady || pendingQuickAskPreuploadedCount > 0)) {
                        view.postDelayed({ dispatchPendingQuickAskIfHealthy(view) }, 140L)
                    } else if (initialLoadComplete) {
                        verifyDomHealthOrReload(view, delayMs = 400L)
                    }
                }
                if (mainCatalogProbeActive && !hasPendingQuickAsk()) {
                    mainCatalogProbeActive = false
                    webViewOrNull?.evaluateJavascript(
                        "try{window.__geminiAbortModelProbe&&window.__geminiAbortModelProbe(true);}catch(e){}",
                        null,
                    )
                }
                if (webClients.mainFrameLoadFailed &&
                    !hasPendingQuickAsk() &&
                    !appPrefs.getBoolean(PREF_PENDING_RELOAD, false)
                ) {
                    webClients.showOfflineDialog()
                }
            }
        }

        if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
            EmbeddedProxyManager.cancelIdleStop()
            if (!EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()) {
                // Rebind ProxyController BEFORE waking paused WebView/timers so SPA heartbeats never hit a dead port!
                EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = true) { ok ->
                    if (!ok && !isFinishing && !isDestroyed) {
                        EmbeddedProxyManager.clearWebViewProxy { resumeWebViewAndTimers() }
                    } else {
                        resumeWebViewAndTimers()
                    }
                }
            } else {
                resumeWebViewAndTimers()
            }
        } else {
            // If user switched to external VPN or disabled embedded core, release local core & proxy override cleanly.
            val hadEmbedded = EmbeddedProxyManager.isRunning() || EmbeddedProxyManager.isWebViewProxyApplied
            if (hadEmbedded) {
                EmbeddedProxyManager.stopNow(applicationContext, clearWebView = true) {
                    resumeWebViewAndTimers()
                }
            } else {
                resumeWebViewAndTimers()
            }
            val clashJustStarted = ClashAutoBridge.maybeStartOnForeground(this)
            if (clashJustStarted || pendingAutoClashUrl != null) {
                clashAutoStartGraceUntilMs = SystemClock.elapsedRealtime() + 8_500L
                startWaitingForAutoClashVpn()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        isForeground = false
        val stopEpoch = ++bgLifecycleEpoch
        // Leaving the app invalidates pending shared files so they can never
        // silently hijack a later file-picker invocation — EXCEPT during an active
        // auto-Clash startup / Quick-Ask overlay handoff (ExternalControlActivity briefly covers us).
        if (!isWaitingForAutoClash() && !pendingQuickAskAttachReady && !pendingQuickAskAttachLoading) {
            share.clearPendingFilesOnly(preserveIfSafeModeValid = isSafeModeEnabled())
        }
        if (::loadingScreen.isInitialized) loadingScreen.onStop()
        applyRendererPriority(foreground = false)
        val view = webViewOrNull
        val allowBgWatch = !isSafeModeEnabled() && !isEffectivePowerSaver() && isBackgroundNotifyEnabled() && LocalNotifier.hasPermission(this)
        // Schedule default idle core stop unconditionally BEFORE evaluateJavascript so even if view == null,
        // JS throws, or user backgrounds within <80ms warmup, the core never stays alive forever.
        EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
        // Schedule fallback timer freeze BEFORE evaluateJavascript so async/sync callback always wins cleanly.
        mainHandler.removeCallbacks(pauseTimersRunnable)
        val defaultFreezeDelay = if (isEffectivePowerSaver() || isSafeModeEnabled()) POWER_SAVER_FREEZE_DELAY_MS else BACKGROUND_FREEZE_DELAY_MS
        mainHandler.postDelayed(pauseTimersRunnable, defaultFreezeDelay)
        if (view != null) {
            mainHandler.removeCallbacks(pauseFallbackRunnable)
            val pauseFallbackMs = if (allowBgWatch) BACKGROUND_WATCH_PROBE_FALLBACK_MS else BACKGROUND_PAUSE_FALLBACK_MS
            mainHandler.postDelayed(pauseFallbackRunnable, pauseFallbackMs)
            try {
                lastSyncedActive = false
                val script = if (allowBgWatch) {
                    "window.__geminiOnBackground?window.__geminiOnBackground():(window.__geminiSetActive&&window.__geminiSetActive(false),false)"
                } else {
                    "window.__geminiSetActive&&window.__geminiSetActive(false);false"
                }
                view.evaluateJavascript(script) { raw ->
                    if (isForeground || isDestroyed || stopEpoch != bgLifecycleEpoch) return@evaluateJavascript
                    if (allowBgWatch && raw == "true") {
                        // Gemini is actively streaming a reply: keep watching up to 25s for completion/MCP prompt, then freeze.
                        bgWatchUntilMs = SystemClock.elapsedRealtime() + BACKGROUND_WATCH_MAX_MS
                        mainHandler.removeCallbacks(pauseFallbackRunnable)
                        mainHandler.postDelayed(pauseFallbackRunnable, BACKGROUND_WATCH_MAX_MS)
                        mainHandler.removeCallbacks(pauseTimersRunnable)
                        mainHandler.postDelayed(pauseTimersRunnable, BACKGROUND_WATCH_MAX_MS + 1_500L)
                        if (EmbeddedProxyManager.isRunning()) {
                            EmbeddedProxyManager.scheduleIdleStop(BACKGROUND_WATCH_MAX_MS + EMBEDDED_IDLE_STOP_MS)
                        }
                    } else {
                        // Idle in background: freeze WebView immediately and pause JS timers in 2s for 0% standby CPU.
                        bgWatchUntilMs = 0L
                        finalizeBackgroundPause()
                        mainHandler.removeCallbacks(pauseTimersRunnable)
                        mainHandler.postDelayed(pauseTimersRunnable, IDLE_BACKGROUND_FREEZE_DELAY_MS)
                        if (EmbeddedProxyManager.isRunning()) {
                            EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "notify background state failed", t)
                finalizeBackgroundPause()
            }
        } else {
            finalizeBackgroundPause()
        }
    }

    /** Called by [WebAppBridge.onBackgroundEvent] on the UI thread when a reply finishes or MCP prompt opens in background. */
    internal fun onBackgroundEventReceived(kind: String) {
        if (isForeground || isFinishing || isDestroyed) return
        bgWatchUntilMs = 0L
        bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
        bgProbeRepauseRunnable = null
        LocalNotifier.notifyBackgroundEvent(this, kind)
        // Once notified, immediately pause WebView + timers to conserve battery.
        finalizeBackgroundPause()
        mainHandler.removeCallbacks(pauseTimersRunnable)
        pauseTimersRunnable.run()
    }

    /**
     * Called when the main WebView finishes a Gemini-home page load (or adopts a pre-warmed page):
     * hands a background failed-load recovery reload over to the silent catalog probe, otherwise
     * runs the normal foreground first-launch probe scheduling.
     */
    internal fun onMainPageFinishedForCatalogProbe(view: WebView, url: String?) {
        if (pendingBgProbeAfterReload && isHomeOriginUrl(url) && !webClients.mainFrameLoadFailed) {
            pendingBgProbeAfterReload = false
            initialCatalogProbeScheduled = false
            initialCatalogProbeRunnable?.let { mainHandler.removeCallbacks(it) }
            val task = Runnable {
                initialCatalogProbeRunnable = null
                if (!isFinishing && !isDestroyed && !hasPendingQuickAsk() &&
                    isHomeOriginUrl(webViewOrNull?.url) && !webClients.mainFrameLoadFailed
                ) {
                    runSilentCatalogProbe(fromQuickAsk = true, force = true)
                }
            }
            initialCatalogProbeRunnable = task
            mainHandler.postDelayed(task, 650L)
            return
        }
        scheduleInitialModelCatalogProbeIfNeeded(view, url)
    }

    /**
     * Schedules a one-shot silent model-catalog probe ~1.2s after the Gemini home page finishes
     * loading, ONLY when the persisted chat catalog is still empty (first launch / cleared data).
     */
    internal fun scheduleInitialModelCatalogProbeIfNeeded(view: WebView, url: String?) {
        if (isFinishing || isDestroyed || initialCatalogProbeScheduled) return
        if (isSafeModeEnabled()) return
        if (!isHomeOriginUrl(url)) return
        if (view !== webViewOrNull) return
        if (ModelCatalogStore.load(this).chat.models.isNotEmpty()) return
        initialCatalogProbeScheduled = true
        initialCatalogProbeRunnable?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            initialCatalogProbeRunnable = null
            if (isFinishing || isDestroyed) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            if (!isForeground) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            val live = webViewOrNull
            if (live == null) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            if (!isHomeOriginUrl(live.url)) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            if (webClients.mainFrameLoadFailed) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            if (ModelCatalogStore.load(this).chat.models.isNotEmpty()) {
                initialCatalogProbeScheduled = false
                return@Runnable
            }
            runSilentCatalogProbe(fromQuickAsk = false, force = false)
        }
        initialCatalogProbeRunnable = task
        mainHandler.postDelayed(task, INITIAL_CATALOG_PROBE_DELAY_MS)
    }

    /** Called by [WebAppBridge.onModelCatalogSynced] when the offscreen probe reported completion. */
    internal fun onMainCatalogProbeCompleted(restored: Boolean) {
        mainCatalogProbeActive = false
        if (!isForeground && !isFinishing && !isDestroyed && bgProbeRepauseRunnable != null && !pendingBgProbeAfterReload) {
            val runnable = bgProbeRepauseRunnable ?: return
            mainHandler.removeCallbacks(runnable)
            val watchRem = (bgWatchUntilMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            val delayMs = if (watchRem > 0L) watchRem else if (restored) 300L else 800L
            mainHandler.postDelayed(runnable, delayMs)
        }
    }

    /**
     * Safety net re-pause after a background failed-load recovery reload: cancels pending
     * background freeze timers and schedules the background probe repause watchdog.
     */
    private fun scheduleBgRepauseFallback() {
        mainHandler.removeCallbacks(pauseFallbackRunnable)
        mainHandler.removeCallbacks(pauseTimersRunnable)
        bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
        val repause = Runnable {
            bgProbeRepauseRunnable = null
            if (!isForeground && !isFinishing && !isDestroyed) {
                val live = webViewOrNull
                if (live != null) {
                    if (!isWebViewPaused) {
                        isWebViewPaused = true
                        try {
                            live.onPause()
                        } catch (t: Throwable) {
                            Log.w(TAG, "bg reload recovery repause onPause failed", t)
                        }
                    }
                    if (!timersPaused) {
                        try {
                            live.pauseTimers()
                            timersPaused = true
                        } catch (t: Throwable) {
                            Log.w(TAG, "bg reload recovery repause pauseTimers failed", t)
                        }
                    }
                }
                mainCatalogProbeActive = false
                bgWatchUntilMs = 0L
                if (!com.webmini.app.webview.UpdateChecker.isDownloading() &&
                    EmbeddedProxyManager.isRunning() &&
                    !QuickAskOverlayActivity.isCurrentlyForeground
                ) {
                    EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
                }
            }
        }
        bgProbeRepauseRunnable = repause
        val watchRem = (bgWatchUntilMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        mainHandler.postDelayed(repause, maxOf(BG_PROBE_REPAUSE_MS, watchRem))
    }

    /**
     * Runs a silent offscreen model-catalog probe against the live main WebView.
     * - Foreground (first-load auto-fill): probes without touching pause/timer state and aborts on real user input.
     * - Background (widget request): safely wakes the paused WebView/timers and re-pauses after an 11.5s fallback
     *   (removed in onStart() the moment the user returns to the foreground).
     */
    internal fun runSilentCatalogProbe(fromQuickAsk: Boolean, force: Boolean) {
        if (isFinishing || isDestroyed) return
        if (isSafeModeEnabled()) return
        val view = webViewOrNull ?: return
        if (!isHomeOriginUrl(view.url) || webClients.mainFrameLoadFailed) return
        val forceJs = if (force || fromQuickAsk) "true" else "false"
        if (isForeground) {
            mainCatalogProbeActive = true
            val abortJs = if (fromQuickAsk) "false" else "true"
            try {
                view.evaluateJavascript(
                    "try{window.__geminiProbeModelCatalog&&window.__geminiProbeModelCatalog(true,{force:$forceJs,allowCrossTab:true,abortOnUserInput:$abortJs});}catch(e){}",
                    null,
                )
            } catch (t: Throwable) {
                mainCatalogProbeActive = false
                Log.w(TAG, "fg catalog probe evaluateJavascript failed", t)
            }
            return
        }

        val scheduleBgRepause: () -> Unit = {
            bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
            val repause = Runnable {
                bgProbeRepauseRunnable = null
                if (!isForeground && !isFinishing && !isDestroyed) {
                    val live = webViewOrNull
                    if (live != null) {
                        if (!isWebViewPaused) {
                            isWebViewPaused = true
                            try {
                                live.onPause()
                            } catch (t: Throwable) {
                                Log.w(TAG, "bg catalog probe repause onPause failed", t)
                            }
                        }
                        if (!timersPaused) {
                            try {
                                live.pauseTimers()
                                timersPaused = true
                            } catch (t: Throwable) {
                                Log.w(TAG, "bg catalog probe repause pauseTimers failed", t)
                            }
                        }
                    }
                    mainCatalogProbeActive = false
                    bgWatchUntilMs = 0L
                    if (!com.webmini.app.webview.UpdateChecker.isDownloading() &&
                        EmbeddedProxyManager.isRunning() &&
                        !QuickAskOverlayActivity.isCurrentlyForeground
                    ) {
                        EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
                    }
                }
            }
            bgProbeRepauseRunnable = repause
            val watchRem = (bgWatchUntilMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            mainHandler.postDelayed(repause, maxOf(BG_PROBE_REPAUSE_MS, watchRem))
        }

        val wakeAndProbe: () -> Unit = {
            mainHandler.removeCallbacks(pauseFallbackRunnable)
            mainHandler.removeCallbacks(pauseTimersRunnable)
            bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
            bgProbeRepauseRunnable = null
            if (isWebViewPaused) {
                try {
                    view.onResume()
                } catch (t: Throwable) {
                    Log.w(TAG, "bg catalog probe webView resume failed", t)
                }
                isWebViewPaused = false
            }
            if (timersPaused) {
                try {
                    view.resumeTimers()
                } catch (t: Throwable) {
                    Log.w(TAG, "bg catalog probe resumeTimers failed", t)
                }
                timersPaused = false
            }
            mainCatalogProbeActive = true
            try {
                view.evaluateJavascript(
                    "try{window.__geminiProbeModelCatalog&&window.__geminiProbeModelCatalog(true,{force:$forceJs,allowCrossTab:true,abortOnUserInput:false});}catch(e){}",
                    null,
                )
            } catch (t: Throwable) {
                mainCatalogProbeActive = false
                Log.w(TAG, "bg catalog probe evaluateJavascript failed", t)
            }
        }

        if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
            EmbeddedProxyManager.cancelIdleStop()
            if (!EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()) {
                val reqEpoch = ++bgLifecycleEpoch
                EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = true) { ok ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed || isForeground || reqEpoch != bgLifecycleEpoch || view !== webViewOrNull) {
                            return@runOnUiThread
                        }
                        if (!ok) {
                            if (!com.webmini.app.webview.UpdateChecker.isDownloading() &&
                                EmbeddedProxyManager.isRunning() &&
                                !QuickAskOverlayActivity.isCurrentlyForeground
                            ) {
                                EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
                            }
                            return@runOnUiThread
                        }
                        try {
                            wakeAndProbe()
                        } finally {
                            scheduleBgRepause()
                        }
                    }
                }
                return
            }
        }
        bgLifecycleEpoch++
        try {
            wakeAndProbe()
        } finally {
            scheduleBgRepause()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            resumeSnapshot?.releaseNow()
        }
    }

    private fun registerPowerSaveReceiver() {
        if (powerReceiverRegistered) return
        try {
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            ContextCompat.registerReceiver(this, powerSaveReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            powerReceiverRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "registerPowerSaveReceiver failed", t)
        }
    }

    private fun unregisterPowerSaveReceiver() {
        if (!powerReceiverRegistered) return
        powerReceiverRegistered = false
        try {
            unregisterReceiver(powerSaveReceiver)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterPowerSaveReceiver failed", t)
        }
    }

    private fun isSystemPowerSaveMode(): Boolean = try {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode == true
    } catch (t: Throwable) {
        false
    }

    /** True when either the in-app Power Saver toggle or Android system Battery Saver is active. */
    internal fun isEffectivePowerSaver(): Boolean = isPowerSaverEnabled() || isSystemPowerSaveMode()

    private fun applyRendererPriority(foreground: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            if (foreground) {
                webViewOrNull?.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            } else {
                webViewOrNull?.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "setRendererPriorityPolicy($foreground) failed", t)
        }
    }

    /**
     * Wires up the main WebView: the initial instance from the layout, or the
     * fresh one after a renderer crash.
     */
    private fun setupMainWebView(skipDocumentStartScripts: Boolean = false) {
        configureWebView(webView.settings, skipJavascriptInterface = skipDocumentStartScripts)
        webClients.attachTo(webView)
        downloads.attachTo(webView)
        imageActions.attachTo(webView)
        if (!skipDocumentStartScripts) {
            PageScripts.installAtDocumentStart(webView)
        }
        // R2-SF-03: always sync the hot-swappable UI-fixes ScriptHandler, including the
        // pre-warmer adoption path (skipDocumentStartScripts == true). Idempotent.
        PageScripts.syncDocumentStartUiFixes(webView, this)
        applyRendererPriority(foreground = true)
        // Warm Safe Browsing asynchronously here (after passesWebViewPreLaunchChecks & early Clash boot)
        // so it never blocks App.onCreate() or breaks CrashTracker recovery!
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
                WebViewCompat.startSafeBrowsing(applicationContext, null)
            }
        }
    }

    /** Replaces a dead main WebView with a fresh one (renderer crash path). */
    internal fun recreateMainWebView() {
        bgLifecycleEpoch++
        initialCatalogProbeRunnable?.let { mainHandler.removeCallbacks(it) }
        initialCatalogProbeRunnable = null
        bgProbeRepauseRunnable?.let { mainHandler.removeCallbacks(it) }
        bgProbeRepauseRunnable = null
        bgWatchUntilMs = 0L
        initialCatalogProbeScheduled = false
        mainCatalogProbeActive = false
        pendingBgProbeAfterReload = false
        mainBridge = null
        val dead = webView
        adoptedBridge?.delegate = null
        adoptedBridge = null
        adoptedFromPrewarmer = false
        adoptedContextWrapper?.baseContext = applicationContext
        adoptedContextWrapper = null
        webClients.cancelPendingCallbacks(dead)
        clearRuntimeSyncCache()
        try {
            rootLayout.removeView(dead)
            // destroy() is deferred: this runs inside onRenderProcessGone of the
            // dead WebView, and destroying it from within that callback crashes
            // some Chromium builds (Android 15).
            rootLayout.post {
                try {
                    dead.destroy()
                } catch (t: Throwable) {
                    Log.e(TAG, "deferred main WebView destroy failed", t)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Error destroying dead WebView", t)
        }
        webView = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        rootLayout.addView(webView, 0)
        setupMainWebView()
        if (!isForeground) {
            applyRendererPriority(foreground = false)
            isWebViewPaused = true
            try {
                webView.onPause()
            } catch (t: Throwable) {
                Log.w(TAG, "recreateMainWebView onPause failed", t)
            }
            try {
                popups.pauseAll()
            } catch (t: Throwable) {
                Log.w(TAG, "recreateMainWebView popups.pauseAll failed", t)
            }
            try {
                webView.pauseTimers()
            } catch (t: Throwable) {
                Log.w(TAG, "recreateMainWebView pauseTimers failed", t)
            }
            timersPaused = true
        } else {
            isWebViewPaused = false
            timersPaused = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(settings: WebSettings, skipJavascriptInterface: Boolean = false) {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = false

            // Explicit security posture instead of platform defaults, which shift
            // with targetSdk: no local file or content access from the page, Safe
            // Browsing on, and no http:// subresources inside the HTTPS page
            // (Gemini and Google's sign-in hosts are HTTPS-only).
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true

            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false

            // Needed so window.open() from sign-in and share menus reaches onCreateWindow.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true

            userAgentString = SiteConfig.resolveUserAgent(this@MainActivity)

            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            setSupportZoom(true)
            displayZoomControls = false
        }

        // Applies textZoom from prefs and AndroidX WebKit enhancements (algorithmic
        // darkening on supported WebViews, media playback without a user gesture).
        webView.applyWebKitEnhancements()

        webView.requestFocusFromTouch()
        applyWebViewBackground(webView)

        // Gemini embeds Google frames and media from other Google domains that read the
        // signed-in session, so the main page keeps third-party cookies (SiteConfig has the
        // reasoning). Popups always keep them: the sign-in redirect chain needs them.
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, SiteConfig.MAIN_THIRD_PARTY_COOKIES)

        // chrome://inspect only in experimental builds, never in release.
        if (BuildConfig.EXPERIMENTAL) WebView.setWebContentsDebuggingEnabled(true)

        if (!skipJavascriptInterface) {
            val bridge = WebAppBridge(this, webView)
            mainBridge = bridge
            webView.addJavascriptInterface(bridge, WebAppBridge.NAME)
        }
    }

    /**
     * Solid WebView background matching the theme. The default is opaque white,
     * which flashes on every reload, renderer rebuild and popup navigation
     * before the site's CSS paints. Only that pre-paint flash depends on it.
     */
    internal fun applyWebViewBackground(target: WebView) {
        target.setBackgroundColor(pageBackground)
    }

    /**
     * Pins the window and root layout to the page background. Without it, the
     * one-frame gap when the GPU surface is recreated on resume shows the
     * theme's pure black colorBackground through the transparent root (the
     * "black flash"). This is the reliable first defense; [ResumeSnapshot] is
     * the stronger mask on top when its PixelCopy finishes in time.
     */
    private fun applyBackgroundColors() {
        val color = pageBackground
        try {
            window.setBackgroundDrawable(ColorDrawable(color))
        } catch (t: Throwable) {
            Log.e(TAG, "window setBackgroundDrawable threw", t)
        }
        if (::rootLayout.isInitialized) rootLayout.setBackgroundColor(color)
    }

    /**
     * Re-applies the status and navigation bar colors and icon appearance from
     * the current configuration. The theme sets them once at window creation,
     * and uiMode, orientation and screen size are in configChanges (to keep the
     * WebView and its conversation alive when the system toggles dark mode or the
     * device rotates), so the activity is not recreated and the bars would keep the
     * old mode. Idempotent when nothing changed.
     */
    @Suppress("DEPRECATION")
    private fun applySystemBarColors() {
        try {
            val dark = effectiveDarkTheme
            if (lastAppliedBarDark == dark) return
            val barColor = if (dark) Color.BLACK else LIGHT_PAGE_BAR_COLOR
            val lightBars = !dark
            window.statusBarColor = barColor
            // No system contrast scrim, which some OEMs (MIUI / HyperOS / One UI) draw as a light
            // strip under the gesture handle.
            val navColor = if (dark) Color.BLACK else barColor
            window.navigationBarColor = navColor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) window.navigationBarDividerColor = navColor
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false

            // Modern WindowInsetsController (Android 11+ / HyperOS / One UI):
            // deprecated systemUiVisibility alone leaves black status-bar icons invisible on black bars.
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val appearance = if (lightBars) mask else 0
                window.insetsController?.setSystemBarsAppearance(appearance, mask)
            }

            val decor = window.decorView
            var flags = decor.systemUiVisibility
            flags = flags.withFlag(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR, lightBars)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags = flags.withFlag(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR, lightBars)
            }
            decor.systemUiVisibility = flags
            lastAppliedBarDark = dark
        } catch (t: Throwable) {
            Log.e(TAG, "applySystemBarColors failed", t)
        }
    }

    private fun Int.withFlag(flag: Int, enabled: Boolean): Int =
        if (enabled) this or flag else this and flag.inv()

    /** Last theme reported by the page; initialized from prefs so cold boot matches last session. */
    private var pageDark: Boolean? = null

    /** True when the Gemini page itself is dark (wins over system light mode). */
    internal val effectiveDarkTheme: Boolean
        get() = pageDark ?: getLastPageIsDark()

    /** Called by [WebAppBridge.onPageTheme] on the UI thread. */
    internal fun onPageThemeChanged(dark: Boolean) {
        if (lastPersistedDark != dark) {
            setLastPageIsDark(dark)
            lastPersistedDark = dark
        }
        if (pageDark == dark) {
            applySystemBarColors()
            return
        }
        pageDark = dark
        applyBackgroundColors()
        applySystemBarColors()
        if (::loadingScreen.isInitialized) loadingScreen.updateLogoForTheme()
        webViewOrNull?.let(::applyWebViewBackground)
    }

    internal fun clearRuntimeSyncCache() {
        lastSyncedAmbient = null
        lastSyncedSaver = null
        lastSyncedActive = null
        lastSyncedMcpChip = null
        lastSyncedMcpName = null
        lastSyncedMcpAutoAllow = null
    }

    /** Pushes ambient, power-saver, MCP chip/name/auto-allow, and foreground active state to the live WebView without reloading. */
    internal fun syncRuntimeStateToWebView(view: WebView, force: Boolean = false) {
        if (isSafeModeEnabled()) return
        val ambient = isIosAmbientEnabled()
        val saver = isEffectivePowerSaver()
        val active = isForeground
        val mcpChip = isMcpChipEnabled()
        val mcpName = getMcpConnectorName()
        val mcpAutoAllow = isMcpAutoAllowEnabled()
        val sb = StringBuilder()
        if (force || lastSyncedAmbient != ambient) {
            sb.append("window.__geminiSetAmbient&&window.__geminiSetAmbient(").append(ambient).append(");")
            lastSyncedAmbient = ambient
        }
        if (force || lastSyncedSaver != saver) {
            sb.append("window.__geminiSetPowerSaver&&window.__geminiSetPowerSaver(").append(saver).append(");")
            lastSyncedSaver = saver
        }
        if (force || lastSyncedActive != active) {
            sb.append("window.__geminiSetActive&&window.__geminiSetActive(").append(active).append(");")
            lastSyncedActive = active
        }
        if (force || lastSyncedMcpChip != mcpChip) {
            sb.append("window.__geminiSetMcpChip&&window.__geminiSetMcpChip(").append(mcpChip).append(");")
            lastSyncedMcpChip = mcpChip
        }
        if (force || lastSyncedMcpName != mcpName) {
            sb.append("window.__geminiSetMcpName&&window.__geminiSetMcpName(").append(JSONObject.quote(mcpName)).append(");")
            lastSyncedMcpName = mcpName
        }
        if (force || lastSyncedMcpAutoAllow != mcpAutoAllow) {
            sb.append("window.__geminiSetMcpAutoAllow&&window.__geminiSetMcpAutoAllow(").append(mcpAutoAllow).append(");")
            lastSyncedMcpAutoAllow = mcpAutoAllow
        }
        if (sb.isEmpty()) return
        try {
            view.evaluateJavascript(sb.toString(), null)
        } catch (t: Throwable) {
            Log.w(TAG, "syncRuntimeStateToWebView failed", t)
        }
    }

    /** Kept for WebClients compatibility; delegates to [syncRuntimeStateToWebView]. */
    internal fun syncIosAmbientToWebView(view: WebView, force: Boolean = false) {
        syncRuntimeStateToWebView(view, force)
    }

    /** Settings "复制页面布局诊断": snapshot of the live page geometry, copied to the clipboard. */
    private fun runLayoutDiagnostics(view: WebView) {
        if (isSafeModeEnabled()) {
            val diag = JSONObject()
                .put("safeMode", true)
                .put("adoptedFromPrewarmer", adoptedFromPrewarmer)
                .put("url", view.url ?: "")
                .put("moduleHealth", JSONObject())
            copyLayoutDiagnosticsText(diag.toString())
            return
        }
        view.evaluateJavascript(LAYOUT_DIAG_JS) { raw ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val text = try {
                JSONTokener(raw).nextValue() as? String
            } catch (t: Throwable) {
                null
            } ?: "diag unavailable: $raw"
            copyLayoutDiagnosticsText(text)
        }
    }

    private fun copyLayoutDiagnosticsText(text: String) {
        try {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("layout-diag", text))
            Toast.makeText(this, "布局诊断已复制到剪贴板（${text.length} 字）", Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Log.e(TAG, "layout diagnostics copy failed", t)
        }
    }

    /**
     * The color Gemini paints behind its content, and the color of the bars: light
     * #FAF9F9, dark #000000, and #0F0F0F on a tablet in landscape. One resource
     * token carries the whole rule (values, values-night, values-sw600dp-land-night),
     * so the bars, window, WebView and loading screen can never disagree.
     */
    private val pageBackground: Int
        get() = if (effectiveDarkTheme) Color.BLACK else LIGHT_PAGE_BAR_COLOR

    override fun onPause() {
        super.onPause()
        // A pending "press back again" confirmation should not survive leaving the app.
        lastBackPressTime = 0L
        // Reaching pause proves this launch was real and interactive. A process
        // death while backgrounded is then normal lifecycle (OEM task managers
        // kill background processes aggressively), not a WebView crash, so the
        // crash counter is reset here to stop background kills from adding up
        // to a WebView-picker bounce. A genuine crash loop still trips it,
        // because those launches die in the foreground before the first pause.
        CrashTracker.reset()
        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastPauseCookieFlushMs >= PAUSE_COOKIE_FLUSH_INTERVAL_MS) {
            lastPauseCookieFlushMs = nowMs
            CookieManager.getInstance().flush()
        }
    }

    override fun onResume() {
        super.onResume()
        activeInstance = WeakReference(this)
        lastAppliedBarDark = null
        applySystemBarColors()
        if (mainCatalogProbeActive && !hasPendingQuickAsk()) {
            mainCatalogProbeActive = false
            webViewOrNull?.evaluateJavascript(
                "try{window.__geminiAbortModelProbe&&window.__geminiAbortModelProbe(true);}catch(e){}",
                null,
            )
        }
        webViewOrNull?.let { view ->
            // Settings changes apply immediately on return: page zoom & ambient toggle sync.
            view.applyPageZoomFromPrefs()
            PageScripts.syncDocumentStartUiFixes(view, this)
            syncIosAmbientToWebView(view)
            if (consumePendingReload()) {
                domHealthReloadScheduled = false
                val reloadAction = {
                    if (!isFinishing && !isDestroyed) {
                        webClients.dismissOfflineDialog()
                        val curUrl = view.url
                        if (curUrl.isNullOrBlank() || curUrl == "about:blank" || webClients.mainFrameLoadFailed) {
                            webClients.mainFrameLoadFailed = false
                            view.loadSiteUrl(SiteConfig.HOME_URL)
                        } else {
                            view.reload()
                        }
                    }
                }
                ensureProxyReadyThen(fallbackUrlForAutoClash = SiteConfig.HOME_URL, onReady = reloadAction)
            } else {
                // Detect system VPN toggles from Quick Settings (which pause/resume without calling onStart()).
                if (EmbeddedProxyManager.shouldUseEmbedded(this)) {
                    if (!EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()) {
                        EmbeddedProxyManager.ensureStarted(applicationContext, applyToWebView = true)
                    }
                } else if (EmbeddedProxyManager.isRunning() || EmbeddedProxyManager.isWebViewProxyApplied) {
                    EmbeddedProxyManager.stopNow(applicationContext, clearWebView = true)
                }
            }
            if (consumePendingLayoutDiagnostics()) runLayoutDiagnostics(view)
        }
    }

    /** Persists the back/forward list so [restoreWebViewState] can reopen the conversation. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        try {
            webViewOrNull?.saveState(outState)
        } catch (t: Throwable) {
            Log.e(TAG, "WebView saveState failed", t)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            // About to be backgrounded: capture now, while the surface is alive, to mask the resume flash.
            resumeSnapshot?.capture()
        } else {
            // Give the WebView time to repaint before the snapshot goes away.
            resumeSnapshot?.scheduleFadeOut(ResumeSnapshot.FADE_OUT_DELAY_MS)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // uiMode, orientation and screen size are in configChanges, so the activity and
        // WebView survive a dark-mode switch or a rotation. Everything that was themed at
        // creation is re-applied by hand, and the resource qualifiers are re-resolved: a
        // tablet turned to landscape in dark mode moves from #000000 to #0F0F0F.
        if (::loadingScreen.isInitialized) {
            loadingScreen.updateLogoForTheme()
            loadingScreen.overlay.setBackgroundColor(pageBackground)
        }
        applyBackgroundColors()
        lastAppliedBarDark = null
        applySystemBarColors()
        webViewOrNull?.let(::applyWebViewBackground)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            popups.closeTop() -> {
                lastBackPressTime = 0L
            }
            webViewOrNull?.canGoBack() == true -> {
                lastBackPressTime = 0L
                webView.goBack()
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                if (lastBackPressTime != 0L && now - lastBackPressTime <= BACK_PRESS_EXIT_TIMEOUT_MS) {
                    lastBackPressTime = 0L
                    if (!com.webmini.app.webview.UpdateChecker.isDownloading()) {
                        EmbeddedProxyManager.stopNow(applicationContext, clearWebView = false)
                    }
                    ClashAutoBridge.maybeStopOnExit(this)
                    // Explicitly finish() instead of Android 12+ super.onBackPressed() (moveTaskToBack)
                    // so double-back exit actually tears down MainActivity and never leaves a zombie WebView
                    // behind a stopped local proxy!
                    finish()
                } else {
                    lastBackPressTime = now
                    Toast.makeText(this, R.string.press_back_again_to_exit, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!fileChooser.onActivityResult(requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        fileChooser.onRequestPermissionsResult(requestCode, grantResults)
        webPermissions.onRequestPermissionsResult(requestCode)
        downloads.onRequestPermissionsResult(requestCode, grantResults)
        if (requestCode == LocalNotifier.REQ_POST_NOTIFICATIONS) {
            LocalNotifier.syncQuickAskBanner(this, force = true)
        }
    }

    override fun onDestroy() {
        if (!isChangingConfigurations && isFinishing) {
            if (!com.webmini.app.webview.UpdateChecker.isDownloading()) {
                EmbeddedProxyManager.stopNow(applicationContext, clearWebView = false)
            }
            ClashAutoBridge.maybeStopOnTaskRemoved(this)
        }
        mainHandler.removeCallbacksAndMessages(null)
        initialCatalogProbeRunnable = null
        bgProbeRepauseRunnable = null
        bgWatchUntilMs = 0L
        initialCatalogProbeScheduled = false
        mainCatalogProbeActive = false
        pendingBgProbeAfterReload = false
        mainBridge = null
        unregisterPowerSaveReceiver()
        resumeSnapshot?.releaseNow(permanent = true)
        pagePrint.release()
        downloads.release()
        share.cancelPendingDrop()
        // A clean destroy is not a crash. Resetting here stops abandoned launches
        // (swipe-away) from counting toward the "pick another WebView" bounce.
        CrashTracker.reset()
        unregisterVpnWaitCallback()
        popups.destroyAll()
        webClients.cancelPendingCallbacks(webViewOrNull)
        webClients.dismissOfflineDialog()
        // Not initialized when onCreate bailed out early (share relay, pre-launch checks).
        if (::loadingScreen.isInitialized) loadingScreen.release()
        if (::webView.isInitialized) {
            // Documented teardown order: stop, resume timers if paused, detach, remove child views, destroy.
            try {
                webView.stopLoading()
                if (timersPaused) {
                    try {
                        webView.resumeTimers()
                    } catch (_: Throwable) {}
                    timersPaused = false
                }
                rootLayout.removeView(webView)
                webView.removeAllViews()
                webView.destroy()
            } catch (e: Exception) {
                Log.e(TAG, "Error destroying WebView", e)
            }
        }
        fileChooser.release()
        webPermissions.release()
        share.clearPending()
        pendingQuickAskText = null
        pendingQuickAskMountMcp = false
        pendingQuickAskAutoFocus = false
        pendingQuickAskAutoSend = false
        pendingQuickAskAction = null
        pendingQuickAskAttachReady = false
        pendingQuickAskAttachLoading = false
        pendingQuickAskPreuploadedCount = 0
        adoptedBridge?.delegate = null
        adoptedBridge = null
        adoptedContextWrapper?.baseContext = applicationContext
        adoptedContextWrapper = null
        if (activeInstance?.get() === this) activeInstance = null
        super.onDestroy()
    }

    internal companion object {
        const val TAG = SiteConfig.LOG_TAG
        const val SPLASH_FADE_MS = 150L
        const val ACTION_NEW_CHAT = "com.tao.gemini.ACTION_NEW_CHAT"
        const val ACTION_OPEN_CHAT = "com.tao.gemini.ACTION_OPEN_CHAT"
        const val EXTRA_CHAT_URL = "extra_chat_url"
        const val BACK_PRESS_EXIT_TIMEOUT_MS = 2000L
        const val BACKGROUND_PAUSE_FALLBACK_MS = 150L
        const val BACKGROUND_WATCH_PROBE_FALLBACK_MS = 600L
        const val BACKGROUND_WATCH_MAX_MS = 25_000L
        const val IDLE_BACKGROUND_FREEZE_DELAY_MS = 2_000L
        const val EMBEDDED_IDLE_STOP_MS = 90_000L
        const val BACKGROUND_FREEZE_DELAY_MS = 30_000L
        const val PAUSE_COOKIE_FLUSH_INTERVAL_MS = 15_000L
        const val POWER_SAVER_FREEZE_DELAY_MS = 5_000L
        /** Gemini's light page background (#FAF9F9), used for the bars on a light page. */
        const val LIGHT_PAGE_BAR_COLOR = 0xFFFAF9F9.toInt()
        const val LAYOUT_DIAG_JS =
            "(function(){try{return window.__geminiUiDiag?window.__geminiUiDiag():" +
                "'diag unavailable: '+location.href}catch(e){return 'diag error: '+e}})()"
        const val BG_PROBE_REPAUSE_MS = 11_500L
        const val INITIAL_CATALOG_PROBE_DELAY_MS = 1_200L

        @Volatile
        private var activeInstance: WeakReference<MainActivity>? = null

        /** True when MainActivity is currently alive (foreground or background). */
        fun isAlive(): Boolean {
            val act = activeInstance?.get() ?: return false
            return !act.isFinishing && !act.isDestroyed
        }

        /** True when MainActivity is currently alive and in foreground. */
        fun isCurrentlyForeground(): Boolean {
            val act = activeInstance?.get() ?: return false
            return !act.isFinishing && !act.isDestroyed && act.isForeground
        }

        /** True when the live MainActivity's main frame is showing a network error page. */
        fun isMainFrameLoadFailed(): Boolean =
            activeInstance?.get()?.let { !it.isFinishing && !it.isDestroyed && it.webClients.mainFrameLoadFailed } == true

        /**
         * Called from QuickAskOverlayActivity / WebViewPrewarmer while MainActivity is alive.
         * Skips when the requested mode already has cached models (unless [force]), otherwise wakes
         * the live WebView and schedules a silent catalog probe on the UI thread.
         */
        fun triggerBackgroundCatalogProbeIfNeeded(targetMode: String, force: Boolean = false): Boolean {
            val act = activeInstance?.get() ?: return false
            if (act.isFinishing || act.isDestroyed) return false
            if (act.isSafeModeEnabled()) return false
            val cleanMode = ModelCatalogStore.sanitizeMode(targetMode).ifEmpty { ModelCatalog.MODE_CHAT }
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                val view = act.webViewOrNull ?: return@runOnUiThread
                if (act.webClients.mainFrameLoadFailed) {
                    if (!force || act.isWaitingForAutoClash()) return@runOnUiThread
                    val reqEpoch = ++act.bgLifecycleEpoch
                    val wakeAndReload: () -> Unit = {
                        if (!act.isFinishing && !act.isDestroyed && reqEpoch == act.bgLifecycleEpoch) {
                            val live = act.webViewOrNull
                            if (live != null) {
                                if (act.isWebViewPaused) {
                                    try {
                                        live.onResume()
                                    } catch (t: Throwable) {
                                        Log.w(TAG, "bg reload recovery onResume failed", t)
                                    }
                                    act.isWebViewPaused = false
                                }
                                if (act.timersPaused) {
                                    try {
                                        live.resumeTimers()
                                    } catch (t: Throwable) {
                                        Log.w(TAG, "bg reload recovery resumeTimers failed", t)
                                    }
                                    act.timersPaused = false
                                }
                                act.webClients.mainFrameLoadFailed = false
                                act.webClients.dismissOfflineDialog()
                                act.pendingBgProbeAfterReload = true
                                if (!act.isForeground) {
                                    act.scheduleBgRepauseFallback()
                                }
                                live.loadSiteUrl(SiteConfig.HOME_URL)
                            }
                        }
                    }
                    if (EmbeddedProxyManager.shouldUseEmbedded(act)) {
                        EmbeddedProxyManager.cancelIdleStop()
                        if (!EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()) {
                            EmbeddedProxyManager.ensureStarted(act.applicationContext, applyToWebView = true) { ok ->
                                act.runOnUiThread {
                                    if (!act.isFinishing && !act.isDestroyed && reqEpoch == act.bgLifecycleEpoch) {
                                        if (ok) {
                                            wakeAndReload()
                                        } else if (!act.isForeground &&
                                            !QuickAskOverlayActivity.isCurrentlyForeground &&
                                            !com.webmini.app.webview.UpdateChecker.isDownloading() &&
                                            EmbeddedProxyManager.isRunning()
                                        ) {
                                            EmbeddedProxyManager.scheduleIdleStop(EMBEDDED_IDLE_STOP_MS)
                                        }
                                    }
                                }
                            }
                            return@runOnUiThread
                        }
                    }
                    wakeAndReload()
                } else {
                    if (!isHomeOriginUrl(view.url)) return@runOnUiThread
                    if (!force && ModelCatalogStore.load(act).forMode(cleanMode).models.isNotEmpty()) return@runOnUiThread
                    act.runSilentCatalogProbe(fromQuickAsk = true, force = force)
                }
            }
            return true
        }

        /** Strict origin check (`https` + exact `HOME_HOST`), immune to prefix bypasses. */
        internal fun isHomeOriginUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
            return "https".equals(uri.scheme, ignoreCase = true) &&
                SiteConfig.HOME_HOST.equals(uri.host, ignoreCase = true)
        }

        /** Runs layout diagnostics against the live MainActivity WebView to avoid about:blank. */
        fun runLiveDiagnosticsFromSettings(): Boolean {
            val act = activeInstance?.get() ?: return false
            if (act.isFinishing || act.isDestroyed) return false
            val view = act.webViewOrNull ?: return false
            if (!isHomeOriginUrl(view.url)) return false
            act.runOnUiThread {
                if (!act.isFinishing && !act.isDestroyed) act.runLayoutDiagnostics(view)
            }
            return true
        }
    }
}

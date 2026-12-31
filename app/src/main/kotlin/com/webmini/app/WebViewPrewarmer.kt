package com.webmini.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.webmini.app.webview.CrashTracker
import com.webmini.app.webview.WebViewUtil
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.LinkedHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Global Base64 reservation budget shared by queued/staged pre-uploads (prevents multi-file OOM). */
private val totalReservedB64Chars = AtomicLong(0L)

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
    @JavascriptInterface fun onPreuploadResult(uploadKey: Long, ok: Boolean) {
        WebViewPrewarmer.onJsPreuploadResult(this, uploadKey, ok)
    }
    @JavascriptInterface fun onPreuploadRemoved(removeToken: Long, ok: Boolean) {
        WebViewPrewarmer.onJsPreuploadRemoved(this, removeToken, ok)
    }
    @JavascriptInterface fun onModelCatalogSynced(json: String?) {
        val d = delegate
        if (d != null) d.onModelCatalogSynced(json)
        else WebViewPrewarmer.onJsModelCatalogSynced(this, json)
    }
    @JavascriptInterface fun onModelSwitchResult(
        token: Long,
        ok: Boolean,
        appliedMode: String?,
        appliedModel: String?,
        appliedThinking: String?,
        detail: String?,
    ) {
        val d = delegate
        if (d != null) d.onModelSwitchResult(token, ok, appliedMode, appliedModel, appliedThinking, detail)
        else WebViewPrewarmer.onJsModelSwitchResult(this, token, ok, appliedMode, appliedModel, appliedThinking, detail)
    }
    @JavascriptInterface fun onOverlayUploadFailed(reason: String?) {
        delegate?.onOverlayUploadFailed(reason)
    }
    @JavascriptInterface fun onPreuploadStreamDone(uploadKey: Long, ok: Boolean, detail: String?) {
        val d = delegate
        if (d != null) d.onPreuploadStreamDone(uploadKey, ok, detail)
        else WebViewPrewarmer.onJsPreuploadStreamDone(this, uploadKey, ok, detail)
    }
    @JavascriptInterface fun onMcpMountDegraded() {
        delegate?.onMcpMountDegraded()
    }
    @JavascriptInterface fun onRequestNativeTapAt(cssX: Float, cssY: Float) {
        delegate?.onRequestNativeTapAt(cssX, cssY)
    }
}

/**
 * Silently pre-warms a headless offscreen [WebView] + loads [SiteConfig.HOME_URL] while the user
 * is typing or attaching files in [QuickAskOverlayActivity], AND supports silent background
 * pre-uploading of attached images/documents directly into Gemini's composer while the user types
 * (with instant cancellation & DOM removal if the user taps to edit or delete an attachment!).
 *
 * Safety & power invariants:
 * - Never attaches to any Window -> 0% chance of stealing EditText focus or dismissing the IME.
 * - Pre-sizes offscreen WebView to real viewport dimensions BEFORE `loadUrl` (never `0x0`).
 * - Stays pinned alive while [QuickAskOverlayActivity] is open; destroyed 10s after exiting it.
 * - Uses monotonic tokens & exact per-item reconciliation so cancelled/pre-edit images can NEVER
 *   leak to Gemini and valid images are NEVER uploaded twice.
 */
internal object WebViewPrewarmer {

    private const val TAG = SiteConfig.LOG_TAG
    private const val PICKER_SAFETY_TTL_MS = 300_000L
    private const val CANCEL_TTL_MS = 10_000L
    private const val MAX_PREUPLOAD_BYTES = StagedMediaCache.SMALL_PREUPLOAD_MAX_BYTES
    private const val MAX_QUEUED_B64_CHARS = 24 * 1024 * 1024
    private const val PREUPLOAD_CHUNK_CHARS = 196_608
    private const val INJECT_ACK_TIMEOUT_MS = 11_000L
    private const val REMOVE_TIMEOUT_MS = 2_200L
    private const val MODEL_SWITCH_TIMEOUT_MS = 7_000L
    private const val CATALOG_PROBE_TIMEOUT_MS = 11_000L
    private const val STREAM_CHOOSER_TRIGGER_TIMEOUT_MS = 8_000L
    private const val STREAM_UPLOAD_ACTIVE_TIMEOUT_MS = 600_000L

    /**
     * Track A toggle for offscreen synthetic MotionEvent chooser triggering.
     * Set to `false` after real-device PoC if Chromium rejects offscreen User Activation,
     * which deterministically routes large (>16MB..100MB) files to Track B instant handoff.
     */
    internal const val ENABLE_OFFSCREEN_MOTION_EVENT_TRACK_A = true

    data class PendingChooserHandOff(
        val contentUri: Uri,
        val leaseId: String,
        val displayName: String,
        val mimeType: String,
        val finalBytes: Long,
    )

    data class PreuploadItemSnapshot(
        val key: Long,
        val isStaging: Boolean,
        val isOverLimit: Boolean,
        val isStreaming: Boolean,
        val isReady: Boolean,
        val originalBytes: Long,
        val finalBytes: Long,
        val status: StagedMediaCache.StagedFileStatus?,
    )

    data class PrewarmedHandle(
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val bridge: DelegatingWebAppBridge,
        var proxyPortAtStart: Int = 0,
        var loadStarted: Boolean = false,
        var pageFinished: Boolean = false,
        var loadFailed: Boolean = false,
        var dirtyPreupload: Boolean = false,
        var pageEpoch: Long = 1L,
        var catalogProbeTriggered: Boolean = false,
        var catalogProbeInFlight: Boolean = false,
        var catalogProbeEpoch: Long = 0L,
        var pendingProbeAfterSwitch: Boolean = false,
        var pendingTargetMode: String = "",
        var pendingTargetModel: String = "",
        var pendingTargetThinking: String = "",
        var inFlightTargetMode: String = "",
        var inFlightTargetModel: String = "",
        var inFlightTargetThinking: String = "",
        var inFlightSwitchToken: Long = 0L,
        var inFlightSwitchEpoch: Long = 0L,
        var appliedMode: String = "",
        var appliedModel: String = "",
        var appliedThinking: String = "",
        var modelSwitchInFlight: Boolean = false,
        val safeModeAtCreation: Boolean = false,
        var pendingChooserHandOff: PendingChooserHandOff? = null,
        var hasAdoptedStreamingUpload: Boolean = false,
    )

    internal enum class PreuploadStage {
        STAGING,
        READY_TO_INJECT,
        PUMPING_CHUNKS,
        INJECTED_PENDING_ACK,
        INJECTED,
        READY_TO_STREAM_UPLOAD,
        CHOOSER_TRIGGERED,
        STREAMING_UPLOADING,
        STREAM_UPLOADED,
        OVER_LIMIT,
    }

    private class PreuploadEntry(
        val key: Long,
        val uri: Uri,
        val originalMime: String,
        val baseStagedName: String,
        var mode: String = ModelCatalog.MODE_CHAT,
        var finalStagedName: String = baseStagedName,
        var resolvedMime: String = originalMime,
        var b64: String? = null,
        var stage: PreuploadStage = PreuploadStage.STAGING,
        var pageEpoch: Long = 0L,
        @Volatile var cancelled: Boolean = false,
        @Volatile var leaseId: String = "",
        var stagedContentUri: Uri? = null,
        var originalBytes: Long = 0L,
        var finalBytes: Long = 0L,
        var stagedStatus: StagedMediaCache.StagedFileStatus? = null,
    ) {
        val reservedB64Chars = AtomicLong(0L)

        fun clearB64AndReleaseBudget() {
            b64 = null
            val n = reservedB64Chars.getAndSet(0L)
            if (n > 0L) totalReservedB64Chars.addAndGet(-n)
        }

        fun releaseStagedLease() {
            val id = leaseId
            if (id.isNotEmpty()) {
                leaseId = ""
                StagedMediaCache.release(id)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val preuploadExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "prewarm-preupload-worker").apply { isDaemon = true }
    }
    private val b64EncodeLock = Any()
    private val prewarmToken = AtomicLong(0L)
    private val preuploadSeq = AtomicLong(0L)
    private val chunkPumpToken = AtomicLong(0L)
    private val modelSwitchSeq = AtomicLong(0L)

    private var current: PrewarmedHandle? = null
    private var prewarmingInProgress = false
    @Volatile
    private var appContextRef: Context? = null

    // Queued model-switch target captured before headless WebView is instantiated (first ~260ms).
    private var queuedTargetMode: String = ""
    private var queuedTargetModel: String = ""
    private var queuedTargetThinking: String = ""
    private var queuedProbeAfterSwitch: Boolean = false
    private var pendingProbeForce: Boolean = false
    private var modelSwitchTimeoutRunnable: Runnable? = null
    private var catalogProbeTimeoutRunnable: Runnable? = null

    // Main-thread owned pre-upload state machine.
    private val preuploads = LinkedHashMap<Long, PreuploadEntry>()
    private var activeInjectEntry: PreuploadEntry? = null
    private var activeInjectTimeoutRunnable: Runnable? = null
    private var pendingPrewarmChooserEntry: PreuploadEntry? = null
    private var pendingPrewarmChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPrewarmChooserTimeoutRunnable: Runnable? = null
    private var activeStreamUploadEntry: PreuploadEntry? = null
    private var activeStreamUploadTimeoutRunnable: Runnable? = null
    private val chooserTriggerSeq = AtomicLong(0L)
    private val inFlightRemovals = LinkedHashMap<Long, Runnable>()
    private val inFlightRemovalEpochs = LinkedHashMap<Long, Long>()

    @Volatile
    private var preuploadStatusListener: ((PreuploadItemSnapshot) -> Unit)? = null

    fun setPreuploadStatusListener(listener: ((PreuploadItemSnapshot) -> Unit)?) {
        preuploadStatusListener = listener
    }

    fun getPreuploadItemSnapshot(key: Long): PreuploadItemSnapshot? {
        if (key <= 0L) return null
        val e = preuploads[key] ?: return null
        return snapshotOf(e)
    }

    private fun snapshotOf(e: PreuploadEntry): PreuploadItemSnapshot = PreuploadItemSnapshot(
        key = e.key,
        isStaging = e.stage == PreuploadStage.STAGING,
        isOverLimit = e.stage == PreuploadStage.OVER_LIMIT,
        isStreaming = e.stage == PreuploadStage.CHOOSER_TRIGGERED || e.stage == PreuploadStage.STREAMING_UPLOADING,
        isReady = e.stage == PreuploadStage.INJECTED || e.stage == PreuploadStage.STREAM_UPLOADED ||
            e.stage == PreuploadStage.READY_TO_STREAM_UPLOAD,
        originalBytes = e.originalBytes,
        finalBytes = e.finalBytes,
        status = e.stagedStatus,
    )

    private fun notifyStatusOnMain(entry: PreuploadEntry) {
        val snap = snapshotOf(entry)
        runCatching { preuploadStatusListener?.invoke(snap) }
    }

    /** Pure helper (R2-SF-03): converts CSS coords via displayMetrics.density and enforces viewport bounds. */
    internal fun computeMotionEventCoords(
        cssX: Float,
        cssY: Float,
        density: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Pair<Float, Float>? {
        if (!cssX.isFinite() || !cssY.isFinite() || !density.isFinite() || density <= 0f) return null
        if (viewWidth < 4 || viewHeight < 4) return null
        val px = cssX * density
        val py = cssY * density
        if (px < 1f || px > (viewWidth - 1f) || py < 1f || py > (viewHeight - 1f)) return null
        return px to py
    }

    /** Pure helper: determines whether [takeFor] must force a fresh page reload. */
    internal fun shouldReloadOnTakeFor(
        proxyAligned: Boolean,
        safeModeMismatch: Boolean,
        dirtyPreupload: Boolean,
        hasPendingRemovals: Boolean,
        hasPendingInject: Boolean,
        hasUnreconciledPreuploads: Boolean,
        hasAdoptedStreamingUpload: Boolean,
        forQuickAsk: Boolean,
        midProbe: Boolean,
        cancelledQuickAskSwitch: Boolean,
    ): Boolean {
        val effectivePendingInject = hasPendingInject && !(forQuickAsk && hasAdoptedStreamingUpload)
        val effectiveUnreconciled = hasUnreconciledPreuploads && !(forQuickAsk && hasAdoptedStreamingUpload)
        return !proxyAligned || safeModeMismatch || dirtyPreupload || hasPendingRemovals ||
            effectivePendingInject || effectiveUnreconciled || midProbe || cancelledQuickAskSwitch
    }

    private fun isDomTouchedStage(stage: PreuploadStage): Boolean =
        stage == PreuploadStage.INJECTED ||
            stage == PreuploadStage.INJECTED_PENDING_ACK ||
            stage == PreuploadStage.STREAMING_UPLOADING ||
            stage == PreuploadStage.STREAM_UPLOADED

    /** Unified MF-04 predicate covering Base64 injection, Track A chooser trigger, and active streaming upload. */
    private fun hasInFlightPreupload(): Boolean =
        activeInjectEntry != null || activeStreamUploadEntry != null || pendingPrewarmChooserEntry != null

    internal enum class ModeSwitchCleanupAction { NONE, RETARGET_MODE, ABORT_ONLY, DOM_REMOVE, RESET_PAGE }

    /** Pure JVM helper (MF-04 + R2): classifies mode-switch cleanup for attachments belonging to another mode. */
    internal fun classifyModeSwitchAction(
        otherModeStages: Collection<PreuploadStage>,
        hasInFlightRemovals: Boolean,
        hasActivePendingAckOrStream: Boolean,
    ): ModeSwitchCleanupAction {
        if (otherModeStages.isEmpty()) return ModeSwitchCleanupAction.NONE
        val needsReset = hasInFlightRemovals || hasActivePendingAckOrStream || otherModeStages.any {
            it == PreuploadStage.INJECTED_PENDING_ACK ||
                it == PreuploadStage.CHOOSER_TRIGGERED ||
                it == PreuploadStage.STREAMING_UPLOADING
        }
        if (needsReset) return ModeSwitchCleanupAction.RESET_PAGE
        val needsDomRemove = otherModeStages.any {
            it == PreuploadStage.INJECTED || it == PreuploadStage.STREAM_UPLOADED
        }
        if (needsDomRemove) return ModeSwitchCleanupAction.DOM_REMOVE
        val allPreDomMigratable = otherModeStages.all {
            it == PreuploadStage.STAGING ||
                it == PreuploadStage.READY_TO_INJECT ||
                it == PreuploadStage.READY_TO_STREAM_UPLOAD
        }
        return if (allPreDomMigratable) {
            ModeSwitchCleanupAction.RETARGET_MODE
        } else {
            ModeSwitchCleanupAction.ABORT_ONLY
        }
    }

    private val releaseRunnable = Runnable {
        releaseUnused("idle-timeout")
    }

    /**
     * Starts silent background pre-warming from [QuickAskOverlayActivity] after the keyboard has settled.
     * Kept alive indefinitely while [QuickAskOverlayActivity] remains open; destroyed 10s after exiting it.
     * Must be called on the main thread.
     */
    fun prewarmForQuickAsk(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (MainActivity.isAlive()) {
            if (ModelCatalogStore.load(appCtx).chat.models.isEmpty()) {
                MainActivity.triggerBackgroundCatalogProbeIfNeeded(ModelCatalog.MODE_CHAT, force = false)
            }
            return
        }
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

    /** True when the current prewarmed (headless) page failed its main-frame load. */
    fun isPrewarmLoadFailed(): Boolean =
        if (MainActivity.isAlive()) MainActivity.isMainFrameLoadFailed() else current?.loadFailed == true

    /**
     * Called from [QuickAskOverlayActivity] when the user opens the model menu / switches mode /
     * taps retry. Ensures the model catalog probe actually runs (MainActivity alive in background
     * OR headless prewarmer). Must be called on the main thread.
     */
    fun requestModelCatalogRefresh(context: Context, targetMode: String, force: Boolean = false) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (appCtx.isSafeModeEnabled()) return
        if (MainActivity.isAlive()) {
            MainActivity.triggerBackgroundCatalogProbeIfNeeded(targetMode, force = force)
            return
        }
        if (current == null) {
            if (prewarmingInProgress) {
                if (force) pendingProbeForce = true
                return
            }
            prewarmForQuickAsk(appCtx)
        }
        val handle = current
        if (handle == null) {
            if (prewarmingInProgress && force) pendingProbeForce = true
            return
        }
        if (force && (handle.loadFailed || (handle.pageFinished && !isHomeOrigin(handle)) || (!handle.pageFinished && !handle.loadStarted))) {
            clearCatalogProbeTimer()
            clearModelSwitchTimer()
            if (handle.dirtyPreupload) {
                abortUnfinishedPreuploads()
                handle.dirtyPreupload = false
            }
            handle.loadFailed = false
            handle.pageFinished = false
            handle.catalogProbeTriggered = false
            handle.catalogProbeInFlight = false
            handle.modelSwitchInFlight = false
            clearAppliedSwitchState(handle)
            pendingProbeForce = true
            val needsProxyRebind = EmbeddedProxyManager.shouldUseEmbedded(appCtx) &&
                !EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()
            if (needsProxyRebind) {
                EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = true) { ok ->
                    if (current !== handle) return@ensureStarted
                    if (ok) {
                        handle.proxyPortAtStart = EmbeddedProxyManager.activePort
                        handle.loadStarted = true
                        handle.webView.loadUrl(SiteConfig.HOME_URL, SiteConfig.EXTRA_HEADERS)
                    } else {
                        handle.loadFailed = true
                    }
                }
            } else {
                handle.proxyPortAtStart = if (EmbeddedProxyManager.shouldUseEmbedded(appCtx)) EmbeddedProxyManager.activePort else 0
                handle.loadStarted = true
                handle.webView.loadUrl(SiteConfig.HOME_URL, SiteConfig.EXTRA_HEADERS)
            }
            return
        }
        if (force && handle.loadStarted && !handle.pageFinished && !handle.loadFailed) {
            pendingProbeForce = true
            return
        }
        if (handle.pageFinished && !handle.loadFailed && isHomeOrigin(handle) &&
            !handle.catalogProbeInFlight && !handle.modelSwitchInFlight &&
            !hasInFlightPreupload() && inFlightRemovals.isEmpty()
        ) {
            if (force || !handle.catalogProbeTriggered) {
                handle.catalogProbeTriggered = true
                handle.catalogProbeInFlight = true
                handle.catalogProbeEpoch = handle.pageEpoch
                clearCatalogProbeTimer()
                val expectedEpoch = handle.pageEpoch
                val probeTimeout = Runnable {
                    if (current === handle && handle.pageEpoch == expectedEpoch) {
                        handle.catalogProbeInFlight = false
                        catalogProbeTimeoutRunnable = null
                        pumpNextPreuploadOnMain()
                    }
                }
                catalogProbeTimeoutRunnable = probeTimeout
                mainHandler.postDelayed(probeTimeout, CATALOG_PROBE_TIMEOUT_MS)
                val allowCrossTab = preuploads.isEmpty() && !hasInFlightPreupload() && inFlightRemovals.isEmpty()
                val forceJs = if (force) "true" else "false"
                val crossJs = if (allowCrossTab) "true" else "false"
                Log.i(TAG, "WebViewPrewarmer: refreshing live Gemini model catalog (force=$force, crossTab=$allowCrossTab)")
                handle.webView.evaluateJavascript(
                    "try{if(window.__geminiProbeModelCatalog){window.__geminiProbeModelCatalog(true,{force:$forceJs,allowCrossTab:$crossJs,abortOnUserInput:false});}}catch(e){}",
                    null,
                )
            }
        } else if (force && handle.modelSwitchInFlight) {
            handle.pendingProbeAfterSwitch = true
        }
    }

    /**
     * Pins the pre-warmed WebView alive with NO timeout while [QuickAskOverlayActivity] is on screen,
     * or restarts pre-warming if it was previously released.
     */
    fun keepAlive(context: Context) {
        mainHandler.removeCallbacks(releaseRunnable)
        if (MainActivity.isAlive()) {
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
     * Main-thread serial invalidation for safe-mode toggles: cancels any pre-warm/pre-upload work
     * so a WebView created under the previous mode can never be adopted after the switch.
     */
    fun invalidateForSafeModeChange() {
        val task = Runnable {
            prewarmToken.incrementAndGet()
            prewarmingInProgress = false
            cancelAllPreuploads()
            releaseUnused("safe-mode-change")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else mainHandler.post(task)
    }

    /**
     * Queues an attached image/file for silent background compression + pre-upload into the
     * headless pre-warmed Gemini composer while the user types in [QuickAskOverlayActivity].
     * Returns a unique positive `preuploadKey`, or `-1L` when pre-upload is not applicable
     * (e.g. [MainActivity] is already alive). Must be called on the main thread.
     */
    fun enqueuePreupload(
        context: Context,
        uri: Uri,
        mime: String,
        displayName: String,
        mode: String = ModelCatalog.MODE_CHAT,
    ): Long {
        val appCtx = context.applicationContext
        if (appCtx.isSafeModeEnabled()) return -1L
        if (MainActivity.isAlive()) return -1L
        if (current == null && !prewarmingInProgress) {
            prewarmForQuickAsk(appCtx)
        }
        val key = preuploadSeq.incrementAndGet()
        val stagedName = buildUniqueStagedName(key, displayName, mime)
        val cleanMode = ModelCatalogStore.sanitizeMode(mode).ifEmpty { ModelCatalog.MODE_CHAT }
        val entry = PreuploadEntry(
            key = key,
            uri = uri,
            originalMime = mime,
            baseStagedName = stagedName,
            mode = cleanMode,
        )
        preuploads[key] = entry

        preuploadExecutor.execute {
            if (entry.cancelled) return@execute
            var acquiredLeaseId = ""
            try {
                val staged = StagedMediaCache.acquireOrCompress(
                    context = appCtx,
                    uri = uri,
                    sessionNonce = "preupload_$key",
                    allowInternalFileProvider = true,
                    isCancelled = { entry.cancelled },
                    allowCompression = true,
                )
                acquiredLeaseId = staged.leaseId
                if (entry.cancelled) {
                    if (acquiredLeaseId.isNotEmpty()) StagedMediaCache.release(acquiredLeaseId)
                    return@execute
                }
                when (staged.status) {
                    StagedMediaCache.StagedFileStatus.OVER_GEMINI_LIMIT,
                    StagedMediaCache.StagedFileStatus.OVER_LOCAL_SOURCE_LIMIT -> {
                        if (acquiredLeaseId.isNotEmpty()) {
                            StagedMediaCache.release(acquiredLeaseId)
                            acquiredLeaseId = ""
                        }
                        mainHandler.post {
                            if (entry.cancelled || preuploads[key] !== entry) return@post
                            entry.originalBytes = staged.originalBytes
                            entry.finalBytes = staged.finalBytes
                            entry.stagedStatus = staged.status
                            entry.stage = PreuploadStage.OVER_LIMIT
                            Log.w(TAG, "WebViewPrewarmer: preupload #$key exceeds limit (${staged.status}, final=${staged.finalBytes / 1024}KB)")
                            notifyStatusOnMain(entry)
                        }
                        return@execute
                    }
                    StagedMediaCache.StagedFileStatus.BLOCKED_SECURITY,
                    StagedMediaCache.StagedFileStatus.FAILED,
                    StagedMediaCache.StagedFileStatus.CANCELLED -> {
                        if (acquiredLeaseId.isNotEmpty()) {
                            StagedMediaCache.release(acquiredLeaseId)
                            acquiredLeaseId = ""
                        }
                        mainHandler.post {
                            if (preuploads[key] === entry) {
                                entry.stagedStatus = staged.status
                                // SF-02: Remove BEFORE notifying listener so hasLargeStagingAttachment() sees updated state!
                                preuploads.remove(key)
                                notifyStatusOnMain(entry)
                            }
                        }
                        return@execute
                    }
                    StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM -> {
                        val cUri = staged.contentUri
                        if (cUri == null || staged.finalBytes <= 0L) {
                            if (acquiredLeaseId.isNotEmpty()) {
                                StagedMediaCache.release(acquiredLeaseId)
                                acquiredLeaseId = ""
                            }
                            mainHandler.post {
                                if (preuploads[key] === entry) preuploads.remove(key)
                            }
                            return@execute
                        }
                        val handoffLease = acquiredLeaseId
                        acquiredLeaseId = ""
                        mainHandler.post {
                            if (entry.cancelled || preuploads[key] !== entry) {
                                if (handoffLease.isNotEmpty()) StagedMediaCache.release(handoffLease)
                                return@post
                            }
                            entry.leaseId = handoffLease
                            entry.stagedContentUri = cUri
                            entry.finalStagedName = staged.displayName.ifEmpty { stagedName }
                            entry.resolvedMime = staged.mimeType.ifEmpty { mime }
                            entry.originalBytes = staged.originalBytes
                            entry.finalBytes = staged.finalBytes
                            entry.stagedStatus = staged.status
                            entry.stage = PreuploadStage.READY_TO_STREAM_UPLOAD
                            Log.i(
                                TAG,
                                "WebViewPrewarmer: staged large stream preupload #$key (${entry.finalStagedName}, ${staged.finalBytes / (1024 * 1024)}MB)",
                            )
                            notifyStatusOnMain(entry)
                            pumpNextPreuploadOnMain()
                        }
                        return@execute
                    }
                    StagedMediaCache.StagedFileStatus.READY_SMALL -> {
                        val finalFile = staged.file
                        val finalLen = staged.finalBytes
                        if (finalFile == null || finalLen <= 0L || finalLen > MAX_PREUPLOAD_BYTES) {
                            if (acquiredLeaseId.isNotEmpty()) {
                                StagedMediaCache.release(acquiredLeaseId)
                                acquiredLeaseId = ""
                            }
                            mainHandler.post {
                                if (preuploads[key] === entry) preuploads.remove(key)
                            }
                            return@execute
                        }
                        // Reserve the memory budget BEFORE allocating Base64, serialized across worker threads
                        // to prevent dual-thread peak heap OOM.
                        val estChars = ((finalLen + 2L) / 3L) * 4L
                        var encodedB64: String? = null
                        var budgetSkipped = false
                        synchronized(b64EncodeLock) {
                            if (entry.cancelled) {
                                // Post-encode cancellation check below releases any reservation.
                            } else if (totalReservedB64Chars.get() + estChars > MAX_QUEUED_B64_CHARS) {
                                budgetSkipped = true
                            } else {
                                totalReservedB64Chars.addAndGet(estChars)
                                entry.reservedB64Chars.set(estChars)
                                encodedB64 = Base64.encodeToString(finalFile.readBytes(), Base64.NO_WRAP)
                            }
                        }
                        // Base64 is now in RAM; release the StagedMediaCache lease immediately (12-min idle TTL still protects reuse).
                        if (acquiredLeaseId.isNotEmpty()) {
                            StagedMediaCache.release(acquiredLeaseId)
                            acquiredLeaseId = ""
                        }
                        if (entry.cancelled || budgetSkipped || encodedB64 == null) {
                            entry.clearB64AndReleaseBudget()
                            if (budgetSkipped && !entry.cancelled) {
                                Log.w(TAG, "WebViewPrewarmer: skipping preupload #$key (est=$estChars chars) to stay within memory budget")
                            }
                            mainHandler.post {
                                if (preuploads[key] === entry) preuploads.remove(key)
                            }
                            return@execute
                        }
                        val b64 = encodedB64
                        mainHandler.post {
                            if (entry.cancelled || preuploads[key] !== entry) {
                                entry.clearB64AndReleaseBudget()
                                return@post
                            }
                            entry.finalStagedName = staged.displayName.ifEmpty { stagedName }
                            entry.resolvedMime = staged.mimeType.ifEmpty { mime }
                            entry.originalBytes = staged.originalBytes
                            entry.finalBytes = finalLen
                            entry.stagedStatus = staged.status
                            entry.b64 = b64
                            entry.stage = PreuploadStage.READY_TO_INJECT
                            Log.i(TAG, "WebViewPrewarmer: staged preupload #$key (${entry.finalStagedName}, ${finalLen / 1024}KB)")
                            notifyStatusOnMain(entry)
                            pumpNextPreuploadOnMain()
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "WebViewPrewarmer: staging preupload #$key failed", t)
                entry.clearB64AndReleaseBudget()
                if (acquiredLeaseId.isNotEmpty()) {
                    StagedMediaCache.release(acquiredLeaseId)
                }
                mainHandler.post {
                    if (preuploads[key] === entry) {
                        entry.stagedStatus = StagedMediaCache.StagedFileStatus.FAILED
                        preuploads.remove(key)
                        notifyStatusOnMain(entry)
                    }
                }
            }
        }
        return key
    }

    /**
     * Immediately cancels an in-flight or already-uploaded attachment (called when the user taps
     * a thumbnail to edit/crop it OR deletes it with `×`). Must be called on the main thread.
     */
    fun cancelPreupload(key: Long) {
        if (key <= 0L) return
        val entry = preuploads.remove(key) ?: return
        entry.cancelled = true
        entry.clearB64AndReleaseBudget()
        Log.i(TAG, "WebViewPrewarmer: cancelling preupload #$key (stage=${entry.stage}, name=${entry.finalStagedName})")

        when (entry.stage) {
            PreuploadStage.STAGING,
            PreuploadStage.READY_TO_INJECT,
            PreuploadStage.READY_TO_STREAM_UPLOAD,
            PreuploadStage.OVER_LIMIT -> {
                entry.releaseStagedLease()
            }
            PreuploadStage.CHOOSER_TRIGGERED -> {
                if (pendingPrewarmChooserEntry === entry) {
                    clearPendingPrewarmChooser("cancel-preupload-$key", closeJsMenu = true)
                }
                entry.releaseStagedLease()
                pumpNextPreuploadOnMain()
            }
            PreuploadStage.PUMPING_CHUNKS -> {
                chunkPumpToken.incrementAndGet()
                if (activeInjectEntry === entry) activeInjectEntry = null
                current?.webView?.evaluateJavascript(
                    "try{window.__webminiCancelledPreuploads=window.__webminiCancelledPreuploads||{};window.__webminiCancelledPreuploads[$key]=1;if(window.__webminiPreuploadBuffers)delete window.__webminiPreuploadBuffers[$key];}catch(e){}",
                    null,
                )
                entry.releaseStagedLease()
                pumpNextPreuploadOnMain()
            }
            PreuploadStage.INJECTED_PENDING_ACK -> {
                current?.dirtyPreupload = true
                entry.releaseStagedLease()
            }
            PreuploadStage.STREAMING_UPLOADING -> {
                clearStreamUploadTimer()
                if (activeStreamUploadEntry === entry) activeStreamUploadEntry = null
                current?.let { handle ->
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                }
                entry.releaseStagedLease()
            }
            PreuploadStage.INJECTED,
            PreuploadStage.STREAM_UPLOADED -> {
                current?.let { handle ->
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                }
                entry.releaseStagedLease()
            }
        }
    }

    /** Cancels all queued or injected pre-uploads (e.g. when overlay is dismissed without sending). */
    fun cancelAllPreuploads() {
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        clearStreamUploadTimer()
        clearPendingPrewarmChooser("cancel-all", closeJsMenu = true)
        val copy = preuploads.values.toList()
        val active = activeInjectEntry
        val activeStream = activeStreamUploadEntry
        preuploads.clear()
        for (e in copy) {
            e.cancelled = true
            e.clearB64AndReleaseBudget()
            e.releaseStagedLease()
        }
        active?.let {
            it.cancelled = true
            it.clearB64AndReleaseBudget()
            it.releaseStagedLease()
        }
        activeStream?.let {
            it.cancelled = true
            it.clearB64AndReleaseBudget()
            it.releaseStagedLease()
        }
        activeInjectEntry = null
        activeStreamUploadEntry = null
        val handle = current
        val touchedDom = copy.any { isDomTouchedStage(it.stage) } ||
            (active != null && isDomTouchedStage(active.stage)) ||
            (activeStream != null && isDomTouchedStage(activeStream.stage))
        val hadPumping = copy.any { it.stage == PreuploadStage.PUMPING_CHUNKS } ||
            active?.stage == PreuploadStage.PUMPING_CHUNKS
        if (handle != null && touchedDom) {
            // Reset headless page cleanly so reopening the widget within 10s can NEVER leak an old/pending image!
            resetDirtyPrewarmedPage(handle)
        } else if (handle != null && hadPumping) {
            handle.webView.evaluateJavascript("try{delete window.__webminiPreuploadBuffers;}catch(e){}", null)
        }
    }

    /** Resets the prewarmed page if launching MainActivity failed after pre-uploads were already injected. */
    fun invalidateAfterFailedSubmit() {
        val handle = current ?: return
        resetDirtyPrewarmedPage(handle)
    }

    /**
     * Reconciles current [activeKeys] in [QuickAskOverlayActivity] right at Send time so we know
     * with 100% certainty which attachments are already inside the prewarmed Gemini composer vs
     * which must be sent via `Intent.clipData`.
     *
     * If any removal is still unconfirmed or failed, marks the prewarmed page for clean reload
     * and returns an empty set so a cancelled/pre-edit image can NEVER leak!
     */
    fun reconcileForSubmit(
        context: Context,
        activeKeys: List<Long>,
        targetMode: String = "",
    ): Set<Long> {
        // Cancel any idle/picker release TTL immediately so the prewarmed WebView cannot be destroyed mid-handoff.
        mainHandler.removeCallbacks(releaseRunnable)
        val handle = current
        if (handle == null || handle.loadFailed || !handle.pageFinished || !isHomeOrigin(handle) || !isProxyAligned(context, handle)) {
            clearPendingPrewarmChooser("reconcile-unusable", closeJsMenu = false)
            abortUnfinishedPreuploads()
            return emptySet()
        }
        val cleanTargetMode = ModelCatalogStore.sanitizeMode(targetMode)
        val activeSet = activeKeys.filter { it > 0L }.toSet()
        val hasOrphanUploaded = preuploads.values.any { entry ->
            entry.key !in activeSet && isDomTouchedStage(entry.stage)
        }
        val hasPendingAck = activeInjectEntry?.stage == PreuploadStage.INJECTED_PENDING_ACK ||
            preuploads.values.any { it.stage == PreuploadStage.INJECTED_PENDING_ACK }
        val hasModeMismatchAttach = cleanTargetMode.isNotEmpty() && preuploads.values.any { entry ->
            entry.key in activeSet &&
                isDomTouchedStage(entry.stage) &&
                !entry.mode.equals(cleanTargetMode, ignoreCase = true)
        }
        if (handle.dirtyPreupload || inFlightRemovals.isNotEmpty() || hasOrphanUploaded || hasPendingAck || hasModeMismatchAttach) {
            Log.w(
                TAG,
                "WebViewPrewarmer: unconfirmed/dirty/pending-ack/mode-mismatch preupload at submit " +
                    "(dirty=${handle.dirtyPreupload}, rem=${inFlightRemovals.size}, orphan=$hasOrphanUploaded, " +
                    "pendingAck=$hasPendingAck, modeMismatch=$hasModeMismatchAttach); forcing clean reload",
            )
            clearPendingPrewarmChooser("reconcile-dirty", closeJsMenu = false)
            handle.loadFailed = true
            handle.pageFinished = false
            abortUnfinishedPreuploads()
            return emptySet()
        }

        // Stop pumping any not-yet-dispatched chunks or pending Track A chooser triggers.
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        clearPendingPrewarmChooser("reconcile-submit", closeJsMenu = true)
        clearStreamUploadTimer()
        val readyKeys = LinkedHashSet<Long>()
        var adoptedStreaming = false
        for (key in activeKeys) {
            val entry = preuploads[key] ?: continue
            val modeOk = cleanTargetMode.isEmpty() || entry.mode.equals(cleanTargetMode, ignoreCase = true)
            if (!entry.cancelled && modeOk &&
                (entry.stage == PreuploadStage.INJECTED || entry.stage == PreuploadStage.STREAM_UPLOADED)
            ) {
                readyKeys.add(key)
                entry.releaseStagedLease()
            } else if (!entry.cancelled && modeOk && entry.stage == PreuploadStage.STREAMING_UPLOADING) {
                // Seamless adoption: the file is ALREADY streaming into Gemini's composer!
                // Release lease (12-min idle TTL keeps the staged file alive while Chromium finishes reading).
                readyKeys.add(key)
                adoptedStreaming = true
                entry.releaseStagedLease()
            } else if (!entry.cancelled && modeOk &&
                entry.stage == PreuploadStage.READY_TO_STREAM_UPLOAD &&
                handle.pendingChooserHandOff == null &&
                entry.stagedContentUri != null &&
                activeKeys.size == 1
            ) {
                // Track B instant handoff: transfer lease ownership to PrewarmedHandle for MainActivity -> FileChooser.armAdoptPendingUri!
                handle.pendingChooserHandOff = PendingChooserHandOff(
                    contentUri = entry.stagedContentUri!!,
                    leaseId = entry.leaseId,
                    displayName = entry.finalStagedName,
                    mimeType = entry.resolvedMime,
                    finalBytes = entry.finalBytes,
                )
                entry.leaseId = ""
            } else {
                entry.cancelled = true
                entry.clearB64AndReleaseBudget()
                entry.releaseStagedLease()
            }
        }
        // Release any remaining non-active entries cleanly.
        for ((k, e) in preuploads) {
            if (k !in activeSet) {
                e.cancelled = true
                e.clearB64AndReleaseBudget()
                e.releaseStagedLease()
            }
        }
        handle.hasAdoptedStreamingUpload = adoptedStreaming
        preuploads.clear()
        activeInjectEntry = null
        activeStreamUploadEntry = null
        Log.i(
            TAG,
            "WebViewPrewarmer: reconciled submit -> ${readyKeys.size}/${activeKeys.size} ready (adoptedStreaming=$adoptedStreaming, trackBHandoff=${handle.pendingChooserHandOff != null})",
        )
        return readyKeys
    }

    internal fun onJsPreuploadStreamDone(
        callerBridge: DelegatingWebAppBridge,
        uploadKey: Long,
        ok: Boolean,
        detail: String?,
    ) {
        mainHandler.post {
            val handle = current ?: return@post
            if (handle.bridge !== callerBridge || !isHomeOrigin(handle)) return@post
            val entry = activeStreamUploadEntry?.takeIf {
                it.key == uploadKey &&
                    it.stage == PreuploadStage.STREAMING_UPLOADING &&
                    it.pageEpoch == handle.pageEpoch
            } ?: return@post
            activeStreamUploadEntry = null
            clearStreamUploadTimer()
            Log.i(TAG, "WebViewPrewarmer: stream preupload ack key=$uploadKey ok=$ok detail=${detail.orEmpty()}")
            if (entry.cancelled) {
                entry.releaseStagedLease()
                if (ok) {
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                } else if (inFlightRemovals.isEmpty()) {
                    handle.dirtyPreupload = false
                }
                pumpNextPreuploadOnMain()
                maybeDispatchPendingModelSwitchOnMain(handle)
                return@post
            }
            if (ok) {
                entry.stage = PreuploadStage.STREAM_UPLOADED
                notifyStatusOnMain(entry)
                Log.i(TAG, "WebViewPrewarmer: stream preupload #$uploadKey (${entry.finalStagedName}) confirmed in Gemini composer!")
            } else {
                Log.w(TAG, "WebViewPrewarmer: stream preupload #$uploadKey failed ($detail); degrading to Track B")
                entry.stage = PreuploadStage.READY_TO_STREAM_UPLOAD
                notifyStatusOnMain(entry)
            }
            pumpNextPreuploadOnMain()
            maybeDispatchPendingModelSwitchOnMain(handle)
        }
    }

    internal fun onJsPreuploadResult(callerBridge: DelegatingWebAppBridge, uploadKey: Long, ok: Boolean) {
        mainHandler.post {
            val handle = current ?: return@post
            if (handle.bridge !== callerBridge || !isHomeOrigin(handle)) return@post
            // Strictly accept ACK ONLY for the active INJECTED_PENDING_ACK entry on the same pageEpoch!
            val entry = activeInjectEntry?.takeIf {
                it.key == uploadKey &&
                    it.stage == PreuploadStage.INJECTED_PENDING_ACK &&
                    it.pageEpoch == handle.pageEpoch
            } ?: return@post
            activeInjectEntry = null
            clearInjectAckTimer()
            entry.clearB64AndReleaseBudget()
            if (entry.cancelled) {
                if (ok) {
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                } else if (inFlightRemovals.isEmpty()) {
                    // Gemini rejected/never attached the cancelled file -> no stale attachment in DOM.
                    handle.dirtyPreupload = false
                }
                pumpNextPreuploadOnMain()
                maybeDispatchPendingModelSwitchOnMain(handle)
                return@post
            }
            if (ok) {
                entry.stage = PreuploadStage.INJECTED
                Log.i(TAG, "WebViewPrewarmer: preupload #$uploadKey (${entry.finalStagedName}) confirmed in Gemini composer!")
            } else {
                Log.w(TAG, "WebViewPrewarmer: preupload #$uploadKey did not attach; will fall back on Send")
                if (preuploads[uploadKey] === entry) preuploads.remove(uploadKey)
            }
            pumpNextPreuploadOnMain()
            maybeDispatchPendingModelSwitchOnMain(handle)
        }
    }

    internal fun onJsPreuploadRemoved(callerBridge: DelegatingWebAppBridge, removeToken: Long, ok: Boolean) {
        mainHandler.post {
            val handle = current ?: return@post
            if (handle.bridge !== callerBridge || !isHomeOrigin(handle)) return@post
            val removalEpoch = inFlightRemovalEpochs.remove(removeToken)
            val timeout = inFlightRemovals.remove(removeToken) ?: return@post
            mainHandler.removeCallbacks(timeout)
            if (removalEpoch != handle.pageEpoch) return@post
            if (ok) {
                if (inFlightRemovals.isEmpty() && activeInjectEntry?.cancelled != true && activeStreamUploadEntry?.cancelled != true) {
                    handle.dirtyPreupload = false
                }
                Log.i(TAG, "WebViewPrewarmer: preuploaded attachment cleanly cancelled & removed from Gemini")
                pumpNextPreuploadOnMain()
                maybeDispatchPendingModelSwitchOnMain(handle)
            } else {
                Log.w(TAG, "WebViewPrewarmer: DOM removal unconfirmed; reloading headless Gemini cleanly")
                resetDirtyPrewarmedPage(handle)
            }
        }
    }

    /**
     * Hands over the pre-warmed [WebView] to a cold-starting [MainActivity], rebinding its
     * [MutableContextWrapper] to [activity]. Returns null if none is ready.
     */
    fun takeFor(activity: Activity, forQuickAsk: Boolean = false): PrewarmedHandle? {
        prewarmToken.incrementAndGet()
        mainHandler.removeCallbacks(releaseRunnable)
        clearModelSwitchTimer()
        clearCatalogProbeTimer()
        queuedTargetMode = ""
        queuedTargetModel = ""
        queuedTargetThinking = ""
        queuedProbeAfterSwitch = false
        pendingProbeForce = false
        prewarmingInProgress = false
        val hasPendingRemovals = inFlightRemovals.isNotEmpty()
        val hasPendingInject = activeInjectEntry != null || activeStreamUploadEntry != null
        val hasUnreconciledPreuploads = preuploads.values.any { isDomTouchedStage(it.stage) }
        clearPendingPrewarmChooser("take-for", closeJsMenu = false)
        abortUnfinishedPreuploads()
        val handle = current ?: return null
        current = null
        // Immediately abort any running offscreen probe so its restoreTab can never race with MainActivity.
        val hadInFlightSwitch = handle.modelSwitchInFlight
        val hadAppliedSwitch = handle.appliedMode.isNotEmpty() || handle.appliedModel.isNotEmpty()
        runCatching {
            val abortJs = if (hadInFlightSwitch) {
                "try{window.__geminiAbortModelProbe&&window.__geminiAbortModelProbe();window.__geminiAbortModelSwitch&&window.__geminiAbortModelSwitch();}catch(e){}"
            } else {
                "try{window.__geminiAbortModelProbe&&window.__geminiAbortModelProbe();}catch(e){}"
            }
            handle.webView.evaluateJavascript(abortJs, null)
        }
        // Only force a fresh reload on QuickAsk if an offscreen cross-tab probe was mid-flight;
        // for normal launcher entry (!forQuickAsk), also reload if QuickAsk had applied/started a cancelled switch.
        val midProbe = handle.catalogProbeInFlight
        val cancelledQuickAskSwitch = !forQuickAsk && (hadInFlightSwitch || hadAppliedSwitch)
        val safeModeMismatch = handle.safeModeAtCreation != activity.isSafeModeEnabled()
        handle.catalogProbeInFlight = false
        handle.modelSwitchInFlight = false
        if (shouldReloadOnTakeFor(
                proxyAligned = isProxyAligned(activity, handle),
                safeModeMismatch = safeModeMismatch,
                dirtyPreupload = handle.dirtyPreupload,
                hasPendingRemovals = hasPendingRemovals,
                hasPendingInject = hasPendingInject,
                hasUnreconciledPreuploads = hasUnreconciledPreuploads,
                hasAdoptedStreamingUpload = handle.hasAdoptedStreamingUpload,
                forQuickAsk = forQuickAsk,
                midProbe = midProbe,
                cancelledQuickAskSwitch = cancelledQuickAskSwitch,
            )
        ) {
            Log.i(
                TAG,
                "WebViewPrewarmer: state mismatch on adopt (safeModeMismatch=$safeModeMismatch, dirty=${handle.dirtyPreupload}, midProbe=$midProbe, cancelledSwitch=$cancelledQuickAskSwitch); forcing fresh reload",
            )
            handle.pendingChooserHandOff?.let { StagedMediaCache.release(it.leaseId) }
            handle.pendingChooserHandOff = null
            handle.hasAdoptedStreamingUpload = false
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

    /** Returns true if the prewarmed WebView already applied or queued a non-default mode/model switch. */
    fun hasPrewarmedSwitchState(): Boolean {
        val h = current
        return queuedTargetMode.isNotEmpty() || queuedTargetModel.isNotEmpty() ||
            (h != null && (
                h.appliedMode.isNotEmpty() || h.appliedModel.isNotEmpty() ||
                    h.pendingTargetMode.isNotEmpty() || h.pendingTargetModel.isNotEmpty()
                ))
    }

    /** Shortens TTL when the user dismisses [QuickAskOverlayActivity] without sending. */
    fun scheduleReleaseAfterCancel() {
        queuedTargetMode = ""
        queuedTargetModel = ""
        queuedTargetThinking = ""
        queuedProbeAfterSwitch = false
        pendingProbeForce = false
        if (current != null || prewarmingInProgress) {
            scheduleRelease(CANCEL_TTL_MS)
        }
    }

    /** Immediately destroys any un-adopted prewarmed WebView and invalidates in-flight callbacks. */
    fun releaseUnused(reason: String = "manual", deferDestroy: Boolean = false) {
        prewarmToken.incrementAndGet()
        mainHandler.removeCallbacks(releaseRunnable)
        clearModelSwitchTimer()
        clearCatalogProbeTimer()
        queuedTargetMode = ""
        queuedTargetModel = ""
        queuedTargetThinking = ""
        queuedProbeAfterSwitch = false
        pendingProbeForce = false
        prewarmingInProgress = false
        clearPendingPrewarmChooser("release-unused-$reason", closeJsMenu = false)
        abortUnfinishedPreuploads()
        val handle = current ?: return
        current = null
        handle.pendingChooserHandOff?.let { StagedMediaCache.release(it.leaseId) }
        handle.pendingChooserHandOff = null
        Log.i(TAG, "WebViewPrewarmer: releasing unused prewarmed WebView ($reason)")
        if (deferDestroy) {
            // Renderer process is gone: NEVER touch the dead WebView synchronously. Drop references
            // only, then stop/client/destroy on a later main-loop frame.
            handle.bridge.delegate = null
            mainHandler.post {
                runCatching {
                    handle.webView.stopLoading()
                    handle.webView.webViewClient = WebViewClient()
                    handle.webView.destroy()
                }.onFailure { Log.w(TAG, "WebViewPrewarmer destroy failed", it) }
            }
        } else {
            try {
                handle.bridge.delegate = null
                handle.webView.stopLoading()
                handle.webView.webViewClient = WebViewClient()
                handle.webView.destroy()
            } catch (t: Throwable) {
                Log.w(TAG, "WebViewPrewarmer destroy failed", t)
            }
        }
        if (reason == "idle-timeout" && !MainActivity.isCurrentlyForeground()) {
            EmbeddedProxyManager.stopNow(clearWebView = true)
        }
    }

    private fun isProxyAligned(context: Context, handle: PrewarmedHandle): Boolean {
        val wantsEmbedded = EmbeddedProxyManager.shouldUseEmbedded(context)
        return if (wantsEmbedded) {
            handle.proxyPortAtStart > 0 &&
                handle.proxyPortAtStart == EmbeddedProxyManager.activePort &&
                EmbeddedProxyManager.isWebViewProxyBoundToCurrentPort()
        } else {
            handle.proxyPortAtStart == 0
        }
    }

    private fun isHomeOrigin(handle: PrewarmedHandle): Boolean {
        val url = handle.webView.url ?: return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        return "https".equals(uri.scheme, ignoreCase = true) &&
            SiteConfig.HOME_HOST.equals(uri.host, ignoreCase = true)
    }

    private fun clearModelSwitchTimer() {
        modelSwitchTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        modelSwitchTimeoutRunnable = null
    }

    private fun clearCatalogProbeTimer() {
        catalogProbeTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        catalogProbeTimeoutRunnable = null
    }

    /**
     * Records a user-selected model / thinking level from [QuickAskOverlayActivity] and
     * silently pre-switches the headless prewarmed WebView while the user finishes typing.
     */
    fun requestModelSwitch(
        context: Context,
        targetMode: String,
        targetModel: String,
        targetThinking: String,
        probeAfterSwitch: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (appCtx.isSafeModeEnabled()) return
        if (MainActivity.isAlive()) return
        val cleanMode = ModelCatalogStore.sanitizeMode(targetMode)
        val cleanModel = ModelCatalogStore.sanitizeName(targetModel)
        val cleanThinking = ModelCatalogStore.sanitizeName(targetThinking)
        if (cleanMode.isEmpty() && cleanModel.isEmpty() && cleanThinking.isEmpty()) return
        val handle = current
        if (handle == null) {
            queuedTargetMode = cleanMode
            queuedTargetModel = cleanModel
            queuedTargetThinking = cleanThinking
            if (probeAfterSwitch) queuedProbeAfterSwitch = true
            if (!prewarmingInProgress) {
                prewarmForQuickAsk(appCtx)
            }
            return
        }
        // If user switches Chat <-> Task after attachments were already staged/injected in another mode:
        // - Pending-ACK or already-removing DOM states cannot be synchronously verified clean -> reload cleanly.
        // - Pumping-chunks entries must tombstone & purge their JS Base64 buffer.
        // - Strictly confirmed INJECTED entries can be cleanly removed from DOM (~130ms) without full-page reload.
        if (cleanMode.isNotEmpty() && preuploads.values.any { !it.mode.equals(cleanMode, ignoreCase = true) }) {
            val otherModeStages = preuploads.values
                .filter { !it.mode.equals(cleanMode, ignoreCase = true) }
                .map { it.stage }
            val hasActivePendingOrStream =
                activeInjectEntry?.stage == PreuploadStage.INJECTED_PENDING_ACK ||
                    activeStreamUploadEntry != null ||
                    pendingPrewarmChooserEntry != null
            val cleanupAction = classifyModeSwitchAction(
                otherModeStages = otherModeStages,
                hasInFlightRemovals = inFlightRemovals.isNotEmpty(),
                hasActivePendingAckOrStream = hasActivePendingOrStream,
            )
            val pumpingEntry = activeInjectEntry?.takeIf { it.stage == PreuploadStage.PUMPING_CHUNKS }
            val injectedEntry = preuploads.values.firstOrNull {
                !it.mode.equals(cleanMode, ignoreCase = true) &&
                    (it.stage == PreuploadStage.INJECTED || it.stage == PreuploadStage.STREAM_UPLOADED)
            }
            if (cleanupAction == ModeSwitchCleanupAction.RETARGET_MODE) {
                var retargeted = 0
                preuploads.values.forEach { e ->
                    if (!e.mode.equals(cleanMode, ignoreCase = true)) {
                        e.mode = cleanMode
                        retargeted++
                    }
                }
                Log.i(TAG, "WebViewPrewarmer: preserved $retargeted pre-DOM preupload(s) across mode switch -> $cleanMode")
            } else {
                if (pumpingEntry != null) {
                    val pKey = pumpingEntry.key
                    handle.webView.evaluateJavascript(
                        "try{window.__webminiCancelledPreuploads=window.__webminiCancelledPreuploads||{};window.__webminiCancelledPreuploads[$pKey]=1;if(window.__webminiPreuploadBuffers)delete window.__webminiPreuploadBuffers[$pKey];}catch(e){}",
                        null,
                    )
                }
                if (cleanupAction == ModeSwitchCleanupAction.RESET_PAGE) {
                    handle.pendingTargetMode = cleanMode
                    handle.pendingTargetModel = cleanModel
                    handle.pendingTargetThinking = cleanThinking
                    if (probeAfterSwitch) handle.pendingProbeAfterSwitch = true
                    resetDirtyPrewarmedPage(handle)
                    return
                }
                clearPendingPrewarmChooser("mode-switch", closeJsMenu = true)
                abortUnfinishedPreuploads()
                if (cleanupAction == ModeSwitchCleanupAction.DOM_REMOVE &&
                    injectedEntry != null && handle.pageFinished && !handle.loadFailed && isHomeOrigin(handle)
                ) {
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, injectedEntry, forceClearAll = true)
                }
            }
        }
        handle.pendingTargetMode = cleanMode
        handle.pendingTargetModel = cleanModel
        handle.pendingTargetThinking = cleanThinking
        if (probeAfterSwitch) handle.pendingProbeAfterSwitch = true
        if (handle.catalogProbeInFlight) {
            clearCatalogProbeTimer()
            handle.catalogProbeInFlight = false
        }
        if (handle.pageFinished && !handle.loadFailed && isHomeOrigin(handle)) {
            if (!hasInFlightPreupload() && inFlightRemovals.isEmpty()) {
                dispatchPrewarmedModelSwitchOnMain(handle)
            }
        }
    }

    internal fun onJsModelCatalogSynced(callerBridge: DelegatingWebAppBridge, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.length > 12_288) return
        mainHandler.post {
            val handle = current ?: return@post
            if (handle.bridge !== callerBridge || !isHomeOrigin(handle)) return@post
            val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            if (obj != null) {
                val isOffscreenProbeComplete =
                    obj.optString("source", "").equals("offscreen_probe", ignoreCase = true) &&
                        obj.optBoolean("probeComplete", false)
                if (isOffscreenProbeComplete && handle.catalogProbeInFlight && handle.catalogProbeEpoch == handle.pageEpoch) {
                    clearCatalogProbeTimer()
                    handle.catalogProbeInFlight = false
                }
                if (isOffscreenProbeComplete && !obj.optBoolean("restored", true)) {
                    // Probe failed to restore the original mode tab: force a clean reload before adopting.
                    handle.dirtyPreupload = true
                }
            }
            val appCtx = appContextRef ?: handle.contextWrapper.applicationContext
            // Sync initial default mode accurately before any user pre-switch, but never let unsubmitted
            // offscreen pre-switches overwrite persisted currentMode.
            val allowModeUpdate = !hasPrewarmedSwitchState() && !handle.modelSwitchInFlight
            ModelCatalogStore.mergeFromJsJson(appCtx, rawJson, allowUpdateCurrentMode = allowModeUpdate)
            pumpNextPreuploadOnMain()
        }
    }

    internal fun onJsModelSwitchResult(
        callerBridge: DelegatingWebAppBridge,
        token: Long,
        ok: Boolean,
        appliedMode: String?,
        appliedModel: String?,
        appliedThinking: String?,
        detail: String?,
    ) {
        mainHandler.post {
            val handle = current ?: return@post
            if (handle.bridge !== callerBridge || !isHomeOrigin(handle)) return@post
            // Strictly accept ONLY the currently in-flight switch token on the matching pageEpoch.
            if (!handle.modelSwitchInFlight || token != handle.inFlightSwitchToken || handle.pageEpoch != handle.inFlightSwitchEpoch) {
                return@post
            }
            clearModelSwitchTimer()
            handle.modelSwitchInFlight = false
            val cleanMode = ModelCatalogStore.sanitizeMode(appliedMode)
            val cleanModel = ModelCatalogStore.sanitizeName(appliedModel)
            val cleanThinking = ModelCatalogStore.sanitizeName(appliedThinking)
            if (ok) {
                if (cleanMode.isNotEmpty()) handle.appliedMode = cleanMode
                if (cleanModel.isNotEmpty()) handle.appliedModel = cleanModel
                if (cleanThinking.isNotEmpty()) handle.appliedThinking = cleanThinking
                // NOTE: Do NOT overwrite persisted ModelCatalogStore.currentMode here before the user submits,
                // otherwise cancelling Quick-Ask would desync the next session's highlighted UI from Gemini's default tab!
            }
            val safeDetail = ModelCatalogStore.sanitizeSubtitle(detail)
            Log.i(TAG, "WebViewPrewarmer: model switch #$token ok=$ok ($cleanMode/$cleanModel/$cleanThinking) detail=$safeDetail")
            val pendingMd = handle.pendingTargetMode
            val pendingM = handle.pendingTargetModel
            val pendingT = handle.pendingTargetThinking
            val changedSinceDispatch =
                !pendingMd.equals(handle.inFlightTargetMode, ignoreCase = true) ||
                    !pendingM.equals(handle.inFlightTargetModel, ignoreCase = true) ||
                    !pendingT.equals(handle.inFlightTargetThinking, ignoreCase = true)
            if (changedSinceDispatch && !hasInFlightPreupload() && inFlightRemovals.isEmpty()) {
                dispatchPrewarmedModelSwitchOnMain(handle)
            }
            if (!changedSinceDispatch) {
                if (handle.pendingProbeAfterSwitch && !handle.modelSwitchInFlight &&
                    !hasInFlightPreupload() && inFlightRemovals.isEmpty()
                ) {
                    handle.pendingProbeAfterSwitch = false
                    val ctx = appContextRef ?: handle.contextWrapper.applicationContext
                    requestModelCatalogRefresh(ctx, handle.appliedMode.ifEmpty { cleanMode }, force = true)
                } else {
                    pumpNextPreuploadOnMain()
                }
            }
        }
    }

    private fun maybeDispatchPendingModelSwitchOnMain(handle: PrewarmedHandle) {
        if (current !== handle || handle.loadFailed || !handle.pageFinished || !isHomeOrigin(handle)) return
        if (handle.modelSwitchInFlight || hasInFlightPreupload() || inFlightRemovals.isNotEmpty()) return
        val wantMd = handle.pendingTargetMode
        val wantM = handle.pendingTargetModel
        val wantT = handle.pendingTargetThinking
        if (wantMd.isEmpty() && wantM.isEmpty() && wantT.isEmpty()) return
        val alreadyApplied =
            (wantMd.isEmpty() || wantMd.equals(handle.appliedMode, ignoreCase = true)) &&
                (wantM.isEmpty() || wantM.equals(handle.appliedModel, ignoreCase = true)) &&
                (wantT.isEmpty() || wantT.equals(handle.appliedThinking, ignoreCase = true))
        if (!alreadyApplied) {
            dispatchPrewarmedModelSwitchOnMain(handle)
        }
    }

    private fun dispatchPrewarmedModelSwitchOnMain(handle: PrewarmedHandle) {
        if (current !== handle || handle.loadFailed || !handle.pageFinished || !isHomeOrigin(handle)) return
        if (hasInFlightPreupload() || inFlightRemovals.isNotEmpty()) return
        if (handle.modelSwitchInFlight) return
        if (handle.catalogProbeInFlight) {
            clearCatalogProbeTimer()
            handle.catalogProbeInFlight = false
        }
        val wantMd = handle.pendingTargetMode
        val wantM = handle.pendingTargetModel
        val wantT = handle.pendingTargetThinking
        if (wantMd.isEmpty() && wantM.isEmpty() && wantT.isEmpty()) return
        val token = modelSwitchSeq.incrementAndGet()
        val myEpoch = handle.pageEpoch
        handle.inFlightTargetMode = wantMd
        handle.inFlightTargetModel = wantM
        handle.inFlightTargetThinking = wantT
        handle.inFlightSwitchToken = token
        handle.inFlightSwitchEpoch = myEpoch
        handle.modelSwitchInFlight = true
        clearModelSwitchTimer()
        val timeout = Runnable {
            if (current === handle && handle.modelSwitchInFlight &&
                handle.inFlightSwitchToken == token && handle.pageEpoch == myEpoch
            ) {
                Log.w(TAG, "WebViewPrewarmer: model switch #$token timed out after ${MODEL_SWITCH_TIMEOUT_MS}ms")
                handle.modelSwitchInFlight = false
                modelSwitchTimeoutRunnable = null
                val changed = !handle.pendingTargetMode.equals(handle.inFlightTargetMode, ignoreCase = true) ||
                    !handle.pendingTargetModel.equals(handle.inFlightTargetModel, ignoreCase = true) ||
                    !handle.pendingTargetThinking.equals(handle.inFlightTargetThinking, ignoreCase = true)
                if (changed && !hasInFlightPreupload() && inFlightRemovals.isEmpty()) {
                    dispatchPrewarmedModelSwitchOnMain(handle)
                } else if (handle.pendingProbeAfterSwitch && !handle.modelSwitchInFlight &&
                    !hasInFlightPreupload() && inFlightRemovals.isEmpty()
                ) {
                    handle.pendingProbeAfterSwitch = false
                    val ctx = appContextRef ?: handle.contextWrapper.applicationContext
                    requestModelCatalogRefresh(ctx, handle.appliedMode.ifEmpty { handle.pendingTargetMode }, force = true)
                } else {
                    pumpNextPreuploadOnMain()
                }
            }
        }
        modelSwitchTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, MODEL_SWITCH_TIMEOUT_MS)
        val jsMode = JSONObject.quote(wantMd)
        val jsModel = JSONObject.quote(wantM)
        val jsThinking = JSONObject.quote(wantT)
        handle.webView.evaluateJavascript(
            "try{if(window.__geminiSelectModelAndThinking){window.__geminiSelectModelAndThinking($jsModel,$jsThinking,$token,null,$jsMode);}else if(window.AndroidBridge&&window.AndroidBridge.onModelSwitchResult){window.AndroidBridge.onModelSwitchResult($token,false,'','','','js-missing');}}catch(e){try{window.AndroidBridge&&window.AndroidBridge.onModelSwitchResult($token,false,'','','','js-error');}catch(e2){}}",
            null,
        )
    }

    private fun maybeProbeModelCatalogOnMain(handle: PrewarmedHandle, expectedEpoch: Long, force: Boolean = false) {
        val appCtx = appContextRef ?: handle.contextWrapper.applicationContext
        if (appCtx.isSafeModeEnabled()) return
        mainHandler.postDelayed({
            val liveCtx = appContextRef ?: handle.contextWrapper.applicationContext
            if (liveCtx.isSafeModeEnabled()) return@postDelayed
            if (current !== handle || handle.pageEpoch != expectedEpoch || handle.loadFailed || !handle.pageFinished || !isHomeOrigin(handle)) {
                return@postDelayed
            }
            if (handle.pendingTargetMode.isNotEmpty() || handle.pendingTargetModel.isNotEmpty() || handle.pendingTargetThinking.isNotEmpty()) {
                if (force) handle.pendingProbeAfterSwitch = true
                if (!hasInFlightPreupload() && inFlightRemovals.isEmpty()) {
                    dispatchPrewarmedModelSwitchOnMain(handle)
                }
                return@postDelayed
            }
            // Never run cross-tab dual-mode probe when attachments are queued/preuploaded (tab switch clears composer attachments!).
            if (preuploads.isNotEmpty() || hasInFlightPreupload() || inFlightRemovals.isNotEmpty()) {
                return@postDelayed
            }
            if (handle.catalogProbeTriggered || handle.modelSwitchInFlight) return@postDelayed
            handle.catalogProbeTriggered = true
            handle.catalogProbeInFlight = true
            handle.catalogProbeEpoch = handle.pageEpoch
            clearCatalogProbeTimer()
            val probeTimeout = Runnable {
                if (current === handle && handle.pageEpoch == expectedEpoch) {
                    handle.catalogProbeInFlight = false
                    catalogProbeTimeoutRunnable = null
                    pumpNextPreuploadOnMain()
                }
            }
            catalogProbeTimeoutRunnable = probeTimeout
            mainHandler.postDelayed(probeTimeout, CATALOG_PROBE_TIMEOUT_MS)
            val forceJs = if (force) "true" else "false"
            Log.i(TAG, "WebViewPrewarmer: probing live Gemini model & thinking catalog offscreen (force=$force)")
            handle.webView.evaluateJavascript(
                "try{if(window.__geminiProbeModelCatalog){window.__geminiProbeModelCatalog(true,{force:$forceJs,allowCrossTab:true,abortOnUserInput:false});}}catch(e){}",
                null,
            )
        }, 900L)
    }

    private fun clearInjectAckTimer() {
        activeInjectTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeInjectTimeoutRunnable = null
    }

    private fun clearStreamUploadTimer() {
        activeStreamUploadTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeStreamUploadTimeoutRunnable = null
    }

    /**
     * Unified 7-point cleanup for any pending offscreen Track A file-chooser trigger.
     * Guarantees [pendingPrewarmChooserCallback] never leaks uninvoked (which would freeze
     * Chromium's `<input type="file">`) and optionally closes Gemini's "+" menu popup.
     */
    private fun clearPendingPrewarmChooser(reason: String, closeJsMenu: Boolean = true) {
        chooserTriggerSeq.incrementAndGet()
        pendingPrewarmChooserTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingPrewarmChooserTimeoutRunnable = null
        val pendingCb = pendingPrewarmChooserCallback
        pendingPrewarmChooserCallback = null
        if (pendingCb != null) {
            runCatching { pendingCb.onReceiveValue(null) }
        }
        val entry = pendingPrewarmChooserEntry
        pendingPrewarmChooserEntry = null
        if (entry != null && !entry.cancelled && entry.stage == PreuploadStage.CHOOSER_TRIGGERED) {
            entry.stage = PreuploadStage.READY_TO_STREAM_UPLOAD
        }
        if (closeJsMenu) {
            current?.webView?.let { wv ->
                runCatching {
                    wv.evaluateJavascript("try{window.__geminiCloseAttachMenu&&window.__geminiCloseAttachMenu();}catch(e){}", null)
                }
            }
        }
        if (entry != null || pendingCb != null) {
            Log.d(TAG, "WebViewPrewarmer: cleared pending prewarm chooser ($reason)")
        }
    }

    private fun abortUnfinishedPreuploads() {
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        clearStreamUploadTimer()
        clearRemovalTimers()
        for (e in preuploads.values) {
            e.cancelled = true
            e.clearB64AndReleaseBudget()
            e.releaseStagedLease()
        }
        preuploads.clear()
        activeInjectEntry?.let {
            it.cancelled = true
            it.clearB64AndReleaseBudget()
            it.releaseStagedLease()
        }
        activeInjectEntry = null
        activeStreamUploadEntry?.let {
            it.cancelled = true
            it.clearB64AndReleaseBudget()
            it.releaseStagedLease()
        }
        activeStreamUploadEntry = null
    }

    private fun clearRemovalTimers() {
        for (r in inFlightRemovals.values) mainHandler.removeCallbacks(r)
        inFlightRemovals.clear()
        inFlightRemovalEpochs.clear()
    }

    private fun requestDomRemovalOnMain(handle: PrewarmedHandle, entry: PreuploadEntry, forceClearAll: Boolean = false) {
        if (handle !== current || handle.loadFailed) return
        val remToken = preuploadSeq.incrementAndGet()
        val myEpoch = handle.pageEpoch
        val clearAll = forceClearAll || preuploads.values.none {
            !it.cancelled && isDomTouchedStage(it.stage)
        }
        val timeout = Runnable {
            inFlightRemovalEpochs.remove(remToken)
            if (inFlightRemovals.remove(remToken) != null) {
                Log.w(TAG, "WebViewPrewarmer: DOM removal #$remToken timed out; resetting headless page")
                if (current === handle && handle.pageEpoch == myEpoch) resetDirtyPrewarmedPage(handle)
            }
        }
        inFlightRemovals[remToken] = timeout
        inFlightRemovalEpochs[remToken] = myEpoch
        mainHandler.postDelayed(timeout, REMOVE_TIMEOUT_MS)

        val jsName = JSONObject.quote(entry.finalStagedName)
        val jsClear = if (clearAll) "true" else "false"
        handle.webView.evaluateJavascript(
            "try{if(window.__geminiRemovePreuploadedFile){window.__geminiRemovePreuploadedFile($remToken,$jsName,$jsClear);}else if(window.AndroidBridge&&window.AndroidBridge.onPreuploadRemoved){window.AndroidBridge.onPreuploadRemoved($remToken,false);}}catch(e){try{window.AndroidBridge&&window.AndroidBridge.onPreuploadRemoved($remToken,false);}catch(e2){}}",
            null,
        )
    }

    private fun clearAppliedSwitchState(handle: PrewarmedHandle) {
        handle.appliedMode = ""
        handle.appliedModel = ""
        handle.appliedThinking = ""
        handle.inFlightTargetMode = ""
        handle.inFlightTargetModel = ""
        handle.inFlightTargetThinking = ""
        handle.inFlightSwitchToken = 0L
        handle.inFlightSwitchEpoch = 0L
    }

    private fun resetDirtyPrewarmedPage(handle: PrewarmedHandle) {
        if (current !== handle) return
        handle.pageEpoch++
        clearInjectAckTimer()
        clearStreamUploadTimer()
        clearPendingPrewarmChooser("reset-dirty", closeJsMenu = false)
        clearRemovalTimers()
        chunkPumpToken.incrementAndGet()
        activeInjectEntry = null
        activeStreamUploadEntry = null
        handle.pendingChooserHandOff?.let { StagedMediaCache.release(it.leaseId) }
        handle.pendingChooserHandOff = null
        handle.hasAdoptedStreamingUpload = false
        // Any remaining active entries would have to be re-staged on Send; clear them so reconciliation sends them cleanly.
        for (e in preuploads.values) {
            e.cancelled = true
            e.clearB64AndReleaseBudget()
            e.releaseStagedLease()
        }
        preuploads.clear()
        handle.dirtyPreupload = false
        handle.pageFinished = false
        handle.loadFailed = false
        handle.loadStarted = true
        handle.modelSwitchInFlight = false
        handle.catalogProbeTriggered = false
        handle.catalogProbeInFlight = false
        clearAppliedSwitchState(handle)
        clearModelSwitchTimer()
        clearCatalogProbeTimer()
        handle.webView.loadUrl(SiteConfig.HOME_URL, SiteConfig.EXTRA_HEADERS)
    }

    private fun pumpNextPreuploadOnMain() {
        val handle = current ?: return
        if (!handle.pageFinished || handle.loadFailed || handle.dirtyPreupload) return
        if (handle.modelSwitchInFlight) return
        // Never inject attachments while an offscreen cross-tab probe is temporarily on the opposite tab!
        if (handle.catalogProbeInFlight) return
        // Never pump user images onto accounts.google.com / sign-in / challenge pages!
        if (!isHomeOrigin(handle)) return
        if (activeInjectEntry != null || activeStreamUploadEntry != null || pendingPrewarmChooserEntry != null || inFlightRemovals.isNotEmpty()) return
        val next = preuploads.values.firstOrNull { !it.cancelled && it.stage == PreuploadStage.READY_TO_INJECT && it.b64 != null }
        if (next == null) {
            val nextStream = preuploads.values.firstOrNull {
                !it.cancelled && it.stage == PreuploadStage.READY_TO_STREAM_UPLOAD && it.stagedContentUri != null
            } ?: return
            if (ENABLE_OFFSCREEN_MOTION_EVENT_TRACK_A) {
                startOffscreenStreamUploadTrackA(handle, nextStream)
            }
            return
        }
        val b64 = next.b64 ?: return
        val wv = handle.webView
        val myPump = chunkPumpToken.incrementAndGet()
        val myEpoch = handle.pageEpoch
        activeInjectEntry = next
        next.pageEpoch = myEpoch
        next.stage = PreuploadStage.PUMPING_CHUNKS

        val initJs =
            "window.__webminiPreuploadBuffers=window.__webminiPreuploadBuffers||{};" +
                "window.__webminiPreuploadBuffers[${next.key}]={name:${JSONObject.quote(next.finalStagedName)},mime:${JSONObject.quote(next.resolvedMime)},b64:''};"

        fun pumpChunk(offset: Int) {
            val interrupted = myPump != chunkPumpToken.get() || next.cancelled ||
                current !== handle || handle.pageEpoch != myEpoch || !isHomeOrigin(handle) ||
                handle.loadFailed || handle.dirtyPreupload || handle.modelSwitchInFlight
            if (interrupted) {
                if (activeInjectEntry === next) activeInjectEntry = null
                if (!next.cancelled && current === handle && !handle.loadFailed &&
                    !handle.dirtyPreupload && handle.modelSwitchInFlight
                ) {
                    // Preempted by a model switch: keep the staged Base64 + reserved budget and requeue.
                    next.stage = PreuploadStage.READY_TO_INJECT
                } else {
                    next.clearB64AndReleaseBudget()
                }
                return
            }
            if (offset >= b64.length) {
                next.stage = PreuploadStage.INJECTED_PENDING_ACK
                next.clearB64AndReleaseBudget()
                clearInjectAckTimer()
                val ackTimeout = Runnable {
                    if (activeInjectEntry === next && handle.pageEpoch == myEpoch) {
                        Log.w(TAG, "WebViewPrewarmer: preupload #${next.key} ACK timed out after ${INJECT_ACK_TIMEOUT_MS}ms")
                        activeInjectEntry = null
                        activeInjectTimeoutRunnable = null
                        if (preuploads[next.key] === next) preuploads.remove(next.key)
                        if (current === handle) {
                            // Unconfirmed late JS attach could still land in composer: mark dirty to prevent leaks/duplicates.
                            handle.dirtyPreupload = true
                            if (next.cancelled) {
                                resetDirtyPrewarmedPage(handle)
                            }
                        }
                    }
                }
                activeInjectTimeoutRunnable = ackTimeout
                mainHandler.postDelayed(ackTimeout, INJECT_ACK_TIMEOUT_MS)
                wv.evaluateJavascript(
                    "try{if(window.__geminiPreuploadFiles){window.__geminiPreuploadFiles(${next.key});}else if(window.AndroidBridge&&window.AndroidBridge.onPreuploadResult){window.AndroidBridge.onPreuploadResult(${next.key},false);}}catch(e){try{window.AndroidBridge&&window.AndroidBridge.onPreuploadResult(${next.key},false);}catch(e2){}}",
                    null,
                )
                maybeDispatchPendingModelSwitchOnMain(handle)
                return
            }
            val end = minOf(offset + PREUPLOAD_CHUNK_CHARS, b64.length)
            val chunk = b64.substring(offset, end)
            wv.evaluateJavascript(
                "if(window.__webminiPreuploadBuffers&&window.__webminiPreuploadBuffers[${next.key}])window.__webminiPreuploadBuffers[${next.key}].b64+='$chunk';",
            ) {
                pumpChunk(end)
            }
        }

        wv.evaluateJavascript(initJs) { pumpChunk(0) }
    }

    /**
     * Track A offscreen streaming upload: asks JS to locate/open the file upload trigger and return
     * CSS viewport coordinates (`"x,y"`), converts via `displayMetrics.density` (R2-SF-03, never
     * deprecated `getScale()`), validates viewport bounds, and dispatches a synthetic `MotionEvent`
     * pair (keeping `isFocusable = false`) so Chromium grants transient User Activation and invokes
     * [PrewarmChromeClient.onShowFileChooser]. Any failure/OOB/timeout deterministically degrades to
     * Track B (`READY_TO_STREAM_UPLOAD` -> instant handoff via [PendingChooserHandOff] on Send).
     */
    private fun startOffscreenStreamUploadTrackA(handle: PrewarmedHandle, entry: PreuploadEntry) {
        val wv = handle.webView
        val myEpoch = handle.pageEpoch
        val myTrigger = chooserTriggerSeq.incrementAndGet()
        entry.pageEpoch = myEpoch
        entry.stage = PreuploadStage.CHOOSER_TRIGGERED
        pendingPrewarmChooserEntry = entry
        notifyStatusOnMain(entry)

        val timeout = Runnable {
            if (chooserTriggerSeq.get() == myTrigger && pendingPrewarmChooserEntry === entry) {
                Log.w(TAG, "WebViewPrewarmer: Track A chooser trigger timed out for #${entry.key}; falling back to Track B")
                clearPendingPrewarmChooser("track-a-timeout", closeJsMenu = true)
                notifyStatusOnMain(entry)
            }
        }
        pendingPrewarmChooserTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, STREAM_CHOOSER_TRIGGER_TIMEOUT_MS)

        fun dispatchFromRawCoords(raw: String?, retriesLeft: Int) {
            if (chooserTriggerSeq.get() != myTrigger || current !== handle || handle.pageEpoch != myEpoch || entry.cancelled) {
                return
            }
            val cleaned = raw?.trim()?.removeSurrounding("\"") ?: "fallback"
            if (cleaned == "opening" || (cleaned == "fallback" && retriesLeft > 0)) {
                val delayMs = if (cleaned == "opening") 240L else 180L
                val nextRetries = if (cleaned == "opening") retriesLeft else (retriesLeft - 1)
                mainHandler.postDelayed({
                    if (chooserTriggerSeq.get() != myTrigger || current !== handle || handle.pageEpoch != myEpoch || entry.cancelled) {
                        return@postDelayed
                    }
                    wv.evaluateJavascript(
                        "(function(){try{return (window.__geminiQueryChooserTriggerCoords&&window.__geminiQueryChooserTriggerCoords())||'fallback';}catch(e){return 'fallback';}})()",
                    ) { polled ->
                        dispatchFromRawCoords(polled, nextRetries)
                    }
                }, delayMs)
                return
            }
            val parts = cleaned.split(',')
            val cssX = parts.getOrNull(0)?.toFloatOrNull()
            val cssY = parts.getOrNull(1)?.toFloatOrNull()
            if (cssX == null || cssY == null) {
                Log.i(TAG, "WebViewPrewarmer: Track A JS returned '$cleaned' for #${entry.key}; falling back to Track B")
                clearPendingPrewarmChooser("track-a-no-coords", closeJsMenu = true)
                notifyStatusOnMain(entry)
                return
            }
            val density = wv.resources.displayMetrics.density
            val coords = computeMotionEventCoords(cssX, cssY, density, wv.width, wv.height)
            if (coords == null) {
                Log.w(
                    TAG,
                    "WebViewPrewarmer: Track A coords out of bounds (css=$cssX,$cssY density=$density view=${wv.width}x${wv.height}); falling back to Track B",
                )
                clearPendingPrewarmChooser("track-a-oob", closeJsMenu = true)
                notifyStatusOnMain(entry)
                return
            }
            val (px, py) = coords
            Log.i(TAG, "WebViewPrewarmer: Track A dispatching MotionEvent for #${entry.key} at px=($px, $py) css=($cssX, $cssY)")
            wv.isFocusable = false
            wv.isFocusableInTouchMode = false
            val downTime = SystemClock.uptimeMillis()
            var downEvent: MotionEvent? = null
            var upEvent: MotionEvent? = null
            try {
                downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
                upEvent = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, px, py, 0)
                wv.dispatchTouchEvent(downEvent)
                wv.dispatchTouchEvent(upEvent)
            } catch (t: Throwable) {
                Log.w(TAG, "WebViewPrewarmer: Track A synthetic MotionEvent failed; falling back to Track B", t)
                clearPendingPrewarmChooser("track-a-dispatch-error", closeJsMenu = true)
                notifyStatusOnMain(entry)
            } finally {
                downEvent?.recycle()
                upEvent?.recycle()
            }
        }

        wv.evaluateJavascript(
            "(function(){try{return (window.__geminiPrepareChooserTrigger&&window.__geminiPrepareChooserTrigger(${entry.key}))||'fallback';}catch(e){return 'fallback';}})()",
        ) { raw ->
            dispatchFromRawCoords(raw, retriesLeft = 1)
        }
    }

    private fun createPrewarmChromeClient(handle: PrewarmedHandle): WebChromeClient = object : WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?,
        ): Boolean {
            if (filePathCallback == null) return true
            if (current !== handle || handle.loadFailed || !isHomeOrigin(handle)) {
                runCatching { filePathCallback.onReceiveValue(null) }
                return true
            }
            val pending = pendingPrewarmChooserEntry
            val contentUri = pending?.stagedContentUri
            if (pending == null || pending.cancelled ||
                pending.stage != PreuploadStage.CHOOSER_TRIGGERED ||
                contentUri == null
            ) {
                runCatching { filePathCallback.onReceiveValue(null) }
                return true
            }
            pendingPrewarmChooserTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingPrewarmChooserTimeoutRunnable = null
            pendingPrewarmChooserEntry = null
            pendingPrewarmChooserCallback = null

            pending.stage = PreuploadStage.STREAMING_UPLOADING
            pending.pageEpoch = handle.pageEpoch
            activeStreamUploadEntry = pending
            notifyStatusOnMain(pending)

            val myEpoch = handle.pageEpoch
            clearStreamUploadTimer()
            val streamTimeout = Runnable {
                if (activeStreamUploadEntry === pending && current === handle && handle.pageEpoch == myEpoch) {
                    Log.w(TAG, "WebViewPrewarmer: stream preupload #${pending.key} timed out after ${STREAM_UPLOAD_ACTIVE_TIMEOUT_MS}ms")
                    activeStreamUploadEntry = null
                    activeStreamUploadTimeoutRunnable = null
                    if (preuploads[pending.key] === pending) preuploads.remove(pending.key)
                    pending.releaseStagedLease()
                    handle.dirtyPreupload = true
                }
            }
            activeStreamUploadTimeoutRunnable = streamTimeout
            mainHandler.postDelayed(streamTimeout, STREAM_UPLOAD_ACTIVE_TIMEOUT_MS)

            runCatching {
                filePathCallback.onReceiveValue(arrayOf(contentUri))
            }.onFailure { t ->
                Log.w(TAG, "WebViewPrewarmer: feeding contentUri to onShowFileChooser failed", t)
                activeStreamUploadEntry = null
                clearStreamUploadTimer()
                pending.stage = PreuploadStage.READY_TO_STREAM_UPLOAD
                notifyStatusOnMain(pending)
                return true
            }

            val jsName = JSONObject.quote(pending.finalStagedName)
            handle.webView.evaluateJavascript(
                "try{if(window.__geminiWatchStreamPreupload){window.__geminiWatchStreamPreupload(${pending.key},$jsName);}}catch(e){}",
                null,
            )
            Log.i(TAG, "WebViewPrewarmer: Track A onShowFileChooser fed staged URI for #${pending.key} (${pending.finalStagedName})")
            return true
        }
    }

    private fun buildUniqueStagedName(key: Long, displayName: String, mime: String): String {
        val clean = FileNames.sanitizeShared(displayName)
        val dot = clean.lastIndexOf('.')
        val ext = if (dot > 0 && dot < clean.length - 1) {
            clean.substring(dot)
        } else {
            val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            if (!fromMime.isNullOrBlank()) ".$fromMime" else ".jpg"
        }
        return "wqa_p${key}$ext"
    }

    private fun scheduleRelease(delayMs: Long) {
        mainHandler.removeCallbacks(releaseRunnable)
        mainHandler.postDelayed(releaseRunnable, delayMs)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createAndLoadOnMain(appCtx: Context, myToken: Long, shouldLoadHome: Boolean, proxyPort: Int) {
        if (myToken != prewarmToken.get() || MainActivity.isAlive() || current != null) return
        var createdWv: WebView? = null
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
                measure(
                    View.MeasureSpec.makeMeasureSpec(vw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(vh, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, vw, vh)
            }
            createdWv = wv
            configurePrewarmSettings(wv, appCtx, bridge)
            PageScripts.installAtDocumentStart(wv, mainWindow = true)

            val handle = PrewarmedHandle(
                webView = wv,
                contextWrapper = wrapper,
                bridge = bridge,
                proxyPortAtStart = proxyPort,
                pendingTargetMode = queuedTargetMode,
                pendingTargetModel = queuedTargetModel,
                pendingTargetThinking = queuedTargetThinking,
                pendingProbeAfterSwitch = queuedProbeAfterSwitch,
                safeModeAtCreation = appCtx.isSafeModeEnabled(),
            )
            queuedTargetMode = ""
            queuedTargetModel = ""
            queuedTargetThinking = ""
            queuedProbeAfterSwitch = false
            wv.webChromeClient = createPrewarmChromeClient(handle)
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

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    handle.pageEpoch++
                    handle.pageFinished = false
                    handle.modelSwitchInFlight = false
                    handle.catalogProbeTriggered = false
                    handle.catalogProbeInFlight = false
                    clearAppliedSwitchState(handle)
                    clearModelSwitchTimer()
                    clearCatalogProbeTimer()
                    if (current === handle) {
                        clearRemovalTimers()
                        clearPendingPrewarmChooser("page-started", closeJsMenu = false)
                        handle.dirtyPreupload = false
                        val hadInjected = preuploads.values.any { isDomTouchedStage(it.stage) } ||
                            activeInjectEntry != null || activeStreamUploadEntry != null
                        if (hadInjected) {
                            // Navigation wiped any previously injected preuploads; mark dirty & clear state.
                            abortUnfinishedPreuploads()
                        }
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (!handle.loadFailed && !url.isNullOrBlank() && url != "about:blank") {
                        handle.pageFinished = true
                        Log.i(TAG, "WebViewPrewarmer: page preloaded silently in background!")
                        // Kick any images/files the user already attached while Gemini was loading!
                        pumpNextPreuploadOnMain()
                        if (isHomeOrigin(handle)) {
                            val forceProbe = pendingProbeForce
                            pendingProbeForce = false
                            maybeProbeModelCatalogOnMain(handle, handle.pageEpoch, force = forceProbe)
                        }
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                    if (current === handle) {
                        releaseUnused("renderer-gone", deferDestroy = true)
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
            val orphan = createdWv
            if (orphan != null && current?.webView !== orphan) {
                runCatching { orphan.destroy() }
            }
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
            userAgentString = SiteConfig.resolveUserAgent(appCtx)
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

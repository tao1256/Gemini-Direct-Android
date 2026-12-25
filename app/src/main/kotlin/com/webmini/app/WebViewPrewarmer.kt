package com.webmini.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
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
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.LinkedHashMap
import java.util.concurrent.Executors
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
    @JavascriptInterface fun onPreuploadResult(uploadKey: Long, ok: Boolean) {
        WebViewPrewarmer.onJsPreuploadResult(this, uploadKey, ok)
    }
    @JavascriptInterface fun onPreuploadRemoved(removeToken: Long, ok: Boolean) {
        WebViewPrewarmer.onJsPreuploadRemoved(this, removeToken, ok)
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
    private const val MAX_PREUPLOAD_BYTES = 20L * 1024 * 1024
    private const val PREUPLOAD_CHUNK_CHARS = 196_608
    private const val INJECT_ACK_TIMEOUT_MS = 11_000L
    private const val REMOVE_TIMEOUT_MS = 2_200L

    data class PrewarmedHandle(
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val bridge: DelegatingWebAppBridge,
        val proxyPortAtStart: Int = 0,
        var loadStarted: Boolean = false,
        var pageFinished: Boolean = false,
        var loadFailed: Boolean = false,
        var dirtyPreupload: Boolean = false,
        var pageEpoch: Long = 1L,
    )

    private enum class PreuploadStage { STAGING, READY_TO_INJECT, PUMPING_CHUNKS, INJECTED_PENDING_ACK, INJECTED }

    private class PreuploadEntry(
        val key: Long,
        val uri: Uri,
        val originalMime: String,
        val baseStagedName: String,
        var finalStagedName: String = baseStagedName,
        var resolvedMime: String = originalMime,
        var b64: String? = null,
        var stage: PreuploadStage = PreuploadStage.STAGING,
        var pageEpoch: Long = 0L,
        @Volatile var cancelled: Boolean = false,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val preuploadExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "prewarm-preupload-worker").apply { isDaemon = true }
    }
    private val prewarmToken = AtomicLong(0L)
    private val preuploadSeq = AtomicLong(0L)
    private val chunkPumpToken = AtomicLong(0L)

    private var current: PrewarmedHandle? = null
    private var prewarmingInProgress = false

    // Main-thread owned pre-upload state machine.
    private val preuploads = LinkedHashMap<Long, PreuploadEntry>()
    private var activeInjectEntry: PreuploadEntry? = null
    private var activeInjectTimeoutRunnable: Runnable? = null
    private val inFlightRemovals = LinkedHashMap<Long, Runnable>()
    private val inFlightRemovalEpochs = LinkedHashMap<Long, Long>()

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
        if (MainActivity.isAlive()) {
            if (EmbeddedProxyManager.shouldUseEmbedded(appCtx)) {
                EmbeddedProxyManager.ensureStarted(appCtx, applyToWebView = true)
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
     * Queues an attached image/file for silent background compression + pre-upload into the
     * headless pre-warmed Gemini composer while the user types in [QuickAskOverlayActivity].
     * Returns a unique positive `preuploadKey`, or `-1L` when pre-upload is not applicable
     * (e.g. [MainActivity] is already alive). Must be called on the main thread.
     */
    fun enqueuePreupload(context: Context, uri: Uri, mime: String, displayName: String): Long {
        val appCtx = context.applicationContext
        if (MainActivity.isAlive()) return -1L
        if (current == null && !prewarmingInProgress) {
            prewarmForQuickAsk(appCtx)
        }
        val key = preuploadSeq.incrementAndGet()
        val stagedName = buildUniqueStagedName(key, displayName, mime)
        val entry = PreuploadEntry(
            key = key,
            uri = uri,
            originalMime = mime,
            baseStagedName = stagedName,
        )
        preuploads[key] = entry

        preuploadExecutor.execute {
            if (entry.cancelled) return@execute
            try {
                val localCopy = copyUriForPreupload(appCtx, uri, stagedName, mime, entry)
                if (localCopy == null || localCopy.length() <= 0L) {
                    if (localCopy != null && localCopy.name == stagedName) runCatching { localCopy.delete() }
                    mainHandler.post { if (preuploads[key] === entry) preuploads.remove(key) }
                    return@execute
                }
                if (entry.cancelled) {
                    if (localCopy.name == stagedName) runCatching { localCopy.delete() }
                    return@execute
                }
                val initialMime = if ('/' in mime && mime != "*/*" && mime != FileNames.DEFAULT_MIME) {
                    mime
                } else {
                    FileNames.mimeForName(localCopy.name) ?: FileNames.DEFAULT_MIME
                }
                val optimizedImg = ImageCompressor.compressFileIfNeeded(appCtx, localCopy, stagedName, initialMime)
                if (entry.cancelled) {
                    if (localCopy.name == stagedName) runCatching { localCopy.delete() }
                    if (optimizedImg.wasCompressed && optimizedImg.file != localCopy) runCatching { optimizedImg.file.delete() }
                    return@execute
                }
                val optimizedOff = if (optimizedImg.wasCompressed) {
                    null
                } else {
                    OfficeCompressor.compressFileIfNeeded(appCtx, optimizedImg.file, stagedName, optimizedImg.mime) {
                        entry.cancelled
                    }
                }
                if (entry.cancelled) {
                    if (localCopy.name == stagedName) runCatching { localCopy.delete() }
                    if (optimizedImg.wasCompressed && optimizedImg.file != localCopy) runCatching { optimizedImg.file.delete() }
                    if (optimizedOff?.wasCompressed == true) runCatching { optimizedOff.file.delete() }
                    return@execute
                }
                val finalFile = optimizedOff?.takeIf { it.wasCompressed }?.file ?: optimizedImg.file
                val finalName = optimizedOff?.takeIf { it.wasCompressed }?.name ?: optimizedImg.name
                val finalMime = optimizedOff?.takeIf { it.wasCompressed }?.mime ?: optimizedImg.mime
                if (optimizedOff?.wasCompressed == true && localCopy != finalFile && localCopy.name == stagedName) {
                    runCatching { localCopy.delete() }
                }
                val finalLen = runCatching { finalFile.length() }.getOrDefault(0L)
                if (finalLen <= 0L || finalLen > MAX_PREUPLOAD_BYTES) {
                    if (localCopy.name == stagedName) runCatching { localCopy.delete() }
                    if (optimizedImg.wasCompressed && optimizedImg.file != localCopy) runCatching { optimizedImg.file.delete() }
                    if (optimizedOff?.wasCompressed == true) {
                        runCatching {
                            val parent = optimizedOff.file.parentFile
                            optimizedOff.file.delete()
                            parent?.delete()
                        }
                    }
                    mainHandler.post {
                        if (preuploads[key] === entry) preuploads.remove(key)
                    }
                    return@execute
                }
                val b64 = Base64.encodeToString(finalFile.readBytes(), Base64.NO_WRAP)
                if (entry.cancelled) {
                    if (localCopy.name == stagedName) runCatching { localCopy.delete() }
                    if (optimizedImg.wasCompressed && optimizedImg.file != localCopy) runCatching { optimizedImg.file.delete() }
                    if (optimizedOff?.wasCompressed == true) runCatching { optimizedOff.file.delete() }
                    return@execute
                }
                mainHandler.post {
                    if (entry.cancelled || preuploads[key] !== entry) return@post
                    entry.finalStagedName = finalName
                    entry.resolvedMime = finalMime
                    entry.b64 = b64
                    entry.stage = PreuploadStage.READY_TO_INJECT
                    Log.i(TAG, "WebViewPrewarmer: staged preupload #$key ($finalName, ${finalLen / 1024}KB)")
                    pumpNextPreuploadOnMain()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "WebViewPrewarmer: staging preupload #$key failed", t)
                mainHandler.post {
                    if (preuploads[key] === entry) preuploads.remove(key)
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
        entry.b64 = null
        Log.i(TAG, "WebViewPrewarmer: cancelling preupload #$key (stage=${entry.stage}, name=${entry.finalStagedName})")

        when (entry.stage) {
            PreuploadStage.STAGING, PreuploadStage.READY_TO_INJECT -> {
                // Never touched Gemini DOM: nothing to remove.
            }
            PreuploadStage.PUMPING_CHUNKS -> {
                // Abort base64 chunk loop immediately BEFORE JS __geminiPreuploadFiles() is called,
                // AND purge JS per-uploadId buffer + tombstone in-flight IPC chunks so they can never contaminate the next file.
                chunkPumpToken.incrementAndGet()
                if (activeInjectEntry === entry) activeInjectEntry = null
                current?.webView?.evaluateJavascript(
                    "try{window.__webminiCancelledPreuploads=window.__webminiCancelledPreuploads||{};window.__webminiCancelledPreuploads[$key]=1;if(window.__webminiPreuploadBuffers)delete window.__webminiPreuploadBuffers[$key];}catch(e){}",
                    null,
                )
                pumpNextPreuploadOnMain()
            }
            PreuploadStage.INJECTED_PENDING_ACK -> {
                // JS injection already fired but DOM preview may not have rendered yet!
                // Mark dirty until onJsPreuploadResult confirms failure OR triggers & completes real DOM removal.
                current?.dirtyPreupload = true
            }
            PreuploadStage.INJECTED -> {
                current?.let { handle ->
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                }
            }
        }
    }

    /** Cancels all queued or injected pre-uploads (e.g. when overlay is dismissed without sending). */
    fun cancelAllPreuploads() {
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        val copy = preuploads.values.toList()
        val active = activeInjectEntry
        preuploads.clear()
        for (e in copy) {
            e.cancelled = true
            e.b64 = null
        }
        active?.let {
            it.cancelled = true
            it.b64 = null
        }
        activeInjectEntry = null
        val handle = current
        val touchedDom = copy.any { it.stage == PreuploadStage.INJECTED || it.stage == PreuploadStage.INJECTED_PENDING_ACK } ||
            active?.stage == PreuploadStage.INJECTED || active?.stage == PreuploadStage.INJECTED_PENDING_ACK
        if (handle != null && touchedDom) {
            // Reset headless page cleanly so reopening the widget within 10s can NEVER leak an old/pending image!
            resetDirtyPrewarmedPage(handle)
        }
    }

    /**
     * Reconciles current [activeKeys] in [QuickAskOverlayActivity] right at Send time so we know
     * with 100% certainty which attachments are already inside the prewarmed Gemini composer vs
     * which must be sent via `Intent.clipData`.
     *
     * If any removal is still unconfirmed or failed, marks the prewarmed page for clean reload
     * and returns an empty set so a cancelled/pre-edit image can NEVER leak!
     */
    fun reconcileForSubmit(context: Context, activeKeys: List<Long>): Set<Long> {
        // Cancel any idle/picker release TTL immediately so the prewarmed WebView cannot be destroyed mid-handoff.
        mainHandler.removeCallbacks(releaseRunnable)
        val handle = current
        if (handle == null || handle.loadFailed || !handle.pageFinished || !isHomeOrigin(handle) || !isProxyAligned(context, handle)) {
            abortUnfinishedPreuploads()
            return emptySet()
        }
        val activeSet = activeKeys.filter { it > 0L }.toSet()
        val hasOrphanUploaded = preuploads.values.any { entry ->
            entry.key !in activeSet && (entry.stage == PreuploadStage.INJECTED || entry.stage == PreuploadStage.INJECTED_PENDING_ACK)
        }
        val hasPendingAck = activeInjectEntry?.stage == PreuploadStage.INJECTED_PENDING_ACK ||
            preuploads.values.any { it.stage == PreuploadStage.INJECTED_PENDING_ACK }
        if (handle.dirtyPreupload || inFlightRemovals.isNotEmpty() || hasOrphanUploaded || hasPendingAck) {
            Log.w(
                TAG,
                "WebViewPrewarmer: unconfirmed/dirty/pending-ack preupload at submit " +
                    "(dirty=${handle.dirtyPreupload}, rem=${inFlightRemovals.size}, orphan=$hasOrphanUploaded, pendingAck=$hasPendingAck); forcing clean reload",
            )
            handle.loadFailed = true
            handle.pageFinished = false
            abortUnfinishedPreuploads()
            return emptySet()
        }

        // Stop pumping any not-yet-dispatched chunks; ONLY count strictly confirmed INJECTED active keys!
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        val readyKeys = LinkedHashSet<Long>()
        for (key in activeKeys) {
            val entry = preuploads[key] ?: continue
            if (!entry.cancelled && entry.stage == PreuploadStage.INJECTED) {
                readyKeys.add(key)
            } else {
                entry.cancelled = true
                entry.b64 = null
            }
        }
        preuploads.clear()
        activeInjectEntry = null
        Log.i(TAG, "WebViewPrewarmer: reconciled submit -> ${readyKeys.size}/${activeKeys.size} attachment(s) already preuploaded!")
        return readyKeys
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
            entry.b64 = null
            if (entry.cancelled) {
                if (ok) {
                    handle.dirtyPreupload = true
                    requestDomRemovalOnMain(handle, entry)
                } else if (inFlightRemovals.isEmpty()) {
                    // Gemini rejected/never attached the cancelled file -> no stale attachment in DOM.
                    handle.dirtyPreupload = false
                }
                pumpNextPreuploadOnMain()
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
                if (inFlightRemovals.isEmpty() && activeInjectEntry?.cancelled != true) {
                    handle.dirtyPreupload = false
                }
                Log.i(TAG, "WebViewPrewarmer: preuploaded attachment cleanly cancelled & removed from Gemini")
                pumpNextPreuploadOnMain()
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
    fun takeFor(activity: Activity): PrewarmedHandle? {
        prewarmToken.incrementAndGet()
        mainHandler.removeCallbacks(releaseRunnable)
        prewarmingInProgress = false
        val hasPendingRemovals = inFlightRemovals.isNotEmpty()
        val hasPendingInject = activeInjectEntry != null
        val hasUnreconciledPreuploads = preuploads.values.any {
            it.stage == PreuploadStage.INJECTED || it.stage == PreuploadStage.INJECTED_PENDING_ACK
        }
        abortUnfinishedPreuploads()
        val handle = current ?: return null
        current = null
        if (!isProxyAligned(activity, handle) || handle.dirtyPreupload || hasPendingRemovals || hasPendingInject || hasUnreconciledPreuploads) {
            Log.i(TAG, "WebViewPrewarmer: proxy/preupload state mismatch on adopt; forcing fresh reload on adopted WebView")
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
        abortUnfinishedPreuploads()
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

    private fun clearInjectAckTimer() {
        activeInjectTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeInjectTimeoutRunnable = null
    }

    private fun abortUnfinishedPreuploads() {
        chunkPumpToken.incrementAndGet()
        clearInjectAckTimer()
        clearRemovalTimers()
        for (e in preuploads.values) {
            e.cancelled = true
            e.b64 = null
        }
        preuploads.clear()
        activeInjectEntry?.let {
            it.cancelled = true
            it.b64 = null
        }
        activeInjectEntry = null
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
            !it.cancelled && (it.stage == PreuploadStage.INJECTED || it.stage == PreuploadStage.INJECTED_PENDING_ACK)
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

    private fun resetDirtyPrewarmedPage(handle: PrewarmedHandle) {
        if (current !== handle) return
        handle.pageEpoch++
        clearInjectAckTimer()
        clearRemovalTimers()
        chunkPumpToken.incrementAndGet()
        activeInjectEntry = null
        // Any remaining active entries would have to be re-staged on Send; clear them so reconciliation sends them cleanly.
        for (e in preuploads.values) {
            e.cancelled = true
            e.b64 = null
        }
        preuploads.clear()
        handle.dirtyPreupload = false
        handle.pageFinished = false
        handle.loadFailed = false
        handle.loadStarted = true
        handle.webView.loadUrl(SiteConfig.HOME_URL, SiteConfig.EXTRA_HEADERS)
    }

    private fun pumpNextPreuploadOnMain() {
        val handle = current ?: return
        if (!handle.pageFinished || handle.loadFailed || handle.dirtyPreupload) return
        // Never pump user images onto accounts.google.com / sign-in / challenge pages!
        if (!isHomeOrigin(handle)) return
        if (activeInjectEntry != null || inFlightRemovals.isNotEmpty()) return
        val next = preuploads.values.firstOrNull { !it.cancelled && it.stage == PreuploadStage.READY_TO_INJECT && it.b64 != null }
            ?: return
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
            if (myPump != chunkPumpToken.get() || next.cancelled || current !== handle || handle.pageEpoch != myEpoch || !isHomeOrigin(handle)) {
                if (activeInjectEntry === next) activeInjectEntry = null
                return
            }
            if (offset >= b64.length) {
                next.stage = PreuploadStage.INJECTED_PENDING_ACK
                next.b64 = null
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

    private fun copyUriForPreupload(
        appCtx: Context,
        uri: Uri,
        stagedName: String,
        mime: String,
        entry: PreuploadEntry,
    ): File? {
        val dir = CacheCleaner.sharedFilesDir(appCtx)
        val dirCanon = runCatching { dir.canonicalPath }.getOrNull()
        if (uri.scheme == "content" && uri.authority == "${appCtx.packageName}.fileprovider" && dirCanon != null) {
            val seg = uri.lastPathSegment?.substringAfterLast('/')
            if (!seg.isNullOrEmpty()) {
                val existing = File(dir, seg)
                val existingCanon = runCatching { existing.canonicalPath }.getOrNull()
                if (existingCanon != null &&
                    existingCanon.startsWith(dirCanon + File.separator) &&
                    existing.isFile &&
                    existing.length() > 0L
                ) {
                    return existing
                }
            }
        }
        val lowerMime = mime.lowercase()
        val lowerName = stagedName.lowercase()
        val isCompressibleCandidate = lowerMime.startsWith("image/") ||
            lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp") || lowerName.endsWith(".heic") || lowerName.endsWith(".heif") ||
            lowerName.endsWith(".pptx") || lowerName.endsWith(".docx") || lowerName.endsWith(".xlsx")
        // Allow up to 150MB for compressible photos/OOXML docs, but fail fast above 20MB for raw non-compressible files.
        val maxCopyBytes = if (isCompressibleCandidate) 150L * 1024L * 1024L else MAX_PREUPLOAD_BYTES

        val tmp = File(dir, ".preup_${System.nanoTime()}.tmp")
        val input = appCtx.contentResolver.openInputStream(uri) ?: return null
        return try {
            input.use { src ->
                FileOutputStream(tmp).use { outStream ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        if (entry.cancelled) {
                            runCatching { tmp.delete() }
                            return null
                        }
                        val n = src.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxCopyBytes) {
                            runCatching { tmp.delete() }
                            return null
                        }
                        outStream.write(buf, 0, n)
                    }
                }
            }
            if (entry.cancelled || tmp.length() <= 0L) {
                runCatching { tmp.delete() }
                null
            } else {
                val out = File(dir, stagedName)
                if (out.exists()) out.delete()
                if (tmp.renameTo(out)) {
                    out
                } else {
                    runCatching { tmp.delete() }
                    null
                }
            }
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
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
                measure(
                    View.MeasureSpec.makeMeasureSpec(vw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(vh, View.MeasureSpec.EXACTLY),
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

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    handle.pageEpoch++
                    handle.pageFinished = false
                    if (current === handle) {
                        val hadInjected = preuploads.values.any {
                            it.stage == PreuploadStage.INJECTED || it.stage == PreuploadStage.INJECTED_PENDING_ACK
                        } || activeInjectEntry != null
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

package com.webmini.app

import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.util.Locale

/**
 * The JavaScript bridge, exposed to pages as `window.AndroidBridge`.
 *
 * Every call comes from web content, so every argument is untrusted and may be
 * null. Methods reject bad input instead of throwing.
 *
 * Origin gate ([hostAllowed]): the bridge serves only pages on allowlisted hosts.
 * - Main WebView: allowed while its top-level URL is allowlisted. addJavascriptInterface
 *   does not tell the Java side which frame is calling, so this checks the top-level page only.
 * - Popup WebView: allowed while the popup's own top-level URL is allowlisted, or while
 *   it is a blank shell (null, about:, blob:). The site's share and export UI runs in
 *   blob: popups, which have no origin of their own and keep the trust they got from being
 *   opened by our page. Once the popup's top frame is seen on a foreign http(s) origin,
 *   [revokeTrust] ends that trust for good.
 * - A WebView never inherits trust from a different one.
 *
 * Sharing is not gated on purpose: the system share sheet is the consent screen, and a
 * gate would break sharing from the site's popup, whose URL is blob: or about:blank.
 */
internal class WebAppBridge(
    private val activity: MainActivity,
    private val hostWebView: WebView,
) {

    /**
     * Set only on popups. Redirect hops skip shouldOverrideUrlLoading but always fire
     * onPageStarted, so the popup's onPageStarted calls [revokeTrust] when it sees a
     * foreign origin.
     */
    @Volatile
    private var trustRevoked = false

    /** Thread-safe allowlist state for the host WebView (used by JavaBridge background threads like onBlobChunk). */
    @Volatile
    private var hostOriginAllowed = true

    @Volatile
    private var lastPrintAtMs = 0L

    /** Called from the popup's onPageStarted once its top frame is on a foreign origin. */
    fun revokeTrust() {
        trustRevoked = true
        hostOriginAllowed = false
        debugLog("bridge trust revoked for ${hostWebView.url}")
    }

    /** Updates thread-safe host allowlist state from onPageStarted (UI thread) for popups. */
    fun updateHostOrigin(url: String?) {
        val allowed = !trustRevoked && (isAllowedPageUrl(url) || (hostWebView !== activity.webViewOrNull && isBlankShellUrl(url)))
        hostOriginAllowed = allowed
    }

    private fun hostAllowed(): Boolean = try {
        val url = hostWebView.url
        when {
            trustRevoked -> {
                debugLog("bridge blocked: trust revoked")
                false
            }
            isAllowedPageUrl(url) -> true
            hostWebView !== activity.webViewOrNull && isBlankShellUrl(url) -> true
            else -> {
                debugLog("bridge blocked: $url")
                false
            }
        }
    } catch (t: Throwable) {
        false
    }

    /** Called by the page-ready watcher when the SPA has really rendered. */
    @JavascriptInterface
    fun pageReady() {
        // hostAllowed() reads WebView state, which belongs to the UI thread.
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                activity.loadingScreen.onDomReady()
                if (activity.isForeground && (activity.isBackgroundNotifyEnabled() || activity.isQuickAskBannerEnabled())) {
                    LocalNotifier.requestPermissionIfNeeded(activity, force = false)
                }
                LocalNotifier.syncQuickAskBanner(activity)
            }
        }
    }

    /** gemini_ui_fixes.js reports whether the page background is dark; the system bars follow it. */
    @JavascriptInterface
    fun onPageTheme(dark: Boolean) {
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) activity.onPageThemeChanged(dark)
        }
    }

    /** Reports conversation title + URL for dynamic launcher shortcuts (long-press app icon). */
    @JavascriptInterface
    fun onChatMeta(title: String?, url: String?) {
        if (title.isNullOrBlank() || url.isNullOrBlank()) return
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                RecentShortcuts.recordVisit(activity, url, title)
            }
        }
    }

    /** Background completion / MCP permission prompt alert (strictly whitelisted kinds). */
    @JavascriptInterface
    fun onBackgroundEvent(kind: String?) {
        if (kind != "done" && kind != "mcp") return
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                activity.onBackgroundEventReceived(kind)
            }
        }
    }

    /** Syncs live Gemini model & thinking-level catalog discovered from the main page DOM. */
    @JavascriptInterface
    fun onModelCatalogSynced(json: String?) {
        if (json.isNullOrBlank() || json.length > 12_288) return
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed() && isGeminiHomeUrl(hostWebView.url)) {
                ModelCatalogStore.mergeFromJsJson(activity.applicationContext, json)
                val obj = runCatching { JSONObject(json) }.getOrNull()
                if (obj != null &&
                    obj.optString("source").equals("offscreen_probe", ignoreCase = true) &&
                    obj.optBoolean("probeComplete", false)
                ) {
                    val restored = obj.optBoolean("restored", true)
                    activity.onMainCatalogProbeCompleted(restored)
                }
            }
        }
    }

    /** Reports outcome of a deterministic mode/model/thinking switch triggered on the main page. */
    @JavascriptInterface
    fun onModelSwitchResult(
        token: Long,
        ok: Boolean,
        appliedMode: String?,
        appliedModel: String?,
        appliedThinking: String?,
        detail: String?,
    ) {
        if (!ok) return
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed() && isGeminiHomeUrl(hostWebView.url)) {
                ModelCatalogStore.updateSelectedLocally(
                    activity.applicationContext,
                    appliedMode.orEmpty(),
                    appliedModel.orEmpty(),
                    appliedThinking.orEmpty(),
                )
            }
        }
    }

    /** navigator.share({ text }) fallback: copies silently, the site shows its own "Copied!". */
    @JavascriptInterface
    fun copyToClipboard(text: String?) {
        if (text == null) return
        // hostAllowed() reads WebView state, so the check runs on the UI thread.
        activity.runOnUiThread { if (hostAllowed()) activity.copyText(text) }
    }

    @Volatile
    private var lastShareFileAtMs = 0L

    /** navigator.share({ text, url }): opens the system share sheet. */
    @JavascriptInterface
    fun shareText(text: String?, url: String?) {
        debugLog("shareText invoked")
        activity.runOnUiThread {
            if (hostAllowed()) activity.shareText(text, url)
        }
    }

    /** navigator.share({ files }): shares one file, given as a data URL. */
    @JavascriptInterface
    fun shareFile(title: String?, dataUrl: String?, fileName: String?, mime: String?) {
        if (dataUrl == null || dataUrl.length > MAX_SHARE_FILE_DATA_URL_CHARS) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastShareFileAtMs < SHARE_FILE_COOLDOWN_MS) return
        lastShareFileAtMs = now
        debugLog("shareFile invoked: $fileName")
        val cleanedMime = if (mime.isNullOrBlank()) null else safeMime(mime)
        activity.runOnUiThread {
            if (hostAllowed()) activity.shareFile(title, dataUrl, fileName, cleanedMime)
        }
    }

    /** Blob-download callback: the in-page read finished and delivers a data URL. */
    @JavascriptInterface
    fun onBlobResult(dataUrl: String?) {
        if (dataUrl == null) return
        activity.runOnUiThread { if (hostAllowed()) activity.downloads.handleBlobResult(dataUrl) }
    }

    /** Blob-download callback: the in-page fetch or read failed. */
    @JavascriptInterface
    fun onBlobFailed() {
        // Gated because it changes shared download state. The gate runs on the UI thread.
        activity.runOnUiThread { if (hostAllowed()) activity.downloads.handleBlobFailed() }
    }

    /** Direct blob download from the anchor-click hook, while the blob URL is still alive. */
    @JavascriptInterface
    fun onBlobDownload(name: String?, dataUrl: String?) {
        if (name == null || dataUrl == null) return
        activity.runOnUiThread { if (hostAllowed()) activity.downloads.handleBlobDownload(name, dataUrl) }
    }

    /** One piece of a large export. Streamed to cacheDir on a serial worker thread. */
    @JavascriptInterface
    fun onBlobChunk(
        transferId: String?,
        name: String?,
        mime: String?,
        index: Int,
        total: Int,
        data: String?,
    ) {
        // Fast-fail on JavaBridge thread before allocating IO work (applies to both main WebView and popups).
        if (trustRevoked || !hostOriginAllowed) return
        if (hostWebView === activity.webViewOrNull && !activity.isMainFrameAllowed) return
        if (index == 0) activity.downloads.markBridgeSaveActive()

        activity.downloads.blobTransfers.appendAsync(transferId, name, safeMime(mime), index, total, data) { completed ->
            activity.downloads.markBridgeSaveActive()
            if (completed.name == PagePrint.HTML_TRANSFER_NAME) {
                val html = try {
                    if (completed.byteLength > MAX_PRINT_HTML_BYTES) {
                        null
                    } else {
                        completed.tempFile.readText(Charsets.UTF_8)
                    }
                } catch (_: Throwable) {
                    null
                } finally {
                    runCatching { completed.tempFile.delete() }
                }
                if (html != null) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed && hostAllowed()) {
                            activity.pagePrint.printHtml(html, hostWebView)
                        }
                    }
                }
                return@appendAsync
            }

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || !hostAllowed()) {
                    runCatching { completed.tempFile.delete() }
                    return@runOnUiThread
                }
                activity.downloads.handleStreamedBlobDownload(
                    completed.tempFile,
                    completed.name,
                    completed.mime,
                    completed.byteLength,
                )
            }
        }
    }

    /**
     * window.print() from the page (Gemini's "Download PDF"): the WebView ignores it, so the
     * app opens the system print dialog for the page this bridge serves.
     */
    @JavascriptInterface
    fun onPrintRequested() {
        if (trustRevoked || !hostOriginAllowed) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastPrintAtMs < PRINT_COOLDOWN_MS) return
        lastPrintAtMs = now
        activity.runOnUiThread { if (hostAllowed()) activity.pagePrint.print(hostWebView) }
    }

    /** Result of the file-drop injection: clears the manual fallback or prompts the user. */
    @JavascriptInterface
    fun onFileDropResult(ok: Boolean, detail: String?) {
        // Gated so an unserved frame cannot confirm or cancel the user's pending share.
        // The gate reads WebView state, so it runs on the UI thread, not the JavaBridge thread.
        activity.runOnUiThread { if (hostAllowed()) activity.share.handleFileDropResult(ok, detail) }
    }

    /** Page-side diagnostics. Logcat only, in experimental builds. Never a toast. */
    @JavascriptInterface
    fun debugLog(msg: String?) {
        if (BuildConfig.EXPERIMENTAL) Log.d(TAG, "bridge: $msg")
    }

    /** Reports that JS overlay attachment menu fallback failed and was aborted cleanly. */
    @JavascriptInterface
    fun onOverlayUploadFailed(reason: String?) {
        val safeReason = reason?.take(64).orEmpty()
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                activity.onJsOverlayUploadFailed(safeReason)
            }
        }
    }

    /** Reports completion or failure of a streaming FileChooser pre-upload from JS. */
    @JavascriptInterface
    fun onPreuploadStreamDone(uploadKey: Long, ok: Boolean, detail: String?) {
        val safeDetail = detail?.take(64).orEmpty()
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                activity.onJsPreuploadStreamDone(uploadKey, ok, safeDetail)
            }
        }
    }

    /** Reports that MCP connector auto-mount degraded and auto-send was aborted to protect draft. */
    @JavascriptInterface
    fun onMcpMountDegraded() {
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed()) {
                activity.onJsMcpMountDegraded()
            }
        }
    }

    /** Requests a trusted native touch tap on the main WebView (e.g. to open FileChooser under Chromium 133 TransientUserActivation). */
    @JavascriptInterface
    fun onRequestNativeTapAt(cssX: Float, cssY: Float) {
        if (!cssX.isFinite() || !cssY.isFinite()) return
        activity.runOnUiThread {
            if (hostWebView === activity.webViewOrNull && hostAllowed() && isGeminiHomeUrl(hostWebView.url)) {
                activity.onJsRequestNativeTapAt(cssX, cssY)
            }
        }
    }

    companion object {
        /** The name pages see: `window.AndroidBridge`. */
        const val NAME = "AndroidBridge"

        private const val TAG = SiteConfig.LOG_TAG
        private const val MAX_MIME_LENGTH = 64
        private const val MAX_SHARE_FILE_DATA_URL_CHARS = 32 * 1024 * 1024
        private const val SHARE_FILE_COOLDOWN_MS = 800L
        private const val PRINT_COOLDOWN_MS = 1_500L
        private const val MAX_PRINT_HTML_BYTES = 16L * 1024 * 1024
        private val MIME_SHAPE = Regex("[\\w.+-]+/[\\w.+-]+")

        /**
         * The MIME type ends up inside a data URL, so it is reduced to a short safe
         * token. Anything else becomes a generic type.
         */
        private fun safeMime(mime: String?): String {
            val m = mime?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return if (m.length <= MAX_MIME_LENGTH && MIME_SHAPE.matches(m)) m else FileNames.DEFAULT_MIME
        }

        private fun isAllowedPageUrl(url: String?): Boolean {
            if (url == null) return false
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            return scheme == "https" && NavigationPolicy.isAllowedHost(uri.host)
        }

        private fun isGeminiHomeUrl(url: String?): Boolean {
            if (url == null) return false
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
            return "https".equals(uri.scheme, ignoreCase = true) &&
                SiteConfig.HOME_HOST.equals(uri.host, ignoreCase = true)
        }

        /**
         * A popup that has not navigated yet, or one of the blob:/about:blank windows the
         * site opens for share and export. data: URLs are not blank shells: the site never
         * uses them for this, and they run scripts under an opaque origin we have no reason
         * to serve.
         */
        private fun isBlankShellUrl(url: String?): Boolean {
            if (url.isNullOrEmpty()) return true
            return runCatching {
                when (Uri.parse(url).scheme?.lowercase(Locale.ROOT)) {
                    null, "about", "blob" -> true
                    else -> false
                }
            }.getOrDefault(false)
        }
    }
}

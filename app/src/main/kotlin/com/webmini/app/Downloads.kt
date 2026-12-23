package com.webmini.app

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Everything that saves a file into the device's Download folder.
 *
 * Three kinds of download reach the WebView's download listener:
 * - data: URLs carry the whole payload, so they are decoded and saved directly;
 * - blob: URLs only exist inside the page, so the page reads them and hands the
 *   bytes to [WebAppBridge], which calls back into [handleBlobResult] or
 *   [handleBlobDownload];
 * - http(s) URLs are fetched natively with the WebView's cookies.
 *
 * Callbacks from the bridge and from the WebView arrive on the UI thread. The
 * actual saving runs on a worker thread.
 *
 * The listener is installed on the main WebView and on popups. A popup is where
 * Gemini's "download file" pages open (contribution.usercontent.google.com/download),
 * and it is closed by the [attachTo] `onHandled` callback once the file is on its way.
 */
internal class Downloads(private val activity: MainActivity) {

    /** Reassembles large exports that the page sends in pieces (lazy: activity.cacheDir is unavailable during Activity.<init>). */
    private val blobTransfersLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BlobTransfers(activity.cacheDir)
    }

    val blobTransfers: BlobTransfers
        get() = blobTransfersLazy.value

    fun cancelBlobTransfers(shutdown: Boolean) {
        if (blobTransfersLazy.isInitialized()) {
            blobTransfersLazy.value.cancelAllAndCleanup(shutdown)
        }
    }

    private class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?,
    )

    /**
     * A blob: download waiting for the page to answer. [announceStart] carries the caller's
     * choice to the answer, which arrives later through [handleBlobResult].
     */
    private class PendingBlob(
        val filename: String,
        val announceStart: Boolean,
        val onFinished: (() -> Unit)?,
    )

    private val folder = DownloadFolder(activity)

    /**
     * Timeouts run on the main looper, not on the WebView: a popup WebView that is
     * closed or destroyed drops its posted callbacks, which left [pendingBlob] stuck.
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * The save that waits for the storage permission (Android 9 and below). One slot:
     * it is cleared on every outcome, and a newer request replaces an older one.
     */
    private var pendingSave: (() -> Unit)? = null
    private var pendingSaveCancel: (() -> Unit)? = null
    private var pendingBlob: PendingBlob? = null

    private val saveLock = Any()
    private var lastSaveAt = -DEDUP_WINDOW_MS
    private var lastSaveFingerprint: String? = null

    /** When the bridge last delivered a blob, to suppress the dead-URL fallback. */
    @Volatile
    private var lastBridgeSaveAt = -FALLBACK_SUPPRESS_MS

    /** Cancels pending timeouts and temporary storage-permission callbacks on Activity teardown. */
    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingBlob = null
        pendingSave = null
        pendingSaveCancel?.invoke()
        pendingSaveCancel = null
        cancelBlobTransfers(shutdown = true)
    }

    fun markBridgeSaveActive() {
        lastBridgeSaveAt = SystemClock.elapsedRealtime()
    }

    /**
     * Routes every download of [webView] through this class. [onHandled] runs once the
     * request has been taken over (the popup uses it to close itself): right away for
     * http(s) and data: URLs, and after the page's answer for a blob: URL, which the
     * page still has to read before the popup may go away.
     */
    fun attachTo(webView: WebView, onHandled: (() -> Unit)? = null) {
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            onDownloadRequested(webView, url, userAgent, contentDisposition, mimeType, onHandled)
        }
    }

    private fun onDownloadRequested(
        webView: WebView,
        url: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        onHandled: (() -> Unit)?,
    ) {
        if (url.isNullOrEmpty()) return
        // Log only scheme/host — never log query strings or signed download tokens.
        val safeUrlDesc = runCatching {
            val u = Uri.parse(url)
            val scheme = u.scheme?.lowercase(Locale.ROOT).orEmpty()
            if (scheme == "http" || scheme == "https") "$scheme://${u.host.orEmpty()}" else "$scheme:"
        }.getOrDefault("unknown")
        Log.i(TAG, "Download requested: $safeUrlDesc (mime: $mimeType)")
        when {
            url.startsWith("data:") -> {
                handleBlobDownload(FileNames.fromDownload(url, contentDisposition, mimeType), url)
                onHandled?.invoke()
            }

            url.startsWith("blob:") -> {
                // The bridge may have saved this blob already. Fetching the dead
                // URL again would only add failure toasts after a good save.
                if (SystemClock.elapsedRealtime() - lastBridgeSaveAt < FALLBACK_SUPPRESS_MS) {
                    Log.i(TAG, "blob fallback suppressed")
                    onHandled?.invoke()
                } else {
                    downloadBlobUrl(webView, url, contentDisposition, mimeType, onFinished = onHandled)
                }
            }

            else -> {
                startDownload(PendingDownload(url, userAgent, contentDisposition, mimeType))
                onHandled?.invoke()
            }
        }
    }

    // ---- blob: and data: URLs ----------------------------------------------------------

    /**
     * Reads a blob: URL through in-page JavaScript and receives the bytes as a data
     * URL on the bridge. This still works after the site called revokeObjectURL(),
     * because the injected hook delays the real revocation.
     *
     * With [announceStart] false the "Downloading..." toasts are skipped. The image menu
     * passes false because it has already shown "Downloading image...".
     * [onFinished] runs when the page answered, failed, or the wait timed out.
     */
    internal fun downloadBlobUrl(
        webView: WebView,
        blobUrl: String,
        contentDisposition: String?,
        mimeType: String?,
        announceStart: Boolean = true,
        onFinished: (() -> Unit)? = null,
    ) {
        if (announceStart) toast("正在下载...")
        // A blob: URL carries no file name and the disposition is usually missing.
        // The extension is fixed later from the payload's MIME type.
        val filename = if (!contentDisposition.isNullOrEmpty()) {
            FileNames.fromDownload(blobUrl, contentDisposition, mimeType)
        } else {
            "download_${System.currentTimeMillis()}"
        }
        val pending = PendingBlob(filename, announceStart, onFinished)
        // A newer blob replaces the single slot. The older one's finisher (usually a
        // popup close) must still run, or that popup would stay open forever.
        val replaced = pendingBlob
        pendingBlob = pending
        if (replaced != null && replaced.onFinished !== onFinished) replaced.onFinished?.invoke()
        webView.evaluateJavascript(blobFetchScript(blobUrl), null)
        // If the bridge never answers (page navigated away, renderer killed), give up.
        mainHandler.postDelayed({
            if (pendingBlob === pending) {
                pendingBlob = null
                toast(
                    "下载未完成，可长按图片打开分享与下载菜单。",
                    long = true,
                )
                pending.onFinished?.invoke()
            }
        }, BLOB_TIMEOUT_MS)
    }

    /**
     * The in-page read. The page script's `__webminiReadBlob` looks in the keeper store and in
     * the blobs relayed up from sandboxed frames before it fetches (a blob:null URL made in a
     * sandboxed frame cannot be fetched from the top page), and ends with a sandboxed fetch.
     * The plain fetch below only runs where that script is missing.
     */
    private fun blobFetchScript(blobUrl: String): String {
        val bridge = WebAppBridge.NAME
        return """
            (function () {
              function fail() {
                try { window.$bridge && $bridge.onBlobFailed && $bridge.onBlobFailed(); } catch (e) {}
              }
              function deliver(dataUrl) {
                try {
                  if (dataUrl && window.$bridge && $bridge.onBlobResult) { $bridge.onBlobResult(String(dataUrl)); }
                  else { fail(); }
                } catch (e) { fail(); }
              }
              try {
                if (window.__webminiReadBlob) {
                  window.__webminiReadBlob(${JSONObject.quote(blobUrl)}, deliver);
                  return;
                }
                fetch(${JSONObject.quote(blobUrl)})
                  .then(function (r) { return r.blob(); })
                  .then(function (b) {
                    var fr = new FileReader();
                    fr.onloadend = function () { deliver(fr.result); };
                    fr.onerror = fail;
                    fr.readAsDataURL(b);
                  })
                  .catch(fail);
              } catch (e) { fail(); }
            })();
        """.trimIndent()
    }

    /** The page delivered the bytes of the blob requested in [downloadBlobUrl]. */
    fun handleBlobResult(dataUrl: String) {
        val pending = pendingBlob ?: return
        pendingBlob = null
        handleBlobDownload(pending.filename, dataUrl, pending.announceStart)
        pending.onFinished?.invoke()
    }

    /** The in-page fetch of the blob failed. */
    fun handleBlobFailed() {
        val pending = pendingBlob ?: return
        pendingBlob = null
        toast("无法直接下载，可长按图片打开分享与下载菜单。", long = true)
        pending.onFinished?.invoke()
    }

    /**
     * Saves a payload that arrived as a data URL ("data:mime;base64,...") with a
     * suggested [name]. The extension is corrected from the payload's real MIME
     * type, since exports such as PDF, Word and Markdown often come without one.
     * With [announceStart] false the "Downloading <name>..." toast is skipped; the final
     * "Saved to Download/<name>" toast always appears.
     */
    fun handleBlobDownload(name: String?, dataUrl: String?, announceStart: Boolean = true) {
        if (dataUrl == null || !dataUrl.startsWith("data:")) return
        if (dataUrl.length > MAX_DATA_URL_CHARS) {
            Log.w(TAG, "data URL exceeds ${MAX_DATA_URL_CHARS} chars; rejecting to prevent OOM")
            toast("文件过大，无法通过 data 链接直接保存", long = true)
            return
        }
        val comma = dataUrl.indexOf(',')
        if (comma < 0) return

        // The anchor-click hook and the download listener can deliver the same blob.
        val mime = FileNames.mimeOfDataUrl(dataUrl)
        val header = dataUrl.substring(0, comma)
        val isBase64 = header.contains(";base64", ignoreCase = true)
        val baseName = FileNames.sanitize(name?.takeIf { it.isNotEmpty() } ?: "download_${System.currentTimeMillis()}")
        val filename = withMimeExtension(baseName, mime)
        val payload = dataUrl.substring(comma + 1)
        val fp = dataUrlFingerprint(filename, payload)
        if (isRecentDuplicate(fp)) {
            Log.i(TAG, "blob duplicate skipped: $name")
            return
        }
        Log.i(TAG, "blob download reached: $name")
        lastBridgeSaveAt = SystemClock.elapsedRealtime()

        if (announceStart) toast("正在下载 $filename...")
        withStoragePermission(action = { saveDataPayload(payload, isBase64, filename, mime) })
    }

    /** Saves a blob already streamed and decoded into [tempFile] by [BlobTransfers]. */
    fun handleStreamedBlobDownload(tempFile: File, name: String?, mime: String, byteLength: Long) {
        val baseName = FileNames.sanitize(name?.takeIf { it.isNotEmpty() } ?: "download_${System.currentTimeMillis()}")
        val filename = withMimeExtension(baseName, mime)
        Log.i(TAG, "streamed blob download reached: $filename ($byteLength bytes)")
        lastBridgeSaveAt = SystemClock.elapsedRealtime()
        withStoragePermission(
            onDenied = { runCatching { tempFile.delete() } },
            action = {
                thread(name = "blob-move") {
                    try {
                        val fp = fileFingerprint(filename, tempFile, byteLength)
                        if (isRecentDuplicate(fp)) {
                            Log.i(TAG, "streamed blob duplicate skipped: $name")
                            return@thread
                        }
                        toast("正在下载 $filename...")
                        val result = folder.write(filename, knownMime(mime)) { out ->
                            FileInputStream(tempFile).use { input ->
                                input.copyTo(out, COPY_BUFFER_BYTES)
                            }
                        }
                        folder.scanLegacy(result.legacyFile, mime)
                        toast(activity.getString(R.string.download_saved, filename), long = true)
                    } catch (e: Exception) {
                        Log.e(TAG, "saving streamed blob failed", e)
                        toast("下载失败：${e.message}", long = true)
                    } finally {
                        runCatching { tempFile.delete() }
                    }
                }
            },
        )
    }

    private fun isRecentDuplicate(fingerprint: String): Boolean = synchronized(saveLock) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSaveAt < DEDUP_WINDOW_MS && fingerprint == lastSaveFingerprint) return true
        lastSaveAt = now
        lastSaveFingerprint = fingerprint
        false
    }

    private fun dataUrlFingerprint(filename: String, payload: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val head = payload.take(4096)
        val tail = if (payload.length > 4096) payload.substring(payload.length - 4096) else payload
        md.update(head.toByteArray(Charsets.UTF_8))
        md.update(tail.toByteArray(Charsets.UTF_8))
        val hash = md.digest().joinToString("") { "%02x".format(it) }
        return "$filename|${payload.length}|$hash"
    }

    private fun fileFingerprint(filename: String, file: File, length: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(4096)
        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val headRead = raf.read(buf)
                if (headRead > 0) md.update(buf, 0, headRead)
                val tailOffset = maxOf(0L, length - 4096L)
                raf.seek(tailOffset)
                val tailRead = raf.read(buf)
                if (tailRead > 0) md.update(buf, 0, tailRead)
            }
        }
        val hash = md.digest().joinToString("") { "%02x".format(it) }
        return "$filename|$length|$hash"
    }

    private fun saveDataPayload(payload: String, isBase64: Boolean, fileName: String, mime: String) {
        thread(name = "blob-save") {
            try {
                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8").toByteArray(Charsets.UTF_8)
                }
                val result = folder.write(fileName, knownMime(mime)) { out ->
                    out.write(bytes)
                    bytes.size.toLong()
                }
                folder.scanLegacy(result.legacyFile, mime)
                toast(activity.getString(R.string.download_saved, fileName), long = true)
            } catch (t: Throwable) {
                Log.e(TAG, "saving blob failed", t)
                toast("下载失败：${t.message ?: t.javaClass.simpleName}", long = true)
            }
        }
    }

    // ---- http(s) downloads --------------------------------------------------------------

    private fun startDownload(download: PendingDownload) = withStoragePermission {
        val fileName = FileNames.fromDownload(download.url, download.contentDisposition, download.mimeType)
        toast("正在下载：$fileName")
        val cookies = CookieManager.getInstance().getCookie(download.url)
        thread(name = "download") {
            downloadBlocking(download, cookies, fileName)
        }
    }

    /**
     * Runs [action] once the app may write into the Download folder. From Android 10
     * the folder needs no permission. On Android 9 and below the action waits for the
     * user's answer to the prompt: it runs on yes, and a denial shows a toast instead.
     * Call it on the UI thread, before any file is touched.
     */
    fun withStoragePermission(onDenied: (() -> Unit)? = null, action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            action()
            return
        }
        pendingSaveCancel?.invoke()
        pendingSave = action
        pendingSaveCancel = onDenied
        ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            RequestCodes.STORAGE_FOR_DOWNLOAD,
        )
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode != RequestCodes.STORAGE_FOR_DOWNLOAD) return
        val save = pendingSave ?: return
        val cancel = pendingSaveCancel
        pendingSave = null
        pendingSaveCancel = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            save()
        } else {
            cancel?.invoke()
            toast("下载已取消：未授予存储权限", long = true)
        }
    }

    /** Fetches [download] with the WebView's cookies and saves it. Runs on a worker thread. */
    private fun downloadBlocking(download: PendingDownload, cookies: String?, fileName: String) {
        var connection: HttpURLConnection? = null
        try {
            connection = openConnection(download, cookies)
            val code = connection.responseCode
            // Redirects are followed already; a 3xx left over (e.g. https -> http) has no file body.
            if (code !in 200..299) {
                runCatching {
                    connection.errorStream?.use { err ->
                        val drain = ByteArray(1024)
                        while (err.read(drain) >= 0) { /* drain error stream */ }
                    }
                }
                toast("下载失败：HTTP $code", long = true)
                return
            }

            val fallbackMime = download.mimeType ?: FileNames.DEFAULT_MIME
            val mime = connection.contentType
                ?.takeIf { '/' in it }
                ?.substringBefore(';')?.trim()
                ?: fallbackMime

            // After redirects, the final response's Content-Disposition is authoritative.
            val headerName = FileNames.fromDisposition(connection.getHeaderField("Content-Disposition"))
                ?.takeIf { it.isNotBlank() }
                ?.let(FileNames::sanitize)
            val name = headerName ?: fileName

            // A web page in answer to a non-HTML download is an error or login page.
            // Saving it would write HTML into a file named like the download.
            if (mime.startsWith("text/html", ignoreCase = true) &&
                !name.endsWith(".html", ignoreCase = true) && !name.endsWith(".htm", ignoreCase = true)
            ) {
                Log.e(TAG, "Download got HTML interstitial for $name")
                toast("下载失败：链接已失效或返回了网页", long = true)
                return
            }

            val displayName = withMimeExtension(name, mime)
            val result = connection.inputStream.use { input ->
                folder.write(displayName, knownMime(mime)) { out ->
                    input.copyTo(out, COPY_BUFFER_BYTES)
                }
            }
            Log.i(TAG, "Downloaded ${result.bytesWritten} bytes ($displayName)")
            folder.scanLegacy(result.legacyFile, mime)
            toast(activity.getString(R.string.download_saved, displayName), long = true)
        } catch (e: Exception) {
            Log.e(TAG, "Download failed", e)
            toast("下载失败：${e.message}", long = true)
        } finally {
            connection?.disconnect()
        }
    }

    private fun openConnection(download: PendingDownload, initialCookies: String?): HttpURLConnection {
        val agent = download.userAgent?.takeIf { it.isNotEmpty() } ?: SiteConfig.USER_AGENT
        var currentUrl = download.url
        var cookies = initialCookies
        var startedHttps = false
        for (hop in 0..MAX_REDIRECT_HOPS) {
            val parsed = Uri.parse(currentUrl)
            val scheme = parsed.scheme?.lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https") { "unsupported link" }
            if (hop == 0) startedHttps = (scheme == "https")
            else if (startedHttps && scheme != "https") throw java.io.IOException("blocked https downgrade redirect")
            val conn = (URL(currentUrl).openConnection(EmbeddedProxyManager.javaProxy()) as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", agent)
                if (!cookies.isNullOrEmpty()) setRequestProperty("Cookie", cookies)
                setRequestProperty("Accept", "*/*")
                if (NavigationPolicy.isAllowedHost(parsed.host)) {
                    setRequestProperty("Referer", SiteConfig.HOME_URL)
                }
                // Byte-exact downloads: no transparent gzip around a binary file.
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES && hop < MAX_REDIRECT_HOPS) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw java.io.IOException("empty redirect location")
                currentUrl = URL(URL(currentUrl), loc).toString()
                // Re-resolve cookies strictly for the redirect target host (prevents cross-origin cookie leak).
                cookies = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                continue
            }
            return conn
        }
        throw java.io.IOException("too many redirects")
    }

    /** [mime] if it names a specific type, null for the generic or an unknown one. */
    private fun knownMime(mime: String): String? =
        mime.takeIf { it != FileNames.DEFAULT_MIME && FileNames.extensionForMime(it) != null }

    /**
     * Gives [name] the extension that belongs to [mime]. A short existing extension
     * (up to four characters) is treated as the wrong one and replaced, while a
     * name such as "report.v2" keeps its dot. A generic MIME type changes nothing.
     */
    private fun withMimeExtension(name: String, mime: String): String {
        val cleanMime = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (cleanMime.isEmpty() || cleanMime == FileNames.DEFAULT_MIME) return FileNames.sanitize(name)
        val extension = FileNames.extensionForMime(cleanMime) ?: return FileNames.sanitize(name)
        if (name.endsWith(".$extension", ignoreCase = true)) return FileNames.sanitize(name)
        val dot = name.lastIndexOf('.')
        val existingExt = if (dot > 0) name.substring(dot + 1).lowercase(Locale.ROOT) else ""
        val isKnownExisting = existingExt.isNotEmpty() && existingExt.length <= 5 &&
            (existingExt in REPLACEABLE_EXTENSIONS || android.webkit.MimeTypeMap.getSingleton().hasExtension(existingExt))
        val base = if (isKnownExisting) name.substring(0, dot) else name
        return FileNames.sanitize("$base.$extension")
    }

    /** Shows a toast from any thread. */
    private fun toast(message: String, long: Boolean = false) {
        activity.runOnUiThread {
            // Application context: worker threads may finish after the activity is destroyed.
            Toast.makeText(activity.applicationContext, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val TAG = SiteConfig.LOG_TAG

        const val BLOB_TIMEOUT_MS = 30_000L
        const val DEDUP_WINDOW_MS = 4_000L
        const val FALLBACK_SUPPRESS_MS = 8_000L
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 60_000
        const val MAX_REDIRECT_HOPS = 5
        val REDIRECT_CODES = intArrayOf(301, 302, 303, 307, 308)
        const val MAX_DATA_URL_CHARS = 32 * 1024 * 1024
        const val COPY_BUFFER_BYTES = 65_536
        val REPLACEABLE_EXTENSIONS = setOf(
            "bin", "tmp", "dat", "txt", "html", "htm", "json", "csv", "md",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "png", "jpg", "jpeg", "webp", "gif", "svg",
        )
    }
}

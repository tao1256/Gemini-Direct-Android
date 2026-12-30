package com.webmini.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Long-press menu for images in the WebView.
 *
 * Holding down on an image opens a dialog with two actions: share the image
 * through the system chooser, or save it into the public Download folder. http(s)
 * images are fetched natively with the WebView's cookies, because the URL usually
 * needs the logged-in session. data: images are decoded in place, and blob: images
 * are read by the page and handed over through the bridge.
 *
 * Long-press and dialog callbacks run on the UI thread. Network and disk work
 * runs on a worker thread, and toasts and the chooser are posted back to the UI thread.
 */
internal class ImageActions(private val activity: MainActivity) {

    private val folder = DownloadFolder(activity)

    fun attachTo(webView: WebView) {
        webView.setOnLongClickListener {
            val result = webView.hitTestResult
            val imageUrl = result.extra
            if (result.type == WebView.HitTestResult.IMAGE_TYPE && !imageUrl.isNullOrEmpty()) {
                showDialog(imageUrl)
                true
            } else {
                false
            }
        }
    }

    private fun showDialog(imageUrl: String) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_image_actions, null)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.image_actions_title)
            .setView(view)
            .create()

        view.findViewById<View>(R.id.action_share)?.setOnClickListener {
            dialog.dismiss()
            toast("Loading image to share...")
            shareImage(imageUrl)
        }
        view.findViewById<View>(R.id.action_download)?.setOnClickListener {
            dialog.dismiss()
            toast("Downloading image...")
            downloadImage(imageUrl)
        }
        dialog.show()
    }

    // ---- share ----------------------------------------------------------------------------

    /** Fetches [url] into the cache directory, then opens the share chooser. */
    private fun shareImage(url: String) {
        val trimmed = url.trim()
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            shareDataUrl(trimmed)
            return
        }
        if (trimmed.startsWith("blob:", ignoreCase = true)) {
            shareBlobImage(trimmed)
            return
        }
        fetchImage("image-share", url) { connection, mime ->
            val extension = FileNames.extensionForMime(mime) ?: DEFAULT_EXTENSION
            val file = File(activity.cacheDir, "shared_image_${System.currentTimeMillis()}.$extension")
            try {
                connection.inputStream.use { input ->
                    FileOutputStream(file).use { input.copyTo(it) }
                }
            } catch (t: Throwable) {
                runCatching { file.delete() }
                throw t
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) {
                    runCatching { file.delete() }
                    return@runOnUiThread
                }
                shareFile(file, mime)
            }
        }
    }

    /** Decodes an inline data: image into the cache directory, then opens the share chooser. */
    private fun shareDataUrl(dataUrl: String) {
        if (dataUrl.length > MAX_INLINE_SHARE_CHARS) {
            toast("Failed: image too large to share", long = true)
            return
        }
        thread(name = "image-share-data") {
            var file: File? = null
            try {
                val comma = dataUrl.indexOf(',')
                require(comma >= 0 && dataUrl.substring(0, comma).contains(";base64", ignoreCase = true)) {
                    "unsupported inline image"
                }
                val mime = FileNames.mimeOfDataUrl(dataUrl).takeIf { it.startsWith("image/") } ?: DEFAULT_MIME
                val extension = FileNames.extensionForMime(mime) ?: DEFAULT_EXTENSION
                val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                val outFile = File(activity.cacheDir, "shared_image_${System.currentTimeMillis()}.$extension")
                file = outFile
                FileOutputStream(outFile).use { it.write(bytes) }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) {
                        runCatching { outFile.delete() }
                        return@runOnUiThread
                    }
                    shareFile(outFile, mime)
                }
            } catch (t: Throwable) {
                file?.let { runCatching { it.delete() } }
                Log.e(TAG, "inline image share failed", t)
                toast("Failed: ${t.message}", long = true)
            }
        }
    }

    /**
     * A blob: URL only exists inside the page, so the page reads it and hands the bytes back as a
     * data URL through the bridge's existing `shareFile`, which writes the cache file and opens the
     * chooser (`Activity.shareFile` in ShareOut.kt). Images on Gemini can be blob: URLs, and some
     * are made in sandboxed frames, which the page script's blob relay reaches.
     * The bridge call has no failure callback: if the page cannot read the blob, nothing more
     * happens after the "Loading image to share..." toast.
     */
    private fun shareBlobImage(blobUrl: String) {
        val webView = activity.webViewOrNull
        if (webView == null) {
            toast("Failed: page not ready", long = true)
            return
        }
        webView.evaluateJavascript(blobShareScript(blobUrl), null)
    }

    private fun blobShareScript(blobUrl: String): String {
        val bridge = WebAppBridge.NAME
        return """
            (function () {
              function deliver(dataUrl, mime) {
                try {
                  if (dataUrl && window.$bridge && $bridge.shareFile) {
                    $bridge.shareFile(
                      '',
                      String(dataUrl),
                      ${JSONObject.quote(SiteConfig.IMAGE_FILE_PREFIX)} + Date.now(),
                      String(mime || '')
                    );
                  }
                } catch (e) {}
              }
              try {
                // The page script reads blobs relayed from sandboxed frames as well (see Downloads).
                if (window.__webminiReadBlob) {
                  window.__webminiReadBlob(${JSONObject.quote(blobUrl)}, function (d) { deliver(d, ''); });
                  return;
                }
                fetch(${JSONObject.quote(blobUrl)})
                  .then(function (r) { return r.blob(); })
                  .then(function (b) {
                    var fr = new FileReader();
                    fr.onloadend = function () { deliver(fr.result, b && b.type); };
                    fr.readAsDataURL(b);
                  })
                  .catch(function () {});
              } catch (e) {}
            })();
        """.trimIndent()
    }

    private fun shareFile(file: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(Intent.createChooser(send, "Share"))
        } catch (e: Exception) {
            Log.e(TAG, "shareFile failed", e)
            toast("Share failed: ${e.message}", long = true)
        }
    }

    // ---- download -------------------------------------------------------------------------

    /** Fetches [url] and saves it into the public Download folder. */
    private fun downloadImage(url: String) {
        // data: and blob: images have no network URL. The download pipeline already decodes them.
        // The menu has already shown "Downloading image...", so the pipeline skips its own start
        // toasts: the user sees that one and then "Saved to Download/...".
        val trimmed = url.trim()
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            val extension = FileNames.extensionForMime(FileNames.mimeOfDataUrl(trimmed)) ?: DEFAULT_EXTENSION
            activity.downloads.handleBlobDownload(
                "${SiteConfig.IMAGE_FILE_PREFIX}${System.currentTimeMillis()}.$extension",
                trimmed,
                announceStart = false,
            )
            return
        }
        if (trimmed.startsWith("blob:", ignoreCase = true)) {
            val webView = activity.webViewOrNull
            if (webView != null) {
                // The disposition only carries the name; the extension is fixed from the payload's MIME type.
                val disposition = "attachment; filename=\"${SiteConfig.IMAGE_FILE_PREFIX}${System.currentTimeMillis()}\""
                activity.downloads.downloadBlobUrl(webView, trimmed, disposition, null, announceStart = false)
            } else {
                toast("Failed: page not ready", long = true)
            }
            return
        }
        activity.downloads.withStoragePermission { fetchAndSaveImage(url) }
    }

    private fun fetchAndSaveImage(url: String) {
        fetchImage("image-download", url) { connection, mime ->
            val extension = FileNames.extensionForMime(mime) ?: DEFAULT_EXTENSION
            val fileName = "${SiteConfig.IMAGE_FILE_PREFIX}${System.currentTimeMillis()}.$extension"
            val result = connection.inputStream.use { input ->
                folder.write(fileName, mime) { out ->
                    input.copyTo(out, 65_536)
                }
            }
            folder.scanLegacy(result.legacyFile, mime)
            toast("Saved to Download/$fileName", long = true)
        }
    }

    // ---- shared fetch ---------------------------------------------------------------------

    @Volatile
    private var cachedUserAgent: String? = null

    /**
     * Requests [url] on a worker thread with the WebView's cookies and calls
     * [onImage] with the open connection and the image MIME type. HTTP errors, web
     * pages in place of an image and exceptions are reported as toasts and never
     * reach [onImage].
     */
    private fun fetchImage(
        threadName: String,
        url: String,
        onImage: (connection: HttpURLConnection, mime: String) -> Unit,
    ) {
        // Cache WebView userAgent on UI thread; CookieManager.getCookie runs safely off UI thread.
        activity.webViewOrNull?.settings?.userAgentString
            ?.takeIf { it.isNotEmpty() }
            ?.let { cachedUserAgent = it }
        val userAgent = cachedUserAgent?.takeIf { it.isNotEmpty() } ?: SiteConfig.USER_AGENT

        thread(name = threadName) {
            var connection: HttpURLConnection? = null
            try {
                val cookies = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                connection = openConnection(url, cookies, userAgent)
                val code = connection.responseCode
                if (code !in 200..299) {
                    runCatching {
                        connection.errorStream?.use { err ->
                            val drain = ByteArray(1024)
                            while (err.read(drain) >= 0) { /* drain */ }
                        }
                    }
                    toast("Failed: HTTP $code", long = true)
                    return@thread
                }
                val declared = connection.contentType
                    ?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                // Only allow declared image/* or generic/absent MIME (reject HTML/JS/text interstitials).
                if (declared != null && !declared.startsWith("image/") && declared != FileNames.DEFAULT_MIME) {
                    Log.e(TAG, "Image request got non-image content ($declared): $url")
                    toast("Failed: server returned non-image ($declared)", long = true)
                    return@thread
                }
                val mime = declared?.takeIf { it.startsWith("image/") } ?: DEFAULT_MIME
                onImage(connection, mime)
            } catch (e: Exception) {
                Log.e(TAG, "image request failed", e)
                toast("Failed: ${e.message}", long = true)
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun openConnection(url: String, initialCookies: String?, userAgent: String): HttpURLConnection {
        var currentUrl = url.trim()
        var cookies = initialCookies
        var startedHttps = false
        for (hop in 0..MAX_REDIRECT_HOPS) {
            val parsed = Uri.parse(currentUrl)
            val scheme = parsed.scheme?.lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https") { "unsupported image link (${scheme ?: "no scheme"})" }
            if (hop == 0) startedHttps = (scheme == "https")
            else if (startedHttps && scheme != "https") throw java.io.IOException("blocked https downgrade redirect")
            val conn = (URL(currentUrl).openConnection(EmbeddedProxyManager.javaProxy()) as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                if (!cookies.isNullOrEmpty()) setRequestProperty("Cookie", cookies)
                setRequestProperty("User-Agent", userAgent)
                if (NavigationPolicy.isAllowedHost(parsed.host)) {
                    setRequestProperty("Referer", SiteConfig.HOME_URL)
                }
                setRequestProperty("Accept", "image/*,*/*")
                // Byte-exact image data: no transparent gzip around the file.
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = conn.responseCode
            if (code in REDIRECT_CODES && hop < MAX_REDIRECT_HOPS) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw java.io.IOException("empty redirect location")
                currentUrl = URL(URL(currentUrl), loc).toString()
                cookies = runCatching { CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                continue
            }
            return conn
        }
        throw java.io.IOException("too many redirects")
    }

    /** Shows a toast from any thread. */
    private fun toast(message: String, long: Boolean = false) {
        activity.runOnUiThread {
            Toast.makeText(activity.applicationContext, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val TAG = SiteConfig.LOG_TAG

        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 60_000
        const val MAX_REDIRECT_HOPS = 5
        const val MAX_INLINE_SHARE_CHARS = 32 * 1024 * 1024
        val REDIRECT_CODES = intArrayOf(301, 302, 303, 307, 308)

        /** Used when the server names no image type, as in the Java original. */
        const val DEFAULT_MIME = "image/png"
        const val DEFAULT_EXTENSION = "png"
    }
}

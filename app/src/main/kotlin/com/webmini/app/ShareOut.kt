package com.webmini.app

import android.app.Activity
import android.content.Intent
import android.util.Base64
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

private const val TAG = SiteConfig.LOG_TAG
private const val MAX_SHARE_DATA_URL_CHARS = 32 * 1024 * 1024
private const val MAX_SHARE_FILE_BYTES = 24 * 1024 * 1024

/** Opens the system share sheet with [text] and/or [url]. */
internal fun Activity.shareText(text: String?, url: String?) {
    val message = listOfNotNull(
        text?.takeIf { it.isNotEmpty() },
        url?.takeIf { it.isNotEmpty() },
    ).joinToString("\n")
    if (message.isEmpty()) return
    try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(Intent.createChooser(send, "Share"))
    } catch (e: Exception) {
        Log.e(TAG, "shareText failed", e)
        Toast.makeText(this, "Share failed", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Decodes [dataUrl] into the cache directory and shares the file through
 * FileProvider. The decoding runs on a background thread.
 */
internal fun Activity.shareFile(title: String?, dataUrl: String?, fileName: String?, mime: String?) {
    Log.i(TAG, "shareFile reached: $fileName")
    if (dataUrl == null || dataUrl.length > MAX_SHARE_DATA_URL_CHARS || !dataUrl.startsWith("data:", ignoreCase = true)) return
    val comma = dataUrl.indexOf(',')
    if (comma < 0) return

    Thread {
        var file: File? = null
        try {
            val realMime = if (mime != null && mime.contains('/')) FileNames.safeMime(mime) else FileNames.mimeOfDataUrl(dataUrl)
            val extension = FileNames.extensionForMime(realMime)
            var name = FileNames.sanitizeShared(fileName?.takeIf { it.isNotEmpty() } ?: "shared_file")
            if (extension != null && !name.lowercase(Locale.ROOT).endsWith(".$extension")) {
                name = FileNames.sanitizeShared("$name.$extension")
            }
            val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
            if (bytes.size > MAX_SHARE_FILE_BYTES) {
                runOnUiThread { longToast("Share failed: file too large") }
                return@Thread
            }
            val outFile = File(cacheDir, "shared_file_${System.currentTimeMillis()}_$name")
            file = outFile
            outFile.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    runCatching { outFile.delete() }
                    return@runOnUiThread
                }
                try {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = realMime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = android.content.ClipData.newRawUri("", uri)
                        if (!title.isNullOrEmpty()) putExtra(Intent.EXTRA_TEXT, title)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(Intent.createChooser(send, "Share"))
                } catch (t: Throwable) {
                    Log.e(TAG, "shareFile intent failed", t)
                    longToast("Share failed: ${t.message}")
                }
            }
        } catch (t: Throwable) {
            file?.let { runCatching { it.delete() } }
            Log.e(TAG, "shareFile failed", t)
            runOnUiThread { longToast("Share failed: ${t.message}") }
        }
    }.start()
}

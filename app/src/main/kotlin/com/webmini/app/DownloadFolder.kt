package com.webmini.app

import android.content.ContentValues
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Writes new files into the public Download folder: through MediaStore on
 * Android 10 and later (using IS_PENDING to avoid premature MediaProvider scans),
 * as plain files below that.
 */
internal class DownloadFolder(private val activity: MainActivity) {

    /** Result of a completed save. [legacyFile] is set below Android 10 only. */
    class WriteResult(val bytesWritten: Long, val legacyFile: File?)

    /**
     * Atomically creates and writes a download entry. On Android 10+, sets IS_PENDING = 1
     * during write and clears it to 0 only after the OutputStream is completely closed;
     * any error deletes the partial MediaStore entry or legacy file.
     */
    fun write(displayName: String, mime: String?, writer: (OutputStream) -> Long): WriteResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = activity.contentResolver
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                if (mime != null) put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            var item: Uri? = null
            return try {
                item = resolver.insert(collection, values)
                    ?: throw IOException("Failed to create download entry")
                val written = resolver.openOutputStream(item)?.use { out ->
                    val count = writer(out)
                    out.flush()
                    count
                } ?: throw IOException("Failed to open output stream")

                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(item, done, null, null)
                WriteResult(written, null)
            } catch (t: Throwable) {
                if (item != null) {
                    runCatching { resolver.delete(item, null, null) }
                }
                throw t
            }
        }

        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!dir.exists()) dir.mkdirs()
        val file = uniqueLegacyFile(dir, displayName)
        return try {
            val written = FileOutputStream(file).use { out ->
                val count = writer(out)
                out.flush()
                count
            }
            WriteResult(written, file)
        } catch (t: Throwable) {
            runCatching { file.delete() }
            throw t
        }
    }

    private fun uniqueLegacyFile(dir: File, displayName: String): File {
        var candidate = File(dir, displayName)
        if (!candidate.exists()) return candidate
        val dot = displayName.lastIndexOf('.')
        val base = if (dot > 0) displayName.substring(0, dot) else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        for (i in 1..999) {
            candidate = File(dir, "$base ($i)$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${base}_${System.currentTimeMillis()}$ext")
    }

    /** Below Android 10 the file bypasses MediaStore, so tell the media scanner about it. */
    fun scanLegacy(file: File?, mime: String) {
        if (file == null) return
        runCatching {
            MediaScannerConnection.scanFile(activity, arrayOf(file.absolutePath), arrayOf(mime), null)
        }.onFailure { Log.w(SiteConfig.LOG_TAG, "MediaScanner failed", it) }
    }
}

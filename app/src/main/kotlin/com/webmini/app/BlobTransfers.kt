package com.webmini.app

import android.os.SystemClock
import android.util.Base64
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reassembles large downloads that the page sends to the bridge in base64 pieces,
 * streaming decoded bytes directly into private cacheDir temp files on a dedicated
 * single-thread serial executor to avoid heap OOM and chunk write races.
 */
internal class BlobTransfers(private val cacheDir: File) {

    data class CompletedTransfer(
        val tempFile: File,
        val name: String,
        val mime: String,
        val byteLength: Long,
    )

    private class Transfer(
        val tempFile: File,
        val stream: BufferedOutputStream,
        val name: String,
        val mime: String,
        var lastAtMs: Long,
    ) {
        val remainder = StringBuilder(4)
        var received = 0
        var totalDecodedBytes = 0L
    }

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "blob-transfer-io").apply { isDaemon = true }
    }
    private val transfers = HashMap<String, Transfer>()
    private val released = AtomicBoolean(false)

    init {
        // Cold-start cleanup: orphan temp files from a killed process can never resume.
        executor.execute { sweepOrphanTempFiles() }
    }

    /**
     * Enqueues one chunk onto the serial IO worker. Calls [onComplete] on the worker
     * thread once the final chunk is decoded, flushed, and closed.
     */
    fun appendAsync(
        transferId: String?,
        name: String?,
        mime: String?,
        index: Int,
        total: Int,
        data: String?,
        onComplete: (CompletedTransfer) -> Unit,
    ) {
        if (released.get()) return
        if (transferId == null || !TRANSFER_ID_REGEX.matches(transferId)) return
        if (name.isNullOrEmpty() || name.length > MAX_NAME_CHARS) return
        if (total < 1 || index < 0 || index >= total) return
        if (data == null || data.length > MAX_CHUNK_CHARS) return

        val nowMs = SystemClock.elapsedRealtime()
        val safeMime = mime ?: FileNames.DEFAULT_MIME
        try {
            executor.execute {
                if (released.get()) return@execute
                val completed = appendOnWorker(transferId, name, safeMime, index, total, data, nowMs)
                if (completed != null) {
                    if (released.get()) {
                        runCatching { completed.tempFile.delete() }
                    } else {
                        onComplete(completed)
                    }
                }
            }
        } catch (_: Throwable) {
            // Executor already shut down.
        }
    }

    /** Closes all in-flight temp streams and deletes temp files (call from onDestroy / renderer crash). */
    fun cancelAllAndCleanup(shutdown: Boolean = false) {
        if (shutdown) released.set(true)
        try {
            executor.execute {
                val iter = transfers.values.iterator()
                while (iter.hasNext()) {
                    closeAndDelete(iter.next())
                    iter.remove()
                }
            }
            if (shutdown) executor.shutdown()
        } catch (_: Throwable) {
            // Already shut down.
        }
    }

    private fun appendOnWorker(
        transferId: String,
        name: String,
        mime: String,
        index: Int,
        total: Int,
        data: String,
        nowMs: Long,
    ): CompletedTransfer? {
        // Reap idle transfers and delete their temp files.
        val iter = transfers.entries.iterator()
        while (iter.hasNext()) {
            val t = iter.next().value
            if (nowMs - t.lastAtMs > TRANSFER_IDLE_MS) {
                closeAndDelete(t)
                iter.remove()
            }
        }

        var transfer = transfers[transferId]
        if (transfer == null) {
            if (index != 0) return null
            if (transfers.size >= MAX_TRANSFERS) return reject("too many concurrent transfers")
            val seq = tempFileSeq.incrementAndGet()
            val tempFile = File(cacheDir, "${CacheFiles.PREFIX_BLOB_TRANSFER}${seq}_${transferId}.tmp")
            val stream = try {
                BufferedOutputStream(FileOutputStream(tempFile), 65_536)
            } catch (e: Throwable) {
                runCatching { tempFile.delete() }
                return reject("cannot open temp file: ${e.message}")
            }
            transfer = Transfer(tempFile, stream, name, mime, nowMs)
            transfers[transferId] = transfer
        } else if (index != transfer.received) {
            transfers.remove(transferId)
            closeAndDelete(transfer)
            return reject("out-of-order chunk")
        }

        try {
            val cleaned = stripWhitespace(data)
            if (cleaned.isNotEmpty()) {
                val combined = if (transfer.remainder.isNotEmpty()) {
                    val s = transfer.remainder.toString() + cleaned
                    transfer.remainder.setLength(0)
                    s
                } else {
                    cleaned
                }
                val fullLen = (combined.length / 4) * 4
                if (fullLen > 0) {
                    val decoded = Base64.decode(combined.substring(0, fullLen), Base64.DEFAULT)
                    if (transfer.totalDecodedBytes + decoded.size > MAX_DECODED_BYTES) {
                        transfers.remove(transferId)
                        closeAndDelete(transfer)
                        return reject("size cap reached")
                    }
                    transfer.stream.write(decoded)
                    transfer.totalDecodedBytes += decoded.size
                }
                if (fullLen < combined.length) {
                    transfer.remainder.append(combined, fullLen, combined.length)
                }
            }

            transfer.received = index + 1
            transfer.lastAtMs = nowMs
            if (index != total - 1) return null

            // EOF: flush any trailing 1..3 Base64 remainder chars before flush/close.
            if (transfer.remainder.isNotEmpty()) {
                val tail = transfer.remainder.toString()
                transfer.remainder.setLength(0)
                val pad = (4 - tail.length % 4) % 4
                val padded = if (pad > 0) tail + "=".repeat(pad) else tail
                val decoded = Base64.decode(padded, Base64.DEFAULT)
                if (transfer.totalDecodedBytes + decoded.size > MAX_DECODED_BYTES) {
                    transfers.remove(transferId)
                    closeAndDelete(transfer)
                    return reject("size cap reached at EOF")
                }
                transfer.stream.write(decoded)
                transfer.totalDecodedBytes += decoded.size
            }

            transfer.stream.flush()
            transfer.stream.close()
            transfers.remove(transferId)
            return CompletedTransfer(transfer.tempFile, transfer.name, transfer.mime, transfer.totalDecodedBytes)
        } catch (e: Throwable) {
            transfers.remove(transferId)
            closeAndDelete(transfer)
            return reject("decode/write failed: ${e.message}")
        }
    }

    private fun stripWhitespace(s: String): String {
        var hasWs = false
        for (i in 0 until s.length) {
            if (s[i] <= ' ') {
                hasWs = true
                break
            }
        }
        if (!hasWs) return s
        val sb = StringBuilder(s.length)
        for (i in 0 until s.length) {
            val ch = s[i]
            if (ch > ' ') sb.append(ch)
        }
        return sb.toString()
    }

    private fun closeAndDelete(t: Transfer) {
        runCatching { t.stream.close() }
        runCatching { t.tempFile.delete() }
    }

    private fun sweepOrphanTempFiles() {
        val files = runCatching { cacheDir.listFiles() }.getOrNull() ?: return
        for (f in files) {
            if (f.isFile && f.name.startsWith(CacheFiles.PREFIX_BLOB_TRANSFER)) {
                runCatching { f.delete() }
            }
        }
    }

    private fun reject(reason: String): CompletedTransfer? {
        if (BuildConfig.EXPERIMENTAL) Log.d(TAG, "blob transfer dropped: $reason")
        return null
    }

    private companion object {
        val tempFileSeq = java.util.concurrent.atomic.AtomicLong(0L)
        const val TAG = SiteConfig.LOG_TAG
        const val MAX_NAME_CHARS = 256
        const val MAX_TRANSFERS = 3
        const val MAX_CHUNK_CHARS = 262_144
        const val MAX_DECODED_BYTES = 120L * 1024 * 1024
        const val TRANSFER_IDLE_MS = 60_000L
        val TRANSFER_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}

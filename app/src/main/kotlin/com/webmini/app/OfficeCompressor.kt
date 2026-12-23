package com.webmini.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Safe, zero-layout-breakage optimizer for large OOXML Office documents (`.pptx`, `.docx`, `.xlsx`).
 *
 * How it works & why it never breaks slides/tables/formulas:
 * - Only touches modern OOXML ZIP documents >= 3 MB containing `[Content_Types].xml`
 *   (small/text-only docs, encrypted docs, and digitally signed `_xmlsignatures/` docs skip cleanly).
 * - Preserves EVERY XML file, relationship (`_rels`), `[Content_Types].xml`, formula, chart,
 *   vector graphic (SVG/EMF/WMF), audio/video, and exact entry path/extension untouched.
 * - Re-compresses ONLY large embedded raster images (>= 250 KB JPEG/PNG/WebP inside
 *   `ppt/media/`, `word/media/`, `xl/media/`) keeping their exact original format & extension
 *   (JPEG -> <=2560px Q88 with EXIF orientation baked upright; PNG -> <=2560px lossless PNG;
 *   static WebP -> <=2560px Q88).
 * - Hardened against ZIP bombs (tracks raw uncompressed bytes read), pixel bombs (<=80 MP /
 *   <=16 MP decoded bitmap), and path-traversal entries.
 * - Whole-file savings gate (>= 20% smaller vs exact source compressed bytes) + zero-loss fallback.
 */
internal object OfficeCompressor {

    private const val TAG = SiteConfig.LOG_TAG
    private const val CACHE_SUBDIR = "compressed_office"
    private const val MIN_COMPRESS_BYTES = 3L * 1024L * 1024L
    private const val MAX_SOURCE_BYTES = 250L * 1024L * 1024L
    private const val MIN_EMBEDDED_IMAGE_BYTES = 250 * 1024
    private const val MAX_SINGLE_IMAGE_BYTES = 25 * 1024 * 1024
    private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 400L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 8_000
    private const val MAX_IMAGE_LONG_EDGE = 2560
    private const val MAX_RAW_PIXELS = 80_000_000L
    private const val MAX_DECODED_PIXELS = 16_000_000L
    private const val JPEG_QUALITY = 88
    private const val WEBP_QUALITY = 88
    private const val MIN_IMAGE_SAVINGS_RATIO = 0.85
    private const val MIN_FILE_SAVINGS_RATIO = 0.80
    private const val STALE_CACHE_MS = 30L * 60L * 1000L

    private val OOXML_EXTS = setOf("pptx", "docx", "xlsx")
    private val OOXML_MIMES = setOf(
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    )
    private val MEDIA_IMAGE_REGEX = Regex(
        """^(?:ppt|word|xl)/media/[^/]+\.(jpe?g|png|webp)$""",
        RegexOption.IGNORE_CASE,
    )

    data class CompressedOffice(
        val file: File,
        val name: String,
        val mime: String,
        val wasCompressed: Boolean,
    )

    // Serialize large embedded image decodes so concurrent OOXML tasks never stack 128-165MB Bitmap peaks.
    private val imageDecodeLock = Any()

    private class CountingInputStream(
        input: InputStream,
        private val maxBytes: Long = MAX_SOURCE_BYTES,
    ) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) {
                bytesRead++
                if (bytesRead > maxBytes) {
                    throw java.io.IOException("OOXML source stream exceeds $maxBytes bytes")
                }
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                bytesRead += n
                if (bytesRead > maxBytes) {
                    throw java.io.IOException("OOXML source stream exceeds $maxBytes bytes")
                }
            }
            return n
        }
    }

    fun isCandidateOffice(mime: String, name: String): Boolean {
        val normMime = mime.lowercase(Locale.ROOT).substringBefore(';').trim()
        if (normMime in OOXML_MIMES) return true
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in OOXML_EXTS
    }

    /**
     * Compresses an OOXML [Uri] picked via [FileChooser] if enabled and worthwhile.
     * Must run on a worker thread; returns [uri] unchanged on skip, cancel, or any error.
     */
    fun compressUriIfNeeded(
        context: Context,
        uri: Uri,
        isCancelled: () -> Boolean = { false },
    ): Uri {
        if (Looper.myLooper() == Looper.getMainLooper()) return uri
        return try {
            if (!context.isSmartImageCompressEnabled() || isCancelled()) return uri
            val appCtx = context.applicationContext
            val mime = resolveMime(appCtx, uri)
            val displayName = resolveName(appCtx, uri)
            if (!isCandidateOffice(mime, displayName)) return uri

            val srcSize = resolveSize(appCtx, uri)
            if (srcSize in 1L until MIN_COMPRESS_BYTES || srcSize > MAX_SOURCE_BYTES) return uri

            sweepStaleCache(appCtx)
            val out = appCtx.contentResolver.openInputStream(uri)?.use { input ->
                compressStreamInternal(
                    appCtx = appCtx,
                    input = input,
                    srcSize = srcSize,
                    srcName = displayName,
                    srcMime = resolvedOfficeMime(mime, displayName),
                    isCancelled = isCancelled,
                )
            } ?: return uri

            FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", out.file)
        } catch (t: Throwable) {
            Log.w(TAG, "OfficeCompressor.compressUriIfNeeded fallback to original", t)
            uri
        }
    }

    /**
     * Compresses a staged local OOXML [file] (used by QuickAsk overlay, WebViewPrewarmer, & shares).
     * Must run on a worker thread; returns original unchanged on skip, cancel, or any error.
     */
    fun compressFileIfNeeded(
        context: Context,
        file: File,
        name: String,
        mime: String,
        isCancelled: () -> Boolean = { false },
    ): CompressedOffice {
        val original = CompressedOffice(file, name, mime, wasCompressed = false)
        if (Looper.myLooper() == Looper.getMainLooper()) return original
        return try {
            if (!context.isSmartImageCompressEnabled() || isCancelled()) return original
            if (!file.isFile) return original
            val srcSize = file.length()
            if (srcSize < MIN_COMPRESS_BYTES || srcSize > MAX_SOURCE_BYTES) return original
            if (!isCandidateOffice(mime, name)) return original

            val appCtx = context.applicationContext
            sweepStaleCache(appCtx)
            FileInputStream(file).use { input ->
                compressStreamInternal(
                    appCtx = appCtx,
                    input = input,
                    srcSize = srcSize,
                    srcName = name,
                    srcMime = resolvedOfficeMime(mime, name),
                    isCancelled = isCancelled,
                )
            } ?: original
        } catch (t: Throwable) {
            Log.w(TAG, "OfficeCompressor.compressFileIfNeeded fallback to original", t)
            original
        }
    }

    /** Sweeps expired compressed Office artifacts (also invoked by [CacheCleaner.sweep]). */
    fun sweepStaleCache(context: Context) {
        val dir = File(context.applicationContext.cacheDir, CACHE_SUBDIR)
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - STALE_CACHE_MS
        runCatching {
            dir.listFiles()?.forEach { entry ->
                if (entry.isDirectory) {
                    val children = entry.listFiles().orEmpty()
                    var anyFresh = false
                    for (child in children) {
                        if (child.lastModified() < cutoff) child.delete() else anyFresh = true
                    }
                    if (!anyFresh && entry.lastModified() < cutoff) entry.delete()
                } else if (entry.lastModified() < cutoff) {
                    entry.delete()
                }
            }
        }
    }

    private fun compressStreamInternal(
        appCtx: Context,
        input: InputStream,
        srcSize: Long,
        srcName: String,
        srcMime: String,
        isCancelled: () -> Boolean,
    ): CompressedOffice? {
        val safeName = FileNames.sanitizeShared(srcName).ifBlank { "document.pptx" }
        val uniqDir = File(
            File(appCtx.cacheDir, CACHE_SUBDIR),
            "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}",
        ).apply { mkdirs() }
        val outFile = File(uniqDir, safeName)

        var entriesSeen = 0
        var totalUncompressedRead = 0L
        var optimizedImages = 0
        var sawContentTypes = false
        var aborted = false
        val copyBuf = ByteArray(32 * 1024)
        val countingIn = CountingInputStream(input)

        try {
            ZipInputStream(countingIn.buffered(64 * 1024)).use { zis ->
                ZipOutputStream(FileOutputStream(outFile).buffered(64 * 1024)).use { zos ->
                    zos.setLevel(4)
                    while (true) {
                        if (isCancelled()) {
                            aborted = true
                            break
                        }
                        val entry = zis.nextEntry ?: break
                        entriesSeen++
                        if (entriesSeen > MAX_ZIP_ENTRIES) {
                            aborted = true
                            break
                        }
                        val entryName = entry.name
                        if (!isSafeZipEntryName(entryName)) {
                            aborted = true
                            break
                        }
                        // Skip password-encrypted or digitally signed OOXML packages cleanly.
                        if (entryName.equals("EncryptedPackage", ignoreCase = true) ||
                            entryName.equals("EncryptionInfo", ignoreCase = true) ||
                            entryName.startsWith("_xmlsignatures/", ignoreCase = true)
                        ) {
                            aborted = true
                            break
                        }
                        if (entryName.equals("[Content_Types].xml", ignoreCase = true)) {
                            sawContentTypes = true
                        }

                        if (entry.isDirectory) {
                            zos.putNextEntry(ZipEntry(entryName))
                            zos.closeEntry()
                            continue
                        }

                        val mediaMatch = MEDIA_IMAGE_REGEX.matchEntire(entryName)
                        val declaredSize = entry.size
                        val candidateMedia = mediaMatch != null &&
                            (declaredSize < 0L || (declaredSize >= MIN_EMBEDDED_IMAGE_BYTES && declaredSize <= MAX_SINGLE_IMAGE_BYTES))

                        if (candidateMedia) {
                            val ext = mediaMatch!!.groupValues[1].lowercase(Locale.ROOT)
                            val rawBytes = readBoundedBytes(zis, MAX_SINGLE_IMAGE_BYTES, copyBuf, isCancelled)
                            if (rawBytes == null) {
                                // Either cancelled or exceeded single-image cap: abort safely and keep original file.
                                aborted = true
                                break
                            }
                            // Count raw uncompressed bytes BEFORE recompression to block ZIP bombs.
                            totalUncompressedRead += rawBytes.size
                            if (totalUncompressedRead > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                aborted = true
                                break
                            }
                            val finalBytes = if (rawBytes.size >= MIN_EMBEDDED_IMAGE_BYTES) {
                                val shrunk = recompressEmbeddedImage(rawBytes, ext)
                                if (shrunk != null && shrunk.size < (rawBytes.size * MIN_IMAGE_SAVINGS_RATIO).toInt()) {
                                    optimizedImages++
                                    shrunk
                                } else {
                                    rawBytes
                                }
                            } else {
                                rawBytes
                            }
                            zos.putNextEntry(ZipEntry(entryName))
                            zos.write(finalBytes)
                            zos.closeEntry()
                        } else {
                            zos.putNextEntry(ZipEntry(entryName))
                            while (true) {
                                if (isCancelled()) {
                                    aborted = true
                                    break
                                }
                                val n = zis.read(copyBuf)
                                if (n <= 0) break
                                totalUncompressedRead += n
                                if (totalUncompressedRead > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                                    aborted = true
                                    break
                                }
                                zos.write(copyBuf, 0, n)
                            }
                            zos.closeEntry()
                            if (aborted) break
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "OfficeCompressor stream failed for $safeName", t)
            aborted = true
        }

        val outBytes = outFile.length()
        val effectiveSrc = if (srcSize > 0L) srcSize else countingIn.bytesRead
        if (aborted ||
            !sawContentTypes ||
            optimizedImages == 0 ||
            outBytes <= 0L ||
            effectiveSrc < MIN_COMPRESS_BYTES ||
            outBytes >= (effectiveSrc * MIN_FILE_SAVINGS_RATIO).toLong()
        ) {
            runCatching { outFile.delete(); uniqDir.delete() }
            return null
        }

        Log.i(
            TAG,
            "OfficeCompressor: $safeName ${effectiveSrc / 1024}KB -> ${outBytes / 1024}KB ($optimizedImages embedded image(s) optimized)",
        )
        return CompressedOffice(outFile, safeName, srcMime, wasCompressed = true)
    }

    /**
     * Re-compresses an embedded raster image while strictly preserving its exact original format
     * (JPEG/PNG/WebP) AND baking any JPEG EXIF orientation cleanly into upright pixels.
     */
    private fun recompressEmbeddedImage(raw: ByteArray, ext: String): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        val mime = bounds.outMimeType?.lowercase(Locale.ROOT)?.trim().orEmpty()
        if (rawW <= 0 || rawH <= 0) return null
        if (rawW.toLong() * rawH.toLong() > MAX_RAW_PIXELS) return null

        val isJpeg = (ext == "jpg" || ext == "jpeg") && (mime == "image/jpeg" || mime == "image/jpg")
        val isPng = ext == "png" && mime == "image/png"
        val isWebp = ext == "webp" && mime == "image/webp"
        if (!isJpeg && !isPng && !isWebp) return null
        if (isWebp && isAnimatedWebpBytes(raw)) return null

        val orientation = if (isJpeg) {
            readJpegExifOrientation(raw) ?: return null
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
        val rotated90 = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val effW = if (rotated90) rawH else rawW
        val effH = if (rotated90) rawW else rawH
        val longEdge = max(effW, effH)

        // Lossless PNG only saves meaningfully when downscaling oversized dimensions (>2560px).
        if (isPng && longEdge <= MAX_IMAGE_LONG_EDGE) return null

        val scale = if (longEdge > MAX_IMAGE_LONG_EDGE) {
            MAX_IMAGE_LONG_EDGE.toDouble() / longEdge.toDouble()
        } else {
            1.0
        }
        val targetEffW = (effW * scale).roundToInt().coerceAtLeast(1)
        val targetEffH = (effH * scale).roundToInt().coerceAtLeast(1)
        val reqRawW = if (rotated90) targetEffH else targetEffW
        val reqRawH = if (rotated90) targetEffW else targetEffH

        var sample = 1
        while ((rawW / (sample * 2)) >= reqRawW && (rawH / (sample * 2)) >= reqRawH) {
            sample *= 2
        }
        // Pixel-bomb guard: ensure decoded bitmap never exceeds 16 MP (~64 MB ARGB_8888).
        while ((rawW / sample).toLong() * (rawH / sample).toLong() > MAX_DECODED_PIXELS) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return synchronized(imageDecodeLock) {
            var working: Bitmap? = null
            try {
                val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return@synchronized null
                working = decoded
                val transformed = transformOnce(decoded, orientation, targetEffW, targetEffH)
                if (transformed !== decoded) {
                    decoded.recycle()
                    working = transformed
                }
                val baos = ByteArrayOutputStream(raw.size / 2)
                val ok = when {
                    isJpeg -> transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
                    isPng -> transformed.compress(Bitmap.CompressFormat.PNG, 100, baos)
                    else -> {
                        @Suppress("DEPRECATION")
                        val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        } else {
                            Bitmap.CompressFormat.WEBP
                        }
                        transformed.compress(fmt, WEBP_QUALITY, baos)
                    }
                }
                if (ok) baos.toByteArray() else null
            } catch (_: OutOfMemoryError) {
                Log.w(TAG, "OfficeCompressor OOM while recompressing embedded image; keeping original entry")
                null
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { working?.let { if (!it.isRecycled) it.recycle() } }
            }
        }
    }

    /** Applies EXIF rotation/flip and target downscaling in one single filtered pass. */
    private fun transformOnce(
        src: Bitmap,
        orientation: Int,
        targetEffW: Int,
        targetEffH: Int,
    ): Bitmap {
        val rotated90 = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val curEffW = if (rotated90) src.height else src.width
        val curEffH = if (rotated90) src.width else src.height
        val needsScale = curEffW > targetEffW || curEffH > targetEffH
        val needsRotate = orientation != ExifInterface.ORIENTATION_NORMAL &&
            orientation != ExifInterface.ORIENTATION_UNDEFINED
        if (!needsScale && !needsRotate) return src

        val outW = if (needsScale) targetEffW else curEffW
        val outH = if (needsScale) targetEffH else curEffH

        val matrix = Matrix()
        matrix.postTranslate(-src.width / 2f, -src.height / 2f)
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.postRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(-90f)
        }
        val sx = outW.toFloat() / curEffW.toFloat()
        val sy = outH.toFloat() / curEffH.toFloat()
        if (sx != 1f || sy != 1f) {
            matrix.postScale(sx, sy)
        }
        matrix.postTranslate(outW / 2f, outH / 2f)

        val dst = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(dst)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        canvas.drawBitmap(src, matrix, paint)
        return dst
    }

    /**
     * Reads JPEG EXIF Orientation directly from memory without temp files (returns null on error so
     * caller safely preserves the original JPEG rather than risking sideways output).
     */
    private fun readJpegExifOrientation(raw: ByteArray): Int? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return try {
                ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) {
                null
            }
        }
        // Lightweight API 21-23 pure-byte parser for JPEG APP1 Exif TIFF tag 0x0112.
        return try {
            if (raw.size < 12 || (raw[0].toInt() and 0xFF) != 0xFF || (raw[1].toInt() and 0xFF) != 0xD8) {
                return ExifInterface.ORIENTATION_NORMAL
            }
            var pos = 2
            while (pos + 4 < raw.size) {
                if ((raw[pos].toInt() and 0xFF) != 0xFF) break
                val marker = raw[pos + 1].toInt() and 0xFF
                if (marker == 0xDA || marker == 0xD9) break // SOS / EOI
                val segLen = ((raw[pos + 2].toInt() and 0xFF) shl 8) or (raw[pos + 3].toInt() and 0xFF)
                if (segLen < 2 || pos + 2 + segLen > raw.size) break
                if (marker == 0xE1 && segLen >= 16 &&
                    raw[pos + 4] == 'E'.code.toByte() && raw[pos + 5] == 'x'.code.toByte() &&
                    raw[pos + 6] == 'i'.code.toByte() && raw[pos + 7] == 'f'.code.toByte() &&
                    raw[pos + 8] == 0.toByte() && raw[pos + 9] == 0.toByte()
                ) {
                    val tiffStart = pos + 10
                    val little = raw[tiffStart] == 'I'.code.toByte() && raw[tiffStart + 1] == 'I'.code.toByte()
                    fun u16(o: Int): Int = if (little) {
                        (raw[o].toInt() and 0xFF) or ((raw[o + 1].toInt() and 0xFF) shl 8)
                    } else {
                        ((raw[o].toInt() and 0xFF) shl 8) or (raw[o + 1].toInt() and 0xFF)
                    }
                    fun u32(o: Int): Int = if (little) {
                        (raw[o].toInt() and 0xFF) or ((raw[o + 1].toInt() and 0xFF) shl 8) or
                            ((raw[o + 2].toInt() and 0xFF) shl 16) or ((raw[o + 3].toInt() and 0xFF) shl 24)
                    } else {
                        ((raw[o].toInt() and 0xFF) shl 24) or ((raw[o + 1].toInt() and 0xFF) shl 16) or
                            ((raw[o + 2].toInt() and 0xFF) shl 8) or (raw[o + 3].toInt() and 0xFF)
                    }
                    val ifdOffset = u32(tiffStart + 4)
                    val ifdPos = tiffStart + ifdOffset
                    if (ifdOffset < 8 || ifdPos + 2 > pos + 2 + segLen) return ExifInterface.ORIENTATION_NORMAL
                    val entries = u16(ifdPos)
                    for (i in 0 until entries) {
                        val ePos = ifdPos + 2 + i * 12
                        if (ePos + 12 > pos + 2 + segLen) break
                        if (u16(ePos) == 0x0112) {
                            return u16(ePos + 8)
                        }
                    }
                    return ExifInterface.ORIENTATION_NORMAL
                }
                pos += 2 + segLen
            }
            ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            null
        }
    }

    private fun isSafeZipEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\") || name.contains('\\')) return false
        val parts = name.split('/')
        return parts.none { it == ".." }
    }

    private fun readBoundedBytes(
        input: InputStream,
        maxBytes: Int,
        buf: ByteArray,
        isCancelled: () -> Boolean,
    ): ByteArray? {
        val baos = ByteArrayOutputStream(64 * 1024)
        var total = 0
        while (true) {
            if (isCancelled()) return null
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) return null
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }

    private fun isAnimatedWebpBytes(buf: ByteArray): Boolean {
        val n = minOf(buf.size, 4096)
        if (n < 30) return false
        if (buf[0] != 'R'.code.toByte() || buf[1] != 'I'.code.toByte() ||
            buf[2] != 'F'.code.toByte() || buf[3] != 'F'.code.toByte() ||
            buf[8] != 'W'.code.toByte() || buf[9] != 'E'.code.toByte() ||
            buf[10] != 'B'.code.toByte() || buf[11] != 'P'.code.toByte()
        ) {
            return false
        }
        if (buf[12] == 'V'.code.toByte() && buf[13] == 'P'.code.toByte() &&
            buf[14] == '8'.code.toByte() && buf[15] == 'X'.code.toByte()
        ) {
            if ((buf[20].toInt() and 0x02) != 0) return true
        }
        for (i in 12 until n - 3) {
            if (buf[i] == 'A'.code.toByte() && buf[i + 1] == 'N'.code.toByte() &&
                buf[i + 2] == 'I'.code.toByte() && buf[i + 3] == 'M'.code.toByte()
            ) {
                return true
            }
        }
        return false
    }

    private fun resolvedOfficeMime(hintMime: String, name: String): String {
        val norm = hintMime.lowercase(Locale.ROOT).substringBefore(';').trim()
        if (norm in OOXML_MIMES) return norm
        return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            else -> FileNames.DEFAULT_MIME
        }
    }

    private fun resolveMime(context: Context, uri: Uri): String =
        runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()

    private fun resolveName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)
                        if (!n.isNullOrBlank()) return n
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document.pptx"
    }

    private fun resolveSize(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        }
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) return afd.length
            }
        }
        return -1L
    }
}

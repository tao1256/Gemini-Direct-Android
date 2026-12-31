package com.webmini.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * High-clarity, smart image optimizer for fast Gemini uploads over mobile/residential proxies.
 *
 * Design guarantees ("fast AND sharp — never blurry"):
 * - Only touches static raster photos/screenshots >= 450 KB (JPEG/PNG/WebP/HEIC/HEIF), verified by
 *   magic-byte `bounds.outMimeType` (never corrupts PDF, Office docs, videos, GIFs, SVGs, or animated WebP).
 * - Standard photos (aspect <= 2.6): caps long edge at 2560 px (sharper than 2K, crisp text/math).
 * - Tall/long screenshots (aspect > 2.6): caps short edge at 1440 px & total pixels <= 4.8 MP so
 *   vertical text screenshots keep near-native letter sharpness instead of getting squished.
 * - Combines EXIF rotation/mirror + target scale into ONE single filtered transform (half peak RAM
 *   & only 1 resampling pass -> crisper text).
 * - Flattens opaque RGBA screenshots onto 32-bit ARGB_8888 white before JPEG 88 (zero RGB_565 banding).
 * - Savings gate: only replaces the original if compressed output is at least 20% smaller.
 */
internal object ImageCompressor {

    private const val TAG = SiteConfig.LOG_TAG
    private const val CACHE_SUBDIR = "compressed_uploads"
    private const val MIN_COMPRESS_BYTES = 450L * 1024L
    private const val MAX_STANDARD_LONG_EDGE = 2560
    private const val MAX_TALL_SHORT_EDGE = 1440
    private const val MAX_TALL_PIXELS = 4_800_000.0
    private const val TALL_ASPECT_THRESHOLD = 2.6f
    private const val JPEG_QUALITY = 88
    private const val WEBP_QUALITY = 88
    private const val MIN_SAVINGS_RATIO = 0.80 // Must shrink by >= 20%
    private const val MAX_DECODE_PIXELS = 20_000_000L
    private const val MAX_COPY_BYTES = 100L * 1024L * 1024L
    private const val STALE_CACHE_MS = 30L * 60L * 1000L

    private val SUPPORTED_MIMES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp",
        "image/heic",
        "image/heif",
    )
    private val SUPPORTED_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

    data class CompressedFile(
        val file: File,
        val name: String,
        val mime: String,
        val wasCompressed: Boolean,
    )

    /**
     * Compresses a [Uri] picked via [FileChooser] if smart compression is enabled and worthwhile.
     * Always safe to call on a worker thread; falls back to returning [uri] unchanged on any error.
     */
    fun compressUriIfNeeded(context: Context, uri: Uri): Uri {
        return try {
            if (!context.isSmartImageCompressEnabled()) return uri
            val appCtx = context.applicationContext
            val mime = resolveMime(appCtx, uri)
            val displayName = resolveName(appCtx, uri)
            if (!isCandidateImage(mime, displayName)) return uri

            val srcSize = resolveSize(appCtx, uri)
            if (srcSize in 1L until MIN_COMPRESS_BYTES) return uri

            sweepStaleCache(appCtx)

            // On API < 24 (no InputStream ExifInterface) or unknown-size SAF/pipe streams, copy once to a
            // temp file so EXIF, bounds, animated-WebP check, and decode never open the remote URI 4 times.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || srcSize <= 0L) {
                val tempCopy = copyUriToTempFile(appCtx, uri) ?: return uri
                try {
                    if (tempCopy.length() < MIN_COMPRESS_BYTES) return uri
                    val res = compressLocalFileInternal(appCtx, tempCopy, displayName, mime) ?: return uri
                    return FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", res.file)
                } finally {
                    runCatching { tempCopy.delete() }
                }
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appCtx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            val realMime = bounds.outMimeType?.lowercase()?.trim().orEmpty()
            if (rawW <= 0 || rawH <= 0 || realMime !in SUPPORTED_MIMES) return uri

            if (realMime == "image/webp") {
                val animated = appCtx.contentResolver.openInputStream(uri)?.use(::isAnimatedWebp) ?: false
                if (animated) return uri
            }

            val orientation = readExifOrientationApi24(appCtx, uri)
            val compressed = decodeAndEncode(
                appCtx = appCtx,
                rawW = rawW,
                rawH = rawH,
                orientation = orientation,
                srcBytes = srcSize,
                srcName = displayName,
                realMime = realMime,
                decoder = { opts ->
                    appCtx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                },
            ) ?: return uri

            FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", compressed.file)
        } catch (t: Throwable) {
            Log.w(TAG, "ImageCompressor.compressUriIfNeeded fallback to original", t)
            uri
        }
    }

    /**
     * Compresses a staged local [file] (used by QuickAsk overlay & ACTION_SEND shares) if enabled
     * and worthwhile. Returns the original file metadata unchanged when skipped or unhelpful.
     */
    fun compressFileIfNeeded(context: Context, file: File, name: String, mime: String): CompressedFile {
        val original = CompressedFile(file, name, mime, wasCompressed = false)
        return try {
            if (!context.isSmartImageCompressEnabled()) return original
            if (!file.isFile || file.length() < MIN_COMPRESS_BYTES) return original
            if (!isCandidateImage(mime, name)) return original
            val appCtx = context.applicationContext
            sweepStaleCache(appCtx)
            compressLocalFileInternal(appCtx, file, name, mime) ?: original
        } catch (t: Throwable) {
            Log.w(TAG, "ImageCompressor.compressFileIfNeeded fallback to original", t)
            original
        }
    }

    /** Sweeps expired compressed upload artifacts (also invoked by [CacheCleaner.sweep]). */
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
                        if (child.lastModified() < cutoff) {
                            child.delete()
                        } else {
                            anyFresh = true
                        }
                    }
                    if (!anyFresh && entry.lastModified() < cutoff) {
                        entry.delete()
                    }
                } else if (entry.lastModified() < cutoff) {
                    entry.delete()
                }
            }
        }
    }

    private fun compressLocalFileInternal(
        appCtx: Context,
        file: File,
        name: String,
        hintMime: String,
    ): CompressedFile? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        val realMime = bounds.outMimeType?.lowercase()?.trim().orEmpty()
        if (rawW <= 0 || rawH <= 0 || realMime !in SUPPORTED_MIMES) return null

        if (realMime == "image/webp") {
            val animated = FileInputStream(file).use(::isAnimatedWebp)
            if (animated) return null
        }

        val orientation = readExifOrientation(file)
        return decodeAndEncode(
            appCtx = appCtx,
            rawW = rawW,
            rawH = rawH,
            orientation = orientation,
            srcBytes = file.length(),
            srcName = name,
            realMime = realMime.ifEmpty { hintMime },
            decoder = { opts -> BitmapFactory.decodeFile(file.absolutePath, opts) },
        )
    }

    private fun decodeAndEncode(
        appCtx: Context,
        rawW: Int,
        rawH: Int,
        orientation: Int,
        srcBytes: Long,
        srcName: String,
        realMime: String,
        decoder: (BitmapFactory.Options) -> Bitmap?,
    ): CompressedFile? {
        val rotated90 = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val effW = if (rotated90) rawH else rawW
        val effH = if (rotated90) rawW else rawH

        val (targetEffW, targetEffH) = computeTargetSize(effW, effH)
        val reqRawW = if (rotated90) targetEffH else targetEffW
        val reqRawH = if (rotated90) targetEffW else targetEffH

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(rawW, rawH, reqRawW, reqRawH)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var working = decoder(decodeOpts) ?: return null
        try {
            // Combine EXIF rotation/mirror + target downscale into ONE single filtered bitmap allocation
            // (cuts peak memory in half on 50MP portrait photos and avoids double resampling softness).
            val transformed = transformOnce(working, orientation, targetEffW, targetEffH)
            if (transformed !== working) {
                working.recycle()
                working = transformed
            }

            val keepAlpha = (realMime == "image/png" || realMime == "image/webp") &&
                hasRealTransparency(working)

            val outExt = if (keepAlpha) "webp" else "jpg"
            val outMime = if (keepAlpha) "image/webp" else "image/jpeg"
            val baseName = srcName.substringBeforeLast('.').ifBlank { "image" }
                .replace(Regex("[^A-Za-z0-9_\\-\\u4e00-\\u9fa5]"), "_")
                .take(48)
            val outName = "${baseName}_opt.$outExt"
            // Store inside a unique subfolder so FileProvider returns the clean display name without timestamp prefix.
            val uniqDir = File(
                File(appCtx.cacheDir, CACHE_SUBDIR),
                "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}",
            ).apply { mkdirs() }
            val outFile = File(uniqDir, outName)

            val wrote = FileOutputStream(outFile).use { fos ->
                if (keepAlpha) {
                    @Suppress("DEPRECATION")
                    val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                    working.compress(fmt, WEBP_QUALITY, fos)
                } else {
                    val rgbBitmap = if (working.hasAlpha()) {
                        flattenOnWhite32(working)
                    } else {
                        working
                    }
                    try {
                        rgbBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                    } finally {
                        if (rgbBitmap !== working) rgbBitmap.recycle()
                    }
                }
            }

            val outBytes = outFile.length()
            if (!wrote || outBytes <= 0L || outBytes >= (srcBytes * MIN_SAVINGS_RATIO).toLong()) {
                runCatching { outFile.delete(); uniqDir.delete() }
                return null
            }

            Log.i(
                TAG,
                "ImageCompressor: ${srcBytes / 1024}KB -> ${outBytes / 1024}KB " +
                    "(${effW}x${effH} -> ${working.width}x${working.height}, $outMime)",
            )
            return CompressedFile(outFile, outName, outMime, wasCompressed = true)
        } finally {
            runCatching { if (!working.isRecycled) working.recycle() }
        }
    }

    /**
     * Applies EXIF orientation AND target downscaling in a single filtered Canvas/Matrix pass.
     * Avoids allocating a full-resolution rotated intermediate bitmap and preserves maximum text sharpness.
     */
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
        // Center source at origin, apply EXIF orientation, scale to target, translate to output center.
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
     * Computes sharp target dimensions:
     * - Normal photos/screenshots: long edge <= 2560 px.
     * - Long vertical/horizontal screenshots (aspect > 2.6): short edge <= 1440 px & area <= 4.8 MP
     *   so text width never gets crushed into unreadable blur!
     */
    private fun computeTargetSize(w: Int, h: Int): Pair<Int, Int> {
        val longEdge = max(w, h)
        val shortEdge = min(w, h).coerceAtLeast(1)
        val aspect = longEdge.toFloat() / shortEdge.toFloat()
        val scale = if (aspect > TALL_ASPECT_THRESHOLD) {
            val byShort = if (shortEdge > MAX_TALL_SHORT_EDGE) MAX_TALL_SHORT_EDGE.toDouble() / shortEdge else 1.0
            val area = w.toDouble() * h.toDouble()
            val byArea = if (area > MAX_TALL_PIXELS) sqrt(MAX_TALL_PIXELS / area) else 1.0
            min(byShort, byArea)
        } else {
            if (longEdge > MAX_STANDARD_LONG_EDGE) MAX_STANDARD_LONG_EDGE.toDouble() / longEdge else 1.0
        }
        if (scale >= 0.98) return Pair(w, h)
        return Pair(
            (w * scale).roundToInt().coerceAtLeast(1),
            (h * scale).roundToInt().coerceAtLeast(1),
        )
    }

    private fun computeInSampleSize(rawW: Int, rawH: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        while ((rawW / (sample * 2)) >= reqW && (rawH / (sample * 2)) >= reqH) {
            sample *= 2
        }
        // Guard against 108MP/200MP camera OOM while keeping full 32-bit ARGB_8888 quality.
        while ((rawW.toLong() / sample) * (rawH.toLong() / sample) > MAX_DECODE_PIXELS && sample < 64) {
            sample *= 2
        }
        return sample
    }

    /** Checks all 4 corners, 4 edge midpoints, and an 8x8 interior grid for genuine transparency. */
    private fun hasRealTransparency(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false

        val lastX = w - 1
        val lastY = h - 1
        val midX = w / 2
        val midY = h / 2
        val keyPoints = arrayOf(
            0 to 0, lastX to 0, 0 to lastY, lastX to lastY,
            midX to 0, midX to lastY, 0 to midY, lastX to midY,
        )
        for ((px, py) in keyPoints) {
            if ((bitmap.getPixel(px, py) ushr 24) < 250) return true
        }

        val stepX = max(1, w / 8)
        val stepY = max(1, h / 8)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if ((bitmap.getPixel(x, y) ushr 24) < 250) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    /** Composites onto full 32-bit ARGB_8888 white (zero RGB_565 color banding on dark UI screenshots). */
    private fun flattenOnWhite32(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    /** Detects animated WebP containers (VP8X animation flag or ANIM chunk) so animations stay intact. */
    private fun isAnimatedWebp(input: InputStream): Boolean {
        val buf = ByteArray(4096)
        val n = try {
            input.read(buf)
        } catch (_: Throwable) {
            return false
        }
        if (n < 30) return false
        // RIFF....WEBP
        if (buf[0] != 'R'.code.toByte() || buf[1] != 'I'.code.toByte() ||
            buf[2] != 'F'.code.toByte() || buf[3] != 'F'.code.toByte() ||
            buf[8] != 'W'.code.toByte() || buf[9] != 'E'.code.toByte() ||
            buf[10] != 'B'.code.toByte() || buf[11] != 'P'.code.toByte()
        ) {
            return false
        }
        // Check VP8X extended header animation bit (bit 1 of byte 20)
        if (buf[12] == 'V'.code.toByte() && buf[13] == 'P'.code.toByte() &&
            buf[14] == '8'.code.toByte() && buf[15] == 'X'.code.toByte()
        ) {
            if ((buf[20].toInt() and 0x02) != 0) return true
        }
        // Fallback scan for ASCII "ANIM" chunk header inside first 4KB
        for (i in 12 until n - 3) {
            if (buf[i] == 'A'.code.toByte() && buf[i + 1] == 'N'.code.toByte() &&
                buf[i + 2] == 'I'.code.toByte() && buf[i + 3] == 'M'.code.toByte()
            ) {
                return true
            }
        }
        return false
    }

    private fun copyUriToTempFile(appCtx: Context, uri: Uri): File? {
        val dir = File(appCtx.cacheDir, CACHE_SUBDIR).apply { if (!exists()) mkdirs() }
        val tmp = File(dir, "tmp_${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}.img")
        return try {
            appCtx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_COPY_BYTES) {
                            runCatching { tmp.delete() }
                            return null
                        }
                        output.write(buf, 0, n)
                    }
                }
            } ?: run {
                tmp.delete()
                return null
            }
            tmp
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            null
        }
    }

    private fun readExifOrientationApi24(context: Context, uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return ExifInterface.ORIENTATION_NORMAL
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun readExifOrientation(file: File): Int = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    } catch (_: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /** Fast pre-filter before decoding: explicitly rejects non-image MIMEs (PDF/Office/video/audio/GIF/SVG). */
    internal fun isCandidateImage(mime: String, name: String): Boolean {
        val normMime = mime.lowercase().substringBefore(';').trim()
        if (normMime.isNotEmpty() && normMime != "*/*" && normMime != "application/octet-stream") {
            if (!normMime.startsWith("image/")) return false
            if (normMime == "image/gif" || normMime == "image/svg+xml" || normMime == "image/x-icon") return false
            if (normMime in SUPPORTED_MIMES || normMime == "image/*") return true
            return false
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in SUPPORTED_EXTS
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
        return uri.lastPathSegment?.substringAfterLast('/') ?: "image.jpg"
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

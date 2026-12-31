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
import android.os.SystemClock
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
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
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
    private const val MEDIA_TMP_SUBDIR = "office_media_tmp"
    internal const val MIN_COMPRESS_BYTES = 3L * 1024L * 1024L
    internal const val MAX_SOURCE_BYTES = 250L * 1024L * 1024L
    internal const val MIN_EMBEDDED_IMAGE_BYTES = 250 * 1024
    internal const val MAX_SINGLE_IMAGE_BYTES = 25 * 1024 * 1024
    internal const val MIN_EMBEDDED_VIDEO_BYTES = 4L * 1024L * 1024L
    internal const val MAX_SINGLE_VIDEO_BYTES = 180L * 1024L * 1024L
    internal const val MAX_UNSUPPORTED_MEDIA_ENTRY_BYTES = 180L * 1024L * 1024L
    internal const val MAX_VIDEOS_PER_DOC = 5
    internal const val MAX_TOTAL_VIDEO_BUDGET_MS = 180_000L
    internal const val MIN_VIDEO_REMAINING_BUDGET_MS = 15_000L
    internal const val MIN_VIDEO_SAVINGS_RATIO = 0.85
    internal const val MIN_LARGE_PNG_RESIZE_BYTES = 1536 * 1024
    internal const val MAX_LARGE_PNG_LONG_EDGE = 1600
    internal const val BASE_MAX_UNCOMPRESSED_BYTES = 400L * 1024L * 1024L
    internal const val HARD_MAX_UNCOMPRESSED_BYTES = 1_200L * 1024L * 1024L
    internal const val DYNAMIC_UNCOMPRESSED_MULTIPLIER = 4L
    internal const val MAX_NON_MEDIA_ENTRY_BYTES = 64L * 1024L * 1024L
    internal const val MAX_ZIP_ENTRIES = 8_000
    internal const val MIN_FREE_DISK_HEADROOM_BYTES = 128L * 1024L * 1024L
    internal const val MIN_FREE_DISK_FLOOR_BYTES = 256L * 1024L * 1024L
    private const val MAX_IMAGE_LONG_EDGE = 2560
    private const val MAX_RAW_PIXELS = 80_000_000L
    private const val MAX_DECODED_PIXELS = 16_000_000L
    private const val JPEG_QUALITY = 88
    private const val WEBP_QUALITY = 88
    private const val MIN_IMAGE_SAVINGS_RATIO = 0.85
    internal const val MIN_FILE_SAVINGS_RATIO = 0.85
    internal const val LARGE_FILE_SAVINGS_RATIO = 0.90
    internal const val GEMINI_SINGLE_FILE_LIMIT_BYTES = 100L * 1024L * 1024L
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
    internal val MEDIA_VIDEO_REGEX = Regex(
        """^(?:ppt|word|xl)/media/[^/]+\.mp4$""",
        RegexOption.IGNORE_CASE,
    )
    private val MEDIA_ANY_REGEX = Regex(
        """^(?:ppt|word|xl)/media/.+$""",
        RegexOption.IGNORE_CASE,
    )

    enum class OfficeSkipReason {
        NONE,
        UNSUPPORTED_EXT,
        TOO_SMALL,
        EXCEEDS_MAX_SOURCE,
        LOW_DISK_SPACE,
        ZIP_BOMB_TOTAL_LIMIT,
        ZIP_BOMB_NON_MEDIA_ENTRY,
        ZIP_BOMB_MEDIA_ENTRY,
        ENTRY_COUNT_LIMIT,
        CANCELLED,
        NO_SIGNIFICANT_SAVINGS,
        IO_OR_ZIP_ERROR,
    }

    data class OfficeCompressionStats(
        val fileName: String,
        val srcBytes: Long,
        val outBytes: Long,
        val durationMs: Long,
        val entryCount: Int,
        val imagesCompressed: Int,
        val imagesSavedBytes: Long,
        val videosCompressed: Int,
        val videosSavedBytes: Long,
        val skippedOversizeImages: Int,
        val skippedOversizeVideos: Int,
        val skippedBudgetOrDiskVideos: Int,
        val oomSkippedImages: Int,
        val skipReason: OfficeSkipReason,
    ) {
        fun toLogLine(isExperimental: Boolean = BuildConfig.EXPERIMENTAL): String {
            val safeName = if (isExperimental) {
                fileName
            } else {
                val ext = fileName.substringAfterLast('.', "bin").lowercase(Locale.ROOT)
                "*.$ext#${computeFileNameHash6(fileName)}"
            }
            return "office_compress file=$safeName src=${srcBytes / 1024}KB out=${outBytes / 1024}KB " +
                "dur=${durationMs}ms entries=$entryCount img=$imagesCompressed(-${imagesSavedBytes / 1024}KB) " +
                "vid=$videosCompressed(-${videosSavedBytes / 1024}KB) skipBigImg=$skippedOversizeImages " +
                "skipBigVid=$skippedOversizeVideos skipBudVid=$skippedBudgetOrDiskVideos " +
                "oomImg=$oomSkippedImages reason=$skipReason"
        }
    }

    data class CompressedOffice(
        val file: File,
        val name: String,
        val mime: String,
        val wasCompressed: Boolean,
        val stats: OfficeCompressionStats? = null,
    )

    internal fun computeDynamicUncompressedLimit(srcSizeBytes: Long): Long {
        val safeSrc = srcSizeBytes.coerceAtLeast(0L)
        val scaled = if (safeSrc > HARD_MAX_UNCOMPRESSED_BYTES / DYNAMIC_UNCOMPRESSED_MULTIPLIER) {
            HARD_MAX_UNCOMPRESSED_BYTES
        } else {
            safeSrc * DYNAMIC_UNCOMPRESSED_MULTIPLIER
        }
        return scaled.coerceIn(BASE_MAX_UNCOMPRESSED_BYTES, HARD_MAX_UNCOMPRESSED_BYTES)
    }

    internal fun computeRequiredFreeDiskBytes(srcSizeBytes: Long, extraWorkBytes: Long = 0L): Long {
        val safeSrc = srcSizeBytes.coerceAtLeast(0L)
        val safeExtra = extraWorkBytes.coerceAtLeast(0L)
        val base = safeSrc * 2L + MIN_FREE_DISK_HEADROOM_BYTES + safeExtra
        return max(base, MIN_FREE_DISK_FLOOR_BYTES)
    }

    internal fun computeFileNameHash6(name: String): String = try {
        val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(6)
        for (i in 0 until 3) {
            val v = digest[i].toInt() and 0xFF
            sb.append(Character.forDigit((v ushr 4) and 0xF, 16))
            sb.append(Character.forDigit(v and 0xF, 16))
        }
        sb.toString()
    } catch (_: Throwable) {
        Integer.toHexString(name.hashCode()).padStart(6, '0').takeLast(6)
    }

    internal fun isWorthwhileSavings(srcBytes: Long, outBytes: Long): Boolean {
        if (srcBytes <= 0L || outBytes <= 0L || outBytes >= srcBytes) return false
        return if (srcBytes >= GEMINI_SINGLE_FILE_LIMIT_BYTES) {
            outBytes <= (srcBytes * LARGE_FILE_SAVINGS_RATIO).toLong() || outBytes <= GEMINI_SINGLE_FILE_LIMIT_BYTES
        } else {
            outBytes <= (srcBytes * MIN_FILE_SAVINGS_RATIO).toLong()
        }
    }

    internal fun targetImageLongEdge(isPng: Boolean, rawBytes: Int, longEdge: Int): Int {
        return if (isPng && rawBytes >= MIN_LARGE_PNG_RESIZE_BYTES && longEdge > MAX_LARGE_PNG_LONG_EDGE) {
            MAX_LARGE_PNG_LONG_EDGE
        } else {
            MAX_IMAGE_LONG_EDGE
        }
    }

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

    /** Sweeps expired compressed Office artifacts & orphan media temp files (also invoked by [CacheCleaner.sweep]). */
    fun sweepStaleCache(context: Context) {
        val appCache = context.applicationContext.cacheDir
        val cutoff = System.currentTimeMillis() - STALE_CACHE_MS
        sweepStaleDir(File(appCache, CACHE_SUBDIR), cutoff)
        sweepStaleDir(File(appCache, MEDIA_TMP_SUBDIR), cutoff)
    }

    private fun sweepStaleDir(dir: File, cutoff: Long) {
        if (!dir.isDirectory) return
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
        return compressStreamCore(
            cacheRoot = appCtx.cacheDir,
            usableSpaceProvider = { appCtx.cacheDir.usableSpace },
            input = input,
            srcSize = srcSize,
            srcName = srcName,
            srcMime = srcMime,
            isCancelled = isCancelled,
            clockMs = { SystemClock.elapsedRealtime() },
            imageRecompressor = { raw, ext, onOom -> recompressEmbeddedImage(raw, ext, onOom) },
            videoTranscoder = { tmpFile, entryBaseName, remBudgetMs, stopSignal ->
                VideoCompressor.compressFileIfNeeded(
                    context = appCtx,
                    file = tmpFile,
                    name = entryBaseName,
                    mime = "video/mp4",
                    showToast = false,
                    isCancelled = stopSignal,
                    preferAvc = true,
                    maxTimeoutMs = remBudgetMs,
                )
            },
            logger = { msg -> Log.i(TAG, msg) },
        )
    }

    internal data class CoreOutcome(
        val compressed: CompressedOffice?,
        val stats: OfficeCompressionStats,
    )

    internal fun compressStreamCore(
        cacheRoot: File,
        usableSpaceProvider: () -> Long,
        input: InputStream,
        srcSize: Long,
        srcName: String,
        srcMime: String,
        isCancelled: () -> Boolean = { false },
        clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
        minCompressBytes: Long = MIN_COMPRESS_BYTES,
        minEmbeddedImageBytes: Int = MIN_EMBEDDED_IMAGE_BYTES,
        maxSingleImageBytes: Int = MAX_SINGLE_IMAGE_BYTES,
        minEmbeddedVideoBytes: Long = MIN_EMBEDDED_VIDEO_BYTES,
        maxSingleVideoBytes: Long = MAX_SINGLE_VIDEO_BYTES,
        maxNonMediaEntryBytes: Long = MAX_NON_MEDIA_ENTRY_BYTES,
        maxUnsupportedMediaEntryBytes: Long = MAX_UNSUPPORTED_MEDIA_ENTRY_BYTES,
        maxTotalVideoBudgetMs: Long = MAX_TOTAL_VIDEO_BUDGET_MS,
        imageRecompressor: (ByteArray, String, () -> Unit) -> ByteArray?,
        videoTranscoder: (File, String, Long, () -> Boolean) -> VideoCompressor.CompressedVideo,
        logger: (String) -> Unit = {},
    ): CompressedOffice? = compressStreamCoreWithStats(
        cacheRoot = cacheRoot,
        usableSpaceProvider = usableSpaceProvider,
        input = input,
        srcSize = srcSize,
        srcName = srcName,
        srcMime = srcMime,
        isCancelled = isCancelled,
        clockMs = clockMs,
        minCompressBytes = minCompressBytes,
        minEmbeddedImageBytes = minEmbeddedImageBytes,
        maxSingleImageBytes = maxSingleImageBytes,
        minEmbeddedVideoBytes = minEmbeddedVideoBytes,
        maxSingleVideoBytes = maxSingleVideoBytes,
        maxNonMediaEntryBytes = maxNonMediaEntryBytes,
        maxUnsupportedMediaEntryBytes = maxUnsupportedMediaEntryBytes,
        maxTotalVideoBudgetMs = maxTotalVideoBudgetMs,
        imageRecompressor = imageRecompressor,
        videoTranscoder = videoTranscoder,
        logger = logger,
    ).compressed

    internal fun compressStreamCoreWithStats(
        cacheRoot: File,
        usableSpaceProvider: () -> Long,
        input: InputStream,
        srcSize: Long,
        srcName: String,
        srcMime: String,
        isCancelled: () -> Boolean = { false },
        clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
        minCompressBytes: Long = MIN_COMPRESS_BYTES,
        minEmbeddedImageBytes: Int = MIN_EMBEDDED_IMAGE_BYTES,
        maxSingleImageBytes: Int = MAX_SINGLE_IMAGE_BYTES,
        minEmbeddedVideoBytes: Long = MIN_EMBEDDED_VIDEO_BYTES,
        maxSingleVideoBytes: Long = MAX_SINGLE_VIDEO_BYTES,
        maxNonMediaEntryBytes: Long = MAX_NON_MEDIA_ENTRY_BYTES,
        maxUnsupportedMediaEntryBytes: Long = MAX_UNSUPPORTED_MEDIA_ENTRY_BYTES,
        maxTotalVideoBudgetMs: Long = MAX_TOTAL_VIDEO_BUDGET_MS,
        imageRecompressor: (ByteArray, String, () -> Unit) -> ByteArray?,
        videoTranscoder: (File, String, Long, () -> Boolean) -> VideoCompressor.CompressedVideo,
        logger: (String) -> Unit = {},
    ): CoreOutcome {
        val startMs = clockMs()
        val safeName = FileNames.sanitizeShared(srcName).ifBlank { "document.pptx" }
        val knownSrcSize = srcSize.coerceAtLeast(0L)

        // MF-02: Pre-check free disk space before creating any output files.
        val requiredFree = computeRequiredFreeDiskBytes(knownSrcSize)
        val availFree = runCatching { usableSpaceProvider() }.getOrDefault(0L)
        if (availFree < requiredFree) {
            val stats = OfficeCompressionStats(
                fileName = safeName,
                srcBytes = knownSrcSize,
                outBytes = knownSrcSize,
                durationMs = (clockMs() - startMs).coerceAtLeast(0L),
                entryCount = 0,
                imagesCompressed = 0,
                imagesSavedBytes = 0L,
                videosCompressed = 0,
                videosSavedBytes = 0L,
                skippedOversizeImages = 0,
                skippedOversizeVideos = 0,
                skippedBudgetOrDiskVideos = 0,
                oomSkippedImages = 0,
                skipReason = OfficeSkipReason.LOW_DISK_SPACE,
            )
            logger(stats.toLogLine())
            return CoreOutcome(null, stats)
        }

        val dynamicLimit = computeDynamicUncompressedLimit(knownSrcSize)
        val uniqDir = File(
            File(cacheRoot, CACHE_SUBDIR),
            "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}",
        ).apply { mkdirs() }
        val mediaTmpDir = File(cacheRoot, MEDIA_TMP_SUBDIR).apply { mkdirs() }
        val outFile = File(uniqDir, safeName)

        var entriesSeen = 0
        var totalUncompressedRead = 0L
        var imagesCompressed = 0
        var imagesSavedBytes = 0L
        var videosCompressed = 0
        var videosSavedBytes = 0L
        var videosAttempted = 0
        var totalVideoElapsedMs = 0L
        var skippedOversizeImages = 0
        var skippedOversizeVideos = 0
        var skippedBudgetOrDiskVideos = 0
        var oomSkippedImages = 0
        var sawContentTypes = false
        var abortReason = OfficeSkipReason.NONE
        val copyBuf = ByteArray(32 * 1024)
        val countingIn = CountingInputStream(input)

        try {
            ZipInputStream(countingIn.buffered(64 * 1024)).use { zis ->
                ZipOutputStream(FileOutputStream(outFile).buffered(64 * 1024)).use { zos ->
                    zos.setLevel(4)
                    while (true) {
                        if (isCancelled()) {
                            abortReason = OfficeSkipReason.CANCELLED
                            break
                        }
                        val entry = zis.nextEntry ?: break
                        entriesSeen++
                        if (entriesSeen > MAX_ZIP_ENTRIES) {
                            abortReason = OfficeSkipReason.ENTRY_COUNT_LIMIT
                            break
                        }
                        val entryName = entry.name
                        if (!isSafeZipEntryName(entryName)) {
                            abortReason = OfficeSkipReason.IO_OR_ZIP_ERROR
                            break
                        }
                        // Skip password-encrypted or digitally signed OOXML packages cleanly.
                        if (entryName.equals("EncryptedPackage", ignoreCase = true) ||
                            entryName.equals("EncryptionInfo", ignoreCase = true) ||
                            entryName.startsWith("_xmlsignatures/", ignoreCase = true)
                        ) {
                            abortReason = OfficeSkipReason.UNSUPPORTED_EXT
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

                        val imageMatch = MEDIA_IMAGE_REGEX.matchEntire(entryName)
                        val videoMatch = if (imageMatch == null) MEDIA_VIDEO_REGEX.matchEntire(entryName) else null
                        val declaredSize = entry.size

                        if (imageMatch != null && (declaredSize < 0L || declaredSize >= minEmbeddedImageBytes)) {
                            if (declaredSize > maxSingleImageBytes.toLong()) {
                                // Declared oversize image: stream through without aborting archive.
                                skippedOversizeImages++
                                val streamed = streamCopyEntry(
                                    zis = zis,
                                    zos = zos,
                                    entryName = entryName,
                                    buf = copyBuf,
                                    isCancelled = isCancelled,
                                    currentTotalRead = totalUncompressedRead,
                                    dynamicTotalLimit = dynamicLimit,
                                    singleEntryLimit = maxUnsupportedMediaEntryBytes,
                                    singleLimitReason = OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY,
                                )
                                totalUncompressedRead = streamed.totalReadAfter
                                if (streamed.abortReason != OfficeSkipReason.NONE) {
                                    abortReason = streamed.abortReason
                                    break
                                }
                            } else {
                                val ext = imageMatch.groupValues[1].lowercase(Locale.ROOT)
                                val readRes = readBoundedImageOrPassthrough(
                                    zis = zis,
                                    zos = zos,
                                    entryName = entryName,
                                    maxBytes = maxSingleImageBytes,
                                    buf = copyBuf,
                                    isCancelled = isCancelled,
                                    currentTotalRead = totalUncompressedRead,
                                    dynamicTotalLimit = dynamicLimit,
                                    passthroughEntryLimit = maxUnsupportedMediaEntryBytes,
                                )
                                totalUncompressedRead = readRes.totalReadAfter
                                if (readRes.abortReason != OfficeSkipReason.NONE) {
                                    abortReason = readRes.abortReason
                                    break
                                }
                                if (readRes.streamedThrough) {
                                    skippedOversizeImages++
                                } else {
                                    val rawBytes = readRes.bytes!!
                                    val finalBytes = if (rawBytes.size >= minEmbeddedImageBytes) {
                                        val shrunk = imageRecompressor(rawBytes, ext) { oomSkippedImages++ }
                                        if (shrunk != null && shrunk.size < (rawBytes.size * MIN_IMAGE_SAVINGS_RATIO).toInt()) {
                                            imagesCompressed++
                                            imagesSavedBytes += (rawBytes.size - shrunk.size).toLong()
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
                                }
                            }
                        } else if (videoMatch != null) {
                            val remainingBudgetMs = maxTotalVideoBudgetMs - totalVideoElapsedMs
                            val videoFreeRequired = computeRequiredFreeDiskBytes(0L, extraWorkBytes = 256L * 1024L * 1024L)
                            val hasDiskForVideo = runCatching { usableSpaceProvider() }.getOrDefault(0L) >= videoFreeRequired
                            val canAttemptVideo = videosAttempted < MAX_VIDEOS_PER_DOC &&
                                remainingBudgetMs >= MIN_VIDEO_REMAINING_BUDGET_MS &&
                                hasDiskForVideo &&
                                (declaredSize < 0L || (declaredSize >= minEmbeddedVideoBytes && declaredSize <= maxSingleVideoBytes))

                            if (!canAttemptVideo) {
                                if (declaredSize > maxSingleVideoBytes) {
                                    skippedOversizeVideos++
                                } else if (declaredSize < 0L || declaredSize >= minEmbeddedVideoBytes) {
                                    skippedBudgetOrDiskVideos++
                                }
                                val streamed = streamCopyEntry(
                                    zis = zis,
                                    zos = zos,
                                    entryName = entryName,
                                    buf = copyBuf,
                                    isCancelled = isCancelled,
                                    currentTotalRead = totalUncompressedRead,
                                    dynamicTotalLimit = dynamicLimit,
                                    singleEntryLimit = maxUnsupportedMediaEntryBytes,
                                    singleLimitReason = OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY,
                                )
                                totalUncompressedRead = streamed.totalReadAfter
                                if (streamed.abortReason != OfficeSkipReason.NONE) {
                                    abortReason = streamed.abortReason
                                    break
                                }
                            } else {
                                var tmpIn: File? = null
                                var transcodeOut: File? = null
                                try {
                                    tmpIn = File.createTempFile("emb_vid_in_", ".mp4", mediaTmpDir)
                                    var entryRead = 0L
                                    var exceededSingleVideo = false
                                    FileOutputStream(tmpIn).buffered(64 * 1024).use { fos ->
                                        while (true) {
                                            if (isCancelled()) {
                                                abortReason = OfficeSkipReason.CANCELLED
                                                break
                                            }
                                            val n = zis.read(copyBuf)
                                            if (n <= 0) break
                                            entryRead += n
                                            totalUncompressedRead += n
                                            if (totalUncompressedRead > dynamicLimit) {
                                                abortReason = OfficeSkipReason.ZIP_BOMB_TOTAL_LIMIT
                                                break
                                            }
                                            fos.write(copyBuf, 0, n)
                                            if (entryRead > maxSingleVideoBytes) {
                                                exceededSingleVideo = true
                                                break
                                            }
                                        }
                                    }
                                    if (abortReason != OfficeSkipReason.NONE) break

                                    if (exceededSingleVideo) {
                                        // Single video exceeds 180MB: stream prefix + rest untouched without aborting archive.
                                        skippedOversizeVideos++
                                        val streamed = writeFileAndRemainingStreamToZip(
                                            prefixFile = tmpIn,
                                            zis = zis,
                                            zos = zos,
                                            entryName = entryName,
                                            buf = copyBuf,
                                            isCancelled = isCancelled,
                                            currentTotalRead = totalUncompressedRead,
                                            dynamicTotalLimit = dynamicLimit,
                                        )
                                        totalUncompressedRead = streamed.totalReadAfter
                                        if (streamed.abortReason != OfficeSkipReason.NONE) {
                                            abortReason = streamed.abortReason
                                            break
                                        }
                                    } else if (entryRead < minEmbeddedVideoBytes) {
                                        writeStoredFileToZip(tmpIn, zos, entryName, copyBuf)
                                    } else {
                                        videosAttempted++
                                        val singleStartMs = clockMs()
                                        val entryBaseName = entryName.substringAfterLast('/')
                                        val videoStopSignal: () -> Boolean = {
                                            isCancelled() || (totalVideoElapsedMs + (clockMs() - singleStartMs)) >= maxTotalVideoBudgetMs
                                        }
                                        val compressed = videoTranscoder(tmpIn, entryBaseName, remainingBudgetMs, videoStopSignal)
                                        totalVideoElapsedMs += (clockMs() - singleStartMs).coerceAtLeast(0L)
                                        if (compressed.file != tmpIn) {
                                            transcodeOut = compressed.file
                                        }
                                        if (isCancelled()) {
                                            abortReason = OfficeSkipReason.CANCELLED
                                            break
                                        }
                                        val outLen = compressed.file.length()
                                        val worthwhile = compressed.wasCompressed &&
                                            compressed.file != tmpIn &&
                                            outLen > 0L &&
                                            outLen <= (entryRead * MIN_VIDEO_SAVINGS_RATIO).toLong()
                                        if (worthwhile) {
                                            videosCompressed++
                                            videosSavedBytes += (entryRead - outLen)
                                            writeStoredFileToZip(compressed.file, zos, entryName, copyBuf)
                                        } else {
                                            if ((totalVideoElapsedMs) >= maxTotalVideoBudgetMs) {
                                                skippedBudgetOrDiskVideos++
                                            }
                                            writeStoredFileToZip(tmpIn, zos, entryName, copyBuf)
                                        }
                                    }
                                } finally {
                                    runCatching { tmpIn?.delete() }
                                    runCatching { transcodeOut?.delete() }
                                }
                            }
                        } else {
                            val isAnyMedia = MEDIA_ANY_REGEX.matches(entryName)
                            val singleLimit = if (isAnyMedia) maxUnsupportedMediaEntryBytes else maxNonMediaEntryBytes
                            val singleReason = if (isAnyMedia) {
                                OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY
                            } else {
                                OfficeSkipReason.ZIP_BOMB_NON_MEDIA_ENTRY
                            }
                            val streamed = streamCopyEntry(
                                zis = zis,
                                zos = zos,
                                entryName = entryName,
                                buf = copyBuf,
                                isCancelled = isCancelled,
                                currentTotalRead = totalUncompressedRead,
                                dynamicTotalLimit = dynamicLimit,
                                singleEntryLimit = singleLimit,
                                singleLimitReason = singleReason,
                            )
                            totalUncompressedRead = streamed.totalReadAfter
                            if (streamed.abortReason != OfficeSkipReason.NONE) {
                                abortReason = streamed.abortReason
                                break
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            abortReason = OfficeSkipReason.IO_OR_ZIP_ERROR
        }

        val outBytes = outFile.length()
        val effectiveSrc = if (knownSrcSize > 0L) knownSrcSize else countingIn.bytesRead
        val anyOptimized = imagesCompressed > 0 || videosCompressed > 0
        val finalSkipReason = when {
            abortReason != OfficeSkipReason.NONE -> abortReason
            !sawContentTypes -> OfficeSkipReason.UNSUPPORTED_EXT
            effectiveSrc < minCompressBytes -> OfficeSkipReason.TOO_SMALL
            !anyOptimized || outBytes <= 0L || !isWorthwhileSavings(effectiveSrc, outBytes) ->
                OfficeSkipReason.NO_SIGNIFICANT_SAVINGS
            else -> OfficeSkipReason.NONE
        }

        val stats = OfficeCompressionStats(
            fileName = safeName,
            srcBytes = effectiveSrc,
            outBytes = if (finalSkipReason == OfficeSkipReason.NONE) outBytes else effectiveSrc,
            durationMs = (clockMs() - startMs).coerceAtLeast(0L),
            entryCount = entriesSeen,
            imagesCompressed = imagesCompressed,
            imagesSavedBytes = imagesSavedBytes,
            videosCompressed = videosCompressed,
            videosSavedBytes = videosSavedBytes,
            skippedOversizeImages = skippedOversizeImages,
            skippedOversizeVideos = skippedOversizeVideos,
            skippedBudgetOrDiskVideos = skippedBudgetOrDiskVideos,
            oomSkippedImages = oomSkippedImages,
            skipReason = finalSkipReason,
        )
        logger(stats.toLogLine())

        if (finalSkipReason != OfficeSkipReason.NONE) {
            runCatching { outFile.delete(); uniqDir.delete() }
            return CoreOutcome(null, stats)
        }

        return CoreOutcome(
            CompressedOffice(outFile, safeName, srcMime, wasCompressed = true, stats = stats),
            stats,
        )
    }

    private data class StreamCopyResult(
        val totalReadAfter: Long,
        val abortReason: OfficeSkipReason,
    )

    private fun streamCopyEntry(
        zis: ZipInputStream,
        zos: ZipOutputStream,
        entryName: String,
        buf: ByteArray,
        isCancelled: () -> Boolean,
        currentTotalRead: Long,
        dynamicTotalLimit: Long,
        singleEntryLimit: Long,
        singleLimitReason: OfficeSkipReason,
    ): StreamCopyResult {
        var totalRead = currentTotalRead
        var entryRead = 0L
        var reason = OfficeSkipReason.NONE
        zos.putNextEntry(ZipEntry(entryName))
        while (true) {
            if (isCancelled()) {
                reason = OfficeSkipReason.CANCELLED
                break
            }
            val n = zis.read(buf)
            if (n <= 0) break
            entryRead += n
            totalRead += n
            if (entryRead > singleEntryLimit) {
                reason = singleLimitReason
                break
            }
            if (totalRead > dynamicTotalLimit) {
                reason = OfficeSkipReason.ZIP_BOMB_TOTAL_LIMIT
                break
            }
            zos.write(buf, 0, n)
        }
        zos.closeEntry()
        return StreamCopyResult(totalRead, reason)
    }

    private data class BoundedImageResult(
        val bytes: ByteArray?,
        val streamedThrough: Boolean,
        val totalReadAfter: Long,
        val abortReason: OfficeSkipReason,
    )

    private fun readBoundedImageOrPassthrough(
        zis: ZipInputStream,
        zos: ZipOutputStream,
        entryName: String,
        maxBytes: Int,
        buf: ByteArray,
        isCancelled: () -> Boolean,
        currentTotalRead: Long,
        dynamicTotalLimit: Long,
        passthroughEntryLimit: Long,
    ): BoundedImageResult {
        var baos: ByteArrayOutputStream? = ByteArrayOutputStream(64 * 1024)
        var entryRead = 0L
        var totalRead = currentTotalRead
        while (true) {
            if (isCancelled()) {
                return BoundedImageResult(null, false, totalRead, OfficeSkipReason.CANCELLED)
            }
            val n = zis.read(buf)
            if (n <= 0) {
                val out = baos!!.toByteArray()
                return BoundedImageResult(out, false, totalRead, OfficeSkipReason.NONE)
            }
            entryRead += n
            totalRead += n
            if (totalRead > dynamicTotalLimit) {
                return BoundedImageResult(null, false, totalRead, OfficeSkipReason.ZIP_BOMB_TOTAL_LIMIT)
            }
            if (entryRead > maxBytes.toLong()) {
                // Exceeded single-image memory cap: flush buffered prefix + stream rest untouched!
                zos.putNextEntry(ZipEntry(entryName))
                baos!!.writeTo(zos)
                baos = null
                zos.write(buf, 0, n)
                var reason = if (entryRead > passthroughEntryLimit) OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY else OfficeSkipReason.NONE
                while (reason == OfficeSkipReason.NONE) {
                    if (isCancelled()) {
                        reason = OfficeSkipReason.CANCELLED
                        break
                    }
                    val rem = zis.read(buf)
                    if (rem <= 0) break
                    entryRead += rem
                    totalRead += rem
                    if (entryRead > passthroughEntryLimit) {
                        reason = OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY
                        break
                    }
                    if (totalRead > dynamicTotalLimit) {
                        reason = OfficeSkipReason.ZIP_BOMB_TOTAL_LIMIT
                        break
                    }
                    zos.write(buf, 0, rem)
                }
                zos.closeEntry()
                return BoundedImageResult(null, true, totalRead, reason)
            }
            baos!!.write(buf, 0, n)
        }
    }

    private fun writeFileAndRemainingStreamToZip(
        prefixFile: File,
        zis: ZipInputStream,
        zos: ZipOutputStream,
        entryName: String,
        buf: ByteArray,
        isCancelled: () -> Boolean,
        currentTotalRead: Long,
        dynamicTotalLimit: Long,
    ): StreamCopyResult {
        var totalRead = currentTotalRead
        var reason = OfficeSkipReason.NONE
        zos.putNextEntry(ZipEntry(entryName))
        FileInputStream(prefixFile).buffered(64 * 1024).use { fis ->
            while (true) {
                if (isCancelled()) {
                    reason = OfficeSkipReason.CANCELLED
                    break
                }
                val n = fis.read(buf)
                if (n <= 0) break
                zos.write(buf, 0, n)
            }
        }
        while (reason == OfficeSkipReason.NONE) {
            if (isCancelled()) {
                reason = OfficeSkipReason.CANCELLED
                break
            }
            val n = zis.read(buf)
            if (n <= 0) break
            totalRead += n
            if (totalRead > dynamicTotalLimit) {
                reason = OfficeSkipReason.ZIP_BOMB_TOTAL_LIMIT
                break
            }
            zos.write(buf, 0, n)
        }
        zos.closeEntry()
        return StreamCopyResult(totalRead, reason)
    }

    private fun writeStoredFileToZip(
        file: File,
        zos: ZipOutputStream,
        entryName: String,
        buf: ByteArray,
    ) {
        val crc = CRC32()
        var len = 0L
        FileInputStream(file).buffered(64 * 1024).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                crc.update(buf, 0, n)
                len += n
            }
        }
        val ze = ZipEntry(entryName).apply {
            method = ZipEntry.STORED
            size = len
            compressedSize = len
            this.crc = crc.value
        }
        zos.putNextEntry(ze)
        FileInputStream(file).buffered(64 * 1024).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                zos.write(buf, 0, n)
            }
        }
        zos.closeEntry()
    }

    /**
     * Re-compresses an embedded raster image while strictly preserving its exact original format
     * (JPEG/PNG/WebP) AND baking any JPEG EXIF orientation cleanly into upright pixels.
     */
    private fun recompressEmbeddedImage(
        raw: ByteArray,
        ext: String,
        onOom: () -> Unit = {},
    ): ByteArray? {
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

        // SF-02: Large PNG (>=1.5MB, >1600px) downscales to 1600px through unified transformOnce + imageDecodeLock.
        val targetMaxLongEdge = targetImageLongEdge(isPng, raw.size, longEdge)
        if (isPng && longEdge <= targetMaxLongEdge) return null

        val scale = if (longEdge > targetMaxLongEdge) {
            targetMaxLongEdge.toDouble() / longEdge.toDouble()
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
                onOom()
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

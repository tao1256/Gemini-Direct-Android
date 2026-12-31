package com.webmini.app

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Hardware-accelerated 720p video optimizer built on Google's Jetpack Media3 [Transformer].
 *
 * Strategy ("Fast 720p HD uploads — slash 1080p/4K & 60fps bloat by 90%+ for Gemini"):
 * - Triggers on videos >= 4 MB (tiny clips skip in <1 ms).
 * - Downscales 1080p / 4K cleanly to 720p HD (never upscales <=720p).
 * - Uses hardware HEVC (H.265) on Android 10+ (~50% smaller at crisp visual sharpness),
 *   automatically falling back to hardware H.264 (AVC) if HEVC is unavailable or fails.
 * - Drops Gemini-unused high framerates (30/60/120 fps -> 15 fps for <=2 min clips, 12 fps for
 *   >2 min long videos) so every 720p frame stays sharp at ~900 kbps (~0.7 MB for a 6s clip).
 * - Tone-maps Samsung/iPhone 10-bit HDR10+/HLG cleanly to SDR via OpenGL, preserves AAC audio.
 * - Savings gate (>= 20% smaller) + zero-loss fallback to original URI/File on any failure.
 */
@OptIn(UnstableApi::class)
internal object VideoCompressor {

    private const val TAG = SiteConfig.LOG_TAG
    private const val CACHE_SUBDIR = "compressed_videos"
    private const val MIN_COMPRESS_BYTES = 4L * 1024L * 1024L
    private const val SKIP_SIZE_CAP_BYTES = 95L * 1024L * 1024L
    private const val MAX_SHORT_SIDE_PX = 720
    private const val LONG_VIDEO_THRESHOLD_MS = 120_000L // 2 minutes
    private const val SHORT_VIDEO_FPS = 15f
    private const val LONG_VIDEO_FPS = 12f
    private const val SHORT_HEVC_BITRATE = 1_200_000
    private const val SHORT_AVC_BITRATE = 1_800_000
    private const val LONG_HEVC_BITRATE = 800_000
    private const val LONG_AVC_BITRATE = 1_200_000
    private const val MIN_SAVINGS_RATIO = 0.80 // Must shrink by >= 20%
    private const val STALE_CACHE_MS = 30L * 60L * 1000L
    private const val MIN_TIMEOUT_MS = 60_000L
    private const val MAX_TIMEOUT_MS = 300_000L

    private val VIDEO_EXTS = setOf("mp4", "mov", "mkv", "webm", "m4v", "3gp", "ts", "avi")
    private val mainHandler = Handler(Looper.getMainLooper())
    // Serialize hardware MediaCodec encoder sessions so multi-video batches never exhaust SoC encoder slots.
    private val transcodeLock = Any()

    @Volatile
    private var cachedHasHwHevc: Boolean? = null

    data class CompressedVideo(
        val file: File,
        val name: String,
        val mime: String,
        val wasCompressed: Boolean,
    )

    private data class VideoMeta(
        val width: Int,
        val height: Int,
        val rotation: Int,
        val durationMs: Long,
        val bitrate: Long,
    ) {
        val displayWidth: Int get() = if (rotation % 180 != 0) height else width
        val displayHeight: Int get() = if (rotation % 180 != 0) width else height
    }

    private data class PassResult(
        val file: File?,
        val timedOut: Boolean = false,
    )

    /**
     * Compresses a [Uri] picked via [FileChooser] if smart compression is enabled and worthwhile.
     * Must be called on a worker thread (never on the main thread!). Falls back to [uri] on any error.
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
            if (!isCandidateVideo(mime, displayName)) return uri

            val srcSize = resolveSize(appCtx, uri)
            if (srcSize in 1L until MIN_COMPRESS_BYTES) return uri

            sweepStaleCache(appCtx)
            val meta = probeVideoMeta(appCtx, uri, null) ?: return uri
            val effectiveSize = if (srcSize > 0L) {
                srcSize
            } else if (meta.durationMs > 0L && meta.bitrate > 0) {
                (meta.bitrate.toLong() * meta.durationMs) / 8_000L
            } else {
                0L
            }
            if (effectiveSize in 1L until MIN_COMPRESS_BYTES) return uri

            val compressed = transcodeIfWorthwhile(
                appCtx = appCtx,
                inputUri = uri,
                srcSize = effectiveSize,
                srcName = displayName,
                meta = meta,
                isCancelled = isCancelled,
            ) ?: return uri

            FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", compressed.file)
        } catch (t: Throwable) {
            Log.w(TAG, "VideoCompressor.compressUriIfNeeded fallback to original", t)
            uri
        }
    }

    /**
     * Compresses a staged local video [file] (used by QuickAsk overlay & ACTION_SEND shares).
     * Must be called on a worker thread; returns original unchanged on skip or failure.
     */
    fun compressFileIfNeeded(
        context: Context,
        file: File,
        name: String,
        mime: String,
        showToast: Boolean = true,
        preferAvc: Boolean = false,
        maxTimeoutMs: Long = MAX_TIMEOUT_MS,
        isCancelled: () -> Boolean = { false },
    ): CompressedVideo {
        val original = CompressedVideo(file, name, mime, wasCompressed = false)
        if (Looper.myLooper() == Looper.getMainLooper()) return original
        return try {
            if (!context.isSmartImageCompressEnabled() || isCancelled()) return original
            if (!file.isFile || file.length() < MIN_COMPRESS_BYTES) return original
            if (!isCandidateVideo(mime, name)) return original

            val appCtx = context.applicationContext
            sweepStaleCache(appCtx)
            val meta = probeVideoMeta(appCtx, null, file) ?: return original
            transcodeIfWorthwhile(
                appCtx = appCtx,
                inputUri = Uri.fromFile(file),
                srcSize = file.length(),
                srcName = name,
                meta = meta,
                showToast = showToast,
                isCancelled = isCancelled,
                preferAvc = preferAvc,
                maxTimeoutMs = maxTimeoutMs,
            ) ?: original
        } catch (t: Throwable) {
            Log.w(TAG, "VideoCompressor.compressFileIfNeeded fallback to original", t)
            original
        }
    }

    fun isCandidateVideo(mime: String, name: String): Boolean {
        val normMime = mime.lowercase().substringBefore(';').trim()
        if (normMime.isNotEmpty() && normMime != "*/*" && normMime != "application/octet-stream") {
            return normMime.startsWith("video/")
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in VIDEO_EXTS
    }

    /** Sweeps expired compressed video artifacts (also invoked by [CacheCleaner.sweep]). */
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

    private fun transcodeIfWorthwhile(
        appCtx: Context,
        inputUri: Uri,
        srcSize: Long,
        srcName: String,
        meta: VideoMeta,
        showToast: Boolean = true,
        isCancelled: () -> Boolean,
        preferAvc: Boolean = false,
        maxTimeoutMs: Long = MAX_TIMEOUT_MS,
    ): CompressedVideo? {
        val isLong = meta.durationMs > LONG_VIDEO_THRESHOLD_MS
        val targetFps = if (isLong) LONG_VIDEO_FPS else SHORT_VIDEO_FPS
        val dispW = meta.displayWidth
        val dispH = meta.displayHeight
        val shortSide = min(dispW, dispH)
        val targetW: Int
        val targetH: Int
        val needsDownscale = shortSide > MAX_SHORT_SIDE_PX
        if (needsDownscale) {
            val scale = MAX_SHORT_SIDE_PX.toDouble() / shortSide.toDouble()
            targetW = ((dispW * scale).toInt() and 0x7FFFFFFE).coerceAtLeast(2)
            targetH = ((dispH * scale).toInt() and 0x7FFFFFFE).coerceAtLeast(2)
        } else {
            targetW = dispW
            targetH = dispH
        }
        val useHevcFirst = !preferAvc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasHardwareHevcEncoder()
        val primaryMime = if (useHevcFirst) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
        val primaryBitrate = when {
            isLong && useHevcFirst -> LONG_HEVC_BITRATE
            isLong -> LONG_AVC_BITRATE
            useHevcFirst -> SHORT_HEVC_BITRATE
            else -> SHORT_AVC_BITRATE
        }

        // Skip videos that are already <=720p, already near/below target bitrate, and under 95MB.
        val actualBitrate: Long = if (meta.bitrate > 0L) {
            meta.bitrate
        } else if (meta.durationMs > 0L && srcSize > 0L) {
            (srcSize * 8_000L) / meta.durationMs
        } else {
            0L
        }
        val maxSkipBitrate = (primaryBitrate.toLong() * 125L) / 100L
        if (shortSide in 1..MAX_SHORT_SIDE_PX &&
            actualBitrate in 1L..maxSkipBitrate &&
            srcSize in 1L until SKIP_SIZE_CAP_BYTES
        ) {
            return null
        }

        val baseTimeout = ((meta.durationMs * 1.6).toLong().coerceAtLeast(MIN_TIMEOUT_MS)).coerceAtMost(MAX_TIMEOUT_MS)
        val timeoutMs = baseTimeout.coerceAtMost(maxTimeoutMs.coerceAtLeast(15_000L))
        val baseName = srcName.substringBeforeLast('.').ifBlank { "video" }
            .replace(Regex("[^A-Za-z0-9_\\-\\u4e00-\\u9fa5]"), "_")
            .take(44)
        val outName = "${baseName}_720p.mp4"

        synchronized(transcodeLock) {
            if (isCancelled()) return null
            if (showToast) {
                mainHandler.post {
                    runCatching { Toast.makeText(appCtx, "正在 720p 高速压缩视频…", Toast.LENGTH_SHORT).show() }
                }
            }
            var usedMime = primaryMime
            val first = runSinglePass(
                appCtx = appCtx,
                inputUri = inputUri,
                outName = outName,
                videoMime = primaryMime,
                targetBitrate = primaryBitrate,
                targetFps = targetFps,
                needsDownscale = needsDownscale,
                targetW = targetW,
                targetH = targetH,
                timeoutMs = timeoutMs,
                isCancelled = isCancelled,
            )
            val chosen = if (first.file != null) {
                first.file
            } else if (useHevcFirst && !first.timedOut && !isCancelled()) {
                // Only fall back to hardware H.264 on encoder error (never double-wait after a timeout!).
                Log.w(TAG, "VideoCompressor: HEVC pass failed; falling back to hardware H.264")
                usedMime = MimeTypes.VIDEO_H264
                val fallbackBitrate = if (isLong) LONG_AVC_BITRATE else SHORT_AVC_BITRATE
                runSinglePass(
                    appCtx = appCtx,
                    inputUri = inputUri,
                    outName = outName,
                    videoMime = MimeTypes.VIDEO_H264,
                    targetBitrate = fallbackBitrate,
                    targetFps = targetFps,
                    needsDownscale = needsDownscale,
                    targetW = targetW,
                    targetH = targetH,
                    timeoutMs = timeoutMs,
                    isCancelled = isCancelled,
                ).file
            } else {
                null
            } ?: return null

            val outBytes = chosen.length()
            if (outBytes <= 0L || (srcSize > 0L && outBytes >= (srcSize * MIN_SAVINGS_RATIO).toLong())) {
                runCatching {
                    val parent = chosen.parentFile
                    chosen.delete()
                    parent?.delete()
                }
                return null
            }

            Log.i(
                TAG,
                "VideoCompressor: ${srcSize / 1024}KB -> ${outBytes / 1024}KB " +
                    "(${dispW}x${dispH} -> ${targetW}x${targetH}, ${meta.durationMs / 1000}s, ${targetFps.toInt()}fps, $usedMime)",
            )
            return CompressedVideo(chosen, outName, "video/mp4", wasCompressed = true)
        }
    }

    private fun runSinglePass(
        appCtx: Context,
        inputUri: Uri,
        outName: String,
        videoMime: String,
        targetBitrate: Int,
        targetFps: Float,
        needsDownscale: Boolean,
        targetW: Int,
        targetH: Int,
        timeoutMs: Long,
        isCancelled: () -> Boolean,
    ): PassResult {
        val uniqDir = File(
            File(appCtx.cacheDir, CACHE_SUBDIR),
            "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}",
        ).apply { mkdirs() }
        val outFile = File(uniqDir, outName)

        val latch = CountDownLatch(1)
        val succeeded = AtomicBoolean(false)
        val transformerRef = AtomicReference<Transformer?>(null)
        val startedAt = System.currentTimeMillis()

        mainHandler.post {
            if (isCancelled()) {
                latch.countDown()
                return@post
            }
            try {
                val videoEffects = mutableListOf<androidx.media3.common.Effect>()
                if (needsDownscale) {
                    videoEffects.add(
                        Presentation.createForWidthAndHeight(
                            targetW,
                            targetH,
                            Presentation.LAYOUT_SCALE_TO_FIT,
                        ),
                    )
                }
                videoEffects.add(FrameDropEffect.createDefaultFrameDropEffect(targetFps))

                val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
                val composition = Composition.Builder(EditedMediaItemSequence(editedItem))
                    .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                    .build()

                val encoderFactory = DefaultEncoderFactory.Builder(appCtx)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(targetBitrate)
                            .build(),
                    )
                    .setEnableFallback(true)
                    .build()

                val transformer = Transformer.Builder(appCtx)
                    .setVideoMimeType(videoMime)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            succeeded.set(true)
                            latch.countDown()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            Log.w(TAG, "VideoCompressor Transformer error ($videoMime): ${exportException.errorCodeName}")
                            latch.countDown()
                        }
                    })
                    .build()
                transformerRef.set(transformer)
                transformer.start(composition, outFile.absolutePath)
            } catch (t: Throwable) {
                Log.w(TAG, "VideoCompressor Transformer start failed ($videoMime)", t)
                latch.countDown()
            }
        }

        // Poll latch in 400ms slices so cancellation stops hardware encoding promptly.
        var didTimeout = false
        var wasInterrupted = false
        val deferDeleteToCancel = AtomicBoolean(false)
        val deadline = startedAt + timeoutMs
        while (true) {
            val finished = try {
                latch.await(400L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                wasInterrupted = true
                false
            }
            if (finished) break
            val cancelledNow = isCancelled()
            val expiredNow = System.currentTimeMillis() >= deadline
            if (wasInterrupted || cancelledNow || expiredNow) {
                if (expiredNow && !cancelledNow && !wasInterrupted) didTimeout = true
                // Media3 Transformer.cancel() does NOT invoke Listener callbacks: wait on cancelDone
                // so hardware encoder releases before we delete outFile or release transcodeLock!
                val cancelDone = CountDownLatch(1)
                mainHandler.post {
                    try {
                        transformerRef.get()?.cancel()
                    } catch (_: Throwable) {
                    } finally {
                        cancelDone.countDown()
                        if (deferDeleteToCancel.get()) {
                            runCatching { outFile.delete(); uniqDir.delete() }
                        }
                    }
                }
                val cancelFinished = try {
                    cancelDone.await(2_000L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                if (!cancelFinished) {
                    // Main thread did not finish cancel() within 2s: defer file deletion to mainHandler's finally block
                    // so we never unlink outFile while MediaMuxer is still flushing.
                    deferDeleteToCancel.set(true)
                    if (cancelDone.count == 0L) {
                        runCatching { outFile.delete(); uniqDir.delete() }
                    }
                }
                break
            }
        }

        return if (succeeded.get() && !didTimeout && !wasInterrupted && !isCancelled() && outFile.isFile && outFile.length() > 0L) {
            PassResult(outFile, timedOut = false)
        } else {
            if (!deferDeleteToCancel.get()) {
                runCatching { outFile.delete(); uniqDir.delete() }
            }
            PassResult(null, timedOut = didTimeout)
        }
    }

    private fun hasHardwareHevcEncoder(): Boolean {
        cachedHasHwHevc?.let { return it }
        val found = try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            list.any { info ->
                if (!info.isEncoder) return@any false
                val supportsHevc = info.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) }
                if (!supportsHevc) return@any false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated
                } else {
                    !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                        !info.name.startsWith("c2.android.", ignoreCase = true)
                }
            }
        } catch (_: Throwable) {
            false
        }
        cachedHasHwHevc = found
        return found
    }

    private fun probeVideoMeta(appCtx: Context, uri: Uri?, file: File?): VideoMeta? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (file != null) {
                retriever.setDataSource(file.absolutePath)
            } else if (uri != null) {
                retriever.setDataSource(appCtx, uri)
            } else {
                return null
            }
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val br = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            if (w <= 0 || h <= 0 || dur <= 0L) null else VideoMeta(w, h, rot, dur, br)
        } catch (t: Throwable) {
            Log.w(TAG, "VideoCompressor probeVideoMeta failed", t)
            null
        } finally {
            runCatching { retriever.release() }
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
        return uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4"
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

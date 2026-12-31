package com.webmini.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class OfficeCompressorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun buildZipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun makeRepeatingBytes(size: Int, seed: Int = 0x5A): ByteArray {
        val out = ByteArray(size)
        java.util.Random(seed.toLong()).nextBytes(out)
        return out
    }

    @Test
    fun dynamicZipBombLimit_andMediaPayloadBypassBlocked() {
        // 1. Verify dynamic ceiling math
        assertEquals(400L * 1024L * 1024L, OfficeCompressor.computeDynamicUncompressedLimit(1L * 1024L * 1024L))
        assertEquals(624L * 1024L * 1024L, OfficeCompressor.computeDynamicUncompressedLimit(156L * 1024L * 1024L))
        assertEquals(1_000L * 1024L * 1024L, OfficeCompressor.computeDynamicUncompressedLimit(250L * 1024L * 1024L))
        assertEquals(1_200L * 1024L * 1024L, OfficeCompressor.computeDynamicUncompressedLimit(500L * 1024L * 1024L))

        val cacheRoot = tempFolder.newFolder("cache_bomb")
        val contentTypes = "<Types/>".toByteArray()

        // 2. ppt/media/payload.bin exceeding unsupported media single-entry limit -> ZIP_BOMB_MEDIA_ENTRY
        val mediaBombZip = buildZipBytes(
            listOf(
                "[Content_Types].xml" to contentTypes,
                "ppt/media/payload.bin" to ByteArray(256 * 1024),
            ),
        )
        val mediaRes = OfficeCompressor.compressStreamCoreWithStats(
            cacheRoot = cacheRoot,
            usableSpaceProvider = { 2L * 1024L * 1024L * 1024L },
            input = ByteArrayInputStream(mediaBombZip),
            srcSize = mediaBombZip.size.toLong(),
            srcName = "bomb_media.pptx",
            srcMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            minCompressBytes = 1L,
            maxUnsupportedMediaEntryBytes = 64L * 1024L,
            imageRecompressor = { _, _, _ -> null },
            videoTranscoder = { f, n, _, _ -> VideoCompressor.CompressedVideo(f, n, "video/mp4", false) },
        )
        assertNull(mediaRes.compressed)
        assertEquals(OfficeCompressor.OfficeSkipReason.ZIP_BOMB_MEDIA_ENTRY, mediaRes.stats.skipReason)

        // 3. Non-media XML exceeding single-entry limit -> ZIP_BOMB_NON_MEDIA_ENTRY
        val xmlBombZip = buildZipBytes(
            listOf(
                "[Content_Types].xml" to contentTypes,
                "ppt/slides/slide1.xml" to ByteArray(128 * 1024),
            ),
        )
        val xmlRes = OfficeCompressor.compressStreamCoreWithStats(
            cacheRoot = cacheRoot,
            usableSpaceProvider = { 2L * 1024L * 1024L * 1024L },
            input = ByteArrayInputStream(xmlBombZip),
            srcSize = xmlBombZip.size.toLong(),
            srcName = "bomb_xml.pptx",
            srcMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            minCompressBytes = 1L,
            maxNonMediaEntryBytes = 64L * 1024L,
            imageRecompressor = { _, _, _ -> null },
            videoTranscoder = { f, n, _, _ -> VideoCompressor.CompressedVideo(f, n, "video/mp4", false) },
        )
        assertNull(xmlRes.compressed)
        assertEquals(OfficeCompressor.OfficeSkipReason.ZIP_BOMB_NON_MEDIA_ENTRY, xmlRes.stats.skipReason)
    }

    @Test
    fun lowDiskSpace_skipsSafelyWithoutTempLeak() {
        val cacheRoot = tempFolder.newFolder("cache_low_disk")
        val zipBytes = buildZipBytes(
            listOf(
                "[Content_Types].xml" to "<Types/>".toByteArray(),
                "ppt/media/image1.jpg" to makeRepeatingBytes(64 * 1024),
            ),
        )
        val res = OfficeCompressor.compressStreamCoreWithStats(
            cacheRoot = cacheRoot,
            usableSpaceProvider = { 64L * 1024L * 1024L }, // below 256 MB floor
            input = ByteArrayInputStream(zipBytes),
            srcSize = zipBytes.size.toLong(),
            srcName = "low_disk.pptx",
            srcMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            minCompressBytes = 1L,
            imageRecompressor = { _, _, _ -> null },
            videoTranscoder = { f, n, _, _ -> VideoCompressor.CompressedVideo(f, n, "video/mp4", false) },
        )
        assertNull(res.compressed)
        assertEquals(OfficeCompressor.OfficeSkipReason.LOW_DISK_SPACE, res.stats.skipReason)
        assertTrue(cacheRoot.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun videoBudgetExhausted_fallsBackSingleVideoWithoutAbortingArchive() {
        val cacheRoot = tempFolder.newFolder("cache_vid_budget")
        val vid1 = makeRepeatingBytes(80 * 1024, seed = 11)
        val vid2 = makeRepeatingBytes(80 * 1024, seed = 22)
        val movUntouched = makeRepeatingBytes(32 * 1024, seed = 33)
        val zipBytes = buildZipBytes(
            listOf(
                "[Content_Types].xml" to "<Types/>".toByteArray(),
                "ppt/media/media1.mp4" to vid1,
                "ppt/media/media2.mp4" to vid2,
                "ppt/media/media3.mov" to movUntouched,
            ),
        )

        var fakeNowMs = 1_000L
        var transcoderCalls = 0
        val res = OfficeCompressor.compressStreamCoreWithStats(
            cacheRoot = cacheRoot,
            usableSpaceProvider = { 2L * 1024L * 1024L * 1024L },
            input = ByteArrayInputStream(zipBytes),
            srcSize = zipBytes.size.toLong(),
            srcName = "courseware.pptx",
            srcMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            clockMs = { fakeNowMs },
            minCompressBytes = 1L,
            minEmbeddedVideoBytes = 16L * 1024L,
            maxTotalVideoBudgetMs = 180_000L,
            imageRecompressor = { _, _, _ -> null },
            videoTranscoder = { tmpIn, name, remBudgetMs, stopSignal ->
                transcoderCalls++
                assertTrue(remBudgetMs > 0L)
                if (transcoderCalls == 1) {
                    // First video succeeds in 160s and shrinks from 80KB to 20KB
                    fakeNowMs += 160_000L
                    val out = File.createTempFile("vid_out_", ".mp4", cacheRoot)
                    out.writeBytes(makeRepeatingBytes(20 * 1024, seed = 99))
                    VideoCompressor.CompressedVideo(out, name, "video/mp4", wasCompressed = true)
                } else {
                    // Second video exhausts remaining 20s budget -> stopSignal becomes true, returns original
                    fakeNowMs += 25_000L
                    assertTrue(stopSignal())
                    VideoCompressor.CompressedVideo(tmpIn, name, "video/mp4", wasCompressed = false)
                }
            },
        )

        assertNotNull(res.compressed)
        assertTrue(res.compressed!!.wasCompressed)
        assertEquals(OfficeCompressor.OfficeSkipReason.NONE, res.stats.skipReason)
        assertEquals(1, res.stats.videosCompressed)
        assertTrue(res.stats.videosSavedBytes > 0L)
        assertEquals(2, transcoderCalls)

        // Verify output archive preserves all entries, STORED method for videos, and .mov untouched
        ZipFile(res.compressed!!.file).use { zf ->
            val e1 = zf.getEntry("ppt/media/media1.mp4")
            val e2 = zf.getEntry("ppt/media/media2.mp4")
            val e3 = zf.getEntry("ppt/media/media3.mov")
            assertNotNull(e1)
            assertNotNull(e2)
            assertNotNull(e3)
            assertEquals(ZipEntry.STORED, e1!!.method)
            assertEquals(20 * 1024L, e1.size)
            assertEquals(ZipEntry.STORED, e2!!.method)
            assertEquals(vid2.size.toLong(), e2.size)
            assertEquals(movUntouched.size.toLong(), e3!!.size)
        }
        // Verify temp media directory has no leaked video temp files
        val tmpFiles = File(cacheRoot, "office_media_tmp").listFiles().orEmpty()
        assertTrue("Expected no leaked temp video files, found ${tmpFiles.size}", tmpFiles.isEmpty())
    }

    @Test
    fun oversizeSingleImage_streamedThroughAndIndexedPngRevertedOnGrowth() {
        val cacheRoot = tempFolder.newFolder("cache_img")
        val hugeImg = makeRepeatingBytes(52 * 1024, seed = 1)
        val normalJpg = makeRepeatingBytes(44 * 1024, seed = 2)
        val indexedPng = makeRepeatingBytes(16 * 1024, seed = 3)
        val zipBytes = buildZipBytes(
            listOf(
                "[Content_Types].xml" to "<Types/>".toByteArray(),
                "ppt/media/huge.jpg" to hugeImg,
                "ppt/media/normal.jpg" to normalJpg,
                "ppt/media/indexed.png" to indexedPng,
            ),
        )

        val res = OfficeCompressor.compressStreamCoreWithStats(
            cacheRoot = cacheRoot,
            usableSpaceProvider = { 2L * 1024L * 1024L * 1024L },
            input = ByteArrayInputStream(zipBytes),
            srcSize = zipBytes.size.toLong(),
            srcName = "slides_images.pptx",
            srcMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            minCompressBytes = 1L,
            minEmbeddedImageBytes = 8 * 1024,
            maxSingleImageBytes = 48 * 1024, // hugeImg (64KB) exceeds cap -> passthrough without aborting!
            imageRecompressor = { raw, ext, _ ->
                if (ext == "png") {
                    // Simulate indexed PNG growing in size -> must be rejected & reverted to raw
                    ByteArray(raw.size + 4096)
                } else {
                    makeRepeatingBytes(raw.size / 4, seed = 7)
                }
            },
            videoTranscoder = { f, n, _, _ -> VideoCompressor.CompressedVideo(f, n, "video/mp4", false) },
        )

        assertNotNull(res.compressed)
        assertEquals(OfficeCompressor.OfficeSkipReason.NONE, res.stats.skipReason)
        assertEquals(1, res.stats.skippedOversizeImages)
        assertEquals(1, res.stats.imagesCompressed)

        // Verify hugeImg & indexedPng preserved verbatim, normalJpg shrunk
        ZipFile(res.compressed!!.file).use { zf ->
            assertEquals(hugeImg.size.toLong(), zf.getEntry("ppt/media/huge.jpg")!!.size)
            assertEquals(indexedPng.size.toLong(), zf.getEntry("ppt/media/indexed.png")!!.size)
            assertEquals((normalJpg.size / 4).toLong(), zf.getEntry("ppt/media/normal.jpg")!!.size)
        }

        // Verify large PNG threshold helper
        assertEquals(1600, OfficeCompressor.targetImageLongEdge(isPng = true, rawBytes = 2 * 1024 * 1024, longEdge = 2400))
        assertEquals(2560, OfficeCompressor.targetImageLongEdge(isPng = true, rawBytes = 500 * 1024, longEdge = 2400))
    }

    @Test
    fun publicSignature_andRedactedLogLineConsistent() {
        // Verify CompressedOffice keeps backward-compatible 4-arg construction + optional stats
        val dummy = tempFolder.newFile("demo.pptx")
        val legacy = OfficeCompressor.CompressedOffice(dummy, "demo.pptx", "application/octet-stream", wasCompressed = false)
        assertFalse(legacy.wasCompressed)
        assertNull(legacy.stats)

        // Verify MEDIA_VIDEO_REGEX matches only .mp4 and rejects .mov/.wmv
        assertTrue(OfficeCompressor.MEDIA_VIDEO_REGEX.matches("ppt/media/media1.mp4"))
        assertTrue(OfficeCompressor.MEDIA_VIDEO_REGEX.matches("word/media/clip.MP4"))
        assertFalse(OfficeCompressor.MEDIA_VIDEO_REGEX.matches("ppt/media/media2.mov"))
        assertFalse(OfficeCompressor.MEDIA_VIDEO_REGEX.matches("ppt/media/media3.wmv"))

        // Verify redacted log line hides private filename in release builds and keeps full name in experimental builds
        val stats = OfficeCompressor.OfficeCompressionStats(
            fileName = "演示课件_样例.pptx",
            srcBytes = 156L * 1024L * 1024L,
            outBytes = 82L * 1024L * 1024L,
            durationMs = 4500L,
            entryCount = 120,
            imagesCompressed = 12,
            imagesSavedBytes = 30L * 1024L * 1024L,
            videosCompressed = 1,
            videosSavedBytes = 44L * 1024L * 1024L,
            skippedOversizeImages = 0,
            skippedOversizeVideos = 0,
            skippedBudgetOrDiskVideos = 0,
            oomSkippedImages = 0,
            skipReason = OfficeCompressor.OfficeSkipReason.NONE,
        )
        val releaseLog = stats.toLogLine(isExperimental = false)
        val expLog = stats.toLogLine(isExperimental = true)
        assertFalse(releaseLog.contains("演示课件"))
        assertTrue(releaseLog.contains("file=*.pptx#"))
        assertTrue(releaseLog.contains("reason=NONE"))
        assertTrue(expLog.contains("演示课件_样例.pptx"))

        // Verify worthwhile savings helper for >=100MB crossing 100MB threshold
        assertTrue(OfficeCompressor.isWorthwhileSavings(105L * 1024L * 1024L, 99L * 1024L * 1024L))
        assertFalse(OfficeCompressor.isWorthwhileSavings(50L * 1024L * 1024L, 46L * 1024L * 1024L))
    }
}

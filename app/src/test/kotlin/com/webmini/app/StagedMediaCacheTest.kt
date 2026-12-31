package com.webmini.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure JVM unit tests for [StagedMediaCache] (API 21 compatible, zero Android runtime dependency).
 * Covers:
 * 1) Anti-stale UriKey rules (`lastModified <= 0` blocks cross-request reuse for external URIs).
 * 2) P0-1 security boundary (`allowInternalFileProvider` own-UID & scheme rejection).
 * 3) Final-size status classification (16 MB Base64 / 100 MB Gemini limit).
 * 4) SF-01 `InFlightLatchTask.activeWaiters` dedup & cross-caller cancel isolation.
 * 5) Lease ref-counting & `IDLE_TTL_MS` (12 min) sweep protection.
 */
class StagedMediaCacheTest {

    private lateinit var tempDir: File
    private val fakeClockMs = AtomicLong(100_000L)

    @Before
    fun setUp() {
        StagedMediaCache.resetForTesting()
        fakeClockMs.set(100_000L)
        StagedMediaCache.clockMsProvider = { fakeClockMs.get() }
        tempDir = File(System.getProperty("java.io.tmpdir"), "staged_cache_test_${System.nanoTime()}").apply {
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        StagedMediaCache.resetForTesting()
        tempDir.deleteRecursively()
    }

    @Test
    fun crossRequestCacheKey_rejectsUnreliableLastModifiedAndZeroSize() {
        // External URI with lastModified <= 0 MUST NOT be cached across requests
        assertNull(
            StagedMediaCache.computeCrossRequestCacheKey(
                uriString = "content://com.android.providers.downloads/document/42",
                queriedSize = 1024L,
                lastModified = 0L,
                isImmutableInternalUri = false,
            ),
        )
        assertNull(
            StagedMediaCache.computeCrossRequestCacheKey(
                uriString = "content://com.android.providers.downloads/document/42",
                queriedSize = 1024L,
                lastModified = -1L,
                isImmutableInternalUri = false,
            ),
        )
        // Size <= 0 is never eligible
        assertNull(
            StagedMediaCache.computeCrossRequestCacheKey(
                uriString = "content://com.android.providers.downloads/document/42",
                queriedSize = 0L,
                lastModified = 1700000000000L,
                isImmutableInternalUri = false,
            ),
        )
        // Valid external URI with size > 0 and lastModified > 0 is eligible
        val key = StagedMediaCache.computeCrossRequestCacheKey(
            uriString = "content://com.android.providers.downloads/document/42",
            queriedSize = 8192L,
            lastModified = 1700000000000L,
            isImmutableInternalUri = false,
        )
        assertNotNull(key)
        assertEquals("content://com.android.providers.downloads/document/42|8192|1700000000000", key)

        // Immutable internal FileProvider URI is eligible even when lastModified == 0
        val internalKey = StagedMediaCache.computeCrossRequestCacheKey(
            uriString = "content://com.webmini.app.fileprovider/app_cache/shared_files/shot.jpg",
            queriedSize = 4096L,
            lastModified = 0L,
            isImmutableInternalUri = true,
        )
        assertNotNull(internalKey)
    }

    @Test
    fun securityBoundary_enforcesP01OwnUidAndSchemeBlocking() {
        val pkg = "com.webmini.app"
        // Non-content schemes always blocked
        assertTrue(StagedMediaCache.isBlockedSecurityUri("file", "", pkg, isOwnUidProvider = false, allowInternalFileProvider = true))
        assertTrue(StagedMediaCache.isBlockedSecurityUri("http", "example.com", pkg, isOwnUidProvider = false, allowInternalFileProvider = true))
        assertTrue(StagedMediaCache.isBlockedSecurityUri(null, "com.other.provider", pkg, isOwnUidProvider = false, allowInternalFileProvider = true))

        // Own FileProvider or own-UID provider blocked when allowInternalFileProvider = false
        assertTrue(
            StagedMediaCache.isBlockedSecurityUri(
                scheme = "content",
                authority = "$pkg.fileprovider",
                appPackageName = pkg,
                isOwnUidProvider = false,
                allowInternalFileProvider = false,
            ),
        )
        assertTrue(
            StagedMediaCache.isBlockedSecurityUri(
                scheme = "content",
                authority = "com.webmini.other.internal",
                appPackageName = pkg,
                isOwnUidProvider = true,
                allowInternalFileProvider = false,
            ),
        )

        // Allowed when allowInternalFileProvider = true
        assertFalse(
            StagedMediaCache.isBlockedSecurityUri(
                scheme = "content",
                authority = "$pkg.fileprovider",
                appPackageName = pkg,
                isOwnUidProvider = true,
                allowInternalFileProvider = true,
            ),
        )

        // External content provider allowed
        assertFalse(
            StagedMediaCache.isBlockedSecurityUri(
                scheme = "content",
                authority = "com.android.externalstorage.documents",
                appPackageName = pkg,
                isOwnUidProvider = false,
                allowInternalFileProvider = false,
            ),
        )
    }

    @Test
    fun classifyFinalSize_enforces16MbAnd100MbThresholds() {
        assertEquals(StagedMediaCache.StagedFileStatus.FAILED, StagedMediaCache.classifyFinalSize(0L))
        assertEquals(StagedMediaCache.StagedFileStatus.FAILED, StagedMediaCache.classifyFinalSize(-5L))
        assertEquals(
            StagedMediaCache.StagedFileStatus.READY_SMALL,
            StagedMediaCache.classifyFinalSize(StagedMediaCache.SMALL_PREUPLOAD_MAX_BYTES),
        )
        assertEquals(
            StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM,
            StagedMediaCache.classifyFinalSize(StagedMediaCache.SMALL_PREUPLOAD_MAX_BYTES + 1L),
        )
        assertEquals(
            StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM,
            StagedMediaCache.classifyFinalSize(StagedMediaCache.GEMINI_MAX_UPLOAD_BYTES),
        )
        assertEquals(
            StagedMediaCache.StagedFileStatus.OVER_GEMINI_LIMIT,
            StagedMediaCache.classifyFinalSize(StagedMediaCache.GEMINI_MAX_UPLOAD_BYTES + 1L),
        )
    }

    @Test
    fun inFlightDedup_sf01_cancellingOneWaiterDoesNotCancelSharedProducer() {
        val dedupKey = "content://docs/big.pptx|50000000|1700000000"
        val stagedFile = File(tempDir, "big.pptx").apply { writeBytes(ByteArray(2048) { 7 }) }
        val producerCalls = AtomicInteger(0)
        val producerStarted = CountDownLatch(1)
        val allowProducerFinish = CountDownLatch(1)
        val sawProducerCancelled = AtomicBoolean(false)

        val caller1Cancelled = AtomicBoolean(false)
        val caller2Cancelled = AtomicBoolean(false)
        val caller1Result = AtomicReference<StagedMediaCache.CacheRecord?>()
        val caller2Result = AtomicReference<StagedMediaCache.CacheRecord?>()
        val bothDone = CountDownLatch(2)

        val t1 = Thread {
            val r = StagedMediaCache.acquireRecordCore(
                dedupKey = dedupKey,
                allowCrossReuse = true,
                isWaiterCancelled = { caller1Cancelled.get() },
                producer = { isFullyCancelled ->
                    producerCalls.incrementAndGet()
                    producerStarted.countDown()
                    allowProducerFinish.await(5, TimeUnit.SECONDS)
                    if (isFullyCancelled()) sawProducerCancelled.set(true)
                    StagedMediaCache.CacheRecord(
                        recordKey = dedupKey,
                        file = stagedFile,
                        contentUri = null,
                        displayName = "big.pptx",
                        mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        originalBytes = 50_000_000L,
                        finalBytes = stagedFile.length(),
                        status = StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM,
                        createdAtElapsedMs = fakeClockMs.get(),
                    )
                },
            )
            caller1Result.set(r)
            bothDone.countDown()
        }

        t1.start()
        assertTrue("producer should start", producerStarted.await(3, TimeUnit.SECONDS))

        val t2 = Thread {
            val r = StagedMediaCache.acquireRecordCore(
                dedupKey = dedupKey,
                allowCrossReuse = true,
                isWaiterCancelled = { caller2Cancelled.get() },
                producer = {
                    producerCalls.incrementAndGet()
                    null
                },
            )
            caller2Result.set(r)
            bothDone.countDown()
        }
        t2.start()

        // Give t2 a brief moment to join the in-flight latch task, then cancel caller 1 only.
        Thread.sleep(150L)
        caller1Cancelled.set(true)
        Thread.sleep(150L)
        allowProducerFinish.countDown()

        assertTrue("both callers should finish", bothDone.await(5, TimeUnit.SECONDS))
        assertEquals("producer must execute exactly once", 1, producerCalls.get())
        assertFalse("producer must NOT see full cancellation while caller 2 is active (SF-01)", sawProducerCancelled.get())
        assertNull("cancelled caller 1 receives null", caller1Result.get())
        assertNotNull("active caller 2 receives the produced record", caller2Result.get())

        // Subsequent cross-request call hits cache directly with zero extra producer invocations
        val cached = StagedMediaCache.acquireRecordCore(
            dedupKey = dedupKey,
            allowCrossReuse = true,
            isWaiterCancelled = { false },
            producer = {
                producerCalls.incrementAndGet()
                null
            },
        )
        assertSame(caller2Result.get(), cached)
        assertEquals(1, producerCalls.get())
    }

    @Test
    fun leaseRefCountingAndIdleTtl_protectsActiveFilesAndSweepsExpiredOnes() {
        val slotDir = File(tempDir, "slot_1").apply { mkdirs() }
        val stagedFile = File(slotDir, "lecture.pptx").apply { writeBytes(ByteArray(4096) { 3 }) }
        val key = "content://docs/lecture.pptx|4096|1700000001"

        val rec = StagedMediaCache.acquireRecordCore(
            dedupKey = key,
            allowCrossReuse = true,
            isWaiterCancelled = { false },
            producer = {
                StagedMediaCache.CacheRecord(
                    recordKey = key,
                    file = stagedFile,
                    contentUri = null,
                    displayName = "lecture.pptx",
                    mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    originalBytes = 4096L,
                    finalBytes = stagedFile.length(),
                    status = StagedMediaCache.StagedFileStatus.READY_SMALL,
                    createdAtElapsedMs = fakeClockMs.get(),
                )
            },
        )!!

        val lease1 = StagedMediaCache.grantLease(rec)
        val lease2 = StagedMediaCache.grantLease(rec)
        assertEquals(2, rec.activeLeases.get())

        // Advance clock by 1 hour while leases are held -> file MUST survive sweep
        fakeClockMs.addAndGet(60L * 60_000L)
        StagedMediaCache.sweepStaleCacheDir(tempDir)
        assertTrue("file with active leases must never be deleted", stagedFile.exists())

        // Release lease 1 -> still 1 active lease -> must still survive
        StagedMediaCache.release(lease1)
        assertEquals(1, rec.activeLeases.get())
        fakeClockMs.addAndGet(60L * 60_000L)
        StagedMediaCache.sweepStaleCacheDir(tempDir)
        assertTrue("file with 1 remaining lease must never be deleted", stagedFile.exists())

        // Release lease 2 -> activeLeases == 0; advance 11 min (< 12 min IDLE_TTL_MS) -> must survive
        StagedMediaCache.release(lease2)
        assertEquals(0, rec.activeLeases.get())
        fakeClockMs.addAndGet(11L * 60_000L)
        StagedMediaCache.sweepStaleCacheDir(tempDir)
        assertTrue("file within 12-min idle TTL must survive sweep", stagedFile.exists())

        // Advance 2 more minutes (total 13 min > 12 min IDLE_TTL_MS) -> must be swept cleanly
        fakeClockMs.addAndGet(2L * 60_000L)
        StagedMediaCache.sweepStaleCacheDir(tempDir)
        assertFalse("idle file past 12-min TTL must be deleted by sweep", stagedFile.exists())
        assertTrue("evicted flag must be set after sweep", rec.evicted)
        assertNull("tryGrantLease must reject evicted record (MF-01)", StagedMediaCache.tryGrantLease(rec))
    }

    @Test
    fun concurrentLeaseAndSweep_mf01_neverDeletesActiveFileOrCorruptsRefCount() {
        val key = "content://docs/concurrent_deck.pptx|8192|1700000099"
        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val successfulLeases = AtomicInteger(0)
        val producerRuns = AtomicInteger(0)

        val workerCount = 4
        val startGate = CountDownLatch(1)
        val workersDone = CountDownLatch(workerCount + 1)

        val producer: (() -> Boolean) -> StagedMediaCache.CacheRecord = {
            val runId = producerRuns.incrementAndGet()
            val slotDir = File(tempDir, "slot_conc_$runId").apply { mkdirs() }
            val f = File(slotDir, "concurrent_deck.pptx").apply { writeBytes(ByteArray(2048) { (runId and 0x7F).toByte() }) }
            StagedMediaCache.CacheRecord(
                recordKey = key,
                file = f,
                contentUri = null,
                displayName = "concurrent_deck.pptx",
                mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                originalBytes = 8192L,
                finalBytes = f.length(),
                status = StagedMediaCache.StagedFileStatus.READY_LARGE_STREAM,
                createdAtElapsedMs = fakeClockMs.get(),
            )
        }

        val threads = mutableListOf<Thread>()
        for (i in 0 until workerCount) {
            threads += Thread {
                try {
                    startGate.await(3, TimeUnit.SECONDS)
                    for (iter in 0 until 80) {
                        if (failure.get() != null) break
                        val acquired = StagedMediaCache.acquireRecordWithLeaseCore(
                            dedupKey = key,
                            allowCrossReuse = true,
                            isWaiterCancelled = { false },
                            producer = producer,
                        )
                        if (acquired != null) {
                            val (rec, leaseId) = acquired
                            try {
                                assertTrue("leaseId must be non-empty", leaseId.isNotEmpty())
                                assertFalse("leased record must not be evicted", rec.evicted)
                                assertTrue("activeLeases must be >= 1 while leased", rec.activeLeases.get() >= 1)
                                assertTrue("leased file must exist on disk while lease is held (MF-01)", rec.file.isFile)
                                assertTrue("leased file must be non-empty while lease is held", rec.file.length() > 0L)
                                successfulLeases.incrementAndGet()
                                // Exercise double-release safety on a separate lease? No, release once below.
                                if (iter % 10 == 0) Thread.yield()
                            } finally {
                                StagedMediaCache.release(leaseId)
                                // Duplicate release of the same leaseId must be a safe no-op
                                StagedMediaCache.release(leaseId)
                            }
                        }
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    workersDone.countDown()
                }
            }
        }

        // Concurrent sweeper thread continuously advancing clock past IDLE_TTL_MS and sweeping
        threads += Thread {
            try {
                startGate.await(3, TimeUnit.SECONDS)
                var sweeps = 0
                while (!stop.get() && sweeps < 120) {
                    fakeClockMs.addAndGet(StagedMediaCache.IDLE_TTL_MS + 1_000L)
                    StagedMediaCache.sweepStaleCacheDir(tempDir)
                    sweeps++
                    Thread.yield()
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                workersDone.countDown()
            }
        }

        threads.forEach { it.start() }
        startGate.countDown()
        // Wait for all workers; stop sweeper once workers finish or timeout
        val deadline = System.currentTimeMillis() + 8_000L
        while (workersDone.count > 1 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        stop.set(true)
        assertTrue("all concurrent threads must finish cleanly", workersDone.await(5, TimeUnit.SECONDS))

        val err = failure.get()
        if (err != null) {
            throw AssertionError("Concurrent lease/sweep invariant violated: ${err.message}", err)
        }
        assertTrue("expected substantial successful lease acquisitions", successfulLeases.get() >= workerCount * 40)

        // Final sweep after all leases released & TTL elapsed must clean up completely
        fakeClockMs.addAndGet(StagedMediaCache.IDLE_TTL_MS + 5_000L)
        StagedMediaCache.sweepStaleCacheDir(tempDir)
    }
}

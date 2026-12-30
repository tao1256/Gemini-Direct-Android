package com.webmini.app

import android.net.FakeUri
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure-JVM tests for the atomic pending-share state machine in [PendingShareStore].
 * Uses a fake clock and [FakeUri] instances so no Android runtime is required.
 */
class ShareHandlerTest {

    private var fakeNow = 10_000L
    private fun newStore() = PendingShareStore { fakeNow }
    private fun uri(id: String): Uri = FakeUri(id)

    @Test
    fun singleFileShareClearsPriorMultiShareState() {
        val store = newStore()
        val multiToken = store.beginStaging(clearPrevious = true)
        val items = listOf(StagedLocalFile(File("a.jpg"), "a.jpg", "image/jpeg"))
        assertTrue(
            store.commitMultiFile(
                token = multiToken,
                uris = listOf(uri("a"), uri("b")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = items,
            )
        )
        val multi = store.snapshot()
        assertTrue(multi.autoAttachMulti)
        assertEquals(2, multi.multiShareCount)
        assertEquals(1, multi.overlayLocalFiles.size)

        val singleToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = singleToken,
                uri = uri("c"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        val single = store.snapshot()
        assertEquals(listOf(uri("c")), single.fileUris)
        assertFalse(single.autoAttachMulti)
        assertEquals(0, single.multiShareCount)
        assertTrue(single.overlayLocalFiles.isEmpty())
        assertFalse(single.autoAttachSingle)
        assertNull(single.dropB64)
        assertFalse(single.hasFiles && single.receivedAtMs == 0L)
    }

    @Test
    fun multiFileShareClearsPriorSingleFileDropPayload() {
        val store = newStore()
        val singleToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = singleToken,
                uri = uri("s"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "QUJD",
                name = "s.png",
                mime = "image/png",
            )
        )
        // clearPrevious=false proves commitMultiFile itself wipes the stale single-file payload.
        val multiToken = store.beginStaging(clearPrevious = false)
        assertTrue(
            store.commitMultiFile(
                token = multiToken,
                uris = listOf(uri("m1"), uri("m2")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = emptyList(),
            )
        )
        val state = store.snapshot()
        assertNull(state.dropB64)
        assertNull(state.dropName)
        assertNull(state.dropMime)
        assertFalse(state.autoAttachSingle)
        assertTrue(state.autoAttachMulti)
        assertEquals(2, state.fileUris.size)
        assertEquals(2, state.multiShareCount)
    }

    @Test
    fun beginStagingClearPreviousImmediatelyWipesStaleFilesAndAdvancesBothTokens() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "B64",
                name = "f.png",
                mime = "image/png",
            )
        )
        val payload = store.consumeSingleDropPayload()
        assertNotNull(payload)
        assertTrue(store.markFileInjected(payload!!.dropToken, fakeNow))
        assertEquals(fakeNow, store.snapshot().lastFileInjectionAtMs)

        val stageBefore = store.currentStageToken()
        val dropBefore = store.currentDropToken()
        val next = store.beginStaging(clearPrevious = true)
        assertEquals(stageBefore + 1, next)
        assertEquals(stageBefore + 1, store.currentStageToken())
        assertEquals(dropBefore + 1, store.currentDropToken())

        val state = store.snapshot()
        assertTrue(state.fileUris.isEmpty())
        assertEquals(0L, state.receivedAtMs)
        assertFalse(state.autoAttachSingle)
        assertFalse(state.autoAttachMulti)
        assertEquals(0, state.multiShareCount)
        assertFalse(state.autoFocusText)
        assertNull(state.dropB64)
        assertNull(state.dropName)
        assertNull(state.dropMime)
        assertTrue(state.overlayLocalFiles.isEmpty())
        assertEquals(fakeNow, state.lastFileInjectionAtMs)
    }

    @Test
    fun staleSingleFileTokenCannotOverwriteNewerMultiShare() {
        val store = newStore()
        val oldSingleToken = store.beginStaging(clearPrevious = true)
        val multiToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitMultiFile(
                token = multiToken,
                uris = listOf(uri("m1"), uri("m2")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = emptyList(),
            )
        )
        assertFalse(
            store.commitSingleFile(
                token = oldSingleToken,
                uri = uri("old"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        val state = store.snapshot()
        assertEquals(listOf(uri("m1"), uri("m2")), state.fileUris)
        assertEquals(2, state.multiShareCount)
        assertTrue(state.autoAttachMulti)
    }

    @Test
    fun chooserHandoverConsumesOnceAndSecondCallReturnsNone() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f1"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        val first = store.consumeFilesForChooser(4_000L)
        assertTrue(first is ChooserHandoverResult.Files)
        assertEquals(listOf(uri("f1")), (first as ChooserHandoverResult.Files).uris.toList())
        val state = store.snapshot()
        assertTrue(state.fileUris.isEmpty())
        assertEquals(0L, state.receivedAtMs)
        assertSame(ChooserHandoverResult.None, store.consumeFilesForChooser(4_000L))
    }

    @Test
    fun chooserHandoverExpiresAfterWindowAndInvalidatesBothTokens() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f1"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        val stageBefore = store.currentStageToken()
        val dropBefore = store.currentDropToken()
        fakeNow += ShareHandler.SHARE_ATTACH_WINDOW_MS + 1L
        assertSame(ChooserHandoverResult.Expired, store.consumeFilesForChooser(4_000L))
        val state = store.snapshot()
        assertTrue(state.fileUris.isEmpty())
        assertEquals(0L, state.receivedAtMs)
        assertEquals(stageBefore + 1, store.currentStageToken())
        assertEquals(dropBefore + 1, store.currentDropToken())
    }

    @Test
    fun chooserHandoverIgnoresRetriggerWithinWindowWithoutClearingFiles() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f1"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "B64",
                name = "f1.png",
                mime = "image/png",
            )
        )
        val payload = store.consumeSingleDropPayload()
        assertNotNull(payload)
        assertTrue(store.markFileInjected(payload!!.dropToken, fakeNow))

        assertSame(ChooserHandoverResult.IgnoredRetrigger, store.consumeFilesForChooser(4_000L))
        assertEquals(listOf(uri("f1")), store.snapshot().fileUris)

        fakeNow += 4_001L
        val consumed = store.consumeFilesForChooser(4_000L)
        assertTrue(consumed is ChooserHandoverResult.Files)
        assertEquals(listOf(uri("f1")), (consumed as ChooserHandoverResult.Files).uris.toList())
        assertTrue(store.snapshot().fileUris.isEmpty())
    }

    @Test
    fun kickPendingPipelinesIsIdempotentUnderConcurrentCalls() {
        val store = newStore()
        val multiToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitMultiFile(
                token = multiToken,
                uris = listOf(uri("m1"), uri("m2")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = emptyList(),
            )
        )
        store.markTextQueued()
        val first = store.kickPendingPipelines()
        assertTrue(first.multi)
        assertFalse(first.single)
        assertTrue(first.focusText)
        assertFalse(first.hasB64)
        val cleared = store.snapshot()
        assertFalse(cleared.autoAttachMulti)
        assertFalse(cleared.autoAttachSingle)
        assertFalse(cleared.autoFocusText)
        val second = store.kickPendingPipelines()
        assertFalse(second.multi)
        assertFalse(second.single)
        assertFalse(second.focusText)

        val singleToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = singleToken,
                uri = uri("s"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "B64",
                name = "s.png",
                mime = "image/png",
            )
        )
        val singleKick = store.kickPendingPipelines()
        assertTrue(singleKick.single)
        assertTrue(singleKick.hasB64)
        assertFalse(singleKick.multi)
        val singleAgain = store.kickPendingPipelines()
        assertFalse(singleAgain.single)
        assertFalse(singleAgain.multi)
    }

    @Test
    fun clearPendingFilesOnlyPreservesValidFilesInSafeMode() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f1"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        store.markTextQueued()
        assertTrue(store.markFileInjected(store.nextDropToken(), fakeNow))

        fakeNow += 1_000L
        store.clearPendingFilesOnly(preserveIfSafeModeValid = true)
        var state = store.snapshot()
        assertEquals(listOf(uri("f1")), state.fileUris)
        assertEquals(10_000L, state.receivedAtMs)
        assertTrue(state.autoFocusText)
        assertEquals(10_000L, state.lastFileInjectionAtMs)

        store.clearPendingFilesOnly(preserveIfSafeModeValid = false)
        state = store.snapshot()
        assertTrue(state.fileUris.isEmpty())
        assertEquals(0L, state.receivedAtMs)
        assertTrue(state.autoFocusText)
        assertEquals(10_000L, state.lastFileInjectionAtMs)

        // Expired files are cleared even when safe-mode preservation is requested.
        val expiredToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = expiredToken,
                uri = uri("f2"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        store.markTextQueued()
        fakeNow += ShareHandler.SHARE_ATTACH_WINDOW_MS + 1L
        store.clearPendingFilesOnly(preserveIfSafeModeValid = true)
        state = store.snapshot()
        assertTrue(state.fileUris.isEmpty())
        assertEquals(0L, state.receivedAtMs)
        assertTrue(state.autoFocusText)
    }

    @Test
    fun clearOverlayLocalFilesOnlyClearsOverlayList() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        val items = listOf(StagedLocalFile(File("a"), "a", "image/jpeg"))
        assertTrue(
            store.commitMultiFile(
                token = token,
                uris = listOf(uri("a"), uri("b")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = items,
            )
        )
        store.clearOverlayLocalFiles()
        val state = store.snapshot()
        assertTrue(state.overlayLocalFiles.isEmpty())
        assertEquals(listOf(uri("a"), uri("b")), state.fileUris)
        assertEquals(fakeNow, state.receivedAtMs)
        assertEquals(2, state.multiShareCount)
    }

    @Test
    fun consumeOverlayLocalFilesTakesListAndAdvancesDropToken() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        val items = listOf(StagedLocalFile(File("a"), "a", "image/jpeg"))
        assertTrue(
            store.commitMultiFile(
                token = token,
                uris = listOf(uri("a")),
                receivedAtMs = fakeNow,
                autoAttachMulti = true,
                localItems = items,
            )
        )
        val dropBefore = store.currentDropToken()
        val taken = store.consumeOverlayLocalFiles()
        assertEquals(items, taken)
        assertTrue(store.snapshot().overlayLocalFiles.isEmpty())
        assertEquals(dropBefore + 1, store.currentDropToken())
        assertEquals(listOf(uri("a")), store.snapshot().fileUris)
    }

    @Test
    fun consumeSingleDropPayloadReleasesBase64AndValidatesDropToken() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "BIG_BASE64",
                name = "f.png",
                mime = "image/png",
            )
        )
        val payload = store.consumeSingleDropPayload()
        assertNotNull(payload)
        assertEquals("BIG_BASE64", payload!!.b64)
        assertEquals("f.png", payload.name)
        assertEquals("image/png", payload.mime)
        assertEquals(store.currentDropToken(), payload.dropToken)
        val afterConsume = store.snapshot()
        assertNull(afterConsume.dropB64)
        assertNull(afterConsume.dropName)
        assertNull(afterConsume.dropMime)

        assertFalse(store.markFileInjected(payload.dropToken - 1L, fakeNow))
        assertEquals(0L, store.snapshot().lastFileInjectionAtMs)
        assertTrue(store.markFileInjected(payload.dropToken, fakeNow))
        assertEquals(fakeNow, store.snapshot().lastFileInjectionAtMs)
        assertNull(store.consumeSingleDropPayload())
    }

    @Test
    fun clearPendingResetsAllStateAndAdvancesBothTokens() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f"),
                receivedAtMs = fakeNow,
                autoAttachSingle = true,
                b64 = "B64",
                name = "f.png",
                mime = "image/png",
            )
        )
        store.markTextQueued()
        val stageBefore = store.currentStageToken()
        val dropBefore = store.currentDropToken()
        store.clearPending()
        assertEquals(stageBefore + 1, store.currentStageToken())
        assertEquals(dropBefore + 1, store.currentDropToken())
        assertEquals(PendingShareState.EMPTY, store.snapshot())
        assertFalse(store.snapshot().hasFiles)
    }

    @Test
    fun stageOverlayFilesPreservesAutoFocusAndLastInjection() {
        val store = newStore()
        val firstToken = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = firstToken,
                uri = uri("f1"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        store.markTextQueued()
        assertTrue(store.markFileInjected(store.nextDropToken(), fakeNow))

        val overlayToken = store.beginStaging(clearPrevious = false)
        val items = listOf(StagedLocalFile(File("o1"), "o1.jpg", "image/jpeg"))
        assertTrue(
            store.commitOverlayFiles(
                token = overlayToken,
                uris = listOf(uri("o1"), uri("o2")),
                receivedAtMs = fakeNow + 500L,
                localItems = items,
            )
        )
        val state = store.snapshot()
        assertEquals(listOf(uri("o1"), uri("o2")), state.fileUris)
        assertEquals(fakeNow + 500L, state.receivedAtMs)
        assertEquals(1, state.overlayLocalFiles.size)
        assertFalse(state.autoAttachSingle)
        assertFalse(state.autoAttachMulti)
        assertEquals(0, state.multiShareCount)
        assertNull(state.dropB64)
        assertNull(state.dropName)
        assertNull(state.dropMime)
        assertTrue(state.autoFocusText)
        assertEquals(fakeNow, state.lastFileInjectionAtMs)

        assertFalse(
            store.commitOverlayFiles(
                token = firstToken,
                uris = listOf(uri("stale")),
                receivedAtMs = fakeNow,
                localItems = emptyList(),
            )
        )
    }

    @Test
    fun beginStagingWithoutClearKeepsStateAndOnlyAdvancesStageToken() {
        val store = newStore()
        val token = store.beginStaging(clearPrevious = true)
        assertTrue(
            store.commitSingleFile(
                token = token,
                uri = uri("f"),
                receivedAtMs = fakeNow,
                autoAttachSingle = false,
                b64 = null,
                name = null,
                mime = null,
            )
        )
        val stageBefore = store.currentStageToken()
        val dropBefore = store.currentDropToken()
        val next = store.beginStaging(clearPrevious = false)
        assertEquals(stageBefore + 1, next)
        assertEquals(dropBefore, store.currentDropToken())
        assertEquals(listOf(uri("f")), store.snapshot().fileUris)
    }

    @Test
    fun concurrentStateUpdatesNeverLoseAtomicity() {
        val clock = AtomicLong(10_000L)
        val store = PendingShareStore { clock.get() }
        val failure = AtomicReference<Throwable?>(null)
        val start = CountDownLatch(1)
        val done = CountDownLatch(4)
        val singleWriter = Thread {
            try {
                start.await()
                for (i in 0 until 2_000) {
                    val token = store.beginStaging(clearPrevious = true)
                    store.commitSingleFile(
                        token = token,
                        uri = uri("s$i"),
                        receivedAtMs = clock.get(),
                        autoAttachSingle = i % 2 == 0,
                        b64 = if (i % 2 == 0) "B64$i" else null,
                        name = "n$i",
                        mime = "image/png",
                    )
                    checkInvariants(store)
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                done.countDown()
            }
        }
        val multiWriter = Thread {
            try {
                start.await()
                for (i in 0 until 2_000) {
                    val token = store.beginStaging(clearPrevious = true)
                    store.commitMultiFile(
                        token = token,
                        uris = listOf(uri("m1-$i"), uri("m2-$i")),
                        receivedAtMs = clock.get(),
                        autoAttachMulti = true,
                        localItems = emptyList(),
                    )
                    checkInvariants(store)
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                done.countDown()
            }
        }
        val chooserConsumer = Thread {
            try {
                start.await()
                for (i in 0 until 2_000) {
                    store.consumeFilesForChooser(4_000L)
                    checkInvariants(store)
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                done.countDown()
            }
        }
        val clearer = Thread {
            try {
                start.await()
                for (i in 0 until 2_000) {
                    when (i % 3) {
                        0 -> store.clearPendingFilesOnly(i % 2 == 0)
                        1 -> store.clearPending()
                        else -> store.kickPendingPipelines()
                    }
                    checkInvariants(store)
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                done.countDown()
            }
        }
        listOf(singleWriter, multiWriter, chooserConsumer, clearer).forEach { it.start() }
        start.countDown()
        assertTrue("concurrent workers timed out", done.await(30, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("concurrent invariant failure", it) }
    }

    private fun checkInvariants(store: PendingShareStore) {
        val state = store.snapshot()
        assertTrue(
            "fileUris.isEmpty() must equal (receivedAtMs == 0L): $state",
            state.fileUris.isEmpty() == (state.receivedAtMs == 0L),
        )
        assertFalse(
            "autoAttachSingle and autoAttachMulti must be mutually exclusive: $state",
            state.autoAttachSingle && state.autoAttachMulti,
        )
    }
}

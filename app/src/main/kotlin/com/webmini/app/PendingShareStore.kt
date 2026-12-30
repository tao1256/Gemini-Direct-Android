package com.webmini.app

import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * One local file staged in the app cache (already compressed if applicable) and
 * handed to the page through [FileProvider] or the base64 overlay pump.
 */
internal data class StagedLocalFile(
    val file: File,
    val name: String,
    val mime: String,
)

/**
 * Immutable snapshot of every pending-share flag that used to live in twelve
 * separate `@Volatile` fields on [ShareHandler].
 *
 * Invariants:
 *  - `fileUris.isEmpty() == (receivedAtMs == 0L)`
 *  - `autoAttachSingle` and `autoAttachMulti` are never both true.
 */
internal data class PendingShareState(
    val fileUris: List<Uri> = emptyList(),
    val receivedAtMs: Long = 0L,
    val autoAttachSingle: Boolean = false,
    val autoAttachMulti: Boolean = false,
    val multiShareCount: Int = 0,
    val autoFocusText: Boolean = false,
    val dropB64: String? = null,
    val dropName: String? = null,
    val dropMime: String? = null,
    val overlayLocalFiles: List<StagedLocalFile> = emptyList(),
    val lastFileInjectionAtMs: Long = 0L,
) {
    val hasFiles: Boolean get() = fileUris.isNotEmpty()
    val primaryFileUri: Uri? get() = fileUris.firstOrNull()

    fun isExpired(nowMs: Long, windowMs: Long = ShareHandler.SHARE_ATTACH_WINDOW_MS): Boolean =
        hasFiles && receivedAtMs > 0L && (nowMs - receivedAtMs > windowMs)

    fun isWithinRetriggerIgnoreWindow(nowMs: Long, ignoreMs: Long): Boolean =
        lastFileInjectionAtMs > 0L && (nowMs - lastFileInjectionAtMs < ignoreMs)

    companion object {
        val EMPTY = PendingShareState()
    }
}

/** Result of one atomic `FileChooser` hand-over decision. */
internal sealed class ChooserHandoverResult {
    object None : ChooserHandoverResult()
    object Expired : ChooserHandoverResult()
    object IgnoredRetrigger : ChooserHandoverResult()
    class Files(val uris: Array<Uri>) : ChooserHandoverResult()
}

/** Payload returned by [PendingShareStore.consumeSingleDropPayload]. */
internal data class SingleDropPayload(
    val b64: String,
    val name: String,
    val mime: String,
    val dropToken: Long,
)

/** Snapshot of the deferred pipelines consumed by [PendingShareStore.kickPendingPipelines]. */
internal data class PendingPipelines(
    val multi: Boolean,
    val single: Boolean,
    val focusText: Boolean,
    val hasB64: Boolean,
)

/**
 * Atomic container for [PendingShareState] plus the two cancellation tokens.
 *
 * API 21 compatibility (minSdk 21): every state transition is written as a
 * hand-rolled `while (true)` + `compareAndSet` loop. Do NOT use
 * `AtomicReference.updateAndGet` / `getAndUpdate` (API 24+ only), or Android
 * 5.0–6.0 devices will crash with `NoSuchMethodError`.
 */
internal class PendingShareStore(
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val stateRef = AtomicReference(PendingShareState.EMPTY)
    private val stageOverlayToken = AtomicLong(0L)
    private val dropToken = AtomicLong(0L)

    fun snapshot(): PendingShareState = stateRef.get()

    fun nowMs(): Long = clock()

    fun currentStageToken(): Long = stageOverlayToken.get()

    fun currentDropToken(): Long = dropToken.get()

    fun nextDropToken(): Long = dropToken.incrementAndGet()

    fun cancelOverlayStaging() {
        stageOverlayToken.incrementAndGet()
    }

    fun cancelPendingDrop() {
        dropToken.incrementAndGet()
    }

    /**
     * Atomically starts a new background staging round (single file / multi-file /
     * overlay). With `clearPrevious = true` the old state is wiped immediately and
     * any in-flight drop is cancelled, so tapping "+" while the new copy runs can
     * never attach stale files from a previous share.
     */
    fun beginStaging(clearPrevious: Boolean): Long {
        val token = stageOverlayToken.incrementAndGet()
        if (clearPrevious) {
            dropToken.incrementAndGet()
            updateState { PendingShareState(lastFileInjectionAtMs = it.lastFileInjectionAtMs) }
        }
        return token
    }

    /** Writes a ready single-file share, but only if [token] is still the current staging token. */
    fun commitSingleFile(
        token: Long,
        uri: Uri,
        receivedAtMs: Long,
        autoAttachSingle: Boolean,
        b64: String?,
        name: String?,
        mime: String?,
    ): Boolean {
        while (true) {
            if (token != stageOverlayToken.get()) return false
            val cur = stateRef.get()
            val next = PendingShareState(
                fileUris = listOf(uri),
                receivedAtMs = receivedAtMs,
                autoAttachSingle = autoAttachSingle,
                autoAttachMulti = false,
                multiShareCount = 0,
                autoFocusText = false,
                dropB64 = b64,
                dropName = if (b64 != null) name else null,
                dropMime = if (b64 != null) mime else null,
                overlayLocalFiles = emptyList(),
                lastFileInjectionAtMs = cur.lastFileInjectionAtMs,
            )
            if (stateRef.compareAndSet(cur, next)) return true
        }
    }

    /** Writes a ready multi-file batch, but only if [token] is still the current staging token. */
    fun commitMultiFile(
        token: Long,
        uris: List<Uri>,
        receivedAtMs: Long,
        autoAttachMulti: Boolean,
        localItems: List<StagedLocalFile>,
    ): Boolean {
        while (true) {
            if (token != stageOverlayToken.get()) return false
            val cur = stateRef.get()
            val next = PendingShareState(
                fileUris = uris.toList(),
                receivedAtMs = receivedAtMs,
                autoAttachSingle = false,
                autoAttachMulti = autoAttachMulti,
                multiShareCount = uris.size,
                autoFocusText = false,
                dropB64 = null,
                dropName = null,
                dropMime = null,
                overlayLocalFiles = localItems.toList(),
                lastFileInjectionAtMs = cur.lastFileInjectionAtMs,
            )
            if (stateRef.compareAndSet(cur, next)) return true
        }
    }

    /**
     * Writes overlay-staged files while preserving `autoFocusText` and
     * `lastFileInjectionAtMs`, but only if [token] is still current.
     */
    fun commitOverlayFiles(
        token: Long,
        uris: List<Uri>,
        receivedAtMs: Long,
        localItems: List<StagedLocalFile>,
    ): Boolean {
        while (true) {
            if (token != stageOverlayToken.get()) return false
            val cur = stateRef.get()
            val next = cur.copy(
                fileUris = uris.toList(),
                receivedAtMs = receivedAtMs,
                autoAttachSingle = false,
                autoAttachMulti = false,
                multiShareCount = 0,
                dropB64 = null,
                dropName = null,
                dropMime = null,
                overlayLocalFiles = localItems.toList(),
            )
            if (stateRef.compareAndSet(cur, next)) return true
        }
    }

    fun markTextQueued() {
        updateState { it.copy(autoFocusText = true) }
    }

    /**
     * Atomically consumes the deferred pipeline flags. The CAS guarantees that,
     * under a `pageReady` / `onPageFinished` race, each pipeline is started at most once.
     */
    fun kickPendingPipelines(): PendingPipelines {
        val prev = getAndUpdateState {
            it.copy(autoAttachMulti = false, autoAttachSingle = false, autoFocusText = false)
        }
        return PendingPipelines(
            multi = prev.autoAttachMulti,
            single = prev.autoAttachSingle,
            focusText = prev.autoFocusText,
            hasB64 = prev.dropB64 != null,
        )
    }

    /**
     * Atomically takes the single-file base64 payload and releases the large
     * string reference immediately. The returned token must be checked with
     * [markFileInjected] before recording the injection timestamp.
     */
    fun consumeSingleDropPayload(): SingleDropPayload? {
        val myDrop = dropToken.incrementAndGet()
        val prev = getAndUpdateState {
            it.copy(dropB64 = null, dropName = null, dropMime = null)
        }
        val b64 = prev.dropB64 ?: return null
        val name = prev.dropName ?: return null
        val mime = prev.dropMime ?: FileNames.DEFAULT_MIME
        return SingleDropPayload(b64 = b64, name = name, mime = mime, dropToken = myDrop)
    }

    /** Records the last injection time only if [token] is still the current drop token. */
    fun markFileInjected(token: Long, nowMs: Long = clock()): Boolean {
        if (token != dropToken.get()) return false
        updateState { it.copy(lastFileInjectionAtMs = nowMs) }
        return true
    }

    /** Atomically takes and clears the overlay local files; also cancels in-flight pumps. */
    fun consumeOverlayLocalFiles(): List<StagedLocalFile> {
        dropToken.incrementAndGet()
        return getAndUpdateState { it.copy(overlayLocalFiles = emptyList()) }.overlayLocalFiles
    }

    /** Clears only the cached overlay local files (used by safe-mode fallback). */
    fun clearOverlayLocalFiles() {
        updateState { it.copy(overlayLocalFiles = emptyList()) }
    }

    /**
     * One atomic decision for the main WebView's file chooser.
     *
     * IMPORTANT (R2-SF-02): the `Expired` branch increments both tokens only AFTER
     * `compareAndSet` returns `true`, never inside a failed CAS retry iteration.
     */
    fun consumeFilesForChooser(retriggerIgnoreMs: Long): ChooserHandoverResult {
        val now = clock()
        while (true) {
            val cur = stateRef.get()
            if (!cur.hasFiles) return ChooserHandoverResult.None
            if (cur.isExpired(now)) {
                val next = PendingShareState(lastFileInjectionAtMs = cur.lastFileInjectionAtMs)
                if (stateRef.compareAndSet(cur, next)) {
                    stageOverlayToken.incrementAndGet()
                    dropToken.incrementAndGet()
                    return ChooserHandoverResult.Expired
                }
                continue
            }
            if (cur.isWithinRetriggerIgnoreWindow(now, retriggerIgnoreMs)) {
                return ChooserHandoverResult.IgnoredRetrigger
            }
            val files = cur.fileUris.toTypedArray()
            val next = cur.copy(fileUris = emptyList(), receivedAtMs = 0L)
            if (stateRef.compareAndSet(cur, next)) {
                return ChooserHandoverResult.Files(files)
            }
        }
    }

    /** Clears the pending file list after a successful automatic injection. */
    fun clearFileUrisOnly() {
        updateState { it.copy(fileUris = emptyList(), receivedAtMs = 0L) }
    }

    /** Takes and resets `multiShareCount`. */
    fun takeMultiShareCount(): Int {
        return getAndUpdateState { it.copy(multiShareCount = 0) }.multiShareCount
    }

    /**
     * Local cleanup used by `MainActivity.onStop()`.
     * With `preserveIfSafeModeValid = true` a still-valid (not expired) pending file
     * list is kept for the safe-mode manual attach flow; `autoFocusText` and
     * `lastFileInjectionAtMs` are always preserved.
     */
    fun clearPendingFilesOnly(preserveIfSafeModeValid: Boolean) {
        val now = clock()
        while (true) {
            val cur = stateRef.get()
            if (preserveIfSafeModeValid && cur.hasFiles && !cur.isExpired(now)) return
            if (!cur.hasFiles && cur.receivedAtMs == 0L) return
            val next = cur.copy(fileUris = emptyList(), receivedAtMs = 0L)
            if (stateRef.compareAndSet(cur, next)) return
        }
    }

    /** Wipes every pending share field and cancels all in-flight staging/drop work. */
    fun clearPending() {
        stageOverlayToken.incrementAndGet()
        dropToken.incrementAndGet()
        stateRef.set(PendingShareState.EMPTY)
    }

    private inline fun updateState(transform: (PendingShareState) -> PendingShareState): PendingShareState {
        while (true) {
            val cur = stateRef.get()
            val next = transform(cur)
            if (stateRef.compareAndSet(cur, next)) return next
        }
    }

    private inline fun getAndUpdateState(transform: (PendingShareState) -> PendingShareState): PendingShareState {
        while (true) {
            val cur = stateRef.get()
            val next = transform(cur)
            if (stateRef.compareAndSet(cur, next)) return cur
        }
    }
}

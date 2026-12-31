package com.webmini.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [WebViewPrewarmer]'s v6.2.3 streaming pre-upload state helpers:
 * - R2-SF-03: CSS-to-physical coordinate conversion via `displayMetrics.density` + viewport bounds guard.
 * - `takeFor()` reload decision: exempts adopted streaming uploads for QuickAsk while preserving
 *   strict reloads on dirty state, safe-mode mismatch, pending removals, proxy mismatch, or non-QuickAsk launches.
 * - State machine enum & Track A PoC toggle contract.
 */
class WebViewPrewarmerStateTest {

    @Test
    fun computeMotionEventCoords_scalesByDensityAndRejectsOutOfBounds() {
        // Valid CSS coordinates (120, 400) on 1080x2400 view with density 3.0 -> (360f, 1200f)
        val ok = WebViewPrewarmer.computeMotionEventCoords(
            cssX = 120f,
            cssY = 400f,
            density = 3.0f,
            viewWidth = 1080,
            viewHeight = 2400,
        )
        assertNotNull(ok)
        assertEquals(360f, ok!!.first, 0.01f)
        assertEquals(1200f, ok.second, 0.01f)

        // Out of bounds right/bottom -> must return null so Track A degrades to Track B
        assertNull(
            WebViewPrewarmer.computeMotionEventCoords(
                cssX = 400f,
                cssY = 400f,
                density = 3.0f,
                viewWidth = 1080,
                viewHeight = 2400,
            ),
        )
        assertNull(
            WebViewPrewarmer.computeMotionEventCoords(
                cssX = 100f,
                cssY = 900f,
                density = 3.0f,
                viewWidth = 1080,
                viewHeight = 2400,
            ),
        )

        // Negative / zero / NaN / zero-density / tiny view -> must return null
        assertNull(WebViewPrewarmer.computeMotionEventCoords(-10f, 100f, 2f, 1080, 2400))
        assertNull(WebViewPrewarmer.computeMotionEventCoords(0f, 100f, 2f, 1080, 2400))
        assertNull(WebViewPrewarmer.computeMotionEventCoords(Float.NaN, 100f, 2f, 1080, 2400))
        assertNull(WebViewPrewarmer.computeMotionEventCoords(100f, 100f, 0f, 1080, 2400))
        assertNull(WebViewPrewarmer.computeMotionEventCoords(10f, 10f, 2f, 0, 0))
    }

    @Test
    fun shouldReloadOnTakeFor_exemptsAdoptedStreamingUploadOnlyForCleanQuickAsk() {
        // Adopted streaming upload in clean QuickAsk launch -> MUST NOT force reload!
        assertFalse(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = false,
                dirtyPreupload = false,
                hasPendingRemovals = false,
                hasPendingInject = true,
                hasUnreconciledPreuploads = true,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )

        // Non-QuickAsk launcher entry -> MUST still reload even if hasAdoptedStreamingUpload were true
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = false,
                dirtyPreupload = false,
                hasPendingRemovals = false,
                hasPendingInject = true,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = false,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )

        // Non-adopted pending inject in QuickAsk -> MUST reload
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = false,
                dirtyPreupload = false,
                hasPendingRemovals = false,
                hasPendingInject = true,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = false,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )

        // Dirty preupload, safe-mode mismatch, pending removals, proxy mismatch, or midProbe -> ALWAYS reload
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = false,
                dirtyPreupload = true,
                hasPendingRemovals = false,
                hasPendingInject = true,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = true,
                dirtyPreupload = false,
                hasPendingRemovals = false,
                hasPendingInject = false,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = false,
                safeModeMismatch = false,
                dirtyPreupload = false,
                hasPendingRemovals = false,
                hasPendingInject = false,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )
        assertTrue(
            WebViewPrewarmer.shouldReloadOnTakeFor(
                proxyAligned = true,
                safeModeMismatch = false,
                dirtyPreupload = false,
                hasPendingRemovals = true,
                hasPendingInject = false,
                hasUnreconciledPreuploads = false,
                hasAdoptedStreamingUpload = true,
                forQuickAsk = true,
                midProbe = false,
                cancelledQuickAskSwitch = false,
            ),
        )
    }

    @Test
    fun streamingStateMachine_definesAllRequiredStagesAndTrackAToggle() {
        val stages = WebViewPrewarmer.PreuploadStage.values().map { it.name }.toSet()
        assertTrue("STAGING" in stages)
        assertTrue("READY_TO_STREAM_UPLOAD" in stages)
        assertTrue("CHOOSER_TRIGGERED" in stages)
        assertTrue("STREAMING_UPLOADING" in stages)
        assertTrue("STREAM_UPLOADED" in stages)
        assertTrue("OVER_LIMIT" in stages)
        // Track A PoC toggle defaults to enabled so real-device PoC exercises Track A first
        assertTrue(WebViewPrewarmer.ENABLE_OFFSCREEN_MOTION_EVENT_TRACK_A)
    }

    @Test
    fun classifyModeSwitchAction_mf04_handlesStreamingAndChooserStages() {
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.NONE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = emptyList(),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )

        // Pre-DOM migratable stages only (STAGING / READY_TO_INJECT / READY_TO_STREAM_UPLOAD) -> RETARGET_MODE
        // Preserves ongoing 10-20s compression across Chat <-> Task switches without cancelling or touching DOM.
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.RETARGET_MODE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.STAGING),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.RETARGET_MODE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(
                    WebViewPrewarmer.PreuploadStage.STAGING,
                    WebViewPrewarmer.PreuploadStage.READY_TO_INJECT,
                    WebViewPrewarmer.PreuploadStage.READY_TO_STREAM_UPLOAD,
                ),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )

        // Non-migratable pre-DOM stages (e.g. PUMPING_CHUNKS / OVER_LIMIT) -> ABORT_ONLY
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.ABORT_ONLY,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(
                    WebViewPrewarmer.PreuploadStage.STAGING,
                    WebViewPrewarmer.PreuploadStage.PUMPING_CHUNKS,
                ),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.ABORT_ONLY,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.OVER_LIMIT),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )

        // Completed DOM-attached stages (Base64 INJECTED or Track A STREAM_UPLOADED) -> DOM_REMOVE
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.DOM_REMOVE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.STREAM_UPLOADED),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.DOM_REMOVE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.INJECTED),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )

        // Mid-flight Track A stages (CHOOSER_TRIGGERED / STREAMING_UPLOADING) -> RESET_PAGE (MF-04)
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.RESET_PAGE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.CHOOSER_TRIGGERED),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.RESET_PAGE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.STREAMING_UPLOADING),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = false,
            ),
        )
        assertEquals(
            WebViewPrewarmer.ModeSwitchCleanupAction.RESET_PAGE,
            WebViewPrewarmer.classifyModeSwitchAction(
                otherModeStages = listOf(WebViewPrewarmer.PreuploadStage.STREAM_UPLOADED),
                hasInFlightRemovals = false,
                hasActivePendingAckOrStream = true,
            ),
        )
    }

    @Test
    fun fileChooserAdoptedUriFreshness_enforces8SecondTtlBoundary() {
        val armedAt = 50_000L
        assertTrue(FileChooser.isAdoptedUriFresh(armedAtMs = armedAt, nowMs = armedAt))
        assertTrue(FileChooser.isAdoptedUriFresh(armedAtMs = armedAt, nowMs = armedAt + FileChooser.ADOPT_PENDING_URI_TTL_MS))
        assertFalse(FileChooser.isAdoptedUriFresh(armedAtMs = armedAt, nowMs = armedAt + FileChooser.ADOPT_PENDING_URI_TTL_MS + 1L))
        assertFalse(FileChooser.isAdoptedUriFresh(armedAtMs = armedAt, nowMs = armedAt - 1L))
    }
}

package com.autoframer.core.testing

import com.autoframer.core.fsm.CameraState
import com.autoframer.core.fsm.CameraStateMachine
import com.autoframer.core.fsm.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraStateMachineTest {

    private fun fire(from: CameraState, event: Event) = CameraStateMachine.transition(from, event)

    @Test
    fun happyPathScanToSaved() {
        var s = CameraState.LIVE_PREVIEW
        s = fire(s, Event.ScanStarted).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.SCANNING, s)
        s = fire(s, Event.CandidateFound(stable = true)).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.CANDIDATE_READY, s)
        s = fire(s, Event.UserLocked).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.LOCKED_CROP, s)
        s = fire(s, Event.CaptureRequested).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.CAPTURING, s)
        s = fire(s, Event.Captured).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.GRADING, s)
        s = fire(s, Event.Graded(ok = true)).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.GRADING, s)
        s = fire(s, Event.Saved).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.SAVED, s)
        s = fire(s, Event.Reset).also { assertTrue(it.accepted) }.to
        assertEquals(CameraState.LIVE_PREVIEW, s)
    }

    @Test
    fun manualLockShortcutFromLivePreview() {
        val t = fire(CameraState.LIVE_PREVIEW, Event.UserLocked)
        assertTrue(t.accepted)
        assertEquals(CameraState.LOCKED_CROP, t.to)
    }

    @Test
    fun captureFailureKeepsCrop() {
        val t = fire(CameraState.CAPTURING, Event.CaptureFailed)
        assertEquals(CameraState.LOCKED_CROP, t.to)
        assertTrue(t.accepted)
    }

    @Test
    fun saveFailureKeepsGraded() {
        val t = fire(CameraState.GRADING, Event.SaveFailed)
        assertEquals(CameraState.GRADING, t.to)
        assertTrue(t.isSelfTransition)
    }

    @Test
    fun subjectLostReturnsFromScanningAndCandidate() {
        assertEquals(CameraState.LIVE_PREVIEW, fire(CameraState.SCANNING, Event.CandidateLost).to)
        assertEquals(CameraState.LIVE_PREVIEW, fire(CameraState.CANDIDATE_READY, Event.CandidateLost).to)
    }

    @Test
    fun unlockKeepsCandidate() {
        val t = fire(CameraState.LOCKED_CROP, Event.UserUnlocked)
        assertEquals(CameraState.CANDIDATE_READY, t.to)
    }

    @Test
    fun invalidEventsAreRejectedNotThrown() {
        val cases = listOf(
            CameraState.LIVE_PREVIEW to Event.Captured,
            CameraState.LIVE_PREVIEW to Event.Saved,
            CameraState.LIVE_PREVIEW to Event.CandidateLost,
            CameraState.CAPTURING to Event.CaptureRequested,
            CameraState.GRADING to Event.CaptureRequested,
            CameraState.SAVED to Event.UserLocked,
            CameraState.SCANNING to Event.CaptureRequested,
        )
        for ((state, event) in cases) {
            val t = fire(state, event)
            assertFalse(t.accepted, "$event must be rejected in $state")
            assertEquals(state, t.to)
            assertTrue(t.reason!!.contains("not allowed"))
        }
    }

    @Test
    fun analysisActiveOnlyInUnlockedStates() {
        assertTrue(CameraStateMachine.analysisActive(CameraState.LIVE_PREVIEW))
        assertTrue(CameraStateMachine.analysisActive(CameraState.SCANNING))
        assertTrue(CameraStateMachine.analysisActive(CameraState.CANDIDATE_READY))
        assertFalse(CameraStateMachine.analysisActive(CameraState.LOCKED_CROP))
        assertFalse(CameraStateMachine.analysisActive(CameraState.CAPTURING))
        assertFalse(CameraStateMachine.analysisActive(CameraState.GRADING))
        assertFalse(CameraStateMachine.analysisActive(CameraState.SAVED))
    }

    @Test
    fun everyStateHasResetPath() {
        for (state in CameraState.entries) {
            val t = fire(state, Event.Reset)
            assertTrue(t.accepted, "Reset must be defined in $state")
        }
    }
}

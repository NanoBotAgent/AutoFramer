package com.autoframer.core.testing

import com.autoframer.core.fsm.CameraState
import com.autoframer.core.fsm.CameraStateMachine
import com.autoframer.core.fsm.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Exhaustive verification that the state machine is a TOTAL function: every
 * (state, event) pair in the 7x13 matrix has a defined outcome that matches the
 * documented table exactly. Invalid events must be rejected in place, never
 * throw, and always carry a reason.
 */
class CameraStateMachineExhaustiveTest {

    private val allEvents: List<Event> = listOf(
        Event.ScanStarted,
        Event.CandidateFound(stable = true),
        Event.CandidateFound(stable = false),
        Event.CandidateLost,
        Event.UserLocked,
        Event.UserUnlocked,
        Event.UserAdjusted,
        Event.CaptureRequested,
        Event.Captured,
        Event.CaptureFailed,
        Event.Graded(ok = true),
        Event.Graded(ok = false),
        Event.Saved,
        Event.SaveFailed,
        Event.Reset,
    )

    private fun kindOf(e: Event) = e.javaClass

    private val accepted: Map<CameraState, Set<Class<out Event>>> = mapOf(
        CameraState.LIVE_PREVIEW to setOf(
            Event.ScanStarted::class.java, Event.UserLocked::class.java,
            Event.CaptureRequested::class.java, Event.Reset::class.java,
        ),
        CameraState.SCANNING to setOf(
            Event.CandidateFound::class.java, Event.CandidateLost::class.java,
            Event.Reset::class.java,
        ),
        CameraState.CANDIDATE_READY to setOf(
            Event.UserLocked::class.java, Event.CandidateLost::class.java,
            Event.UserAdjusted::class.java, Event.Reset::class.java,
        ),
        CameraState.LOCKED_CROP to setOf(
            Event.UserAdjusted::class.java, Event.UserUnlocked::class.java,
            Event.CaptureRequested::class.java, Event.Reset::class.java,
        ),
        CameraState.CAPTURING to setOf(
            Event.Captured::class.java, Event.CaptureFailed::class.java,
            Event.Reset::class.java,
        ),
        CameraState.GRADING to setOf(
            Event.Graded::class.java, Event.Saved::class.java,
            Event.SaveFailed::class.java, Event.Reset::class.java,
        ),
        CameraState.SAVED to setOf(Event.Reset::class.java),
    )

    @Test
    fun everyStateEventPairMatchesTheDocumentedTable() {
        var acceptedCount = 0
        for (state in CameraState.entries) {
            for (event in allEvents) {
                val t = CameraStateMachine.transition(state, event)
                val expected = accepted.getValue(state).contains(kindOf(event))
                assertEquals(expected, t.accepted, "$event in $state")
                if (expected) {
                    acceptedCount++
                    assertTrue(t.reason != null && t.reason!!.isNotBlank(), "accepted needs a reason")
                    assertFalse(t.reason!!.contains("not allowed"), "accepted reason misworded")
                } else {
                    assertEquals(state, t.to, "rejection must stay in place")
                    assertTrue(t.reason!!.contains("not allowed"), "rejection must explain itself")
                }
            }
        }
        // The event list contains both CandidateFound variants and both Graded
        // variants, which route to the same table rows: two extra acceptances.
        assertEquals(accepted.values.sumOf { it.size } + 2, acceptedCount, "total accepted pairs")
    }

    @Test
    fun candidateFoundIsAcceptedRegardlessOfStableFlag() {
        // The FSM deliberately trusts the caller's stabilizer; both flags route
        // to the same table row.
        for (stable in booleanArrayOf(true, false)) {
            val t = CameraStateMachine.transition(CameraState.SCANNING, Event.CandidateFound(stable))
            assertTrue(t.accepted)
            assertEquals(CameraState.CANDIDATE_READY, t.to)
        }
    }

    @Test
    fun gradedEventIsAlwaysASelfTransitionRegardlessOfOkFlag() {
        for (ok in booleanArrayOf(true, false)) {
            val t = CameraStateMachine.transition(CameraState.GRADING, Event.Graded(ok))
            assertTrue(t.accepted)
            assertTrue(t.isSelfTransition, "Graded(ok=$ok) must stay in GRADING")
        }
    }

    @Test
    fun savedStateOnlyAcceptsReset() {
        for (event in allEvents) {
            val t = CameraStateMachine.transition(CameraState.SAVED, event)
            assertEquals(kindOf(event) == Event.Reset::class.java, t.accepted, "$event in SAVED")
        }
    }

    @Test
    fun captureRequestedOnlyFromLivePreviewAndLockedCrop() {
        val accepting = CameraState.entries.filter { state ->
            CameraStateMachine.transition(state, Event.CaptureRequested).accepted
        }
        assertEquals(setOf(CameraState.LIVE_PREVIEW, CameraState.LOCKED_CROP), accepting.toSet())
    }

    @Test
    fun resetIsAcceptedEverywhereAndAlwaysReturnsToLivePreview() {
        for (state in CameraState.entries) {
            val t = CameraStateMachine.transition(state, Event.Reset)
            assertTrue(t.accepted, "Reset must work in $state")
            assertEquals(CameraState.LIVE_PREVIEW, t.to)
        }
    }

    @Test
    fun analysisActiveExactlyForTheUnlockedThree() {
        val expected = setOf(CameraState.LIVE_PREVIEW, CameraState.SCANNING, CameraState.CANDIDATE_READY)
        for (state in CameraState.entries) {
            assertEquals(expected.contains(state), CameraStateMachine.analysisActive(state), "$state")
        }
    }

    @Test
    fun fullHappyPathAndBothErrorLoops() {
        // Happy path
        var s = CameraState.LIVE_PREVIEW
        val steps = listOf(
            Event.ScanStarted to CameraState.SCANNING,
            Event.CandidateFound(true) to CameraState.CANDIDATE_READY,
            Event.UserLocked to CameraState.LOCKED_CROP,
            Event.CaptureRequested to CameraState.CAPTURING,
            Event.Captured to CameraState.GRADING,
            Event.Graded(true) to CameraState.GRADING,
            Event.Saved to CameraState.SAVED,
            Event.Reset to CameraState.LIVE_PREVIEW,
        )
        for ((event, expected) in steps) {
            val t = CameraStateMachine.transition(s, event)
            assertTrue(t.accepted, "$event from $s")
            assertEquals(expected, t.to)
            s = t.to
        }
        // Capture failure keeps the crop (retry path).
        val fail = CameraStateMachine.transition(CameraState.CAPTURING, Event.CaptureFailed)
        assertEquals(CameraState.LOCKED_CROP, fail.to)
        // Save failure keeps the graded preview.
        val saveFail = CameraStateMachine.transition(CameraState.GRADING, Event.SaveFailed)
        assertTrue(saveFail.isSelfTransition)
    }

    @Test
    fun unlockKeepsTheCandidateSemanticsDocumented() {
        val t = CameraStateMachine.transition(CameraState.LOCKED_CROP, Event.UserUnlocked)
        assertEquals(CameraState.CANDIDATE_READY, t.to)
        assertTrue(t.reason!!.contains("keep candidate"), "reason documents candidate retention")
    }
}

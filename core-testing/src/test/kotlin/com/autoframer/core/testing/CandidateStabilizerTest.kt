package com.autoframer.core.testing

import com.autoframer.core.fsm.CandidateStabilizer
import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CandidateStabilizerTest {

    @Test
    fun requiresConsecutiveStableFrames() {
        val st = CandidateStabilizer(minStableCount = 3)
        val rect = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        assertNull(st.onCandidate(rect, 0.9f))
        assertNull(st.onCandidate(rect, 0.9f))
        val stable = st.onCandidate(rect, 0.9f)
        assertNotNull(stable)
    }

    @Test
    fun bigJumpResetsStabilityCounter() {
        val st = CandidateStabilizer(minStableCount = 3, iouThreshold = 0.55f)
        val a = CropRect(0.1f, 0.1f, 0.6f, 0.6f)
        val b = CropRect(0.5f, 0.5f, 1f, 1f) // IoU ~ small
        assertNull(st.onCandidate(a, 0.9f))
        assertNull(st.onCandidate(a, 0.9f))
        // Jump: counter restarts at 1
        st.onCandidate(b, 0.9f)
        assertEquals(1, st.stabilityCount)
        assertNull(st.onCandidate(b, 0.9f))
        assertNotNull(st.onCandidate(b, 0.9f))
    }

    @Test
    fun lowScoreBreaksStability() {
        val st = CandidateStabilizer(minStableCount = 2, scoreThreshold = 0.5f)
        val rect = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        assertNull(st.onCandidate(rect, 0.6f))
        assertNull(st.onCandidate(rect, 0.3f), "weak score must reset")
        assertNull(st.onCandidate(rect, 0.6f), "counter restarted after reset")
        assertNotNull(st.onCandidate(rect, 0.6f))
    }

    @Test
    fun smoothingKeepsOutputInsideUnitAndStepsTowardTarget() {
        val st = CandidateStabilizer(minStableCount = 1, smoothing = 0.5f)
        val a = CropRect(0f, 0f, 1f, 1f)
        // First candidate is returned as-is.
        assertEquals(0f, st.onCandidate(a, 0.9f)!!.left, 1e-4f)
        // Second candidate: output steps halfway toward the raw target.
        val b = CropRect(0.5f, 0.5f, 1.5f, 1.5f)
        val out = st.onCandidate(b, 0.9f)
        assertEquals(0.25f, out!!.left, 1e-4f)
        assertEquals(1.0f, out.width, 1e-4f)
        assertTrue(out.left >= 0f && out.right <= 1.25f)
    }

    @Test
    fun lostResets() {
        val st = CandidateStabilizer(minStableCount = 1)
        assertNotNull(st.onCandidate(CropRect(0.2f, 0.2f, 0.8f, 0.8f), 0.9f))
        st.onLost()
        assertEquals(0, st.stabilityCount)
    }
}

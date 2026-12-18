package com.autoframer.core.testing

import com.autoframer.core.fsm.CandidateStabilizer
import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Temporal-hysteresis edge coverage: IoU threshold boundaries, smoothing
 * convergence and semantics, reset/lost behavior, and pathological streams.
 */
class CandidateStabilizerEdgeTest {

    private val a = CropRect(0.1f, 0.1f, 0.6f, 0.6f)
    /** Same rect nudged 0.04: IoU(a, nudged) ~ 0.68 (above the 0.55 default). */
    private val nudged = CropRect(0.14f, 0.14f, 0.64f, 0.64f)
    /** Far rect: IoU ~ 0.22 (below threshold). */
    private val far = CropRect(0.5f, 0.5f, 1f, 1f)

    @Test
    fun iouJustAboveThresholdKeepsTheChain() {
        val st = CandidateStabilizer(minStableCount = 3, iouThreshold = 0.55f)
        assertNull(st.onCandidate(a, 0.9f))
        assertEquals(1, st.stabilityCount)
        assertNull(st.onCandidate(nudged, 0.9f), "IoU ~0.68 must keep the chain")
        assertEquals(2, st.stabilityCount)
        assertNotNull(st.onCandidate(nudged, 0.9f))
    }

    @Test
    fun iouJustBelowThresholdResetsToCountOne() {
        val st = CandidateStabilizer(minStableCount = 3, iouThreshold = 0.55f)
        st.onCandidate(a, 0.9f)
        st.onCandidate(a, 0.9f)
        assertEquals(2, st.stabilityCount)
        assertNull(st.onCandidate(far, 0.9f), "IoU ~0.22 must break the chain")
        assertEquals(1, st.stabilityCount, "jump frame counts as the first of a new chain")
    }

    @Test
    fun scoreExactlyAtThresholdStillCounts() {
        val st = CandidateStabilizer(minStableCount = 2, scoreThreshold = 0.5f)
        assertNull(st.onCandidate(a, 0.5f), "boundary uses >=: this must count")
        assertNotNull(st.onCandidate(a, 0.5f))
    }

    @Test
    fun scoreBelowThresholdDiscardsSmoothingState() {
        val st = CandidateStabilizer(minStableCount = 1, scoreThreshold = 0.5f, smoothing = 0.5f)
        assertNotNull(st.onCandidate(a, 0.6f))
        assertNull(st.onCandidate(a, 0.2f), "weak score resets")
        // After the reset the next good candidate is returned RAW (unsmoothed).
        val out = st.onCandidate(a, 0.6f)
        assertEquals(a, out, "post-reset first frame must not inherit old smoothing")
    }

    @Test
    fun smoothingOneSnapsDirectlyToTarget() {
        val st = CandidateStabilizer(minStableCount = 2, smoothing = 1f)
        assertNull(st.onCandidate(a, 0.9f))
        val out = st.onCandidate(nudged, 0.9f)
        assertEquals(nudged, out, "smoothing=1 must jump to the raw target")
    }

    @Test
    fun smoothingZeroFreezesTheFirstFrame() {
        val st = CandidateStabilizer(minStableCount = 3, smoothing = 0f)
        st.onCandidate(a, 0.9f)
        st.onCandidate(nudged, 0.9f)
        val out = st.onCandidate(nudged, 0.9f)!!
        assertEquals(a, out, "smoothing=0 keeps the very first frame forever")
    }

    @Test
    fun smoothingConvergesMonotonicallyTowardTarget() {
        val st = CandidateStabilizer(minStableCount = 1, smoothing = 0.4f)
        val target = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        st.onCandidate(CropRect(0.45f, 0.45f, 0.55f, 0.55f), 0.9f)
        var prevDist = 1f
        repeat(20) {
            val out = st.onCandidate(target, 0.9f)!!
            val dist = kotlin.math.abs(out.left - target.left)
            assertTrue(dist <= prevDist + 1e-6f, "distance must not grow: $prevDist -> $dist")
            prevDist = dist
        }
        assertTrue(prevDist < 0.01f, "must converge, remaining $prevDist")
    }

    @Test
    fun jumpyStreamNeverStabilizes() {
        val st = CandidateStabilizer(minStableCount = 3)
        repeat(10) { i ->
            val r = if (i % 2 == 0) a else far
            assertNull(st.onCandidate(r, 0.9f), "alternating rects must never settle")
            assertEquals(1, st.stabilityCount)
        }
    }

    @Test
    fun stabilityCountKeepsCountingWhileChainHolds() {
        val st = CandidateStabilizer(minStableCount = 3)
        repeat(5) { st.onCandidate(a, 0.9f) }
        assertTrue(st.stabilityCount >= 5, "chain must keep counting: ${st.stabilityCount}")
    }

    @Test
    fun resetAndLostBothClearEverything() {
        val st = CandidateStabilizer(minStableCount = 1)
        assertNotNull(st.onCandidate(a, 0.9f))
        st.onLost()
        assertEquals(0, st.stabilityCount)
        // First frame after lost is raw again (min 1): fresh start.
        val out = st.onCandidate(nudged, 0.9f)
        assertEquals(nudged, out)
        st.reset()
        assertEquals(0, st.stabilityCount)
    }

    @Test
    fun promotedOutputStaysBoundedWhenTargetsDriftToEdges() {
        val st = CandidateStabilizer(minStableCount = 1, smoothing = 0.5f)
        var out = st.onCandidate(CropRect(0f, 0f, 1f, 1f), 0.9f)
        assertNotNull(out)
        // Drift toward an overhanging target: smoothing lerps, must stay sane.
        out = st.onCandidate(CropRect(-0.2f, -0.2f, 0.8f, 0.8f), 0.9f)
        assertNotNull(out)
        assertTrue(out.left > -0.2f && out.right < 1.0001f, "no overshoot past either side: $out")
    }
}

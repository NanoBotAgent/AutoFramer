package com.autoframer.core.testing

import com.autoframer.core.camera.LensInfo
import com.autoframer.core.camera.LensSelector
import com.autoframer.core.camera.ZoomMath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Zoom/lens selection edge coverage: probed-range clamping boundaries, invalid
 * lens data, selector tie-breaks, and zoom-window math boundaries.
 */
class ZoomLensEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-4f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun lensInfoRejectsInvalidRanges() {
        assertFailsWith<IllegalArgumentException> { LensInfo("x", 0f, 2f, isLogical = true) }
        assertFailsWith<IllegalArgumentException> { LensInfo("x", -1f, 2f, isLogical = true) }
        assertFailsWith<IllegalArgumentException> { LensInfo("x", 2f, 1f, isLogical = true) }
        // Fixed lens: min == max is legal.
        LensInfo("fixed", 1f, 1f, isLogical = true)
    }

    @Test
    fun rangeFactorKnownAnswer() {
        val lens = LensInfo("main", 0.5f, 12.6f, isLogical = true)
        assertNear(lens.rangeFactor, 25.2f)
    }

    @Test
    fun selectorPrefersAnyLogicalOverBetterPhysical() {
        val weakLogical = LensInfo("lg", 1f, 1.2f, isLogical = true)
        val powerfulPhysical = LensInfo("ph", 0.5f, 12.6f, isLogical = false)
        assertEquals(weakLogical, LensSelector.select(listOf(powerfulPhysical, weakLogical)))
    }

    @Test
    fun selectorTieKeepsFirstInList() {
        val first = LensInfo("a", 1f, 3f, isLogical = true)
        val second = LensInfo("b", 1f, 3f, isLogical = true)
        assertEquals(first, LensSelector.select(listOf(first, second)))
    }

    @Test
    fun selectorEmptyListIsNull() = assertNull(LensSelector.select(emptyList()))

    @Test
    fun clampRatioBoundariesAreExact() {
        val lens = LensInfo("main", 0.6f, 8f, isLogical = true)
        assertEquals(0.6f, LensSelector.clampRatio(0.6f, lens), 1e-6f)
        assertEquals(8f, LensSelector.clampRatio(8f, lens), 1e-6f)
        assertEquals(0.6f, LensSelector.clampRatio(-5f, lens), 1e-6f)
        assertEquals(8f, LensSelector.clampRatio(100f, lens), 1e-6f)
        // Fixed-lens: any request clamps to the single supported ratio.
        val fixed = LensInfo("fixed", 1f, 1f, isLogical = true)
        assertEquals(1f, LensSelector.clampRatio(4f, fixed), 1e-6f)
    }

    @Test
    fun zoomForCropKnownAnswersAndClamps() {
        assertNear(ZoomMath.zoomForCrop(0.4f, 1f, 12f), 2.5f)
        assertNear(ZoomMath.zoomForCrop(0.75f, 1f, 12f), 4f / 3f)
        assertNear(ZoomMath.zoomForCrop(1f, 1f, 8f), 1f)
        assertNear(ZoomMath.zoomForCrop(0.01f, 1f, 8f), 8f, msg = "clamped to probed max")
        // Tele-only lens (min > 1) clamps the low end up, never below probed min.
        assertNear(ZoomMath.zoomForCrop(1f, 2f, 5f), 2f)
    }

    @Test
    fun zoomForCropRejectsNonPositiveSpan() {
        assertFailsWith<IllegalArgumentException> { ZoomMath.zoomForCrop(0f, 1f, 5f) }
        assertFailsWith<IllegalArgumentException> { ZoomMath.zoomForCrop(-0.5f, 1f, 5f) }
    }

    @Test
    fun windowCenterThrowsBelowUnity() {
        assertFailsWith<IllegalArgumentException> { ZoomMath.windowCenter(0.5f, 0.5f, 0.99f) }
        assertFailsWith<IllegalArgumentException> { ZoomMath.windowCenter(0.5f, 0.5f, 0f) }
    }

    @Test
    fun windowCenterAtUnityIsAlwaysTheFrameCenter() {
        for (p in listOf(0f to 0f, 0.2f to 0.9f, 1f to 1f)) {
            val (cx, cy) = ZoomMath.windowCenter(p.first, p.second, 1f)
            assertNear(cx, 0.5f); assertNear(cy, 0.5f)
        }
    }

    @Test
    fun windowCenterClampsSymmetrically() {
        val (cx, cy) = ZoomMath.windowCenter(0.02f, 0.98f, 4f) // half window = 0.125
        assertNear(cx, 0.125f)
        assertNear(cy, 0.875f)
        val (cx2, cy2) = ZoomMath.windowCenter(0.5f, 0.5f, 100f)
        assertNear(cx2, 0.5f); assertNear(cy2, 0.5f)
    }

    @Test
    fun zoomForCropIsMonotoneInSpan() {
        var prev = 0f
        var span = 1f
        while (span >= 0.1f) {
            val z = ZoomMath.zoomForCrop(span, 1f, 10f)
            assertTrue(z >= prev, "zoom must not decrease as span shrinks: span=$span")
            prev = z
            span -= 0.05f
        }
    }
}

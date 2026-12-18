package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CropRectTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b ±$eps, got $a $msg")

    @Test
    fun clampsAndRejectsInverted() {
        assertFailsWith<IllegalArgumentException> { CropRect(0.5f, 0f, 0.2f, 1f) }
        assertFailsWith<IllegalArgumentException> { CropRect(0f, 0.8f, 1f, 0.3f) }
    }

    @Test
    fun minSpanAntiCollapse() {
        val tiny = CropRect(0.45f, 0.45f, 0.52f, 0.50f) // 0.07 x 0.05
        val out = tiny.withMinSpan(0.35f)
        assertNear(out.width, 0.35f, msg = "width")
        assertNear(out.height, 0.35f, msg = "height")
        assertTrue(out.left >= 0 && out.right <= 1 && out.top >= 0 && out.bottom <= 1)
    }

    @Test
    fun minSpanNearEdgeShiftsInside() {
        val nearEdge = CropRect(0.9f, 0.1f, 1.0f, 0.3f) // 0.1 x 0.2 at right edge
        val out = nearEdge.withMinSpan(0.35f)
        assertNear(out.width, 0.35f)
        assertNear(out.height, 0.35f)
        assertNear(out.right, 1.0f)
        assertTrue(out.left >= 0f)
    }

    @Test
    fun aspectLockShrinksLongerSideAroundCenter() {
        val wide = CropRect(0.1f, 0.25f, 0.9f, 0.75f) // 0.8 x 0.5 (1.6)
        val locked = wide.withAspect(0.5f) // portrait 1:2
        assertNear(locked.width / locked.height, 0.5f)
        assertNear(locked.centerY, 0.5f)
    }

    @Test
    fun aspectAndMinSpanTogether() {
        val tiny = CropRect(0.48f, 0.48f, 0.52f, 0.52f)
        val out = tiny.withAspectAndMinSpan(9f / 16f, 0.35f)
        assertTrue(out.width >= 0.35f - 1e-3f, "w=${out.width}")
        assertTrue(out.height >= 0.35f - 1e-3f, "h=${out.height}")
        assertNear(out.width / out.height, 9f / 16f, 1e-2f)
        assertTrue(out.left >= 0 && out.right <= 1 && out.top >= 0 && out.bottom <= 1)
    }

    @Test
    fun expandedByAddsBreathingRoomAndStaysInside() {
        val r = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        val e = r.expandedBy(0.1f) // 6% of 0.6 span = 0.06 each side
        assertNear(e.left, 0.14f)
        assertNear(e.top, 0.14f)
        val extreme = CropRect(0.0f, 0.0f, 0.1f, 0.1f).expandedBy(0.5f)
        assertTrue(extreme.left >= 0f && extreme.top >= 0f)
    }

    @Test
    fun iouKnownAnswer() {
        val a = CropRect(0f, 0f, 0.5f, 0.5f)
        val b = CropRect(0.25f, 0.25f, 0.75f, 0.75f)
        // inter = 0.0625, union = 0.4375 → 1/7
        assertNear(a.iou(b), 1f / 7f, 1e-4f)
        assertEquals(1f, a.iou(a), 1e-5f)
        assertEquals(0f, a.iou(CropRect(0.9f, 0.9f, 1f, 1f)), 1e-5f)
    }
}

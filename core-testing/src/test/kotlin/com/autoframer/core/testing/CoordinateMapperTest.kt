package com.autoframer.core.testing

import com.autoframer.core.geometry.CoordinateMapper
import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CoordinateMapperTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-4f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun rotation90ClockwiseKnownAnswers() {
        // buffer top-left → upright top-right
        var p = CoordinateMapper.bufferToUpright(0f, 0f, 90, false)
        assertNear(p.first, 1f); assertNear(p.second, 0f)
        // buffer bottom-right → upright bottom-left
        p = CoordinateMapper.bufferToUpright(1f, 1f, 90, false)
        assertNear(p.first, 0f); assertNear(p.second, 1f)
    }

    @Test
    fun mirrorAppliesInUprightSpace() {
        val p = CoordinateMapper.bufferToUpright(0f, 0.5f, 0, true)
        assertNear(p.first, 1f)
        assertNear(p.second, 0.5f)
    }

    @Test
    fun leftHalfBufferBecomesTopHalfUprightAt90() {
        val leftHalf = CropRect(0f, 0f, 0.5f, 1f)
        val out = CoordinateMapper.bufferToUpright(leftHalf, 90, false)
        assertTrue(out.approxEquals(CropRect(0f, 0f, 1f, 0.5f)), "got $out")
    }

    @Test
    fun fullFrameStaysFullForAllOrientations() {
        for (rot in CoordinateMapper.ROTATIONS) for (m in booleanArrayOf(false, true)) {
            assertEquals(CropRect.FULL, CoordinateMapper.bufferToUpright(CropRect.FULL, rot, m))
        }
    }

    @Test
    fun roundTripForAllOrientationsAndMirror() {
        val rect = CropRect(0.05f, 0.1f, 0.7f, 0.9f)
        for (rot in CoordinateMapper.ROTATIONS) for (m in booleanArrayOf(false, true)) {
            val up = CoordinateMapper.bufferToUpright(rect, rot, m)
            val back = CoordinateMapper.uprightToBuffer(up, rot, m)
            assertTrue(back.approxEquals(rect), "rot=$rot mirrored=$m: $up -> $back")
        }
    }

    @Test
    fun rejectsInvalidRotation() {
        assertFailsWith<IllegalArgumentException> {
            CoordinateMapper.bufferToUpright(0f, 0f, 45, false)
        }
    }

    private fun CropRect.approxEquals(o: CropRect, eps: Float = 1e-4f) =
        kotlin.math.abs(left - o.left) <= eps && kotlin.math.abs(top - o.top) <= eps &&
            kotlin.math.abs(right - o.right) <= eps && kotlin.math.abs(bottom - o.bottom) <= eps
}

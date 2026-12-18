package com.autoframer.core.testing

import com.autoframer.core.geometry.CoordinateMapper
import com.autoframer.core.geometry.CropRect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Coordinate-transform edge coverage: every rotation's point known-answers,
 * mirror composition, rect corner mapping, round-trip properties on a grid of
 * points, and strict rotation validation in both directions.
 */
class CoordinateMapperEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-5f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    private fun assertRectNear(a: CropRect, b: CropRect, eps: Float = 1e-5f, msg: String = "") {
        assertNear(a.left, b.left, eps, "left $msg")
        assertNear(a.top, b.top, eps, "top $msg")
        assertNear(a.right, b.right, eps, "right $msg")
        assertNear(a.bottom, b.bottom, eps, "bottom $msg")
    }

    @Test
    fun rotationsArrayIsExactlyTheFourCardinals() {
        assertEquals(intArrayOf(0, 90, 180, 270).toList(), CoordinateMapper.ROTATIONS.toList())
    }

    @Test
    fun rotation180PointKnownAnswer() {
        val (x, y) = CoordinateMapper.bufferToUpright(0.2f, 0.3f, 180, false)
        assertNear(x, 0.8f); assertNear(y, 0.7f)
    }

    @Test
    fun rotation270PointKnownAnswer() {
        val (x, y) = CoordinateMapper.bufferToUpright(0.2f, 0.3f, 270, false)
        assertNear(x, 0.3f); assertNear(y, 0.8f)
    }

    @Test
    fun mirrorAppliesAfterRotation() {
        // Buffer top-left at 90 -> upright top-right; mirror flips it back left.
        val (x, y) = CoordinateMapper.bufferToUpright(0f, 0f, 90, true)
        assertNear(x, 0f); assertNear(y, 0f)
        // Mirror alone at 0 is a pure x flip.
        val (mx, my) = CoordinateMapper.bufferToUpright(0.7f, 0.4f, 0, true)
        assertNear(mx, 0.3f); assertNear(my, 0.4f)
    }

    @Test
    fun rectMappingMatchesPointMappingForEveryOrientation() {
        val rect = CropRect(0.15f, 0.25f, 0.65f, 0.85f)
        for (rot in CoordinateMapper.ROTATIONS) {
            for (m in booleanArrayOf(false, true)) {
                val asRect = CoordinateMapper.bufferToUpright(rect, rot, m)
                // Map corners manually and compare to the rect union.
                val corners = listOf(
                    CoordinateMapper.bufferToUpright(rect.left, rect.top, rot, m),
                    CoordinateMapper.bufferToUpright(rect.right, rect.top, rot, m),
                    CoordinateMapper.bufferToUpright(rect.left, rect.bottom, rot, m),
                    CoordinateMapper.bufferToUpright(rect.right, rect.bottom, rot, m),
                )
                val expected = CropRect(
                    corners.minOf { it.first }, corners.minOf { it.second },
                    corners.maxOf { it.first }, corners.maxOf { it.second },
                )
                assertRectNear(asRect, expected, msg = "rot=$rot m=$m")
            }
        }
    }

    @Test
    fun topHalfBufferBecomesRightHalfUprightAt90() {
        // Top half (0,0,1,0.5) rotated 90 CW becomes the right half.
        val out = CoordinateMapper.bufferToUpright(CropRect(0f, 0f, 1f, 0.5f), 90, false)
        assertRectNear(out, CropRect(0.5f, 0f, 1f, 1f))
    }

    @Test
    fun leftHalfBufferBecomesBottomHalfUprightAt270() {
        val out = CoordinateMapper.bufferToUpright(CropRect(0f, 0f, 0.5f, 1f), 270, false)
        assertRectNear(out, CropRect(0f, 0.5f, 1f, 1f))
    }

    @Test
    fun pointRoundTripAcrossGridAndAllOrientations() {
        val xs = floatArrayOf(0f, 0.2f, 0.5f, 0.8f, 1f)
        val ys = floatArrayOf(0f, 0.1f, 0.5f, 0.9f, 1f)
        for (rot in CoordinateMapper.ROTATIONS) {
            for (m in booleanArrayOf(false, true)) {
                for (x in xs) for (y in ys) {
                    val (ux, uy) = CoordinateMapper.bufferToUpright(x, y, rot, m)
                    val (bx, by) = CoordinateMapper.uprightToBuffer(ux, uy, rot, m)
                    assertNear(bx, x, msg = "x rot=$rot m=$m")
                    assertNear(by, y, msg = "y rot=$rot m=$m")
                }
            }
        }
    }

    @Test
    fun invalidRotationThrowsInBothDirections() {
        for (bad in intArrayOf(45, -90, 360, 91)) {
            assertFailsWith<IllegalArgumentException> {
                CoordinateMapper.bufferToUpright(0f, 0f, bad, false)
            }
            assertFailsWith<IllegalArgumentException> {
                CoordinateMapper.uprightToBuffer(0f, 0f, bad, false)
            }
            assertFailsWith<IllegalArgumentException> {
                CoordinateMapper.bufferToUpright(CropRect.FULL, bad, false)
            }
        }
    }

    @Test
    fun fullFrameStaysFullEverywhere() {
        for (rot in CoordinateMapper.ROTATIONS) {
            for (m in booleanArrayOf(false, true)) {
                assertRectNear(CropRect.FULL, CoordinateMapper.bufferToUpright(CropRect.FULL, rot, m))
                assertRectNear(CropRect.FULL, CoordinateMapper.uprightToBuffer(CropRect.FULL, rot, m))
            }
        }
    }
}

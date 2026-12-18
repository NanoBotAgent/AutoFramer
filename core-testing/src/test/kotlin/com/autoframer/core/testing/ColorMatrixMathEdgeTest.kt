package com.autoframer.core.testing

import com.autoframer.core.look.ColorMatrixMath
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetParams
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 4x5 color-matrix edge coverage: neutral elements, gamut clamping,
 * associativity, alpha-row preservation, and per-preset sanity.
 */
class ColorMatrixMathEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-4f, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun neutralElementsAreIdentity() {
        val id = ColorMatrixMath.identity()
        assertTrue(ColorMatrixMath.saturation(0f).contentEquals(id), "saturation(0)")
        assertTrue(ColorMatrixMath.contrast(0f).contentEquals(id), "contrast(0)")
        assertTrue(ColorMatrixMath.whiteBalance(0f, 0f).contentEquals(id), "whiteBalance(0,0)")
    }

    @Test
    fun grayscaleMidGrayStaysMid() {
        val (r, g, b) = ColorMatrixMath.apply(ColorMatrixMath.saturation(-1f), 0.5f, 0.5f, 0.5f)
        assertNear(r, 0.5f); assertNear(g, 0.5f); assertNear(b, 0.5f)
    }

    @Test
    fun applyClampsToGamut() {
        // contrast(0.5) => c = 2, offset -0.5.
        val (r, g, b) = ColorMatrixMath.apply(ColorMatrixMath.contrast(0.5f), 1f, 0.5f, 0f)
        assertNear(r, 1f, msg = "high clamp")
        assertNear(g, 0.5f, msg = "pivot untouched")
        assertNear(b, 0f, msg = "low clamp")
    }

    @Test
    fun multiplyIsAssociative() {
        val a = ColorMatrixMath.saturation(0.3f)
        val b = ColorMatrixMath.contrast(0.2f)
        val c = ColorMatrixMath.whiteBalance(0.1f, 0.05f)
        val left = ColorMatrixMath.multiply(a, ColorMatrixMath.multiply(b, c))
        val right = ColorMatrixMath.multiply(ColorMatrixMath.multiply(a, b), c)
        for (i in 0 until ColorMatrixMath.SIZE) {
            assertNear(left[i], right[i], 1e-3f, "index $i")
        }
    }

    @Test
    fun fromParamsNeutralIsIdentity() {
        assertTrue(ColorMatrixMath.fromParams(PresetParams()).contentEquals(ColorMatrixMath.identity()))
    }

    @Test
    fun fromParamsAllPresetsFiniteAndAlphaRowIntact() {
        for (preset in LookPreset.entries) {
            val m = ColorMatrixMath.fromParams(preset.params)
            assertEquals(ColorMatrixMath.SIZE, m.size, "${preset.id} size")
            for (v in m) {
                assertTrue(v.isFinite(), "${preset.id} has non-finite coefficient")
            }
            // Alpha row: 0,0,0,1,0.
            assertNear(m[15], 0f, msg = "${preset.id} a-row r")
            assertNear(m[16], 0f, msg = "${preset.id} a-row g")
            assertNear(m[17], 0f, msg = "${preset.id} a-row b")
            assertNear(m[18], 1f, msg = "${preset.id} a-row a")
            assertNear(m[19], 0f, msg = "${preset.id} a-row offset")
        }
    }

    @Test
    fun composedRawMatricesMatchManualPixelChain() {
        val wb = ColorMatrixMath.whiteBalance(0.2f, 0f)
        val ct = ColorMatrixMath.contrast(0.25f)
        val composed = ColorMatrixMath.multiply(ct, wb) // wb first, then contrast
        val (r1, g1, b1) = ColorMatrixMath.apply(wb, 0.4f, 0.5f, 0.6f)
        val chained = ColorMatrixMath.apply(ct, r1, g1, b1)
        val viaMatrix = ColorMatrixMath.apply(composed, 0.4f, 0.5f, 0.6f)
        assertNear(viaMatrix.first, chained.first, msg = "r")
        assertNear(viaMatrix.second, chained.second, msg = "g")
        assertNear(viaMatrix.third, chained.third, msg = "b")
    }

    @Test
    fun warmCoolAreSymmetricAroundNeutral() {
        val warm = ColorMatrixMath.whiteBalance(0.3f, 0f)
        val cool = ColorMatrixMath.whiteBalance(-0.3f, 0f)
        val (wr, wgn, wb2) = ColorMatrixMath.apply(warm, 0.5f, 0.5f, 0.5f)
        val (cr, cgn, cb) = ColorMatrixMath.apply(cool, 0.5f, 0.5f, 0.5f)
        assertNear(wr, cb, msg = "warm red == cool blue")
        assertNear(cr, wb2, msg = "cool red == warm blue")
        assertNear(wgn, 0.5f, msg = "green untouched by temperature")
    }
}

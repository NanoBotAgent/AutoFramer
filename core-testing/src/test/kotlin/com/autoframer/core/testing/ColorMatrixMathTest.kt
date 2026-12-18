package com.autoframer.core.testing

import com.autoframer.core.look.ColorMatrixMath
import com.autoframer.core.look.LookPreset
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorMatrixMathTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-4f) =
        assertTrue(abs(a - b) <= eps, "expected $b got $a")

    @Test
    fun identityLeavesPixelUnchanged() {
        val (r, g, b) = ColorMatrixMath.apply(ColorMatrixMath.identity(), 0.25f, 0.5f, 0.75f)
        assertNear(r, 0.25f); assertNear(g, 0.5f); assertNear(b, 0.75f)
    }

    @Test
    fun multiplyWithIdentityNeutral() {
        val m = ColorMatrixMath.contrast(0.2f)
        assertTrue(ColorMatrixMath.multiply(m, ColorMatrixMath.identity()).contentEquals(m))
        assertTrue(ColorMatrixMath.multiply(ColorMatrixMath.identity(), m).contentEquals(m))
    }

    @Test
    fun saturationZeroGrayscalesWithRec709Weights() {
        val m = ColorMatrixMath.saturation(-1f)
        val (r, g, b) = ColorMatrixMath.apply(m, 1f, 0f, 0f)
        assertNear(r, 0.2126f); assertNear(g, 0.2126f); assertNear(b, 0.2126f)
        val (r2, g2, b2) = ColorMatrixMath.apply(m, 0f, 1f, 0f)
        assertNear(r2, 0.7152f); assertNear(g2, 0.7152f); assertNear(b2, 0.7152f)
    }

    @Test
    fun contrastPivotsAtMidGray() {
        val m = ColorMatrixMath.contrast(0.25f) // c = 1.5
        val (r, _, b) = ColorMatrixMath.apply(m, 0.25f, 0.5f, 0.75f)
        assertNear(r, 0.125f)
        assertNear(b, 0.875f)
    }

    @Test
    fun whiteBalanceGains() {
        val m = ColorMatrixMath.whiteBalance(0.2f, 0f) // warm: R gain 1.1, B gain 0.9
        val (r, g, b) = ColorMatrixMath.apply(m, 0.5f, 0.5f, 0.5f)
        assertNear(r, 0.55f); assertNear(g, 0.5f); assertNear(b, 0.45f)
    }

    @Test
    fun composeMatchesApplyOrder() {
        val p = LookPreset.HARBOR.params
        val m = ColorMatrixMath.fromParams(p)
        // Manual chain: whiteBalance -> contrast -> saturation
        var tmp = ColorMatrixMath.whiteBalance(p.temperature, p.tint)
        var (r, g, b) = ColorMatrixMath.apply(tmp, 0.4f, 0.5f, 0.6f)
        tmp = ColorMatrixMath.contrast(p.contrast)
        val (r2, g2, b2) = ColorMatrixMath.apply(tmp, r, g, b)
        tmp = ColorMatrixMath.saturation(p.saturation)
        val chained = ColorMatrixMath.apply(tmp, r2, g2, b2)
        val composed = ColorMatrixMath.apply(m, 0.4f, 0.5f, 0.6f)
        assertNear(composed.first, chained.first, 1e-4f)
        assertNear(composed.second, chained.second, 1e-4f)
        assertNear(composed.third, chained.third, 1e-4f)
    }

    @Test
    fun fallbackMatrixIsSize20() {
        for (preset in LookPreset.entries) {
            assertEquals(ColorMatrixMath.SIZE, ColorMatrixMath.fromParams(preset.params).size)
        }
    }
}

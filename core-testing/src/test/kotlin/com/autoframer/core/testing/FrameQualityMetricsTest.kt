package com.autoframer.core.testing

import com.autoframer.core.quality.FrameQualityMetrics
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * Technical image-quality metrics on synthetic ARGB grids: each metric must
 * discriminate the direction it exists for (flat vs detailed, clipped vs
 * balanced, gray vs colorful) and never throw on degenerate input.
 */
class FrameQualityMetricsTest {

    private fun argb(r: Int, g: Int, b: Int) =
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun flat(w: Int, h: Int, value: Int): Pair<IntArray, Pair<Int, Int>> {
        val px = IntArray(w * h) { argb(value, value, value) }
        return px to (w to h)
    }

    /** Deterministic pseudo-random noise (xorshift) — high-frequency detail. */
    private fun noise(w: Int, h: Int, max: Int = 255): Pair<IntArray, Pair<Int, Int>> {
        val px = IntArray(w * h)
        var s = 0x9E3779B9.toInt()
        for (i in px.indices) {
            s = s xor (s shl 13); s = s xor (s shr 17); s = s xor (s shl 5)
            // and-mask first: xorshift signs flip, and % on a negative int is negative.
            val v = (s and 0x7FFFFFFF) % (max + 1)
            px[i] = argb(v, (v * 31) % (max + 1), (v * 17) % (max + 1))
        }
        return px to (w to h)
    }

    private fun blur(px: IntArray, w: Int, h: Int, radius: Int = 1): IntArray {
        // Box blur flattens high-frequency content.
        val out = IntArray(px.size)
        val n = 2 * radius + 1
        fun at(x: Int, y: Int) = px[(y.coerceIn(0, h - 1)) * w + (x.coerceIn(0, w - 1))]
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for (dy in -radius..radius) for (dx in -radius..radius) {
                val p = at(x + dx, y + dy)
                r += (p shr 16 and 0xFF); g += (p shr 8 and 0xFF); b += (p and 0xFF)
            }
            out[y * w + x] = argb(r / (n * n), g / (n * n), b / (n * n))
        }
        return out
    }

    @Test
    fun flatImageScoresZeroSharpness() {
        val (px, dim) = flat(64, 64, 128)
        val m = FrameQualityMetrics.compute(px, dim.first, dim.second)
        assertEquals(0f, m.sharpness, 1e-6f, "flat image must have zero Laplacian energy")
    }

    @Test
    fun noiseScoresSharperThanItsBlur() {
        val (w, h) = 96 to 96
        val (sharp, _) = noise(w, h)
        val blurred = blur(sharp, w, h)
        val mSharp = FrameQualityMetrics.compute(sharp, w, h)
        val mBlur = FrameQualityMetrics.compute(blurred, w, h)
        assertTrue(mSharp.sharpness > mBlur.sharpness + 0.3f,
            "sharpness must drop after blurring: ${mSharp.sharpness} vs ${mBlur.sharpness}")
        assertTrue(mSharp.sharpness > 0.8f, "full-range noise must register as sharp: ${mSharp.sharpness}")
    }

    @Test
    fun sharpnessOnlyMatchesComputeSharpness() {
        val (w, h) = 64 to 64
        val (px, _) = noise(w, h)
        assertEquals(
            FrameQualityMetrics.compute(px, w, h).sharpness,
            FrameQualityMetrics.sharpnessOnly(px, w, h),
            1e-6f,
        )
    }

    @Test
    fun clippedHighlightsLowerExposure() {
        val (w, h) = 64 to 64
        val mid = flat(w, h, 128).first
        val blown = IntArray(w * h) { i ->
            if (i % 2 == 0) argb(255, 255, 255) else argb(120, 120, 120)
        }
        val mMid = FrameQualityMetrics.compute(mid, w, h)
        val mBlown = FrameQualityMetrics.compute(blown, w, h)
        assertTrue(mBlown.exposure < mMid.exposure,
            "half-clipped-white must score lower exposure: ${mBlown.exposure} vs ${mMid.exposure}")
    }

    @Test
    fun crushedShadowsLowerExposure() {
        val (w, h) = 64 to 64
        val mid = flat(w, h, 128).first
        val crushed = IntArray(w * h) { i ->
            if (i % 2 == 0) argb(0, 0, 0) else argb(120, 120, 120)
        }
        val mCrushed = FrameQualityMetrics.compute(crushed, w, h)
        val mMid = FrameQualityMetrics.compute(mid, w, h)
        assertTrue(mCrushed.exposure < mMid.exposure)
    }

    @Test
    fun balancedSceneKeepsHighExposure() {
        val (w, h) = 64 to 64
        val (px, _) = noise(w, h, max = 180)
        val m = FrameQualityMetrics.compute(px, w, h)
        assertTrue(m.exposure > 0.5f, "no clipping must keep exposure high: ${m.exposure}")
    }

    @Test
    fun flatScoresZeroContrastAndColorfulBeatsGray() {
        val (w, h) = 48 to 48
        val mFlat = FrameQualityMetrics.compute(flat(w, h, 100).first, w, h)
        assertEquals(0f, mFlat.contrast, 1e-3f, "uniform field must have zero RMS contrast")

        val gray = flat(w, h, 128).first
        val colorful = IntArray(w * h) { i ->
            val t = i % 8
            argb(80 + t * 22, 40, 220 - t * 22)
        }
        val mGray = FrameQualityMetrics.compute(gray, w, h)
        val mColorful = FrameQualityMetrics.compute(colorful, w, h)
        assertTrue(mColorful.colorfulness > mGray.colorfulness + 0.3f,
            "colorful grid must beat gray: ${mColorful.colorfulness} vs ${mGray.colorfulness}")
    }

    @Test
    fun largeInputIsStrideSampledButStillDiscriminates() {
        val (w, h) = 500 to 300
        val (sharp, _) = noise(w, h)
        // Blur radius must exceed the sampling stride (ceil(500/96)=6), or the
        // stride grid re-uncorrelates the blurred image and no metric could
        // ever tell the two apart.
        val blurred = blur(sharp, w, h, radius = 7)
        val sSharp = FrameQualityMetrics.sharpnessOnly(sharp, w, h)
        val sBlur = FrameQualityMetrics.sharpnessOnly(blurred, w, h)
        assertTrue(sSharp > sBlur + 0.3f, "stride sampling must preserve discrimination: $sSharp vs $sBlur")
    }

    @Test
    fun degenerateInputsNeverThrow() {
        val zero = FrameQualityMetrics.compute(IntArray(0), 0, 0)
        assertEquals(0f, zero.sharpness)
        assertEquals(0f, zero.exposure)
        val tooSmall = FrameQualityMetrics.compute(IntArray(4), 2, 2)
        assertEquals(0f, tooSmall.sharpness, "grid below 3x3 has no interior for a Laplacian")
        val mismatch = FrameQualityMetrics.compute(IntArray(3), 10, 10)
        assertEquals(0f, mismatch.sharpness, "undersized buffer must be rejected, not crash")
        val single = FrameQualityMetrics.compute(intArrayOf(argb(10, 20, 30)), 1, 1)
        assertEquals(0f, single.sharpness)
    }

    @Test
    fun sameInputYieldsSameMetrics() {
        val (w, h) = 80 to 80
        val (px, _) = noise(w, h)
        val a = FrameQualityMetrics.compute(px, w, h)
        val b = FrameQualityMetrics.compute(px, w, h)
        assertEquals(a, b, "metrics must be deterministic")
    }

    @Test
    fun overallStaysWithinUnitRange() {
        val (w, h) = 64 to 64
        val (px, _) = noise(w, h)
        val m = FrameQualityMetrics.compute(px, w, h)
        assertTrue(m.overall in 0f..1f, "overall must be clamped: ${m.overall}")
        assertTrue(m.sharpness in 0f..1f && m.exposure in 0f..1f &&
            m.contrast in 0f..1f && m.colorfulness in 0f..1f,
            "every metric must live in 0..1")
    }

    @Test
    fun lumaMatchesRec709Weights() {
        assertEquals(0f, FrameQualityMetrics.luma(argb(0, 0, 0)), 1e-6f)
        assertEquals(1f, FrameQualityMetrics.luma(argb(255, 255, 255)), 1e-6f)
        // 0.2126 * 255
        assertEquals(0.2126f, FrameQualityMetrics.luma(argb(255, 0, 0)), 2e-3f)
        // 0.7152 * 255
        assertEquals(0.7152f, FrameQualityMetrics.luma(argb(0, 255, 0)), 2e-3f)
        // 0.0722 * 255
        assertEquals(0.0722f, FrameQualityMetrics.luma(argb(0, 0, 255)), 2e-3f)
    }
}

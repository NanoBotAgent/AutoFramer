package com.autoframer.core.quality

/**
 * Pure technical image-quality metrics computed on an ARGB pixel grid. No
 * Android types — the caller (vision layer) feeds a downscaled IntArray from
 * the analysis bitmap, so these numbers are JVM-testable and deterministic.
 *
 * Metrics:
 *  - sharpness:    mean absolute Laplacian of the sampled luma grid (blur /
 *                  focus measure; flat or out-of-focus regions score ~0)
 *  - exposure:     1 minus a penalty for clipped highlights and crushed
 *                  shadows — blown-out or muddy regions score low
 *  - contrast:     RMS deviation of luma around the mean, normalized
 *  - colorfulness: Hasler-Süsstrunk metric (RG/YB axes), normalized
 */
object FrameQualityMetrics {

    /** Grid sampling cap: larger inputs are stride-sampled to this grid. */
    const val MAX_GRID = 96

    const val CLIP_HI = 0.97f
    const val CLIP_LO = 0.03f

    data class Metrics(
        val sharpness: Float,
        val exposure: Float,
        val contrast: Float,
        val colorfulness: Float,
    ) {
        val overall: Float
            get() = (0.40f * sharpness + 0.30f * exposure + 0.20f * contrast + 0.10f * colorfulness)
                .coerceIn(0f, 1f)
    }

    /** ARGB int (as in Bitmap.getPixels) to Rec.709 luma in 0..1. */
    fun luma(p: Int): Float {
        val r = (p shr 16 and 0xFF) / 255f
        val g = (p shr 8 and 0xFF) / 255f
        val b = (p and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /**
     * Full metric set for an ARGB buffer of dimensions [w]x[h] (row-major,
     * exactly as produced by Bitmap.getPixels). Degenerate inputs (empty,
     * zero-size) yield all-zero metrics — never throws.
     */
    fun compute(pixels: IntArray, w: Int, h: Int): Metrics {
        if (w <= 0 || h <= 0 || pixels.size < w * h) {
            return Metrics(0f, 0f, 0f, 0f)
        }
        val stride = maxOf(1, (maxOf(w, h) + MAX_GRID - 1) / MAX_GRID)
        val gw = (w + stride - 1) / stride
        val gh = (h + stride - 1) / stride
        val grid = FloatArray(gw * gh)
        var i = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                grid[i] = luma(pixels[y * w + x])
                i++
                x += stride
            }
            y += stride
        }
        return Metrics(
            sharpness = laplacianSharpness(grid, gw, gh),
            exposure = exposureScore(grid),
            contrast = contrastScore(grid),
            colorfulness = colorfulnessScore(pixels, w, h, stride),
        )
    }

    /** Standalone sharpness — the per-candidate discriminator in ranking. */
    fun sharpnessOnly(pixels: IntArray, w: Int, h: Int): Float =
        compute(pixels, w, h).sharpness

    /**
     * Mean |4*center − up − down − left − right| on the 0..1 luma grid, scaled
     * ×6 so natural sharp content lands in 0.4..0.8, pure noise saturates at
     * 1.0, and flat/blurry regions sit near 0.
     */
    internal fun laplacianSharpness(grid: FloatArray, w: Int, h: Int): Float {
        if (w < 3 || h < 3) return 0f
        var sum = 0f
        var n = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val c = grid[y * w + x]
                val lap = kotlin.math.abs(4f * c -
                    grid[(y - 1) * w + x] - grid[(y + 1) * w + x] -
                    grid[y * w + x - 1] - grid[y * w + x + 1])
                sum += lap
                n++
            }
        }
        if (n == 0) return 0f
        return ((sum / n) * 6f).coerceIn(0f, 1f)
    }

    /** 1 minus 2.5x the clipped-pixel fraction (highlights + shadows). */
    internal fun exposureScore(grid: FloatArray): Float {
        if (grid.isEmpty()) return 0f
        var clipped = 0
        for (l in grid) {
            if (l > CLIP_HI || l < CLIP_LO) clipped++
        }
        val frac = clipped / grid.size.toFloat()
        return (1f - 2.5f * frac).coerceIn(0f, 1f)
    }

    /** RMS luma deviation around the mean, normalized by 0.30. */
    internal fun contrastScore(grid: FloatArray): Float {
        if (grid.isEmpty()) return 0f
        var mean = 0f
        for (l in grid) mean += l
        mean /= grid.size.toFloat()
        var acc = 0f
        for (l in grid) {
            val d = l - mean
            acc += d * d
        }
        val rms = kotlin.math.sqrt(acc / grid.size.toFloat())
        return (rms / 0.30f).coerceIn(0f, 1f)
    }

    /**
     * Hasler-Süsstrunk colorfulness on the (stride-sampled) pixel grid:
     * sqrt(std_rg² + std_yb²) + 0.3 * sqrt(mean_rg² + mean_yb²), normalized
     * by 0.80 (natural scenes typically measure 0.2..0.6 in 0..1 units).
     */
    internal fun colorfulnessScore(pixels: IntArray, w: Int, h: Int, stride: Int): Float {
        var n = 0
        var sumRg = 0f
        var sumYb = 0f
        var sumRg2 = 0f
        var sumYb2 = 0f
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val p = pixels[y * w + x]
                val r = (p shr 16 and 0xFF) / 255f
                val g = (p shr 8 and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val rg = r - g
                val yb = 0.5f * (r + g) - b
                sumRg += rg
                sumYb += yb
                sumRg2 += rg * rg
                sumYb2 += yb * yb
                n++
                x += stride
            }
            y += stride
        }
        if (n == 0) return 0f
        val meanRg = sumRg / n
        val meanYb = sumYb / n
        val meanRg2 = sumRg2 / n
        val meanYb2 = sumYb2 / n
        val stdRg = kotlin.math.sqrt((meanRg2 - meanRg * meanRg).coerceAtLeast(0f))
        val stdYb = kotlin.math.sqrt((meanYb2 - meanYb * meanYb).coerceAtLeast(0f))
        val metric = kotlin.math.sqrt(stdRg * stdRg + stdYb * stdYb) +
            0.3f * kotlin.math.sqrt(meanRg2 + meanYb2)
        return (metric / 0.80f).coerceIn(0f, 1f)
    }
}

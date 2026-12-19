package com.autoframer.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.quality.FrameQualityMetrics
import com.autoframer.core.quality.BestPictureSelector
import com.autoframer.core.geometry.CropScorer

/**
 * The best-picture analyst: given the ranked compositional candidates from
 * [CropScorer.rankedCrops], computes technical region metrics and the NIMA
 * aesthetic/technical scores (a real, bundled, on-device AI model — no
 * network, no keys) and lets [BestPictureSelector] make the final call.
 *
 * Everything fails soft: when the NIMA models are missing or the interpreter
 * fails, ranking continues on compositional + sharpness signals only. The
 * analysis bitmap is pooled and short-lived; all work here happens before the
 * caller recycles it.
 */
class BestPictureAnalyzer(
    context: Context,
    private val nima: NimaAestheticScorer = NimaAestheticScorer(context),
) {

    /** Region pixels are metric-sampled at most [MAX_REGION_SIDE] on the long side. */
    fun rank(
        bitmap: Bitmap,
        candidates: List<CropScorer.ScoredCrop>,
        incumbent: CropRect?,
    ): BestPictureSelector.Result? {
        if (candidates.isEmpty()) return null
        val w = bitmap.width
        val h = bitmap.height
        val list = ArrayList<BestPictureSelector.Candidate>(candidates.size)
        for (sc in candidates) {
            val px = regionPixels(bitmap, sc.rect)
            val sharp = if (px != null) {
                FrameQualityMetrics.sharpnessOnly(px.first, px.second, px.third)
            } else {
                0f
            }
            val aes = runCatching { nima.scoreAesthetic(bitmap, sc.rect) }.getOrNull()
            val tech = runCatching { nima.scoreTechnical(bitmap, sc.rect) }.getOrNull()
            list.add(
                BestPictureSelector.Candidate(
                    rect = sc.rect,
                    compositional = sc.score,
                    sharpness = sharp,
                    aesthetic = aes,
                    technical = tech,
                ),
            )
        }
        return BestPictureSelector.select(list, incumbent)
    }

    fun close() {
        nima.close()
    }

    /**
     * Extract the crop region as an ARGB IntArray bounded to
     * [MAX_REGION_SIDE] on the long side (stride-sampled by Bitmap.createScaled
     * is wasteful here; a straight region copy is enough for the Laplacian).
     * Returns (pixels, w, h) or null for degenerate regions.
     */
    private fun regionPixels(bitmap: Bitmap, rect: CropRect): Triple<IntArray, Int, Int>? {
        val bw = bitmap.width
        val bh = bitmap.height
        val l = (rect.left * bw).toInt().coerceIn(0, bw - 1)
        val t = (rect.top * bh).toInt().coerceIn(0, bh - 1)
        val r = (rect.right * bw).toInt().coerceIn(l + 1, bw)
        val b = (rect.bottom * bh).toInt().coerceIn(t + 1, bh)
        val w = r - l
        val h = b - t
        if (w < MIN_REGION_PX || h < MIN_REGION_PX) return null
        val stride = maxOf(1, maxOf(w, h) / MAX_REGION_SIDE)
        val sw = (w + stride - 1) / stride
        val sh = (h + stride - 1) / stride
        val out = IntArray(sw * sh)
        var i = 0
        var y = t
        while (y < b) {
            var x = l
            while (x < r) {
                out[i++] = bitmap.getPixel(x, y)
                x += stride
            }
            y += stride
        }
        return Triple(out, sw, sh)
    }

    companion object {
        const val MAX_REGION_SIDE = 128
        const val MIN_REGION_PX = 8
        private const val TAG = "AFBestPicture"
    }
}

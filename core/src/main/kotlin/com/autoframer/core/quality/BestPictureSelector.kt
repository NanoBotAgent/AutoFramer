package com.autoframer.core.quality

import com.autoframer.core.geometry.CropRect

/**
 * The final "which region is the best picture" decision. Combines three
 * independent signals per candidate crop:
 *
 *  - compositional score (CropScorer: subject containment, thirds, penalties)
 *  - aesthetic score from the on-device NIMA model (0..1, nullable — the
 *    model may be missing or fail; missing values are imputed with the mean
 *    of the available scores, or 0.5 when none exist)
 *  - technical sharpness of the region (FrameQualityMetrics Laplacian)
 *
 * Weights shift depending on whether any aesthetic score is present. An
 * incumbent bonus (hysteresis) prevents the overlay from flickering between
 * two near-equal candidates frame to frame. Deterministic: identical inputs
 * produce identical output.
 */
object BestPictureSelector {

    /** Incumbent advantage — a challenger must beat this margin to take over. */
    const val SWITCH_MARGIN = 0.06f

    // Weights when the aesthetic model is available.
    const val W_COMPOSITIONAL = 0.45f
    const val W_AESTHETIC = 0.35f
    const val W_SHARPNESS = 0.20f

    // Weights when no aesthetic scores exist (model unavailable).
    const val W_COMP_NO_AI = 0.55f
    const val W_SHARP_NO_AI = 0.45f

    /** IoU above which a candidate counts as "the incumbent region". */
    const val INCUMBENT_IOU = 0.92f

    data class Candidate(
        val rect: CropRect,
        val compositional: Float,
        val sharpness: Float,
        val aesthetic: Float? = null,
        val technical: Float? = null,
    )

    data class Result(
        val rect: CropRect,
        val score: Float,
        val aesthetic: Float?,
        val technical: Float?,
    )

    /**
     * Pick the best candidate. Returns null for an empty list. Ties break to
     * the earlier candidate (stable, first-wins).
     */
    fun select(candidates: List<Candidate>, incumbent: CropRect? = null): Result? {
        if (candidates.isEmpty()) return null

        val aestheticValues = candidates.mapNotNull { it.aesthetic }
        val anyAesthetic = aestheticValues.isNotEmpty()
        val imputed = if (aestheticValues.isEmpty()) {
            0.5f
        } else {
            aestheticValues.sum() / aestheticValues.size
        }

        var bestIdx = 0
        var bestScore = Float.NEGATIVE_INFINITY
        for ((idx, cand) in candidates.withIndex()) {
            val aes = cand.aesthetic ?: imputed
            val combined = if (anyAesthetic) {
                W_COMPOSITIONAL * cand.compositional +
                    W_AESTHETIC * aes +
                    W_SHARPNESS * cand.sharpness
            } else {
                W_COMP_NO_AI * cand.compositional + W_SHARP_NO_AI * cand.sharpness
            }
            var score = combined.coerceIn(0f, 1f)
            if (incumbent != null && cand.rect.iou(incumbent) >= INCUMBENT_IOU) {
                score += SWITCH_MARGIN
            }
            if (score > bestScore) {
                bestScore = score
                bestIdx = idx
            }
        }
        val winner = candidates[bestIdx]
        return Result(
            rect = winner.rect,
            score = bestScore.coerceIn(0f, 1f),
            aesthetic = winner.aesthetic,
            technical = winner.technical,
        )
    }
}

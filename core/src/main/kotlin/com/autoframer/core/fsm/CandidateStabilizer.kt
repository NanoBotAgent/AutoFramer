package com.autoframer.core.fsm

import com.autoframer.core.geometry.CropRect

/**
 * Temporal hysteresis so the yellow box does not flicker: a candidate is only
 * promoted after [minStableCount] consecutive frames whose RAW rect overlaps
 * the previous RAW candidate with IoU >= [iouThreshold] and score >=
 * [scoreThreshold]. While stable, the OUTPUT rect is smoothed toward the raw
 * candidate (the IoU gate compares raw values so smoothing can never break
 * the stability chain).
 */
class CandidateStabilizer(
    private val minStableCount: Int = 3,
    private val iouThreshold: Float = 0.55f,
    private val scoreThreshold: Float = 0.5f,
    private val smoothing: Float = 0.4f,
) {
    private var lastRaw: CropRect? = null
    private var smoothed: CropRect? = null
    private var stableCount = 0

    /**
     * Feed a scored candidate. Returns the smoothed rect when stable (state may
     * promote to CANDIDATE_READY), or null while unstable.
     */
    fun onCandidate(rect: CropRect, score: Float): CropRect? {
        if (score < scoreThreshold) {
            reset()
            return null
        }
        val prev = lastRaw
        stableCount = if (prev == null || prev.iou(rect) >= iouThreshold) stableCount + 1 else 1
        lastRaw = rect
        smoothed = smoothed?.lerp(rect, smoothing) ?: rect
        return if (stableCount >= minStableCount) smoothed else null
    }

    fun onLost() = reset()

    fun reset() {
        lastRaw = null
        smoothed = null
        stableCount = 0
    }

    val stabilityCount: Int get() = stableCount
}

private fun CropRect.lerp(target: CropRect, t: Float): CropRect {
    fun a(x: Float, y: Float) = x + (y - x) * t
    return CropRect(a(left, target.left), a(top, target.top), a(right, target.right), a(bottom, target.bottom))
}

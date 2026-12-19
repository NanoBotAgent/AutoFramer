package com.autoframer.core.camera

/**
 * Pure lens/zoom logic. No CameraX types — the Android layer adapts real
 * CameraInfo/ZoomState into [LensInfo] so decisions are testable and there is
 * zero hardcoded `.5x`/`2.6x` anywhere.
 */
data class LensInfo(
    val id: String,
    val zoomMin: Float,
    val zoomMax: Float,
    val isLogical: Boolean,
) {
    init {
        require(zoomMin > 0f && zoomMax >= zoomMin) { "invalid zoom range [$zoomMin, $zoomMax]" }
    }
    val rangeFactor: Float get() = zoomMax / zoomMin
}

object LensSelector {

    /**
     * Pick the lens to bind: prefer a logical ( fused) camera with the widest
     * range; otherwise the widest physical lens; null when nothing is usable.
     */
    fun select(lenses: List<LensInfo>): LensInfo? {
        if (lenses.isEmpty()) return null
        val logical = lenses.filter { it.isLogical }
        val bestLogical = logical.maxByOrNull { it.rangeFactor }
        val bestAny = lenses.maxByOrNull { it.rangeFactor }
        return bestLogical ?: bestAny
    }

    fun clampRatio(ratio: Float, lens: LensInfo): Float = ratio.coerceIn(lens.zoomMin, lens.zoomMax)
}

object ZoomMath {

    /**
     * Zoom ratio that makes a locked crop fill the viewfinder: the visible
     * window at zoom z is a square spanning 1/z of the frame, so z = 1/span
     * where [span] must be the crop's LONGEST side — a square window can only
     * ever cover a crop whose both dimensions are <= 1/z. Clamped to the
     * probed range.
     */
    fun zoomForCrop(span: Float, minZoom: Float, maxZoom: Float): Float {
        require(span > 0f) { "crop span must be positive" }
        val z = 1f / span
        return z.coerceIn(minZoom.coerceAtLeast(1e-3f), maxZoom)
    }

    /**
     * Visible-window center at zoom [zoom] for desired center (cx, cy): the
     * window must stay inside the frame: center ∈ [1/(2z), 1 − 1/(2z)].
     */
    fun windowCenter(cx: Float, cy: Float, zoom: Float): Pair<Float, Float> {
        require(zoom >= 1f) { "zoom must be >= 1" }
        val half = 1f / (2f * zoom)
        return cx.coerceIn(half, 1f - half) to cy.coerceIn(half, 1f - half)
    }
}

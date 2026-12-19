package com.autoframer.core.camera

import com.autoframer.core.geometry.CropRect
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Maps a crop rect from full-FOV normalized coordinates into the coordinate
 * space of a capture taken at a given camera zoom, so the saved photo contains
 * exactly the locked crop — and nothing more — even when the camera could not
 * zoom far enough to make the crop fill the frame.
 *
 * CameraX/Camera2 zoom shows a CENTERED window of span 1/z of the full field
 * of view (center clamped so the window stays inside the frame — the same
 * clamp as [ZoomMath.windowCenter]). This module is the inverse mapping and is
 * pure Kotlin, so it is fully JVM-testable.
 */
object ZoomCropMapper {

    /** Below this many pixels on a side, a mapped crop is considered degenerate. */
    const val MIN_CROP_PX = 48

    /**
     * Project [crop] (normalized in the full-FOV frame) into normalized
     * coordinates of the captured frame, i.e. the centered window of span
     * 1/[zoom] at clamped center ([winCx], [winCy]).
     *
     * [mirrored] marks crop coordinates that live in a horizontally mirrored
     * (front-camera display) space; the capture itself is never mirrored, so
     * x is un-mirrored before projecting.
     *
     * Returns null for degenerate inputs (empty crop, zero span after
     * projection, fully outside the window). Window centers outside the legal
     * clamp are defensively clamped to match [ZoomMath.windowCenter].
     */
    fun cropInWindow(
        crop: CropRect,
        zoom: Float,
        winCx: Float,
        winCy: Float,
        mirrored: Boolean = false,
    ): CropRect? {
        require(zoom >= 1f) { "zoom must be >= 1, was $zoom" }
        if (crop.area <= 0f) return null

        val half = 1f / (2f * zoom)
        val cx = winCx.coerceIn(half, 1f - half)
        val cy = winCy.coerceIn(half, 1f - half)
        val winL = cx - half
        val winT = cy - half

        fun project(x: Float): Float = (x - winL) * zoom
        fun mapY(v: Float): Float = (v - winT) * zoom

        // Mirrored crop coordinates live in display space: un-mirror FIRST
        // (u_raw = 1 - u), which swaps the edges, then project.
        val l: Float
        val r: Float
        if (mirrored) {
            l = project(1f - crop.right)
            r = project(1f - crop.left)
        } else {
            l = project(crop.left)
            r = project(crop.right)
        }
        val t = mapY(crop.top)
        val b = mapY(crop.bottom)
        if (r - l < CropRect.EPS || b - t < CropRect.EPS) return null

        val clipped = CropRect(
            l.coerceIn(0f, 1f),
            t.coerceIn(0f, 1f),
            r.coerceIn(0f, 1f),
            b.coerceIn(0f, 1f),
        )
        return if (clipped.area <= 0f) null else clipped
    }

    /**
     * Convert a normalized rect to pixel bounds on a [w]x[h] bitmap, rounding
     * outward (floor/ceil) and clamping to the bitmap. Returns null when the
     * rect degenerates (no pixels, or span below [minSpanPx] on either side —
     * cropping to a sliver would look worse than keeping the full frame).
     */
    fun toPixels(rect: CropRect, w: Int, h: Int, minSpanPx: Int = MIN_CROP_PX): PixelRect? {
        if (w <= 0 || h <= 0) return null
        val l = floor(rect.left * w).toInt().coerceIn(0, w)
        val t = floor(rect.top * h).toInt().coerceIn(0, h)
        val r = ceil(rect.right * w).toInt().coerceIn(0, w)
        val b = ceil(rect.bottom * h).toInt().coerceIn(0, h)
        if (r - l <= 0 || b - t <= 0) return null
        if (r - l < minSpanPx || b - t < minSpanPx) return null
        return PixelRect(l, t, r, b)
    }
}

/** Integer pixel bounds (right/bottom exclusive), as Bitmap.createBitmap wants. */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

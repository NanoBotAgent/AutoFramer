package com.autoframer.core.geometry

/**
 * Maps rectangles between the raw analysis-buffer space (as delivered by
 * CameraX ImageAnalysis, sensor orientation) and the upright viewfinder space,
 * across all four rotations and front-camera mirroring.
 *
 * Convention: `rotationDegrees` is the clockwise rotation needed to display the
 * buffer upright (CameraX `ImageInfo.rotationDegrees`). Mirror is applied in
 * upright space (front camera previews are mirrored horizontally).
 */
object CoordinateMapper {

    val ROTATIONS = intArrayOf(0, 90, 180, 270)

    fun bufferToUpright(x: Float, y: Float, rotationDegrees: Int, mirrored: Boolean): Pair<Float, Float> {
        val (ux, uy) = when (rotationDegrees) {
            0 -> x to y
            90 -> (1f - y) to x
            180 -> (1f - x) to (1f - y)
            270 -> y to (1f - x)
            else -> throw IllegalArgumentException("rotation must be 0/90/180/270, got $rotationDegrees")
        }
        return if (mirrored) (1f - ux) to uy else ux to uy
    }

    fun uprightToBuffer(x: Float, y: Float, rotationDegrees: Int, mirrored: Boolean): Pair<Float, Float> {
        val (mx, my) = if (mirrored) (1f - x) to y else x to y
        return when (rotationDegrees) {
            0 -> mx to my
            90 -> my to (1f - mx)
            180 -> (1f - mx) to (1f - my)
            270 -> (1f - my) to mx
            else -> throw IllegalArgumentException("rotation must be 0/90/180/270, got $rotationDegrees")
        }
    }

    fun bufferToUpright(rect: CropRect, rotationDegrees: Int, mirrored: Boolean): CropRect =
        mapRect(rect) { x, y -> bufferToUpright(x, y, rotationDegrees, mirrored) }

    fun uprightToBuffer(rect: CropRect, rotationDegrees: Int, mirrored: Boolean): CropRect =
        mapRect(rect) { x, y -> uprightToBuffer(x, y, rotationDegrees, mirrored) }

    /** Rects stay axis-aligned under 90-degree steps + mirror: map corners, union. */
    private inline fun mapRect(rect: CropRect, transform: (Float, Float) -> Pair<Float, Float>): CropRect {
        val a = transform(rect.left, rect.top)
        val b = transform(rect.right, rect.top)
        val c = transform(rect.left, rect.bottom)
        val d = transform(rect.right, rect.bottom)
        val xs = listOf(a.first, b.first, c.first, d.first)
        val ys = listOf(a.second, b.second, c.second, d.second)
        return CropRect(xs.min(), ys.min(), xs.max(), ys.max())
    }
}

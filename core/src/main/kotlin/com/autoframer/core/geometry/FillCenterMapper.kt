package com.autoframer.core.geometry

/**
 * Maps a normalized upright-frame rect to viewfinder pixel coordinates under
 * PreviewView's default FILL_CENTER transform (scale up to cover, center crop
 * the overflow). Pure math; an instrumented test verifies it on a real device.
 */
object FillCenterMapper {

    data class ViewRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * @param rect normalized rect in upright frame space
     * @param frameW/frameH upright frame pixel size
     * @param mirrored front camera: display is mirrored horizontally
     */
    fun uprightRectToView(
        rect: CropRect,
        frameW: Float,
        frameH: Float,
        viewW: Float,
        viewH: Float,
        mirrored: Boolean,
    ): ViewRect {
        require(frameW > 0 && frameH > 0 && viewW > 0 && viewH > 0) { "sizes must be positive" }
        val scale = maxOf(viewW / frameW, viewH / frameH)
        val dw = frameW * scale
        val dh = frameH * scale
        val ox = (viewW - dw) / 2f
        val oy = (viewH - dh) / 2f

        fun px(nx: Float): Float {
            val fx = if (mirrored) frameW - nx * frameW else nx * frameW
            return fx * scale + ox
        }
        fun py(ny: Float): Float = ny * frameH * scale + oy

        val l = px(rect.left)
        val r = px(rect.right)
        val t = py(rect.top)
        val b = py(rect.bottom)
        return ViewRect(minOf(l, r), t, maxOf(l, r), b)
    }

    /** Inverse: view pixels -> normalized upright rect. */
    fun viewToUprightRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        frameW: Float,
        frameH: Float,
        viewW: Float,
        viewH: Float,
        mirrored: Boolean,
    ): CropRect {
        val scale = maxOf(viewW / frameW, viewH / frameH)
        val dw = frameW * scale
        val dh = frameH * scale
        val ox = (viewW - dw) / 2f
        val oy = (viewH - dh) / 2f

        fun nx(px: Float): Float {
            val fx = (px - ox) / scale / frameW
            return if (mirrored) 1f - fx else fx
        }
        fun ny(py: Float): Float = (py - oy) / scale / frameH

        val l = nx(left)
        val r = nx(right)
        val t = ny(top)
        val b = ny(bottom)
        return CropRect(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
    }
}

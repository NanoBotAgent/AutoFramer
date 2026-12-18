package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.FillCenterMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FillCenterMapperTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f) =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a")

    @Test
    fun identityWhenAspectsMatch() {
        val r = CropRect(0.2f, 0.3f, 0.8f, 0.7f)
        val v = FillCenterMapper.uprightRectToView(r, 1000f, 1000f, 1000f, 1000f, false)
        assertNear(v.left, 200f); assertNear(v.right, 800f)
        assertNear(v.top, 300f); assertNear(v.bottom, 700f)
    }

    @Test
    fun wideFrameInSquareViewCropsSides() {
        // frame 200x100 in 100x100 view: scale 1, offset x = -50
        val visible = FillCenterMapper.uprightRectToView(CropRect(0.25f, 0f, 0.75f, 1f), 200f, 100f, 100f, 100f, false)
        assertNear(visible.left, 0f)
        assertNear(visible.right, 100f)
        // rect wider than visible → clamped edges
        val full = FillCenterMapper.uprightRectToView(CropRect.FULL, 200f, 100f, 100f, 100f, false)
        assertNear(full.left, -50f)
        assertNear(full.right, 150f)
    }

    @Test
    fun frontMirrorFlipsX() {
        val leftHalf = CropRect(0f, 0f, 0.5f, 1f)
        val v = FillCenterMapper.uprightRectToView(leftHalf, 100f, 100f, 100f, 100f, true)
        assertNear(v.left, 50f)
        assertNear(v.right, 100f)
    }

    @Test
    fun inverseRoundTrip() {
        val rect = CropRect(0.1f, 0.2f, 0.6f, 0.9f)
        val v = FillCenterMapper.uprightRectToView(rect, 4000f, 3000f, 1080f, 2400f, true)
        val back = FillCenterMapper.viewToUprightRect(v.left, v.top, v.right, v.bottom, 4000f, 3000f, 1080f, 2400f, true)
        assertTrue(back.approxEquals(rect), "got $back")
    }

    @Test
    fun portraitCropVisibleFullyInView() {
        // 9:16 crop inside 4:3 frame shown in 9:16 view: fully visible, x-cropped frame
        val crop = CropRect(0.3f, 0f, 0.675f, 1f) // width 0.375 of 4:3 → 9:16
        val frameW = 640f; val frameH = 480f
        val viewW = 1080f; val viewH = 1920f
        val v = FillCenterMapper.uprightRectToView(crop, frameW, frameH, viewW, viewH, false)
        assertTrue(v.left >= 0f && v.right <= viewW && v.top >= 0f && v.bottom <= viewH)
    }

    private fun CropRect.approxEquals(o: CropRect, eps: Float = 1e-3f) =
        kotlin.math.abs(left - o.left) <= eps && kotlin.math.abs(top - o.top) <= eps &&
            kotlin.math.abs(right - o.right) <= eps && kotlin.math.abs(bottom - o.bottom) <= eps
}

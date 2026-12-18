package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.FillCenterMapper
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * FILL_CENTER viewfinder mapping edge coverage: mirror symmetry, extreme
 * aspect mismatches, exact-fill crops, inverse round trips across frames, and
 * input validation.
 */
class FillCenterMapperEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun rejectsNonPositiveSizes() {
        val r = CropRect.FULL
        assertFailsWith<IllegalArgumentException> {
            FillCenterMapper.uprightRectToView(r, 0f, 100f, 100f, 100f, false)
        }
        assertFailsWith<IllegalArgumentException> {
            FillCenterMapper.uprightRectToView(r, 100f, 100f, 0f, 100f, false)
        }
        assertFailsWith<IllegalArgumentException> {
            FillCenterMapper.uprightRectToView(r, 100f, -1f, 100f, 100f, false)
        }
    }

    @Test
    fun fullFrameMirrorIsSymmetric() {
        // Mirroring the full frame maps it onto itself.
        val plain = FillCenterMapper.uprightRectToView(CropRect.FULL, 640f, 480f, 1080f, 1920f, false)
        val mirrored = FillCenterMapper.uprightRectToView(CropRect.FULL, 640f, 480f, 1080f, 1920f, true)
        assertNear(plain.left, mirrored.left, msg = "left")
        assertNear(plain.right, mirrored.right, msg = "right")
        assertNear(plain.top, mirrored.top, msg = "top")
        assertNear(plain.bottom, mirrored.bottom, msg = "bottom")
    }

    @Test
    fun mirroredPointPlusUnmirroredPointEqualsViewWidth() {
        // px_mirrored(x) + px(x) == viewW for every x.
        val frameW = 640f; val frameH = 480f; val viewW = 1080f; val viewH = 1920f
        var x = 0f
        while (x <= 1f) {
            val vr = FillCenterMapper.uprightRectToView(
                CropRect.centerSpan(x, 0.5f, 0.02f, 0.02f), frameW, frameH, viewW, viewH, false,
            )
            val vm = FillCenterMapper.uprightRectToView(
                CropRect.centerSpan(x, 0.5f, 0.02f, 0.02f), frameW, frameH, viewW, viewH, true,
            )
            assertNear(vr.left + vm.right, viewW, 0.5f, "x=$x")
            assertNear(vr.right + vm.left, viewW, 0.5f, "x=$x")
            x += 0.25f
        }
    }

    @Test
    fun landscapeFrameInPortraitViewOverflowsHorizontally() {
        // Frame 1920x1080 in view 1080x1920: scale = 1920/1080 ≈ 1.778,
        // displayed 3413x1920 — the WIDTH overflows, the height fits exactly.
        val v = FillCenterMapper.uprightRectToView(CropRect.FULL, 1920f, 1080f, 1080f, 1920f, false)
        assertTrue(v.left < 0f, "must overflow left: ${v.left}")
        assertTrue(v.right > 1080f, "must overflow right: ${v.right}")
        assertNear(v.top, 0f, msg = "height fits exactly")
        assertNear(v.bottom, 1920f, msg = "height fits exactly")
        assertNear(v.right - v.left, 1920f * (1920f / 1080f), 1f, msg = "displayed width")
    }

    @Test
    fun cropMatchingViewAspectFillsTheViewExactly() {
        // Frame 4000x3000 in view 1080x1920: scale 0.64, overflow x.
        // Centered crop of width 1080/(4000*0.64) fills the view exactly.
        val cropW = 1080f / (4000f * 0.64f)
        val crop = CropRect.centerSpan(0.5f, 0.5f, cropW, 1f)
        val v = FillCenterMapper.uprightRectToView(crop, 4000f, 3000f, 1080f, 1920f, false)
        assertNear(v.left, 0f, 0.05f, msg = "left")
        assertNear(v.right, 1080f, 0.05f, msg = "right")
        assertNear(v.top, 0f, 0.05f, msg = "top")
        assertNear(v.bottom, 1920f, 0.05f, msg = "bottom")
    }

    @Test
    fun inverseRoundTripAcrossFramesAndMirrorFlags() {
        val rect = CropRect(0.1f, 0.2f, 0.6f, 0.9f)
        val frames = listOf(
            floatArrayOf(4000f, 3000f, 1080f, 2400f),
            floatArrayOf(640f, 480f, 1080f, 1920f),
            floatArrayOf(1920f, 1080f, 1080f, 1920f),
            floatArrayOf(1280f, 720f, 720f, 1280f),
        )
        for (f in frames) {
            for (m in booleanArrayOf(false, true)) {
                val v = FillCenterMapper.uprightRectToView(
                    rect, f[0], f[1], f[2], f[3], m,
                )
                val back = FillCenterMapper.viewToUprightRect(
                    v.left, v.top, v.right, v.bottom, f[0], f[1], f[2], f[3], m,
                )
                assertNear(back.left, rect.left, 1e-3f, "l f=${f.toList()} m=$m")
                assertNear(back.top, rect.top, 1e-3f, "t")
                assertNear(back.right, rect.right, 1e-3f, "r")
                assertNear(back.bottom, rect.bottom, 1e-3f, "b")
            }
        }
    }

    @Test
    fun mirroredSubRectFlipsHorizontalBand() {
        // Normalized left half must appear on the screen-right half band
        // when the preview is mirrored (front camera).
        val leftHalf = CropRect(0f, 0f, 0.5f, 1f)
        val v = FillCenterMapper.uprightRectToView(leftHalf, 640f, 480f, 1080f, 1920f, true)
        assertTrue(v.left >= 540f - 1f, "left half must render on the right: $v")
        assertNear(v.right, 1820f, 1f, msg = "right edge of mirrored band")
    }

    @Test
    fun tinyViewStillProducesFiniteGeometry() {
        val v = FillCenterMapper.uprightRectToView(CropRect.FULL, 640f, 480f, 2f, 2f, false)
        assertTrue(v.left.isFinite() && v.right.isFinite() && v.top.isFinite() && v.bottom.isFinite())
        // 640x480 frame in a 2x2 square view: scale = 2/480, width overflows.
        assertNear(v.top, 0f, msg = "height fits exactly")
        assertNear(v.bottom, 2f, msg = "height fits exactly")
        assertNear(v.right - v.left, 640f * (2f / 480f), 0.01f, msg = "displayed width")
    }
}

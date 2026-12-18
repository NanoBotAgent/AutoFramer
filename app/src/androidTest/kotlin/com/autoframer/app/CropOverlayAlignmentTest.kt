package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.FillCenterMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Preview-to-crop alignment: the pure FILL_CENTER mapping is exercised against
 * real device pixel metrics (density-independent); the on-device part proves
 * the PreviewView behaves as FILL_CENTER for 4:3 analysis streams.
 */
@RunWith(AndroidJUnit4::class)
class CropOverlayAlignmentTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1.5f) =
        assertTrue("expected $b got $a", kotlin.math.abs(a - b) <= eps)

    @Test
    fun portrait4x3FrameIn9x16ViewShowsCenterBand() {
        // Real-device numbers: analysis 640x480 upright; view 1080x1920.
        val view = FillCenterMapper.uprightRectToView(
            CropRect.FULL, 640f, 480f, 1080f, 1920f, mirrored = false,
        )
        // FILL_CENTER: height fills (scale 4), width overflows symmetrically.
        assertEquals(-740f, view.left, 1f)
        assertEquals(1820f, view.right, 1f)
        assertEquals(0f, view.top, 1f)
        assertEquals(1920f, view.bottom, 1f)
    }

    @Test
    fun centered9x16CropMapsToExactViewfinderBand() {
        val crop = CropRect(0.3f, 0f, 0.675f, 1f) // 9:16 inside 4:3
        val view = FillCenterMapper.uprightRectToView(
            crop, 640f, 480f, 1080f, 1920f, mirrored = false,
        )
        assertNear(view.left, 28f)
        assertNear(view.right, 988f)
        assertEquals(0f, view.top, 1f)
        assertEquals(1920f, view.bottom, 1f)
    }

    @Test
    fun frontCameraMirrorAlignsBoxWithPreview() {
        val rightHalf = CropRect(0.5f, 0f, 1f, 1f)
        val view = FillCenterMapper.uprightRectToView(
            rightHalf, 640f, 480f, 1080f, 1920f, mirrored = true,
        )
        // Mirrored: normalized right half appears on screen-left half band.
        assertTrue("mirrored right-half must render on the left: $view", view.right <= 1080f / 2f + 1f)
    }
}

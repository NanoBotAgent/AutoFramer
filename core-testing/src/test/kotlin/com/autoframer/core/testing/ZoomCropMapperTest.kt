package com.autoframer.core.testing

import com.autoframer.core.camera.ZoomCropMapper
import com.autoframer.core.camera.ZoomMath
import com.autoframer.core.geometry.CropRect
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * The capture-time crop projection: a locked crop expressed in full-FOV
 * normalized coordinates must land exactly inside the captured frame of a
 * camera zoomed to the target ratio — and only the crop, nothing more, when
 * the zoom clamps below the target.
 */
class ZoomCropMapperTest {

    private fun near(a: Float, b: Float, eps: Float = 1e-4f) = kotlin.math.abs(a - b) <= eps

    @Test
    fun identityAtZoomOne() {
        val crop = CropRect(0.1f, 0.2f, 0.7f, 0.9f)
        val mapped = ZoomCropMapper.cropInWindow(crop, 1f, 0.5f, 0.5f)
        // window = whole frame → identity
        assertEquals(crop, mapped)
    }

    @Test
    fun exactFillWhenZoomMatchesCropSpan() {
        // crop span 0.4 → z = 2.5; center (0.3, 0.5) is inside the legal clamp.
        val crop = CropRect(0.1f, 0.3f, 0.5f, 0.7f)
        val z = ZoomMath.zoomForCrop(crop.minSpan, 1f, 10f)
        assertEquals(2.5f, z, 1e-4f)
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)
        mapped?.let {
            assertEquals(0f, it.left, 1e-4f)
            assertEquals(0f, it.top, 1e-4f)
            assertEquals(1f, it.right, 1e-4f)
            assertEquals(1f, it.bottom, 1e-4f)
            assertTrue(it.area > 0.999f, "crop must fill the capture at the matched zoom")
        } ?: error("exact-fill crop must map, not vanish")
    }

    @Test
    fun edgeCropCenterIsClampedAndStillFills() {
        // crop hugging the left edge: center 0.2 equals the half-window at z=2.5,
        // which is exactly the legal minimum — no further clamp needed.
        val crop = CropRect(0.0f, 0.3f, 0.4f, 0.7f)
        val z = 2.5f
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        assertEquals(0.2f, cx, 1e-4f, "center 0.2 == half-window 0.2 — already the legal minimum")
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)
        mapped?.let {
            assertTrue(it.area > 0.999f, "clamped-edge crop must still fill the capture")
        } ?: error("edge crop must map")
    }

    @Test
    fun clampedZoomDeliversOnlyTheCropNothingMore() {
        // Want 1/0.4 = 2.5x but the lens stops at 2.0 → the window is wider
        // than the crop; the captured frame must then be trimmed to the crop.
        val crop = CropRect(0.1f, 0.3f, 0.5f, 0.7f)
        val z = ZoomMath.zoomForCrop(crop.minSpan, 1f, 2f)
        assertEquals(2f, z, 1e-4f)
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)
        mapped?.let {
            assertTrue(it.left > 0f && it.right < 1f, "crop must sit inside the wider capture")
            assertTrue(it.top > 0f && it.bottom < 1f)
            // crop span 0.4 through a 0.5-span window at z=2 → 0.8 of the capture
            assertEquals(0.8f, it.width, 2e-3f, "crop must be scaled by the window projection")
            assertEquals(0.8f, it.height, 2e-3f)
        } ?: error("clamped-zoom crop must map")
    }

    @Test
    fun mirroredCropFlipsXOnly() {
        val crop = CropRect(0.2f, 0.2f, 0.6f, 0.6f)
        val plain = ZoomCropMapper.cropInWindow(crop, 1.5f, 0.5f, 0.5f, mirrored = false)
        val mirrored = ZoomCropMapper.cropInWindow(crop, 1.5f, 0.5f, 0.5f, mirrored = true)
        plain?.let { p ->
            mirrored?.let { m ->
                // x flips: mappedLeft = 1 - mappedRight
                assertEquals(1f - p.right, m.left, 2e-3f, "mirror must flip x through the window")
                assertEquals(p.top, m.top, 1e-4f, "y must be untouched by mirroring")
                assertEquals(p.width, m.width, 1e-3f)
            } ?: error("mirrored variant must map")
        } ?: error("plain variant must map")
    }

    @Test
    fun zeroSpanAndEmptyCropMapToNothing() {
        assertNull(ZoomCropMapper.cropInWindow(CropRect(0.3f, 0.3f, 0.3f, 0.3f), 2f, 0.5f, 0.5f),
            "zero-area crop must be rejected")
    }

    @Test
    fun zoomBelowOneIsRejected() {
        val crop = CropRect(0.1f, 0.1f, 0.5f, 0.5f)
        assertFailsWith<IllegalArgumentException> {
            ZoomCropMapper.cropInWindow(crop, 0.5f, 0.5f, 0.5f)
        }
    }

    @Test
    fun windowCenterOutsideLegalRangeIsClampedDefensively() {
        val crop = CropRect(0.1f, 0.3f, 0.5f, 0.7f)
        // illegal center 0.05 at z=2.5 (half window = 0.2) → clamp to 0.2
        val mapped = ZoomCropMapper.cropInWindow(crop, 2.5f, winCx = 0.05f, winCy = 0.5f)
        mapped?.let {
            assertTrue(it.area > 0f)
            assertTrue(it.right <= 1f && it.left >= 0f)
        } ?: error("defensive clamp must still map the crop")
    }

    // ---- pixel conversion ----

    @Test
    fun fullFrameConvertsToWholeBitmap() {
        val px = ZoomCropMapper.toPixels(CropRect.FULL, 4000, 3000)
        assertEquals(0, px?.left)
        assertEquals(0, px?.top)
        assertEquals(4000, px?.right)
        assertEquals(3000, px?.bottom)
    }

    @Test
    fun pixelRoundingIsOutwardAndClamped() {
        // 0.1*1000=100, 1/3f*999 = 333.0000067 → ceil = 334 (float representation)
        val px = ZoomCropMapper.toPixels(CropRect(0.1f, 0.0f, 1f / 3f, 1f), 1000, 999)
        assertEquals(100, px?.left)
        assertEquals(334, px?.right)
        assertEquals(999, px?.bottom)
        // beyond the bitmap: clamped
        val clipped = ZoomCropMapper.toPixels(CropRect(-0.5f, -0.5f, 1.5f, 1.5f), 800, 600)
        assertEquals(0, clipped?.left)
        assertEquals(800, clipped?.right)
    }

    @Test
    fun sliverCropsAreRejectedInsteadOfProducingGarbage() {
        assertNull(ZoomCropMapper.toPixels(CropRect(0.0f, 0.0f, 0.001f, 1f), 1000, 1000),
            "a 1-px-wide crop must be rejected (min-span guard)")
        assertNull(ZoomCropMapper.toPixels(CropRect.FULL, 0, 0), "degenerate bitmap must be rejected")
        assertNull(ZoomCropMapper.toPixels(CropRect(1.2f, 0f, 1.5f, 1f), 1000, 1000),
            "fully outside rect must be rejected")
    }

    @Test
    fun minSpanGuardIsConfigurable() {
        val rect = CropRect(0.0f, 0.0f, 0.02f, 1f)
        assertNull(ZoomCropMapper.toPixels(rect, 1000, 1000), "20px < default guard 48")
        val ok = ZoomCropMapper.toPixels(rect, 1000, 1000, minSpanPx = 16)
        assertEquals(20, ok?.width)
    }

    @Test
    fun endToEndMapperMatchesTheZoomMathPipeline() {
        // The exact ViewModel path: locked crop → zoom target (LONGEST span —
        // a square window must cover the crop in BOTH dimensions) → clamped
        // ratio → window center → capture-space crop → pixels.
        val crop = CropRect(0.05f, 0.25f, 0.45f, 0.75f) // 0.4 wide, 0.5 tall
        val lensMin = 1f
        val lensMax = 3f
        val z = ZoomMath.zoomForCrop(maxOf(crop.width, crop.height), lensMin, lensMax)
        assertEquals(2f, z, 1e-4f, "longest span 0.5 → z = 2.0")
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)
        val px = mapped?.let { ZoomCropMapper.toPixels(it, 4000, 3000) }
        px?.let {
            // No clipping in the long dimension: the crop's height fills the
            // window exactly; the width keeps margins inside the capture.
            assertEquals(1f, mapped.height, 2e-3f, "longest dimension must fill exactly")
            assertEquals(0.8f, mapped.width, 2e-3f, "short dimension scales by the window")
            assertTrue(it.width >= (crop.width * 4000).toInt() - 4)
            assertTrue(it.width <= 4000)
            assertTrue(it.height <= 3000)
        } ?: error("pipeline must produce a usable pixel rect")
    }

    @Test
    fun minSpanZoomWouldClipTheLongDimensionRegression() {
        // Regression for the run-7 discovery: sizing the zoom by the crop's
        // MIN span (the old behavior) yields a window smaller than the crop's
        // long side, so the projected crop overflows the capture and gets
        // clipped. With the corrected max-span zoom the projection stays
        // inside the frame.
        val crop = CropRect(0.3f, 0.05f, 0.7f, 0.95f) // 0.4 wide, 0.9 tall
        val zBad = ZoomMath.zoomForCrop(crop.minSpan, 1f, 8f) // 2.5 — the old bug
        val (cxBad, cyBad) = ZoomMath.windowCenter(crop.centerX, crop.centerY, zBad)
        val bad = ZoomCropMapper.cropInWindow(crop, zBad, cxBad, cyBad)
        val badBottom = bad?.bottom ?: error("min-span projection must still map")
        assertEquals(1f, badBottom, 2e-3f)
        assertTrue(badBottom < (crop.height * zBad),
            "the min-span window clips the crop's long side: projected height " +
                "${bad?.height} < ${crop.height * zBad}")

        val zGood = ZoomMath.zoomForCrop(maxOf(crop.width, crop.height), 1f, 8f)
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, zGood)
        val good = ZoomCropMapper.cropInWindow(crop, zGood, cx, cy)
        good?.let {
            assertTrue(it.height <= 1f + 1e-3f && it.top >= -1e-3f,
                "max-span zoom must fit the whole crop: $it")
        } ?: error("max-span zoom must map the crop")
    }
}

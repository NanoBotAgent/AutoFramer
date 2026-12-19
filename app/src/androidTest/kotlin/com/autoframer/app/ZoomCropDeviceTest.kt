package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.camera.ZoomCropMapper
import com.autoframer.core.camera.ZoomMath
import com.autoframer.core.geometry.CropRect
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ZoomCropMapper against REAL bitmaps: the crop projected through the camera
 * zoom window must carve exactly the right region out of a captured frame —
 * validated pixel-by-pixel with quadrant-colored scenes.
 */
@RunWith(AndroidJUnit4::class)
class ZoomCropDeviceTest {

    /** 800x600 with four solid quadrant colors: R G / B W. */
    private fun quadrantBitmap(w: Int = 800, h: Int = 600): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val color = when {
                x < w / 2 && y < h / 2 -> 0xFFFF3B30.toInt() // red
                x >= w / 2 && y < h / 2 -> 0xFF34C759.toInt() // green
                x < w / 2 && y >= h / 2 -> 0xFF007AFF.toInt() // blue
                else -> 0xFFFFFFFF.toInt()                    // white
            }
            px[y * w + x] = color
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun cropAndCheck(
        bmp: Bitmap,
        crop: CropRect,
        zoom: Float,
        winCx: Float,
        winCy: Float,
        expectedColor: Int,
    ) {
        val mapped = ZoomCropMapper.cropInWindow(crop, zoom, winCx, winCy)
        assertNotNull(mapped, "projection must succeed")
        val px = ZoomCropMapper.toPixels(mapped, bmp.width, bmp.height)
        assertNotNull(px, "pixel rect must fit the bitmap")
        val cropped = Bitmap.createBitmap(bmp, px.left, px.top, px.width, px.height)
        try {
            // Sample the interior (away from rounding edges).
            val cx = px.width / 2
            val cy = px.height / 2
            assertEquals(expectedColor, cropped.getPixel(cx, cy), "interior must be the expected quadrant")
        } finally {
            cropped.recycle()
        }
    }

    @Test
    fun identityMappingDeliversExactlyTheCrop() {
        val bmp = quadrantBitmap()
        // Top-left quadrant crop at zoom 1: left-center is inside the red quadrant.
        val crop = CropRect(0.0f, 0.0f, 0.5f, 0.5f)
        val mapped = ZoomCropMapper.cropInWindow(crop, 1f, 0.5f, 0.5f)
        assertEquals(crop, mapped)
        val px = ZoomCropMapper.toPixels(mapped!!, bmp.width, bmp.height)
        assertEquals(400, px?.width)
        assertEquals(300, px?.height)
        val cropped = Bitmap.createBitmap(bmp, px!!.left, px.top, px.width, px.height)
        try {
            assertEquals(0xFFFF3B30.toInt(), cropped.getPixel(200, 150))
        } finally {
            cropped.recycle()
        }
        bmp.recycle()
    }

    @Test
    fun clampedZoomCropCarvesTheRightRegion() {
        val bmp = quadrantBitmap()
        // Crop = center 0.35..0.65 (crosses the middle vertical boundary).
        val crop = CropRect(0.35f, 0.35f, 0.65f, 0.65f)
        val z = 2f // window span 0.5 → crop occupies the central 0.6 of the capture
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)
        val px = ZoomCropMapper.toPixels(mapped!!, bmp.width, bmp.height)
        val cropped = Bitmap.createBitmap(bmp, px!!.left, px.top, px.width, px.height)
        try {
            // The crop center (0.5, 0.5) is the four-corner meeting point;
            // sample slightly off-center inside each sub-quadrant of the crop.
            val w = cropped.width
            val h = cropped.height
            assertEquals(0xFFFF3B30.toInt(), cropped.getPixel(w / 4, h / 4), "top-left of crop is red")
            assertEquals(0xFF34C759.toInt(), cropped.getPixel(3 * w / 4, h / 4), "top-right of crop is green")
            assertEquals(0xFF007AFF.toInt(), cropped.getPixel(w / 4, 3 * h / 4), "bottom-left of crop is blue")
            assertEquals(0xFFFFFFFF.toInt(), cropped.getPixel(3 * w / 4, 3 * h / 4), "bottom-right of crop is white")
        } finally {
            cropped.recycle()
        }
        bmp.recycle()
    }

    @Test
    fun zoomedFullFillDeliversTheWholeCapture() {
        val bmp = quadrantBitmap()
        // Crop span 0.5 at z=2 → the crop fills the entire captured frame.
        val crop = CropRect(0.25f, 0.25f, 0.75f, 0.75f)
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, 2f)
        val mapped = ZoomCropMapper.cropInWindow(crop, 2f, cx, cy)
        val px = ZoomCropMapper.toPixels(mapped!!, bmp.width, bmp.height)
        assertEquals(bmp.width, px?.width, "full-fill projection covers the whole capture")
        assertEquals(bmp.height, px?.height)
        bmp.recycle()
    }

    @Test
    fun mirroredProjectionStillLandsOnTheRightPixels() {
        val bmp = quadrantBitmap()
        // Left half crop mirrored: x flips → the pixels come from the RIGHT half.
        val crop = CropRect(0.0f, 0.0f, 0.5f, 1f)
        val mapped = ZoomCropMapper.cropInWindow(crop, 1f, 0.5f, 0.5f, mirrored = true)
        assertNotNull(mapped)
        assertEquals(0.5f, mapped.left, 1e-3f)
        assertEquals(1f, mapped.right, 1e-3f)
        val px = ZoomCropMapper.toPixels(mapped, bmp.width, bmp.height)
        val cropped = Bitmap.createBitmap(bmp, px!!.left, px.top, px.width, px.height)
        try {
            assertEquals(0xFF34C759.toInt(), cropped.getPixel(cropped.width / 2, cropped.height / 4),
                "mirrored left-crop must read from the green (right) quadrant")
        } finally {
            cropped.recycle()
        }
        bmp.recycle()
    }

    @Test
    fun degenerateProjectionsAreRejectedOnRealSizes() {
        assertNull(ZoomCropMapper.toPixels(CropRect(0f, 0f, 0.0005f, 1f), 800, 600))
        assertNull(ZoomCropMapper.toPixels(CropRect.FULL, 0, 0))
        val bmp = quadrantBitmap(100, 100)
        assertNull(ZoomCropMapper.cropInWindow(CropRect(0.2f, 0.2f, 0.2f, 0.2f), 2f, 0.5f, 0.5f))
        bmp.recycle()
    }

    @Test
    fun projectionIsResolutionIndependent() {
        val big = quadrantBitmap(1600, 1200)
        val small = quadrantBitmap(400, 300)
        val crop = CropRect(0.1f, 0.1f, 0.6f, 0.6f)
        val z = 1.5f
        val (cx, cy) = ZoomMath.windowCenter(crop.centerX, crop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(crop, z, cx, cy)!!
        val pxBig = ZoomCropMapper.toPixels(mapped, big.width, big.height)!!
        val pxSmall = ZoomCropMapper.toPixels(mapped, small.width, small.height)!!
        // Normalized rect identical; pixel rects scale with the bitmap.
        assertEquals(
            pxBig.width.toFloat() / big.width,
            pxSmall.width.toFloat() / small.width,
            0.02f,
            "same normalized projection must give proportional pixel rects",
        )
        // Same CONTENT: sample center color of both crops.
        val cBig = Bitmap.createBitmap(big, pxBig.left, pxBig.top, pxBig.width, pxBig.height)
        val cSmall = Bitmap.createBitmap(small, pxSmall.left, pxSmall.top, pxSmall.width, pxSmall.height)
        try {
            // Sample away from quadrant boundaries: (quarter, quarter) of the
            // crop sits inside the red quadrant at both resolutions.
            assertEquals(cBig.getPixel(cBig.width / 4, cBig.height / 4),
                cSmall.getPixel(cSmall.width / 4, cSmall.height / 4),
                "crops at different resolutions must show the same scene content")
        } finally {
            cBig.recycle()
            cSmall.recycle()
            big.recycle()
            small.recycle()
        }
    }

    @Test
    fun pixelRectStaysInsideTheBitmapForEdgeCrops() {
        val bmp = quadrantBitmap()
        val edgeCrop = CropRect(0.0f, 0.0f, 0.2f, 0.2f)
        val z = 1.6f
        val (cx, cy) = ZoomMath.windowCenter(edgeCrop.centerX, edgeCrop.centerY, z)
        val mapped = ZoomCropMapper.cropInWindow(edgeCrop, z, cx, cy)!!
        val px = ZoomCropMapper.toPixels(mapped, bmp.width, bmp.height)!!
        assertTrue(px.left >= 0 && px.top >= 0 && px.right <= bmp.width && px.bottom <= bmp.height)
        bmp.recycle()
    }
}

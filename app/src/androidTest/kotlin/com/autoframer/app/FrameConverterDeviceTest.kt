package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.vision.BitmapPool
import com.autoframer.vision.FrameConverter
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FrameConverter on-device verification. Critical regression coverage: the
 * original implementation rotated without re-translating, so every 90/180/270
 * frame (the normal portrait-phone case) was drawn entirely OFF the canvas —
 * blank analysis frames. Found by designing this suite; fixed together with it.
 *
 * Pixel mapping conventions verified here (continuous coords, w x h buffer):
 *   rot 0  : out(u,v) = buf(u, v)
 *   rot 90 : out(u,v) = buf(v, h-1-u)   (out is h x w)
 *   rot180 : out(u,v) = buf(w-1-u, h-1-v)
 *   rot270 : out(u,v) = buf(w-1-v, u)   (out is h x w)
 *   mirror : out(u,v) = buf(w-1-u, v)
 *   rot90 + mirror : out(u,v) = buf(v, u)
 */
@RunWith(AndroidJUnit4::class)
class FrameConverterDeviceTest {

    private val pool = BitmapPool(maxBytes = 32L * 1024 * 1024)
    private val converter = FrameConverter(pool, maxSide = 384)

    /** Builds an RGBA_8888 byte buffer where pixel (x,y) has a unique, recognizable color. */
    private fun patternBuffer(w: Int, h: Int): java.nio.ByteBuffer {
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            bytes[i] = ((x * 37 + y * 11) % 256).toByte()     // R
            bytes[i + 1] = ((x * 5 + y * 91) % 256).toByte()  // G
            bytes[i + 2] = ((x * 131 + y * 7) % 256).toByte() // B
            bytes[i + 3] = 0xFF.toByte()                      // A
        }
        return java.nio.ByteBuffer.wrap(bytes)
    }

    private fun bufPixel(w: Int, x: Int, y: Int): Int {
        val r = (x * 37 + y * 11) % 256
        val g = (x * 5 + y * 91) % 256
        val b = (x * 131 + y * 7) % 256
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Asserts out(u,v) equals the expected buffer color within a small tolerance. */
    private fun assertPixel(out: Bitmap, u: Int, v: Int, expected: Int, tol: Int = 2) {
        val p = out.getPixel(u, v)
        val dr = kotlin.math.abs((p shr 16 and 0xFF) - (expected shr 16 and 0xFF))
        val dg = kotlin.math.abs((p shr 8 and 0xFF) - (expected shr 8 and 0xFF))
        val db = kotlin.math.abs((p and 0xFF) - (expected and 0xFF))
        assertTrue(
            dr <= tol && dg <= tol && db <= tol,
            "pixel($u,$v): got $p expected $expected (d=$dr,$dg,$db)",
        )
    }

    private fun convert(w: Int, h: Int, rotation: Int, mirrored: Boolean = false) =
        converter.toUprightPooledBitmap(
            patternBuffer(w, h), w, h, rotation, mirrored, timestampMs = 0L,
        )

    @Test
    fun rotationZeroIsAPixelExactCopy() {
        val w = 96; val h = 64
        val frame = convert(w, h, 0)
        assertEquals(w, frame.bitmap.width)
        assertEquals(h, frame.bitmap.height)
        for ((u, v) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, 12 to 31, w / 2 to h / 2)) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, u, v), tol = 0)
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun rotation90SwapsDimensionsAndMapsPixelsCorrectly() {
        val w = 96; val h = 64
        val frame = convert(w, h, 90)
        assertEquals(h, frame.bitmap.width, "rot 90 must swap width/height")
        assertEquals(w, frame.bitmap.height)
        // out(u,v) = buf(v, h-1-u)
        val samples = listOf(0 to 0, 63 to 0, 0 to 95, 63 to 95, 30 to 40)
        for ((u, v) in samples) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, v, h - 1 - u))
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun rotation180MapsPixelsCorrectly() {
        val w = 96; val h = 64
        val frame = convert(w, h, 180)
        assertEquals(w, frame.bitmap.width); assertEquals(h, frame.bitmap.height)
        for ((u, v) in listOf(0 to 0, 95 to 63, 0 to 63, 95 to 0, 50 to 20)) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, w - 1 - u, h - 1 - v))
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun rotation270MapsPixelsCorrectly() {
        val w = 96; val h = 64
        val frame = convert(w, h, 270)
        assertEquals(h, frame.bitmap.width, "rot 270 must swap width/height")
        assertEquals(w, frame.bitmap.height)
        // out(u,v) = buf(w-1-v, u)
        val samples = listOf(0 to 0, 63 to 0, 0 to 95, 63 to 95, 44 to 11)
        for ((u, v) in samples) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, w - 1 - v, u))
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun mirroredRotationZeroFlipsHorizontally() {
        val w = 32; val h = 24
        val frame = convert(w, h, 0, mirrored = true)
        for ((u, v) in listOf(0 to 0, 31 to 0, 0 to 23, 31 to 23, 7 to 9)) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, w - 1 - u, v))
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun mirroredRotation90IsTheTranspose() {
        val w = 32; val h = 24
        val frame = convert(w, h, 90, mirrored = true)
        assertEquals(h, frame.bitmap.width)
        assertEquals(w, frame.bitmap.height)
        // out(u,v) = buf(v, u)
        val samples = listOf(0 to 0, 23 to 0, 0 to 31, 23 to 31, 9 to 15)
        for ((u, v) in samples) {
            assertPixel(frame.bitmap, u, v, bufPixel(w, v, u))
        }
        converter.releaseFrame(frame)
    }

    @Test
    fun largeFramesAreDownscaledToMaxSide() {
        // Dedicated layout: top half dark, bottom half bright.
        val w = 640; val h = 480
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val v: Byte = (if (y < h / 2) 30 else 230).toByte()
            bytes[i] = v; bytes[i + 1] = v; bytes[i + 2] = v; bytes[i + 3] = 0xFF.toByte()
        }
        val frame = converter.toUprightPooledBitmap(
            java.nio.ByteBuffer.wrap(bytes), w, h, 0, false, timestampMs = 0L,
        )
        assertEquals(384, frame.bitmap.width, "longest side must cap at maxSide")
        assertEquals(288, frame.bitmap.height)
        val top = frame.bitmap.getPixel(192, 40)
        val bottom = frame.bitmap.getPixel(192, 250)
        assertTrue((top and 0xFF) < 80, "top region must stay dark: $top")
        assertTrue((bottom and 0xFF) > 160, "bottom region must stay bright: $bottom")
        converter.releaseFrame(frame)
    }

    @Test
    fun smallFramesAreNotUpscaled() {
        val frame = convert(64, 48, 0)
        assertEquals(64, frame.bitmap.width, "frames under maxSide keep their size")
        assertEquals(48, frame.bitmap.height)
        converter.releaseFrame(frame)
    }

    @Test
    fun releasedFramesReturnToThePoolForReuse() {
        val frame1 = convert(96, 64, 0)
        val bmp1 = frame1.bitmap
        converter.releaseFrame(frame1)
        val frame2 = convert(96, 64, 0)
        assertSame(bmp1, frame2.bitmap, "same-size acquire must reuse the pooled bitmap")
        converter.releaseFrame(frame2)
    }

    @Test
    fun differentSizesNeverSharePooledBitmaps() {
        val a = convert(96, 64, 0)
        val b = convert(64, 96, 0)
        assertNotSame(a.bitmap, b.bitmap)
        converter.releaseFrame(a)
        converter.releaseFrame(b)
    }
}

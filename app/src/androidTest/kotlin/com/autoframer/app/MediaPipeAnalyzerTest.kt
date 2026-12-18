package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.vision.AnalysisFrame
import com.autoframer.vision.MediaPipeFrameAnalyzer
import org.junit.After
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The REAL MediaPipe detectors (BlazeFace + EfficientDet-Lite0, shipped in the
 * APK assets) run here on-device. Assertions follow the analyzer contract —
 * never throw, normalized boxes, bounded result count, reusable, releasable —
 * rather than brittle semantic detections on synthetic imagery.
 */
@RunWith(AndroidJUnit4::class)
class MediaPipeAnalyzerTest {

    private lateinit var analyzer: MediaPipeFrameAnalyzer

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        analyzer = MediaPipeFrameAnalyzer(context, MediaPipeFrameAnalyzer.Device.CPU)
    }

    @After
    fun tearDown() {
        analyzer.release()
    }

    /** Deterministic pseudo-random noise (xorshift) — no faces expected. */
    private fun noiseBitmap(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        var s = 0x9E3779B9.toInt()
        for (i in px.indices) {
            s = s xor (s shl 13); s = s xor (s shr 17); s = s xor (s shl 5)
            val v = s and 0xFF
            px[i] = (0xFF shl 24) or (v shl 16) or ((v * 3 / 2).coerceAtMost(255) shl 8) or (255 - v)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun frame(bmp: Bitmap) = AnalysisFrame(bmp, 0L)

    private fun assertContract(result: com.autoframer.vision.DetectionResult, bitmap: Bitmap) {
        assertTrue(result.inferenceMs >= 0, "inference time must be non-negative")
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        assertTrue(
            result.subjects.size <= MediaPipeFrameAnalyzer.MAX_RESULTS * 2,
            "subject count must respect both detector caps",
        )
        for (s in result.subjects) {
            val r = s.rect
            assertTrue(r.left >= -1e-3f && r.top >= -1e-3f, "box above/left of frame: $r")
            assertTrue(r.right <= w + 1e-3f && r.bottom <= h + 1e-3f, "box outside frame: $r")
            assertTrue(s.confidence in 0f..1f, "confidence must be in 0..1: ${s.confidence}")
        }
    }

    @Test
    fun detectOnNoiseNeverThrowsAndStaysNormalized() {
        val bmp = noiseBitmap(384, 384)
        val result = analyzer.detect(frame(bmp))
        assertContract(result, bmp)
        bmp.recycle()
    }

    @Test
    fun detectorsAreReusableAcrossFrames() {
        val bmp = noiseBitmap(256, 256)
        val first = analyzer.detect(frame(bmp))
        val second = analyzer.detect(frame(bmp))
        assertContract(first, bmp)
        assertContract(second, bmp)
        bmp.recycle()
    }

    @Test
    fun tinyBitmapIsSafe() {
        val bmp = noiseBitmap(32, 32)
        val result = analyzer.detect(frame(bmp))
        assertContract(result, bmp)
        bmp.recycle()
    }

    @Test
    fun nonSquareBitmapIsSafe() {
        val bmp = noiseBitmap(320, 180)
        val result = analyzer.detect(frame(bmp))
        assertContract(result, bmp)
        bmp.recycle()
    }

    @Test
    fun releaseThenDetectIsSafe() {
        val bmp = noiseBitmap(128, 128)
        analyzer.release()
        val result = analyzer.detect(frame(bmp)) // must lazily re-init or fail soft
        assertContract(result, bmp)
        bmp.recycle()
    }

    @Test
    fun releaseIsIdempotent() {
        analyzer.release()
        analyzer.release() // must not throw
    }
}

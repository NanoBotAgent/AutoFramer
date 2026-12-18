package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.vision.AnalysisFrame
import com.autoframer.vision.NoOpFrameAnalyzer
import com.autoframer.vision.FrameAnalyzer
import com.autoframer.vision.DetectionResult
import com.autoframer.vision.ThrottledFrameAnalyzer
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ThrottledFrameAnalyzer backpressure on-device (real Bitmaps available):
 * gate behavior, skip semantics, release semantics, and the NoOp analyzer
 * contract.
 */
@RunWith(AndroidJUnit4::class)
class ThrottledAnalyzerDeviceTest {

    private class CountingAnalyzer : FrameAnalyzer {
        var calls = 0
        var released = 0
        override fun detect(frame: AnalysisFrame): DetectionResult {
            calls++
            return DetectionResult(emptyList(), 7L)
        }
        override fun release() {
            released++
        }
    }

    private fun frame(): AnalysisFrame {
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        return AnalysisFrame(bmp, 0L)
    }

    @Test
    fun firstFrameRunsAndImmediateSecondFrameIsSkipped() {
        val inner = CountingAnalyzer()
        val throttled = ThrottledFrameAnalyzer(inner, minIntervalMs = 280L)
        val f1 = frame()
        val r1 = throttled.analyzeIfAllowed(f1)
        assertTrue(r1 != null, "first frame must run")
        assertEquals(1, inner.calls)
        val f2 = frame()
        assertNull(throttled.analyzeIfAllowed(f2), "frame inside the interval must be dropped")
        assertEquals(1, inner.calls, "skipped frames must never reach the analyzer")
        f1.bitmap.recycle(); f2.bitmap.recycle()
    }

    @Test
    fun busyGateBlocksWhileAnotherThreadInfers() {
        // analyzeIfAllowed always ends its own slot (try/finally), so busy
        // backpressure only matters for a concurrently-running inference.
        // Simulate that by claiming the slot manually first.
        val inner = CountingAnalyzer()
        val throttled = ThrottledFrameAnalyzer(inner, minIntervalMs = 0L)
        val f1 = frame()
        assertTrue(throttled.analyzeIfAllowed(f1) != null, "free gate must run the frame")
        f1.bitmap.recycle()
        val f2 = frame()
        assertTrue(throttled.policy.tryBegin(), "simulate an in-flight inference elsewhere")
        assertNull(throttled.analyzeIfAllowed(f2), "busy gate must drop the frame")
        assertEquals(1, inner.calls, "dropped frames must never reach the analyzer")
        throttled.policy.end()
        val f3 = frame()
        assertTrue(throttled.analyzeIfAllowed(f3) != null, "gate reopens once the slot frees")
        f2.bitmap.recycle(); f3.bitmap.recycle()
    }

    @Test
    fun releaseResetsTheGateAndReleasesTheInnerAnalyzer() {
        val inner = CountingAnalyzer()
        val throttled = ThrottledFrameAnalyzer(inner, minIntervalMs = 60_000L)
        val f1 = frame()
        assertTrue(throttled.analyzeIfAllowed(f1) != null)
        f1.bitmap.recycle()
        throttled.release()
        assertEquals(1, inner.released, "release must forward to the inner analyzer")
        val f2 = frame()
        assertTrue(
            throttled.analyzeIfAllowed(f2) != null,
            "reset after release must reopen the gate despite the huge interval",
        )
        f2.bitmap.recycle()
    }

    @Test
    fun defaultIntervalMatchesTheDocumentedCadence() {
        assertEquals(280L, ThrottledFrameAnalyzer.DEFAULT_INTERVAL_MS)
    }

    @Test
    fun noopAnalyzerReturnsEmptyResults() {
        val noop = NoOpFrameAnalyzer()
        val f = frame()
        val r = noop.detect(f)
        assertEquals(0, r.subjects.size, "NoOp must report no subjects")
        assertEquals(0L, r.inferenceMs)
        noop.release() // must not throw
        f.bitmap.recycle()
    }
}

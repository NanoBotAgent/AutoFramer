package com.autoframer.camera

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/**
 * The "shoot like the stock camera" numbers, pinned: high-quality JPEG encode,
 * highest-available resolution request, and interop requests only outside
 * vendor-extension mode.
 */
class CaptureQualityTest {

    @Test
    fun jpegQualityIsHighAndPinned() {
        assertTrue(CaptureQuality.JPEG_QUALITY >= 95, "below 95 loses real detail after grading")
        assertTrue(CaptureQuality.JPEG_QUALITY <= 100)
        assertEquals(97, CaptureQuality.JPEG_QUALITY)
    }

    @Test
    fun resolutionBoundIsFarAboveAnyRealSensor() {
        assertTrue(CaptureQuality.RESOLUTION_BOUND_W >= 8000)
        assertTrue(CaptureQuality.RESOLUTION_BOUND_H >= 8000)
    }

    @Test
    fun interopRequestsFollowExtensionMode() {
        assertTrue(CaptureQuality.shouldApplyHighQualityInterop(hdrActive = false),
            "plain capture must get high-quality EDGE/NR/aberration requests")
        assertFalse(CaptureQuality.shouldApplyHighQualityInterop(hdrActive = true),
            "vendor extensions own the processing pipeline — no conflicting interop")
    }
}

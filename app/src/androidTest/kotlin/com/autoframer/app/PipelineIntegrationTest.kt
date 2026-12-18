package com.autoframer.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.fsm.CameraStateMachine
import com.autoframer.core.fsm.Event
import com.autoframer.core.fsm.CandidateStabilizer
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import com.autoframer.vision.BitmapPool
import com.autoframer.vision.FrameConverter
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end spine of the auto-framing pipeline on device, without camera
 * hardware: synthetic RGBA frame -> FrameConverter (real bitmaps, real pool)
 * -> subject boxes -> CropScorer -> FSM transitions -> CandidateStabilizer
 * promotion. This is the exact data path handleFrame() drives.
 */
@RunWith(AndroidJUnit4::class)
class PipelineIntegrationTest {

    private val pool = BitmapPool(maxBytes = 32L * 1024 * 1024)
    private val converter = FrameConverter(pool, maxSide = 384)

    /** 96x64 dark frame with a bright subject block at pixels (30..60, 20..44). */
    private fun sceneBuffer(w: Int = 96, h: Int = 64): ByteBuffer {
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val inside = x in 30..60 && y in 20..44
            bytes[i] = if (inside) 230.toByte() else 20.toByte()
            bytes[i + 1] = if (inside) 190.toByte() else 22.toByte()
            bytes[i + 2] = if (inside) 150.toByte() else 30.toByte()
            bytes[i + 3] = 0xFF.toByte()
        }
        return ByteBuffer.wrap(bytes)
    }

    @Test
    fun spineProducesAStableAspectLockedCrop() {
        val frame = converter.toUprightPooledBitmap(sceneBuffer(), 96, 64, 0, false, 0L)
        try {
            assertEquals(96, frame.bitmap.width)
            assertEquals(64, frame.bitmap.height)
            // The converted frame really shows the scene.
            assertEquals(0xFFE6BE96.toInt(), frame.bitmap.getPixel(45, 32))
            assertEquals(0xFF14161E.toInt(), frame.bitmap.getPixel(5, 5))

            // Detector output (as MediaPipe would deliver for this subject):
            val subject = CropScorer.SubjectBox(
                CropRect(30f / 96f, 20f / 64f, 60f / 96f, 44f / 64f),
                CropScorer.Kind.FACE, 0.9f,
            )
            val aspect = frame.bitmap.width.toFloat() / frame.bitmap.height
            val scored = CropScorer.bestCrop(listOf(subject), aspect)
            assertNotNull(scored, "a confident face must produce a crop")
            assertTrue(scored.rect.contains(subject.rect), "crop must contain the subject")
            assertEquals(aspect, scored.rect.width / scored.rect.height, 2e-2f)

            // FSM wiring exactly as handleFrame() does it:
            var state = com.autoframer.core.fsm.CameraState.LIVE_PREVIEW
            state = CameraStateMachine.transition(state, Event.ScanStarted).to
            assertEquals(com.autoframer.core.fsm.CameraState.SCANNING, state)

            val stabilizer = CandidateStabilizer()
            var promoted: CropRect? = null
            repeat(4) { i ->
                promoted = stabilizer.onCandidate(scored.rect, scored.score)
                if (promoted != null && state == com.autoframer.core.fsm.CameraState.SCANNING) {
                    val t = CameraStateMachine.transition(state, Event.CandidateFound(stable = true))
                    if (t.accepted) state = t.to
                }
            }
            assertEquals(com.autoframer.core.fsm.CameraState.CANDIDATE_READY, state)
            assertNotNull(promoted, "stabilizer must promote after enough frames")
            assertTrue(promoted!!.width >= 0.35f - 1e-3f, "min-span floor must hold")

            // Losing the subject walks the state back to live preview.
            stabilizer.onLost()
            state = CameraStateMachine.transition(state, Event.CandidateLost).to
            assertEquals(com.autoframer.core.fsm.CameraState.LIVE_PREVIEW, state)
        } finally {
            converter.releaseFrame(frame)
        }
    }

    @Test
    fun rotatedSceneFlowsThroughWithSwappedDimensions() {
        // A 96x64 sensor frame delivered at rotation 90 becomes 64x96 upright.
        val frame = converter.toUprightPooledBitmap(sceneBuffer(), 96, 64, 90, false, 0L)
        try {
            assertEquals(64, frame.bitmap.width)
            assertEquals(96, frame.bitmap.height)
            // Subject block (30..60, 20..44) rotated 90 CW: upright coords
            // (u = h-1-y, v = x) -> (63-44..63-20, 30..60) = (19..43, 30..60).
            assertEquals(0xFFE6BE96.toInt(), frame.bitmap.getPixel(31, 45))
            assertEquals(0xFF14161E.toInt(), frame.bitmap.getPixel(60, 5))
            val aspect = frame.bitmap.width.toFloat() / frame.bitmap.height
            val subject = CropScorer.SubjectBox(
                CropRect(19f / 64f, 30f / 96f, 43f / 64f, 60f / 96f),
                CropScorer.Kind.FACE, 0.9f,
            )
            val scored = CropScorer.bestCrop(listOf(subject), aspect)
            assertNotNull(scored)
            assertTrue(scored.rect.contains(subject.rect))
        } finally {
            converter.releaseFrame(frame)
        }
    }

    @Test
    fun emptyDetectionPathNeverPromotesAnything() {
        val frame = converter.toUprightPooledBitmap(sceneBuffer(), 96, 64, 0, false, 0L)
        try {
            val scored = CropScorer.bestCrop(emptyList(), 1.5f)
            assertEquals(null, scored, "no subjects must leave the caller in SCANNING")
        } finally {
            converter.releaseFrame(frame)
        }
    }

    @Test
    fun poolSurvivesRepeatedPipelineCycles() {
        repeat(8) {
            val frame = converter.toUprightPooledBitmap(sceneBuffer(), 96, 64, 0, false, 0L)
            converter.releaseFrame(frame)
        }
        assertTrue(pool.freeCount <= 4, "per-key cap must bound the free queue: ${pool.freeCount}")
        assertEquals(0, pool.inUseCount)
        pool.shutdown()
    }
}

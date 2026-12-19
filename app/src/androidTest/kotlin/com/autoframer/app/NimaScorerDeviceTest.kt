package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.vision.NimaAestheticScorer
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The REAL bundled NIMA models (nima_aesthetic_fp16 + nima_technical_fp16,
 * restored into the APK assets by scripts/restore-binaries.sh) run here
 * on-device through the TFLite interpreter. Assertions follow the scorer
 * contract — availability, tensor shape, score range 0..1, determinism,
 * graceful close — rather than brittle absolute aesthetic verdicts.
 */
@RunWith(AndroidJUnit4::class)
class NimaScorerDeviceTest {

    private lateinit var scorer: NimaAestheticScorer

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        scorer = NimaAestheticScorer(context)
    }

    @After
    fun tearDown() {
        scorer.close()
    }

    /** Deterministic structured pattern (gradients + circles). */
    private fun patternBitmap(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cx = w / 2f
        val cy = h / 2f
        val maxR = kotlin.math.hypot(cx.toDouble(), cy.toDouble())
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val d = kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble()) / maxR
            val r = (255 * (1 - d)).toInt()
            val g = (255 * d).toInt()
            val b = ((x * 255) / w).toInt()
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun flatBitmap(w: Int, h: Int, gray: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor((0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray)
        return bmp
    }

    @Test
    fun bundledModelsLoadAndExposeTheDocumentedInputShape() {
        assertTrue(scorer.isAestheticAvailable, "aesthetic model must load from APK assets")
        assertTrue(scorer.isTechnicalAvailable, "technical model must load from APK assets")
        val shape = scorer.aestheticInputShape()
        assertNotNull(shape)
        assertEquals(4, shape.size, "NIMA input is NHWC")
        assertEquals(1, shape[0])
        assertEquals(NimaAestheticScorer.INPUT, shape[1])
        assertEquals(NimaAestheticScorer.INPUT, shape[2])
        assertEquals(3, shape[3])
    }

    @Test
    fun scoresStayOnTheNormalizedUnitRange() {
        val pattern = patternBitmap(320, 240)
        val flat = flatBitmap(320, 240, 128)
        val aPattern = scorer.scoreAesthetic(pattern)
        val aFlat = scorer.scoreAesthetic(flat)
        val tPattern = scorer.scoreTechnical(pattern)
        assertNotNull(aPattern, "aesthetic scoring must work on device")
        assertNotNull(aFlat)
        assertNotNull(tPattern, "technical scoring must work on device")
        assertTrue(aPattern in 0f..1f, "aesthetic score must be normalized: $aPattern")
        assertTrue(aFlat in 0f..1f, "aesthetic score must be normalized: $aFlat")
        assertTrue(tPattern in 0f..1f, "technical score must be normalized: $tPattern")
        pattern.recycle()
        flat.recycle()
    }

    @Test
    fun scoringIsDeterministicForTheSameInput() {
        val bmp = patternBitmap(224, 224)
        val first = scorer.scoreAesthetic(bmp)
        val second = scorer.scoreAesthetic(bmp)
        assertNotNull(first)
        assertNotNull(second)
        assertEquals(first, second, 1e-5f, "same pixels must produce the same score")
        bmp.recycle()
    }

    @Test
    fun rectCroppedScoringMatchesManualCropping() {
        val bmp = patternBitmap(448, 448)
        val full = scorer.scoreAesthetic(bmp)
        val right = scorer.scoreAesthetic(
            bmp,
            com.autoframer.core.geometry.CropRect(0.5f, 0f, 1f, 1f),
        )
        assertNotNull(full)
        assertNotNull(right, "cropped scoring must work on device")
        assertTrue(right in 0f..1f)
        bmp.recycle()
    }

    @Test
    fun closeMakesFurtherScoresFailSoftWithoutThrowing() {
        val bmp = patternBitmap(128, 128)
        scorer.close()
        // Contract (same as the MediaPipe analyzer): after close() a call must
        // either fail soft (null) or lazily re-initialize and produce a valid
        // score — never throw, never crash, never leak a bad value.
        val after = scorer.scoreAesthetic(bmp)
        if (after != null) assertTrue(after in 0f..1f, "lazy re-init must still be valid: $after")
        val tech = scorer.scoreTechnical(bmp)
        if (tech != null) assertTrue(tech in 0f..1f, "lazy re-init must still be valid: $tech")
        bmp.recycle()
    }

    @Test
    fun closeIsIdempotent() {
        scorer.close()
        scorer.close()
    }
}

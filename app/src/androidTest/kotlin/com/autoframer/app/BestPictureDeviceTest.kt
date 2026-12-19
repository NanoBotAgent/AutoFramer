package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import com.autoframer.vision.BestPictureAnalyzer
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Best-picture ranking on device with real bitmaps: the analyzer must
 * discriminate a sharp, structured region from a flat one when compositional
 * scores are equal — the core "it actually detects the best picture" behavior.
 */
@RunWith(AndroidJUnit4::class)
class BestPictureDeviceTest {

    private lateinit var analyzer: BestPictureAnalyzer

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        analyzer = BestPictureAnalyzer(context)
    }

    @After
    fun tearDown() {
        analyzer.close()
    }

    /** Sharp high-frequency texture on the left half, flat gray on the right. */
    private fun splitScene(w: Int = 512, h: Int = 384): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        var s = 0x9E3779B9.toInt()
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (x < w / 2) {
                s = s xor (s shl 13); s = s xor (s shr 17); s = s xor (s shl 5)
                val v = 80 + (s % 130)
                px[i] = (0xFF shl 24) or (v shl 16) or ((v * 3 / 2).coerceAtMost(255) shl 8) or (200 - v)
            } else {
                px[i] = (0xFF shl 24) or (100 shl 16) or (100 shl 8) or 100
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        return bmp
    }

    private fun candidates(): List<CropScorer.ScoredCrop> = listOf(
        // equal compositional quality — only the technical/aesthetic signals differ
        CropScorer.ScoredCrop(CropRect(0.05f, 0.15f, 0.45f, 0.85f), 0.60f, 2, 0),
        CropScorer.ScoredCrop(CropRect(0.55f, 0.15f, 0.95f, 0.85f), 0.60f, 2, 0),
    )

    @Test
    fun sharpRegionBeatsFlatRegionOnEqualComposition() {
        val scene = splitScene()
        val pick = analyzer.rank(scene, candidates(), incumbent = null)
        assertNotNull(pick, "two valid candidates must produce a pick")
        val left = pick.rect.centerX < 0.5f
        assertTrue(left, "the sharp left region must win, got ${pick.rect}")
        // Deterministic
        val again = analyzer.rank(scene, candidates(), incumbent = null)
        assertEquals(pick.rect, again?.rect)
        scene.recycle()
    }

    @Test
    fun emptyCandidateListReturnsNull() {
        val scene = splitScene(256, 256)
        assertNull(analyzer.rank(scene, emptyList(), incumbent = null))
        scene.recycle()
    }

    @Test
    fun goodIncumbentIsKeptOverTheFlatChallenger() {
        val scene = splitScene()
        val leftRect = CropRect(0.05f, 0.15f, 0.45f, 0.85f)
        val pick = analyzer.rank(scene, candidates(), incumbent = leftRect)
        assertNotNull(pick)
        assertTrue(
            pick.rect.centerX < 0.5f,
            "the sharp incumbent must be kept: got ${pick.rect}",
        )
        scene.recycle()
    }

    @Test
    fun tinyRegionsNeverCrashTheRanking() {
        val scene = splitScene(128, 128)
        val tiny = listOf(
            CropScorer.ScoredCrop(CropRect(0.01f, 0.01f, 0.02f, 0.02f), 0.5f, 1, 0),
            CropScorer.ScoredCrop(CropRect(0.5f, 0.5f, 0.9f, 0.9f), 0.5f, 1, 0),
        )
        val pick = analyzer.rank(scene, tiny, incumbent = null)
        assertNotNull(pick, "degenerate tiny regions must fall through to a valid pick")
        scene.recycle()
    }
}

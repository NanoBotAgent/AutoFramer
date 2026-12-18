package com.autoframer.app

import android.graphics.Bitmap
import android.os.Build
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autoframer.core.look.ColorMatrixMath
import com.autoframer.core.look.LookPreset
import com.autoframer.grading.PreviewGrader
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PreviewGrader fallback verification on the device: the matrix path renders
 * real bitmaps correctly, the effect selection matches the API level, and
 * view-attach does not crash on any branch.
 */
@RunWith(AndroidJUnit4::class)
class PreviewGraderDeviceTest {

    private fun gradientBitmap(w: Int = 32, h: Int = 32): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val r = x * 255 / (w - 1)
            val g = y * 255 / (h - 1)
            val b = ((x + y) * 255) / (w + h - 2)
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun bulk(b: Bitmap): IntArray {
        val all = IntArray(b.width * b.height)
        b.getPixels(all, 0, b.width, 0, 0, b.width, b.height)
        return all
    }

    @Test
    fun identityMatrixLeavesTheBitmapUnchanged() {
        val src = gradientBitmap()
        val out = PreviewGrader.applyMatrix(src, ColorMatrixMath.identity())
        assertTrue(bulk(src).contentEquals(bulk(out)), "identity matrix must be a pixel-exact copy")
        src.recycle(); out.recycle()
    }

    @Test
    fun grayscaleMatrixProducesNeutralPixels() {
        val src = gradientBitmap(48, 32)
        val out = PreviewGrader.applyMatrix(src, ColorMatrixMath.saturation(-1f))
        val p = bulk(out)
        for (i in p.indices) {
            val r = p[i] shr 16 and 0xFF
            val g = p[i] shr 8 and 0xFF
            val b = p[i] and 0xFF
            assertTrue(kotlin.math.abs(r - g) <= 1 && kotlin.math.abs(g - b) <= 1, "not gray at $i: $r,$g,$b")
        }
        src.recycle(); out.recycle()
    }

    @Test
    fun matrixPathActuallyChangesTheImage() {
        val src = gradientBitmap()
        val out = PreviewGrader.applyMatrix(src, ColorMatrixMath.fromParams(LookPreset.PRESS.params))
        val d = PreviewGrader.meanAbsDiff(src, out)
        assertTrue(d > 0.5f, "PRESS matrix fallback must change pixels: diff=$d")
        src.recycle(); out.recycle()
    }

    @Test
    fun effectForMatchesTheApiBranch() {
        val effect = PreviewGrader.effectFor(LookPreset.HARBOR)
        when {
            Build.VERSION.SDK_INT < 31 ->
                assertTrue(effect is PreviewGrader.Effect.None, "pre-31 must be None")
            Build.VERSION.SDK_INT < 33 ->
                assertTrue(effect is PreviewGrader.Effect.Matrix, "31/32 must be Matrix")
            else ->
                assertTrue(
                    effect is PreviewGrader.Effect.Agsl || effect is PreviewGrader.Effect.Matrix,
                    "33+ is Agsl, or Matrix if shader creation failed",
                )
        }
    }

    @Test
    fun applyWithNoneReturnsTheSameInstance() {
        val src = gradientBitmap()
        assertSame(src, PreviewGrader.apply(src, PreviewGrader.Effect.None))
        src.recycle()
    }

    @Test
    fun applyRespectsTheEffectBranch() {
        val src = gradientBitmap()
        when (val effect = PreviewGrader.effectFor(LookPreset.PRESS)) {
            is PreviewGrader.Effect.Matrix -> {
                val out = PreviewGrader.apply(src, effect)
                assertTrue(PreviewGrader.meanAbsDiff(src, out) > 0.3f, "matrix apply must change pixels")
                out.recycle()
            }
            is PreviewGrader.Effect.Agsl -> {
                val out = PreviewGrader.apply(src, effect)
                assertTrue(PreviewGrader.meanAbsDiff(src, out) > 0.3f, "agsl apply must change pixels")
                out.recycle()
            }
            PreviewGrader.Effect.None -> assertSame(src, PreviewGrader.apply(src, effect))
        }
        src.recycle()
    }

    @Test
    fun meanAbsDiffOfIdenticalBitmapsIsZero() {
        val a = gradientBitmap()
        val b = gradientBitmap()
        assertEquals(0f, PreviewGrader.meanAbsDiff(a, b), 1e-6f)
        a.recycle(); b.recycle()
    }

    @Test
    fun applyToViewNeverCrashesOnAnyBranch() {
        // View exposes only setRenderEffect (no getter), so this is a no-crash
        // smoke test across both branches: install the fallback matrix effect,
        // then clear it. Pre-31 the calls are documented no-ops.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val view = View(context)
        PreviewGrader.applyToView(view, PreviewGrader.effectFor(LookPreset.HARBOR)) // set or no-op
        PreviewGrader.applyToView(view, PreviewGrader.Effect.None) // clear or no-op
        PreviewGrader.applyToView(view, PreviewGrader.Effect.None) // idempotent clear
    }
}

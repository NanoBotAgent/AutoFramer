package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.lut.CubeLutParser
import com.autoframer.grading.FullResolutionExporter
import com.autoframer.grading.PreviewGrader
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device verification of the CPU full-resolution exporter: exact identity
 * through an identity LUT, determinism, grain behavior, sharpening behavior,
 * alpha preservation, progress reporting, and degenerate sizes (including the
 * 1-px-wide crash found while expanding this battery).
 */
@RunWith(AndroidJUnit4::class)
class ExporterDeviceTest {

    private fun patternBitmap(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val r = (x * 11 + y * 29) % 256
            val g = (x * 71 + y * 13) % 256
            val b = (x * 17 + y * 53) % 256
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun bulk(b: Bitmap, w: Int = b.width, h: Int = b.height): IntArray {
        val all = IntArray(w * h)
        b.getPixels(all, 0, w, 0, 0, w, h)
        return all
    }

    private fun grayRamp(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val v = x * 255 / (w - 1)
            px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun identityLut() = CubeLutParser.parse(
        buildString {
            appendLine("LUT_3D_SIZE 2")
            for (b in 0..1) for (g in 0..1) for (r in 0..1) appendLine("$r.0 $g.0 $b.0")
        },
    )

    @Test
    fun identityLutExportIsPixelExact() = runBlocking {
        val src = patternBitmap(64, 48)
        val out = FullResolutionExporter.grade(src, identityLut(), 0f, 0f)
        assertTrue(bulk(src, 64, 48).contentEquals(bulk(out, 64, 48)), "identity LUT must round-trip exactly")
        src.recycle(); out.recycle()
    }

    @Test
    fun dimensionsArePreservedForEverySize() = runBlocking {
        val lut = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        for ((w, h) in listOf(1 to 1, 3 to 2, 17 to 31, 64 to 48)) {
            val src = patternBitmap(w, h)
            val out = FullResolutionExporter.grade(src, lut, 0f, 0f)
            assertEquals(w, out.width, "w ${w}x$h")
            assertEquals(h, out.height, "h ${w}x$h")
            src.recycle(); out.recycle()
        }
    }

    @Test
    fun onePixelWideImageDoesNotCrashWithSharpening() = runBlocking {
        // Regression: sharpenRow indexed row[-1] for a 1-px row.
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val src = patternBitmap(1, 5)
        val out = FullResolutionExporter.grade(src, lut, 0f, 0.9f)
        assertEquals(1, out.width); assertEquals(5, out.height)
        src.recycle(); out.recycle()
    }

    @Test
    fun sameSeedIsBitIdentical() = runBlocking {
        val src = patternBitmap(48, 32)
        val lut = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val a = FullResolutionExporter.grade(src, lut, 0.4f, 0f, seed = 1234)
        val b = FullResolutionExporter.grade(src, lut, 0.4f, 0f, seed = 1234)
        assertTrue(bulk(a).contentEquals(bulk(b)), "same seed must produce identical output")
        src.recycle(); a.recycle(); b.recycle()
    }

    @Test
    fun differentSeedsGiveDifferentGrain() = runBlocking {
        val src = patternBitmap(48, 32)
        val lut = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val a = FullResolutionExporter.grade(src, lut, 0.5f, 0f, seed = 1)
        val b = FullResolutionExporter.grade(src, lut, 0.5f, 0f, seed = 2)
        assertFalse(bulk(a).contentEquals(bulk(b)), "grain must vary with the seed")
        src.recycle(); a.recycle(); b.recycle()
    }

    @Test
    fun grainActuallyChangesPixels() = runBlocking {
        val src = grayRamp(64, 32)
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val clean = FullResolutionExporter.grade(src, lut, 0f, 0f)
        val grainy = FullResolutionExporter.grade(src, lut, 0.6f, 0f)
        val d = PreviewGrader.meanAbsDiff(clean, grainy)
        assertTrue(d > 0.5f, "grain must be visible: meanAbsDiff=$d")
        src.recycle(); clean.recycle(); grainy.recycle()
    }

    @Test
    fun sharpeningIncreasesSoftEdgeContrast() = runBlocking {
        // Soft vertical edge (100 | 200): unsharp must push the two sides apart.
        val w = 32; val h = 16
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val v = if (x < 16) 100 else 200
            px[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val src = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val lut = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        val plain = FullResolutionExporter.grade(src, lut, 0f, 0f)
        val sharp = FullResolutionExporter.grade(src, lut, 0f, 0.9f)
        fun edgeContrast(b: Bitmap): Int {
            val p = bulk(b, w, h)
            var sum = 0
            for (y in 0 until h) sum += kotlin.math.abs((p[y * w + 15] and 0xFF) - (p[y * w + 16] and 0xFF))
            return sum
        }
        assertTrue(edgeContrast(sharp) > edgeContrast(plain), "unsharp must widen the soft edge")
        src.recycle(); plain.recycle(); sharp.recycle()
    }

    @Test
    fun sharpeningLeavesFlatAreasExactlyFlat() = runBlocking {
        val src = patternBitmap(24, 24)
        // Identity LUT isolates the unsharp mask: flat input must stay flat.
        val flat = IntArray(24 * 24) { (0xFF shl 24) or (100 shl 16) or (100 shl 8) or 100 }
        val flatSrc = Bitmap.createBitmap(flat, 24, 24, Bitmap.Config.ARGB_8888)
        val out = FullResolutionExporter.grade(flatSrc, identityLut(), 0f, 0.9f)
        assertTrue(bulk(out, 24, 24).contentEquals(flat), "flat input must stay exactly flat")
        src.recycle(); flatSrc.recycle(); out.recycle()
    }

    @Test
    fun alphaChannelIsPreservedThroughThePipeline() = runBlocking {
        val w = 16; val h = 16
        val src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        src.eraseColor(0x80FF0000.toInt())
        val out = FullResolutionExporter.grade(src, identityLut(), 0f, 0f)
        val pIn = bulk(src, w, h)
        val pOut = bulk(out, w, h)
        for (i in pIn.indices) {
            assertEquals(pIn[i] ushr 24, pOut[i] ushr 24, "alpha byte at $i")
        }
        src.recycle(); out.recycle()
    }

    @Test
    fun progressIsReportedMonotonicallyAndCompletes() = runBlocking {
        val src = patternBitmap(32, 100)
        val lut = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        val seen = ArrayList<Int>()
        val out = FullResolutionExporter.grade(src, lut, 0f, 0f) {
            seen.add(it.done)
            assertEquals(100, it.total)
        }
        assertTrue(seen.isNotEmpty(), "progress must be reported")
        for (i in 1 until seen.size) {
            assertTrue(seen[i] >= seen[i - 1], "progress must not go backwards")
        }
        assertTrue(seen.last() == 100, "final progress must reach total")
        src.recycle(); out.recycle()
    }

    @Test
    fun agslEntryFallsBackToCpuBelowApi33() = runBlocking {
        org.junit.Assume.assumeTrue(
            "fallback path only exists below API 33",
            android.os.Build.VERSION.SDK_INT < 33,
        )
        val src = patternBitmap(48, 32)
        val lut = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val viaEntry = FullResolutionExporter.gradeAgsl(src, lut, 0.05f)
        val directCpu = FullResolutionExporter.grade(src, lut, 0.05f, 0f)
        assertTrue(bulk(viaEntry).contentEquals(bulk(directCpu)), "fallback must equal the CPU path")
        src.recycle(); viaEntry.recycle(); directCpu.recycle()
    }

    @Test
    fun pressCrushesShadowsRelativeCleanOnDevice() = runBlocking {
        val src = grayRamp(64, 16)
        val cleanLut = PresetLutFactory.buildLut(LookPreset.CLEAN.params)
        val pressLut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val clean = FullResolutionExporter.grade(src, cleanLut, 0f, 0f)
        val press = FullResolutionExporter.grade(src, pressLut, 0f, 0f)
        val pc = bulk(clean, 64, 16)
        val pp = bulk(press, 64, 16)
        for (x in 4..8) { // dark inputs where CLEAN is still nonzero
            val c = pc[x] and 0xFF
            val p = pp[x] and 0xFF
            assertTrue(p < c, "PRESS must be darker in shadows at x=$x: press=$p clean=$c")
        }
        src.recycle(); clean.recycle(); press.recycle()
    }
}

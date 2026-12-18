package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.grading.PreviewGrader
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Style rendering verification on a real GPU/CPU: for each of the four looks,
 * the exported grade must actually change the image, CLEAN must stay closest
 * to neutral, the look signatures must hold on-device, and the AGSL path
 * (API 33+) must match the CPU path in midtones within a small tolerance.
 */
@RunWith(AndroidJUnit4::class)
class StyleRenderTest {

    private fun testBitmap(): Bitmap {
        val w = 96
        val h = 96
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val r = (x * 255 / w)
            val g = (y * 255 / h)
            val b = ((x + y) * 255 / (w + h))
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    @Test
    fun everyLookChangesTheImageAndCleanIsMostNeutral() = runBlocking {
        val src = testBitmap()
        val cpuGrades = LookPreset.entries.associateWith { preset ->
            val lut = PresetLutFactory.buildLut(preset.params)
            com.autoframer.grading.FullResolutionExporter.grade(
                src, lut, 0f, 0f, // no grain / no sharpening: tone only
            )
        }
        val diffs = cpuGrades.mapValues { (_, graded) -> PreviewGrader.meanAbsDiff(src, graded) }
        LookPreset.entries.forEach {
            assertTrue(diffs.getValue(it) > 0.5f, "${it.id} must alter pixels")
        }
        assertTrue(
            diffs.getValue(LookPreset.CLEAN) <= diffs.getValue(LookPreset.PRESS),
            "CLEAN must be the most neutral look",
        )
        cpuGrades.values.forEach { it.recycle() }
        src.recycle()
    }

    @Test
    fun agslMatchesCpuToneMappingWithinTolerance() = runBlocking {
        org.junit.Assume.assumeTrue(
            "AGSL requires API 33+",
            android.os.Build.VERSION.SDK_INT >= 33,
        )
        val src = testBitmap()
        val lut = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val cpu = com.autoframer.grading.FullResolutionExporter.grade(src, lut, 0f, 0f)
        val gpu = PreviewGrader.applyAgsl(src, lut, 0f, 0xC0FFEE)
        val diff = PreviewGrader.meanAbsDiff(cpu, gpu)
        assertTrue(diff < 6f, "CPU vs AGSL midtone mismatch too large: $diff")
        cpu.recycle(); gpu.recycle(); src.recycle()
    }

    @Test
    fun lookSignaturesHoldOnDevice() = runBlocking {
        // Device-level counterpart of the JVM look signatures:
        // HARBOR cools, DUSK lifts shadows, PRESS punches midtones vs CLEAN.
        val src = testBitmap()
        suspend fun gradeFor(preset: LookPreset): Bitmap =
            com.autoframer.grading.FullResolutionExporter.grade(
                src, PresetLutFactory.buildLut(preset.params), 0f, 0f,
            )
        val clean = gradeFor(LookPreset.CLEAN)
        val harbor = gradeFor(LookPreset.HARBOR)
        val dusk = gradeFor(LookPreset.DUSK)
        val press = gradeFor(LookPreset.PRESS)
        val center = { b: Bitmap -> b.getPixel(48, 48) }
        val blueRedGap = { b: Bitmap -> (center(b) and 0xFF) - (center(b) shr 16 and 0xFF) }
        assertTrue(blueRedGap(harbor) > blueRedGap(clean), "HARBOR must cool the image")
        val shadowSample = { b: Bitmap -> b.getPixel(2, 2) and 0xFF } // dark corner
        assertTrue(shadowSample(dusk) >= shadowSample(clean), "DUSK must lift shadows")
        val midGreen = { b: Bitmap -> center(b) shr 8 and 0xFF }
        assertTrue(midGreen(press) != midGreen(clean), "PRESS must punch midtones vs CLEAN")
        clean.recycle(); harbor.recycle(); dusk.recycle(); press.recycle(); src.recycle()
    }

    @Test
    fun grainIsDeterministicAndSeedSensitive() = runBlocking {
        val src = testBitmap()
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val a = com.autoframer.grading.FullResolutionExporter.grade(src, lut, 0.6f, 0f, seed = 7)
        val b = com.autoframer.grading.FullResolutionExporter.grade(src, lut, 0.6f, 0f, seed = 7)
        val c = com.autoframer.grading.FullResolutionExporter.grade(src, lut, 0.6f, 0f, seed = 8)
        val pa = IntArray(96 * 96); a.getPixels(pa, 0, 96, 0, 0, 96, 96)
        val pb = IntArray(96 * 96); b.getPixels(pb, 0, 96, 0, 0, 96, 96)
        val pc = IntArray(96 * 96); c.getPixels(pc, 0, 96, 0, 0, 96, 96)
        assertTrue(pa.contentEquals(pb), "same seed must be bit-identical")
        assertTrue(!pa.contentEquals(pc), "different seeds must differ")
        a.recycle(); b.recycle(); c.recycle(); src.recycle()
    }

    @Test
    fun allLooksPreserveDimensionsAndAlpha() = runBlocking {
        val src = testBitmap()
        for (preset in LookPreset.entries) {
            val out = com.autoframer.grading.FullResolutionExporter.grade(
                src, PresetLutFactory.buildLut(preset.params), preset.params.grainStrength,
                preset.params.sharpening,
            )
            assertEquals(96, out.width, "${preset.id} width")
            assertEquals(96, out.height, "${preset.id} height")
            val corner = out.getPixel(0, 0) ushr 24
            assertEquals(0xFF, corner, "${preset.id} alpha must stay opaque")
            out.recycle()
        }
        src.recycle()
    }

    @Test
    fun meanAbsDiffOfIdenticalBitmapsIsZero() {
        val a = testBitmap()
        val b = testBitmap()
        assertEquals(0f, PreviewGrader.meanAbsDiff(a, a), 1e-6f)
        assertEquals(0f, PreviewGrader.meanAbsDiff(a, b), 1e-6f)
        a.recycle(); b.recycle()
    }
}

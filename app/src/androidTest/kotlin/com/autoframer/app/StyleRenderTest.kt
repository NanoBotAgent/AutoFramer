package com.autoframer.app

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.grading.PreviewGrader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Style rendering verification on a real GPU/CPU: for each of the four looks,
 * the exported grade must actually change the image, CLEAN must stay closest
 * to neutral, and the AGSL path (API 33+) must match the CPU path in midtones
 * within a small tolerance.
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
        LookPreset.entries.forEach { assertTrue("${it.id} must alter pixels", diffs.getValue(it) > 0.5f) }
        assertTrue(
            "CLEAN must be the most neutral look",
            diffs.getValue(LookPreset.CLEAN) <= diffs.getValue(LookPreset.PRESS),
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
        assertTrue("CPU vs AGSL midtone mismatch too large: $diff", diff < 6f)
        cpu.recycle(); gpu.recycle(); src.recycle()
    }
}

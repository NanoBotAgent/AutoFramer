package com.autoframer.grading

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.autoframer.core.grain.GrainField
import com.autoframer.core.lut.Lut3D
import com.autoframer.core.lut.LutSampler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-resolution, non-destructive export. The original file is never touched:
 * a graded copy is produced and the caller saves it as a NEW MediaStore entry.
 *
 * CPU path (works on every API level): LUT trilinear sampling on packed pixel
 * rows + deterministic integer-hash grain + light unsharp mask. On API 33+ the
 * caller may instead render through the AGSL shader (identical tone mapping,
 * decorative grain differs slightly).
 */
object FullResolutionExporter {

    data class Progress(val done: Int, val total: Int)

    /**
     * Grade [source] with the preset LUT. Row-buffered: allocates one row
     * IntArray regardless of image size (GC-friendly), work on Dispatchers.Default.
     */
    suspend fun grade(
        source: Bitmap,
        lut: Lut3D,
        grainStrength: Float,
        sharpening: Float,
        seed: Int = 0xC0FFEE,
        onProgress: suspend (Progress) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        val outRow = IntArray(w)
        val sample = FloatArray(3)
        val total = h

        for (y in 0 until h) {
            source.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = row[x]
                val a = p ushr 24 and 0xFF
                val r = (p shr 16 and 0xFF) / 255f
                val g = (p shr 8 and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                LutSampler.sample(lut, r, g, b, sample)

                val r8 = (sample[0] * 255f + 0.5f).toInt().coerceIn(0, 255)
                val g8 = (sample[1] * 255f + 0.5f).toInt().coerceIn(0, 255)
                val b8 = (sample[2] * 255f + 0.5f).toInt().coerceIn(0, 255)

                val gr = GrainField.apply8bit(r8, x, y, seed, grainStrength)
                val gg = GrainField.apply8bit(g8, x + 7777, y, seed, grainStrength)
                val gb = GrainField.apply8bit(b8, x, y + 7777, seed, grainStrength)

                outRow[x] = (a shl 24) or (gr shl 16) or (gg shl 8) or gb
            }
            // Light unsharp mask horizontally (editorial crispness), cheap 1D pass.
            if (sharpening > 0f) sharpenRow(outRow, sharpening)
            out.setPixels(outRow, 0, w, 0, y, w, 1)
            if (y % 64 == 0) onProgress(Progress(y, total))
        }
        onProgress(Progress(total, total))
        out
    }

    /** AGSL path for API 33+: single GPU pass through the same LUT texture. */
    suspend fun gradeAgsl(source: Bitmap, lut: Lut3D, grainStrength: Float, seed: Int = 0xC0FFEE): Bitmap =
        withContext(Dispatchers.Default) {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                PreviewGrader.applyAgsl(source, lut, grainStrength, seed)
            } else {
                // AGSL unavailable: deterministic CPU path (tone-identical,
                // grain hash differs — decorative only).
                grade(source, lut, grainStrength, 0f, seed)
            }
        }

    private fun sharpenRow(row: IntArray, strength: Float) {
        if (row.size < 2) return // a 1-px row has no neighbors to sharpen against
        val amount = strength * 0.6f
        var prev = row[0]
        for (x in 1 until row.size - 1) {
            val cur = row[x]
            val next = row[x + 1]
            row[x] = blendUnsharp(cur, prev, next, amount)
            prev = cur
        }
        val last = row.size - 1
        row[last] = blendUnsharp(row[last], row[last - 1], row[last], amount)
        row[0] = blendUnsharp(row[0], row[0], row[1], amount)
    }

    private fun blendUnsharp(center: Int, left: Int, right: Int, amount: Float): Int {
        fun ch(v: Int, shift: Int): Int {
            val c = v shr shift and 0xFF
            val blur = ((left shr shift and 0xFF) + (right shr shift and 0xFF)) / 2
            val sharp = c + ((c - blur) * amount).toInt()
            return sharp.coerceIn(0, 255)
        }
        val r = ch(center, 16); val g = ch(center, 8); val b = ch(center, 0)
        val a = center ushr 24 and 0xFF
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Draw helper kept for the instrumented style test. */
    fun drawInto(dst: Bitmap, src: Bitmap) {
        Canvas(dst).drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

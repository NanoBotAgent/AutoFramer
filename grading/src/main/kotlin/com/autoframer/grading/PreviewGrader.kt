package com.autoframer.grading

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import com.autoframer.core.look.ColorMatrixMath
import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.lut.Lut3D
import kotlin.math.abs

/**
 * Live preview grading. GPU-first:
 *  - API 33+: AGSL RuntimeShader with packed LUT texture (matches export 1:1)
 *  - API 31+: RenderEffect color-matrix (deterministic fallback, midtone parity)
 *  - API <31: no live view grading (capture is still fully graded) — a device
 *    constraint, documented in TEST_REPORT.
 */
object PreviewGrader {

    sealed class Effect {
        data class Agsl(val shader: android.graphics.RuntimeShader, val lut: Lut3D, val grain: Float) : Effect()
        data class Matrix(val matrix: FloatArray) : Effect()
        object None : Effect()
    }

    @androidx.annotation.ChecksSdkIntAtLeast(api = 31)
    fun effectFor(preset: LookPreset, seed: Int = 0xC0FFEE): Effect {
        if (Build.VERSION.SDK_INT >= 33) {
            return try {
                val lut: Lut3D = PresetLutFactory.buildLut(preset.params)
                Effect.Agsl(
                    GradingShader.create(lut, preset.params.grainStrength, seed),
                    lut, preset.params.grainStrength,
                )
            } catch (_: Throwable) {
                Effect.Matrix(ColorMatrixMath.fromParams(preset.params))
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            return Effect.Matrix(ColorMatrixMath.fromParams(preset.params))
        }
        return Effect.None
    }

    /** Install/uninstall the effect on a live view (the PreviewView). */
    fun applyToView(view: View, effect: Effect) {
        if (Build.VERSION.SDK_INT < 31) return // no RenderEffect on views pre-31
        when {
            Build.VERSION.SDK_INT >= 33 && effect is Effect.Agsl ->
                view.setRenderEffect(
                    RenderEffect.createRuntimeShaderEffect(effect.shader, "input"),
                )
            effect is Effect.Matrix ->
                view.setRenderEffect(
                    RenderEffect.createColorFilterEffect(
                        android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(effect.matrix)),
                    ),
                )
            else -> view.setRenderEffect(null)
        }
    }

    /** Apply an [Effect] to a bitmap off the render path (used by the style-render test). */
    fun apply(bitmap: Bitmap, effect: Effect, seed: Int = 0xC0FFEE): Bitmap = when (effect) {
        is Effect.Agsl -> if (Build.VERSION.SDK_INT >= 33) {
            applyAgsl(bitmap, effect.lut, effect.grain, seed)
        } else {
            bitmap
        }
        is Effect.Matrix -> applyMatrix(bitmap, effect.matrix)
        Effect.None -> bitmap
    }

    @RequiresApi(33)
    fun applyAgsl(bitmap: Bitmap, lut: Lut3D, grain: Float, seed: Int): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(bitmap, 0f, 0f, GradingShader.exportPaint(lut, grain, seed, bitmap))
        return out
    }

    fun applyMatrix(bitmap: Bitmap, matrix: FloatArray): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix)) }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return out
    }

    /** Pixel-diff helper used by the style-render instrumented test. */
    fun meanAbsDiff(a: Bitmap, b: Bitmap): Float {
        val w = minOf(a.width, b.width)
        val h = minOf(a.height, b.height)
        val pa = IntArray(w * h)
        val pb = IntArray(w * h)
        a.getPixels(pa, 0, w, 0, 0, w, h)
        b.getPixels(pb, 0, w, 0, 0, w, h)
        var sum = 0.0
        for (i in pa.indices) {
            sum += abs((pa[i] shr 16 and 0xFF) - (pb[i] shr 16 and 0xFF)) +
                abs((pa[i] shr 8 and 0xFF) - (pb[i] shr 8 and 0xFF)) +
                abs((pa[i] and 0xFF) - (pb[i] and 0xFF))
        }
        return (sum / (pa.size * 3)).toFloat()
    }
}

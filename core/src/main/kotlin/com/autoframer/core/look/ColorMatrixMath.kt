package com.autoframer.core.look

/**
 * Pure 4x5 row-major color matrix math (same layout as android.graphics.ColorMatrix).
 * Derives the pre-API-31 fallback matrix from preset params. Reference CPU
 * evaluation is provided so tests can verify the fallback matches the LUT's
 * mid-tone behavior.
 */
object ColorMatrixMath {

    const val SIZE = 20

    fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )

    /** a∘b: apply b first, then a (matches ColorMatrix.setConcat). */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(SIZE)
        for (i in 0 until 4) {
            for (j in 0 until 5) {
                var sum = 0f
                for (k in 0 until 4) sum += a[i * 5 + k] * b[k * 5 + j]
                if (j == 4) sum += a[i * 5 + 4]
                out[i * 5 + j] = sum
            }
        }
        return out
    }

    fun saturation(amount: Float): FloatArray {
        val s = 1f + amount
        val inv = 1f - s
        val lr = 0.2126f * inv
        val lg = 0.7152f * inv
        val lb = 0.0722f * inv
        return floatArrayOf(
            lr + s, lg, lb, 0f, 0f,
            lr, lg + s, lb, 0f, 0f,
            lr, lg, lb + s, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    fun contrast(amount: Float): FloatArray {
        val c = 1f + amount * 2f
        val off = 0.5f * (1f - c)
        return floatArrayOf(
            c, 0f, 0f, 0f, off,
            0f, c, 0f, 0f, off,
            0f, 0f, c, 0f, off,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    fun whiteBalance(temperature: Float, tint: Float): FloatArray =
        floatArrayOf(
            1f + temperature * 0.5f, 0f, 0f, 0f, 0f,
            0f, 1f - tint * 0.4f, 0f, 0f, 0f,
            0f, 0f, 1f - temperature * 0.5f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )

    /** Fallback matrix for a preset (black point / rolloff / lift are LUT-only). */
    fun fromParams(p: PresetParams): FloatArray =
        multiply(saturation(p.saturation), multiply(contrast(p.contrast), whiteBalance(p.temperature, p.tint)))

    /** Reference CPU evaluation: r,g,b in 0..1 -> triple clamped to 0..1. */
    fun apply(m: FloatArray, r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val nr = m[0] * r + m[1] * g + m[2] * b + m[4]
        val ng = m[5] * r + m[6] * g + m[7] * b + m[9]
        val nb = m[10] * r + m[11] * g + m[12] * b + m[14]
        return Triple(nr.coerceIn(0f, 1f), ng.coerceIn(0f, 1f), nb.coerceIn(0f, 1f))
    }
}

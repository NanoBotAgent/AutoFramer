package com.autoframer.core.grain

/**
 * Deterministic film grain: pure integer-hash noise, no allocations, identical
 * on CPU and GPU (the AGSL shader uses the same constants).
 */
object GrainField {

    fun noise(x: Int, y: Int, seed: Int): Float {
        var h = x * 374761393 + y * 668265263 + seed * 2246822519
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF) / 32767.5f) - 1f
    }

    /** Grain amount in 0..1 8-bit units for the given normalized pixel value. */
    fun apply8bit(value8: Int, x: Int, y: Int, seed: Int, strength: Float): Int {
        if (strength <= 0f) return value8
        val n = noise(x, y, seed)
        // Grain strongest in midtones, weaker in highlights/shadows (film-like).
        val v = value8 / 255f
        val mid = 4f * v * (1f - v)
        val delta = n * strength * 24f * mid
        return (value8 + delta).toInt().coerceIn(0, 255)
    }
}

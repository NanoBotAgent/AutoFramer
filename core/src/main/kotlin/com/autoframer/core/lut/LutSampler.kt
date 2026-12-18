package com.autoframer.core.lut

/**
 * Deterministic trilinear sampler with domain normalization and edge clamping.
 * Pure float math — the full-resolution exporter uses this on the JVM.
 */
object LutSampler {

    fun sample(lut: Lut3D, r: Float, g: Float, b: Float, out: FloatArray) {
        val s = lut.size

        // Normalize into [0,1] inside the declared domain.
        fun norm(v: Float, i: Int): Float {
            val dmin = lut.domainMin[i]
            val dmax = lut.domainMax[i]
            val span = dmax - dmin
            val t = if (span <= 1e-6f) 0f else (v - dmin) / span
            return t.coerceIn(0f, 1f)
        }

        val rr = norm(r, 0) * (s - 1)
        val gg = norm(g, 1) * (s - 1)
        val bb = norm(b, 2) * (s - 1)

        val r0 = rr.toInt().coerceIn(0, s - 1)
        val g0 = gg.toInt().coerceIn(0, s - 1)
        val b0 = bb.toInt().coerceIn(0, s - 1)
        val r1 = (r0 + 1).coerceAtMost(s - 1)
        val g1 = (g0 + 1).coerceAtMost(s - 1)
        val b1 = (b0 + 1).coerceAtMost(s - 1)
        val fr = rr - r0
        val fg = gg - g0
        val fb = bb - b0

        for (ch in 0..2) {
            val c000 = lut.value(r0, g0, b0, ch)
            val c100 = lut.value(r1, g0, b0, ch)
            val c010 = lut.value(r0, g1, b0, ch)
            val c110 = lut.value(r1, g1, b0, ch)
            val c001 = lut.value(r0, g0, b1, ch)
            val c101 = lut.value(r1, g0, b1, ch)
            val c011 = lut.value(r0, g1, b1, ch)
            val c111 = lut.value(r1, g1, b1, ch)

            val c00 = c000 + (c100 - c000) * fr
            val c10 = c010 + (c110 - c010) * fr
            val c01 = c001 + (c101 - c001) * fr
            val c11 = c011 + (c111 - c011) * fr
            val c0 = c00 + (c10 - c00) * fg
            val c1 = c01 + (c11 - c01) * fg
            out[ch] = (c0 + (c1 - c0) * fb).coerceIn(0f, 1f)
        }
    }

    /** Convenience identity check helper used by tests and calibration. */
    fun isIdentity(lut: Lut3D, eps: Float): Boolean {
        val out = FloatArray(3)
        val steps = intArrayOf(0, lut.size / 2, lut.size - 1)
        for (ri in steps) for (gi in steps) for (bi in steps) {
            val rin = ri / (lut.size - 1f)
            val gin = gi / (lut.size - 1f)
            val bin = bi / (lut.size - 1f)
            sample(lut, rin, gin, bin, out)
            if (kotlin.math.abs(out[0] - rin) > eps ||
                kotlin.math.abs(out[1] - gin) > eps ||
                kotlin.math.abs(out[2] - bin) > eps
            ) return false
        }
        return true
    }
}

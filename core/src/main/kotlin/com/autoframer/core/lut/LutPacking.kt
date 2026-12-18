package com.autoframer.core.lut

/**
 * Packs a 3D LUT into the tiled 2D layout consumed by the AGSL preview shader
 * (AGSL cannot sample 3D textures). Layout: texture is (size*size) wide by
 * `size` tall; tile x-offset = blue, red varies within a tile, green is a row.
 */
object LutPacking {

    /** Flattened RGBA pixels for an ARGB_8888 bitmap of width size*size, height size. */
    fun packToArgb(lut: Lut3D): IntArray {
        val s = lut.size
        val out = IntArray(s * s * s)
        for (b in 0 until s) {
            for (g in 0 until s) {
                for (r in 0 until s) {
                    val src = lut.cellIndex(r, g, b)
                    val rr = (lut.grid[src] * 255f + 0.5f).toInt().coerceIn(0, 255)
                    val gg = (lut.grid[src + 1] * 255f + 0.5f).toInt().coerceIn(0, 255)
                    val bb = (lut.grid[src + 2] * 255f + 0.5f).toInt().coerceIn(0, 255)
                    val x = b * s + r
                    val y = g
                    out[y * (s * s) + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
        return out
    }

    /**
     * AGSL-side UV for a normalized color (matches [packToArgb] layout).
     * Grid-point colors (i/(s-1), j/(s-1), k/(s-1)) map exactly onto texel
     * centers of their own cell.
     */
    fun uvFor(r: Float, g: Float, b: Float, size: Int): Pair<Float, Float> {
        val rr = r * (size - 1)
        val gg = g * (size - 1)
        val bb = b * (size - 1)
        val kb = bb.toInt().coerceIn(0, size - 1)
        val u = (kb * size + rr + 0.5f) / (size * size)
        val v = (gg + 0.5f) / size
        return u to v
    }
}

package com.autoframer.core.look

import com.autoframer.core.lut.Lut3D

/**
 * Builds the deterministic 3D LUT for a look (shared by GPU preview and the
 * CPU full-res exporter) and derives the ColorMatrix fallback for older
 * Android versions. LUT size is fixed at 17^3 — plenty for tone+color and
 * cheap to pack into a 2D texture for AGSL.
 */
object PresetLutFactory {

    const val LUT_SIZE = 17

    /** Float grid in [Lut3D] layout: ((b*size + g)*size + r)*3 + channel. */
    fun buildGrid(p: PresetParams, size: Int = LUT_SIZE): FloatArray {
        val grid = FloatArray(size * size * size * 3)
        val inv = 1f / (size - 1)
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    val (or, og, ob) = PresetParams.apply(r * inv, g * inv, b * inv, p)
                    val idx = ((b * size + g) * size + r) * 3
                    grid[idx] = or
                    grid[idx + 1] = og
                    grid[idx + 2] = ob
                }
            }
        }
        return grid
    }

    fun buildLut(p: PresetParams, size: Int = LUT_SIZE): Lut3D =
        Lut3D(size, buildGrid(p, size))
}

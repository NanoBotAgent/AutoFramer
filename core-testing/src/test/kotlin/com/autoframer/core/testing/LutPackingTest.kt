package com.autoframer.core.testing

import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.lut.LutPacking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The packed-LUT contract that the AGSL shader depends on: tile layout, texel
 * center alignment of uvFor, and a full pack→uv→decode round trip equal to the
 * float LUT within 8-bit rounding.
 */
class LutPackingTest {

    private fun identityGrid(size: Int): FloatArray {
        val grid = FloatArray(size * size * size * 3)
        val inv = 1f / (size - 1)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val idx = ((b * size + g) * size + r) * 3
            grid[idx] = r * inv; grid[idx + 1] = g * inv; grid[idx + 2] = b * inv
        }
        return grid
    }

    private fun packedPixel(pixels: IntArray, size: Int, x: Int, y: Int): Int =
        pixels[y * (size * size) + x]

    private fun assertNear(a: Float, b: Float, eps: Float, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun identitySize2TileLayoutIsExact() {
        val lut = com.autoframer.core.lut.Lut3D(2, identityGrid(2))
        val pixels = LutPacking.packToArgb(lut)
        assertEquals(8, pixels.size)
        for (b in 0..1) for (g in 0..1) for (r in 0..1) {
            val x = b * 2 + r
            val y = g
            val p = packedPixel(pixels, 2, x, y)
            val expect = (0xFF shl 24) or (r * 255 shl 16) or (g * 255 shl 8) or (b * 255)
            assertEquals(expect, p, "tile(x=$x,y=$y) must hold cell(r=$r,g=$g,b=$b)")
        }
    }

    @Test
    fun alphaChannelAlwaysOpaque() {
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val pixels = LutPacking.packToArgb(lut)
        for (p in pixels) {
            assertEquals(0xFF, p ushr 24, "packed LUT texel must be opaque")
        }
    }

    @Test
    fun uvForGridPointsLandsInTexelCenters() {
        val s = 17
        for (kb in intArrayOf(0, 5, 16)) {
            for (rr in intArrayOf(0, 8, 16)) {
                for (gg in intArrayOf(0, 11, 16)) {
                    val (u, v) = LutPacking.uvFor(rr / (s - 1f), gg / (s - 1f), kb / (s - 1f), s)
                    val tx = u * (s * s)
                    val ty = v * s
                    // Center of texel (kb*s+rr, gg): strictly inside it.
                    assertTrue(tx > kb * s + rr && tx < kb * s + rr + 1, "tx=$tx")
                    assertTrue(ty > gg && ty < gg + 1, "ty=$ty")
                }
            }
        }
    }

    @Test
    fun packUvDecodeRoundTripMatchesFloatLut() {
        val lut = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        val pixels = LutPacking.packToArgb(lut)
        val s = lut.size
        var checked = 0
        for (b in 0 until s step 4) {
            for (g in 0 until s step 4) {
                for (r in 0 until s step 4) {
                    val (u, v) = LutPacking.uvFor(r / (s - 1f), g / (s - 1f), b / (s - 1f), s)
                    val x = (u * (s * s)).toInt()
                    val y = (v * s).toInt()
                    val p = packedPixel(pixels, s, x, y)
                    val rr = (p shr 16 and 0xFF) / 255f
                    val gg = (p shr 8 and 0xFF) / 255f
                    val bb = (p and 0xFF) / 255f
                    assertNear(rr, lut.value(r, g, b, 0), 0.51f / 255f, "r cell($r,$g,$b)")
                    assertNear(gg, lut.value(r, g, b, 1), 0.51f / 255f, "g cell($r,$g,$b)")
                    assertNear(bb, lut.value(r, g, b, 2), 0.51f / 255f, "b cell($r,$g,$b)")
                    checked++
                }
            }
        }
        assertTrue(checked >= 25, "round trip must cover a real sample: $checked")
    }

    @Test
    fun identityLutPackingRoundTripsExactly() {
        val s = 4
        val lut = com.autoframer.core.lut.Lut3D(s, identityGrid(s))
        val pixels = LutPacking.packToArgb(lut)
        for (b in 0 until s) for (g in 0 until s) for (r in 0 until s) {
            val (u, v) = LutPacking.uvFor(r / (s - 1f), g / (s - 1f), b / (s - 1f), s)
            val x = (u * (s * s)).toInt()
            val y = (v * s).toInt()
            val p = packedPixel(pixels, s, x, y)
            assertEquals(r * 255 / (s - 1), p shr 16 and 0xFF, "identity red at ($r,$g,$b)")
            assertEquals(g * 255 / (s - 1), p shr 8 and 0xFF, "identity green at ($r,$g,$b)")
            assertEquals(b * 255 / (s - 1), p and 0xFF, "identity blue at ($r,$g,$b)")
        }
    }
}

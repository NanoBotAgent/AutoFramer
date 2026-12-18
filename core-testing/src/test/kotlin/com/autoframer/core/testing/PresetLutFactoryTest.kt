package com.autoframer.core.testing

import com.autoframer.core.look.LookPreset
import com.autoframer.core.look.PresetLutFactory
import com.autoframer.core.look.PresetParams
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The LUT factory is the shared source of truth for CPU export and GPU preview:
 * grid layout, exact agreement with PresetParams.apply at grid points, bounded
 * output, custom sizes, and distinctness of the shipped looks.
 */
class PresetLutFactoryTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-5f, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b got $a $msg")

    @Test
    fun defaultGridDimensions() {
        val grid = PresetLutFactory.buildGrid(LookPreset.CLEAN.params)
        assertEquals(17 * 17 * 17 * 3, grid.size)
        assertEquals(17, PresetLutFactory.LUT_SIZE)
    }

    @Test
    fun gridPointExactlyMatchesApply() {
        val params = LookPreset.PRESS.params
        val lut = PresetLutFactory.buildLut(params)
        val spots = listOf(
            intArrayOf(0, 0, 0), intArrayOf(8, 8, 8), intArrayOf(16, 16, 16),
            intArrayOf(3, 9, 14), intArrayOf(16, 0, 7),
        )
        for ((r, g, b) in spots.map { Triple(it[0], it[1], it[2]) }) {
            val (er, eg, eb) = PresetParams.apply(r / 16f, g / 16f, b / 16f, params)
            assertNear(lut.value(r, g, b, 0), er, msg = "r@($r,$g,$b)")
            assertNear(lut.value(r, g, b, 1), eg, msg = "g@($r,$g,$b)")
            assertNear(lut.value(r, g, b, 2), eb, msg = "b@($r,$g,$b)")
        }
    }

    @Test
    fun endpointsAreSane() {
        for (preset in LookPreset.entries) {
            val lut = PresetLutFactory.buildLut(preset.params)
            val black = floatArrayOf(lut.value(0, 0, 0, 0), lut.value(0, 0, 0, 1), lut.value(0, 0, 0, 2))
            for ((i, v) in black.withIndex()) {
                assertTrue(v >= 0f, "${preset.id} black channel $i below 0")
            }
            val white = floatArrayOf(lut.value(16, 16, 16, 0), lut.value(16, 16, 16, 1), lut.value(16, 16, 16, 2))
            for ((i, v) in white.withIndex()) {
                assertTrue(v <= 1f, "${preset.id} white channel $i above 1")
                assertTrue(v >= 0.85f, "${preset.id} white must stay bright: $v")
            }
        }
        // PRESS crushes black to exactly zero (blackPoint floor).
        val press = PresetLutFactory.buildLut(LookPreset.PRESS.params)
        assertEquals(0f, press.value(0, 0, 0, 0))
    }

    @Test
    fun allGridValuesBounded() {
        for (preset in LookPreset.entries) {
            val grid = PresetLutFactory.buildGrid(preset.params)
            for (v in grid) {
                assertTrue(v in 0f..1f, "${preset.id} value out of range: $v")
            }
        }
    }

    @Test
    fun customSizeIsSupported() {
        val params = LookPreset.DUSK.params
        val lut = PresetLutFactory.buildLut(params, size = 5)
        assertEquals(5, lut.size)
        assertEquals(5 * 5 * 5 * 3, lut.grid.size)
        val (er, eg, eb) = PresetParams.apply(4 / 4f, 2 / 4f, 0 / 4f, params)
        assertNear(lut.value(4, 2, 0, 0), er, msg = "custom size r")
        assertNear(lut.value(4, 2, 0, 1), eg, msg = "custom size g")
        assertNear(lut.value(4, 2, 0, 2), eb, msg = "custom size b")
    }

    @Test
    fun shippedLooksAreDistinct() {
        val clean = PresetLutFactory.buildGrid(LookPreset.CLEAN.params)
        val harbor = PresetLutFactory.buildGrid(LookPreset.HARBOR.params)
        val dusk = PresetLutFactory.buildGrid(LookPreset.DUSK.params)
        val press = PresetLutFactory.buildGrid(LookPreset.PRESS.params)
        val all = listOf(clean, harbor, dusk, press)
        for (i in all.indices) for (j in i + 1 until all.size) {
            assertTrue(!all[i].contentEquals(all[j]), "looks $i and $j must differ")
        }
    }

    @Test
    fun lutIsDeterministicAcrossBuilds() {
        val a = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        val b = PresetLutFactory.buildLut(LookPreset.HARBOR.params)
        assertTrue(a.grid.contentEquals(b.grid))
        assertEquals(a.size, b.size)
    }
}

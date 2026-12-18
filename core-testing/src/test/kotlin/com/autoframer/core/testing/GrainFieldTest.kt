package com.autoframer.core.testing

import com.autoframer.core.grain.GrainField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Deterministic grain: bounds, byte clamping, zero-strength identity, midtone
 * weighting, and spatial decorrelation.
 */
class GrainFieldTest {

    @Test
    fun noiseIsBoundedAndDeterministic() {
        for (x in 0 until 64) for (y in 0 until 64) {
            val n = GrainField.noise(x, y, 9)
            assertTrue(n >= -1.0001f && n <= 1.0001f, "noise out of range: $n")
            assertEquals(n, GrainField.noise(x, y, 9), "must be deterministic")
        }
    }

    @Test
    fun seedChangesTheField() {
        var differed = 0
        for (x in 0 until 64) {
            if (GrainField.noise(x, 3, 1) != GrainField.noise(x, 3, 2)) differed++
        }
        assertTrue(differed > 32, "seed must matter for most positions: $differed/64")
    }

    @Test
    fun adjacentPixelsAreDecorrelated() {
        var differed = 0
        for (x in 0 until 100) {
            if (GrainField.noise(x, 17, 5) != GrainField.noise(x + 1, 17, 5)) differed++
        }
        assertTrue(differed >= 90, "hash must decorrelate neighbors: $differed/100")
    }

    @Test
    fun zeroStrengthIsExactIdentity() {
        for ((v, x, y) in listOf(
            Triple(0, 1, 2), Triple(128, 300, 400), Triple(255, 999, 888), Triple(7, 0, 0),
        )) {
            assertEquals(v, GrainField.apply8bit(v, x, y, 42, 0f), "strength 0 must not touch pixels")
            assertEquals(v, GrainField.apply8bit(v, x, y, 42, -0.5f), "negative strength is a no-op")
        }
    }

    @Test
    fun deltaIsBoundedByStrength() {
        // |delta| <= strength * 24 (mid <= 1, |noise| <= 1); rounding adds <= 1.
        for (x in 0 until 256) {
            for (v in intArrayOf(10, 64, 128, 200, 245)) {
                val out = GrainField.apply8bit(v, x, 5, 7, 1f)
                assertTrue(kotlin.math.abs(out - v) <= 25, "delta too large: v=$v out=$out")
                assertTrue(out in 0..255, "out of byte range: $out")
            }
        }
    }

    @Test
    fun extremesAreNeverTouched() {
        // mid = 4v(1-v) is 0 at both endpoints: grain vanishes there.
        for (x in 0 until 256) {
            assertEquals(0, GrainField.apply8bit(0, x, 1, 3, 1f), "black must stay black")
            assertEquals(255, GrainField.apply8bit(255, x, 1, 3, 1f), "white must stay white")
        }
    }

    @Test
    fun midtonesGetTheStrongestGrain() {
        fun meanDelta(value: Int): Double {
            var sum = 0.0
            for (x in 0 until 256) sum += kotlin.math.abs(GrainField.apply8bit(value, x, 10, 1, 1f) - value)
            return sum / 256
        }
        val mid = meanDelta(128)
        val shadowEdge = meanDelta(20)
        val highlightEdge = meanDelta(235)
        assertTrue(mid > shadowEdge, "midtone $mid must beat shadow edge $shadowEdge")
        assertTrue(mid > highlightEdge, "midtone $mid must beat highlight edge $highlightEdge")
    }

    @Test
    fun bothGrainDirectionsOccur() {
        var up = 0
        var down = 0
        for (x in 0 until 256) {
            val out = GrainField.apply8bit(128, x, 21, 11, 0.5f)
            if (out > 128) up++ else if (out < 128) down++
        }
        assertTrue(up > 20 && down > 20, "grain must go both ways: up=$up down=$down")
    }
}

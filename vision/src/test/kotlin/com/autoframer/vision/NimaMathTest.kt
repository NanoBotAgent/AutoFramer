package com.autoframer.vision

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test

/** NIMA 10-bin distribution math: the model output → scalar score contract. */
class NimaMathTest {

    @Test
    fun uniformDistributionMeansFivePointFive() {
        val uniform = FloatArray(10) { 0.1f }
        assertEquals(5.5f, NimaMath.meanScore(uniform), 1e-5f)
    }

    @Test
    fun allMassOnTheLowestBinScoresOne() {
        val dist = FloatArray(10)
        dist[0] = 1f
        assertEquals(1f, NimaMath.meanScore(dist), 1e-6f)
    }

    @Test
    fun allMassOnTheHighestBinScoresTen() {
        val dist = FloatArray(10)
        dist[9] = 1f
        assertEquals(10f, NimaMath.meanScore(dist), 1e-6f)
    }

    @Test
    fun peakedDistributionSitsAtItsBin() {
        val dist = FloatArray(10)
        dist[6] = 1f // bin 7 (1-based)
        assertEquals(7f, NimaMath.meanScore(dist), 1e-6f)
    }

    @Test
    fun normalizationMapsOneToZeroAndTenToOne() {
        assertEquals(0f, NimaMath.normalized01(1f), 1e-6f)
        assertEquals(1f, NimaMath.normalized01(10f), 1e-6f)
        assertEquals(0.5f, NimaMath.normalized01(5.5f), 1e-4f)
    }

    @Test
    fun outOfRangeMeansAreClamped() {
        assertEquals(0f, NimaMath.normalized01(-2f))
        assertEquals(1f, NimaMath.normalized01(42f))
    }

    @Test
    fun shortDistributionsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            NimaMath.meanScore(FloatArray(9) { 0.1f })
        }
    }
}

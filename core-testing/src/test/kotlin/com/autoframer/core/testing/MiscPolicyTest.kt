package com.autoframer.core.testing

import com.autoframer.core.grain.GrainField
import com.autoframer.core.thermal.ThermalLevel
import com.autoframer.core.thermal.ThermalPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MiscPolicyTest {

    @Test
    fun grainIsDeterministicAndBounded() {
        val a = GrainField.noise(123, 456, 7)
        val b = GrainField.noise(123, 456, 7)
        assertEquals(a, b)
        for (x in 0 until 64) for (y in 0 until 64) {
            val n = GrainField.noise(x, y, 42)
            assertTrue(n >= -1.0001f && n <= 1.0001f, "grain out of range: $n")
        }
        assertTrue(GrainField.noise(1, 1, 1) != GrainField.noise(1, 1, 2), "seed must matter")
    }

    @Test
    fun grainStrongestInMidtones() {
        val strength = 1f
        val mid = GrainField.apply8bit(128, 10, 10, 1, strength)
        val extreme = GrainField.apply8bit(250, 10, 10, 1, strength)
        val deltaMid = kotlin.math.abs(mid - 128)
        val deltaExtreme = kotlin.math.abs(extreme - 250)
        assertTrue(deltaMid >= deltaExtreme, "midtone delta $deltaMid must exceed highlight delta $deltaExtreme")
        // clamped to valid byte range
        val clamped = GrainField.apply8bit(255, 0, 0, 3, 1f)
        assertTrue(clamped in 0..255)
    }

    @Test
    fun thermalGovernorMatchesSpec() {
        val normal = ThermalPolicy.adapt(ThermalLevel.NONE)
        assertEquals(1f, normal.throttleFactor)
        assertTrue(normal.allowPreviewGrading && !normal.pauseAnalysis)

        val moderate = ThermalPolicy.adapt(ThermalLevel.MODERATE)
        assertEquals(1.5f, moderate.throttleFactor)

        val severe = ThermalPolicy.adapt(ThermalLevel.SEVERE)
        assertEquals(2.5f, severe.throttleFactor)
        assertFalse(severe.allowPreviewGrading, "SEVERE stops GPU preview grading")
        assertFalse(severe.pauseAnalysis)

        val critical = ThermalPolicy.adapt(ThermalLevel.CRITICAL)
        assertEquals(4f, critical.throttleFactor)
        assertTrue(critical.pauseAnalysis, "CRITICAL pauses live analysis")
    }
}

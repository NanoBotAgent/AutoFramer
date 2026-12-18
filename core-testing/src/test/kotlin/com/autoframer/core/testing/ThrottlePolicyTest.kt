package com.autoframer.core.testing

import com.autoframer.core.throttle.ThrottlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThrottlePolicyTest {

    @Test
    fun firstFrameAllowedThenIntervalGated() {
        val p = ThrottlePolicy(minIntervalMs = 300)
        assertTrue(p.tryBegin(0))
        assertTrue(p.busy)
        assertFalse(p.tryBegin(100))
        assertFalse(p.tryBegin(299))
        p.end()
        assertFalse(p.busy)
        assertFalse(p.tryBegin(299))
        assertTrue(p.tryBegin(300), "interval boundary must open the gate")
    }

    @Test
    fun busyBackpressureBlocksEvenOutsideInterval() {
        var now = 0L
        val p = ThrottlePolicy(minIntervalMs = 0) { now }
        assertTrue(p.tryBegin())
        now = 10_000
        assertFalse(p.tryBegin(), "previous inference still running → skip frame")
        p.end()
        assertTrue(p.tryBegin())
    }

    @Test
    fun dynamicThermalFactorExtendsInterval() {
        val p = ThrottlePolicy(minIntervalMs = 300)
        p.setDynamicFactor(2.5f)
        assertEquals(750L, p.effectiveIntervalMs)
        assertTrue(p.tryBegin(0))
        p.end()
        assertFalse(p.tryBegin(700))
        assertTrue(p.tryBegin(750))
        p.setDynamicFactor(0f)
        assertEquals(300L, p.effectiveIntervalMs, "factor clamped to >= 1")
        p.setDynamicFactor(100f)
        assertEquals(1200L, p.effectiveIntervalMs, "factor clamped to <= 4")
    }

    @Test
    fun resetOpensTheGate() {
        val p = ThrottlePolicy(minIntervalMs = 5_000)
        assertTrue(p.tryBegin(0))
        p.end()
        assertFalse(p.tryBegin(1))
        p.reset()
        assertTrue(p.tryBegin(1))
    }
}

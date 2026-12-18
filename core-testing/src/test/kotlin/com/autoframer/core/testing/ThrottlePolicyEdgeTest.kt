package com.autoframer.core.testing

import com.autoframer.core.throttle.ThrottlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Throttling edge coverage with an injected clock: exact interval boundaries,
 * busy backpressure independent of the clock, factor clamping, reset semantics.
 */
class ThrottlePolicyEdgeTest {

    @Test
    fun injectedClockBoundaryIsExact() {
        var now = 0L
        val p = ThrottlePolicy(minIntervalMs = 100) { now }
        assertTrue(p.tryBegin())
        p.end()
        assertFalse(p.tryBegin(), "now=99")
        now = 99
        assertFalse(p.tryBegin(), "now=99")
        now = 100
        assertTrue(p.tryBegin(), "boundary opens the gate")
    }

    @Test
    fun busyGateIsIndependentOfClock() {
        var now = 0L
        val p = ThrottlePolicy(minIntervalMs = 0) { now }
        assertTrue(p.tryBegin())
        now = 1_000_000
        assertFalse(p.tryBegin(), "busy must block even with an enormous time jump")
        p.end()
        assertTrue(p.tryBegin())
    }

    @Test
    fun intervalZeroAllowsEveryFrameWhenNotBusy() {
        val p = ThrottlePolicy(minIntervalMs = 0)
        repeat(100) {
            assertTrue(p.tryBegin(), "frame $it must be allowed at interval 0")
            p.end()
        }
    }

    @Test
    fun dynamicFactorScalesAndClamps() {
        val p = ThrottlePolicy(minIntervalMs = 100)
        p.setDynamicFactor(0f)
        assertEquals(100L, p.effectiveIntervalMs, "clamp low to 1")
        p.setDynamicFactor(4f)
        assertEquals(400L, p.effectiveIntervalMs)
        p.setDynamicFactor(100f)
        assertEquals(400L, p.effectiveIntervalMs, "clamp high to 4")
        // Boundary: 399 blocked, 400 allowed.
        assertTrue(p.tryBegin(0))
        p.end()
        assertFalse(p.tryBegin(399))
        assertTrue(p.tryBegin(400))
    }

    @Test
    fun resetMidBusyReopensEverything() {
        val p = ThrottlePolicy(minIntervalMs = 10_000)
        assertTrue(p.tryBegin(0))
        assertTrue(p.busy)
        assertFalse(p.tryBegin(1))
        p.reset()
        assertFalse(p.busy)
        assertTrue(p.tryBegin(1), "reset must clear both the busy flag and the last-start stamp")
    }

    @Test
    fun negativeIntervalIsRejected() {
        assertFailsWith<IllegalArgumentException> { ThrottlePolicy(minIntervalMs = -1) }
        ThrottlePolicy(minIntervalMs = 0) // legal
    }

    @Test
    fun endWithoutBeginIsSafe() {
        val p = ThrottlePolicy(minIntervalMs = 10)
        p.end()
        assertFalse(p.busy)
        assertTrue(p.tryBegin(0))
    }
}

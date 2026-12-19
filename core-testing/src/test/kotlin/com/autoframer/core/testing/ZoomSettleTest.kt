package com.autoframer.core.testing

import com.autoframer.core.camera.ZoomSettle
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * Zoom-settle polling with virtual time: captures must only fire once the
 * camera really reports the target ratio, and must give up cleanly when it
 * never does or the camera disappears.
 */
class ZoomSettleTest {

    @Test
    fun returnsImmediatelyWhenAlreadyAtTarget() = runTest {
        var calls = 0
        val provider: suspend () -> Float? = { calls++; 2.5f }
        val settled = ZoomSettle.await(provider, target = 2.5f, timeoutMs = 1200, pollMs = 40)
        assertTrue(settled)
        assertEquals(1, calls, "no polls needed when already settled")
    }

    @Test
    fun convergesAfterAFewPolls() = runTest {
        val sequence = listOf(1.0f, 1.8f, 2.4f, 2.51f, 2.49f)
        var idx = 0
        var polls = 0
        val provider: suspend () -> Float? = {
            polls++
            sequence[minOf(idx++, sequence.lastIndex)]
        }
        val settled = ZoomSettle.await(provider, target = 2.5f, timeoutMs = 1200, pollMs = 40)
        assertTrue(settled, "provider reaching 2.5±0.02 must count as settled")
        assertEquals(4, polls, "2.51 is within the epsilon band — settled on the 4th poll")
    }

    @Test
    fun timesOutWhenTheRatioNeverArrives() = runTest {
        var polls = 0
        val provider: suspend () -> Float? = { polls++; 1.0f }
        val settled = ZoomSettle.await(provider, target = 4.0f, timeoutMs = 1200, pollMs = 40)
        assertFalse(settled, "stuck ratio must time out, not hang")
        assertEquals(1200L / 40L, polls.toLong(), "budget must be timeout/pollCount")
    }

    @Test
    fun nullProviderMeansTheCameraIsGone() = runTest {
        var calls = 0
        val provider: suspend () -> Float? = { calls++; null }
        val settled = ZoomSettle.await(provider, target = 2f, timeoutMs = 1200)
        assertFalse(settled)
        assertEquals(1, calls, "must stop on the first null, not keep polling")
    }

    @Test
    fun epsilonBandAcceptsNearbyRatios() = runTest {
        val provider: suspend () -> Float? = { 2.01f }
        assertTrue(ZoomSettle.await(provider, target = 2.0f), "0.01 difference is within the 0.02 band")
        val far: suspend () -> Float? = { 2.05f }
        assertFalse(ZoomSettle.await(far, target = 2.0f), "0.05 difference exceeds the band")
    }

    @Test
    fun onePollMinimumWhenTimeoutIsTiny() = runTest {
        var polls = 0
        val provider: suspend () -> Float? = { polls++; 1f }
        val settled = ZoomSettle.await(provider, target = 5f, timeoutMs = 10, pollMs = 40)
        assertFalse(settled)
        assertEquals(1, polls, "at least one poll must happen even for a tiny budget")
    }

    @Test
    fun injectedDelayIsHonoredForEveryPoll() = runTest {
        val delays = mutableListOf<Long>()
        var value = 1f
        val provider: suspend () -> Float? = { value = 2.5f; value }
        // First poll settles → zero delays
        ZoomSettle.await(provider, target = 2.5f, timeoutMs = 1000, pollMs = 40, delayFn = { delays.add(it) })
        assertEquals(0, delays.size)
        // Never settles → delay before each retry after the first poll
        val stuck: suspend () -> Float? = { 1f }
        ZoomSettle.await(stuck, target = 9f, timeoutMs = 200, pollMs = 50, delayFn = { delays.add(it) })
        assertEquals(4, delays.size, "200/50=4 polls, and the delay also runs after the final failed poll")
        assertTrue(delays.all { it == 50L })
    }
}

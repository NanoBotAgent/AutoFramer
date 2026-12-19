package com.autoframer.core.camera

import kotlinx.coroutines.delay

/**
 * Zoom changes are asynchronous: `CameraControl.setZoomRatio` returns before
 * the HAL has actually applied the ratio. Capturing before the zoom settles
 * produces a photo at the OLD zoom — wrong framing and wrong crop mapping.
 *
 * This helper polls an injectable ratio provider until it reaches the target
 * (within [EPSILON]) or the poll budget is exhausted. The budget is expressed
 * as a poll COUNT derived from timeout/poll interval (never wall-clock time),
 * so the loop is deterministic and JVM-testable with virtual time.
 */
object ZoomSettle {

    /** CameraX zoomState values are float-rounded; 0.02 is a safe match band. */
    const val EPSILON = 0.02f
    const val DEFAULT_TIMEOUT_MS = 1200L
    const val POLL_MS = 40L

    /**
     * Returns true as soon as provider() reports a ratio within [epsilon] of
     * [target]; false when the provider reports null (camera gone) or after
     * timeoutMs/pollMs failed polls.
     */
    suspend fun await(
        provider: suspend () -> Float?,
        target: Float,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        epsilon: Float = EPSILON,
        pollMs: Long = POLL_MS,
        delayFn: suspend (Long) -> Unit = { delay(it) },
    ): Boolean {
        require(pollMs > 0) { "pollMs must be positive" }
        val polls = (timeoutMs / pollMs).toInt().coerceAtLeast(1)
        repeat(polls) {
            val current = provider() ?: return false
            if (kotlin.math.abs(current - target) <= epsilon) return true
            delayFn(pollMs)
        }
        return false
    }
}

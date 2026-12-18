package com.autoframer.core.throttle

/**
 * Decides whether a delivered camera frame should be analyzed. Enforces:
 *  - a minimum interval between inferences (live detection ~3 fps, not 30)
 *  - a busy flag: a new frame is skipped while the previous inference runs
 *    (backpressure — never queue up inference work)
 */
class ThrottlePolicy(
    val minIntervalMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(minIntervalMs >= 0) { "minIntervalMs must be >= 0" }
    }

    var busy = false
        private set

    private var lastStartedMs = Long.MIN_VALUE
    private var dynamicFactor = 1f

    /** Interval multiplied by a thermal factor (1..4). */
    val effectiveIntervalMs: Long get() = (minIntervalMs * dynamicFactor).toLong()

    /** Attempt to claim an inference slot for a frame at the current time. */
    fun tryBegin(nowMs: Long = clock()): Boolean {
        if (busy) return false
        if (lastStartedMs != Long.MIN_VALUE && nowMs - lastStartedMs < effectiveIntervalMs) return false
        busy = true
        lastStartedMs = nowMs
        return true
    }

    /** Marks the inference finished; backpressure gate opens. */
    fun end() {
        busy = false
    }

    /** Thermal governor hook: 1..4 multiplier, clamped. */
    fun setDynamicFactor(factor: Float) {
        dynamicFactor = factor.coerceIn(1f, 4f)
    }

    fun reset() {
        busy = false
        lastStartedMs = Long.MIN_VALUE
    }
}

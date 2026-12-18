package com.autoframer.vision

import com.autoframer.core.throttle.ThrottlePolicy

/**
 * Backpressure wrapper: at most one inference in flight (the caller's worker
 * thread serializes), minimum interval between inferences. Frames arriving
 * between slots are dropped (never queued) — the camera thread returns
 * immediately.
 */
class ThrottledFrameAnalyzer(
    private val inner: FrameAnalyzer,
    minIntervalMs: Long = DEFAULT_INTERVAL_MS,
) {
    val policy = ThrottlePolicy(minIntervalMs)

    /** Runs inference when a slot is available; null = frame skipped. */
    fun analyzeIfAllowed(frame: AnalysisFrame): DetectionResult? {
        if (!policy.tryBegin()) return null
        return try {
            inner.detect(frame)
        } finally {
            policy.end()
        }
    }

    fun release() {
        policy.reset()
        inner.release()
    }

    companion object {
        /** ~3.5 fps live analysis cadence. */
        const val DEFAULT_INTERVAL_MS = 280L
    }
}

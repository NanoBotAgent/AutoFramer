package com.autoframer.vision

import android.graphics.Bitmap
import com.autoframer.core.geometry.CropScorer

/**
 * One delivered analysis frame. [bitmap] is always an UPRIGHT, RGBA_8888 bitmap
 * from the pool (rotation + mirroring already applied by the pipeline), capped
 * to the analyzer input size for cheap inference.
 */
data class AnalysisFrame(
    val bitmap: Bitmap,
    val timestampMs: Long,
)

/** Output of a detector pass; boxes are normalized to the frame bitmap. */
data class DetectionResult(
    val subjects: List<CropScorer.SubjectBox>,
    val inferenceMs: Long,
)

/**
 * The single analyzer contract implemented by MediaPipe detectors and any
 * future engine. Implementations must:
 *  - never throw (return an empty result on failure — one bad frame must never
 *    kill the camera),
 *  - release native resources in [release],
 *  - be called from the analysis worker thread only (synchronous by design:
 *    inference is serialized on that thread and the throttle gate prevents
 *    queueing).
 */
interface FrameAnalyzer {
    fun detect(frame: AnalysisFrame): DetectionResult
    fun release()
}

/** Always-empty analyzer used when models are unavailable or analysis is off. */
class NoOpFrameAnalyzer : FrameAnalyzer {
    override fun detect(frame: AnalysisFrame) = DetectionResult(emptyList(), 0L)
    override fun release() = Unit
}

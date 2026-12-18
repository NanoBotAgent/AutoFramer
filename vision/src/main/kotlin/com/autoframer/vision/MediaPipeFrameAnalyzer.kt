package com.autoframer.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facedetector.FaceDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector

/**
 * MediaPipe Tasks Vision analyzer: BlazeFace short-range faces + EfficientDet
 * Lite0 objects, both fully on-device and free. Model files are loaded from
 * assets; if they are missing the analyzer degrades permanently to empty
 * results (the app then frames on segments only) — it never crashes and never
 * retries a failed init in the per-frame path.
 *
 * Memory discipline: input is the pooled downscaled bitmap (max side
 * [MAX_INPUT_SIDE]), MPImage wraps it without copying.
 */
class MediaPipeFrameAnalyzer(
    context: Context,
    private val device: Device = Device.CPU,
) : FrameAnalyzer {

    enum class Device { CPU, GPU }

    private val appContext = context.applicationContext

    private var faceDetector: FaceDetector? = null
    private var objectDetector: ObjectDetector? = null
    @Volatile private var initFailed = false

    private fun ensureFace(): FaceDetector? {
        faceDetector?.let { return it }
        if (initFailed) return null
        synchronized(this) {
            faceDetector?.let { return it }
            return try {
                val base = BaseOptions.builder()
                    .setModelAssetPath(FACE_MODEL)
                    .setDelegate(
                        if (device == Device.GPU) Delegate.GPU
                        else Delegate.CPU,
                    )
                    .build()
                val options = FaceDetector.FaceDetectorOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.IMAGE)
                    .setMinDetectionConfidence(0.4f)
                    .build()
                FaceDetector.createFromOptions(appContext, options).also { faceDetector = it }
            } catch (t: Throwable) {
                Log.w(TAG, "face detector init failed (missing model?)", t)
                initFailed = true
                null
            }
        }
    }

    private fun ensureObject(): ObjectDetector? {
        objectDetector?.let { return it }
        if (initFailed) return null
        synchronized(this) {
            objectDetector?.let { return it }
            return try {
                val base = BaseOptions.builder()
                    .setModelAssetPath(OBJECT_MODEL)
                    .setDelegate(
                        if (device == Device.GPU) Delegate.GPU
                        else Delegate.CPU,
                    )
                    .build()
                val options = ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.IMAGE)
                    .setScoreThreshold(CropScorer.CONFIDENCE_MIN)
                    .setMaxResults(MAX_RESULTS)
                    .build()
                ObjectDetector.createFromOptions(appContext, options).also { objectDetector = it }
            } catch (t: Throwable) {
                Log.w(TAG, "object detector init failed (missing model?)", t)
                initFailed = true
                null
            }
        }
    }

    override fun detect(frame: AnalysisFrame): DetectionResult {
        val start = System.currentTimeMillis()
        val subjects = ArrayList<CropScorer.SubjectBox>(8)
        val w = frame.bitmap.width.toFloat()
        val h = frame.bitmap.height.toFloat()

        try {
            val mpImage: MPImage = BitmapImageBuilder(frame.bitmap).build()

            ensureFace()?.let { fd ->
                val result = fd.detect(mpImage)
                for (d in result.detections()) {
                    val bb: RectF = d.boundingBox() ?: continue
                    subjects.add(
                        CropScorer.SubjectBox(
                            normalize(bb, w, h), CropScorer.Kind.FACE,
                            d.categories().firstOrNull()?.score() ?: 1f,
                        ),
                    )
                }
            }

            ensureObject()?.let { od ->
                val result = od.detect(mpImage)
                for (d in result.detections()) {
                    val bb: RectF = d.boundingBox() ?: continue
                    val category = d.categories().firstOrNull()?.categoryName() ?: "object"
                    val kind = if (category.equals("person", true)) {
                        CropScorer.Kind.PERSON
                    } else {
                        CropScorer.Kind.OBJECT
                    }
                    subjects.add(
                        CropScorer.SubjectBox(
                            normalize(bb, w, h), kind,
                            d.categories().firstOrNull()?.score() ?: 0.5f,
                        ),
                    )
                }
            }
        } catch (t: Throwable) {
            // Never let a bad frame crash the camera.
            Log.w(TAG, "detect failed on frame; returning partial/empty", t)
        }

        return DetectionResult(subjects, System.currentTimeMillis() - start)
    }

    private fun normalize(bb: RectF, w: Float, h: Float): CropRect = CropRect(
        (bb.left / w).coerceIn(0f, 1f),
        (bb.top / h).coerceIn(0f, 1f),
        (bb.right / w).coerceIn(0f, 1f),
        (bb.bottom / h).coerceIn(0f, 1f),
    )

    override fun release() {
        synchronized(this) {
            try {
                faceDetector?.close()
                objectDetector?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "release failed", t)
            }
            faceDetector = null
            objectDetector = null
        }
    }

    companion object {
        const val FACE_MODEL = "face_detection_short_range.tflite"
        const val OBJECT_MODEL = "efficientdet_lite0.tflite"
        const val MAX_INPUT_SIDE = 384
        const val MAX_RESULTS = 8
        private const val TAG = "AFVision"
    }
}

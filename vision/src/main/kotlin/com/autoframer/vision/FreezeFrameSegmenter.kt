package com.autoframer.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ML Kit Subject Segmentation — freeze-frame only (never in the live loop;
 * it is too heavy). Used to refine the crop box around the dominant subject
 * before capture. Requires Google Play services on the device; if the module
 * is unavailable the call fails soft and the scorer falls back to detections.
 */
class FreezeFrameSegmenter(context: Context) {

    private val appContext = context.applicationContext

    private val segmenter by lazy {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        SubjectSegmentation.getClient(options)
    }

    /**
     * Returns foreground-subject boxes (normalized) or an empty list when
     * segmentation is unavailable / finds nothing.
     */
    suspend fun foregroundBoxes(bitmap: Bitmap): List<CropRect> = withContext(Dispatchers.Default) {
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val result = Tasks.await(segmenter.process(image))
            val mask = result.foregroundConfidenceMask ?: return@withContext emptyList()
            boxesFromConfidence(mask, bitmap.width, bitmap.height)
        } catch (t: Throwable) {
            Log.w(TAG, "segmentation unavailable; falling back to detections", t)
            emptyList()
        }
    }

    fun release() {
        runCatching { segmenter.close() }
    }

    /**
     * Coarse-scan the confidence mask (a FloatBuffer of w*h values in 0..1);
     * union confident cells into one bounding box. Downsamples by stride so
     * the freeze-frame scan stays cheap.
     */
    private fun boxesFromConfidence(mask: java.nio.FloatBuffer, w: Int, h: Int): List<CropRect> {
        mask.rewind()
        val stride = maxOf(1, minOf(w, h) / 96)
        var minX = Int.MAX_VALUE; var minY = Int.MAX_VALUE
        var maxX = -1; var maxY = -1
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val idx = y * w + x
                if (idx < mask.remaining() && mask.get(idx) > 0.5f) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += stride
            }
            y += stride
        }
        if (maxX < 0) return emptyList()
        return listOf(
            CropRect(
                minX / w.toFloat(), minY / h.toFloat(),
                (maxX + 1).toFloat() / w, (maxY + 1).toFloat() / h,
            ),
        )
    }

    companion object {
        private const val TAG = "AFSegmenter"
    }
}

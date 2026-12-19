package com.autoframer.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.autoframer.core.geometry.CropRect
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter

/**
 * On-device NIMA image-quality scoring (Neural Image Assessment), running
 * 100% locally through TensorFlow Lite — no network, no keys, no Play
 * Services. Two bundled fp16 MobileNet models from the LiteRT team
 * (Apache-2.0):
 *
 *  - aesthetic : "how good does this photo look" (AVA-trained), 1..10
 *  - technical : "how technically clean" (TID2013-trained), 1..10
 *
 * Contract: input [1,224,224,3] float32 NHWC in [-1,1] (v/127.5 - 1), output
 * [10] float32 distribution. Everything fails soft — a missing or broken
 * model yields null scores and the app continues on non-AI signals; init is
 * attempted exactly once per model (never retried in the per-frame path).
 */
class NimaAestheticScorer(context: Context) {

    private val appContext = context.applicationContext

    @Volatile private var aestheticInterpreter: Interpreter? = null
    @Volatile private var technicalInterpreter: Interpreter? = null
    @Volatile private var aestheticFailed = false
    @Volatile private var technicalFailed = false

    val isAestheticAvailable: Boolean get() = ensure(AESTHETIC_MODEL) != null
    val isTechnicalAvailable: Boolean get() = ensure(TECHNICAL_MODEL) != null

    /** Input tensor shape of the aesthetic model, e.g. [1, 224, 224, 3]. */
    fun aestheticInputShape(): IntArray? =
        runCatching { ensure(AESTHETIC_MODEL)?.getInputTensor(0)?.shape() }.getOrNull()

    private var inputBuffer: ByteBuffer? = null
    private var outputBuffer: ByteBuffer? = null

    private fun ensure(model: String): Interpreter? {
        val existing = if (model == AESTHETIC_MODEL) aestheticInterpreter else technicalInterpreter
        existing?.let { return it }
        val failed = if (model == AESTHETIC_MODEL) aestheticFailed else technicalFailed
        if (failed) return null
        synchronized(this) {
            val again = if (model == AESTHETIC_MODEL) aestheticInterpreter else technicalInterpreter
            again?.let { return it }
            return try {
                val options = Interpreter.Options().apply { setNumThreads(NUM_THREADS) }
                val buffer = loadModelBuffer(model)
                val itp = Interpreter(buffer, options)
                if (model == AESTHETIC_MODEL) aestheticInterpreter = itp else technicalInterpreter = itp
                itp
            } catch (t: Throwable) {
                Log.w(TAG, "NIMA model unavailable: $model", t)
                if (model == AESTHETIC_MODEL) aestheticFailed = true else technicalFailed = true
                null
            }
        }
    }

    /**
     * Score the whole bitmap or the given crop, normalized to 0..1 (the raw
     * model scale is 1..10). Null when the model is unavailable or inference
     * fails for any reason.
     */
    fun scoreAesthetic(bitmap: Bitmap, rect: CropRect? = null): Float? =
        score(ensure(AESTHETIC_MODEL), bitmap, rect)

    fun scoreTechnical(bitmap: Bitmap, rect: CropRect? = null): Float? =
        score(ensure(TECHNICAL_MODEL), bitmap, rect)

    private fun score(itp: Interpreter?, bitmap: Bitmap, rect: CropRect?): Float? {
        if (itp == null) return null
        return try {
            val dist = infer(itp, bitmap, rect) ?: return null
            NimaMath.normalized01(NimaMath.meanScore(dist))
        } catch (t: Throwable) {
            Log.w(TAG, "NIMA inference failed; continuing without a score", t)
            null
        }
    }

    /** Runs one inference; reusable preallocated float buffers, synchronized. */
    @Synchronized
    private fun infer(itp: Interpreter, bitmap: Bitmap, rect: CropRect?): FloatArray {
        val inBuf = inputBuffer ?: ByteBuffer
            .allocateDirect(INPUT * INPUT * 3 * 4)
            .order(ByteOrder.nativeOrder())
            .also { inputBuffer = it }
        val outBuf = outputBuffer ?: ByteBuffer
            .allocateDirect(NimaMath.BINS * 4)
            .order(ByteOrder.nativeOrder())
            .also { outputBuffer = it }
        inBuf.rewind()
        outBuf.rewind()

        var src: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            val base = if (rect != null) {
                val bw = bitmap.width
                val bh = bitmap.height
                val l = (rect.left * bw).toInt().coerceIn(0, bw - 1)
                val t = (rect.top * bh).toInt().coerceIn(0, bh - 1)
                val r = (rect.right * bw).toInt().coerceIn(l + 1, bw)
                val b = (rect.bottom * bh).toInt().coerceIn(t + 1, bh)
                Bitmap.createBitmap(bitmap, l, t, r - l, b - t).also { src = it }
            } else {
                bitmap
            }
            val s224 = if (base.width == INPUT && base.height == INPUT) {
                base
            } else {
                Bitmap.createScaledBitmap(base, INPUT, INPUT, true).also { scaled = it }
            }
            val px = IntArray(INPUT * INPUT)
            s224.getPixels(px, 0, INPUT, 0, 0, INPUT, INPUT)
            for (p in px) {
                val r = (p shr 16 and 0xFF)
                val g = (p shr 8 and 0xFF)
                val b = (p and 0xFF)
                // v/127.5 - 1  →  [-1, 1], NHWC float32
                inBuf.putFloat(r / 127.5f - 1f)
                inBuf.putFloat(g / 127.5f - 1f)
                inBuf.putFloat(b / 127.5f - 1f)
            }
            itp.run(inBuf, outBuf)
            outBuf.rewind()
            val dist = FloatArray(NimaMath.BINS)
            for (i in 0 until NimaMath.BINS) dist[i] = outBuf.float
            return dist
        } finally {
            src?.recycle()
            if (scaled != null && scaled !== src) scaled?.recycle()
        }
    }

    private fun loadModelBuffer(model: String): ByteBuffer =
        appContext.assets.openFd(model).use { fd ->
            java.io.FileInputStream(fd.fileDescriptor).channel
                .map(java.nio.channels.FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }

    fun close() {
        synchronized(this) {
            runCatching { aestheticInterpreter?.close() }
            runCatching { technicalInterpreter?.close() }
            aestheticInterpreter = null
            technicalInterpreter = null
        }
    }

    companion object {
        const val AESTHETIC_MODEL = "nima_aesthetic_fp16.tflite"
        const val TECHNICAL_MODEL = "nima_technical_fp16.tflite"
        const val INPUT = 224
        const val NUM_THREADS = 2
        private const val TAG = "AFNima"
    }
}

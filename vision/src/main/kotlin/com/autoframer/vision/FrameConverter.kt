package com.autoframer.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint

/**
 * Converts a raw RGBA_8888 ImageProxy buffer into an upright, downscaled
 * pooled bitmap. Buffer->bitmap is zero-configuration: RGBA_8888 maps 1:1 to
 * ARGB_8888 byte order on little-endian Android.
 *
 * All allocations flow through the [BitmapPool]; rotation/mirror use a reused
 * Matrix; no per-frame object churn beyond the pooled bitmaps.
 */
class FrameConverter(private val pool: BitmapPool, private val maxSide: Int = 384) {

    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * @param rgbaBuffer raw plane-0 buffer of the RGBA_8888 frame (position 0)
     * @param width/height buffer pixel size
     * @param rotationDegrees clockwise rotation to display upright
     * @param mirrored front-camera horizontal mirror (applied after rotation)
     */
    fun toUprightPooledBitmap(
        rgbaBuffer: java.nio.ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        mirrored: Boolean,
        timestampMs: Long,
    ): AnalysisFrame {
        rgbaBuffer.rewind()
        val raw = pool.acquire(width, height, Bitmap.Config.ARGB_8888)
        try {
            raw.copyPixelsFromBuffer(rgbaBuffer)

            // Upside-down target size: swap dims for 90/270.
            val swap = rotationDegrees == 90 || rotationDegrees == 270
            val uprightW = if (swap) height else width
            val uprightH = if (swap) width else height

            // Scale so the longest side <= maxSide (keeps inference cheap).
            val longest = maxOf(uprightW, uprightH)
            val scale = if (longest > maxSide) maxSide.toFloat() / longest else 1f
            val outW = (uprightW * scale).toInt().coerceAtLeast(1)
            val outH = (uprightH * scale).toInt().coerceAtLeast(1)

            val out = pool.acquire(outW, outH, Bitmap.Config.ARGB_8888)
            // Point order must be: rotate → translate → mirror (in upright
            // space) → scale. Android Matrix semantics: preX = new op applied
            // FIRST to points (M' = M * op), postX = applied LAST (M' = op * M)
            // — verified empirically on-device in FrameConverterDeviceTest.
            // The translate is essential: preRotate turns about the origin, so
            // a 90/180/270-rotated bitmap lands at negative coordinates and
            // would draw completely OFF the upright canvas (blank frames).
            matrix.reset()
            matrix.preRotate(rotationDegrees.toFloat())
            when (rotationDegrees) {
                90 -> matrix.postTranslate(uprightW.toFloat(), 0f)
                180 -> matrix.postTranslate(uprightW.toFloat(), uprightH.toFloat())
                270 -> matrix.postTranslate(0f, uprightH.toFloat())
            }
            if (mirrored) matrix.postScale(-1f, 1f, uprightW / 2f, 0f)
            matrix.postScale(scale, scale)
            val canvas = Canvas(out)
            canvas.drawBitmap(raw, matrix, paint)

            return AnalysisFrame(out, timestampMs)
        } finally {
            pool.release(raw)
        }
    }

    /** Release both pooled bitmaps of a frame (call after inference). */
    fun releaseFrame(frame: AnalysisFrame) = pool.release(frame.bitmap)
}

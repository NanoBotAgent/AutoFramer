package com.autoframer.camera

/**
 * Capture-quality policy, kept pure so it is JVM-testable and all the
 * "shoot like the stock camera" numbers live in exactly one place.
 *
 *  - JPEG re-encode quality for the graded export path is high (97): the
 *    difference against 90/92 is visible detail, especially after grading.
 *  - The resolution request uses a bound far above any real sensor with
 *    CLOSEST_HIGHER_THEN_LOWER fallback, which resolves to the largest
 *    supported JPEG size (the documented CameraX "highest available" idiom).
 *  - High-quality camera2 interop requests (EDGE_MODE / NOISE_REDUCTION_MODE /
 *    COLOR_CORRECTION_ABERRATION_MODE HIGH_QUALITY) are applied only when no
 *    vendor extension (HDR/Night) is active — vendor processing owns those
 *    knobs in extension mode.
 */
object CaptureQuality {

    /** JPEG encode quality for the graded MediaStore export. */
    const val JPEG_QUALITY = 97

    /** "Highest available" resolution request bound (no real sensor exceeds this). */
    const val RESOLUTION_BOUND_W = 10_000
    const val RESOLUTION_BOUND_H = 10_000

    fun shouldApplyHighQualityInterop(hdrActive: Boolean): Boolean = !hdrActive
}

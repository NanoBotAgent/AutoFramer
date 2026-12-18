package com.autoframer.core.geometry

/**
 * Normalized crop rectangle in [0,1]x[0,1] frame space. All auto-framing math
 * is expressed in this space so it is resolution- and orientation-independent.
 */
data class CropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(right >= left && bottom >= top) {
            "inverted rect: l=$left t=$top r=$right b=$bottom"
        }
    }

    companion object {
        const val EPS = 1e-4f
        val FULL = CropRect(0f, 0f, 1f, 1f)
        fun centerSpan(cx: Float, cy: Float, w: Float, h: Float) =
            CropRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = width * height
    val minSpan: Float get() = minOf(width, height)

    fun union(o: CropRect) = CropRect(
        minOf(left, o.left), minOf(top, o.top),
        maxOf(right, o.right), maxOf(bottom, o.bottom),
    )

    fun contains(o: CropRect): Boolean =
        o.left >= left - EPS && o.top >= top - EPS &&
            o.right <= right + EPS && o.bottom <= bottom + EPS

    /**
     * Grow each edge by [margin] fraction of the rect's own span, then clamp
     * edges into the unit square WITHOUT shifting (keeps the subject anchored
     * when it hugs a frame edge).
     */
    fun expandedBy(margin: Float): CropRect = CropRect(
        (left - width * margin).coerceIn(0f, 1f),
        (top - height * margin).coerceIn(0f, 1f),
        (right + width * margin).coerceIn(0f, 1f),
        (bottom + height * margin).coerceIn(0f, 1f),
    )

    /** Translate by (dx, dy) normalized, then keep inside the unit square. */
    fun shifted(dx: Float, dy: Float): CropRect =
        CropRect(left + dx, top + dy, right + dx, bottom + dy).shiftInsideUnit()

    /** Clamp into the unit square (validity guaranteed by construction). */
    fun clamped(): CropRect = shiftInsideUnit()

    /** Shift so the rect lies inside the unit square, preserving size. */
    fun shiftInsideUnit(): CropRect {
        val w = width.coerceAtMost(1f)
        val h = height.coerceAtMost(1f)
        var l = left
        var t = top
        if (l < 0f) l = 0f
        if (l + w > 1f) l = 1f - w
        if (t < 0f) t = 0f
        if (t + h > 1f) t = 1f - h
        return CropRect(l, t, l + w, t + h)
    }

    /**
     * Anti-collapse guard: no dimension may be smaller than [min] (as a fraction
     * of the frame), so auto-framing can never collapse a wide shot to a sliver.
     */
    fun withMinSpan(min: Float): CropRect {
        require(min in 0f..1f) { "min span must be in 0..1" }
        var l = left
        var t = top
        var r = right
        var b = bottom
        if (r - l < min) {
            val c = centerX
            l = c - min / 2f
            r = c + min / 2f
        }
        if (b - t < min) {
            val c = centerY
            t = c - min / 2f
            b = c + min / 2f
        }
        return CropRect(l, t, r, b).shiftInsideUnit()
    }

    /** Lock to [aspect] = width/height around the center, keeping inside unit. */
    fun withAspect(aspect: Float): CropRect {
        require(aspect > 0f) { "aspect must be positive" }
        val cur = width / height
        val rect = if (cur > aspect) {
            val w = height * aspect
            CropRect.centerSpan(centerX, centerY, w, height)
        } else {
            val h = width / aspect
            CropRect.centerSpan(centerX, centerY, width, h)
        }
        return rect.shiftInsideUnit()
    }

    /**
     * Aspect lock + min-span in one pass using GROWTH only: the rect is grown
     * (never shrunk) to satisfy the aspect and both dimensions >= [min].
     * Growing guarantees detector subjects are never cut by the aspect pass;
     * frame-edge clipping is the only way a subject can end up at the boundary.
     */
    fun withAspectAndMinSpan(aspect: Float, min: Float): CropRect {
        require(aspect > 0f) { "aspect must be positive" }
        require(min in 0f..1f) { "min span must be in 0..1" }
        // Grow the deficient dimension to reach the aspect first.
        val cur = width / height
        val aspectGrown = if (cur < aspect) {
            CropRect.centerSpan(centerX, centerY, height * aspect, height)
        } else {
            CropRect.centerSpan(centerX, centerY, width, width / aspect)
        }
        // Then enforce both dims >= min while keeping aspect (one pass converges).
        var h = maxOf(aspectGrown.height, min, aspectGrown.width / aspect)
        var w = maxOf(aspectGrown.width, min, h * aspect)
        h = maxOf(h, w / aspect)
        return CropRect.centerSpan(aspectGrown.centerX, aspectGrown.centerY, w, h).shiftInsideUnit()
    }

    /** Intersection, or null when disjoint. */
    fun intersect(o: CropRect): CropRect? {
        val l = maxOf(left, o.left)
        val t = maxOf(top, o.top)
        val r = minOf(right, o.right)
        val b = minOf(bottom, o.bottom)
        return if (r > l && b > t) CropRect(l, t, r, b) else null
    }

    fun iou(o: CropRect): Float {
        val inter = intersect(o)?.area ?: 0f
        val unionArea = area + o.area - inter
        return if (unionArea <= 0f) 0f else inter / unionArea
    }
}

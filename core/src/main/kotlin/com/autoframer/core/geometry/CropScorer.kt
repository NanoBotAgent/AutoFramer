package com.autoframer.core.geometry

/**
 * The auto-framing decision engine: turns detector output into the best crop
 * rect. Deterministic — identical inputs always produce identical output.
 *
 * Candidate set (small, fixed order, first-wins tie-break):
 *  1. subject-union + breathing margin, aspect-locked, min-span-clamped
 *  2. one face-anchored tighter crop per face (35% breathing room)
 * Scoring:
 *  containment (weighted) + rule-of-thirds alignment − face-tightness penalty
 *  − crop-edge-hug penalty + size preference.
 */
object CropScorer {

    const val MIN_SPAN = 0.35f
    const val EDGE_MARGIN = 0.10f
    const val FACE_MARGIN = 0.35f
    const val FACE_TIGHT_GAP = 0.02f
    const val CONFIDENCE_MIN = 0.30f

    enum class Kind(val weight: Float) { FACE(1.0f), PERSON(0.8f), SEGMENT(0.6f), OBJECT(0.5f) }

    data class SubjectBox(val rect: CropRect, val kind: Kind, val confidence: Float)

    data class ScoredCrop(val rect: CropRect, val score: Float, val subjectCount: Int, val facesTight: Int)

    /** Returns null when there is no confident subject (caller stays in SCANNING). */
    fun bestCrop(subjects: List<SubjectBox>, captureAspect: Float): ScoredCrop? =
        rankedCrops(subjects, captureAspect).firstOrNull()

    /**
     * All aspect-locked candidates (subject-union crop first, then one
     * face-anchored crop per face) scored and sorted best-first. Powers the
     * AI best-picture re-ranking: the caller can evaluate the top candidates
     * with richer signals before committing to one.
     */
    fun rankedCrops(subjects: List<SubjectBox>, captureAspect: Float): List<ScoredCrop> {
        val confident = subjects.filter { it.confidence >= CONFIDENCE_MIN && it.rect.area > 0f }
        if (confident.isEmpty()) return emptyList()

        val faces = confident.filter { it.kind == Kind.FACE }
        val union = confident.map { it.rect }.reduce { a, b -> a.union(b) }

        val candidates = ArrayList<CropRect>(1 + faces.size)
        candidates += union.expandedBy(EDGE_MARGIN).withAspectAndMinSpan(captureAspect, MIN_SPAN)
        for (face in faces) {
            candidates += face.rect.expandedBy(FACE_MARGIN)
                .withAspectAndMinSpan(captureAspect, MIN_SPAN)
        }

        return candidates.map { candidate ->
            val (score, tight) = score(candidate, confident)
            ScoredCrop(candidate, score.coerceIn(0f, 1f), confident.size, tight)
        }.sortedByDescending { it.score }
    }

    /** Returns (score, tightFaceCount) for one candidate. */
    internal fun score(candidate: CropRect, subjects: List<SubjectBox>): Pair<Float, Int> {
        val totalWeight = subjects.sumOf { it.kind.weight.toDouble() }.toFloat()
        val containedWeight = subjects
            .filter { candidate.contains(it.rect) }
            .sumOf { it.kind.weight.toDouble() }.toFloat()
        val containment = if (totalWeight <= 0f) 0f else containedWeight / totalWeight

        val thirds = thirdsAlignment(candidate.centerX, candidate.centerY)
        val sizeScore = ((candidate.minSpan - MIN_SPAN) / (0.75f - MIN_SPAN)).coerceIn(0f, 1f)

        var tight = 0
        for (s in subjects) {
            if (s.kind != Kind.FACE) continue
            val gap = minOf(
                s.rect.left - candidate.left,
                candidate.right - s.rect.right,
                s.rect.top - candidate.top,
                candidate.bottom - s.rect.bottom,
            )
            if (gap < FACE_TIGHT_GAP) tight++
        }

        // Edge-hug: fraction of the crop's sides touching the frame boundary.
        var touched = 0
        if (candidate.left <= 1e-3f) touched++
        if (candidate.top <= 1e-3f) touched++
        if (candidate.right >= 1f - 1e-3f) touched++
        if (candidate.bottom >= 1f - 1e-3f) touched++

        val score = 0.45f * containment + 0.35f * thirds + 0.15f * sizeScore -
            0.12f * tight - 0.20f * (touched / 4f)
        return score to tight
    }

    /** 1 when center sits exactly on a rule-of-thirds intersection. */
    fun thirdsAlignment(cx: Float, cy: Float): Float {
        val tx = if (kotlin.math.abs(cx - 1f / 3f) < kotlin.math.abs(cx - 2f / 3f)) 1f / 3f else 2f / 3f
        val ty = if (kotlin.math.abs(cy - 1f / 3f) < kotlin.math.abs(cy - 2f / 3f)) 1f / 3f else 2f / 3f
        val d = kotlin.math.hypot((cx - tx).toDouble(), (cy - ty).toDouble()).toFloat()
        return (1f - d * 2f).coerceIn(0f, 1f)
    }
}

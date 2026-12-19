package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * rankedCrops: the full candidate set behind the AI best-picture re-ranking —
 * ordering, completeness, and agreement with bestCrop.
 */
class CropScorerRankedTest {

    private fun subject(l: Float, t: Float, r: Float, b: Float, kind: CropScorer.Kind, conf: Float = 0.9f) =
        CropScorer.SubjectBox(CropRect(l, t, r, b), kind, conf)

    @Test
    fun emptySubjectsProduceEmptyRanking() {
        assertTrue(CropScorer.rankedCrops(emptyList(), 1.333f).isEmpty())
        assertTrue(CropScorer.rankedCrops(listOf(subject(0f, 0f, 0.5f, 0.5f, CropScorer.Kind.FACE, 0.1f)), 1.333f).isEmpty(),
            "low-confidence subjects are filtered before ranking")
    }

    @Test
    fun bestCropIsExactlyTheTopOfTheRanking() {
        val subjects = listOf(
            subject(0.1f, 0.1f, 0.4f, 0.5f, CropScorer.Kind.FACE),
            subject(0.55f, 0.3f, 0.9f, 0.8f, CropScorer.Kind.OBJECT),
        )
        val aspect = 1.333f
        val ranked = CropScorer.rankedCrops(subjects, aspect)
        val best = CropScorer.bestCrop(subjects, aspect)
        assertEquals(best, ranked.firstOrNull(), "bestCrop must delegate to the ranked head")
        assertTrue(ranked.zipWithNext().all { (a, b) -> a.score >= b.score },
            "ranking must be sorted best-first")
    }

    @Test
    fun twoFacesYieldUnionPlusPerFaceCandidates() {
        val faces = listOf(
            subject(0.05f, 0.1f, 0.3f, 0.5f, CropScorer.Kind.FACE),
            subject(0.6f, 0.15f, 0.9f, 0.55f, CropScorer.Kind.FACE),
        )
        val ranked = CropScorer.rankedCrops(faces, 1.333f)
        assertEquals(3, ranked.size, "union + one face-anchored crop per face")
        assertTrue(ranked.all { it.subjectCount == 2 })
        // Union candidate contains both faces; face candidates contain their own face.
        val union = ranked.first()
        assertTrue(union.rect.contains(faces[0].rect) && union.rect.contains(faces[1].rect))
        assertTrue(ranked.any { it.rect.contains(faces[0].rect) && !it.rect.contains(faces[1].rect) },
            "at least one candidate must isolate face #1")
        assertTrue(ranked.any { it.rect.contains(faces[1].rect) && !it.rect.contains(faces[0].rect) },
            "at least one candidate must isolate face #2")
    }

    @Test
    fun everyRankedCandidateRespectsAspectAndMinSpan() {
        // Compact subjects: the aspect lock is achievable without the
        // unit-square clamp overriding it (a frame-covering union cannot keep
        // an arbitrary aspect inside the frame — documented growth behavior).
        val subjects = listOf(
            subject(0.15f, 0.2f, 0.35f, 0.4f, CropScorer.Kind.PERSON),
            subject(0.55f, 0.45f, 0.75f, 0.65f, CropScorer.Kind.OBJECT),
        )
        val aspect = 1.5f
        for (c in CropScorer.rankedCrops(subjects, aspect)) {
            assertEquals(aspect, c.rect.width / c.rect.height, 2e-2f, "aspect lock must hold")
            assertTrue(c.rect.minSpan >= CropScorer.MIN_SPAN - 1e-3f, "min-span floor must hold")
            assertTrue(c.score in 0f..1f, "scores must be clamped to 0..1")
        }
    }

    @Test
    fun frameCoveringUnionIsClampedButNeverInvalid() {
        val subjects = listOf(
            subject(0.05f, 0.05f, 0.95f, 0.95f, CropScorer.Kind.SEGMENT),
        )
        for (c in CropScorer.rankedCrops(subjects, 1.5f)) {
            assertTrue(c.rect.left >= -1e-3f && c.rect.right <= 1f + 1e-3f)
            assertTrue(c.rect.top >= -1e-3f && c.rect.bottom <= 1f + 1e-3f)
            assertTrue(c.rect.area > 0f, "clamped candidate must stay a valid rect")
            assertTrue(c.rect.minSpan >= CropScorer.MIN_SPAN - 1e-3f)
        }
    }

    @Test
    fun rankingIsDeterministic() {
        val subjects = listOf(
            subject(0.1f, 0.1f, 0.4f, 0.5f, CropScorer.Kind.FACE),
            subject(0.55f, 0.3f, 0.9f, 0.8f, CropScorer.Kind.SEGMENT),
        )
        val a = CropScorer.rankedCrops(subjects, 1.333f)
        val b = CropScorer.rankedCrops(subjects, 1.333f)
        assertEquals(a, b)
    }
}

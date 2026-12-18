package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CropScorerTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f, msg: String = "") =
        assertTrue(kotlin.math.abs(a - b) <= eps, "expected $b got $a $msg")

    private fun face(l: Float, t: Float, r: Float, b: Float, conf: Float = 0.9f) =
        CropScorer.SubjectBox(CropRect(l, t, r, b), CropScorer.Kind.FACE, conf)

    private fun person(l: Float, t: Float, r: Float, b: Float, conf: Float = 0.8f) =
        CropScorer.SubjectBox(CropRect(l, t, r, b), CropScorer.Kind.PERSON, conf)

    @Test
    fun returnsNullWithoutConfidentSubjects() {
        assertNull(CropScorer.bestCrop(emptyList(), 9f / 16f))
        assertNull(CropScorer.bestCrop(listOf(face(0.4f, 0.4f, 0.6f, 0.6f, conf = 0.1f)), 9f / 16f))
    }

    @Test
    fun minSpanAntiCollapseEvenForTinySubject() {
        val scored = CropScorer.bestCrop(listOf(face(0.49f, 0.49f, 0.51f, 0.51f)), 9f / 16f)
        assertNotNull(scored)
        assertTrue(scored.rect.width >= 0.35f - 1e-3f, "w=${scored.rect.width}")
        assertTrue(scored.rect.height >= 0.35f - 1e-3f, "h=${scored.rect.height}")
    }

    @Test
    fun captureAspectIsLocked() {
        val scored = CropScorer.bestCrop(listOf(person(0.3f, 0.3f, 0.7f, 0.7f)), 9f / 16f)
        assertNotNull(scored)
        assertNear(scored.rect.width / scored.rect.height, 9f / 16f, 2e-2f)
    }

    @Test
    fun faceIsContainedWhenFeasible() {
        val f = face(0.05f, 0.05f, 0.25f, 0.25f)
        val scored = CropScorer.bestCrop(listOf(f), 9f / 16f)
        assertNotNull(scored)
        assertTrue(scored.rect.contains(f.rect), "crop $scored.rect must contain face ${f.rect}")
        assertEquals(0, scored.facesTight)
    }

    @Test
    fun cornerFaceGetsTighterFramingThanCenteredFace() {
        // A face hugging the frame corner is edge-tight; the scorer must prefer
        // a tighter face-anchored crop over the full-frame fallback, and a
        // comfortably centered face must score higher overall.
        val portrait = 9f / 16f
        val corner = CropScorer.bestCrop(listOf(face(0.85f, 0.85f, 1f, 1f)), portrait)!!
        val centered = CropScorer.bestCrop(listOf(face(0.3f, 0.3f, 0.7f, 0.7f)), portrait)!!
        assertTrue(corner.rect.width < 0.9f, "corner face should get a tight crop: ${corner.rect}")
        assertTrue(corner.rect.contains(CropRect(0.85f, 0.85f, 1f, 1f)))
        assertTrue(corner.score < centered.score, "corner ${corner.score} < centered ${centered.score}")
        assertEquals(1, corner.facesTight)
    }

    @Test
    fun thirdsBiasRewardsIntersectionAlignment() {
        val onThirds = face(0.30f, 0.30f, 0.36f, 0.38f) // center ≈ (0.33, 0.34) ~ 1/3
        val center = face(0.47f, 0.47f, 0.53f, 0.53f)   // dead center
        val s1 = CropScorer.bestCrop(listOf(onThirds), 1f)!!
        val s2 = CropScorer.bestCrop(listOf(center), 1f)!!
        assertTrue(s1.score > s2.score, "thirds-aligned ${s1.score} must beat centered ${s2.score}")
    }

    @Test
    fun deterministicAcrossRuns() {
        val subjects = listOf(
            person(0.2f, 0.25f, 0.65f, 0.9f),
            face(0.35f, 0.3f, 0.5f, 0.45f),
            CropScorer.SubjectBox(CropRect(0.1f, 0.1f, 0.3f, 0.4f), CropScorer.Kind.OBJECT, 0.4f),
        )
        val a = CropScorer.bestCrop(subjects, 9f / 16f)!!
        val b = CropScorer.bestCrop(subjects, 9f / 16f)!!
        assertEquals(a.rect, b.rect)
        assertEquals(a.score, b.score, 1e-6f)
        assertTrue(a.score in 0f..1f)
    }
}

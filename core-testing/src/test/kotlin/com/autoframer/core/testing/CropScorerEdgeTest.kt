package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.geometry.CropScorer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Decision-engine edge coverage beyond the curated CropScorerTest: confidence
 * filtering boundaries, kind weighting, multi-subject scenes, thirds alignment
 * exact values, and determinism on larger scenes.
 */
class CropScorerEdgeTest {

    private fun assertNear(a: Float, b: Float, eps: Float = 1e-3f, msg: String = "") =
        assertTrue(abs(a - b) <= eps, "expected $b got $a $msg")

    private fun box(
        l: Float, t: Float, r: Float, b: Float,
        kind: CropScorer.Kind = CropScorer.Kind.FACE,
        conf: Float = 0.9f,
    ) = CropScorer.SubjectBox(CropRect(l, t, r, b), kind, conf)

    @Test
    fun confidenceBoundaryIsInclusive() {
        // CONFIDENCE_MIN = 0.30 must be accepted (>= comparison).
        val at = CropScorer.bestCrop(listOf(box(0.4f, 0.4f, 0.6f, 0.6f, conf = 0.30f)), 9f / 16f)
        assertNotNull(at, "score exactly at CONFIDENCE_MIN must count")
        val below = CropScorer.bestCrop(listOf(box(0.4f, 0.4f, 0.6f, 0.6f, conf = 0.2999f)), 9f / 16f)
        assertNull(below, "just below CONFIDENCE_MIN must be filtered")
    }

    @Test
    fun zeroAreaSubjectsAreFiltered() {
        assertNull(CropScorer.bestCrop(listOf(box(0.5f, 0.5f, 0.5f, 0.5f)), 9f / 16f))
        // Zero-area subject must not contribute to the union either.
        val withJunk = listOf(
            box(0.5f, 0.5f, 0.5f, 0.5f),
            box(0.4f, 0.4f, 0.6f, 0.6f),
        )
        val scored = CropScorer.bestCrop(withJunk, 9f / 16f)!!
        assertTrue(scored.rect.contains(CropRect(0.4f, 0.4f, 0.6f, 0.6f)))
    }

    @Test
    fun mixedConfidenceUnionOnlyUsesConfidentSubjects() {
        // A huge low-confidence box must not expand the crop.
        val junk = box(0f, 0f, 1f, 1f, kind = CropScorer.Kind.OBJECT, conf = 0.1f)
        val face = box(0.42f, 0.42f, 0.58f, 0.58f)
        val scored = CropScorer.bestCrop(listOf(junk, face), 1f)!!
        assertTrue(scored.rect.width < 0.9f, "low-conf giant must be ignored: ${scored.rect}")
    }

    @Test
    fun twoWellSeparatedFacesAreBothContained() {
        val f1 = box(0.2f, 0.3f, 0.35f, 0.45f)
        val f2 = box(0.6f, 0.3f, 0.75f, 0.45f)
        val scored = CropScorer.bestCrop(listOf(f1, f2), 1f)!!
        assertTrue(scored.rect.contains(f1.rect), "must contain face 1: ${scored.rect}")
        assertTrue(scored.rect.contains(f2.rect), "must contain face 2: ${scored.rect}")
        assertEquals(2, scored.subjectCount)
        assertEquals(0, scored.facesTight)
    }

    @Test
    fun personAndObjectUnionCropContainsAll() {
        val person = box(0.35f, 0.2f, 0.65f, 0.9f, kind = CropScorer.Kind.PERSON)
        val obj = box(0.05f, 0.1f, 0.15f, 0.3f, kind = CropScorer.Kind.OBJECT)
        val scored = CropScorer.bestCrop(listOf(person, obj), 9f / 16f)!!
        assertTrue(scored.rect.contains(person.rect), "person contained: ${scored.rect}")
        assertTrue(scored.rect.contains(obj.rect), "object contained: ${scored.rect}")
    }

    @Test
    fun allKindsContributeWhenConfident() {
        val subjects = listOf(
            box(0.1f, 0.1f, 0.3f, 0.3f, kind = CropScorer.Kind.SEGMENT),
            box(0.6f, 0.6f, 0.9f, 0.9f, kind = CropScorer.Kind.OBJECT),
        )
        val scored = CropScorer.bestCrop(subjects, 1f)!!
        assertEquals(2, scored.subjectCount)
        assertTrue(scored.score in 0f..1f)
    }

    @Test
    fun thirdsAlignmentKnownAnswers() {
        assertNear(CropScorer.thirdsAlignment(1f / 3f, 1f / 3f), 1f, 1e-4f, "on intersection")
        // Dead center: tie broken toward 1/3, distance hypot(1/6, 1/6).
        assertNear(CropScorer.thirdsAlignment(0.5f, 0.5f), 1f - 0.4714045f, 1e-3f, "center")
        assertNear(CropScorer.thirdsAlignment(0f, 0f), 0.05719096f, 1e-3f, "corner")
        // Symmetric: the far corner sits equally close to the (2/3, 2/3) point.
        assertNear(CropScorer.thirdsAlignment(1f, 1f), 0.05719096f, 1e-3f, "far corner")
    }

    @Test
    fun thirdsAlignmentBoundedAcrossGrid() {
        var x = 0f
        while (x <= 1f) {
            var y = 0f
            while (y <= 1f) {
                val v = CropScorer.thirdsAlignment(x, y)
                assertTrue(v in 0f..1f, "($x,$y) -> $v")
                y += 0.05f
            }
            x += 0.05f
        }
    }

    @Test
    fun aspectLockedForLandscapeAndSquare() {
        val person = box(0.3f, 0.3f, 0.7f, 0.7f, kind = CropScorer.Kind.PERSON)
        val wide = CropScorer.bestCrop(listOf(person), 16f / 9f)!!
        assertNear(wide.rect.width / wide.rect.height, 16f / 9f, 2e-2f, "16:9")
        val square = CropScorer.bestCrop(listOf(person), 1f)!!
        assertNear(square.rect.width / square.rect.height, 1f, 2e-2f, "1:1")
    }

    @Test
    fun twoTinyAdjacentSubjectsStillRespectMinSpan() {
        val a = box(0.49f, 0.49f, 0.51f, 0.51f, kind = CropScorer.Kind.OBJECT)
        val b = box(0.52f, 0.49f, 0.54f, 0.51f, kind = CropScorer.Kind.OBJECT)
        val scored = CropScorer.bestCrop(listOf(a, b), 9f / 16f)!!
        assertTrue(scored.rect.width >= 0.35f - 1e-3f, "w=${scored.rect.width}")
        assertTrue(scored.rect.height >= 0.35f - 1e-3f, "h=${scored.rect.height}")
    }

    @Test
    fun faceCropContainsFaceWithBreathingRoom() {
        val face = box(0.3f, 0.3f, 0.5f, 0.5f)
        val scored = CropScorer.bestCrop(listOf(face), 9f / 16f)!!
        val gapL = face.rect.left - scored.rect.left
        val gapR = scored.rect.right - face.rect.right
        val gapT = face.rect.top - scored.rect.top
        val gapB = scored.rect.bottom - face.rect.bottom
        val minGap = minOf(gapL, gapR, gapT, gapB)
        assertTrue(minGap >= CropScorer.FACE_TIGHT_GAP, "roomy framing, min gap $minGap")
        assertEquals(0, scored.facesTight)
    }

    @Test
    fun largerSceneIsDeterministicAndBounded() {
        val scene = listOf(
            box(0.15f, 0.2f, 0.45f, 0.7f, kind = CropScorer.Kind.PERSON, conf = 0.75f),
            box(0.28f, 0.25f, 0.4f, 0.4f, kind = CropScorer.Kind.FACE, conf = 0.85f),
            box(0.6f, 0.3f, 0.85f, 0.75f, kind = CropScorer.Kind.OBJECT, conf = 0.55f),
            box(0.05f, 0.6f, 0.2f, 0.85f, kind = CropScorer.Kind.SEGMENT, conf = 0.35f),
            box(0.7f, 0.1f, 0.95f, 0.3f, kind = CropScorer.Kind.OBJECT, conf = 0.2f), // filtered
        )
        for (aspect in floatArrayOf(9f / 16f, 1f, 16f / 9f)) {
            val a = CropScorer.bestCrop(scene, aspect)!!
            val b = CropScorer.bestCrop(scene, aspect)!!
            assertEquals(a.rect, b.rect)
            assertEquals(a.score, b.score, 1e-6f)
            assertTrue(a.score in 0f..1f, "score ${a.score}")
            assertTrue(a.subjectCount == 4, "filtered low-conf subject: ${a.subjectCount}")
        }
    }

    @Test
    fun emptyAndDegenerateInputsReturnNull() {
        assertNull(CropScorer.bestCrop(emptyList(), 1f))
        assertNull(CropScorer.bestCrop(listOf(box(0f, 0f, 0f, 0f)), 1f))
    }
}

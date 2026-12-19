package com.autoframer.core.testing

import com.autoframer.core.geometry.CropRect
import com.autoframer.core.quality.BestPictureSelector
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * The best-picture selection logic: signal combination, AI-score imputation,
 * incumbent hysteresis, and deterministic tie-breaking.
 */
class BestPictureSelectorTest {

    private fun cand(
        l: Float, t: Float, r: Float, b: Float,
        comp: Float, sharp: Float, aes: Float? = null,
    ) = BestPictureSelector.Candidate(CropRect(l, t, r, b), comp, sharp, aes)

    @Test
    fun emptyListSelectsNothing() {
        assertNull(BestPictureSelector.select(emptyList()))
    }

    @Test
    fun noAestheticUsesCompositionAndSharpnessWeights() {
        val left = cand(0.0f, 0f, 0.5f, 1f, comp = 0.8f, sharp = 0.2f)
        val right = cand(0.5f, 0f, 1f, 1f, comp = 0.5f, sharp = 0.9f)
        val winner = BestPictureSelector.select(listOf(left, right))
        assertNotNull(winner)
        // left: 0.55*0.8 + 0.45*0.2 = 0.53 ; right: 0.55*0.5 + 0.45*0.9 = 0.68
        assertEquals(right.rect, winner.rect)
        assertEquals(0.68f, winner.score, 1e-3f)
    }

    @Test
    fun aestheticScoreFlipsTheWinner() {
        val left = cand(0.0f, 0f, 0.5f, 1f, comp = 0.8f, sharp = 0.5f, aes = 0.9f)
        val right = cand(0.5f, 0f, 1f, 1f, comp = 0.8f, sharp = 0.5f, aes = 0.1f)
        val winner = BestPictureSelector.select(listOf(left, right))
        assertNotNull(winner)
        assertEquals(left.rect, winner.rect, "higher NIMA score must win on equal other signals")
        assertEquals(0.9f, winner.aesthetic)
    }

    @Test
    fun missingAestheticIsImputedFromTheOthers() {
        // candidate without aesthetic inherits the mean (0.75+0.25)/2 = 0.5
        val withA = cand(0.0f, 0f, 0.5f, 1f, comp = 0.9f, sharp = 0.9f, aes = 0.75f)
        val withB = cand(0.5f, 0f, 1f, 1f, comp = 0.9f, sharp = 0.9f, aes = 0.25f)
        val noA = cand(0.1f, 0.1f, 0.6f, 1f, comp = 0.9f, sharp = 0.9f, aes = null)
        val winner = BestPictureSelector.select(listOf(withA, withB, noA))
        assertNotNull(winner)
        // withA/withB/noA: comp and sharp equal; aes 0.75 / 0.25 / 0.5 → withA wins
        assertEquals(withA.rect, winner.rect)
    }

    @Test
    fun allAestheticsNullFallsBackToNoAiWeights() {
        val left = cand(0.0f, 0f, 0.5f, 1f, comp = 0.8f, sharp = 0.2f)
        val right = cand(0.5f, 0f, 1f, 1f, comp = 0.5f, sharp = 0.9f)
        val winner = BestPictureSelector.select(listOf(left, right))
        assertNotNull(winner)
        assertEquals(right.rect, winner.rect, "null aesthetic everywhere must behave like no-AI mode")
    }

    @Test
    fun incumbentHysteresisHoldsOnNearTie() {
        val incumbent = CropRect(0f, 0f, 0.5f, 1f)
        val incumbentCand = cand(0f, 0f, 0.5f, 1f, comp = 0.60f, sharp = 0.5f)
        val challenger = cand(0.5f, 0f, 1f, 1f, comp = 0.62f, sharp = 0.5f)
        val winner = BestPictureSelector.select(listOf(challenger, incumbentCand), incumbent)
        assertNotNull(winner)
        assertEquals(
            incumbentCand.rect, winner.rect,
            "challenger (0.62) must not displace incumbent (0.60) without beating the switch margin",
        )
    }

    @Test
    fun clearChallengeDisplacesIncumbent() {
        val incumbent = CropRect(0f, 0f, 0.5f, 1f)
        val incumbentCand = cand(0f, 0f, 0.5f, 1f, comp = 0.30f, sharp = 0.3f)
        val challenger = cand(0.5f, 0f, 1f, 1f, comp = 0.9f, sharp = 0.9f)
        val winner = BestPictureSelector.select(listOf(incumbentCand, challenger), incumbent)
        assertNotNull(winner)
        assertEquals(challenger.rect, winner.rect)
    }

    @Test
    fun scoresAreClampedToUnitRange() {
        val extreme = cand(0f, 0f, 0.5f, 1f, comp = 1.7f, sharp = 1.7f, aes = 1.9f)
        val winner = BestPictureSelector.select(listOf(extreme))
        assertNotNull(winner)
        assertTrue(winner.score <= 1f, "clamped combined score must not exceed 1: ${winner.score}")
    }

    @Test
    fun exactTieBreaksToTheFirstCandidate() {
        val a = cand(0f, 0f, 0.4f, 0.5f, comp = 0.5f, sharp = 0.5f)
        val b = cand(0.5f, 0.3f, 0.9f, 0.8f, comp = 0.5f, sharp = 0.5f)
        val winner = BestPictureSelector.select(listOf(a, b))
        assertNotNull(winner)
        assertEquals(a.rect, winner.rect, "first-wins tie-break keeps the result stable")
    }

    @Test
    fun selectionIsDeterministic() {
        val list = listOf(
            cand(0.0f, 0f, 0.5f, 1f, comp = 0.8f, sharp = 0.2f, aes = 0.4f),
            cand(0.5f, 0f, 1f, 1f, comp = 0.5f, sharp = 0.9f, aes = 0.6f),
            cand(0.1f, 0.1f, 0.6f, 0.9f, comp = 0.6f, sharp = 0.6f, aes = null),
        )
        val r1 = BestPictureSelector.select(list, null)
        val r2 = BestPictureSelector.select(list, null)
        assertEquals(r1, r2)
    }

    @Test
    fun technicalScorePassesThroughFromTheWinner() {
        val winner = BestPictureSelector.Candidate(
            CropRect(0f, 0f, 0.5f, 1f), 0.6f, 0.5f, 0.8f, 0.42f,
        )
        val result = BestPictureSelector.select(listOf(winner))
        assertNotNull(result)
        assertEquals(0.42f, result.technical)
        assertEquals(0.8f, result.aesthetic)
    }
}

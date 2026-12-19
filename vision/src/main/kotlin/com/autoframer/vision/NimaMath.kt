package com.autoframer.vision

/**
 * Pure math for NIMA-style 10-bin score distributions (Neural Image
 * Assessment). The LiteRT models output a probability distribution over the
 * 1..10 quality bins; the scalar score is the distribution mean.
 */
object NimaMath {

    const val BINS = 10

    /**
     * Mean of the 1..10 distribution: sum of (i+1) * p(i). Short arrays are
     * rejected so a malformed tensor can never silently produce a wrong score.
     */
    fun meanScore(dist: FloatArray): Float {
        require(dist.size >= BINS) { "NIMA distribution must have $BINS bins, got ${dist.size}" }
        var sum = 0f
        for (i in 0 until BINS) {
            sum += (i + 1) * dist[i]
        }
        return sum
    }

    /** Map the 1..10 mean into 0..1 (used by the selection weights). */
    fun normalized01(mean: Float): Float = ((mean - 1f) / 9f).coerceIn(0f, 1f)
}

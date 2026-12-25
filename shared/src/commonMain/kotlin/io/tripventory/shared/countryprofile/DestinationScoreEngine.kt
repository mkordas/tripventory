package io.tripventory.shared.countryprofile

import kotlin.math.abs
import kotlin.math.round

/**
 * Versioned deterministic Destination Score v1.0 engine.
 * Formula: 0.45 * Signature + 0.30 * BestDay + 0.15 * Depth + 0.10 * Diversity.
 * Special single-icon floor: when S >= 9.5 and B >= 9.0, final >= S - 1.0.
 * Unrounded values drive ranking and counts; display rounding happens only at presentation time.
 */
object DestinationScoreEngine {
    const val VERSION = "v1.0"

    const val WEIGHT_SIGNATURE = 0.45
    const val WEIGHT_BEST_DAY = 0.30
    const val WEIGHT_DEPTH = 0.15
    const val WEIGHT_DIVERSITY = 0.10

    private val DEPTH_KNOTS = listOf(
        0.0 to 0.0,
        1.0 to 2.0,
        2.0 to 4.0,
        3.0 to 5.5,
        5.0 to 7.0,
        10.0 to 8.5,
        20.0 to 9.5,
        40.0 to 10.0,
    )

    data class ScoreInput(
        val signature: Double?,
        val bestDay: Double?,
        val depth: Double?,
        val diversity: Double?,
    )

    data class ScoreResult(
        val rawTotal: Double?,
        val total: Double?,
        val singleIconFloorApplied: Boolean,
        val state: FactState,
    )

    /** Computes the Destination Score v1.0 from the four 0..10 components. */
    fun compute(input: ScoreInput): ScoreResult {
        val s = input.signature
        val b = input.bestDay
        val d = input.depth
        val v = input.diversity
        if (s == null || b == null || d == null || v == null) {
            return ScoreResult(rawTotal = null, total = null, singleIconFloorApplied = false, state = FactState.UNKNOWN)
        }
        val sc = s.coerceIn(0.0, 10.0)
        val bc = b.coerceIn(0.0, 10.0)
        val dc = d.coerceIn(0.0, 10.0)
        val vc = v.coerceIn(0.0, 10.0)

        val raw = WEIGHT_SIGNATURE * sc + WEIGHT_BEST_DAY * bc + WEIGHT_DEPTH * dc + WEIGHT_DIVERSITY * vc
        val eligibleForFloor = sc >= 9.5 && bc >= 9.0
        val floorValue = (sc - 1.0).coerceAtLeast(0.0)
        val finalScore = if (eligibleForFloor && raw < floorValue) floorValue else raw
        val floorApplied = eligibleForFloor && raw < floorValue

        return ScoreResult(
            rawTotal = raw.coerceIn(0.0, 10.0),
            total = finalScore.coerceIn(0.0, 10.0),
            singleIconFloorApplied = floorApplied,
            state = FactState.VERIFIED,
        )
    }

    /**
     * Smooth piecewise-linear Depth curve interpolating:
     * 0->0, 1->2, 2->4, 3->5.5, 5->7, 10->8.5, 20->9.5, 40->10.
     */
    fun depthFromEffectiveCount(effectiveCount: Double): Double {
        if (effectiveCount <= 0.0) return 0.0
        if (effectiveCount >= 40.0) return 10.0
        for (i in 0 until DEPTH_KNOTS.lastIndex) {
            val (x0, y0) = DEPTH_KNOTS[i]
            val (x1, y1) = DEPTH_KNOTS[i + 1]
            if (effectiveCount in x0..x1) {
                val t = (effectiveCount - x0) / (x1 - x0)
                return y0 + t * (y1 - y0)
            }
        }
        return 10.0
    }

    /** Computes quality-weighted effective experience count from independent cluster ratings. */
    fun effectiveCount(ratings: Iterable<Double>): Double =
        ratings.sumOf { rating ->
            when {
                rating >= 9.5 -> 1.2
                rating >= 9.0 -> 1.0
                rating >= 8.5 -> 0.55
                rating >= 8.0 -> 0.25
                rating >= 7.0 -> 0.1
                else -> 0.0
            }
        }

    /**
     * Computes quality-weighted Diversity (0..10) across independent categories.
     * Capped per category so duplicate records in one category cannot inflate diversity.
     */
    fun diversityFromCategories(bestRatingByCategory: Map<String, Double>): Double {
        if (bestRatingByCategory.isEmpty()) return 0.0
        val credit = bestRatingByCategory.values.sumOf { r ->
            when {
                r >= 9.0 -> 1.4
                r >= 8.5 -> 1.15
                r >= 8.0 -> 0.85
                r >= 7.0 -> 0.5
                r >= 6.0 -> 0.25
                else -> 0.0
            }
        }
        // Saturate smoothly around 7 strong distinct categories -> ~10.0
        return (credit / 7.0 * 10.0).coerceIn(0.0, 10.0)
    }

    /**
     * Baseline Best Day score starting with the strongest experience and adding bounded
     * diminishing credit from complementary experiences out of remaining headroom.
     */
    fun bestDayScore(baseRegionRatings: List<Double>): Double? {
        val sorted = baseRegionRatings.filter { it.isFinite() }.sortedDescending()
        val best = sorted.firstOrNull() ?: return null
        var score = best.coerceIn(0.0, 10.0)
        val complements = sorted.drop(1).take(3)
        for ((idx, r) in complements.withIndex()) {
            val weight = when (idx) {
                0 -> 0.22
                1 -> 0.10
                else -> 0.05
            }
            val normalizedQuality = ((r - 6.0) / 4.0).coerceIn(0.0, 1.0)
            score += (10.0 - score) * weight * normalizedQuality
        }
        return score.coerceIn(0.0, 10.0)
    }

    /** Computes inclusive threshold counts using unrounded canonical ratings (never counting null as low). */
    fun thresholdCounts(ratings: List<Double?>): Triple<Int, Int, Int> {
        var c95 = 0
        var c90 = 0
        var c85 = 0
        for (r in ratings) {
            if (r == null || !r.isFinite()) continue
            if (r >= 9.5) c95++
            if (r >= 9.0) c90++
            if (r >= 8.5) c85++
        }
        return Triple(c95, c90, c85)
    }

    /** Rounds a score strictly for UI display (one decimal place). */
    fun formatDisplay(score: Double?): String {
        if (score == null || !score.isFinite()) return "—"
        val rounded = round(score * 10.0) / 10.0
        val whole = rounded.toInt()
        val frac = abs(round((rounded - whole) * 10.0).toInt())
        return "$whole.$frac"
    }
}

package io.tripventory.shared.api

import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.normalizeCatalogueLocale
import kotlinx.serialization.Serializable

/** Editorial methodology v0.3 / v0.4. Hundredths per criterion; weighted numerator is in ten-thousandths. */
enum class SightScoreDimension(val weight: Int) {
    WOW(30), UNIQUENESS(25), SIGNIFICANCE(20), ATMOSPHERE(15), EXPERIENCE(10)
}

@Serializable
enum class SightScoreStatus { PILOT, REVIEWED }

object SightScoreMethodology {
    // Older snapshots omitted the default value. Keep that wire format stable.
    const val LEGACY = "0.3"
    const val DEFAULT = "0.4"
    val SUPPORTED: Set<String> = setOf(LEGACY, DEFAULT)
}

@Serializable
data class SightScore(
    val wow: Int,
    val uniqueness: Int,
    val significance: Int,
    val atmosphere: Int,
    val experience: Int,
    val rationale: String,
    val source: String,
    val status: SightScoreStatus = SightScoreStatus.PILOT,
    val methodology: String = SightScoreMethodology.LEGACY,
    val publicExplanations: Map<String, AttributedCatalogueText> = emptyMap(),
) {
    init {
        require(methodology in SightScoreMethodology.SUPPORTED)
        require(SightScoreDimension.entries.all { criterion(it) in 0..1000 })
        require(rationale.isNotBlank() && source.isNotBlank())
    }

    fun explanationFor(locale: String): AttributedCatalogueText? {
        // Private pilot files already contain their own explanation. Never expose a reviewed research note.
        if (status == SightScoreStatus.PILOT) return AttributedCatalogueText(rationale, "en")
        val english = publicExplanations["en"]?.takeIf { it.text.isNotBlank() } ?: return null
        return publicExplanations[normalizeCatalogueLocale(locale)]?.takeIf { it.text.isNotBlank() } ?: english
    }

    fun criterion(dimension: SightScoreDimension): Int = when (dimension) {
        SightScoreDimension.WOW -> wow
        SightScoreDimension.UNIQUENESS -> uniqueness
        SightScoreDimension.SIGNIFICANCE -> significance
        SightScoreDimension.ATMOSPHERE -> atmosphere
        SightScoreDimension.EXPERIENCE -> experience
    }

    val totalTenThousandths: Int
        get() = SightScoreDimension.entries.sumOf { criterion(it) * it.weight }

    /** Exact comparison value, even when two scores display the same hundredth. */
    fun orderedValue(dimension: SightScoreDimension?): Int =
        dimension?.let { criterion(it) * 100 } ?: totalTenThousandths

    /** Half-up to one decimal for UI only. Never sort or filter on this value. */
    fun displayedTenths(dimension: SightScoreDimension? = null): Int =
        (orderedValue(dimension) + 500) / 1000

    /** Weighted sum of intrinsic dimensions (`wow` 30 + `uniqueness` 25 + `significance` 20), range `0..75_000`. */
    val intrinsicNumerator: Int
        get() = 30 * wow + 25 * uniqueness + 20 * significance

    /** Weighted sum of realistic-visit dimensions (`atmosphere` 15 + `experience` 10), range `0..25_000`. */
    val realisticNumerator: Int
        get() = 15 * atmosphere + 10 * experience

    /** Normalized intrinsic appeal on the `0..100_000` ten-thousandths scale (half-up). */
    val intrinsicTenThousandths: Int
        get() = (intrinsicNumerator * 4 + 1) / 3

    /** Normalized realistic visit quality on the `0..100_000` ten-thousandths scale. */
    val realisticTenThousandths: Int
        get() = realisticNumerator * 4

    /** Half-up one-decimal display value (`0..100`) for intrinsic appeal (UI only). */
    val displayedIntrinsicTenths: Int
        get() = (2 * intrinsicNumerator + 750) / 1500

    /** Half-up one-decimal display value (`0..100`) for realistic visit quality (UI only). */
    val displayedRealisticTenths: Int
        get() = (realisticTenThousandths + 500) / 1000

    /** Drop from intrinsic appeal to realistic visit quality in ten-thousandths (positive means friction lowers reality). */
    val realityGapTenThousandths: Int
        get() = intrinsicTenThousandths - realisticTenThousandths

    /** True when on-site reality trails intrinsic appeal by at least 1.2 points (`12_000` ten-thousandths). */
    val hasMaterialRealityGap: Boolean
        get() = realityGapTenThousandths >= 12_000

    fun personalTotalTenThousandths(weights: List<Int>): Int {
        require(weights.size == SightScoreDimension.entries.size && weights.all { it in 0..100 } && weights.sum() == 100)
        return SightScoreDimension.entries.zip(weights).sumOf { (dimension, weight) -> criterion(dimension) * weight }
    }
}

/** Only explicitly reviewed, unique canonical identities may feed a personal profile. */
@ConsistentCopyVisibility
data class TravelScoreProfile private constructor(val count: Int, private val criterionSums: List<Long>) {
    val averageHundredths: List<Int>
        get() = criterionSums.map { if (count == 0) 0 else ((it + count / 2L) / count).toInt() }

    val strongest: SightScoreDimension?
        get() {
            if (count == 0) return null
            val top = criterionSums.maxOrNull() ?: return null
            return SightScoreDimension.entries.singleOrNull { criterionSums[it.ordinal] == top }
        }

    fun displayedTenths(dimension: SightScoreDimension): Int =
        if (count == 0) 0 else ((criterionSums[dimension.ordinal] + count * 5L) / (count * 10L)).toInt()

    companion object {
        fun from(scores: Map<String, SightScore>): TravelScoreProfile {
            val reviewed = scores.values.filter { it.status == SightScoreStatus.REVIEWED }
            val totals = SightScoreDimension.entries.map { dimension -> reviewed.sumOf { it.criterion(dimension).toLong() } }
            return TravelScoreProfile(reviewed.size, totals)
        }
    }
}

/** Current reviewed attraction score. The ordinal is public only when it belongs to the official editorial ranking. */
@Serializable
data class PublishedSightScore(
    val score: SightScore,
    /** Competition rank: exact ties share rank. */
    val rank: Int,
    /** Stable order within ties; the official subject ID is the final deterministic key. */
    val ordinal: Int,
    val rankedCount: Int,
    val reviewedOn: String,
    val officialRank: Boolean = true,
) {
    init {
        require(reviewedOn.isNotBlank())
        require(score.status == SightScoreStatus.REVIEWED)
        require(rankedCount > 0 && rank in 1..ordinal && ordinal <= rankedCount)
    }
}

/** Top-N rankings never invent missing places. Exact boundary ties are explicit. */
data class RankedSight(val id: String, val score: SightScore, val rank: Int, val ordinal: Int)

object SightRanking {
    val supportedSizes: List<Int> = listOf(10, 100, 500, 1000, 5000)

    fun reviewed(scores: Map<String, SightScore>): List<RankedSight> {
        val sorted = scores.entries.filter { it.value.status == SightScoreStatus.REVIEWED }
            .sortedWith(compareByDescending<Map.Entry<String, SightScore>> { it.value.totalTenThousandths }.thenBy { it.key })
        var rank = 0
        var previous: Int? = null
        return sorted.mapIndexed { index, (id, score) ->
            if (previous != score.totalTenThousandths) rank = index + 1
            previous = score.totalTenThousandths
            RankedSight(id, score, rank, index + 1)
        }
    }

    /** Null when the requested ranking prefix is incomplete; ties at boundary remain shared ranks. */
    fun prefix(ranking: List<RankedSight>, count: Int): List<RankedSight>? {
        require(count in supportedSizes)
        return ranking.take(count).takeIf { it.size == count }
    }
}

/** Relative user importance, normalized to integer percentages by largest remainder, ties by dimension order. */
object PersonalSightWeights {
    val defaults: List<Int> get() = SightScoreDimension.entries.map { it.weight }

    fun normalize(importance: List<Int>): List<Int> {
        require(importance.size == SightScoreDimension.entries.size && importance.all { it in 0..100 })
        val sum = importance.sum()
        if (sum == 0) return defaults
        val base = importance.map { 100 * it / sum }.toMutableList()
        val remaining = 100 - base.sum()
        val order = importance.indices.sortedWith(compareByDescending<Int> { (100 * importance[it]) % sum }.thenBy { it })
        order.take(remaining).forEach { base[it]++ }
        return base
    }
}

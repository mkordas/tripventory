package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Editorial methodology v0.3. Hundredths per criterion; weighted numerator is in ten-thousandths. */
enum class SightScoreDimension(val weight: Int) {
    WOW(30), UNIQUENESS(25), SIGNIFICANCE(20), ATMOSPHERE(15), EXPERIENCE(10)
}

@Serializable
enum class SightScoreStatus { PILOT, REVIEWED }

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
    val methodology: String = "0.3",
) {
    init {
        require(methodology == "0.3")
        require(SightScoreDimension.entries.all { criterion(it) in 0..1000 })
        require(rationale.isNotBlank() && source.isNotBlank())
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

    fun personalTotalTenThousandths(weights: List<Int>): Int {
        require(weights.size == SightScoreDimension.entries.size && weights.all { it in 0..100 } && weights.sum() == 100)
        return SightScoreDimension.entries.zip(weights).sumOf { (dimension, weight) -> criterion(dimension) * weight }
    }
}

/** Only explicitly reviewed, unique canonical identities may feed a personal profile. */
data class TravelScoreProfile(val count: Int, val averageHundredths: List<Int>) {
    val strongest: SightScoreDimension?
        get() = if (count == 0) null else SightScoreDimension.entries.maxByOrNull { averageHundredths[it.ordinal] }

    companion object {
        fun from(scores: Map<String, SightScore>): TravelScoreProfile {
            val reviewed = scores.values.filter { it.status == SightScoreStatus.REVIEWED }
            return TravelScoreProfile(
                reviewed.size,
                SightScoreDimension.entries.map { dimension ->
                    if (reviewed.isEmpty()) 0 else
                        ((reviewed.sumOf { it.criterion(dimension).toLong() } + reviewed.size / 2) / reviewed.size).toInt()
                },
            )
        }
    }
}

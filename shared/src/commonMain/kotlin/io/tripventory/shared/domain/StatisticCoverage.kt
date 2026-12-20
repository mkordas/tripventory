package io.tripventory.shared.domain

import kotlinx.serialization.Serializable

@Serializable
enum class StatisticCoverageState {
    COMPLETE,
    PARTIAL,
    UNKNOWN
}

@Serializable
data class StatisticCoverage(
    val knownInputs: Int,
    val missingInputs: Int
) {
    init {
        require(knownInputs >= 0) { "Known inputs must not be negative" }
        require(missingInputs >= 0) { "Missing inputs must not be negative" }
    }

    val state: StatisticCoverageState
        get() = when {
            missingInputs == 0 -> StatisticCoverageState.COMPLETE
            knownInputs == 0 -> StatisticCoverageState.UNKNOWN
            else -> StatisticCoverageState.PARTIAL
        }

    companion object {
        val COMPLETE: StatisticCoverage = StatisticCoverage(knownInputs = 0, missingInputs = 0)

        fun fromInputs(knownInputs: Int, missingInputs: Int): StatisticCoverage =
            StatisticCoverage(knownInputs, missingInputs)
    }
}

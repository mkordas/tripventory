package io.tripventory.shared.domain

import kotlinx.serialization.Serializable

@Serializable
enum class StatisticsCoverageState {
    COMPLETE,
    PARTIAL,
    UNKNOWN
}

@Serializable
data class StatisticsCoverage(
    val knownInputs: Int,
    val missingInputs: Int
) {
    init {
        require(knownInputs >= 0) { "Known inputs must not be negative" }
        require(missingInputs >= 0) { "Missing inputs must not be negative" }
    }

    val state: StatisticsCoverageState
        get() = when {
            missingInputs == 0 -> StatisticsCoverageState.COMPLETE
            knownInputs == 0 -> StatisticsCoverageState.UNKNOWN
            else -> StatisticsCoverageState.PARTIAL
        }

    companion object {
        val COMPLETE: StatisticsCoverage = StatisticsCoverage(knownInputs = 0, missingInputs = 0)

        fun fromInputs(knownInputs: Int, missingInputs: Int): StatisticsCoverage =
            StatisticsCoverage(knownInputs, missingInputs)
    }
}

package io.tripventory.shared.domain

import io.tripventory.shared.api.FlightStatisticsDto

/**
 * Distinct presentation states for flight statistics so API failures are never rendered as zero
 * and partial coordinate coverage stays visibly separate from complete totals.
 */
enum class FlightStatisticsDisplayState {
    LOADING,
    EMPTY,
    READY,
    PARTIAL,
    ERROR_NO_CACHE,
    READY_WITH_REFRESH_ERROR,
    PARTIAL_WITH_REFRESH_ERROR
}

data class FlightStatisticsUiState(
    val loading: Boolean = false,
    val statistics: FlightStatisticsDto? = null,
    val errorMessage: String? = null
) {
    val displayState: FlightStatisticsDisplayState
        get() {
            val stats = statistics
            if (stats == null) {
                return when {
                    loading -> FlightStatisticsDisplayState.LOADING
                    errorMessage != null -> FlightStatisticsDisplayState.ERROR_NO_CACHE
                    else -> FlightStatisticsDisplayState.LOADING
                }
            }
            val totalFlights = stats.allTime.completedFlightCount +
                stats.allTime.plannedFlightCount +
                stats.allTime.unconfirmedFlightCount +
                stats.allTime.cancelledFlightCount
            if (totalFlights == 0) {
                return if (errorMessage != null) {
                    FlightStatisticsDisplayState.READY_WITH_REFRESH_ERROR
                } else {
                    FlightStatisticsDisplayState.EMPTY
                }
            }
            val isPartial = stats.allTime.partialFlownDistance ||
                stats.currentYear.partialFlownDistance ||
                stats.allTime.plannedSegmentsMissingCoordinates > 0 ||
                stats.allTime.unconfirmedSegmentsMissingCoordinates > 0
            return when {
                isPartial && errorMessage != null -> FlightStatisticsDisplayState.PARTIAL_WITH_REFRESH_ERROR
                isPartial -> FlightStatisticsDisplayState.PARTIAL
                errorMessage != null -> FlightStatisticsDisplayState.READY_WITH_REFRESH_ERROR
                else -> FlightStatisticsDisplayState.READY
            }
        }
}

sealed interface FlightStatisticsEvent {
    data object LoadStarted : FlightStatisticsEvent
    data class LoadSucceeded(val statistics: FlightStatisticsDto) : FlightStatisticsEvent
    data class LoadFailed(val message: String) : FlightStatisticsEvent
    data object AccountReset : FlightStatisticsEvent
}

object FlightStatisticsReducer {
    fun reduce(state: FlightStatisticsUiState, event: FlightStatisticsEvent): FlightStatisticsUiState = when (event) {
        FlightStatisticsEvent.LoadStarted -> state.copy(loading = true, errorMessage = null)
        is FlightStatisticsEvent.LoadSucceeded -> FlightStatisticsUiState(
            loading = false,
            statistics = event.statistics,
            errorMessage = null
        )
        // Preserve previously loaded statistics on transient refresh failures; never convert an error to 0 km.
        is FlightStatisticsEvent.LoadFailed -> state.copy(
            loading = false,
            errorMessage = event.message
        )
        FlightStatisticsEvent.AccountReset -> FlightStatisticsUiState(loading = true)
    }
}

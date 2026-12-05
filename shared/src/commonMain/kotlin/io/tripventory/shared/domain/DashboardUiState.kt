package io.tripventory.shared.domain

import io.tripventory.shared.api.DashboardSummaryDto

/**
 * Distinct presentation states for the travel-first dashboard (TV-035).
 *
 * Guarantees that:
 * - Loading is distinct from a genuinely empty travel history.
 * - API failure with no cached data is rendered as an actionable error, never as 0.
 * - Transient refresh failure preserves the last loaded summary alongside a non-destructive notice.
 * - Partial air-distance statistics (missing airport coordinates) remain visibly flagged.
 */
enum class DashboardDisplayState {
    LOADING,
    EMPTY,
    READY,
    PARTIAL,
    ERROR_NO_CACHE,
    READY_WITH_REFRESH_ERROR,
    PARTIAL_WITH_REFRESH_ERROR
}

data class DashboardUiState(
    val loading: Boolean = false,
    val summary: DashboardSummaryDto? = null,
    val errorMessage: String? = null
) {
    val displayState: DashboardDisplayState
        get() {
            val current = summary
            if (current == null) {
                return when {
                    loading -> DashboardDisplayState.LOADING
                    errorMessage != null -> DashboardDisplayState.ERROR_NO_CACHE
                    else -> DashboardDisplayState.LOADING
                }
            }
            if (current.isGenuinelyEmpty) {
                return if (errorMessage != null) {
                    DashboardDisplayState.READY_WITH_REFRESH_ERROR
                } else {
                    DashboardDisplayState.EMPTY
                }
            }
            val isPartial = current.partialAirDistance ||
                current.flightsMissingDistanceThisYear > 0 ||
                current.flightsMissingDistance > 0
            return when {
                isPartial && errorMessage != null -> DashboardDisplayState.PARTIAL_WITH_REFRESH_ERROR
                isPartial -> DashboardDisplayState.PARTIAL
                errorMessage != null -> DashboardDisplayState.READY_WITH_REFRESH_ERROR
                else -> DashboardDisplayState.READY
            }
        }
}

sealed interface DashboardEvent {
    data object LoadStarted : DashboardEvent
    data class LoadSucceeded(val summary: DashboardSummaryDto) : DashboardEvent
    data class LoadFailed(val message: String) : DashboardEvent
    data object AccountReset : DashboardEvent
}

object DashboardReducer {
    fun reduce(state: DashboardUiState, event: DashboardEvent): DashboardUiState = when (event) {
        DashboardEvent.LoadStarted -> state.copy(loading = true, errorMessage = null)
        is DashboardEvent.LoadSucceeded -> DashboardUiState(
            loading = false,
            summary = event.summary,
            errorMessage = null
        )
        // Preserve previously loaded dashboard data on transient failures; never convert an error to 0.
        is DashboardEvent.LoadFailed -> state.copy(
            loading = false,
            errorMessage = event.message
        )
        DashboardEvent.AccountReset -> DashboardUiState(loading = true)
    }
}

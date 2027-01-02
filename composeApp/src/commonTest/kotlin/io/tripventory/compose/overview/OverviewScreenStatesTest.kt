package io.tripventory.compose.overview

import io.tripventory.compose.dashboardOverviewPanelVisible
import io.tripventory.compose.overviewDashboardItemVisible
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/** Overview fixtures for the shared screen states (TV-400): loading, error, loaded zero and content. */
class OverviewScreenStatesTest {

    private fun emptySummary() = DashboardSummaryDto(
        referenceYear = 2026,
        timeZoneId = "UTC",
        totalFlights = 0,
        completedFlights = 0,
        plannedFlights = 0,
        unconfirmedFlights = 0,
        cancelledFlights = 0,
        airDistanceThisYearKm = 0.0,
        airDistanceAllTimeKm = 0.0,
        flightsMissingDistanceThisYear = 0,
        flightsMissingDistance = 0,
        partialAirDistance = false,
        visitedPlaces = 0,
        visitedCountries = 0,
        totalRoadTrips = 0,
        completedRoadTrips = 0,
        activeRecordings = 0,
        gpsRecordedRoadDistanceKm = 0.0
    )

    @Test
    fun loadingWithoutSummaryIsLoadingNotZero() {
        val state = DashboardUiState(loading = true)
        assertEquals(DashboardDisplayState.LOADING, state.displayState)
        assertEquals(ScreenStateKind.LOADING, resolveScreenState(count = null, loading = true))
        assertNotEquals(ScreenStateKind.EMPTY, resolveScreenState(count = 0, loading = true))
    }

    @Test
    fun failureWithoutCacheIsErrorNotZero() {
        val state = DashboardUiState(errorMessage = "Could not load")
        assertEquals(DashboardDisplayState.ERROR_NO_CACHE, state.displayState)
        assertEquals(
            ScreenStateKind.ERROR,
            resolveScreenState(count = null, error = UserFacingError(state.errorMessage!!))
        )
    }

    @Test
    fun loadedGenuinelyEmptyOverviewIsEmptyState() {
        val state = DashboardUiState(summary = emptySummary())
        assertEquals(DashboardDisplayState.EMPTY, state.displayState)
        assertEquals(ScreenStateKind.EMPTY, resolveScreenState(count = 0))
    }

    @Test
    fun loadedOverviewWithDataIsContent() {
        val state = DashboardUiState(summary = emptySummary().copy(totalFlights = 2, completedFlights = 2))
        assertEquals(ScreenStateKind.CONTENT, resolveScreenState(count = 2))
        assertNotEquals(DashboardDisplayState.EMPTY, state.displayState)
    }
    @Test
    fun dashboardBandExistsOnlyForVisibleNoticesOrEntryStates() {
        val ready = DashboardUiState(summary = emptySummary().copy(totalFlights = 2, completedFlights = 2))
        assertFalse(dashboardOverviewPanelVisible(ready))
        assertEquals(DashboardDisplayState.READY, ready.displayState)
        assertTrue(overviewDashboardItemVisible(ready, disconnected = false, hasNextFlight = true))
        assertFalse(overviewDashboardItemVisible(ready, disconnected = false, hasNextFlight = false))
        assertTrue(dashboardOverviewPanelVisible(ready.copy(errorMessage = "Refresh failed")))
        assertFalse(dashboardOverviewPanelVisible(ready.copy(errorMessage = "Refresh failed"), disconnected = true))
        assertTrue(dashboardOverviewPanelVisible(ready.copy(summary = ready.summary!!.copy(
            partialAirDistance = true, flightsMissingDistance = 1
        ))))
        assertTrue(dashboardOverviewPanelVisible(ready.copy(errorMessage = "Refresh failed", summary = ready.summary!!.copy(
            partialAirDistance = true, flightsMissingDistance = 1
        )), disconnected = true))
        assertTrue(dashboardOverviewPanelVisible(DashboardUiState(summary = emptySummary())))
        assertTrue(dashboardOverviewPanelVisible(DashboardUiState(loading = true)))
        assertTrue(dashboardOverviewPanelVisible(DashboardUiState(errorMessage = "Unavailable")))
    }

}

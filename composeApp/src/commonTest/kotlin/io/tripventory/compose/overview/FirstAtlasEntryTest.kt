package io.tripventory.compose.overview

import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.domain.DashboardUiState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FirstAtlasEntryTest {

    private fun summary(
        totalFlights: Int = 0,
        visitedPlaces: Int = 0,
        visitedCountries: Int = 0,
        totalRoadTrips: Int = 0,
        activeRecordings: Int = 0
    ) = DashboardSummaryDto(
        referenceYear = 2026,
        timeZoneId = "UTC",
        totalFlights = totalFlights,
        completedFlights = 0,
        plannedFlights = 0,
        unconfirmedFlights = 0,
        cancelledFlights = 0,
        airDistanceThisYearKm = 0.0,
        airDistanceAllTimeKm = 0.0,
        flightsMissingDistanceThisYear = 0,
        flightsMissingDistance = 0,
        partialAirDistance = false,
        visitedPlaces = visitedPlaces,
        visitedCountries = visitedCountries,
        totalRoadTrips = totalRoadTrips,
        completedRoadTrips = 0,
        activeRecordings = activeRecordings,
        gpsRecordedRoadDistanceKm = 0.0
    )

    @Test
    fun showsOnlyForLoadedGenuinelyEmptyOverview() {
        assertTrue(firstAtlasEntryVisible(DashboardUiState(summary = summary()), dismissed = false))
    }

    @Test
    fun neverShowsWhileLoadingOrOnError() {
        assertFalse(firstAtlasEntryVisible(DashboardUiState(loading = true), dismissed = false))
        assertFalse(firstAtlasEntryVisible(DashboardUiState(errorMessage = "offline"), dismissed = false))
    }

    @Test
    fun regularDisclosuresRemainHiddenFromInitialLoadingThroughEmptyUntilDismissal() {
        val loading = DashboardUiState(loading = true)
        val empty = DashboardUiState(summary = summary())
        fun visible(state: DashboardUiState, dismissed: Boolean = false, deepLink: Boolean = false) =
            overviewDisclosuresVisible(state, dismissed, firstAtlasEntryVisible(state, dismissed), deepLink)

        assertFalse(visible(loading))
        assertFalse(visible(empty))
        assertTrue(visible(empty, dismissed = true))
        assertTrue(visible(loading, dismissed = true))
        assertTrue(visible(DashboardUiState(summary = summary(totalFlights = 1))))
        assertTrue(visible(DashboardUiState(errorMessage = "offline")))
        assertTrue(visible(loading, deepLink = true))
        assertTrue(visible(empty, deepLink = true))
    }

    @Test
    fun plannedOrVisitedHistoryBypassesTheEntry() {
        assertFalse(firstAtlasEntryVisible(DashboardUiState(summary = summary(totalFlights = 1)), dismissed = false))
        assertFalse(firstAtlasEntryVisible(DashboardUiState(summary = summary(visitedCountries = 1)), dismissed = false))
        assertFalse(firstAtlasEntryVisible(DashboardUiState(summary = summary(totalRoadTrips = 1)), dismissed = false))
    }

    @Test
    fun refreshErrorOnAnEmptyAtlasHidesTheEntry() {
        val state = DashboardUiState(summary = summary(), errorMessage = "offline")
        assertFalse(firstAtlasEntryVisible(state, dismissed = false))
    }

    @Test
    fun sessionDismissalHidesTheEntry() {
        assertFalse(firstAtlasEntryVisible(DashboardUiState(summary = summary()), dismissed = true))
    }
}

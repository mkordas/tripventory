package io.tripventory.shared.domain

import io.tripventory.shared.api.DashboardSummaryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DashboardUiStateTest {

    private fun sampleSummary(
        totalFlights: Int = 4,
        completedFlights: Int = 3,
        plannedFlights: Int = 1,
        airDistanceThisYearKm: Double = 1420.5,
        airDistanceAllTimeKm: Double = 8900.0,
        flightsMissingDistanceThisYear: Int = 0,
        flightsMissingDistance: Int = 0,
        partialAirDistance: Boolean = false,
        visitedPlaces: Int = 5,
        visitedCountries: Int = 3,
        totalRoadTrips: Int = 0,
        completedRoadTrips: Int = 0,
        activeRecordings: Int = 0,
        gpsRecordedRoadDistanceKm: Double = 0.0
    ) = DashboardSummaryDto(
        referenceYear = 2026,
        timeZoneId = "Europe/Warsaw",
        totalFlights = totalFlights,
        completedFlights = completedFlights,
        plannedFlights = plannedFlights,
        unconfirmedFlights = 0,
        cancelledFlights = 0,
        airDistanceThisYearKm = airDistanceThisYearKm,
        airDistanceAllTimeKm = airDistanceAllTimeKm,
        flightsMissingDistanceThisYear = flightsMissingDistanceThisYear,
        flightsMissingDistance = flightsMissingDistance,
        partialAirDistance = partialAirDistance,
        visitedPlaces = visitedPlaces,
        visitedCountries = visitedCountries,
        totalRoadTrips = totalRoadTrips,
        completedRoadTrips = completedRoadTrips,
        activeRecordings = activeRecordings,
        gpsRecordedRoadDistanceKm = gpsRecordedRoadDistanceKm
    )

    @Test
    fun initialAndLoadingStateDistinguishedFromEmpty() {
        val initial = DashboardUiState(loading = true)
        assertEquals(DashboardDisplayState.LOADING, initial.displayState)

        val started = DashboardReducer.reduce(DashboardUiState(), DashboardEvent.LoadStarted)
        assertTrue(started.loading)
        assertNull(started.errorMessage)
        assertEquals(DashboardDisplayState.LOADING, started.displayState)
    }

    @Test
    fun apiFailureWithoutCacheNeverRendersAsZero() {
        val state = DashboardReducer.reduce(
            DashboardUiState(loading = true),
            DashboardEvent.LoadFailed("Could not load your travel summary.")
        )
        assertFalse(state.loading)
        assertNull(state.summary)
        assertEquals(DashboardDisplayState.ERROR_NO_CACHE, state.displayState)
    }

    @Test
    fun genuinelyEmptyHistoryDistinguishedFromErrorAndLoading() {
        val emptySummary = sampleSummary(
            totalFlights = 0,
            completedFlights = 0,
            plannedFlights = 0,
            airDistanceThisYearKm = 0.0,
            airDistanceAllTimeKm = 0.0,
            visitedPlaces = 0,
            visitedCountries = 0,
            totalRoadTrips = 0,
            completedRoadTrips = 0,
            activeRecordings = 0
        )
        assertTrue(emptySummary.isGenuinelyEmpty)
        assertFalse(emptySummary.hasTransportActivities)

        val state = DashboardReducer.reduce(
            DashboardUiState(loading = true),
            DashboardEvent.LoadSucceeded(emptySummary)
        )
        assertEquals(DashboardDisplayState.EMPTY, state.displayState)
    }

    @Test
    fun readyStatePreservesCachedDataOnTransientRefreshFailure() {
        val loaded = DashboardReducer.reduce(
            DashboardUiState(loading = true),
            DashboardEvent.LoadSucceeded(sampleSummary())
        )
        assertEquals(DashboardDisplayState.READY, loaded.displayState)

        val refreshFailed = DashboardReducer.reduce(
            loaded,
            DashboardEvent.LoadFailed("Network timeout")
        )
        assertEquals(DashboardDisplayState.READY_WITH_REFRESH_ERROR, refreshFailed.displayState)
        assertEquals(3, refreshFailed.summary?.visitedCountries)
        assertEquals(5, refreshFailed.summary?.visitedPlaces)
        assertEquals(8900.0, refreshFailed.summary?.airDistanceAllTimeKm)
    }

    @Test
    fun partialAirDistanceFlaggedAndPreservedAcrossRefreshFailure() {
        val partialSummary = sampleSummary(
            flightsMissingDistance = 1,
            partialAirDistance = true
        )
        val loaded = DashboardReducer.reduce(
            DashboardUiState(loading = true),
            DashboardEvent.LoadSucceeded(partialSummary)
        )
        assertEquals(DashboardDisplayState.PARTIAL, loaded.displayState)

        val refreshFailed = DashboardReducer.reduce(
            loaded,
            DashboardEvent.LoadFailed("Transient 503")
        )
        assertEquals(DashboardDisplayState.PARTIAL_WITH_REFRESH_ERROR, refreshFailed.displayState)
        assertEquals(1, refreshFailed.summary?.flightsMissingDistance)
    }

    @Test
    fun accountResetClearsCachedSummaryAndErrors() {
        val loaded = DashboardReducer.reduce(
            DashboardUiState(loading = true),
            DashboardEvent.LoadSucceeded(sampleSummary())
        )
        val reset = DashboardReducer.reduce(loaded, DashboardEvent.AccountReset)
        assertTrue(reset.loading)
        assertNull(reset.summary)
        assertNull(reset.errorMessage)
        assertEquals(DashboardDisplayState.LOADING, reset.displayState)
    }

    @Test
    fun missingTransportHistoryIsNormalAndDoesNotMarkNonEmptyHistoryAsEmpty() {
        val flightsOnly = sampleSummary(
            totalFlights = 2,
            completedFlights = 2,
            plannedFlights = 0,
            visitedPlaces = 1,
            visitedCountries = 1,
            totalRoadTrips = 0,
            completedRoadTrips = 0,
            activeRecordings = 0
        )
        assertFalse(flightsOnly.isGenuinelyEmpty)
        assertFalse(flightsOnly.hasTransportActivities)

        val withActiveRecording = flightsOnly.copy(activeRecordings = 1)
        assertTrue(withActiveRecording.hasTransportActivities)
    }
}

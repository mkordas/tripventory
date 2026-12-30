package io.tripventory.compose.explore

import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.FlyoverEstimate
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ExploreFlyoverTest {
    private val saved = SavedFlightOption(
        id = "test-flight", flightNumber = "", routeLabel = "", status = "DIVERTED",
        departureZone = "", arrivalZone = "", originIata = "AAA", destinationIata = "BBB",
        actualDestinationIata = "CCC", dateOnly = true, timePrecision = "YEAR",
        departureSpanStart = "2024-01-01", departureSpanEnd = "2024-12-31",
    )
    private val index = ExploreIndex(listOf(
        ExplorePlace("test-place", "Test", 5.0, 0.0, null, null, null, 0, emptyList(), emptyList(),
            null, 0, emptyList(), AutoVisitMode.OFF),
    ))
    private fun airport(code: String, lat: Double, lon: Double) = AirportSnapshotEntryDto(
        geoEntityId = code, iataCode = code, name = code, latitude = lat, longitude = lon, lifecycleStatus = "ACTIVE",
    )
    private val airports = listOf(airport("AAA", 0.0, 0.0), airport("BBB", 0.0, 10.0), airport("CCC", 10.0, 0.0))
    private fun mutation(type: String, json: String) = PendingMutation(
        "00000000-0000-0000-0000-000000000001", type, json, createdAtEpochMillis = 1L,
    )

    @Test
    fun activeHandoffRejectsHeldCorrectionAndUnresolvedRemoval() {
        val timed = saved.copy(dateOnly = false, status = "PLANNED", actualDestinationIata = null)
        val other = timed.copy(id = "other")
        val remove = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"test-flight"}}""")
        fun candidates(pending: List<PendingMutation> = emptyList(), held: Set<String> = emptySet()) =
            LedgerFlights(listOf(timed, other), pending, FlightHistoryAvailability.READY, held).handoffCandidates().map { it.id }
        assertEquals(listOf("test-flight", "other"), candidates())
        assertEquals(listOf("other"), candidates(held = setOf("test-flight")))
        assertEquals(listOf("other"), candidates(pending = listOf(remove)))
        assertEquals(emptyList(), candidates(pending = listOf(remove), held = setOf("other")))
    }

    @Test
    fun historicalDiversionUsesActualAirportAndDoesNotCarryAcrossAccounts() = runTest {
        val history = LedgerFlights(listOf(saved), emptyList(), FlightHistoryAvailability.CACHED)
        assertEquals(FlyoverEstimate(1, false), history.estimate(index, airports, 2024))
        assertEquals(FlyoverEstimate(0, false), history.estimate(index, airports, 2023))
        assertEquals(FlyoverEstimate(null, true), history.estimate(index, airports + airport("CCC", 0.0, 2.0), null))
        val other = LedgerFlights(emptyList(), emptyList(), FlightHistoryAvailability.READY)
        assertEquals(FlyoverEstimate(0, false), other.estimate(index, airports, null))
        val partial = LedgerFlights(listOf(saved), emptyList(), FlightHistoryAvailability.PARTIAL)
        assertEquals(FlyoverEstimate(null, true), partial.estimate(index, airports, null))
    }

    @Test
    fun offlineCreationConflictsAndRemovalRespectTheActiveHistory() = runTest {
        val create = mutation("FLIGHT_MANUAL_CREATE",
            """{"manualFlight":{"flightNumber":null,"originIata":"AAA","destinationIata":"CCC","status":"COMPLETED","timePrecision":"DATE_ONLY","departure":{"localDateTime":"2024-01-02"}}}""")
        val remove = mutation("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"test-flight"}}""")
        val restore = mutation("ACTIVITY_RESTORE", """{"activityRestore":{"activityId":"test-flight"}}""")
        suspend fun count(rows: List<SavedFlightOption>, vararg pending: PendingMutation) =
            LedgerFlights(rows, pending.toList(), FlightHistoryAvailability.READY).estimate(index, airports, 2024).places
        assertEquals(1, count(emptyList(), create))
        assertEquals(0, count(emptyList(), create.copy(state = MutationState.CONFLICT)))
        assertEquals(0, count(listOf(saved), remove))
        assertEquals(1, count(listOf(saved), remove, restore))
    }

    @Test
    fun validatedCorrectionReplacesTheScheduledRouteAndStaleVersionIsIgnored() = runTest {
        val planned = saved.copy(dateOnly = false, status = "PLANNED", actualDestinationIata = null,
            scheduledDepartureLocal = "2025-01-01T10:00", actualDepartureLocal = "2024-12-31T23:00")
        val correction = mutation("FLIGHT_MANUAL_CORRECTION",
            """{"flightId":"test-flight","flightCorrection":{"expectedVersion":0,"status":"DIVERTED","actualDestinationIata":"CCC"}}""")
        suspend fun count(row: SavedFlightOption) =
            LedgerFlights(listOf(row), listOf(correction), FlightHistoryAvailability.READY).estimate(index, airports, 2024).places
        assertEquals(1, count(planned))
        assertEquals(0, count(planned.copy(rowVersion = 2)))
    }
}

package io.tripventory.compose

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.FlightEndpoints
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class AirportFlightFactsTest {
    private val departure = FlightTimeDto("2020-05-01T08:00", "Europe/Warsaw", "+02:00", "2020-05-01T06:00:00Z")
    private val arrival = FlightTimeDto("2020-05-01T09:40", "Europe/Berlin", "+02:00", "2020-05-01T07:40:00Z")
    private val flight = FlightActivityDto("flight", "PLANNED", FlightCandidateDto(
        "manual", "flight", "LH1363", "LH", "LH", "KRK", "FRA", departure, arrival, null, "MANUAL"
    ), "2020-05-01T00:00:00Z", rowVersion = 3)
    private fun correction(version: Long = 3, state: MutationState = MutationState.PENDING): PendingMutation =
        PendingMutation("123e4567-e89b-42d3-a456-426614174000", "FLIGHT_MANUAL_CORRECTION",
            Json.encodeToString(FlightCorrectionSyncPayload.serializer(), FlightCorrectionSyncPayload("flight",
                FlightCorrectionRequestDto(version, "DIVERTED",
                    actualDeparture = FlightMomentInputDto("2020-05-01T08:00", "Europe/Warsaw", "+02:00"),
                    actualArrival = FlightMomentInputDto("2020-05-01T10:10", "Europe/Paris", "+02:00"), actualDestinationIata = "CDG"))),
            version, 0, state)

    @Test
    fun videoCountsCombineCompletedSourcesAndFailClosedOnMissingOrConflictingRecords() {
        val historical = DateOnlyFlightDto(id = "old", originIata = "CDG", destinationIata = "LHR",
            departureDate = "2019-01-01", arrivalDate = "2019-01-01")
        val completed = flight.copy(status = "COMPLETED")
        val duplicate = historical.copy(id = completed.id, departureDate = "2020-05-01", arrivalDate = "2020-05-01")
        val planned = flight.copy(id = "planned")
        val cancelled = historical.copy(id = "cancelled", status = "CANCELLED")
        val counts = io.tripventory.compose.wrapped.completedVideoFlightCounts(
            listOf(completed, planned), listOf(historical, duplicate, cancelled))
        assertEquals(mapOf(2019 to 1L, 2020 to 1L), counts)
        assertEquals(emptyMap<Int, Long>(), io.tripventory.compose.wrapped.completedVideoFlightCounts(emptyList(), emptyList()))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(listOf(completed), null))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(listOf(completed), listOf(historical.copy(id = completed.id))))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(emptyList(), listOf(historical.copy(departureDate = "unknown"))))
    }

    @Test
    fun dateOnlyRecordsAddEndpointsWithoutInventingInstants() {
        val historical = DateOnlyFlightDto(id = "old", originIata = "CDG", destinationIata = "LHR", departureDate = "2019-01-01", arrivalDate = "2019-01-01")
        assertEquals(listOf(FlightEndpoints("COMPLETED", "CDG", "LHR")), airportFlightFacts(emptyList(), listOf(historical), emptyList()))
    }

    @Test
    fun queuedCorrectionReplacesCachedRouteAndArrival() {
        val corrected = airportFlightFacts(listOf(flight), emptyList(), listOf(correction())).single()
        assertEquals("DIVERTED", corrected.status)
        assertEquals("CDG", corrected.actualDestinationIata)
        assertEquals(130L * 60_000, corrected.arrivalUtcMillis!! - corrected.departureUtcMillis!!)
    }

    @Test
    fun staleOrConflictedCorrectionDoesNotChangeCachedFacts() {
        val base = airportFlightFacts(listOf(flight), emptyList(), emptyList())
        assertEquals(base, airportFlightFacts(listOf(flight), emptyList(), listOf(correction(version = 2))))
        assertEquals(base, airportFlightFacts(listOf(flight), emptyList(), listOf(correction(state = MutationState.CONFLICT))))
        val completed = flight.copy(status = "COMPLETED")
        assertEquals(airportFlightFacts(listOf(completed), emptyList(), emptyList()), airportFlightFacts(listOf(completed), emptyList(), listOf(correction())))
    }
}

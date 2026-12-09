package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class FlightFirstTimeServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val f1 = UUID.fromString("40000000-0000-4000-8000-000000000001")
    private val f2 = UUID.fromString("40000000-0000-4000-8000-000000000002")
    private val f3 = UUID.fromString("40000000-0000-4000-8000-000000000003")
    private val f4 = UUID.fromString("40000000-0000-4000-8000-000000000004")
    private val planned = UUID.fromString("40000000-0000-4000-8000-000000000005")

    @Test
    fun `the earliest flight to land at a rare airport is marked, later visits are not`() {
        // KRK -> FRA, then FRA -> CDG lands first at CDG, then CDG -> KRK departs later.
        val flights = listOf(
            flight(f1, "KRK", "FRA", "2026-03-01T10:00:00Z", "2026-03-01T12:00:00Z"),
            flight(f2, "FRA", "CDG", "2026-03-05T10:00:00Z", "2026-03-05T12:00:00Z"),
            flight(f3, "CDG", "KRK", "2026-03-09T10:00:00Z", "2026-03-09T12:00:00Z"),
        )
        assertEquals(setOf(f2), FlightFirstTimeService.firstRareAirportFlights(flights) { it == "CDG" })
    }

    @Test
    fun `a take-off from a rare airport touches it too`() {
        val flights = listOf(
            flight(f1, "KRK", "FRA", "2026-03-01T10:00:00Z", "2026-03-01T12:00:00Z"),
            flight(f2, "FRA", "CDG", "2026-03-05T10:00:00Z", "2026-03-05T12:00:00Z"),
        )
        // FRA is first touched by f1's landing; f2's take-off from FRA comes later.
        assertEquals(setOf(f1), FlightFirstTimeService.firstRareAirportFlights(flights) { it == "FRA" })
    }

    @Test
    fun `planned flights never unlock an airport`() {
        val flights = listOf(
            flight(planned, "KRK", "VIE", "2026-01-01T10:00:00Z", "2026-01-01T12:00:00Z", FlightStatus.PLANNED),
            flight(f1, "KRK", "FRA", "2026-03-01T10:00:00Z", "2026-03-01T12:00:00Z"),
        )
        assertEquals(emptySet<UUID>(), FlightFirstTimeService.firstRareAirportFlights(flights) { it == "VIE" })
    }

    @Test
    fun `a diverted flight touches the airport it actually landed at`() {
        val flights = listOf(
            flight(f4, "KRK", "FRA", "2026-03-01T10:00:00Z", "2026-03-01T12:00:00Z", FlightStatus.DIVERTED, actualDestination = "CDG"),
        )
        assertEquals(setOf(f4), FlightFirstTimeService.firstRareAirportFlights(flights) { it == "CDG" })
        assertEquals(emptySet<UUID>(), FlightFirstTimeService.firstRareAirportFlights(flights) { it == "FRA" })
    }

    private fun flight(
        id: UUID,
        origin: String,
        destination: String,
        departs: String,
        arrives: String,
        status: FlightStatus = FlightStatus.COMPLETED,
        actualDestination: String? = null,
    ) = FlightActivity(
        id = id,
        userId = userId,
        candidate = FlightCandidate(
            providerCode = "TEST", candidateId = "cand-$id", flightNumber = "LH1", marketingCarrierCode = null,
            operatingCarrierCode = null, originIata = origin, destinationIata = destination,
            scheduledDeparture = time(departs), scheduledArrival = time(arrives), aircraftTypeCode = null, dataQualityLabel = "ok",
        ),
        status = status,
        createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        actualDestinationIata = actualDestination,
    )

    private fun time(instant: String): FlightTime {
        val moment = Instant.parse(instant)
        return FlightTime(moment.atZone(ZoneOffset.UTC).toLocalDateTime(), ZoneId.of("UTC"), ZoneOffset.UTC, moment)
    }
}

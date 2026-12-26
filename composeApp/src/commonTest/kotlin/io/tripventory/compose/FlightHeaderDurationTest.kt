package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlightHeaderDurationTest {
    private val flight = SavedFlightOption(
        id = "test", flightNumber = "LH1363", routeLabel = "KRK → FRA", status = "COMPLETED",
        departureZone = "Europe/Warsaw", arrivalZone = "Europe/Berlin",
        scheduledDepartureInstant = "2020-05-01T06:00:00Z", scheduledArrivalInstant = "2020-05-01T07:40:00Z"
    )
    @Test
    fun `actual times use both explicit offsets including midnight and zone changes`() {
        val diverted = flight.copy(status = "DIVERTED", actualDepartureLocal = "2020-05-01T23:50", actualDepartureOffset = "+02:00", actualArrivalLocal = "2020-05-02T03:10", actualArrivalOffset = "+03:00")
        assertEquals(FlightHeaderDuration(140, false), flightHeaderDuration(diverted))
    }

    @Test
    fun `missing invalid or reversed actual pairs fall back to labelled schedule`() {
        val partial = flight.copy(actualDepartureLocal = "2020-05-01T08:30", actualDepartureOffset = "+02:00")
        assertEquals(FlightHeaderDuration(100, true), flightHeaderDuration(partial))
        assertEquals(FlightHeaderDuration(100, true), flightHeaderDuration(partial.copy(actualArrivalLocal = "2020-05-01T10:00", actualArrivalOffset = "invalid")))
        assertEquals(FlightHeaderDuration(100, true), flightHeaderDuration(partial.copy(actualArrivalLocal = "2020-05-01T08:00", actualArrivalOffset = "+02:00")))
        assertEquals(FlightHeaderDuration(100, true), flightHeaderDuration(flight.copy(status = "CANCELLED")))
    }

    @Test
    fun `header clocks never mix a partial actual pair with scheduled times`() {
        val partial = flight.copy(scheduledDepartureLocal = "2020-05-01T08:00", scheduledArrivalLocal = "2020-05-01T09:40", actualDepartureLocal = "2020-05-01T08:30", actualDepartureOffset = "+02:00")
        assertEquals(FlightHeaderTimes("2020-05-01T08:00", "2020-05-01T09:40", false, FlightHeaderDuration(100, true)), flightHeaderTimes(partial))
        val diverted = partial.copy(status = "DIVERTED", destinationIata = "FRA", actualDestinationIata = "CDG")
        assertEquals(FlightHeaderTimes("2020-05-01T08:30", null, true, null, showBasis = true), flightHeaderTimes(diverted))
    }

    @Test
    fun `history never assigns the original arrival clock to a diverted destination`() {
        val partial = flight.copy(scheduledDepartureLocal = "2020-05-01T08:00", scheduledArrivalLocal = "2020-05-01T09:40",
            actualDepartureLocal = "2020-05-02T00:10", actualDepartureOffset = "+02:00")
        val expected = FlightHeaderTimes("2020-05-02T00:10", null, true, null, showBasis = true)
        assertEquals(expected, flightHistoryTimes(partial))
        assertEquals(expected, flightHistoryTimes(partial.copy(status = "DIVERTED", destinationIata = "FRA", actualDestinationIata = "CDG")))
        val arrivalOnly = flight.copy(scheduledDepartureLocal = "2020-05-01T08:00", scheduledArrivalLocal = "2020-05-01T09:40",
            actualArrivalLocal = "2020-05-02T01:10", actualArrivalOffset = "+02:00")
        assertEquals(FlightHeaderTimes(null, "2020-05-02T01:10", true, null, showBasis = false), flightHistoryTimes(arrivalOnly))
        assertEquals(flightHeaderTimes(flight), flightHistoryTimes(flight))
    }

    @Test
    fun `diverted timezone facts use actual airport and offsets or an explicitly scheduled pair`() {
        val diverted = flight.copy(
            status = "DIVERTED", originIata = "KRK", destinationIata = "FRA", actualDestinationIata = "LHR",
            scheduledDepartureOffset = "+02:00", scheduledArrivalOffset = "+02:00",
            actualDepartureLocal = "2020-05-01T08:00", actualDepartureOffset = "+02:00", actualDepartureZone = "Europe/Warsaw",
            actualArrivalLocal = "2020-05-01T09:30", actualArrivalOffset = "+01:00", actualArrivalZone = "Europe/London"
        )
        val actual = requireNotNull(flightTimeZoneFacts(diverted))
        assertEquals("LHR", actual.destination)
        assertEquals("Europe/London", actual.arrivalZone)
        assertEquals(true, actual.actual)
        assertEquals(-60, actual.change.shiftMinutes)
        val scheduled = requireNotNull(flightTimeZoneFacts(diverted.copy(actualArrivalZone = null)))
        assertEquals("FRA", scheduled.destination)
        assertEquals(false, scheduled.actual)
        assertEquals(0, scheduled.change.shiftMinutes)
        assertNull(flightTimeZoneFacts(diverted.copy(dateOnly = true)))
    }

    @Test
    fun `date only and unrecorded schedule never invent duration`() {
        assertNull(flightHeaderDuration(flight.copy(dateOnly = true)))
        assertNull(flightHeaderDuration(flight.copy(scheduledArrivalInstant = null)))
    }
}

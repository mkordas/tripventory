package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightDetailTest {
    private val planned = SavedFlightOption(
        id = "f1", flightNumber = "TV1001", routeLabel = "WAW → FRA", status = "PLANNED", rowVersion = 0,
        departureZone = "Europe/Warsaw", arrivalZone = "Europe/Berlin",
        scheduledDepartureLocal = "2027-06-15T06:30:00", scheduledArrivalLocal = "2027-06-15T08:05:00",
        scheduledDestinationIata = "FRA", aircraftTypeCode = "A320"
    )

    @Test
    fun `scheduled and actual local times retain distinct offsets at a clock change`() {
        val flight = planned.copy(
            status = "ARRIVED",
            scheduledDepartureLocal = "2027-10-31T02:15:00", scheduledDepartureOffset = "+02:00",
            actualDepartureLocal = "2027-10-31T02:15:00", actualDepartureOffset = "+01:00",
            scheduledArrivalLocal = "2027-10-31T03:00:00", scheduledArrivalOffset = "+01:00",
        )
        val rows = flightDetailRows(flight).associateBy { it.field }
        assertEquals("+02:00", rows.getValue(FlightDetailField.DEPARTURE).scheduledMoment?.utcOffset)
        assertEquals("+01:00", rows.getValue(FlightDetailField.DEPARTURE).actualMoment?.utcOffset)
        assertEquals("+01:00", rows.getValue(FlightDetailField.ARRIVAL).scheduledMoment?.utcOffset)
    }

    @Test
    fun `planned flight shows scheduled values only and never invents actuals`() {
        val rows = flightDetailRows(planned).associateBy { it.field }

        assertEquals(FlightDetailMoment("2027-06-15T06:30:00", "Europe/Warsaw"), rows.getValue(FlightDetailField.DEPARTURE).scheduledMoment)
        assertEquals("A320", rows.getValue(FlightDetailField.AIRCRAFT).scheduledText)
        assertNull(rows[FlightDetailField.DESTINATION], "the destination only matters after a diversion")
        assertTrue(rows.values.none { it.hasActual }, "no actual value may appear before one is recorded")
        assertTrue(rows.values.all { it.source == null })
    }

    @Test
    fun `corrected flight pairs each actual value with its own provenance`() {
        val completed = planned.copy(
            status = "COMPLETED", rowVersion = 1,
            actualDepartureLocal = "2027-06-15T06:35:00", actualDepartureOffset = "+02:00", actualDepartureZone = "Europe/Warsaw",
            actualArrivalLocal = "2027-06-15T08:10:00", actualArrivalOffset = "+02:00", actualArrivalZone = "Europe/Berlin",
            actualAircraftRegistration = "D-ABCD",
            departureSource = "MANUAL_USER", arrivalSource = "CSV_IMPORT", aircraftSource = "PROVIDER"
        )
        val rows = flightDetailRows(completed).associateBy { it.field }

        assertEquals("MANUAL_USER", rows.getValue(FlightDetailField.DEPARTURE).source)
        assertEquals("CSV_IMPORT", rows.getValue(FlightDetailField.ARRIVAL).source)
        assertEquals("PROVIDER", rows.getValue(FlightDetailField.AIRCRAFT).source)
        assertEquals("D-ABCD", rows.getValue(FlightDetailField.AIRCRAFT).actualText)
        assertEquals("+02:00", rows.getValue(FlightDetailField.DEPARTURE).actualMoment?.utcOffset)
        assertNull(rows[FlightDetailField.DESTINATION], "an on-route completed flight must not show a missing destination")
    }

    @Test
    fun `diverted flight keeps the destination row even before the actual airport is recorded`() {
        val rows = flightDetailRows(planned.copy(status = "DIVERTED")).associateBy { it.field }

        assertEquals("FRA", rows.getValue(FlightDetailField.DESTINATION).scheduledText)
        assertFalse(rows.getValue(FlightDetailField.DESTINATION).hasActual)
    }

    @Test
    fun `cancelled flight hides every actual column`() {
        val rows = flightDetailRows(planned.copy(status = "CANCELLED"))

        assertTrue(rows.isNotEmpty())
        assertTrue(rows.none { it.showActual })
        assertTrue(rows.all { it.scheduledMoment != null || it.scheduledText != null })
    }

    @Test
    fun `actual time keeps its own zone and falls back to the scheduled zone only when absent`() {
        val diverted = planned.copy(
            actualDepartureLocal = "2027-06-15T06:35:00", actualDepartureOffset = "+02:00",
            actualArrivalLocal = "2027-06-15T09:00:00", actualArrivalOffset = "+01:00", actualArrivalZone = "Europe/London",
            actualDestinationIata = "LHR", destinationSource = "MANUAL_USER"
        )
        val rows = flightDetailRows(diverted).associateBy { it.field }

        assertEquals("Europe/Warsaw", rows.getValue(FlightDetailField.DEPARTURE).actualMoment?.zoneId)
        assertEquals("Europe/London", rows.getValue(FlightDetailField.ARRIVAL).actualMoment?.zoneId)
        assertEquals("LHR", rows.getValue(FlightDetailField.DESTINATION).actualText)
    }

    @Test
    fun `a provenance label without an actual value is ignored`() {
        val rows = flightDetailRows(planned.copy(departureSource = "MANUAL_USER", aircraftSource = "PROVIDER")).associateBy { it.field }

        assertNull(rows.getValue(FlightDetailField.DEPARTURE).source)
        assertNull(rows.getValue(FlightDetailField.AIRCRAFT).source)
    }
}

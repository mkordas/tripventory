package io.tripventory.compose.briefing

import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BaggageReportEntryTest {
    private val flight = SavedFlightOption("fixture","FR100","ALC → MXP","COMPLETED",departureZone="Europe/Madrid",arrivalZone="Europe/Rome",
        scheduledDepartureLocal="2027-01-01T22:00:00",actualDepartureLocal="2027-01-02T00:12:00",originIata="ALC",destinationIata="MXP")
    @Test fun onlyCompletedExactOrDatedDeparturesAreEligible() {
        assertEquals("2027-01-02",baggageDepartureDate(flight))
        assertEquals("2027-01-01",baggageDepartureDate(flight.copy(actualDepartureLocal=null,status="DIVERTED")))
        assertEquals("2027-01-01",baggageDepartureDate(flight.copy(dateOnly=true,timePrecision="DATE_ONLY",actualDepartureLocal=null,scheduledDepartureLocal="2027-01-01")))
        for(status in listOf("PLANNED","CANCELLED","UNCONFIRMED")) assertNull(baggageDepartureDate(flight.copy(status=status)))
        for(precision in listOf("MONTH","YEAR")) assertNull(baggageDepartureDate(flight.copy(timePrecision=precision)))
        assertNull(baggageDepartureDate(flight.copy(actualDepartureLocal="not-a-date")))
    }
}

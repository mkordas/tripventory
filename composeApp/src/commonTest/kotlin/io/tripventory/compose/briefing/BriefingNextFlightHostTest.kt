package io.tripventory.compose.briefing

import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.time.Instant

class BriefingNextFlightHostTest {
    private val now = Instant.parse("2027-01-02T10:00:00Z")
    private fun flight(id: String, instant: String? = "2027-01-02T11:00:00Z", status: String = "PLANNED") = SavedFlightOption(
        id, "XX100", "KRK → FRA", status, departureZone = "Europe/Warsaw", arrivalZone = "Europe/Berlin",
        originIata = "KRK", destinationIata = "FRA", scheduledDepartureInstant = instant,
    )

    @Test
    fun `exact future authorized saved segment only with deterministic ties`() {
        val valid = flight("a")
        val rows = listOf(flight("b"), valid, flight("cancelled", status = "CANCELLED"), flight("past", "2027-01-02T09:00:00Z"),
            flight("bad", "garbage"), flight("missing", null), flight("date-only").copy(dateOnly = true, timePrecision = "DATE_ONLY"),
            flight("coarse").copy(timePrecision = "MONTH"), flight("unsupported").copy(originIata = null),
            flight("departed", "2027-01-02T10:01:00Z").copy(actualDepartureLocal = "2027-01-02T09:30:00"),
            flight("unrecognized", "2027-01-02T10:02:00Z", status = "CONFIRMED"),
            flight("duplicate", "2027-01-02T10:10:00Z"), flight("duplicate", "2027-01-02T10:20:00Z"))
        assertEquals(valid, nextSavedBriefingFlight(rows, now) { true })
        assertEquals("b", nextSavedBriefingFlight(rows, now) { it != "a" }?.id)
        assertNull(nextSavedBriefingFlight(rows, now) { false })
    }
    @Test
    fun `linked visit is offered only near an exact planned departure`() {
        assertTrue(canOfferLinkedLoungeVisit(flight("valid"),now))
        assertTrue(canOfferLinkedLoungeVisit(flight("boundary","2027-01-03T10:00:00Z"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("future","2027-01-03T10:00:01Z"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("past","2027-01-02T07:59:59Z"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("cancelled",status="CANCELLED"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("date").copy(dateOnly=true,timePrecision="DATE_ONLY"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("departed").copy(actualDepartureLocal="2027-01-02T09:30:00"),now))
        assertFalse(canOfferLinkedLoungeVisit(flight("arrived").copy(actualArrivalLocal="2027-01-02T09:30:00"),now))
    }

}

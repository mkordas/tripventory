package io.tripventory.compose.countryprofile

import io.tripventory.shared.connect.DataRequest
import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MobileItineraryTest {
    private fun leg(from: String, to: String, key: String, start: Long, end: Long, transit: Boolean = false) =
        MobileLeg(
            SavedFlightOption(id = from + to, flightNumber = "XX1", routeLabel = "", status = "PLANNED",
                departureZone = "UTC", arrivalZone = "UTC", originIata = from, destinationIata = to),
            DataRequest(key, 1, 1, start, endHour = end), null, transit,
        )

    @Test fun actualOffsetWinsAcrossTheDateLine() {
        val scheduled = leg("LAX", "NRT", "JPN", 10, 25).flight.copy(
            scheduledArrivalInstant = "2027-01-01T15:15:00Z", arrivalZone = "Asia/Tokyo")
        val moment = requireNotNull(scheduled.mobileArrival())
        assertTrue(shortMobileTransit(moment, kotlin.time.Instant.parse("2027-01-01T21:15:00Z")))
        assertTrue(!shortMobileTransit(moment, kotlin.time.Instant.parse("2027-01-01T21:15:01Z")))
        assertEquals("2027-01-02", moment.mobileDay("Asia/Tokyo").toString())
        assertEquals("2027-01-01", moment.mobileDay("America/Los_Angeles").toString())
        val changed = scheduled.copy(actualArrivalLocal = "2027-01-02T03:00", actualArrivalOffset = "+09:00")
        assertEquals("2027-01-01T18:00:00Z", changed.mobileArrival().toString())
    }

    @Test fun returnIsNotAStayUntilTheNextHoliday() {
        val outward = leg("KRK", "NRT", "JPN", 10, 106)
        val back = leg("NRT", "KRK", "POL", 120, 600)
        val next = leg("KRK", "LIS", "PRT", 605, 680)
        assertEquals(listOf(outward), listOf(outward, back, next).connectedJourney())
        assertEquals(listOf(next), listOf(next).connectedJourney())
    }

    @Test fun transferMaintainsContinuityWithoutSellingTheLayover() {
        val paris = leg("FCO", "CDG", "FRA", 2, 26)
        val transfer = leg("CDG", "DXB", "ARE", 32, 34, transit = true)
        val tokyo = leg("DXB", "NRT", "JPN", 44, 68)
        val another = leg("FCO", "MAD", "ESP", 80, 104)
        assertEquals(listOf(paris, tokyo), listOf(paris, transfer, tokyo, another).connectedJourney())
        assertTrue(listOf(transfer, tokyo).connectedJourney().isEmpty())
    }
}

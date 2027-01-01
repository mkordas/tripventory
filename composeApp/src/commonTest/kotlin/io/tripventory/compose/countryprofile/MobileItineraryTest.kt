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

    @Test fun transferMaintainsContinuityWithoutSellingTheLayover() {
        val paris = leg("FCO", "CDG", "FRA", 2, 26)
        val transfer = leg("CDG", "DXB", "ARE", 32, 34, transit = true)
        val tokyo = leg("DXB", "NRT", "JPN", 44, 68)
        val another = leg("FCO", "MAD", "ESP", 80, 104)
        assertEquals(listOf(paris, tokyo), listOf(paris, transfer, tokyo, another).connectedJourney())
        assertTrue(listOf(transfer, tokyo).connectedJourney().isEmpty())
    }
}

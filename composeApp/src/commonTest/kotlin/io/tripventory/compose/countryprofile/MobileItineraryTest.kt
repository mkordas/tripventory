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

    @Test fun roadTripCoalescesCitiesSkipsTransitAndPreservesReturn() {
        val countries = listOf("UGA", "RWA").map { HomeChoice(it, it, it, "UTC", null, null, emptyList(), it, it) }
        val directory = TravellerDirectory(countries)
        val today = kotlinx.datetime.LocalDate(2027, 2, 13)
        fun stop(n: Int, key: String, from: Int, to: Int) = io.tripventory.shared.api.RoadTripCityStopDto(
            "TEST$n", n, "TEST", "TEST", "2027-02-$from", "2027-02-$to", countryNames = listOf(key))
        val stops = listOf(stop(1, "UGA", 12, 13), stop(2, "UGA", 13, 14),
            stop(3, "TEST", 14, 14).copy(transit = true), stop(4, "RWA", 14, 16), stop(5, "UGA", 16, 20))
        val route = roadDataStops(stops.reversed(), directory, today)
        assertEquals(listOf("UGA", "RWA", "UGA"), route.map { it.key })
        assertEquals(listOf(2, 3, 5), route.map { it.days })
        assertEquals(today, route.first().localDay)
        assertTrue(roadDataStops(stops + stop(6, "BES", 20, 21), directory, today).isEmpty())
        assertTrue(roadDataStops(stops + stop(6, "RWA", 19, 21), directory, today).isEmpty())
        assertTrue(roadDataStops(stops + stop(6, "RWA", 20, 21).copy(departureOn = null), directory, today).isEmpty())
    }

    @Test fun changingDatesResetsOnlyDependentReadinessAndSwitchingSimResetsAll() {
        val state = MobileState(null)
        state.choose("POL")
        state.firstReady = true
        val relative = DataRequest("UGA", 2, 1, covered = true)
        val fixed = relative.copy(key = "RWA", localDay = kotlinx.datetime.LocalDate(2027, 2, 15))
        state.stops.value = listOf(relative, fixed, relative)
        state.resetFollowing(0)
        assertEquals(listOf(false, true, true), state.stops.value.map { it.covered })
        state.choose("ITA")
        assertTrue(!state.firstReady)
        assertTrue(state.stops.value.none { it.covered })
    }

    @Test fun airportChangeNeedsTheActualAdjacentFlight() {
        val next = leg("HND", "ICN", "KOR", 72, 90)
        val first = leg("KRK", "NRT", "JPN", 10, 65).copy(groundTransfer = true, nextId = next.flight.id)
        assertEquals(listOf(first, next), listOf(first, next).connectedJourney())
        assertEquals(1, listOf(first.copy(nextId = "MISSING"), next).connectedJourney().size)
    }

    @Test fun departureUsesTheActualOffsetAndFallsBackToScheduledLocalTime() {
        val flight = leg("NRT", "KRK", "POL", 10, 25).flight.copy(
            scheduledDepartureLocal = "2027-01-03T02:15", scheduledDepartureOffset = "+09:00")
        assertEquals("2027-01-02T17:15:00Z", flight.mobileDeparture().toString())
        val timed = flight.copy(scheduledDepartureInstant = "2027-01-02T17:30:00Z")
        assertEquals("2027-01-02T17:30:00Z", timed.mobileDeparture().toString())
        val delayed = timed.copy(actualDepartureLocal = "2027-01-03T03:45", actualDepartureOffset = "+09:00")
        assertEquals("2027-01-02T18:45:00Z", delayed.mobileDeparture().toString())
        assertEquals(null, delayed.copy(actualDepartureLocal = "invalid").mobileDeparture())
    }

    @Test fun anInvalidActualDepartureDoesNotTurnATransferIntoAThreeDayStay() {
        val inbound = leg("KRK", "FRA", "DEU", 1, 3).flight.copy(
            scheduledDepartureInstant = "2027-01-03T08:00:00Z", scheduledArrivalInstant = "2027-01-03T10:00:00Z")
        val connection = leg("FRA", "NRT", "JPN", 18, 68).flight.copy(
            scheduledDepartureInstant = "2027-01-03T11:00:00Z", scheduledArrivalInstant = "2027-01-03T22:00:00Z",
            actualDepartureLocal = "invalid")
        val ordered = orderMobileFlights(listOf(connection, inbound))
        assertEquals(listOf(inbound, connection), ordered.map { it.flight })
        assertEquals(null, ordered.last().departure)
        val undated = connection.copy(id = "TEST-UNDATED", scheduledDepartureInstant = null, scheduledArrivalInstant = null)
        assertEquals(listOf(inbound, undated), orderMobileFlights(listOf(inbound, undated)).map { it.flight })
        assertEquals(listOf(inbound, connection, undated),
            orderMobileFlights(listOf(connection, inbound, undated)).map { it.flight })
        assertEquals(listOf(inbound, undated, connection),
            orderMobileFlights(listOf(connection, undated, inbound)).map { it.flight })
    }

    @Test fun corruptedChronologyCannotEstablishOrExtendAStay() {
        val flight = leg("KRK", "FRA", "DEU", 1, 3).flight.copy(
            scheduledDepartureInstant = "2027-01-03T11:55:00Z", scheduledArrivalInstant = "2027-01-03T11:05:00Z")
        assertEquals(null, orderMobileFlights(listOf(flight)).single().arrivalForStay())
        val valid = flight.copy(scheduledArrivalInstant = "2027-01-03T12:55:00Z")
        assertEquals(valid.mobileArrival(), orderMobileFlights(listOf(valid)).single().arrivalForStay())

        val first = leg("KRK", "FRA", "DEU", 1, 12).let {
            it.copy(stop = it.stop.copy(arrivalSecond = 3600, departureSecond = 11 * 3600 + 55 * 60))
        }
        val following = leg("FRA", "NRT", "JPN", 11, 24).let {
            it.copy(stop = it.stop.copy(arrivalSecond = 11 * 3600 + 5 * 60, departureSecond = 24 * 3600))
        }
        // Earlier rounded hours tolerated this 50-minute overlap. Exact times must not.
        assertEquals(listOf(first), listOf(first, following).connectedJourney())
        val after = following.copy(stop = following.stop.copy(arrivalSecond = 11 * 3600 + 59 * 60))
        assertEquals(listOf(first, after), listOf(first, after).connectedJourney())
    }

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

    @Test fun transferBeforeSelectionDoesNotMoveTheTripOrigin() {
        val via = leg("KRK", "FRA", "DEU", 1, 3, transit = true)
        val japan = leg("FRA", "NRT", "JPN", 18, 68)
        val home = leg("NRT", "KRK", "POL", 82, 600)
        val next = leg("KRK", "LIS", "PRT", 605, 680)
        val all = listOf(via, japan, home, next)
        assertEquals(listOf(japan), all.connectedJourney { it.stop.key == "JPN" })
        assertTrue(all.connectedJourney { it.stop.key == "POL" }.isEmpty())
        assertEquals(listOf(next), all.connectedJourney { it.flight.id == next.flight.id })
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

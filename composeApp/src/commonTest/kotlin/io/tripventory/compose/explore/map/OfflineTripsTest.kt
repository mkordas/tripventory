package io.tripventory.compose.explore.map

import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineTripsTest {
    private val today = LocalDate(2026, 12, 31)
    private val countries = mapOf("WAW" to "POL", "GDN" to "POL", "NRT" to "JPN", "ICN" to "KOR", "FRA" to "DEU", "LIS" to "PRT")

    private fun flight(from: String, to: String, date: String, status: String = "PLANNED", precision: String = "EXACT_INSTANT") =
        SavedFlightOption(id = "$from$to$date", flightNumber = "XX1", routeLabel = "", status = status, departureZone = "UTC",
            arrivalZone = "UTC", scheduledDepartureLocal = "${date}T10:00", originIata = from, destinationIata = to, timePrecision = precision)

    private fun plan(vararg flights: SavedFlightOption) = offlineTrips(flights.toList(), today, countries::get)
    private fun keys(vararg flights: SavedFlightOption) = plan(*flights).trips.map { it.key }

    @Test
    fun everyStopOfUpcomingTripsButNotTheWayHome() {
        val plan = plan(
            flight("NRT", "WAW", "2027-03-20"), flight("WAW", "FRA", "2027-03-01"), flight("FRA", "NRT", "2027-03-02"),
            flight("WAW", "LIS", "2027-01-10"), flight("LIS", "WAW", "2027-01-15"),
        )
        assertEquals(listOf("PRT", "DEU", "JPN"), plan.trips.map { it.key })
        assertEquals(LocalDate(2027, 1, 10), plan.trips.first().date)
    }

    @Test
    fun aCountryVisitedRecentlyIsStillATripNextTime() {
        val past = arrayOf(flight("WAW", "FRA", "2026-12-01", "COMPLETED"), flight("FRA", "WAW", "2026-12-05", "COMPLETED"))
        assertEquals(listOf("DEU"), keys(*past, flight("WAW", "FRA", "2027-01-20"), flight("FRA", "WAW", "2027-01-22")))
    }

    @Test
    fun duringATripItsCountryIsKeptAndHomeIsNotDownloaded() {
        val plan = plan(flight("WAW", "NRT", "2026-12-20", "COMPLETED"), flight("NRT", "WAW", "2027-01-08"))
        assertEquals(emptyList(), plan.trips)
        assertEquals(setOf("JPN"), plan.keep)
        // Three weeks after the last flight there is nothing left to keep a map for.
        assertEquals(emptySet(), plan(flight("WAW", "NRT", "2026-11-20", "COMPLETED")).keep)
    }

    @Test
    fun retentionUsesLocalArrivalIncludingOvernightAndActualCorrection() {
        val overnight = flight("WAW", "NRT", "2026-11-30", "COMPLETED")
            .copy(scheduledArrivalLocal = "2026-12-01T04:00")
        assertEquals(setOf("JPN"), plan(overnight).keep)
        assertEquals(emptySet(), plan(overnight.copy(actualArrivalLocal = "2026-11-30T23:55")).keep)
        val delayed = overnight.copy(scheduledArrivalLocal = "2026-11-30T23:55", actualArrivalLocal = "2026-12-01T00:05")
        assertEquals(setOf("JPN"), plan(delayed).keep)
        assertEquals(emptySet(), plan(overnight.copy(scheduledArrivalLocal = null)).keep)
        // The arrival-based retention must not cause a past trip to be downloaded again.
        assertEquals(emptyList(), plan(overnight, delayed).trips)
    }

    @Test
    fun domesticFlightsCountAndCancelledOrVagueOnesDoNot() {
        assertEquals(listOf("POL"), keys(flight("WAW", "GDN", "2027-01-02"), flight("GDN", "WAW", "2027-01-04")))
        assertEquals(emptyList(), keys(flight("WAW", "ICN", "2027-01-02", "CANCELLED"), flight("WAW", "NRT", "2027-02-01", precision = "MONTH"),
            flight("WAW", "???", "2027-02-01")))
    }
}

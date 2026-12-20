package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirportProfileLayoutTest {
    @Test
    fun `weather inline accounts for scaled text and long translated labels`() {
        assertTrue(airportWeatherUsesInline(280f, 1f, 60f, 100f))
        assertFalse(airportWeatherUsesInline(280f, 1f, 130f, 110f))
        assertFalse(airportWeatherUsesInline(280f, 2f, 120f, 180f))
        assertFalse(airportWeatherUsesInline(220f, 1f, 40f, 80f))
        assertTrue(airportWeatherUsesInline(600f, 2f, 120f, 180f))
    }

    @Test
    fun `passport uses two columns only when scaled content fits`() {
        assertFalse(airportPassportUsesTwoColumns(390f, 1f))
        assertFalse(airportPassportUsesTwoColumns(839f, 1f))
        assertTrue(airportPassportUsesTwoColumns(840f, 1f))
        assertFalse(airportPassportUsesTwoColumns(1000f, 2f))
        assertTrue(airportPassportUsesTwoColumns(1680f, 2f))
    }

    @Test
    fun `compact strip stays inline for normal text and stacks at 200 percent`() {
        assertTrue(airportPassportStripInline(390f, 1f))
        assertFalse(airportPassportStripInline(390f, 2f))
        assertTrue(airportPassportStripInline(780f, 2f))
    }

    @Test
    fun `airport facts use first and latest dated touches without fabricating an ordinal`() {
        val flights = listOf(
            flight("f1", "KRK", "FRA", "2020-03-01T08:00"),
            flight("f2", "FRA", "KRK", "2021-04-05T10:00")
        )
        val facts = airportPassportFacts("KRK", flights)
        assertEquals(LocalDate.parse("2020-03-01"), facts.firstVisitOn)
        assertEquals(LocalDate.parse("2021-04-05"), facts.latestVisitOn)
        assertEquals(2, facts.personalOrdinal)
    }

    @Test
    fun `an undated flight suppresses the ordinal`() {
        val flights = listOf(
            flight("f1", "WAW", "KRK", "2020-03-01T08:00"),
            SavedFlightOption(
                id = "f2",
                flightNumber = "",
                routeLabel = "KRK → WAW",
                status = "COMPLETED",
                departureZone = "",
                arrivalZone = "",
                originIata = "KRK",
                destinationIata = "WAW",
                dateOnly = true
            )
        )
        val facts = airportPassportFacts("KRK", flights)
        assertEquals(null, facts.personalOrdinal)
    }

    private fun flight(id: String, origin: String, destination: String, departure: String) = SavedFlightOption(
        id = id,
        flightNumber = id,
        routeLabel = "$origin → $destination",
        status = "COMPLETED",
        departureZone = "",
        arrivalZone = "",
        originIata = origin,
        destinationIata = destination,
        scheduledDepartureLocal = departure,
        scheduledArrivalLocal = departure
    )
}

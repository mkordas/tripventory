package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.AirportVisitKind
import io.tripventory.shared.domain.SavedFlightFilter
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        assertFalse(airportPassportUsesTwoColumns(390f, 1f, hasCompanionCards = true))
        assertFalse(airportPassportUsesTwoColumns(839f, 1f, hasCompanionCards = true))
        assertTrue(airportPassportUsesTwoColumns(840f, 1f, hasCompanionCards = true))
        assertFalse(airportPassportUsesTwoColumns(1000f, 2f, hasCompanionCards = true))
        assertTrue(airportPassportUsesTwoColumns(1680f, 2f, hasCompanionCards = true))
        assertFalse(airportPassportUsesTwoColumns(1440f, 1f, hasCompanionCards = false))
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
            flight("f1", "FRA", "KRK", "2020-02-29T23:00")
                .copy(scheduledArrivalLocal = "2020-03-01T01:00"),
            flight("f2", "FRA", "KRK", "2021-04-05T10:00")
        )
        val facts = airportPassportFacts("KRK", flights)
        assertEquals(LocalDate.parse("2020-03-01"), facts.firstVisitOn)
        assertEquals(LocalDate.parse("2021-04-05"), facts.latestVisitOn)
        assertEquals(2, facts.personalOrdinal)
    }

    @Test
    fun `large unsorted flight history preserves earliest and latest airport dates`() {
        val flights = List(4_998) { index -> flight("repeated-$index", "FRA", "KRK", "2021-01-15T10:00") } +
            flight("latest", "KRK", "FRA", "2025-02-20T08:00") +
            flight("first", "FRA", "KRK", "2020-02-29T23:00")
                .copy(scheduledArrivalLocal = "2020-03-01T01:00")

        val facts = airportPassportFacts("KRK", flights)
        assertEquals(LocalDate.parse("2020-03-01"), facts.firstVisitOn)
        assertEquals(LocalDate.parse("2025-02-20"), facts.latestVisitOn)
        assertEquals(2, facts.personalOrdinal)
    }

    @Test
    fun `same-day first airport touches without a unique date omit the ordinal`() {
        val flights = listOf(flight("f1", "FRA", "KRK", "2020-03-01T08:00"))
        val facts = airportPassportFacts("KRK", flights)
        assertEquals(LocalDate.parse("2020-03-01"), facts.firstVisitOn)
        assertNull(facts.personalOrdinal)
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

    @Test
    fun `planned and cancelled flights do not become airport visits`() {
        val flights = listOf(
            flight("f1", "WAW", "KRK", "2020-03-01T08:00", status = "PLANNED"),
            flight("f2", "WAW", "KRK", "2021-03-01T08:00", status = "CANCELLED")
        )
        val facts = airportPassportFacts("KRK", flights)
        assertEquals(null, facts.firstVisitOn)
        assertEquals(null, facts.latestVisitOn)
        assertEquals(null, facts.personalOrdinal)
    }

    @Test
    fun `partial history suppresses the personal ordinal`() {
        val flights = listOf(flight("f1", "WAW", "KRK", "2020-03-01T08:00"))
        val facts = airportPassportFacts("KRK", flights, historyComplete = false)
        assertEquals(LocalDate.parse("2020-03-01"), facts.firstVisitOn)
        assertEquals(null, facts.personalOrdinal)
    }

    @Test
    fun `visit-kind chips open only counted take-offs, stays and transits`() {
        val flights = listOf(
            flight("f1", "KRK", "FRA", "2020-03-01T08:00", departureInstant = "2020-03-01T08:00:00Z", arrivalInstant = "2020-03-01T09:00:00Z"),
            flight("f2", "FRA", "KRK", "2020-03-01T10:00", departureInstant = "2020-03-01T10:00:00Z", arrivalInstant = "2020-03-01T12:00:00Z"),
            flight("f3", "KRK", "WAW", "2020-03-01T14:00", departureInstant = "2020-03-01T14:00:00Z", arrivalInstant = "2020-03-01T15:00:00Z", status = "PLANNED")
        )
        val counted = setOf("COMPLETED", "DIVERTED")
        assertEquals(
            listOf("f1"),
            SavedFlightFilter(to = "FRA", statuses = counted, airportVisitKind = AirportVisitKind.TRANSIT).apply(flights).map { it.id }
        )
        assertEquals(
            listOf("f2"),
            SavedFlightFilter(to = "KRK", statuses = counted, airportVisitKind = AirportVisitKind.STAY).apply(flights).map { it.id }
        )
        assertEquals(
            listOf("f1"),
            SavedFlightFilter(from = "KRK", statuses = counted).apply(flights).map { it.id }
        )
    }

    @Test
    fun `transit finds later completed departure after an earlier departure from the same airport`() {
        val flights = listOf(
            flight("early", "KRK", "FRA", "2020-03-01T08:00", departureInstant = "2020-03-01T08:00:00Z"),
            flight("landing", "FRA", "KRK", "2020-03-01T10:00", departureInstant = "2020-03-01T10:00:00Z", arrivalInstant = "2020-03-01T12:00:00Z"),
            flight("onward", "KRK", "WAW", "2020-03-01T14:00", departureInstant = "2020-03-01T14:00:00Z")
        )
        val filter = SavedFlightFilter(to = "KRK", airportVisitKind = AirportVisitKind.TRANSIT)
        assertEquals(listOf("landing"), filter.apply(flights).map { it.id })
        val tooLate = flights.last().copy(scheduledDepartureInstant = "2020-03-01T18:00:00Z")
        assertEquals(emptyList(), filter.apply(flights.dropLast(1) + tooLate).map { it.id })
    }

    @Test
    fun `unavailable weather has no compact strip text`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        assertNull(airportPassportWeatherLine(null, strings))
        assertEquals(
            "Weather now: 4°C · Cloudy · wind 12 km/h",
            airportPassportWeatherLine(AirportWeather(4.0, 12.0, UiTextAviation.WEATHER_CLOUDY), strings)
        )
    }

    private fun flight(
        id: String,
        origin: String,
        destination: String,
        departure: String,
        status: String = "COMPLETED",
        departureInstant: String? = null,
        arrivalInstant: String? = null
    ) = SavedFlightOption(
        id = id,
        flightNumber = id,
        routeLabel = "$origin → $destination",
        status = status,
        departureZone = "",
        arrivalZone = "",
        originIata = origin,
        destinationIata = destination,
        scheduledDepartureLocal = departure,
        scheduledArrivalLocal = departure,
        scheduledDepartureInstant = departureInstant,
        scheduledArrivalInstant = arrivalInstant
    )
}

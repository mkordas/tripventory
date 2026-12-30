package io.tripventory.shared.domain.wrapped

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedExtraSlidesTest {
    private val airports = listOf(
        WrappedAirport("LHR", "London Heathrow", "London", "United Kingdom", 51.47, -0.45),
        WrappedAirport("SYD", "Sydney", "Sydney", "Australia", -33.94, 151.18),
        WrappedAirport("JFK", "New York JFK", "New York", "United States", 40.64, -73.78),
        WrappedAirport("GRU", "Sao Paulo", "Sao Paulo", "Brazil", -23.43, -46.47),
        WrappedAirport("DXB", "Dubai", "Dubai", "United Arab Emirates", 25.25, 55.36),
        WrappedAirport("NBO", "Nairobi", "Nairobi", "Kenya", -1.32, 36.93)
    )
    private fun f(year: Int, month: Int, from: String, to: String, km: Double?, airline: String? = "BA", type: String? = "A320") =
        WrappedFlight(year, month, from, to, airline = airline, aircraftType = type, distanceKm = km)

    private val flights = listOf(
        f(2024, 1, "LHR", "JFK", 5500.0), f(2024, 7, "JFK", "LHR", 5500.0), f(2025, 7, "LHR", "DXB", 5500.0, "EK", "A388"),
        f(2025, 7, "DXB", "NBO", 3500.0, "EK", "B77W"), f(2025, 7, "NBO", "DXB", 3500.0), f(2025, 12, "DXB", "SYD", 12000.0, "EK", "A388"),
        f(2025, 12, "SYD", "DXB", 12000.0, "EK", "A388"), f(2025, 3, "LHR", "GRU", 9500.0), f(2025, 4, "GRU", "LHR", 9500.0)
    )
    private val input = WrappedInput(flights, airports)

    private fun deck(year: Int?) = WrappedDeckBuilder.build(input, year)
    private fun WrappedSlide.line(key: String) = lines.firstOrNull { it.labelKey == key }

    @Test fun everySlideKindIsCounted() {
        assertEquals(56, WrappedSlideKind.entries.size)
        assertEquals(listOf(WrappedSlideKind.EXPLORE, WrappedSlideKind.STAMP_SHEET), WrappedSlideKind.entries.takeLast(2))
    }

    @Test fun yearOnYearComparesWithThePreviousYearOnly() {
        val annual2025 = WrappedAnnualInput(
            period = 2025,
            flights = 7,
            countries = 4,
            newCountries = 2,
            newAirports = 3,
            comparison = WrappedAnnualComparison(
                from = "2025-01-01..2025-12-31",
                to = "2024-01-01..2024-12-31",
                countries = 2,
                newCountries = 1,
                flights = 5,
                newAirports = 1,
                noEarlierRecords = false
            )
        )
        val annual2024 = WrappedAnnualInput(
            period = 2024,
            flights = 2,
            comparison = WrappedAnnualComparison(
                from = "2024-01-01..2024-12-31",
                to = "2023-01-01..2023-12-31",
                countries = 0,
                newCountries = 0,
                flights = 0,
                newAirports = 0,
                noEarlierRecords = true
            )
        )
        val annualDeck = WrappedDeckBuilder.build(input.copy(annualByYear = mapOf(2025 to annual2025, 2024 to annual2024)), 2025)
        val slide = annualDeck.first { it.kind == WrappedSlideKind.YEAR_VS_LAST }
        // 7 flights in 2025 against 2 in 2024.
        assertEquals(WrappedValue.Text("+250%"), slide.lines.first().value)
        assertEquals(WrappedValue.Counted(2, "wrapped.note.year_before"), slide.line("wrapped.line.flights")!!.notes.single().value)
        assertTrue(!slide.timedFlightSubset)
        assertTrue(WrappedDeckBuilder.build(input.copy(annualByYear = mapOf(2024 to annual2024)), 2024).none { it.kind == WrappedSlideKind.YEAR_VS_LAST }, "no earlier records")
        assertTrue(deck(null).none { it.kind == WrappedSlideKind.YEAR_VS_LAST }, "lifetime deck has no previous year")
    }

    @Test fun travelSeasonsAreOnlyInTheLifetimeDeck() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.MONTH_PATTERN }
        assertEquals(12, slide.chart.size)
        assertEquals(WrappedValue.Month(7), slide.lines.first().value) // July has 3 flights
        assertEquals(WrappedValue.Month(1), slide.line("wrapped.line.quiet_month")!!.value)
        assertTrue(deck(2025).none { it.kind == WrappedSlideKind.MONTH_PATTERN })
    }

    @Test fun flightLengthsBucketBySizeAndKeepTheirLabelsWhenDatesAreHidden() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.FLIGHT_LENGTHS }
        assertEquals(listOf(0L, 2L, 3L, 4L), slide.chart.map { it.value })
        val hidden = WrappedRedaction(hideDates = true).apply(slide)
        assertTrue(hidden.chart.all { it.label is WrappedValue.TextKey }, "categories are not dates")
        assertTrue(WrappedDeckBuilder.build(WrappedInput(flights.take(4), airports)).none { it.kind == WrappedSlideKind.FLIGHT_LENGTHS }, "needs five measured flights")
    }

    @Test fun longestFlightsAreDistinctRoutesByDistance() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.TOP_LONGEST }
        assertEquals(listOf("DXB → SYD", "SYD → DXB", "GRU → LHR", "LHR → GRU", "JFK → LHR"), slide.ranking.map { it.name })
        assertEquals(12000L, slide.ranking.first().count)
    }

    @Test fun landingsByCountryCountArrivalsOnly() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.TOP_COUNTRIES }
        assertEquals("United Arab Emirates", slide.ranking.first().name)
        assertEquals(3L, slide.ranking.first().count)
        assertEquals(WrappedValue.Count(6), slide.lines.single().value)
    }

    @Test fun aroundTheGlobeCountsHemispheresAndEquatorCrossings() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.AROUND_THE_GLOBE }
        // DXB-NBO, NBO-DXB, DXB-SYD, SYD-DXB, LHR-GRU, GRU-LHR cross the equator.
        assertEquals(WrappedValue.Count(6), slide.line("wrapped.line.equator_crossings")!!.value)
        assertEquals(WrappedValue.Count(3), slide.line("wrapped.line.hemi_north")!!.value)
        assertEquals(WrappedValue.Count(3), slide.line("wrapped.line.hemi_south")!!.value)
        assertNotNull(slide.line("wrapped.line.ns_reach"))
        val oneSided = WrappedInput(listOf(f(2025, 1, "LHR", "JFK", 5500.0), f(2025, 2, "JFK", "DXB", 11000.0), f(2025, 3, "DXB", "LHR", 5500.0)), airports)
        // All northern, but both east and west of Greenwich: still a globe card, without equator crossings.
        val east = WrappedDeckBuilder.build(oneSided).first { it.kind == WrappedSlideKind.AROUND_THE_GLOBE }
        assertNull(east.line("wrapped.line.equator_crossings"))
        assertNull(east.line("wrapped.line.hemi_south"))
    }

    @Test fun habitsAreSharesNotNames() {
        val slide = deck(null).first { it.kind == WrappedSlideKind.HABITS }
        assertTrue(slide.lines.all { it.value is WrappedValue.Percent || it.value is WrappedValue.Count })
        // BA flies 5 of the 9 flights, EK 4: the top airline share is 56%.
        assertEquals(WrappedValue.Percent(56), slide.line("wrapped.line.habit_airline")!!.value)
        assertNull(slide.line("wrapped.line.habit_route"), "no route flown twice")
    }

    @Test fun everyNewSlideSurvivesNumbersOnly() {
        val slides = WrappedDeckBuilder.build(input, null, WrappedRedaction(numbersOnly = true))
        assertTrue(slides.any { it.kind == WrappedSlideKind.TOP_COUNTRIES && it.ranking.all { r -> r.name == null } })
    }
}

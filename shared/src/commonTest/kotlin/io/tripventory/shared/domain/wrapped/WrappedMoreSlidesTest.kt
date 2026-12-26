package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedMoreSlidesTest {
    private val airports = listOf(
        WrappedAirport("LHR", "London Heathrow", "London", "United Kingdom", 51.47, -0.45),
        WrappedAirport("SYD", "Sydney", "Sydney", "Australia", -33.94, 151.18),
        WrappedAirport("JFK", "New York JFK", "New York", "United States", 40.64, -73.78),
        WrappedAirport("GRU", "Sao Paulo", "Sao Paulo", "Brazil", -23.43, -46.47),
        WrappedAirport("DXB", "Dubai", "Dubai", "United Arab Emirates", 25.25, 55.36),
        WrappedAirport("NBO", "Nairobi", "Nairobi", "Kenya", -1.32, 36.93)
    )
    private fun f(year: Int, month: Int, from: String, to: String, km: Double, reg: String? = null) =
        WrappedFlight(year, month, from, to, registration = reg, distanceKm = km)
    private val flights = listOf(
        f(2024, 1, "LHR", "JFK", 5500.0, "G-A"), f(2024, 7, "JFK", "LHR", 5500.0, "G-A"), f(2025, 7, "LHR", "DXB", 5500.0, "G-B"),
        f(2025, 7, "DXB", "NBO", 3500.0, "G-C"), f(2025, 8, "NBO", "DXB", 3500.0, "G-D"), f(2025, 12, "DXB", "SYD", 12000.0),
        f(2025, 12, "SYD", "DXB", 12000.0), f(2025, 3, "LHR", "GRU", 9500.0), f(2025, 4, "GRU", "LHR", 9500.0)
    )
    private val places = listOf(
        WrappedPlace("a", "Mont Blanc", 2025, 7, 45.83, 6.86, 4806, RarityTier.EPIC), WrappedPlace("a", "Mont Blanc", 2024, 7, 45.83, 6.86, 4806, RarityTier.EPIC),
        WrappedPlace("b", "Teide", 2025, 3, 28.27, -16.64, 3715, RarityTier.RARE), WrappedPlace("b", "Teide", 2025, 8, 28.27, -16.64, 3715, RarityTier.RARE),
        WrappedPlace("c", "Torres", 2025, 3, -51.0, -73.0, 2884, RarityTier.LEGENDARY), WrappedPlace("c", "Torres", 2024, 8, -51.0, -73.0, 2884, RarityTier.LEGENDARY),
        WrappedPlace("d", "Big Ben", 2024, 1, 51.5, -0.12, null, RarityTier.COMMON)
    )
    private val sights = (1..12).map { i ->
        val seen = i in setOf(1, 3, 5, 7)
        WrappedSight("S$i", "C$i", i, seen, if (i == 1) 8848 else if (i == 3) 4000 else null, if (i == 1) 28.0 else if (i == 3) 45.0 else if (i == 5) -33.0 else 10.0, 10.0 * i)
    }
    private val trips = listOf(
        WrappedTrip("Alps", "CAR", 2025, 7, 5, 1200.0, listOf("Austria", "Italy"), 1),
        WrappedTrip("Balkans", "TRAIN", 2025, 9, 3, 800.0, listOf("Serbia", "Italy"), 0),
        WrappedTrip("Baltics", "CAR", 2024, 8, 7, 1500.0, listOf("Latvia", "Estonia", "Lithuania"), 2)
    )
    private val countries = listOf(
        WrappedCountry("Japan", "2025-05-02", 36.0, 138.0, 30_000_000, 125_000_000),
        WrappedCountry("Iceland", "2024-09-10", 64.9, -18.5, 2_000_000, 380_000),
        WrappedCountry("Tuvalu", "2019-02-03", -8.5, 179.0, 3_000, 11_000),
        WrappedCountry("Faroe Islands", null, 62.0, -6.8, null, 54_000, dependent = true)
    )
    private val sets = listOf(
        WrappedSetProgress("a", "ta", 5, 10, null), WrappedSetProgress("b", "tb", 9, 10, null), WrappedSetProgress("c", "tc", 10, 10, null),
        WrappedSetProgress("d", "td", 0, 10, null), WrappedSetProgress("e", "te", 3, 20, null)
    )
    private val input = WrappedInput(
        flights, airports, countries = countries, countriesTotal = 10, places = places, sights = sights, trips = trips,
        setProgress = sets, trophies = 4, score = WrappedScore(30, 12, 42)
    )

    private fun deck(year: Int? = null) = WrappedDeckBuilder.build(input, year)
    private fun WrappedSlide.line(key: String) = lines.firstOrNull { it.labelKey == key }
    private fun kind(k: WrappedSlideKind, year: Int? = null) = deck(year).first { it.kind == k }

    @Test fun lifetimeDeckHasAllThirtyAdditionalKinds() {
        val expected = WrappedSlideKind.entries
            .slice(WrappedSlideKind.COUNTRY_TALLY.ordinal..WrappedSlideKind.REPEAT_AIRCRAFT.ordinal).toSet()
        assertEquals(30, expected.size)
        val missing = expected - deck().map { it.kind }.toSet()
        assertTrue(missing.isEmpty(), "missing: $missing")
    }

    @Test fun countryCards() {
        assertEquals(WrappedValue.Progress(4, 10), kind(WrappedSlideKind.COUNTRY_TALLY).lines.first().value)
        assertEquals(WrappedValue.Count(1), kind(WrappedSlideKind.COUNTRY_TALLY).line("wrapped.line.territories_visited")!!.value)
        val edges = kind(WrappedSlideKind.COUNTRY_EXTREMES)
        assertEquals(WrappedValue.Text("Iceland"), edges.line("wrapped.line.northernmost_country")!!.value)
        assertEquals(WrappedValue.Text("Tuvalu"), edges.line("wrapped.line.southernmost_country")!!.value)
        assertEquals(WrappedValue.Text("Japan"), kind(WrappedSlideKind.RECENT_COUNTRIES).lines.first().value)
        val rare = kind(WrappedSlideKind.RAREST_COUNTRIES)
        assertEquals("Tuvalu", rare.ranking.first().name)
        assertEquals(WrappedValue.Count(3000), rare.lines.first().value)
        val people = kind(WrappedSlideKind.POPULATION_REACH)
        assertEquals(WrappedValue.Text("Japan"), people.line("wrapped.line.biggest_country_pop")!!.value)
        assertEquals(WrappedValue.Text("Tuvalu"), people.line("wrapped.line.smallest_country_pop")!!.value)
    }

    @Test fun placeCardsAreVisitBased() {
        val lm = kind(WrappedSlideKind.LANDMARKS)
        assertEquals(WrappedValue.Count(4), lm.lines.first().value)
        assertEquals(WrappedValue.Count(7), lm.line("wrapped.line.place_visits")!!.value)
        assertEquals(WrappedValue.Text("Mont Blanc"), lm.line("wrapped.line.highest_place")!!.value)
        assertEquals(listOf("Mont Blanc", "Teide", "Torres"), kind(WrappedSlideKind.HIGHEST_PLACES).ranking.map { it.name })
        assertEquals(listOf("Torres", "Mont Blanc", "Teide"), kind(WrappedSlideKind.HIDDEN_GEMS).ranking.map { it.name })
        assertEquals(listOf("Mont Blanc", "Teide", "Torres"), kind(WrappedSlideKind.MOST_REVISITED).ranking.map { it.name })
        val timeline = kind(WrappedSlideKind.PLACES_TIMELINE)
        assertEquals(listOf(3L, 4L), timeline.chart.map { it.value })
    }

    @Test fun sightCardsUseTheCatalogueRank() {
        assertEquals(WrappedValue.Progress(4, 12), kind(WrappedSlideKind.SIGHTS_PROGRESS).lines.first().value)
        assertEquals(listOf("S1", "S3", "S5", "S7"), kind(WrappedSlideKind.TOP_SIGHTS_SEEN).ranking.map { it.name })
        assertEquals(WrappedValue.Counted(8848, "wrapped.note.metres"), kind(WrappedSlideKind.SIGHT_EXTREMES).lines.first().value)
    }

    @Test fun tripCards() {
        val overview = kind(WrappedSlideKind.ROAD_TRIPS_OVERVIEW)
        assertEquals(WrappedValue.Count(3), overview.lines.first().value)
        assertEquals(WrappedValue.Kilometres(3500), overview.line("wrapped.line.road_km")!!.value)
        assertEquals(WrappedValue.Count(6), overview.line("wrapped.line.road_countries")!!.value)
        assertEquals(listOf("Baltics", "Alps", "Balkans"), kind(WrappedSlideKind.LONGEST_TRIPS).ranking.map { it.name })
        assertEquals(WrappedValue.TextKey("mode.car"), kind(WrappedSlideKind.TRAVEL_MODES).line("wrapped.line.top_mode")!!.value)
        assertEquals("Italy", kind(WrappedSlideKind.ROAD_COUNTRIES).ranking.first().name)
        assertEquals(WrappedValue.Count(3), kind(WrappedSlideKind.ROAD_FIRSTS).lines.first().value)
        val pace = kind(WrappedSlideKind.ROAD_PACE)
        assertEquals(WrappedValue.Counted(15, "wrapped.note.days"), pace.lines.first().value)
        assertEquals(WrappedValue.Kilometres(233), pace.line("wrapped.line.km_per_day")!!.value)
        assertEquals(WrappedValue.Kilometres(70000), kind(WrappedSlideKind.JOURNEYS_TOTAL).lines.first().value)
        assertNotNull(kind(WrappedSlideKind.ALL_IN_ONE))
    }

    @Test fun aYearDeckKeepsOnlyThatYearsTripsAndDropsLifetimeOnlyCards() {
        val kinds2025 = deck(2025).map { it.kind }
        assertEquals(WrappedValue.Count(2), kind(WrappedSlideKind.ROAD_TRIPS_OVERVIEW, 2025).lines.first().value)
        listOf(WrappedSlideKind.COUNTRY_TALLY, WrappedSlideKind.TROPHY_CABINET, WrappedSlideKind.SIGHTS_PROGRESS, WrappedSlideKind.EXPLORER_SCORE).forEach {
            assertTrue(it !in kinds2025, "$it is lifetime only")
        }
    }

    @Test fun streakAndTrophies() {
        val streak = kind(WrappedSlideKind.TRAVEL_STREAK)
        assertEquals(WrappedValue.Counted(3, "wrapped.note.months"), streak.lines.first().value)
        assertEquals(WrappedValue.Counted(6, "wrapped.note.months"), streak.line("wrapped.line.longest_pause")!!.value)
        val cabinet = kind(WrappedSlideKind.TROPHY_CABINET)
        assertEquals(WrappedValue.Count(4), cabinet.lines.first().value)
        assertEquals(WrappedValue.Count(1), cabinet.line("wrapped.line.sets_complete")!!.value)
        val closest = kind(WrappedSlideKind.CLOSEST_SETS)
        assertEquals(listOf("tb", "ta", "te"), closest.ranking.map { it.nameKey })
        assertEquals(3, kind(WrappedSlideKind.EXPLORER_SCORE).lines.size)
        val hidden = WrappedRedaction(numbersOnly = true).apply(closest)
        assertTrue(hidden.ranking.all { it.nameKey == null && it.name == null })
    }

    @Test fun flightGeometryCards() {
        assertEquals(9L, kind(WrappedSlideKind.COMPASS).chart.sumOf { it.value })
        val far = kind(WrappedSlideKind.FARTHEST_APART)
        assertEquals(setOf("London Heathrow", "Sydney"), setOf((far.line("wrapped.line.far_a")!!.value as WrappedValue.Text).value, (far.line("wrapped.line.far_b")!!.value as WrappedValue.Text).value))
        assertEquals(5, kind(WrappedSlideKind.AIRPORTS_BY_COUNTRY).ranking.size)
        val both = kind(WrappedSlideKind.ROUND_TRIPS)
        assertEquals(WrappedValue.Count(4), both.lines.first().value)
        assertEquals(WrappedValue.Text("DXB ↔ NBO"), both.line("wrapped.line.top_pair")!!.value)
        assertEquals(WrappedValue.Count(1), kind(WrappedSlideKind.REPEAT_AIRCRAFT).lines.first().value)
        assertNull(WrappedDeckBuilder.build(WrappedInput(flights.take(2), airports)).firstOrNull { it.kind == WrappedSlideKind.REPEAT_AIRCRAFT })
    }
}

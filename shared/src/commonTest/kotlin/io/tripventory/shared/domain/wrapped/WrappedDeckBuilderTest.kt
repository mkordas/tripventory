package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedDeckBuilderTest {
    private val airports = listOf(
        WrappedAirport("LHR", "London Heathrow", "London", "United Kingdom", 51.47, -0.45, RarityTier.COMMON),
        WrappedAirport("FAE", "Vágar", "Vágar", "Faroe Islands", 62.06, -7.28, RarityTier.EPIC),
        WrappedAirport("SKG", "Thessaloniki"),
        WrappedAirport("SXM", "Princess Juliana", "Philipsburg", "Sint Maarten", 18.04, -63.11, RarityTier.LEGENDARY),
        WrappedAirport("KAI", "Kai Tak", tier = null, vaulted = true)
    )
    private val flights = listOf(
        WrappedFlight(2025, 3, "LHR", "FAE", "BA123", "G-ABCD", "BA", "A320", RarityTier.COMMON, 1000.0),
        WrappedFlight(2025, 3, "FAE", "LHR", "BA124", "G-ABCD", "BA", "A320", RarityTier.COMMON, 1000.0),
        WrappedFlight(2024, 7, "LHR", "SXM", "BA9", "G-XLEA", "VS", "B744", RarityTier.EPIC, 6500.0)
    )
    private val input = WrappedInput(
        flights, airports, countriesVisited = 12,
        sets = listOf(WrappedSetProgress("unesco", "t.unesco", 5, 10, RarityTier.RARE), WrappedSetProgress("un193", "t.un", 12, 193, null)),
        collectibles = listOf(
            WrappedCollectible("b", WrappedDomain.AIRPORT, RarityTier.LEGENDARY, name = "Sint Maarten", detail = "Philipsburg"),
            WrappedCollectible("a", WrappedDomain.AIRPORT, RarityTier.EPIC, name = "Common-ish"),
            WrappedCollectible("c", WrappedDomain.AIRPORT, null, vaulted = true, name = "Kai Tak"),
            WrappedCollectible("d", WrappedDomain.LANDMARK, RarityTier.MYTHIC, titleKey = "k.d")
        )
    )

    private fun WrappedSlide.line(key: String) = lines.firstOrNull { it.labelKey == key }

    @Test fun sameInputGivesSameSlides() = assertEquals(WrappedDeckBuilder.build(input, 2025), WrappedDeckBuilder.build(input, 2025))

    @Test fun yearDeckOnlyCountsThatYear() {
        val passport = WrappedDeckBuilder.build(input, 2025).first()
        assertEquals(WrappedSlideKind.YEAR_PASSPORT, passport.kind)
        assertEquals(WrappedValue.Count(2), passport.line("wrapped.line.flights")!!.value)
        assertEquals(WrappedValue.Kilometres(2000), passport.line("wrapped.line.distance")!!.value)
        assertEquals(WrappedValue.Count(2), passport.line("wrapped.line.airports")!!.value)
        assertNull(passport.line("wrapped.line.countries"), "lifetime-only: unknown per year, never invented")
        assertEquals(WrappedValue.Month(3, null), passport.line("wrapped.line.busiest_month")!!.value)
    }

    @Test fun passportIsFullOfPlainFacts() {
        val p = WrappedDeckBuilder.build(input).first()
        assertEquals(WrappedSlideKind.LIFETIME_PASSPORT, p.kind)
        assertEquals(WrappedValue.Count(12), p.line("wrapped.line.countries")!!.value)
        assertEquals(WrappedValue.Count(3), p.line("wrapped.line.airport_countries")!!.value)
        assertEquals(WrappedValue.Count(2), p.line("wrapped.line.airlines")!!.value)
        assertEquals(WrappedValue.Text("LHR → SXM"), p.line("wrapped.line.longest_flight")!!.value)
        assertEquals(
            listOf(WrappedValue.Kilometres(6500), WrappedValue.Text("BA9")),
            p.line("wrapped.line.longest_flight")!!.notes.map { it.value }, "distance and flight number sit on the tile of the flight"
        )
        assertEquals(WrappedValue.Text("FAE → LHR"), p.line("wrapped.line.shortest_flight")!!.value)
        assertEquals(WrappedValue.Month(3, 2025), p.line("wrapped.line.busiest_month")!!.value)
        assertEquals(WrappedValue.Text("London Heathrow"), p.line("wrapped.line.most_visited_airport")!!.value)
        assertEquals(WrappedValue.Counted(3, "wrapped.note.visits"), p.line("wrapped.line.most_visited_airport")!!.notes.single().value)
        assertEquals("Philipsburg, Sint Maarten", p.line("wrapped.line.rarest_airport")!!.detail)
        assertTrue((p.line("wrapped.line.earth_laps")!!.value as WrappedValue.Decimal).value in 0.2..0.22)
    }

    @Test fun noTierWordingIsEverProduced() {
        val deck = WrappedDeckBuilder.build(input)
        val keys = deck.flatMap { it.lines + listOfNotNull(it.subject) }.map { it.labelKey }
        assertTrue(keys.none { "tier" in it || "epic" in it || "mythic" in it || "legendary" in it }, keys.toString())
    }

    @Test fun emptyInputBuildsNothing() = assertTrue(WrappedDeckBuilder.build(WrappedInput()).isEmpty())

    @Test fun unknownDistanceIsSkippedNotZero() {
        val p = WrappedDeckBuilder.build(WrappedInput(flights = listOf(WrappedFlight(2025, 1, "AAA", "BBB"))), 2025).first()
        assertNull(p.line("wrapped.line.distance"))
        assertNull(p.line("wrapped.line.longest_flight"))
        assertNull(p.line("wrapped.line.top_route"), "a single flight is not a favourite route")
    }

    @Test fun airportCollectorHasExtremesAndRarest() {
        val slide = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.AIRPORT_COLLECTOR }
        assertEquals(WrappedValue.Count(3), slide.line("wrapped.line.airports")!!.value)
        assertEquals(WrappedValue.Text("Vágar"), slide.line("wrapped.line.northernmost")!!.value)
        assertEquals(WrappedValue.Text("Princess Juliana"), slide.line("wrapped.line.southernmost")!!.value)
        assertEquals(WrappedValue.Text("Princess Juliana"), slide.line("wrapped.line.rarest_airport")!!.value)
        assertNull(slide.line("wrapped.line.closed_airports"))
    }

    @Test fun fleetRecapPicksTopAndRarest() {
        val slide = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.FLEET_RECAP }
        assertEquals(WrappedValue.Count(2), slide.line("wrapped.line.aircraft_types")!!.value)
        assertEquals(WrappedValue.Text("A320"), slide.line("wrapped.line.top_aircraft")!!.value)
        assertEquals(WrappedValue.Text("B744"), slide.line("wrapped.line.rarest_aircraft")!!.value)
        assertEquals(WrappedValue.Text("BA"), slide.line("wrapped.line.top_airline")!!.value)
        assertEquals(WrappedValue.Text("G-ABCD"), slide.line("wrapped.line.top_tail")!!.value)
    }

    @Test fun milestonesNeedAnUnlockedTrophyAndShowPercentAndName() {
        val m = WrappedDeckBuilder.build(input).filter { it.kind == WrappedSlideKind.WORLD_SET_MILESTONE }.single()
        assertEquals(WrappedValue.Progress(5, 10), m.lines.first().value)
        assertEquals(WrappedValue.Percent(50), m.line("wrapped.line.set_percent")!!.value)
        assertEquals(WrappedValue.TextKey("wrapped.set.unesco"), m.subject!!.value)
    }

    @Test fun collectorCardsOnlyForRareAndClosedAndNeverInAYearDeck() {
        val cards = WrappedDeckBuilder.build(input).filter { it.kind == WrappedSlideKind.COLLECTOR_CARD }
        assertEquals(3, cards.size)
        assertTrue(cards.first().vaulted, "closed first")
        assertEquals(WrappedValue.TextKey("k.d"), cards[1].subject!!.value)
        assertEquals("Philipsburg", cards[2].subject!!.detail)
        assertTrue(WrappedDeckBuilder.build(input, 2025).none { it.kind == WrappedSlideKind.COLLECTOR_CARD || it.kind == WrappedSlideKind.WORLD_SET_MILESTONE })
    }

    @Test fun hideDatesRemovesYearAndKeepsTheFlightCountOfTheBusiestMonth() {
        val p = WrappedDeckBuilder.build(input, 2025, WrappedRedaction(hideDates = true)).first()
        assertNull(p.line("wrapped.line.year"))
        assertEquals(WrappedValue.Counted(2, "wrapped.note.flights"), p.line("wrapped.line.busiest_month")!!.value)
        assertEquals(WrappedValue.Count(2), p.line("wrapped.line.flights")!!.value)
    }

    @Test fun hideFlightNumbersRemovesFlightNumbersAndTails() {
        val deck = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(hideFlightNumbers = true))
        assertTrue(deck.flatMap { it.lines }.none { it.kind == WrappedLineKind.FLIGHT_NUMBER })
        assertTrue(deck.flatMap { it.lines }.flatMap { it.notes }.none { it.kind == WrappedLineKind.FLIGHT_NUMBER })
        assertTrue(deck.flatMap { it.lines }.any { it.kind == WrappedLineKind.NAME })
    }

    @Test fun numbersOnlyKeepsFiguresAndTheKindOfCard() {
        val deck = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(numbersOnly = true))
        assertTrue(deck.flatMap { it.lines }.all { it.kind == WrappedLineKind.FIGURE })
        assertTrue(deck.flatMap { it.lines }.flatMap { it.notes }.all { it.kind == WrappedLineKind.FIGURE })
        assertTrue(deck.all { it.subject == null })
        val longest = deck.first().lines.first { it.labelKey == "wrapped.line.longest_flight" }
        assertEquals(WrappedValue.Kilometres(6500), longest.value, "the distance takes the place of the hidden route")
        val card = deck.first { it.kind == WrappedSlideKind.COLLECTOR_CARD }
        assertEquals(WrappedDomain.AIRPORT, card.domain, "the card still says what it is")
    }

    @Test fun distanceInPerspective() {
        val d = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.DISTANCE }
        assertEquals(WrappedValue.Kilometres(8500), d.line("wrapped.line.distance")!!.value)
        assertEquals(WrappedValue.Kilometres(2833), d.line("wrapped.line.avg_flight")!!.value)
        assertTrue((d.line("wrapped.line.moon_trips")!!.value as WrappedValue.Decimal).value in 0.02..0.03)
    }

    @Test fun rankingsNeedEnoughVarietyAndAreSorted() {
        val routes = (1..4).flatMap { i -> List(i) { WrappedFlight(2025, 1, "A$i", "B$i") } }
        val deck = WrappedDeckBuilder.build(WrappedInput(flights = routes))
        val top = deck.first { it.kind == WrappedSlideKind.TOP_ROUTES }
        assertEquals(listOf("A4 → B4", "A3 → B3", "A2 → B2", "A1 → B1"), top.ranking.map { it.name })
        assertEquals(4, (top.lines.single().value as WrappedValue.Count).value)
        assertTrue(WrappedDeckBuilder.build(WrappedInput(flights = flights.take(2))).none { it.kind == WrappedSlideKind.TOP_ROUTES }, "two routes are not a ranking")
    }

    @Test fun yearDeckHasAMonthChartAndLifetimeAYearChart() {
        val month = WrappedDeckBuilder.build(input, 2025).first { it.kind == WrappedSlideKind.FLIGHTS_BY_MONTH }
        assertEquals(12, month.chart.size)
        assertEquals(2L, month.chart[2].value)
        val year = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.FLIGHTS_BY_YEAR }
        assertEquals(listOf(2024, 2025), year.chart.map { (it.label as WrappedValue.Year).value })
        assertEquals(WrappedValue.Count(2), year.line("wrapped.line.years_flying")!!.value)
    }

    @Test fun redactionBlanksRankingNamesAndChartLabels() {
        val routes = (1..4).flatMap { i -> List(i) { WrappedFlight(2025, 1 + i, "A$i", "B$i") } }
        val deck = WrappedDeckBuilder.build(WrappedInput(flights = routes), redaction = WrappedRedaction(numbersOnly = true))
        assertTrue(deck.first { it.kind == WrappedSlideKind.TOP_ROUTES }.ranking.all { it.name == null && it.count > 0 })
        assertTrue(deck.first { it.kind == WrappedSlideKind.LIFETIME_PASSPORT || it.kind == WrappedSlideKind.YEAR_PASSPORT }.lines.isNotEmpty())
    }

    @Test fun milestoneHasANextGoal() {
        val m = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.WORLD_SET_MILESTONE }
        assertEquals(WrappedValue.Count(8), m.line("wrapped.line.set_next")!!.value)
        assertEquals(WrappedValue.Counted(3, "wrapped.note.to_go"), m.line("wrapped.line.set_next")!!.notes.single().value)
    }

    @Test fun formatsHaveTheRequestedSizes() {
        assertEquals(1080 to 1920, WrappedFormat.STORY_9_16.widthPx to WrappedFormat.STORY_9_16.heightPx)
        assertEquals(1080 to 1350, WrappedFormat.PORTRAIT_4_5.widthPx to WrappedFormat.PORTRAIT_4_5.heightPx)
        assertFalse(WrappedRedaction().let { it.hideDates || it.hideFlightNumbers || it.numbersOnly })
    }
}

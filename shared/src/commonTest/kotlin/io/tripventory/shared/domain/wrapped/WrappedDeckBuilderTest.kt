package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedDeckBuilderTest {
    private val airports = listOf(
        WrappedAirport("LHR", "London Heathrow", RarityTier.COMMON),
        WrappedAirport("FAE", "Vágar", RarityTier.EPIC),
        WrappedAirport("SKG", "Thessaloniki"),
        WrappedAirport("SXM", "Princess Juliana", RarityTier.LEGENDARY),
        WrappedAirport("KAI", "Kai Tak", RarityTier.MYTHIC, vaulted = true)
    )
    private val flights = listOf(
        WrappedFlight(2025, "LHR", "FAE", "BA123", "G-ABCD", "A320", RarityTier.COMMON, 1000.0),
        WrappedFlight(2025, "FAE", "LHR", "BA124", "G-ABCD", "A320", RarityTier.COMMON, 1000.0),
        WrappedFlight(2024, "LHR", "SXM", "BA9", "G-XLEA", "B744", RarityTier.EPIC, 6500.0)
    )
    private val input = WrappedInput(
        flights, airports, countriesVisited = 12, totalTp = 900,
        sets = listOf(WrappedSetProgress("unesco", "t.unesco", 5, 10, RarityTier.RARE), WrappedSetProgress("un193", "t.un", 12, 193, null)),
        collectibles = listOf(
            WrappedCollectible("b", WrappedDomain.AIRPORT, RarityTier.LEGENDARY, name = "Sint Maarten"),
            WrappedCollectible("a", WrappedDomain.AIRPORT, RarityTier.EPIC, name = "Epic one"),
            WrappedCollectible("c", WrappedDomain.AIRPORT, RarityTier.MYTHIC, vaulted = true, name = "Kai Tak"),
            WrappedCollectible("d", WrappedDomain.LANDMARK, RarityTier.MYTHIC, titleKey = "k.d")
        )
    )

    private fun WrappedSlide.line(key: String) = lines.firstOrNull { it.labelKey == key }

    @Test fun sameInputGivesSameSlides() = assertEquals(WrappedDeckBuilder.build(input, 2025), WrappedDeckBuilder.build(input, 2025))

    @Test fun yearDeckOnlyCountsThatYear() {
        val deck = WrappedDeckBuilder.build(input, 2025)
        val passport = deck.first()
        assertEquals(WrappedSlideKind.YEAR_PASSPORT, passport.kind)
        assertEquals(WrappedValue.Count(2), passport.line("wrapped.line.flights")!!.value)
        assertEquals(WrappedValue.Kilometres(2000), passport.line("wrapped.line.distance")!!.value)
        assertEquals(WrappedValue.Count(2), passport.line("wrapped.line.airports")!!.value)
        assertNull(passport.line("wrapped.line.countries"), "countries are lifetime-only: unknown per year, never invented")
        assertEquals(RarityTier.EPIC, passport.tier)
    }

    @Test fun lifetimeDeckCarriesCountriesAndTp() {
        val passport = WrappedDeckBuilder.build(input).first()
        assertEquals(WrappedSlideKind.LIFETIME_PASSPORT, passport.kind)
        assertEquals(WrappedValue.Count(12), passport.line("wrapped.line.countries")!!.value)
        assertEquals(WrappedValue.Count(900), passport.line("wrapped.line.tp")!!.value)
        assertEquals(WrappedValue.Text("LHR → SXM"), passport.line("wrapped.line.longest_flight")!!.value)
    }

    @Test fun emptyInputBuildsNothing() = assertTrue(WrappedDeckBuilder.build(WrappedInput()).isEmpty())

    @Test fun unknownDistanceIsSkippedNotZero() {
        val deck = WrappedDeckBuilder.build(WrappedInput(flights = listOf(WrappedFlight(2025, "AAA", "BBB"))), 2025)
        assertNull(deck.first().line("wrapped.line.distance"))
        assertNull(deck.first().line("wrapped.line.longest_flight"))
    }

    @Test fun airportCollectorCountsRatedAndVaulted() {
        val slide = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.AIRPORT_COLLECTOR }
        assertEquals(WrappedValue.Count(3), slide.line("wrapped.line.airports")!!.value)
        assertEquals(WrappedValue.Count(2), slide.line("wrapped.line.epic_airports")!!.value)
        assertEquals(WrappedValue.Text("Princess Juliana"), slide.line("wrapped.line.rarest_airport")!!.value)
        assertNull(slide.line("wrapped.line.vaulted_airports"))
    }

    @Test fun fleetRecapPicksTopAndRarest() {
        val slide = WrappedDeckBuilder.build(input).first { it.kind == WrappedSlideKind.FLEET_RECAP }
        assertEquals(WrappedValue.Count(2), slide.line("wrapped.line.aircraft_types")!!.value)
        assertEquals(WrappedValue.Text("A320"), slide.line("wrapped.line.top_aircraft")!!.value)
        assertEquals(WrappedValue.Text("B744"), slide.line("wrapped.line.rarest_aircraft")!!.value)
        assertEquals(WrappedValue.Text("G-ABCD"), slide.line("wrapped.line.top_tail")!!.value)
    }

    @Test fun milestonesNeedAnUnlockedTier() {
        val milestones = WrappedDeckBuilder.build(input).filter { it.kind == WrappedSlideKind.WORLD_SET_MILESTONE }
        assertEquals(1, milestones.size)
        assertEquals(WrappedValue.Progress(5, 10), milestones.single().lines.first().value)
    }

    @Test fun collectorCardsOnlyForLegendaryMythicAndVaulted() {
        val cards = WrappedDeckBuilder.build(input).filter { it.kind == WrappedSlideKind.COLLECTOR_CARD }
        assertEquals(3, cards.size)
        assertTrue(cards.first().vaulted, "vaulted first, then rarest")
        assertEquals(listOf(RarityTier.MYTHIC, RarityTier.MYTHIC, RarityTier.LEGENDARY), cards.map { it.tier })
        assertEquals(WrappedValue.TextKey("k.d"), cards[1].lines.first().value)
    }

    @Test fun yearDeckHasNoUndatedSlides() {
        val kinds = WrappedDeckBuilder.build(input, 2025).map { it.kind }
        assertFalse(WrappedSlideKind.COLLECTOR_CARD in kinds || WrappedSlideKind.WORLD_SET_MILESTONE in kinds)
    }

    @Test fun vaultedItemWithoutTierStillGetsACard() {
        val deck = WrappedDeckBuilder.build(WrappedInput(collectibles = listOf(WrappedCollectible("v", WrappedDomain.AIRPORT, null, vaulted = true, name = "Kai Tak"))))
        val card = deck.single()
        assertTrue(card.vaulted)
        assertNull(card.tier)
        assertNull(card.line("wrapped.line.card_tier"))
    }

    @Test fun hideDatesRemovesYear() {
        val passport = WrappedDeckBuilder.build(input, 2025, WrappedRedaction(hideDates = true)).first()
        assertNull(passport.line("wrapped.line.year"))
        assertEquals(WrappedValue.Count(2), passport.line("wrapped.line.flights")!!.value)
    }

    @Test fun hideFlightNumbersRemovesFlightNumbersAndTails() {
        val deck = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(hideFlightNumbers = true))
        assertTrue(deck.flatMap { it.lines }.none { it.kind == WrappedLineKind.FLIGHT_NUMBER })
        assertTrue(deck.flatMap { it.lines }.any { it.kind == WrappedLineKind.NAME })
    }

    @Test fun figuresAndRarityOnlyKeepsNothingElse() {
        val deck = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(figuresAndRarityOnly = true))
        assertTrue(deck.isNotEmpty())
        assertTrue(deck.flatMap { it.lines }.all { it.kind == WrappedLineKind.FIGURE || it.kind == WrappedLineKind.RARITY })
        val card = deck.first { it.kind == WrappedSlideKind.COLLECTOR_CARD }
        assertEquals(WrappedDomain.AIRPORT, card.domain, "the card still says what it is")
        assertEquals(1, card.lines.size)
    }

    @Test fun formatsHaveTheRequestedSizes() {
        assertEquals(1080 to 1920, WrappedFormat.STORY_9_16.widthPx to WrappedFormat.STORY_9_16.heightPx)
        assertEquals(1080 to 1350, WrappedFormat.PORTRAIT_4_5.widthPx to WrappedFormat.PORTRAIT_4_5.heightPx)
        assertFalse(WrappedRedaction().let { it.hideDates || it.hideFlightNumbers || it.figuresAndRarityOnly })
    }
}

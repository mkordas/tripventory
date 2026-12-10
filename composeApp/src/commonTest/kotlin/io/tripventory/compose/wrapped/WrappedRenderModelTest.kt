package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedLineKind
import io.tripventory.shared.domain.wrapped.WrappedBar
import io.tripventory.shared.domain.wrapped.WrappedRank
import io.tripventory.shared.domain.wrapped.WrappedNote
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedRenderModelTest {
    private val en = UiStrings(UiLanguages.supported.first { it.code == "en" })

    private fun family(id: String, upTo: RarityTier?, resolved: Boolean = true, total: Int? = 10) = AchievementFamilyDto(
        familyId = id, titleKey = "achievement.family.$id.title", setId = id, resolved = resolved, collected = 4, total = total,
        tiers = if (!resolved) emptyList() else RarityTier.entries.map { AchievementTierDto(it, it.ordinal + 1, unlocked = upTo != null && it <= upTo) }
    )

    @Test
    fun `values are formatted for the reader`() {
        assertEquals("1,234 km", WrappedValue.Kilometres(1234).format(en))
        assertEquals("2025", WrappedValue.Year(2025).format(en))
        assertEquals("5 / 10", WrappedValue.Progress(5, 10).format(en))
        assertEquals("50%", WrappedValue.Percent(50).format(en))
        assertEquals("12 flights", WrappedValue.Counted(12, "wrapped.note.flights").format(en))
        assertEquals("1,200 visits", WrappedValue.Counted(1200, "wrapped.note.visits").format(en))
        assertEquals("Countries", WrappedValue.TextKey("wrapped.set.un193").format(en))
    }

    @Test
    fun `every label key the builder can emit exists in every locale`() {
        val keys = listOf(
            "wrapped.line.year", "wrapped.line.flights", "wrapped.line.distance", "wrapped.line.earth_laps", "wrapped.line.airports",
            "wrapped.line.airport_countries", "wrapped.line.countries", "wrapped.line.airlines", "wrapped.line.aircraft_types",
            "wrapped.line.longest_flight",
            "wrapped.line.shortest_flight", "wrapped.line.busiest_month",
            "wrapped.line.top_route", "wrapped.line.most_visited_airport",
            "wrapped.line.rarest_airport", "wrapped.line.closed_airports", "wrapped.line.northernmost", "wrapped.line.southernmost",
            "wrapped.line.easternmost", "wrapped.line.westernmost", "wrapped.line.top_aircraft",
            "wrapped.line.rarest_aircraft", "wrapped.line.top_airline", "wrapped.line.top_tail",
            "wrapped.line.set_progress", "wrapped.line.set_percent", "wrapped.line.set_left", "wrapped.line.visits", "wrapped.line.code",
            "wrapped.line.departures", "wrapped.line.arrivals", "wrapped.note.flights", "wrapped.note.visits", "wrapped.note.to_go", "wrapped.keys_hint", "wrapped.line.routes", "wrapped.line.moon_trips", "wrapped.line.avg_flight", "wrapped.line.active_months", "wrapped.line.busiest_year", "wrapped.line.years_flying", "wrapped.line.set_next", "wrapped.save", "wrapped.share", "wrapped.saved", "wrapped.save_failed",
            "wrapped.group.period", "wrapped.group.format", "wrapped.group.privacy", "wrapped.line.yoy_flights", "wrapped.line.fav_month", "wrapped.line.fav_month_share",
            "wrapped.line.quiet_month", "wrapped.line.long_haul_share", "wrapped.line.long_haul_flights", "wrapped.line.long_haul_km", "wrapped.line.ultra_flights",
            "wrapped.line.short_hops", "wrapped.line.countries_landed", "wrapped.line.equator_crossings", "wrapped.line.airports_mapped", "wrapped.line.hemi_north",
            "wrapped.line.hemi_south", "wrapped.line.hemi_east", "wrapped.line.hemi_west", "wrapped.line.ns_reach", "wrapped.line.habit_airline", "wrapped.line.habit_route",
            "wrapped.line.habit_aircraft", "wrapped.line.once_airports", "wrapped.line.return_airports", "wrapped.note.year_before", "wrapped.note.km_year_before",
            "wrapped.note.km", "wrapped.note.landings", "wrapped.bar.short", "wrapped.bar.medium", "wrapped.bar.long", "wrapped.bar.ultra"
        ) + listOf(
            "un193", "iso249", "extended_atlas", "airport_rarity", "vaulted_time_traveller", "fleet_collector", "unesco", "capitals", "islands_nature",
            "high_altitude", "polar_hemispheres", "border_crosser", "world_icons", "top_cities", "mega_hubs", "extreme_approaches", "remote_islands", "equatorial_belt"
        ).map { "wrapped.set.$it" } + WrappedSlideKind.entries.map { it.titleKey() } + WrappedDomain.entries.map { it.labelKey() }
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            keys.forEach { assertFalse(strings.text(it) == it, "${lang.code} is missing $it") }
        }
    }

    @Test
    fun `no shipped wrapped text names a rarity tier`() {
        UiLanguages.supported.filter { it.code == "en" }.forEach { lang ->
            val strings = UiStrings(lang)
            val texts = WrappedSlideKind.entries.map { strings.text(it.titleKey()) } + WrappedDomain.entries.map { strings.text(it.labelKey()) }
            assertTrue(texts.none { t -> listOf("mythic", "legendary", "epic", "uncommon").any { it in t.lowercase() } })
        }
    }

    @Test
    fun `a collector card shows the name, where it is and the facts as tiles`() {
        val card = WrappedSlide(
            WrappedSlideKind.COLLECTOR_CARD, WrappedDomain.AIRPORT, RarityTier.LEGENDARY, vaulted = true,
            subject = WrappedLine("wrapped.line.card_name", WrappedValue.Text("Kai Tak"), WrappedLineKind.NAME, "Hong Kong"),
            lines = listOf(WrappedLine("wrapped.line.visits", WrappedValue.Count(3), WrappedLineKind.FIGURE))
        ).toRenderModel(en)
        assertEquals("Airport", card.kicker)
        assertEquals("Kai Tak", card.title)
        assertEquals("Hong Kong", card.titleDetail)
        assertEquals("No longer open to passengers", card.badge)
        assertEquals(listOf("Visits" to "3"), card.tiles.map { it.label to it.value })
    }

    @Test
    fun `a card without names still says what it is`() {
        val card = WrappedSlide(WrappedSlideKind.COLLECTOR_CARD, WrappedDomain.AIRPORT, RarityTier.MYTHIC, lines = emptyList()).toRenderModel(en)
        assertEquals("Collector card", card.title)
        assertEquals("Airport", card.kicker)
        assertNull(card.badge)
    }

    @Test
    fun `a passport shows its first line as the hero and names as wide tiles`() {
        val model = WrappedSlide(
            WrappedSlideKind.LIFETIME_PASSPORT,
            lines = listOf(
                WrappedLine("wrapped.line.flights", WrappedValue.Count(1200), WrappedLineKind.FIGURE),
                WrappedLine("wrapped.line.airports", WrappedValue.Count(40), WrappedLineKind.FIGURE),
                WrappedLine("wrapped.line.rarest_airport", WrappedValue.Text("Vágar"), WrappedLineKind.NAME, "Faroe Islands"),
                WrappedLine("wrapped.line.longest_flight", WrappedValue.Text("KRK → JFK"), WrappedLineKind.NAME, notes = listOf(WrappedNote(WrappedValue.Kilometres(6800)), WrappedNote(WrappedValue.Text("LO26"), WrappedLineKind.FLIGHT_NUMBER)))
            )
        ).toRenderModel(en)
        assertEquals("1,200", model.heroValue)
        assertEquals("Flights", model.heroLabel)
        assertFalse(model.tiles[0].wide)
        assertTrue(model.tiles[1].wide)
        assertEquals("Faroe Islands", model.tiles[1].detail)
        assertEquals(listOf("6,800 km", "LO26"), model.tiles[2].notes)
    }

    @Test
    fun `a ranking slide has proportional rows and a chart slide has labelled bars`() {
        val ranking = WrappedSlide(
            WrappedSlideKind.TOP_ROUTES, lines = listOf(WrappedLine("wrapped.line.routes", WrappedValue.Count(4), WrappedLineKind.FIGURE)),
            ranking = listOf(WrappedRank("A → B", null, 8, "wrapped.note.flights"), WrappedRank(null, null, 2, "wrapped.note.flights"))
        ).toRenderModel(en)
        assertEquals(listOf("8 flights", "2 flights"), ranking.rank.map { it.count })
        assertEquals(listOf(1f, 0.25f), ranking.rank.map { it.fraction })
        assertNull(ranking.rank[1].name)
        val chart = WrappedSlide(
            WrappedSlideKind.FLIGHTS_BY_MONTH, lines = listOf(WrappedLine("wrapped.line.flights", WrappedValue.Count(3), WrappedLineKind.FIGURE)),
            chart = listOf(WrappedBar(WrappedValue.Month(1), 2), WrappedBar(null, 1))
        ).toRenderModel(en)
        assertEquals(listOf("Jan", null), chart.bars.map { it.label })
    }

    @Test
    fun `a world set slide carries its progress as a bar`() {
        val model = WrappedSlide(
            WrappedSlideKind.WORLD_SET_MILESTONE, subject = WrappedLine("wrapped.line.set_name", WrappedValue.Text("UNESCO"), WrappedLineKind.NAME),
            lines = listOf(WrappedLine("wrapped.line.set_progress", WrappedValue.Progress(5, 10), WrappedLineKind.FIGURE))
        ).toRenderModel(en)
        assertEquals(0.5f, model.progress)
        assertEquals("UNESCO", model.title)
    }

    @Test
    fun `achievements become sets without inventing unknowns`() {
        val sets = achievementsToSets(
            AchievementsDto(families = listOf(
                family("un193", RarityTier.MYTHIC), family("unesco", RarityTier.RARE), family("capitals", null),
                family("mega_hubs", RarityTier.MYTHIC, resolved = false), family("remote_islands", RarityTier.EPIC, total = null)
            ))
        )
        assertEquals(setOf("un193", "unesco"), sets.map { it.familyId }.toSet())
    }
}

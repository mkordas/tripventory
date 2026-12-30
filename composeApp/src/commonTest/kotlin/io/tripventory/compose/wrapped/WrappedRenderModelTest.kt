package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedInput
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
    fun `Worldmark customization and privacy retain stable source cards`() {
        val domains = io.tripventory.shared.domain.wrapped.AtlasRingDomain.entries
        val rings = domains.mapIndexed { i, d -> io.tripventory.shared.domain.wrapped.AtlasRing(d, i + 1, 10, null) }
        val cover = WrappedSlide(WrappedSlideKind.ATLAS_COVER, lines = listOf(
            WrappedLine("wrapped.line.lens", WrappedValue.TextKey("wrapped.lifetime"), WrappedLineKind.FIGURE)
        ), rings = rings)
        val chosen = domains.takeLast(3).toSet()
        val model = cover.toRenderModel(en, "Explorer", chosen)
        assertEquals(4, model.tiles.size)
        assertEquals(listOf("3", "4", "5"), model.tiles.take(3).map { it.value })
        val privateOnly = WrappedSlide(WrappedSlideKind.TOP_ROUTES, lines = listOf(
            WrappedLine("wrapped.line.top_route", WrappedValue.Text("AAA-BBB"), WrappedLineKind.NAME)
        ))
        val entries = redactedEntries(listOf(privateOnly, cover), io.tripventory.shared.domain.wrapped.WrappedRedaction(numbersOnly = true))
        assertEquals(listOf(1), entries.map { it.first })
        assertEquals(WrappedSlideKind.ATLAS_COVER, entries.single().second.kind)
        assertEquals("a".repeat(39) + "🧭", limitWorldmarkName("a".repeat(39) + "🧭x"))
        assertEquals("a".repeat(39), limitWorldmarkName("a".repeat(39) + "👨‍👩‍👧‍👦"))
        assertEquals("a".repeat(39), limitWorldmarkName("a".repeat(39) + "e\u0301"))
        assertEquals("a".repeat(39), limitWorldmarkName("a".repeat(39) + "🇵🇱"))
    }

    @Test
    fun `Worldmark ring descriptions are localized for all seven languages`() {
        val d = io.tripventory.shared.domain.wrapped.AtlasRingDomain.AIRPORTS
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            io.tripventory.shared.domain.wrapped.AtlasRingDomain.entries.filterNot { it == io.tripventory.shared.domain.wrapped.AtlasRingDomain.SETS }.forEach { domain ->
                val key = "wrapped.worldmark_story_${domain.name.lowercase()}"
                assertTrue(strings.text(key).isNotBlank() && strings.text(key) != key, "${lang.code} $key")
            }
            assertFalse(strings.text("wrapped.worldmark_read").contains("wrapped."), lang.code)
            assertFalse(strings.text("wrapped.worldmark_hide").contains("wrapped."), lang.code)
            for (key in listOf("wrapped.worldmark_gestures", "wrapped.worldmark_gestures_wheel")) {
                assertTrue(strings.text(key).isNotBlank() && strings.text(key) != key, lang.code)
            }
            val unknown = worldmarkRingDescription(io.tripventory.shared.domain.wrapped.AtlasRing(d, null, null, null), strings)
            val count = worldmarkRingDescription(io.tripventory.shared.domain.wrapped.AtlasRing(d, 12, null, null), strings)
            assertFalse(unknown.contains("wrapped."), lang.code)
            assertTrue(count.contains("12"), lang.code)
            assertFalse(count.contains("wrapped."), lang.code)
            assertTrue(unknown != count, lang.code)
        }
    }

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
    fun `collection rankings and milestones resolve canonical titles and retain legacy display aliases`() {
        val dto = AchievementsDto(families = listOf(
            family("un193", RarityTier.RARE),
            family("iso249", RarityTier.RARE),
            family("world_icons", RarityTier.RARE),
            family("best_of_both_worlds", RarityTier.RARE),
            family("where_worlds_meet", RarityTier.RARE),
        ))
        val deck = WrappedDeckBuilder.build(WrappedInput(
            sets = achievementsToSets(dto), setProgress = achievementsToProgress(dto),
        ))
        val closest = deck.single { it.kind == WrappedSlideKind.CLOSEST_SETS }
        val milestones = deck.filter { it.kind == WrappedSlideKind.WORLD_SET_MILESTONE }
        assertEquals(5, milestones.size)
        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            val actual = closest.toRenderModel(strings).rank.map { it.name }.toSet()
            val expected = setOf(
                strings.text("wrapped.set.un193"),
                strings.text("wrapped.set.iso249"),
                strings.text("wrapped.set.world_icons"),
                strings.text("achievement.family.best_of_both_worlds.title"),
                strings.text("achievement.family.where_worlds_meet.title"),
            )
            assertEquals(expected, actual, language.code)
            assertEquals(expected, milestones.map { it.toRenderModel(strings).title }.toSet(), language.code)
            assertFalse(actual.any { it.orEmpty().startsWith("wrapped.set.") || it.orEmpty().startsWith("achievement.family.") }, language.code)
        }
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val polish = closest.toRenderModel(pl).rank.map { it.name }.toSet()
        assertTrue("Kraje" in polish)
        assertTrue("Najlepsze z obu światów" in polish)
        assertTrue("Gdzie spotykają się światy" in polish)
        assertEquals(pl.text("wrapped.line.set_name"), wrappedCollectionTitle("achievement.family.future_family.title", pl))
    }

    @Test
    fun `flight count hero and notes use grammatical singular and Polish plural forms`() {
        val singular = mapOf("en" to "Flight", "pl" to "Lot", "de" to "Flug", "es" to "Vuelo",
            "fr" to "Vol", "it" to "Volo", "pt" to "Voo")
        fun model(count: Long, strings: UiStrings) = WrappedSlide(WrappedSlideKind.LIFETIME_PASSPORT, lines = listOf(
            WrappedLine("wrapped.line.flights", WrappedValue.Count(count), WrappedLineKind.FIGURE)
        )).toRenderModel(strings)
        UiLanguages.supported.forEach { lang ->
            assertEquals(singular[lang.code], model(1, UiStrings(lang)).heroLabel, lang.code)
        }
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        mapOf(1L to "Lot", 2L to "Loty", 5L to "Lotów", 12L to "Lotów", 22L to "Loty").forEach { (count, label) ->
            assertEquals(label, model(count, pl).heroLabel)
            assertEquals("$count ${label.lowercase()}", WrappedValue.Counted(count, "wrapped.note.flights").format(pl))
        }
        assertEquals("1 flight", WrappedValue.Counted(1, "wrapped.note.flights").format(en))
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
            "wrapped.line.departures", "wrapped.line.arrivals", "wrapped.note.flights", "wrapped.note.visits", "wrapped.note.to_go", "wrapped.keys_hint", "wrapped.line.routes", "wrapped.line.moon_trips", "wrapped.line.avg_flight", "wrapped.line.active_months", "wrapped.line.busiest_year", "wrapped.line.years_flying", "wrapped.line.set_next", "wrapped.save", "wrapped.share", "wrapped.saved", "wrapped.save_failed", "wrapped.save_all", "wrapped.saved_all",
            "wrapped.group.period", "wrapped.group.format", "wrapped.group.privacy", "wrapped.line.yoy_flights", "wrapped.line.fav_month", "wrapped.line.fav_month_share",
            "wrapped.line.quiet_month", "wrapped.line.long_haul_share", "wrapped.line.long_haul_flights", "wrapped.line.long_haul_km", "wrapped.line.ultra_flights",
            "wrapped.line.short_hops", "wrapped.line.countries_landed", "wrapped.line.equator_crossings", "wrapped.line.airports_mapped", "wrapped.line.hemi_north",
            "wrapped.line.hemi_south", "wrapped.line.hemi_east", "wrapped.line.hemi_west", "wrapped.line.ns_reach", "wrapped.line.habit_airline", "wrapped.line.habit_route",
            "wrapped.line.habit_aircraft", "wrapped.line.once_airports", "wrapped.line.return_airports", "wrapped.note.year_before", "wrapped.note.km_year_before",
            "wrapped.note.km", "wrapped.note.landings", "wrapped.bar.short", "wrapped.bar.medium", "wrapped.bar.long", "wrapped.bar.ultra",
            "wrapped.kind.country_tally", "wrapped.kind.rarest_countries", "wrapped.kind.country_extremes", "wrapped.kind.recent_countries",
            "wrapped.kind.population_reach", "wrapped.kind.landmarks", "wrapped.kind.highest_places", "wrapped.kind.places_timeline", "wrapped.kind.hidden_gems",
            "wrapped.kind.most_revisited", "wrapped.kind.sights_progress", "wrapped.kind.top_sights_seen", "wrapped.kind.sight_extremes",
            "wrapped.kind.road_trips_overview", "wrapped.kind.longest_trips", "wrapped.kind.travel_modes", "wrapped.kind.road_countries",
            "wrapped.kind.road_firsts", "wrapped.kind.road_pace", "wrapped.kind.journeys_total", "wrapped.kind.all_in_one", "wrapped.kind.travel_streak",
            "wrapped.kind.trophy_cabinet", "wrapped.kind.closest_sets", "wrapped.kind.explorer_score", "wrapped.kind.compass", "wrapped.kind.farthest_apart",
            "wrapped.kind.airports_by_country", "wrapped.kind.round_trips", "wrapped.kind.repeat_aircraft", "wrapped.line.list_share",
            "wrapped.line.territories_visited", "wrapped.line.northernmost_country", "wrapped.line.southernmost_country", "wrapped.line.easternmost_country",
            "wrapped.line.westernmost_country", "wrapped.line.latest_country", "wrapped.line.country_before", "wrapped.line.rarest_visitors",
            "wrapped.line.people_reach", "wrapped.line.world_pop_share", "wrapped.line.biggest_country_pop", "wrapped.line.smallest_country_pop",
            "wrapped.line.trophies", "wrapped.line.sets_complete", "wrapped.line.sets_started", "wrapped.line.sets_tracked", "wrapped.line.sets_in_progress",
            "wrapped.line.explorer_points", "wrapped.line.points_places", "wrapped.line.points_trophies", "wrapped.line.places_found",
            "wrapped.line.place_visits", "wrapped.line.highest_place", "wrapped.line.northernmost_place", "wrapped.line.southernmost_place",
            "wrapped.line.hidden_gems", "wrapped.line.revisited_places", "wrapped.line.sights_seen", "wrapped.line.best_sight", "wrapped.line.highest_sight",
            "wrapped.line.highest_sight_name", "wrapped.line.northernmost_sight", "wrapped.line.southernmost_sight", "wrapped.line.road_trips",
            "wrapped.line.road_km", "wrapped.line.road_days", "wrapped.line.road_countries", "wrapped.line.road_longest", "wrapped.line.top_mode",
            "wrapped.line.modes_used", "wrapped.line.road_new_countries", "wrapped.line.first_trip_share", "wrapped.line.km_per_day",
            "wrapped.line.longest_trip_days", "wrapped.line.avg_trip_days", "wrapped.line.journeys_km", "wrapped.line.km_by_air", "wrapped.line.km_by_road",
            "wrapped.line.all_logged", "wrapped.line.streak_months", "wrapped.line.months_on_move", "wrapped.line.longest_pause", "wrapped.line.top_direction",
            "wrapped.line.share_east", "wrapped.line.share_west", "wrapped.line.share_north", "wrapped.line.share_south", "wrapped.line.far_apart",
            "wrapped.line.way_round_share", "wrapped.line.far_a", "wrapped.line.far_b", "wrapped.line.both_ways", "wrapped.line.one_way",
            "wrapped.line.both_ways_share", "wrapped.line.top_pair", "wrapped.line.repeat_tails", "wrapped.line.tails_flown", "wrapped.note.visitors",
            "wrapped.note.people", "wrapped.note.metres", "wrapped.note.rank", "wrapped.note.trips", "wrapped.note.days", "wrapped.note.months",
            "wrapped.note.percent_done", "wrapped.note.airports", "wrapped.bar.north", "wrapped.bar.east", "wrapped.bar.south", "wrapped.bar.west",
            "wrapped.kind.year_discoveries", "wrapped.line.countries_visited", "wrapped.line.time_in_air",
            "wrapped.note.new_count", "wrapped.note.new_count.one", "wrapped.note.new_count.few", "wrapped.note.new_count.many",
            "wrapped.slide.year_discoveries.countries", "wrapped.slide.year_discoveries.airports",
            "wrapped.slide.year_discoveries.cities", "wrapped.slide.year_discoveries.unesco",
            "wrapped.slide.year_discoveries.sights", "wrapped.slide.year_discoveries.continents",
            "wrapped.slide.year_discoveries.caption", "wrapped.slide.year_discoveries.records_start"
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
    fun `a journey passport is titled with its dates and plain when dates are hidden`() {
        val range = WrappedValue.DateRange(kotlinx.datetime.LocalDate(2025, 5, 2), kotlinx.datetime.LocalDate(2025, 5, 4))
        val dated = WrappedSlide(
            WrappedSlideKind.JOURNEY_PASSPORT,
            lines = listOf(WrappedLine("wrapped.line.period", range, WrappedLineKind.DATE), WrappedLine("wrapped.line.flights", WrappedValue.Count(3), WrappedLineKind.FIGURE))
        ).toRenderModel(en)
        assertTrue(dated.kicker.startsWith("Your journey · "), dated.kicker)
        assertEquals("3", dated.heroValue, "the dates are in the title, not repeated as the hero")
        val plain = WrappedSlide(WrappedSlideKind.JOURNEY_PASSPORT, lines = listOf(WrappedLine("wrapped.line.flights", WrappedValue.Count(3), WrappedLineKind.FIGURE))).toRenderModel(en)
        assertEquals("Your journey", plain.kicker)
        val day = WrappedValue.DateRange(kotlinx.datetime.LocalDate(2025, 5, 2), kotlinx.datetime.LocalDate(2025, 5, 2))
        assertFalse(day.format(en).contains("–"))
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

    @Test
    fun `flight and visit spans cover whole intervals`() {
        val d = { s: String -> kotlinx.datetime.LocalDate.parse(s) }
        assertEquals(io.tripventory.shared.domain.wrapped.WrappedSpan(d("2024-05-01"), d("2024-05-02")), flightSpan("2024-05-02T08:00", "2024-05-01T02:00"))
        assertEquals(io.tripventory.shared.domain.wrapped.WrappedSpan(d("2025-05-01"), d("2025-05-31")), visitSpan("MONTH", "2025-05-01", null))
        assertNull(flightSpan("2024-05-02T08:00", ""))
        assertNull(flightSpan("2024-02-30T08:00", "2024-03-01T02:00"))
        assertNull(visitSpan("DATE_RANGE", "2025-05-03", null))
        assertNull(visitSpan("DATE_RANGE", "2025-05-03", "2025-05-02"))
        assertEquals(visitSpan("EXACT_DAY", "2025-05-03", null), visitSpan("DATE_RANGE", "2025-05-03", "2025-05-03"))
        assertNull(visitSpan("UNKNOWN", "2025-05-03", null))
    }

    @Test
    fun `worldmark templates carry the rings, an optional name and no identifiers`() {
        val rings = listOf(io.tripventory.shared.domain.wrapped.AtlasRing(io.tripventory.shared.domain.wrapped.AtlasRingDomain.COUNTRIES, 3, 10, null))
        val lens = WrappedLine("wrapped.line.lens", WrappedValue.TextKey("wrapped.lifetime"), WrappedLineKind.FIGURE)
        val mark = WrappedSlide(WrappedSlideKind.WORLDMARK, lines = listOf(lens), rings = rings).toRenderModel(en, "  Ada  ")
        assertEquals("Ada", mark.title)
        assertEquals(rings, mark.rings)
        assertTrue(mark.legend!!.isNotBlank())
        assertNull(WrappedSlide(WrappedSlideKind.WORLDMARK, lines = listOf(lens), rings = rings).toRenderModel(en, "   ").title)
        val cover = WrappedSlide(WrappedSlideKind.ATLAS_COVER, lines = listOf(lens), rings = rings).toRenderModel(en)
        assertNull(cover.title)
        assertEquals(listOf("Lens"), cover.tiles.map { it.label })
        assertEquals(listOf(en.text("wrapped.lifetime")), cover.tiles.map { it.value })
    }

    @Test
    fun `annual passport formats new countries and partial air time`() {
        val model = WrappedSlide(
            WrappedSlideKind.YEAR_PASSPORT,
            lines = listOf(
                WrappedLine("wrapped.line.year", WrappedValue.Year(2025), WrappedLineKind.DATE),
                WrappedLine(
                    "wrapped.line.countries_visited",
                    WrappedValue.Count(9),
                    WrappedLineKind.FIGURE,
                    notes = listOf(WrappedNote(WrappedValue.Counted(4, "wrapped.note.new_count")))
                ),
                WrappedLine(
                    "wrapped.line.time_in_air",
                    WrappedValue.AtLeast(WrappedValue.Duration(125)),
                    WrappedLineKind.FIGURE
                )
            )
        ).toRenderModel(en)
        assertEquals("2025", model.heroValue)
        assertEquals("Countries visited", model.tiles[0].label)
        assertEquals("9", model.tiles[0].value)
        assertEquals(listOf("4 new"), model.tiles[0].notes)
        assertEquals("Time in the air", model.tiles[1].label)
        assertTrue(model.tiles[1].value.startsWith("At least "), model.tiles[1].value)
        assertTrue(model.tiles[1].wide, "Lower-bound durations need full tile width on phone cards")
    }

    @Test
    fun `year discoveries places records_start in heroLabel and drops it under redaction`() {
        val slide = WrappedSlide(
            WrappedSlideKind.YEAR_DISCOVERIES,
            lines = listOf(
                WrappedLine("wrapped.line.year", WrappedValue.Year(2026), WrappedLineKind.DATE),
                WrappedLine("wrapped.slide.year_discoveries.records_start", WrappedValue.Month(3, 2026), WrappedLineKind.DATE),
                WrappedLine(
                    "wrapped.slide.year_discoveries.countries",
                    WrappedValue.Count(4),
                    WrappedLineKind.FIGURE,
                    notes = listOf(WrappedNote(WrappedValue.TextKey("wrapped.slide.year_discoveries.caption")))
                )
            )
        )
        val model = slide.toRenderModel(en)
        assertEquals("2026", model.heroValue)
        assertEquals("Your records start in March 2026", model.heroLabel)
        assertEquals(1, model.tiles.size)
        assertEquals(listOf("new in your records"), model.tiles[0].notes)

        val redacted = io.tripventory.shared.domain.wrapped.WrappedRedaction(numbersOnly = true).apply(slide).toRenderModel(en)
        assertEquals("4", redacted.heroValue)
        assertEquals("Countries", redacted.heroLabel)
        assertTrue(redacted.tiles.isEmpty())
    }
}

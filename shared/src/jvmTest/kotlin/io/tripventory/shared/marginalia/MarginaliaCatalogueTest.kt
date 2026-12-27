package io.tripventory.shared.marginalia

import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.journey.JourneyAircraft
import io.tripventory.shared.domain.journey.JourneyFactsFixture
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.tripventory.shared.api.MarginFactDto
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** Validates the shipped manifest and its seven locale files against the engine; the working directory is the `shared` module. */
class MarginaliaCatalogueTest {
    private val catalogueDir = File("../backend/src/main/resources/catalogue").canonicalFile
    private val templateDir = File("../composeApp/src/commonMain/composeResources/files/catalogue/marginalia-i18n").canonicalFile
    private val today = LocalDate(2026, 12, 12)
    private val fx = JourneyFactsFixture

    private val allFacts = Json.parseToJsonElement(File(catalogueDir, "marginalia.json").readText())
        .jsonObject.getValue("facts").jsonArray.map { it.jsonObject }
    private val manifestFacts = allFacts.filter { it.getValue("ticket").jsonPrimitive.content == "TV-383" }

    private fun templates(locale: String) = Utf8Properties.parseStrict(File(templateDir, "$locale.properties").readText())

    @Test fun engineSpecMatchesTheTv383ManifestEntriesInOrder() {
        val fromManifest = manifestFacts.map { it.getValue("id").jsonPrimitive.content to MarginGroup.valueOf(it.getValue("group").jsonPrimitive.content) }
        assertEquals(60, allFacts.size)
        assertEquals(60, allFacts.map { it.getValue("id").jsonPrimitive.content }.distinct().size)
        assertEquals(47, fromManifest.size)
        assertEquals(fromManifest, MarginaliaEngine.SPEC)
    }

    @Test fun everyTemplateExistsInSevenLocalesWithTheSamePlaceholders() {
        val keys = MarginaliaEngine.SPEC.map { "marginalia.${it.first}" } +
            listOf("marginalia.MOON_WAY.moon", "marginalia.MOON_WAY.moonback", "marginalia.LONGER_THAN_EARTH.pct", "marginalia.note.timedShare", "marginalia.note.distanceShare", "marginalia.LAST_TICKET.one", "marginalia.ALPHABET_PROGRESS.complete", "marginalia.GHOST_CODE.multiple") +
            listOf("DATE_LINE", "EQUATOR_CROSSINGS", "VANISHED_AIRPORTS", "CHANGED_PLANES_ONLY", "DIVERSIONS", "PROPELLERS").map { "marginalia.$it.one" } +
            (1..7).map { "marginalia.weekday.$it" } + (1..12).map { "marginalia.month.$it" }
        val placeholder = Regex("\\{[A-Za-z]+}")
        val english = templates("en")
        MarginaliaFormatter.LOCALES.forEach { locale ->
            val t = templates(locale)
            assertEquals(keys.toSet(), t.keys, "keys in $locale")
            keys.forEach { key ->
                assertEquals(
                    placeholder.findAll(english.getValue(key)).map { it.value }.toSet(),
                    placeholder.findAll(t.getValue(key)).map { it.value }.toSet(), "$key in $locale",
                )
            }
        }
    }

    /** One fixture that lights up all 23 facts. */
    private fun everything(): Pair<io.tripventory.shared.domain.journey.JourneyFacts, MarginaliaCatalogueValues> {
        val home = fx.airport("HOME", "0HM", 40.0, 0.0, 10)
        val letters = ('A'..'Z').take(16).map { fx.airport("AP$it", "${it}XX", -10.0 - it.code % 7, 175.0 + it.code % 5, if (it == 'A') 4_000 else 5, annualPassengers = if (it == 'B') 38_400 else 5_000_000) }
        val ghost = fx.airport("GH", "GHO", -20.0, -179.0, 5, iataOnDate = "GHO", holderId = "OTHER")
        val closed = fx.airport("CL", "CLS", 20.0, 2.0, 5, closedOn = LocalDate(2020, 1, 1))
        val planes = listOf(
            JourneyAircraft("CONC", "Aerospatiale", "JET", 20), JourneyAircraft("DH8", "De Havilland", "TURBOPROP", 1_000),
            JourneyAircraft("B738", "Boeing", "JET", 9_000), JourneyAircraft("E190", "Embraer", "JET", 1_500),
        )
        val flights = (0 until 40).map { i ->
            val to = letters[i % letters.size]
            val base = fx.flight("f$i", if (i % 2 == 0) home else to, if (i % 2 == 0) to else home, LocalDate(2025, 1 + i % 12, 3 + i % 20),
                departUtcMs = 23 * 3_600_000L + i * 86_400_000L, arriveUtcMs = 23 * 3_600_000L + i * 86_400_000L + 30 * 3_600_000L,
                aircraft = planes[i % planes.size], landing = if (i == 1) LandingClass.TRANSIT else LandingClass.STAY, diverted = i == 2)
            base.copy(arrival = base.arrival.copy(utcOffset = "+10:00"))
        } + listOf(
            fx.flight("g", home, ghost, LocalDate(2012, 3, 3)), fx.flight("c", home, closed, LocalDate(2015, 3, 3)),
        ) + (1..3).map { fx.flight("busy$it", home, letters[0], LocalDate(2026, 6, 6)) } +
            (1..22).map { fx.flight("mon$it", home, letters[1], LocalDate(2026, 6, 1)) } + // Mondays dominate
            fx.flight("dl", letters[0], ghost, LocalDate(2026, 7, 7)) + // 175 E to 179 W crosses the date line
            fx.flight("hop", home, fx.airport("NEAR", "NER", 40.0, 0.2, 10), LocalDate(2026, 8, 8)) // about 17 km
        val values = MarginaliaCatalogueValues(today, mapOf("AP${'B'}" to "Tiny Strip", "GH" to "Old Ghost Field"), mapOf("CONC" to "Concorde"), mapOf("APB" to "NZ"))
        return fx.facts(flights) to values
    }

    @Test fun everyTemplateRendersInSevenLocalesWithoutMissingPlaceholders() {
        val (facts, values) = everything()
        val computed = MarginaliaEngine.facts(facts, values)
        val ids = computed.map { it.id }.toSet()
        val variants = listOf(
            computed.first { it.id == "MOON_WAY" }.copy(variant = "moon"), computed.first { it.id == "MOON_WAY" }.copy(variant = "moonback"),
            MarginFact("DATE_LINE", MarginGroup.TIME, mapOf("n" to MarginValue.Number(1.0)), emptyList(), "one"),
            MarginFact("EARTH_LAPS", MarginGroup.DISTANCE, mapOf("km" to MarginValue.Distance(1.0), "laps" to MarginValue.Number(1.0)), emptyList(), notes = listOf(MarginNote("distanceShare", 1, 2))),
            MarginFact("LONGER_THAN_EARTH", MarginGroup.DISTANCE, mapOf("route" to MarginValue.Text("A–B"), "pct" to MarginValue.Number(61.0)), emptyList(), "pct"),
        )
        // The fixture lights up every fact except the transit-only one (it needs a country map the fixture does not model).
        assertTrue(ids.containsAll(MarginaliaEngine.SPEC.take(23).map { it.first }.toSet() - "CHANGED_PLANES_ONLY"))
        assertTrue(ids.all { id -> MarginaliaEngine.SPEC.any { it.first == id } })
        val changed = MarginFact("CHANGED_PLANES_ONLY", MarginGroup.AIRPORTS, mapOf("n" to MarginValue.Number(2.0)), emptyList())
        MarginaliaFormatter.LOCALES.forEach { locale ->
            val t = templates(locale)
            for (unit in DistanceUnit.entries) (computed + variants + changed).forEach { fact ->
                val text = MarginaliaFormatter.render(fact, t, locale, unit)
                assertNotNull(text, "${fact.templateKey} in $locale")
                assertTrue('{' !in text && '}' !in text, text)
            }
            computed.flatMap { it.notes }.forEach { assertNotNull(MarginaliaFormatter.renderNote(it, t)) }
        }
    }

    @Test fun creativeExpansionRendersEveryVariantInEveryLocale() {
        val n = MarginValue.Number(5.0)
        val a = MarginValue.Text("AAA")
        val facts = listOf(
            MarginFact("ONE_WAY_ROUTES", MarginGroup.AIRPORTS, mapOf("n" to n), emptyList()),
            MarginFact("PERSONAL_HUB", MarginGroup.AIRPORTS, mapOf("airport" to a, "n" to n), emptyList()),
            MarginFact("CALENDAR_COLLECTION", MarginGroup.TIME, mapOf("n" to n), emptyList()),
            MarginFact("LAST_TICKET", MarginGroup.VAULT, mapOf("airport" to a, "days" to n), emptyList()),
            MarginFact("LAST_TICKET", MarginGroup.VAULT, mapOf("airport" to a), emptyList(), "one"),
            MarginFact("RARE_FLEET", MarginGroup.AIRCRAFT, mapOf("types" to a, "n" to n), emptyList()),
            MarginFact("REPEAT_ROUTE", MarginGroup.AIRPORTS, mapOf("route" to a, "n" to n), emptyList()),
            MarginFact("NEXT_DAY_ARRIVAL", MarginGroup.TIME, mapOf("n" to n), emptyList()),
            MarginFact("ALPHABET_TWINS", MarginGroup.AIRPORTS, mapOf("route" to a), emptyList()),
            MarginFact("TIME_TRAVELLER", MarginGroup.TIME, mapOf("route" to a), emptyList()),
            MarginFact("LEAP_DAY", MarginGroup.TIME, mapOf("route" to a, "year" to MarginValue.Text("2024")), emptyList()),
            MarginFact("ALMOST_ANTIPODES", MarginGroup.DISTANCE, mapOf("pair" to a, "km" to MarginValue.Distance(100.0)), emptyList()),
            MarginFact("FOUR_CORNERS_OF_EARTH", MarginGroup.AIRPORTS, emptyMap(), emptyList()),
            MarginFact("POLE_TO_POLE", MarginGroup.DISTANCE, mapOf("pair" to a, "degrees" to n), emptyList()),
            MarginFact("LATITUDE_TWINS", MarginGroup.DISTANCE, mapOf("pair" to a, "km" to MarginValue.Distance(5000.0)), emptyList()),
            MarginFact("MIRROR_AIRPORTS", MarginGroup.DISTANCE, mapOf("pair" to a), emptyList()),
            MarginFact("LONELY_AIRPORT", MarginGroup.AIRPORTS, mapOf("airport" to a, "km" to MarginValue.Distance(1000.0)), emptyList()),
            MarginFact("AIRPORT_SCRABBLE", MarginGroup.AIRPORTS, emptyMap(), emptyList()),
            MarginFact("ONE_LETTER_APART", MarginGroup.AIRPORTS, mapOf("route" to a), emptyList()),
            MarginFact("AIRPORT_WORDSMITH", MarginGroup.AIRPORTS, mapOf("word" to a), emptyList()),
            MarginFact("BOOMERANG", MarginGroup.AIRPORTS, mapOf("airport" to a, "n" to n), emptyList()),
            MarginFact("ISLAND_HOPPER", MarginGroup.AIRPORTS, mapOf("n" to n), emptyList()),
            MarginFact("TWO_WORLDS_ONE_CITY", MarginGroup.AIRPORTS, mapOf("pair" to a), emptyList()),
            MarginFact("LONGITUDE_TWINS", MarginGroup.DISTANCE, mapOf("pair" to a, "km" to MarginValue.Distance(5000.0)), emptyList()),
            MarginFact("DIAGONAL_EARTH", MarginGroup.DISTANCE, mapOf("route" to a), emptyList()),
            MarginFact("ALPHABET_PROGRESS", MarginGroup.AIRPORTS, emptyMap(), emptyList(), "complete"),
            MarginFact("GHOST_CODE", MarginGroup.VAULT, mapOf("n" to n), emptyList(), "multiple"),
        )
        MarginaliaFormatter.LOCALES.forEach { locale ->
            val t = templates(locale)
            facts.forEach { fact ->
                val rendered = assertNotNull(MarginaliaFormatter.render(fact, t, locale), "${fact.templateKey} in $locale")
                assertTrue('{' !in rendered && '}' !in rendered)
            }
        }
    }

    @Test fun summaryRoundTripPreservesAllUnlockedFactsInEditorialOrderAndBothUnits() {
        val (journeys, values) = everything()
        val expected = MarginaliaEngine.facts(journeys, values)
        val wire = Json.encodeToString(expected.map { MarginFactDto.from(it) })
        val decoded = Json.decodeFromString<List<MarginFactDto>>(wire).map { it.toFact() }
        assertEquals(expected.map { it.copy(ratio = 1.0) }, decoded)
        assertTrue(decoded.all { it.evidence.size in 1..3 })
        for (locale in MarginaliaFormatter.LOCALES) {
            val strings = templates(locale)
            for (unit in DistanceUnit.entries) {
                fun render(fact: MarginFact) = MarginaliaFormatter.render(fact, strings, locale, unit)
                assertEquals(expected.map(::render), decoded.map(::render))
            }
        }
    }

    @Test fun distancesFollowTheUnitSettingAndLocale() {
        val fact = MarginFact("EARTH_LAPS", MarginGroup.DISTANCE, mapOf("km" to MarginValue.Distance(12_345.6), "laps" to MarginValue.Number(0.3, 1)), emptyList())
        assertEquals("You have flown 12,346 km: 0.3 times around the Earth.", MarginaliaFormatter.render(fact, templates("en"), "en"))
        assertEquals("You have flown 7,671 mi: 0.3 times around the Earth.", MarginaliaFormatter.render(fact, templates("en"), "en", DistanceUnit.MILES))
        assertEquals("Du bist 12.346 km geflogen: 0,3-mal um die Erde.", MarginaliaFormatter.render(fact, templates("de"), "de"))
        assertEquals("Du bist 7.671 mi geflogen: 0,3-mal um die Erde.", MarginaliaFormatter.render(fact, templates("de"), "de", DistanceUnit.MILES))
    }

    @Test fun tenThousandFlightsComputeUnderBudget() {
        val a = fx.airport("A", "AAA", 10.0, 10.0, 100, annualPassengers = 50_000)
        val b = fx.airport("B", "BBB", -30.0, 170.0, 3_000)
        val flights = (0 until 10_000).map { fx.flight("f$it", if (it % 2 == 0) a else b, if (it % 2 == 0) b else a, LocalDate(2000 + it % 25, 1 + it % 12, 1 + it % 28), departUtcMs = it * 100_000_000L, arriveUtcMs = it * 100_000_000L + 40_000_000L) }
        val facts = fx.facts(flights)
        val values = MarginaliaCatalogueValues(today)
        repeat(5) { MarginaliaEngine.facts(facts, values) } // warm the JIT: the budget is for steady-state use
        // Best of several runs: a shared CI runner pauses for GC and scheduling, which says nothing about the engine's own cost.
        var result = emptyList<MarginFact>()
        val ms = (1..7).minOf {
            val start = TimeSource.Monotonic.markNow()
            result = MarginaliaEngine.facts(facts, values)
            start.elapsedNow().inWholeMilliseconds
        }
        assertTrue(result.isNotEmpty())
        assertTrue(ms < 150, "10,000 flights took $ms ms")
    }

    @Test fun valuesAreSubstitutedInOnePassSoBracesInNamesStayText() {
        val fact = MarginFact("GHOST_CODE", MarginGroup.VAULT, mapOf("year" to MarginValue.Text("2012"), "code" to MarginValue.Text("XYZ"), "oldName" to MarginValue.Text("Odd {code} Field")), emptyList())
        assertEquals("Your 2012 flight to XYZ landed at Odd {code} Field, not today's XYZ.", MarginaliaFormatter.render(fact, templates("en"), "en"))
        assertEquals(null, MarginaliaFormatter.render(fact.copy(values = fact.values - "oldName"), templates("en"), "en"))
    }
}

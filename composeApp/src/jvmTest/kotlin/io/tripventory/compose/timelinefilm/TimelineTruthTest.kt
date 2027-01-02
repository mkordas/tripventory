package io.tripventory.compose.timelinefilm

import io.tripventory.shared.domain.timeline.*
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Invented travellers with known answers on the real map and catalogue. The figures describe this set and nothing else:
 * they are no estimate for anyone's own file.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class TimelineTruthTest {
    @kotlin.test.BeforeTest fun start() = androidx.compose.ui.platform.registerSkikoComposeImplementation()
    @kotlin.test.AfterTest fun stop() = androidx.compose.ui.platform.clearSkikoComposeImplementation()
    private val atlas = runBlocking { TimelineWorldAtlas.load() }
    private val home = 51.77 to 19.46

    private class Case(val name: String, val countries: Set<String>, val cities: Set<String>, val heritage: Set<String>, val file: TimelineSynthetic)
    private fun case(name: String, countries: String, cities: String = "", heritage: String = "", build: TimelineSynthetic.() -> Unit) =
        Case(name, countries.words(), cities.words(), heritage.words(), TimelineSynthetic(60).apply {
            for (week in 0..11) for (d in 0..2) { val t = TimelineSynthetic.at(2026, 1, 5) + (week * 7 + d) * DAY; visit(t - 16 * 3600, 600, home.first, home.second, "INFERRED_HOME"); visit(t - 4 * 3600, 480, 51.748, 19.405, "INFERRED_WORK") }
            build()
            for (d in 0..3) visit(at(12, 20 + d) - 12 * 3600, 600, home.first, home.second, "INFERRED_HOME")
        })
    private fun String.words() = split(' ').filter { it.isNotEmpty() }.toSet()
    private fun at(month: Int, day: Int, hour: Int = 12, minute: Int = 0) = TimelineSynthetic.at(2026, month, day, hour, minute)

    private val cases = listOf(
        case("city break", "ITA", "Rome") { move(at(4, 10, 8), 150, "FLYING", home, 41.80 to 12.25); visit(at(4, 10, 13), 2800, 41.8925, 12.4850); move(at(4, 12, 15), 150, "FLYING", 41.80 to 12.25, home) },
        case("change of planes in Frankfurt", "PRT", "Lisbon") { move(at(4, 10, 8), 100, "FLYING", home, 50.0379 to 8.5622); visit(at(4, 10, 9, 45), 130, 50.0379, 8.5622); move(at(4, 10, 12), 180, "FLYING", 50.0379 to 8.5622, 38.774 to -9.134); visit(at(4, 10, 17), 4000, 38.7139, -9.1394) },
        case("a long change with the city seen", "QAT THA", "Doha Bangkok") { move(at(4, 10, 8), 330, "FLYING", home, 25.27 to 51.61); move(at(4, 10, 14), 30, "IN_PASSENGER_VEHICLE", 25.27 to 51.61, 25.286 to 51.533); visit(at(4, 10, 14, 40), 260, 25.2867, 51.5333); move(at(4, 10, 21), 380, "FLYING", 25.27 to 51.61, 13.69 to 100.75); visit(at(4, 11, 6), 5000, 13.7540, 100.5014) },
        case("motorway across Slovakia", "HUN", "Budapest") { move(at(4, 10, 6), 540, "IN_PASSENGER_VEHICLE", home, 47.4979 to 19.0402); visit(at(4, 10, 10, 30), 12, 48.7395, 19.1535); visit(at(4, 10, 16), 3000, 47.4979, 19.0402) },
        case("over Austria", "ITA", "Milan") { move(at(4, 10, 8), 120, "FLYING", home, 45.63 to 8.72); path((0..11).map { Triple(at(4, 10, 8) + it * 600L, 51.0 - it * .48, 18.5 - it * .87) }); visit(at(4, 10, 13), 2500, 45.4642, 9.1900) },
        case("night ferry", "SWE", "Stockholm") { move(at(4, 10, 18), 1000, "IN_FERRY", 54.53 to 18.53, 58.90 to 17.95); path((0..90).map { Triple(at(4, 10, 19) + it * 600L, 54.8 + it * .042, 18.6 - it * .006) }); visit(at(4, 11, 13), 2500, 59.3293, 18.0686) },
        case("one wrong position", "") { visit(at(4, 10, 8), 300, home.first, home.second); position(at(4, 10, 13, 5), 48.8566, 2.3522); position(at(4, 10, 13, 7), 48.8566, 2.3522); visit(at(4, 10, 13, 15), 300, home.first, home.second) },
        case("positions alone", "CZE", "Prague") { move(at(4, 10, 8), 300, "IN_PASSENGER_VEHICLE", home, 50.0755 to 14.4378); for (i in 0..50) position(at(4, 10, 14) + i * 600L, 50.0755 + i % 4 * .0003, 14.4378) },
        case("beside the border", "DEU", "Berlin") { move(at(4, 10, 8), 300, "IN_TRAIN", home, 52.5200 to 13.4050); visit(at(4, 10, 14), 2500, 52.5200, 13.4050); visit(at(4, 12, 14), 200, 52.3450, 14.5560) },
        case("near a World Heritage point", "FRA", "Paris") { move(at(4, 10, 8), 140, "FLYING", home, 49.01 to 2.55); visit(at(4, 10, 13), 2500, 48.8566, 2.3522) },
        case("island by island", "GRC", "Athens") { move(at(6, 10, 8), 160, "FLYING", home, 37.94 to 23.95); visit(at(6, 10, 13), 2000, 37.9838, 23.7275); move(at(6, 12, 7), 460, "IN_FERRY", 37.942 to 23.646, 36.388 to 25.429); visit(at(6, 12, 16), 3000, 36.417, 25.432); move(at(6, 15, 9), 130, "IN_FERRY", 36.388 to 25.429, 35.346 to 25.143); visit(at(6, 15, 13), 3000, 35.3387, 25.1442) },
        case("the same trip on two phones", "ESP", "Madrid") { repeat(2) { move(at(4, 10, 8) + it, 200, "FLYING", home, 40.49 to -3.57); visit(at(4, 10, 13) + it * 60, 2500, 40.4168 + it * .0004, -3.7038) } },
        case("summit without signal", "CHE NOR", "Zurich") { move(at(4, 10, 8), 120, "FLYING", home, 47.46 to 8.55); visit(at(4, 10, 13), 2500, 47.3769, 8.5417); visit(at(7, 1, 12), 400, 61.636, 8.312) },
        case("a tiny state", "ITA VAT", "Rome Vatican_City") { move(at(4, 10, 8), 150, "FLYING", home, 41.80 to 12.25); visit(at(4, 10, 13), 1500, 41.8925, 12.4850); visit(at(4, 11, 16), 240, 41.9039, 12.4534) },
    )

    private class Score(var right: Int = 0, var wrong: Int = 0, var missed: Int = 0) {
        fun add(found: Set<String>, truth: Set<String>) { right += (found intersect truth).size; wrong += (found - truth).size; missed += (truth - found).size }
        val precision get() = if (right + wrong == 0) 1.0 else right.toDouble() / (right + wrong)
        val recall get() = if (right + missed == 0) 1.0 else right.toDouble() / (right + missed)
        override fun toString() = "precision %.3f, recall %.3f (%d right, %d wrong, %d missed)".format(precision, recall, right, wrong, missed)
    }

    @Test fun strongResultsAreNeverWrongAndSuggestionsSayTheyAreSuggestions() = runBlocking {
        val names = TimelinePlaceNames.load(io.tripventory.compose.UiLanguages.fromTag("en"))
        val strong = Score(); val all = Score(); val old = Score(); val cities = Score(); val citiesAll = Score(); val heritage = Score()
        for (c in cases) {
            val file = c.file.file()
            val facts = TimelineFacts(TimelineAnalyzer(atlas).analyze(listOf(file)), atlas, TimelineEdits())
            val certain = facts.countries.filter { !it.home }.map { it.key }.toSet()
            strong.add(certain, c.countries)
            all.add(facts.allCountries.filter { !it.home }.map { it.key }.toSet(), c.countries)
            // The importer without this page offers every visit of the file as it stands.
            old.add(file.visits.mapNotNull { atlas.country(it.lat, it.lon)?.key }.toSet() - "POL", c.countries)
            fun towns(list: List<TimelineClaim>) = list.filter { it.kind == TimelinePlaceKind.CITY && facts.history.zones.none { z -> z.holds(it.place.lat, it.place.lon, 20_000.0) } }.map { names.name(it.id).replace(' ', '_') }.toSet()
            cities.add(towns(facts.claims.filter { it.evidence == TimelineEvidence.STRONG }), c.cities); citiesAll.add(towns(facts.claims), c.cities)
            heritage.add(facts.claims.filter { it.kind == TimelinePlaceKind.UNESCO && it.evidence == TimelineEvidence.STRONG }.map { it.id }.toSet(), c.heritage)
            if (certain != c.countries) println("${c.name}: $certain instead of ${c.countries}; ${facts.history.stays.filter { it.privacy == null }.map { "${it.country} ${it.evidence} ${it.reasons}" }}")
            val t = towns(facts.claims.filter { it.evidence == TimelineEvidence.STRONG }); if (t != c.cities) println("${c.name}: $t instead of ${c.cities}")
        }
        println("TRUTH countries strong: $strong\nTRUTH countries with suggestions: $all\nTRUTH countries, every listed visit: $old\nTRUTH cities strong: $cities\nTRUTH cities with suggestions: $citiesAll\nTRUTH heritage strong: $heritage")
        assertEquals(0, strong.wrong); assertEquals(0, cities.wrong); assertEquals(0, heritage.wrong + heritage.right)
        assertTrue(strong.recall >= .9 && cities.recall >= .9, "$strong $cities")
        assertTrue(old.precision < strong.precision && old.recall < strong.recall)
    }

    /** Cities far enough from each other, one country after another, as one endless journey. */
    private fun grandTour(countries: Int): TimelineSynthetic = TimelineSynthetic(0).apply {
        offset = 120
        val seen = linkedMapOf<String, TimelinePlace>()
        atlas.places.filter { it.kind == TimelinePlaceKind.CITY && it.countries.size == 1 }.forEach { p -> atlas.country(p.lat, p.lon)?.takeIf { it.certain }?.let { if (it.key !in seen) seen[it.key] = p } }
        val stops = seen.values.take(countries); var t = TimelineSynthetic.at(2019, 1, 10)
        stops.forEachIndexed { i, p ->
            visit(t, 2400, p.lat, p.lon)
            stops.getOrNull(i + 1)?.let { n -> move(t + 2460 * 60, 300, TimelineMode.entries[i % 12].google.first(), p.lat to p.lon, n.lat to n.lon) }
            t += 9 * DAY
        }
        visit(t + 30 * DAY, 600, home.first, home.second); visit(t + 33 * DAY, 600, home.first, home.second)
    }

    @Test fun simplifiedRealAtlasDoesNotCertifyHiddenCountryAvoidance() = runBlocking {
        // No exclusion can be certified trivially; when a country is hidden,
        // even a known endpoint or an apparently safe segment is insufficient.
        assertTrue(atlas.certifiesCountryAvoidance(45.0, 5.0, 45.0, 25.0, emptySet()))
        assertFalse(atlas.certifiesCountryAvoidance(45.0, 5.0, 45.0, 25.0, setOf("ITA")))
        assertFalse(atlas.certifiesCountryAvoidance(45.0, 5.0, 45.0, 5.0, setOf("ITA")))
    }

    @Test fun theExampleShowsFarAndNearWaysAndEveryKindOfRide() = runBlocking {
        val facts = TimelineFacts(io.tripventory.compose.motion.host.TimelineFilmHost.read(null), atlas, TimelineEdits())
        for (length in TimelineLength.entries) {
            val plan = checkNotNull(TimelinePlanner.plan(TimelineJourneys.find(facts, atlas), length))
            assertEquals(length.frames, plan.frames)
            assertTrue(plan.carriers.mapNotNull { it.mode }.toSet().containsAll(listOf(TimelineMode.FLIGHT, TimelineMode.TRAIN, TimelineMode.FERRY, TimelineMode.CAR)), "${plan.carriers}")
            assertTrue(plan.titles.size >= 5); assertTrue(plan.labels.isNotEmpty())
        }
    }

    @Test fun aFilmOfAnySizeIsExactAndEverySumAgrees() = runBlocking {
        for (n in listOf(0, 1, 5, 50, 150)) {
            val history = TimelineAnalyzer(atlas).analyze(listOf(grandTour(n).file()))
            val facts = TimelineFacts(history, atlas, TimelineEdits())
            assertTrue(facts.countries.size in n..n + 1, "$n countries became ${facts.countries.size}, without ${history.stays.mapNotNull { it.country }.toSet() - facts.countryKeys}")
            if (n == 0) continue
            // Years with journeys make films, each of its own length and never longer than promised.
            for (year in TimelineJourneys.years(history)) for (length in TimelineLength.entries) {
                val edits = TimelineEdits(length = length).ofYear(year)
                val plan = TimelinePlanner.plan(TimelineJourneys.find(TimelineFacts(history, atlas, edits), atlas), length) ?: continue
                assertTrue(plan.frames <= length.frames); assertEquals(year, plan.year)
                assertEquals(plan.km, plan.kilometres(plan.run.toDouble()), 1.0)
                for (f in 0 until plan.run step 7) { plan.tip(f.toDouble()); plan.look(f.toDouble()); assertTrue(plan.height(f.toDouble()).isFinite()) }
            }
            val hide = TimelineFacts(history, atlas, TimelineEdits(hiddenCountries = setOf(facts.countries.first().key)))
            assertEquals(facts.countries.size - 1, hide.countries.size)
        }
    }

    private companion object { const val DAY = 86_400L }
}

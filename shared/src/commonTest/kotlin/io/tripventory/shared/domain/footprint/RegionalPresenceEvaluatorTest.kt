package io.tripventory.shared.domain.footprint

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Synthetic IDs demonstrate the policy; this is not a published regional catalogue. */
class RegionalPresenceEvaluatorTest {
    private val today = LocalDate(2025, 6, 1)
    private val tomorrow = LocalDate(2025, 6, 2)
    private val nodes = listOf(
        GeoNode("ES", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("AD", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("PL", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("FR", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("BCN", GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
        GeoNode("GRO", GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
        GeoNode("MAD", GeoType.AIRPORT, territorialUnitIds = listOf("ES")),
        GeoNode("KRK", GeoType.AIRPORT, territorialUnitIds = listOf("PL")),
        GeoNode("barcelona", GeoType.CITY, territorialUnitIds = listOf("ES")),
        GeoNode("palma", GeoType.CITY, territorialUnitIds = listOf("ES")),
        GeoNode("valencia", GeoType.CITY, territorialUnitIds = listOf("ES")),
        GeoNode("montserrat", GeoType.ATTRACTION, territorialUnitIds = listOf("ES")),
        GeoNode("sagrada", GeoType.ATTRACTION, withinCityId = "barcelona", territorialUnitIds = listOf("ES")),
        GeoNode("border", GeoType.ATTRACTION, territorialUnitIds = listOf("ES", "FR")),
    ).associateBy { it.id }

    private fun target(id: String) = RegionalPresenceTarget(id, nodes.getValue(id).type)

    private val catalonia = RegionalPresenceCriterion(
        "catalonia", setOf(target("BCN"), target("GRO"), target("barcelona"), target("montserrat"), target("sagrada")),
    )
    private val quartet = listOf(
        catalonia,
        RegionalPresenceCriterion("andorra", setOf(target("AD"))),
        RegionalPresenceCriterion("valencia", setOf(target("valencia"))),
        RegionalPresenceCriterion("balearics", setOf(target("palma"))),
    )

    private fun flight(id: String, from: String, to: String, date: LocalDate = today) =
        FlightSegmentFact(id, from, to, FlightPrecision.DATE_ONLY, date, date)

    private fun footprint(
        flights: List<FlightSegmentFact> = emptyList(),
        stops: List<TripStopFact> = emptyList(),
        visits: List<DirectVisitFact> = emptyList(),
    ) = FootprintPolicy.evaluate(flights, stops, visits, nodes)

    @Test
    fun stayLandingCollectsCriterionWithoutCollectingBarcelona() {
        for (airport in listOf("BCN", "GRO")) {
            val flights = listOf(flight("arrival", "KRK", airport))
            val footprint = footprint(flights)
            val progress = RegionalPresenceEvaluator.evaluate(quartet, footprint, flights)
            assertEquals(listOf("catalonia"), progress.filter { it.collected }.map { it.criterionId })
            assertEquals(BecauseKind.STAY_LANDING, progress.first().evidence.single().because.kind)
            assertEquals("arrival", progress.first().evidence.single().because.sourceId)
            assertTrue(footprint.cities.isEmpty())
        }
    }

    @Test
    fun sameDayTransitDoesNotCountButNextDayAndCountOverrideDo() {
        val inbound = flight("in", "KRK", "BCN")
        val onward = flight("out", "BCN", "MAD")
        val transit = listOf(inbound, onward)
        assertFalse(RegionalPresenceEvaluator.evaluate(quartet, footprint(transit), transit).first().collected)
        val next = listOf(inbound, flight("out", "BCN", "MAD", tomorrow))
        assertTrue(RegionalPresenceEvaluator.evaluate(quartet, footprint(next), next).first().collected)
        val forced = listOf(inbound.copy(landingOverride = LandingOverride.COUNT), onward)
        assertTrue(RegionalPresenceEvaluator.evaluate(quartet, footprint(forced), forced).first().collected)
        val suppressed = listOf(inbound.copy(landingOverride = LandingOverride.TRANSIT))
        assertFalse(RegionalPresenceEvaluator.evaluate(quartet, footprint(suppressed), suppressed).first().collected)
    }

    @Test
    fun cancelledDepartureOnlyGroundAirportAndCountryOnlyDoNotQualify() {
        val flights = listOf(flight("cancelled", "KRK", "BCN").copy(cancelled = true), flight("out", "BCN", "MAD"))
        val fp = footprint(flights, visits = listOf(DirectVisitFact("country", "ES"), DirectVisitFact("ground", "BCN")))
        assertFalse(RegionalPresenceEvaluator.evaluate(quartet, fp, flights).first().collected)
        assertTrue("ES" in fp.countedCountries)
    }

    @Test
    fun roadTripAndAttractionsAreAlternativeEvidenceNotExtraSlots() {
        val flights = listOf(flight("arrival", "KRK", "BCN"))
        val fp = footprint(flights, stops = listOf(TripStopFact("road", "barcelona")),
            visits = listOf(DirectVisitFact("sight", "montserrat"), DirectVisitFact("church", "sagrada")))
        val collected = RegionalPresenceEvaluator.evaluate(quartet, fp, flights).filter { it.collected }
        assertEquals(1, collected.size)
        assertEquals(setOf("arrival", "road", "sight", "church"), collected.single().evidence.map { it.because.sourceId }.toSet())
    }

    @Test
    fun anotherSpanishRegionNeverCompletesCatalonia() {
        val fp = footprint(stops = listOf(TripStopFact("road", "palma"), TripStopFact("road2", "valencia")))
        val progress = RegionalPresenceEvaluator.evaluate(quartet, fp, emptyList())
        assertEquals(listOf("valencia", "balearics"), progress.filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun correctionAndRestoreRecomputeWithoutSyntheticVisits() {
        val flights = listOf(flight("arrival", "KRK", "BCN"))
        val before = RegionalPresenceEvaluator.evaluate(quartet, footprint(flights), flights)
        val corrected = flights.map { it.copy(landingOverride = LandingOverride.TRANSIT) }
        assertFalse(RegionalPresenceEvaluator.evaluate(quartet, footprint(corrected), corrected).first().collected)
        assertEquals(before, RegionalPresenceEvaluator.evaluate(quartet, footprint(flights), flights))
    }

    @Test
    fun unresolvedBorderEvidenceAndUnverifiedTerritoryCannotQualify() {
        val fp = footprint(visits = listOf(DirectVisitFact("border-visit", "border"), DirectVisitFact("andorra-visit", "AD")))
        val criteria = listOf(RegionalPresenceCriterion("side", setOf(target("border"))), quartet[1])
        assertTrue(RegionalPresenceEvaluator.evaluate(criteria, fp, emptyList()).none { it.collected })
        val independent = mapOf("AD" to fp.territorialUnits.getValue("AD"))
        val progress = RegionalPresenceEvaluator.evaluate(criteria, fp, emptyList(), independent)
        assertEquals(listOf("andorra"), progress.filter { it.collected }.map { it.criterionId })
    }

    @Test
    fun rejectsEmptyOrDuplicateCriteriaAndUnsupportedTargets() {
        assertFailsWith<IllegalArgumentException> { RegionalPresenceCriterion("empty", emptySet()) }
        assertFailsWith<IllegalArgumentException> { RegionalPresenceTarget("hub", GeoType.TRANSPORT_HUB) }
        assertFailsWith<IllegalArgumentException> {
            RegionalPresenceEvaluator.evaluate(listOf(catalonia, catalonia), footprint(), emptyList())
        }
    }

    @Test
    fun boundedReadUsesExistingThresholdDecisionAndPlannedOnwardContext() {
        val arrival = flight("in", "KRK", "BCN").copy(
            precision = FlightPrecision.TIMED, departUtcMs = 0L, arriveUtcMs = 3_600_000L,
        )
        val onward = flight("out", "BCN", "GRO").copy(
            precision = FlightPrecision.TIMED, departUtcMs = 25_200_000L, arriveUtcMs = 28_800_000L,
            contextOnly = true,
        )
        fun sources(threshold: Int, override: LandingOverride? = null): List<String> {
            val facts = listOf(arrival.copy(landingOverride = override), onward)
            val fp = FootprintPolicy.evaluate(facts, emptyList(), emptyList(), nodes, threshold)
            return RegionalPresenceEvaluator.evaluateBounded(quartet, fp, facts, setOf("AD"))
                .first().evidence.map { it.because.sourceId }
        }
        assertEquals(listOf("in"), sources(360))
        assertEquals(emptyList(), sources(361))
        assertEquals(listOf("in"), sources(361, LandingOverride.COUNT))
        assertEquals(emptyList(), sources(360, LandingOverride.TRANSIT))
    }

    @Test
    fun fixedIsoExcludesAncestorOnlyAndAcceptsFirstUnitWithoutPersonalCountryCredit() {
        val graph = nodes + listOf(
            GeoNode("AD", GeoType.TERRITORIAL_UNIT, countsAsCountry = false),
            GeoNode("child", GeoType.TERRITORIAL_UNIT, territorialUnitIds = listOf("AD")),
            GeoNode("nested", GeoType.ATTRACTION, territorialUnitIds = listOf("child")),
            GeoNode("capital", GeoType.CITY, territorialUnitIds = listOf("AD")),
        ).associateBy { it.id }
        val visits = listOf("child", "nested", "capital", "AD").map { DirectVisitFact("at-$it", it) }
        val fp = FootprintPolicy.evaluate(emptyList(), emptyList(), visits, graph)
        assertTrue(fp.countedCountries.isEmpty())
        assertEquals(4, fp.territorialUnits.getValue("AD").size)
        val results = RegionalPresenceEvaluator.evaluateBounded(quartet, fp, emptyList(), setOf("AD"))
        assertEquals(listOf("andorra"), results.filter { it.collected }.map { it.criterionId })
        assertEquals(setOf("at-AD", "at-capital"), results[1].evidence.map { it.because.sourceId }.toSet())
        assertFalse(RegionalPresenceEvaluator.evaluateBounded(quartet, fp, emptyList(), emptySet())[1].collected)
    }

    @Test
    fun boundedReadDeduplicatesOneVisitThroughTwoTargetsAndKeepsStableAlternatives() {
        fun read(visits: List<DirectVisitFact>): List<String> {
            val fp = FootprintPolicy.evaluate(
                emptyList(), emptyList(), visits, nodes,
                achievements = listOf(AchievementVisitFact("badge", "montserrat")),
            )
            return RegionalPresenceEvaluator.evaluateBounded(quartet, fp, emptyList(), emptySet())
                .first().evidence.map { it.because.sourceId }
        }
        val church = DirectVisitFact("church", "sagrada")
        assertEquals(listOf("church"), read(listOf(church)))
        val alternatives = (1..100).map { DirectVisitFact("sight-$it", "montserrat") }
        val all = alternatives + church
        assertEquals(listOf("sight-1", "sight-10", "sight-100"), read(all))
        assertEquals(read(all), read(all.reversed()))
        assertEquals(emptyList(), read(emptyList()))
    }
}

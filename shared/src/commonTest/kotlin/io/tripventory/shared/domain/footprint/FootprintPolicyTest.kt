package io.tripventory.shared.domain.footprint

import io.tripventory.shared.domain.TravelMode
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FootprintPolicyTest {
    private val min = 60_000L
    private val d1 = LocalDate(2025, 3, 1)
    private val d2 = LocalDate(2025, 3, 2)

    private val nodes = listOf(
        GeoNode("PT", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("MAD", GeoType.TERRITORIAL_UNIT, territorialUnitIds = listOf("PT")),
        GeoNode("UK", GeoType.TERRITORIAL_UNIT, countsAsCountry = true, replacedBy = setOf("ENG")),
        GeoNode("ENG", GeoType.TERRITORIAL_UNIT, territorialUnitIds = listOf("UK"), countsAsCountry = true),
        GeoNode("FR", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("IT", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("LIS", GeoType.AIRPORT, territorialUnitIds = listOf("PT")),
        GeoNode("FNC", GeoType.AIRPORT, territorialUnitIds = listOf("MAD")),
        GeoNode("LHR", GeoType.AIRPORT, territorialUnitIds = listOf("ENG")),
        GeoNode("ROME", GeoType.CITY, territorialUnitIds = listOf("IT")),
        GeoNode("COLO", GeoType.ATTRACTION, withinCityId = "ROME", territorialUnitIds = listOf("IT")),
        GeoNode("MP", GeoType.ATTRACTION, territorialUnitIds = listOf("FR", "IT")),
    ).associateBy { it.id }

    private fun timed(id: String, from: String, to: String, dep: Long, arr: Long, date: LocalDate = d1) =
        FlightSegmentFact(id, from, to, FlightPrecision.TIMED, date, date, dep, arr)

    private fun dateOnly(id: String, from: String, to: String, dep: LocalDate, arr: LocalDate = dep) =
        FlightSegmentFact(id, from, to, FlightPrecision.DATE_ONLY, dep, arr)

    private fun eval(flights: List<FlightSegmentFact> = emptyList(), stops: List<TripStopFact> = emptyList(), visits: List<DirectVisitFact> = emptyList()) =
        FootprintPolicy.evaluate(flights, stops, visits, nodes)

    @Test
    fun confirmedTransportArrivalsRequireAdjacentDistinctCityStopsWithTheSameMode() {
        val paris = GeoNode("PARIS", GeoType.CITY, territorialUnitIds = listOf("FR"))
        val from = TripStopFact("from", "PARIS", travelMode = TravelMode.TRAIN)
        val to = TripStopFact("to", "ROME", travelMode = TravelMode.TRAIN, previousStopId = "from")
        val milestone = AchievementVisitFact("milestone", "COLO", criterionSlug = "test")
        fun resolve(stops: List<TripStopFact>) = FootprintPolicy.evaluate(emptyList(), stops, emptyList(),
            nodes + (paris.id to paris), achievements = listOf(milestone))
        val r = resolve(listOf(from, to))
        assertEquals(listOf(TransportArrivalFact("from", "to", "PARIS", "ROME", TravelMode.TRAIN)), r.transportArrivals)
        assertEquals(listOf(milestone), r.confirmedExperiences)
        assertTrue(resolve(listOf(to)).transportArrivals.isEmpty())
        assertTrue(resolve(listOf(from, to.copy(travelMode = TravelMode.BUS))).transportArrivals.isEmpty())
        assertTrue(resolve(listOf(from, to.copy(entityId = "PARIS"))).transportArrivals.isEmpty())
        assertTrue(resolve(listOf(from, to.copy(entityId = "LHR"))).transportArrivals.isEmpty())
    }

    @Test
    fun reviewedAttractionCreditsOnePlaceAndKeepsCanonicalTrainArrival() {
        val paris = GeoNode("PARIS", GeoType.CITY, territorialUnitIds = listOf("FR"))
        val from = TripStopFact("from", "PARIS", travelMode = TravelMode.TRAIN)
        val to = TripStopFact("to", "ROME", travelMode = TravelMode.TRAIN, previousStopId = "from", occurredOn = d2, visitEntityId = "COLO")
        val allNodes = nodes + (paris.id to paris)
        val result = FootprintPolicy.evaluate(emptyList(), listOf(from, to), emptyList(), allNodes)
        assertEquals(listOf(TransportArrivalFact("from", "to", "PARIS", "ROME", TravelMode.TRAIN)), result.transportArrivals)
        assertEquals(1, result.places.getValue("COLO").size)
        assertEquals(1, result.cities.getValue("ROME").size)
        assertTrue("IT" in result.countedCountries)
        val missing = FootprintPolicy.evaluate(emptyList(), listOf(from, to), emptyList(), allNodes - "COLO")
        assertTrue(missing.places.isEmpty())
        assertTrue("ROME" in missing.cities)
        val forged = FootprintPolicy.evaluate(emptyList(), listOf(from, to.copy(visitEntityId = "MP")), emptyList(), allNodes)
        assertTrue(forged.places.isEmpty())
        assertTrue("ROME" in forged.cities)
    }

    @Test
    fun repeatedPathTemplatesRetainEveryActualFactAndDate() {
        val cyclic = nodes + ("PT" to nodes.getValue("PT").copy(territorialUnitIds = listOf("MAD")))
        val flights = listOf(timed("first", "LIS", "FNC", 0, 100 * min, d1),
            timed("second", "LIS", "FNC", 200 * min, 300 * min, d2))
        val result = FootprintPolicy.evaluate(flights, emptyList(), emptyList(), cyclic)
        val paths = result.territorialUnits.getValue("PT")
        assertEquals(listOf("first", "second"), paths.map { it.sourceId })
        assertEquals(listOf(d1, d2), paths.map { it.occurredOn })
        assertTrue(paths.all { it.path == listOf("FNC", "MAD", "PT") })
        assertEquals(2, result.territorialUnits.getValue("MAD").size)
    }

    @Test
    fun takeoffNeverCountsACountryAndUnlinkedLandingIsFlownTransit() {
        val r = eval(listOf(timed("a", "LIS", "LHR", 0, 100 * min), timed("b", "LHR", "FR", 120 * min, 200 * min)))
        assertEquals(setOf(AirportState.FLOWN_TRANSIT), r.airports.getValue("LIS").states)
        assertEquals(LandingClass.TRANSIT, r.landings["a"])
        assertFalse("PT" in r.countedCountries)
        assertFalse("UK" in r.countedCountries)
    }

    @Test
    fun longStayCountsCountryWithBecauseAndReplacementsHideUk() {
        val r = eval(listOf(timed("a", "LIS", "LHR", 0, 100 * min), timed("b", "LHR", "LIS", 600 * min, 700 * min)))
        assertEquals(LandingClass.STAY, r.landings["a"])
        assertEquals(setOf(AirportState.FLOWN_GATEWAY), r.airports.getValue("LHR").states)
        assertTrue("ENG" in r.countedCountries)
        assertFalse("UK" in r.countedCountries)
        assertEquals(BecauseKind.STAY_LANDING, r.territorialUnits.getValue("ENG").single().kind)
        assertTrue("UK" in r.territorialUnits)
        assertTrue(r.cities.isEmpty()) // airport arrival never counts a city
    }

    @Test
    fun plannedFlightIsOnwardContextOnlyAndYieldsNoEvidence() {
        val landed = timed("a", "LIS", "LHR", 0, 100 * min)
        val plan = timed("p", "LHR", "FNC", 160 * min, 400 * min).copy(contextOnly = true)
        val r = eval(listOf(landed, plan))
        assertEquals(LandingClass.TRANSIT, r.landings["a"]) // 60 min layover before the planned onward flight
        assertEquals(setOf("a"), r.landings.keys)
        assertFalse("ENG" in r.countedCountries)
        assertFalse("PT" in r.countedCountries) // the plan's landing earns nothing
        assertEquals(setOf("LIS", "LHR"), r.airports.keys)
    }

    @Test
    fun plannedFlightAloneCreatesNothing() {
        val r = eval(listOf(timed("p", "LIS", "LHR", 0, 100 * min).copy(contextOnly = true)))
        assertTrue(r.airports.isEmpty() && r.landings.isEmpty() && r.countedCountries.isEmpty())
    }

    @Test
    fun finalLandingWithNoOnwardFlightIsAStay() {
        val r = eval(listOf(timed("a", "LIS", "LHR", 0, 100 * min)))
        assertEquals(LandingClass.STAY, r.landings["a"])
        assertTrue("ENG" in r.countedCountries)
    }

    @Test
    fun dateOnlySameDayOnwardIsTransitAndNextDayIsStay() {
        val same = eval(listOf(dateOnly("a", "LIS", "LHR", d1), dateOnly("b", "LHR", "FR", d1)))
        assertEquals(LandingClass.TRANSIT, same.landings["a"])
        assertFalse("ENG" in same.countedCountries)
        val next = eval(listOf(dateOnly("a", "LIS", "LHR", d1), dateOnly("b", "LHR", "FR", d2)))
        assertEquals(LandingClass.STAY, next.landings["a"])
        assertTrue("ENG" in next.countedCountries)
    }

    @Test
    fun overridesAndCancelledFlights() {
        val forced = listOf(dateOnly("a", "LIS", "LHR", d1).copy(landingOverride = LandingOverride.COUNT), dateOnly("b", "LHR", "FR", d1))
        assertEquals(LandingClass.STAY, eval(forced).landings["a"])
        val cancelledOnward = listOf(dateOnly("a", "LIS", "LHR", d1), dateOnly("b", "LHR", "FR", d1).copy(cancelled = true))
        val r = eval(cancelledOnward)
        assertEquals(LandingClass.STAY, r.landings["a"])
        assertFalse("b" in r.landings)
    }

    @Test
    fun integralIslandCountsPortugalThroughStandardStayRules() {
        val r = eval(listOf(timed("a", "LIS", "FNC", 0, 100 * min)))
        assertTrue("PT" in r.countedCountries)
        assertEquals(listOf("MAD", "PT"), r.territorialUnits.keys.toList())
    }

    @Test
    fun attractionPropagatesToCityOnlyWithinBoundaryAndToCountry() {
        val r = eval(visits = listOf(DirectVisitFact("v", "COLO")))
        assertTrue("ROME" in r.cities)
        assertEquals(listOf("COLO", "ROME"), r.cities.getValue("ROME").single().path)
        assertTrue("IT" in r.countedCountries)
        val noBoundary = FootprintPolicy.evaluate(emptyList(), emptyList(), listOf(DirectVisitFact("v", "COLO")),
            nodes + ("COLO" to nodes.getValue("COLO").copy(withinCityId = null)))
        assertTrue(noBoundary.cities.isEmpty())
    }

    @Test
    fun transboundarySightNeedsExplicitSide() {
        val unresolved = eval(stops = listOf(TripStopFact("s", "MP")))
        assertTrue(unresolved.countedCountries.isEmpty())
        assertEquals("s", unresolved.unresolved.single().factId)
        val chosen = eval(stops = listOf(TripStopFact("s", "MP", selectedTerritorialUnitId = "FR")))
        assertEquals(setOf("FR"), chosen.countedCountries)
    }

    @Test
    fun oneVisitCanSpanSeveralCountrySides() {
        val both = eval(visits = listOf(DirectVisitFact("v", "MP", selectedTerritorialUnitId = "FR", additionalTerritorialUnitIds = listOf("IT"))))
        assertTrue("FR" in both.countedCountries && "IT" in both.countedCountries)
        assertEquals(1, both.places.getValue("MP").size)
        assertTrue(both.unresolved.isEmpty())
        // A side the place does not lie in is ignored; an empty selection stays unresolved.
        val stray = eval(visits = listOf(DirectVisitFact("v", "MP", selectedTerritorialUnitId = "FR", additionalTerritorialUnitIds = listOf("ES"))))
        assertEquals(setOf("FR"), stray.countedCountries)
        assertEquals("v", eval(visits = listOf(DirectVisitFact("v", "MP"))).unresolved.single().factId)
    }

    @Test
    fun groundVisitToAirportCountsOnlyTheAirport() {
        val r = eval(visits = listOf(DirectVisitFact("v", "LIS")))
        assertEquals(setOf(AirportState.GROUND_VISITED), r.airports.getValue("LIS").states)
        assertTrue(r.countedCountries.isEmpty() && r.cities.isEmpty())
    }

    @Test
    fun thresholdBoundaryAndMissingUtcAreSafe() {
        val at = eval(listOf(timed("a", "LIS", "LHR", 0, 100 * min), timed("b", "LHR", "FR", 460 * min, 500 * min)))
        assertEquals(LandingClass.STAY, at.landings["a"])
        val under = eval(listOf(timed("a", "LIS", "LHR", 0, 100 * min), timed("b", "LHR", "FR", 459 * min, 500 * min)))
        assertEquals(LandingClass.TRANSIT, under.landings["a"])
        val noUtc = eval(listOf(timed("a", "LIS", "LHR", 0, 0).copy(arriveUtcMs = null), timed("b", "LHR", "FR", 1, 2)))
        assertEquals(LandingClass.TRANSIT, noUtc.landings["a"])
    }

    @Test
    fun directVisitToReplacedUnitIsUnresolved() {
        val r = eval(visits = listOf(DirectVisitFact("v", "UK")))
        assertTrue(r.countedCountries.isEmpty())
        assertEquals("v", r.unresolved.single().factId)
    }

    @Test
    fun directlyVisitedAttractionsAreExposedAsPlacesWithProvenance() {
        val r = eval(visits = listOf(DirectVisitFact("v1", "COLO")), stops = listOf(TripStopFact("s1", "ROME")))
        assertEquals(listOf(BecauseKind.DIRECT_VISIT), r.places.getValue("COLO").map { it.kind })
        assertFalse("ROME" in r.places) // a city is a city fact, not a place
    }

    @Test
    fun becauseCarriesTheFactDateAndUndatedFactsStayUndated() {
        val dated = LocalDate(2018, 8, 3)
        val r = eval(
            stops = listOf(TripStopFact("s1", "ROME", occurredOn = dated)),
            visits = listOf(DirectVisitFact("v1", "ROME")),
        )
        val because = r.territorialUnits.getValue("IT").associateBy { it.sourceId }
        assertEquals(dated, because.getValue("s1").occurredOn)
        assertEquals(null, because.getValue("v1").occurredOn)
    }
}

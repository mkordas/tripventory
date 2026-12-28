package io.tripventory.shared.domain.footprint

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TripUniqueContributionTest {
    private val nodes = listOf(
        GeoNode("FR", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("DE", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("IT", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("PARIS", GeoType.CITY, territorialUnitIds = listOf("FR")),
        GeoNode("LYON", GeoType.CITY, territorialUnitIds = listOf("FR")),
        GeoNode("BERLIN", GeoType.CITY, territorialUnitIds = listOf("DE")),
        GeoNode("ROME", GeoType.CITY, territorialUnitIds = listOf("IT")),
        GeoNode("CDG", GeoType.AIRPORT, territorialUnitIds = listOf("FR")),
        GeoNode("FCO", GeoType.AIRPORT, territorialUnitIds = listOf("IT")),
    ).associateBy { it.id }

    private fun stop(id: String, city: String, trip: String) = TripStopFact(id, city, roadTripId = trip)

    @Test
    fun twoTripsInOneCountryKeepTheCountryAndCreditEachUniqueCity() {
        val stops = listOf(stop("s-paris", "PARIS", "trip-a"), stop("s-lyon", "LYON", "trip-b"))
        val onlyA = TripUniqueContribution.evaluate("trip-a", emptyList(), stops, emptyList(), nodes)
        assertTrue(onlyA.countries.isEmpty())
        assertEquals(listOf(TripUniqueItem("PARIS", "s-paris")), onlyA.cities)
        val onlyB = TripUniqueContribution.evaluate("trip-b", emptyList(), stops, emptyList(), nodes)
        assertTrue(onlyB.countries.isEmpty())
        assertEquals(listOf(TripUniqueItem("LYON", "s-lyon")), onlyB.cities)
    }

    @Test
    fun equalNetCountryCountStillReportsTheLostCountryId() {
        val stops = listOf(stop("s-paris", "PARIS", "trip-a"), stop("s-berlin", "BERLIN", "trip-b"))
        val onlyA = TripUniqueContribution.evaluate("trip-a", emptyList(), stops, emptyList(), nodes)
        assertEquals(listOf(TripUniqueItem("FR", "s-paris")), onlyA.countries)
        assertEquals(listOf(TripUniqueItem("PARIS", "s-paris")), onlyA.cities)
        val before = FootprintPolicy.evaluate(emptyList(), stops, emptyList(), nodes)
        val after = FootprintPolicy.evaluate(emptyList(), stops.filter { it.roadTripId != "trip-a" }, emptyList(), nodes)
        assertEquals(setOf("FR", "DE"), before.countedCountries)
        assertEquals(setOf("DE"), after.countedCountries)
        assertEquals(setOf("FR"), before.countedCountries - after.countedCountries)
        // Count-only comparison would hide a same-size ID swap; unique credit is the lost ID.
        assertEquals(1, (before.countedCountries - after.countedCountries).size)
    }

    @Test
    fun independentVisitAndStayFlightKeepCredit() {
        val day = kotlinx.datetime.LocalDate(2025, 3, 1)
        val stops = listOf(stop("s-paris", "PARIS", "trip-a"), stop("s-rome", "ROME", "trip-a"))
        val visits = listOf(DirectVisitFact("v-paris", "PARIS"), DirectVisitFact("v-rome", "ROME"))
        val flights = listOf(
            FlightSegmentFact("in", "CDG", "FCO", FlightPrecision.TIMED, day, day, 0, 2 * 60 * 60_000L),
            FlightSegmentFact("out", "FCO", "CDG", FlightPrecision.TIMED, day, day, 10 * 60 * 60_000L, 12 * 60 * 60_000L),
        )
        val result = TripUniqueContribution.evaluate("trip-a", flights, stops, visits, nodes)
        assertTrue(result.countries.none { it.entityId == "FR" || it.entityId == "IT" })
        assertTrue(result.cities.none { it.entityId == "PARIS" || it.entityId == "ROME" })
        assertTrue(result.isEmpty)
        val countryOnly = TripUniqueContribution.evaluate(
            "trip-a", flights, stops, listOf(DirectVisitFact("v-paris", "PARIS")), nodes,
        )
        assertTrue(countryOnly.countries.none { it.entityId == "IT" })
        assertEquals(listOf(TripUniqueItem("ROME", "s-rome")), countryOnly.cities)
    }

    @Test
    fun tripWithNoEligibleStopAddsNothing() {
        val stops = listOf(stop("s-paris", "PARIS", "trip-a"))
        val result = TripUniqueContribution.evaluate("trip-missing", emptyList(), stops, emptyList(), nodes)
        assertTrue(result.isEmpty)
    }
}

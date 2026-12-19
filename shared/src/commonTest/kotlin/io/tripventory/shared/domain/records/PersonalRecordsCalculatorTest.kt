package io.tripventory.shared.domain.records

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalRecordsCalculatorTest {
    private val waw = GeoCoordinate(52.17, 20.97)
    private val jfk = GeoCoordinate(40.64, -73.78)
    private val syd = GeoCoordinate(-33.94, 151.18)
    private val lhr = GeoCoordinate(51.47, -0.45)

    private fun flight(id: String, o: String, d: String, oc: GeoCoordinate?, dc: GeoCoordinate?, year: Int = 2024, month: Int = 1, type: String? = null, tail: String? = null, airline: String? = null) =
        RecordFlight(id, o, d, o, d, oc, dc, year, month, type, tail, airline)

    private fun compute(
        airports: List<RecordSite> = emptyList(), places: List<RecordSite> = emptyList(), countries: List<RecordCountry> = emptyList(),
        flights: List<RecordFlight> = emptyList(), trips: List<RecordTrip> = emptyList(), tiers: Map<String, RarityTier> = emptyMap()
    ) = PersonalRecordsCalculator.compute(airports, places, countries, flights, trips, tiers)

    @Test
    fun noDataGivesEmptyRecordsNeverInvented() {
        assertTrue(compute().isEmpty)
    }

    @Test
    fun cardinalExtremesPickTheMostNorthSouthEastWest() {
        val r = compute(airports = listOf(RecordSite("1", "WAW", waw), RecordSite("2", "JFK", jfk), RecordSite("3", "SYD", syd)))
        assertEquals("WAW", r.airportExtremes[Extreme.NORTH]?.label)
        assertEquals("SYD", r.airportExtremes[Extreme.SOUTH]?.label)
        assertEquals("SYD", r.airportExtremes[Extreme.EAST]?.label)
        assertEquals("JFK", r.airportExtremes[Extreme.WEST]?.label)
        assertNull(r.airportExtremes[Extreme.HIGHEST], "no elevation known, so no highest record")
    }

    @Test
    fun highestIgnoresUnknownElevationAndSitesWithoutCoordinatesStillCanBeHighest() {
        val r = compute(places = listOf(RecordSite("a", "Low", waw, 100), RecordSite("b", "Peak", null, 4000), RecordSite("c", "Unknown", jfk, null)))
        assertEquals("Peak", r.placeExtremes[Extreme.HIGHEST]?.label)
        assertEquals(4000.0, r.placeExtremes[Extreme.HIGHEST]?.value)
        assertEquals("Low", r.placeExtremes[Extreme.NORTH]?.label)
    }

    @Test
    fun rarestPicksHighestTierAndIgnoresUnrated() {
        val r = compute(
            countries = listOf(RecordCountry("PL", "Poland", RarityTier.COMMON), RecordCountry("BT", "Bhutan", RarityTier.EPIC), RecordCountry("XX", "Unrated", null)),
            airports = listOf(RecordSite("1", "A", waw, tier = RarityTier.RARE), RecordSite("2", "B", jfk, tier = RarityTier.MYTHIC)),
            flights = listOf(flight("f", "A", "B", null, null, type = "B744"), flight("g", "A", "B", null, null, type = "A320")),
            tiers = mapOf("B744" to RarityTier.RARE, "A320" to RarityTier.COMMON)
        )
        assertEquals("Bhutan", r.rarestCountry?.label)
        assertEquals("B", r.rarestAirport?.label)
        assertEquals("B744", r.rarestAircraft?.label)
        assertNull(r.rarestPlace)
    }

    @Test
    fun longestAndShortestSkipFlightsWithoutCoordinates() {
        val r = compute(flights = listOf(
            flight("1", "WAW", "LHR", waw, lhr), flight("2", "LHR", "SYD", lhr, syd), flight("3", "X", "Y", null, null)
        ))
        assertEquals("LHR → SYD", r.longestFlight?.label)
        assertEquals("WAW → LHR", r.shortestFlight?.label)
        assertTrue(r.longestFlight!!.value!! > 16_000.0)
    }

    @Test
    fun frequencyRecordsCountFlightsEvenWithoutCoordinates() {
        val r = compute(flights = listOf(
            flight("1", "A", "B", null, null, 2023, 5, "A320", "SP-1", "LOT"),
            flight("2", "A", "B", null, null, 2024, 5, "A320", "SP-1", "LOT"),
            flight("3", "A", "B", null, null, 2024, 5, "B744", "SP-2", "KLM")
        ))
        assertEquals("A → B", r.mostFlownRoute?.label); assertEquals(3.0, r.mostFlownRoute?.value)
        assertEquals("A320", r.mostFlownAircraft?.label)
        assertEquals("SP-1", r.mostFlownTail?.label)
        assertEquals("LOT", r.mostFlownAirline?.label)
        assertEquals("2024-05", r.busiestMonth?.label); assertEquals(2.0, r.busiestMonth?.value)
        assertEquals("2024", r.busiestYear?.label)
    }

    @Test
    fun missingAircraftTailAirlineAreNotCountedAsAnUnknownBucket() {
        val r = compute(flights = listOf(flight("1", "A", "B", null, null), flight("2", "A", "B", null, null)))
        assertNull(r.mostFlownAircraft); assertNull(r.mostFlownTail); assertNull(r.mostFlownAirline)
    }

    @Test
    fun blankKeysAreNotCounted() {
        val r = compute(flights = listOf(flight("1", "A", "B", null, null, airline = " "), flight("2", "A", "B", null, null, airline = "")))
        assertNull(r.mostFlownAirline)
    }

    @Test
    fun ties_breakAlphabetically() {
        val r = compute(flights = listOf(flight("1", "A", "B", null, null, airline = "ZZ"), flight("2", "A", "B", null, null, airline = "AA")))
        assertEquals("AA", r.mostFlownAirline?.label)
    }

    @Test
    fun longestTripLabelsGpsVersusStraightLine() {
        val r = compute(trips = listOf(
            RecordTrip("1", "Road", gpsKm = 3000.0, straightLineKm = 900.0),
            RecordTrip("2", "Flyover", straightLineKm = 2000.0),
            RecordTrip("3", "Empty")
        ))
        val e = assertNotNull(r.longestTrip)
        assertEquals("Road", e.label)
        assertEquals(RecordDistanceBasis.GPS_RECORDED, e.basis)
        assertEquals(3000.0, e.value, "a trip with GPS uses its GPS distance, not the shorter straight line")
    }

    @Test
    fun straightLineTripIsLabelledAsEstimate() {
        val e = assertNotNull(compute(trips = listOf(RecordTrip("2", "Flyover", straightLineKm = 2000.0))).longestTrip)
        assertEquals(RecordDistanceBasis.STRAIGHT_LINE_ESTIMATE, e.basis)
    }

    @Test
    fun catalogueHighestTiesCountDistinctSitesAndOrderByLabelThenId() {
        val r = compute(places = listOf(
            RecordSite("p-b", "Beta", elevationMeters = 2500), RecordSite("p-a2", "Alpha", elevationMeters = 2500),
            RecordSite("p-a1", "Alpha", elevationMeters = 2500), RecordSite("p-low", "Low", elevationMeters = 100)
        ))
        val highest = r.placeExtremes.getValue(Extreme.HIGHEST)
        assertEquals("Alpha", highest.label)
        assertEquals("p-a1", highest.sourceId)
        assertEquals(3, highest.tieCount)
        assertEquals(2500.0, highest.value)
    }

    @Test
    fun observedElevationIsSeparateFromCataloguePinAndAbsentWithoutObservation() {
        val places = listOf(RecordSite("p", "Peak", elevationMeters = 2500))
        val none = PersonalRecordsCalculator.compute(emptyList(), places, emptyList(), emptyList())
        assertTrue(none.observedElevations.isEmpty(), "no observation never becomes 0 m")
        assertEquals(2500.0, none.placeExtremes[Extreme.HIGHEST]?.value)

        val r = PersonalRecordsCalculator.compute(
            emptyList(), places, emptyList(), emptyList(),
            observedHighest = ObservedElevation(1900, "Peak", "p", 2), observedLowest = ObservedElevation(-430, "Dead Sea", "d")
        )
        assertEquals(1900.0, r.observedElevations[Extreme.HIGHEST]?.value)
        assertEquals(2, r.observedElevations[Extreme.HIGHEST]?.tieCount)
        assertEquals(-430.0, r.observedElevations[Extreme.LOWEST]?.value)
        assertEquals(2500.0, r.placeExtremes[Extreme.HIGHEST]?.value, "catalogue fact stays untouched")
        assertTrue(!r.isEmpty)
    }

    @Test
    fun explicitObservedZeroIsARecord() {
        val r = PersonalRecordsCalculator.compute(
            emptyList(), emptyList(), emptyList(), emptyList(),
            observedHighest = ObservedElevation(0, "Shore", "s"), observedLowest = ObservedElevation(0, "Shore", "s")
        )
        assertEquals(0.0, r.observedElevations[Extreme.HIGHEST]?.value)
        assertEquals(0.0, r.observedElevations[Extreme.LOWEST]?.value)
    }
}

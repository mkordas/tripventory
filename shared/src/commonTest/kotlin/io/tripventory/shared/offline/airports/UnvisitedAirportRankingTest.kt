package io.tripventory.shared.offline.airports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class UnvisitedAirportRankingTest {
    private val atl = airport("ATL", passengers = 104_000_000, year = 2023)
    private val dxb = airport("DXB", passengers = 87_000_000, year = 2023)
    private val lhr = airport("LHR", passengers = 79_000_000, year = 2023)
    private val krk = airport("KRK", passengers = 9_000_000, year = 2023)
    private val noData = airport("ZZZ")
    private val all = listOf(krk, noData, lhr, atl, dxb)

    @Test
    fun ranksByPassengersDescendingAndSkipsAirportsWithoutFigures() {
        assertEquals(listOf("ATL", "DXB", "LHR", "KRK"), UnvisitedAirportRanking.top(all, emptySet()).map { it.iataCode })
    }

    @Test
    fun visitedAirportsAreExcluded() {
        val top = UnvisitedAirportRanking.top(all, setOf(atl.geoEntityId, lhr.geoEntityId))
        assertEquals(listOf("DXB", "KRK"), top.map { it.iataCode })
    }

    @Test
    fun limitIsClampedAndApplied() {
        assertEquals(2, UnvisitedAirportRanking.top(all, emptySet(), limit = 2).size)
        assertEquals(1, UnvisitedAirportRanking.top(all, emptySet(), limit = 0).size)
        assertEquals(4, UnvisitedAirportRanking.top(all, emptySet(), limit = 10_000).size)
    }

    @Test
    fun tiesAreBrokenByIataCode() {
        val b = airport("BBB", passengers = 5, year = 2022)
        val a = airport("AAA", passengers = 5, year = 2022)
        assertEquals(listOf("AAA", "BBB"), UnvisitedAirportRanking.top(listOf(b, a), emptySet()).map { it.iataCode })
    }

    @Test
    fun emptyWhenNothingHasFigures() {
        assertEquals(emptyList(), UnvisitedAirportRanking.top(listOf(noData), emptySet()))
    }

    @Test
    fun zeroSurvivesOfflineRoundTripButIsNotRanked() {
        val zero = airport("LUG", passengers = 0, year = 2025)
        val decoded = assertNotNull(AirportSnapshotCodec.decode(AirportSnapshotCodec.encode(snapshot("zero", zero, noData))))
        assertEquals(0L, decoded.airports[0].annualPassengers)
        assertEquals(2025, decoded.airports[0].passengersYear)
        assertNull(decoded.airports[1].annualPassengers)
        assertEquals(emptyList(), UnvisitedAirportRanking.top(decoded.airports, emptySet()))
        assertNull(AirportRarity.of(decoded.airports[0]))
    }

    @Test
    fun codecKeepsPassengerFiguresAndStillReadsLegacyCopies() {
        val encoded = AirportSnapshotCodec.encode(snapshot("v1", atl, noData))
        val decoded = assertNotNull(AirportSnapshotCodec.decode(encoded))
        assertEquals(104_000_000L, decoded.airports[0].annualPassengers)
        assertEquals(2023, decoded.airports[0].passengersYear)
        assertNull(decoded.airports[1].annualPassengers)

        val legacy = "TVAP1\tv0\t1\n" + listOf("id1", "AAA", "\\N", "Alpha", "\\N", "\\N", "\\N", "\\N", "\\N", "ACTIVE").joinToString("\t") + "\n"
        val old = assertNotNull(AirportSnapshotCodec.decode(legacy))
        assertNull(old.airports.single().annualPassengers)
    }
}

class VisitedAirportsTest {
    private val a = airport("AAA")
    private val b = airport("BBB")
    private val c = airport("CCC")
    private val all = listOf(a, b, c)

    @Test
    fun completedFlightMarksBothEndsAndDivertedArrivalReplacesDestination() {
        val ids = VisitedAirports.ids(all, listOf(FlightEndpoints("COMPLETED", "AAA", "BBB", actualDestinationIata = "ccc")), emptyList())
        assertEquals(setOf(a.geoEntityId, c.geoEntityId), ids)
    }

    @Test
    fun divertedFlightCountsLikeCompleted() {
        val ids = VisitedAirports.ids(all, listOf(FlightEndpoints("DIVERTED", "AAA", "BBB", actualDestinationIata = "CCC")), emptyList())
        assertEquals(setOf(a.geoEntityId, c.geoEntityId), ids)
    }

    @Test
    fun everyEntitySharingAnIataCodeCountsAsVisited() {
        val closed = airport("AAA", status = "CLOSED").copy(geoEntityId = "closed-aaa")
        val ids = VisitedAirports.ids(listOf(a, closed, b), listOf(FlightEndpoints("COMPLETED", "AAA", "BBB")), emptyList())
        assertEquals(setOf(a.geoEntityId, "closed-aaa", b.geoEntityId), ids)
    }

    @Test
    fun plannedAndCancelledFlightsDoNotCount() {
        val flights = listOf(FlightEndpoints("PLANNED", "AAA", "BBB"), FlightEndpoints("CANCELLED", "BBB", "CCC"))
        assertEquals(emptySet(), VisitedAirports.ids(all, flights, emptyList()))
    }

    @Test
    fun airportVisitEpisodesCountAndUnknownCodesAreIgnored() {
        val ids = VisitedAirports.ids(all, listOf(FlightEndpoints("COMPLETED", "XXX", "YYY")), listOf(b.geoEntityId))
        assertEquals(setOf(b.geoEntityId), ids)
    }
}

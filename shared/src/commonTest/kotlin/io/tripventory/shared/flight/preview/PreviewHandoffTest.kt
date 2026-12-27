package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.AutoVisitMode
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PreviewHandoffTest {
    private val departure = Instant.parse("2026-12-26T10:00:00Z")
    private val arrival = Instant.parse("2026-12-26T12:00:00Z")

    // Due east along the equator: north is left, south is right.
    private fun input(id: String = "f1", bounds: PreviewUtcBounds? = PreviewUtcBounds(departure, arrival)) = PreviewInput(
        flightId = id,
        origin = PreviewAirport("AAA", GeoPoint(0.0, 0.0)),
        destination = PreviewAirport("BBB", GeoPoint(0.0, 10.0)),
        geometry = listOf(PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 10.0)))),
        pathKind = PreviewPathKind.GREAT_CIRCLE,
        utcBounds = bounds,
    )

    private fun sight(id: String, lon: Double, lat: Double, side: WindowAdviceSide) = PlannedSight(
        placeId = id, name = id, point = GeoPoint(lat, lon),
        alongRouteMeters = lon * 111_195.0, approximateUtc = null, plannedSide = side,
    )

    private val route = HandoffRoute(
        input(),
        listOf(
            sight("a", 2.0, 0.3, WindowAdviceSide.LEFT),
            sight("b", 5.0, -0.3, WindowAdviceSide.RIGHT),
            sight("c", 8.0, 0.3, WindowAdviceSide.LEFT),
        ),
    )

    @Test
    fun windowNeedsClockAndContainsNow() {
        val inputs = listOf(input("in"), input("later", PreviewUtcBounds(Instant.parse("2026-12-26T12:30:00Z"), Instant.parse("2026-12-26T13:00:00Z"))), input("dateOnly", null))
        val now = Instant.parse("2026-12-26T11:00:00Z")
        assertEquals(listOf("in"), PreviewHandoff.inWindow(inputs, now).map { it.flightId })
        assertEquals(emptyList(), PreviewHandoff.inWindow(inputs, Instant.parse("2026-12-26T09:00:00Z")))
        assertEquals(listOf("in"), PreviewHandoff.inWindow(inputs, departure).map { it.flightId })
        assertEquals(emptyList(), PreviewHandoff.inWindow(inputs, arrival))
        val twoFlights = listOf(input("b"), input("a"))
        assertEquals(listOf("a", "b"), PreviewHandoff.inWindow(twoFlights, now).map { it.flightId }.sorted())
    }

    @Test
    fun onRouteDropsSightsPassedByMoreThan20Km() {
        // Position at lon 5.1 (about 11 km past b, 345 km past a).
        val view = PreviewHandoff.view(route, GeoPoint(0.0, 5.1))
        val coming = assertIs<HandoffView.Coming>(view)
        assertTrue(!coming.approximate)
        assertEquals(listOf("b", "c"), coming.sights.map { it.sight.placeId })
        assertEquals(WindowAdviceSide.RIGHT, coming.sights[0].side)
        assertEquals(WindowAdviceSide.LEFT, coming.sights[1].side)
        assertEquals(0.0, coming.sights[0].aheadMeters)
        assertEquals(324_000.0, coming.sights[1].aheadMeters!!, 2_000.0)
        val later = assertIs<HandoffView.Coming>(PreviewHandoff.view(route, GeoPoint(0.0, 5.2)))
        assertEquals(listOf("c"), later.sights.map { it.sight.placeId })
    }

    @Test
    fun liveCourseDecidesSideNotThePlan() {
        // Flying west on the same line mirrors the sides.
        val coming = assertIs<HandoffView.Coming>(PreviewHandoff.view(route, GeoPoint(0.0, 1.0), liveCourseDegrees = 270.0))
        val a = coming.sights.first { it.sight.placeId == "a" }
        assertEquals(WindowAdviceSide.RIGHT, a.side)
    }

    @Test
    fun sixtyKmOffRouteHidesPlannedList() {
        assertEquals(HandoffView.OffRoute, PreviewHandoff.view(route, GeoPoint(0.54, 5.0)))
        assertIs<HandoffView.Coming>(PreviewHandoff.view(route, GeoPoint(0.4, 5.0)))
    }

    @Test
    fun noFixKeepsEverythingAndIsApproximate() {
        val coming = assertIs<HandoffView.Coming>(PreviewHandoff.view(route, null))
        assertTrue(coming.approximate)
        assertEquals(3, coming.sights.size)
        assertEquals(null, coming.sights[0].aheadMeters)
        assertNotNull(PreviewHandoff.locate(route.input, GeoPoint(0.0, 3.0)))
        assertEquals(null, PreviewHandoff.locate(route.input, GeoPoint(95.0, 3.0)))
    }

    @Test
    fun productionAdvicePlanKeepsRealSightPointsAndOrdersByPassDistance() {
        fun peak(id: String, lat: Double, lon: Double) = ExplorePlace(
            id = id, name = id, lat = lat, lon = lon, categoryCode = "PEAK", unescoKind = null,
            rarity = null, prominence = 100, countryIso3 = emptyList(), setCodes = emptyList(),
            artKey = null, componentCount = 0, componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
        )
        val input = input(bounds = PreviewUtcBounds(Instant.parse("2026-06-26T10:00:00Z"), Instant.parse("2026-06-26T12:00:00Z")))
        val later = peak("later", -0.3, 7.0)
        val earlier = peak("earlier", 0.3, 2.0)
        val advice = WindowAdviceCatalogue(listOf(later, earlier), emptyList()).advice(input)
        val planned = PreviewHandoff.plan(input, advice)
        assertEquals(listOf("earlier", "later"), planned.sights.map { it.placeId })
        assertEquals(listOf(GeoPoint(0.3, 2.0), GeoPoint(-0.3, 7.0)), planned.sights.map { it.point })
        assertEquals(listOf(WindowAdviceSide.LEFT, WindowAdviceSide.RIGHT), planned.sights.map { it.plannedSide })
        assertTrue(planned.sights.all { it.approximateUtc != null })
    }

    @Test
    fun divertedRouteIsJudgedAgainstItsActualDestination() {
        // PreviewInput already swaps in the actual destination for a diverted flight.
        val diverted = input("d").copy(
            destination = PreviewAirport("CCC", GeoPoint(5.0, 5.0)),
            geometry = listOf(PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(5.0, 5.0)))),
        )
        val divertedRoute = HandoffRoute(diverted, emptyList())
        // On the original great circle but far from the diverted one.
        assertEquals(HandoffView.OffRoute, PreviewHandoff.view(divertedRoute, GeoPoint(0.0, 9.0)))
        assertIs<HandoffView.Coming>(PreviewHandoff.view(divertedRoute, GeoPoint(2.5, 2.5)))
    }
}

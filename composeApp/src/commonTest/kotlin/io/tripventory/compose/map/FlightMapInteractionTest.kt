package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import io.tripventory.compose.globe.GlobeRouteKind
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle
import kotlin.test.Test
import kotlin.test.assertEquals

class FlightMapInteractionTest {
    @Test
    fun zoomKeepsCentreAboveControlsAndBoundsPan() {
        val start = FlightRouteViewport(2f, -200f, -100f)
        val closer = start.adjusted(2f, Offset.Zero, 400f, 220f, 180f)
        assertEquals(FlightRouteViewport(4f, -600f, -290f), closer)
        assertEquals(start, closer.adjusted(.5f, Offset.Zero, 400f, 220f, 180f))
        val limit = closer.adjusted(100f, Offset(1e6f, 1e6f), 400f, 220f, 180f)
        assertEquals(FlightRouteViewport(80f, 0f, 0f), limit)
        assertEquals(1f, closer.adjusted(.01f, Offset.Zero, 400f, 220f, 180f).zoom)
    }

    @Test
    fun completedFlightStillUsesAnEstimatedArc() {
        val airports = mapOf("FRA" to GeoCoordinate(50.04, 8.56), "SIN" to GeoCoordinate(1.36, 103.99))
        for (style in listOf(FlightRouteStyle.PLANNED, FlightRouteStyle.COMPLETED)) {
            val route = FlightRoute("FRA", "SIN", style, 1, emptyList())
            val scene = flightRouteGlobeScene(FlightRouteMap(listOf(route), airports, 0))
            assertEquals(GlobeRouteKind.ESTIMATED, scene.routes.single().kind)
            assertEquals(listOf("FRA", "SIN"), scene.markers.map { it.label })
        }
    }
}

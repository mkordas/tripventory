package io.tripventory.compose.map

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FlightRouteHitTestTest {
    private val coords = mapOf("KRK" to GeoCoordinate(50.07, 19.78), "JFK" to GeoCoordinate(40.64, -73.78))
    private val map = FlightRouteMapBuilder.build(
        listOf(FlightRouteInput("COMPLETED", "KRK", "JFK")),
        labelOf = { if (it == "KRK") "Kraków · John Paul II" else null }
    ) { coords[it] }
    private val w = 1000f
    private val h = 1000f / WorldMapProjection.ASPECT_RATIO.toFloat()

    @Test
    fun tapOnLineFindsRouteAndFarTapDoesNot() {
        val seg = map.routes.single().segments.first()
        val mid = seg[seg.size / 2]
        val (nx, ny) = WorldMapProjection.project(mid.longitude, mid.latitude)
        val hit = FlightRouteHitTest.nearest(map, nx * w + 2f, ny * h + 2f, w, h, 8f)
        assertNotNull(hit)
        assertEquals("KRK", hit.originIata)
        assertNull(FlightRouteHitTest.nearest(map, 5f, 5f, w, h, 8f))
    }

    @Test
    fun labelsAreKeptOnlyForDrawnAirports() {
        assertEquals(mapOf("KRK" to "Kraków · John Paul II"), map.airportLabels)
    }

    @Test
    fun distanceToDegenerateSegmentIsPointDistance() {
        assertEquals(25f, FlightRouteHitTest.distanceSquared(3f, 4f, 0f, 0f, 0f, 0f))
    }
}

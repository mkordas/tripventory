package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import kotlin.random.Random
import kotlin.test.*

@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class AtlasNetworkTest {
    @BeforeTest fun graphics() = androidx.compose.ui.platform.registerSkikoComposeImplementation()
    @AfterTest fun clear() = androidx.compose.ui.platform.clearSkikoComposeImplementation()

    @Test
    fun isolatedLinesKeepContrastAndFrequencyIsBounded() {
        val pacific = corridorInk(1200, 1, 1, 1f)
        val hub = corridorInk(1200, 250, 1, 1f)
        assertTrue(pacific.alpha > .45f && hub.alpha < .08f)
        assertTrue(corridorInk(1200, 250, 1, 10f).alpha > hub.alpha)
        assertEquals(corridorInk(1, 1, 100, 1f), corridorInk(1, 1, 5000, 1f))
    }

    @Test
    fun repeatedFlightsRetainCountsAndStatusAndNeverBridgeThePacificSeam() {
        val points = mapOf("AAA" to GeoCoordinate(0.0, 170.0), "BBB" to GeoCoordinate(0.0, -170.0))
        val inputs = List(5000) {
            if (it % 2 == 0) FlightRouteInput("COMPLETED", "AAA", "BBB")
            else FlightRouteInput(if (it == 1) "PLANNED" else "COMPLETED", "BBB", "AAA")
        }
        val map = FlightRouteMapBuilder.build(inputs, coordinateOf = points::get)
        val network = AtlasNetwork(map, 1000f, 500f, 1f)
        assertEquals(listOf(1, 4999), map.routes.map { it.flightCount })
        assertEquals(5000, network.hubs.first().traffic)
        assertNull(network.nearest(Offset(500f, 250f), 5f))
        for (x in listOf(20f, 980f)) assertNotNull(network.nearest(Offset(x, 250f), 3f))
    }

    @Test
    fun stressProfilesUseRealGeometryAndProgressivelyRevealAirports() {
        for (size in listOf(0, 5, 30, 100, 300, 500, 1000, 5000)) {
            val random = Random(1027)
            val airports = mutableMapOf("KRK" to GeoCoordinate(50.08, 19.78),
                "FRA" to GeoCoordinate(50.03, 8.57), "LHR" to GeoCoordinate(51.47, -.46))
            // Synthetic European short hops, Caribbean and Pacific clusters, polar and worldwide endpoints.
            repeat(230) { i ->
                val (lat, lon) = when (i) {
                    in 0..69 -> 48.0 to 14.0
                    in 70..79 -> 16.0 to -64.0
                    in 80..89 -> -17.0 to 174.0
                    in 90..99 -> 81.0 to random.nextDouble(-170.0, 170.0)
                    else -> random.nextDouble(-55.0, 65.0) to random.nextDouble(-170.0, 170.0)
                }
                airports["SYNTH$i"] = GeoCoordinate(lat + random.nextDouble(-6.0, 6.0), lon + random.nextDouble(-6.0, 6.0))
            }
            val hubs = airports.keys.take(3)
            val codes = airports.keys.take(when (size) { 5 -> 3; 30, 500 -> 73; else -> airports.size })
            val inputs = List(size) { i ->
                val a = when {
                    size == 300 || i % 4 == 0 -> "KRK"
                    i % 4 == 1 -> hubs.random(random)
                    else -> codes.random(random)
                }
                var b = codes.random(random)
                while (b == a) b = codes.random(random)
                FlightRouteInput("COMPLETED", a, b)
            }
            val map = FlightRouteMapBuilder.build(inputs, coordinateOf = airports::get)
            assertEquals(size, map.routes.sumOf { it.flightCount })
            for (width in listOf(320f, 1000f)) {
                val network = AtlasNetwork(map, width, width / WorldMapProjection.ASPECT_RATIO, 1f)
                assertEquals(size * 2, network.hubs.sumOf { it.traffic })
                val visible = network.visibleHubs(1f, null)
                assertTrue(network.visibleHubs(16f, null).size >= visible.size)
                if (size >= 1000) assertTrue(network.hubs.size > 130)
                if (size == 500) assertTrue(visible.size < network.hubs.size)
                for (hub in visible) assertNotNull(network.nearest(hub.point, 2f))
            }
        }
    }
    @Test
    fun worldAndCollectionFixturesKeepFlightVisitAndMarkerEvidenceSeparate() {
        val keys = WorldMapData.rings.map { it.countryKey }.distinct()
        val islands = listOf("BRB", "ATG", "LCA", "DMA", "GRD", "KNA", "VCT", "FJI", "TON", "TUV", "KIR", "MHL", "FSM", "PLW")
        val visits = (listOf("POL", "DEU", "GBR") + islands + keys.sorted()).distinct().take(145)
        assertTrue(keys.containsAll(islands))
        assertEquals(145, visits.size)
        val withoutFlights = visits.map { code ->
            io.tripventory.shared.api.CountryItemDto("SYNTH-$code", code, mapKey = code, visited = true)
        }
        assertEquals(145, withoutFlights.count { it.visited })
        assertTrue(AtlasNetwork(null, 350f, 177f, 1f).hubs.isEmpty())

        val point = GeoCoordinate(50.08, 19.78)
        val map = FlightRouteMapBuilder.build(
            listOf(FlightRouteInput("COMPLETED", "KRK", "LHR"), FlightRouteInput("COMPLETED", "AAA", "LHR"))
        ) { if (it == "LHR") GeoCoordinate(51.47, -.46) else point }
        val pins = List(3) {
            CollectedLandmarkPin("SYNTH-$it", "Example $it", io.tripventory.compose.icons.CollectibleCategory.LANDMARK,
                point.latitude, point.longitude)
        }
        val network = AtlasNetwork(map, 350f, 177f, 1f)
        assertEquals(3, network.hubs.size)
        assertEquals(2, network.visibleHubs(1f, null).size)
        val candidates = pins.map { it to 0f }
        var selected: CollectedLandmarkPin? = null
        for (pin in pins + pins.first()) {
            selected = nextLandmark(candidates, selected)
            assertEquals(pin, selected)
        }
        assertNull(nextLandmark(emptyList(), selected))
    }
}

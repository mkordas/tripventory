package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.MissingResourceException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlightRouteBasemapTest {
    @Test
    fun `transiently missing world map asset is retried once without caching failure`() = runTest {
        val bytes = byteArrayOf(1, 2, 3)
        var calls = 0
        assertSame(bytes, readWorldMapAsset {
            if (++calls == 1) throw MissingResourceException("files/map/world_territories.bin")
            bytes
        })
        kotlin.test.assertEquals(2, calls)
        calls = 0
        assertFailsWith<MissingResourceException> {
            readWorldMapAsset { calls++; throw MissingResourceException("files/map/world_territories.bin") }
        }
        kotlin.test.assertEquals(2, calls)
        calls = 0
        assertFailsWith<CancellationException> { readWorldMapAsset { calls++; throw CancellationException() } }
        kotlin.test.assertEquals(1, calls)
        assertFailsWith<IllegalStateException> { readWorldMapAsset { error("invalid shape") } }
    }

    @Test
    fun `endpoint labels fit without basemap geometry and avoid collisions`() = runTest {
        assertTrue(loadFlightRouteBasemap { throw MissingResourceException("files/map/world_territories.bin") }.isEmpty())
        val endpoints = listOf(Offset(20f, 20f), Offset(150f, 20f))
        assertTrue(flightEndpointLabelPositions(endpoints, 200f, 200f, 56f, 32f, 8f).isNotEmpty())
        assertTrue(flightEndpointLabelPositions(listOf(Offset(20f, 20f), Offset(20f, 100f)), 200f, 200f, 56f, 32f, 8f).isNotEmpty())
        assertFalse(flightEndpointLabelPositions(endpoints.take(1), 200f, 200f, 56f, 32f, 8f).isNotEmpty())
        assertFalse(flightEndpointLabelPositions(endpoints, 100f, 200f, 56f, 32f, 8f).isNotEmpty())
        assertFalse(flightEndpointLabelPositions(listOf(Offset(20f, 20f), Offset(55f, 45f)), 200f, 200f, 56f, 32f, 8f).isNotEmpty())
    }

    @Test
    fun `clamping at a card edge does not make the endpoint labels overlap`() {
        val leftEdge = listOf(Offset(2f, 40f), Offset(70f, 40f))
        val bottomEdge = listOf(Offset(100f, 176f), Offset(100f, 240f))
        val acrossCard = listOf(Offset(2f, 40f), Offset(195f, 40f))
        assertTrue(flightEndpointLabelPositions(leftEdge, 200f, 240f, 56f, 32f, 8f).isEmpty())
        assertTrue(flightEndpointLabelPositions(bottomEdge, 200f, 240f, 56f, 32f, 8f).isEmpty())
        val visible = flightEndpointLabelPositions(acrossCard, 200f, 240f, 56f, 32f, 8f)
        assertTrue(visible == listOf(Offset(0f, 48f), Offset(144f, 48f)))
    }

    @Test
    fun `a missing optional asset leaves the route available and the next open retries`() = runTest {
        assertTrue(loadFlightRouteBasemap { throw MissingResourceException("files/map/world_territories.bin") }.isEmpty())
        val rings = listOf(WorldMapRing("POL", floatArrayOf(19f, 50f, 20f, 51f), 19f, 20f, 50f, 51f))
        assertSame(rings, loadFlightRouteBasemap { rings })
    }

    @Test
    fun `cancellation and unexpected failures propagate`() = runTest {
        assertFailsWith<CancellationException> { loadFlightRouteBasemap { throw CancellationException() } }
        assertFailsWith<IllegalStateException> { loadFlightRouteBasemap { error("invalid shape") } }
    }

    @Test
    fun `transiently missing airspace model is retried once`() = runTest {
        val model = io.tripventory.shared.flight.FlightAirspace.parse(
            "group\tid\tlatitude\tlongitude\tcore_km\touter_km\nUA\tU1\t50\t30\t10\t20",
            "avoid_from\tscope\tdesignators\n2022-02-25\tEU\tLO",
            "from\tthrough\tscope\tregions\teffect\tsource\n2022-02-24\t-\tALL\tUA\tavoid\tUkraine-national-closure"
        )
        var calls = 0
        assertSame(model, io.tripventory.compose.loadAirspaceAsset {
            if (++calls == 1) throw MissingResourceException("files/catalogue/flight-airspace.tsv")
            model
        })
        kotlin.test.assertEquals(2, calls)
        calls = 0
        assertFailsWith<MissingResourceException> {
            io.tripventory.compose.loadAirspaceAsset { calls++; throw MissingResourceException("files/catalogue/flight-airspace.tsv") }
        }
        kotlin.test.assertEquals(2, calls)
        calls = 0
        assertFailsWith<CancellationException> {
            io.tripventory.compose.loadAirspaceAsset { calls++; throw CancellationException() }
        }
        kotlin.test.assertEquals(1, calls)
    }
}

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
    fun `endpoint labels fit without basemap geometry and avoid collisions`() = runTest {
        assertTrue(loadFlightRouteBasemap { throw MissingResourceException("files/map/world_territories.bin") }.isEmpty())
        val endpoints = listOf(Offset(20f, 20f), Offset(150f, 20f))
        assertTrue(flightEndpointLabelsFit(endpoints, 56f, 200f, 64f))
        assertTrue(flightEndpointLabelsFit(listOf(Offset(20f, 20f), Offset(20f, 100f)), 56f, 200f, 64f))
        assertFalse(flightEndpointLabelsFit(endpoints.take(1), 56f, 200f, 64f))
        assertFalse(flightEndpointLabelsFit(endpoints, 56f, 100f, 64f))
        assertFalse(flightEndpointLabelsFit(listOf(Offset(20f, 20f), Offset(55f, 45f)), 56f, 200f, 64f))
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
}

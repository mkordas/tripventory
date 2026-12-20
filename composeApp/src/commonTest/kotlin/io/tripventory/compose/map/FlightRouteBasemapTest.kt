package io.tripventory.compose.map

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.MissingResourceException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlightRouteBasemapTest {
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

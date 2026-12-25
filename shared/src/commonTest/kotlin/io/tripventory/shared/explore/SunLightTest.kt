package io.tripventory.shared.explore

import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SunLightTest {
    private val noonUtc = 1_797_422_400_000L

    @Test
    fun `pins daylight at the equator and date line`() {
        assertEquals(true, isSunUp(GeoPoint(0.0, 0.0), noonUtc))
        assertEquals(false, isSunUp(GeoPoint(0.0, 180.0), noonUtc))
        assertEquals(false, isSunUp(GeoPoint(0.0, -179.9), noonUtc))
    }

    @Test
    fun `pins polar day and night`() {
        assertEquals(true, isSunUp(GeoPoint(-90.0, 0.0), noonUtc))
        assertEquals(false, isSunUp(GeoPoint(90.0, 0.0), noonUtc))
        assertEquals(true, isSunUp(GeoPoint(-89.0, 179.0), noonUtc))
        assertEquals(false, isSunUp(GeoPoint(89.0, -179.0), noonUtc))
    }

    @Test
    fun `uses the exact horizon threshold at sea level and cruise height`() {
        for (height in listOf(0.0, 10_500.0)) {
            val point = thresholdPoint(noonUtc, height)

            assertEquals(false, isSunUp(point, noonUtc, height))
            assertEquals(true, isSunUp(point.copy(lat = point.lat - 0.01), noonUtc, height))
            assertEquals(false, isSunUp(point.copy(lat = point.lat + 0.01), noonUtc, height))
        }
    }

    @Test
    fun `unknown or invalid height defaults to sea level`() {
        val point = thresholdPoint(noonUtc, 0.0)

        for (height in listOf(null, -1.0, 20_001.0, Double.NaN)) {
            assertEquals(isSunUp(point, noonUtc, 0.0), isSunUp(point, noonUtc, height))
        }
    }

    @Test
    fun `invalid coordinates are unknown rather than dark`() {
        assertNull(isSunUp(GeoPoint(Double.NaN, 0.0), noonUtc))
        assertNull(isSunUp(GeoPoint(0.0, Double.POSITIVE_INFINITY), noonUtc))
        assertNull(isSunUp(GeoPoint(91.0, 0.0), noonUtc))
        assertNull(isSunUp(GeoPoint(0.0, -180.1), noonUtc))
    }

    @Test
    fun `crossings agree with horizon events within bisection precision`() {
        val points = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 180.0),
            GeoPoint(45.0, 8.0),
            GeoPoint(-45.0, -8.0),
        )

        for (point in points) {
            for (height in listOf(0.0, 10_500.0)) {
                val events = horizonEvents(point, noonUtc - 12 * 3_600_000L, height)

                assertEquals(2, events.size)
                events.forEach { event ->
                    val before = isSunUp(point, event.epochMs - 300_001L, height)
                    val after = isSunUp(point, event.epochMs, height)

                    assertEquals(event.rising, after)
                    assertEquals(!event.rising, before)
                }
            }
        }
    }

    private fun thresholdPoint(epochMs: Long, heightMeters: Double): GeoPoint {
        val sun = FlightJourneyEngine.subsolarPoint(epochMs)
        val depressionDegrees = 0.833 + acos(
            Geodesic.EARTH_RADIUS_M / (Geodesic.EARTH_RADIUS_M + heightMeters)
        ) * 180 / PI
        val latitude = sun.latitude + 90 + depressionDegrees
        val longitude = sun.longitude

        assertTrue(abs(latitude) <= 90.0)
        return GeoPoint(latitude, longitude)
    }
}

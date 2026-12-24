package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.isSunUp
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PreviewSunTest {
    @Test
    fun `reports polar day and night without boundary events`() {
        val day = route(
            origin = GeoPoint(80.0, 0.0),
            destination = GeoPoint(80.0, 10.0),
            departureUtc = "2026-06-21T00:00:00Z",
            arrivalUtc = "2026-06-21T06:00:00Z",
        )
        val night = route(
            origin = GeoPoint(80.0, 0.0),
            destination = GeoPoint(80.0, 10.0),
            departureUtc = "2026-12-21T00:00:00Z",
            arrivalUtc = "2026-12-21T06:00:00Z",
        )

        assertEquals(true, PreviewSun.atPass(day, 0.5).inDaylight)
        assertEquals(false, PreviewSun.atPass(night, 0.5).inDaylight)
        assertEquals(0, PreviewSun.along(day)?.sunriseSunsetEvents?.size)
        assertEquals(0, PreviewSun.along(night)?.sunriseSunsetEvents?.size)
    }

    @Test
    fun `finds a sunrise across UTC midnight`() {
        val input = route(
            origin = GeoPoint(0.0, 60.0),
            destination = GeoPoint(0.0, 120.0),
            departureUtc = "2026-12-24T23:00:00Z",
            arrivalUtc = "2026-12-25T02:00:00Z",
        )

        val event = PreviewSun.along(input)?.sunriseSunsetEvents?.singleOrNull()

        assertNotNull(event)
        assertTrue(event.rising)
        assertTrue(event.approximateUtc > Instant.parse("2026-12-25T00:00:00Z"))
        assertTrue(event.approximateUtc < Instant.parse("2026-12-25T02:00:00Z"))
        val pass = PreviewSun.atPass(input, 0.5)
        val bounds = assertNotNull(input.utcBounds)
        val departureMs = bounds.departureUtc.toEpochMilliseconds()
        val eventMs = event.approximateUtc.toEpochMilliseconds()
        val eventFraction = (eventMs - departureMs).toDouble() /
            (bounds.arrivalUtc.toEpochMilliseconds() - departureMs)
        val (coordinate, _) = FlightJourneyEngine.interpolateGreatCircle(
            origin = GeoCoordinate(input.origin.point.lat, input.origin.point.lon),
            destination = GeoCoordinate(input.destination.point.lat, input.destination.point.lon),
            fraction = eventFraction,
        )
        val point = GeoPoint(coordinate.latitude, coordinate.longitude)
        assertEquals(
            false,
            isSunUp(point, event.approximateUtc.toEpochMilliseconds() - 60_001L, pass.assumedHeightMeters),
        )
        assertEquals(
            true,
            isSunUp(point, event.approximateUtc.toEpochMilliseconds(), pass.assumedHeightMeters),
        )
    }

    @Test
    fun `finds two distinct crossings`() {
        val input = PreviewInput(
            flightId = "flight-1",
            origin = PreviewAirport("AAA", GeoPoint(0.0, 0.0)),
            destination = PreviewAirport("BBB", GeoPoint(0.0, 10.0)),
            geometry = listOf(
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, -120.0), GeoPoint(0.0, 10.0))),
            ),
            pathKind = PreviewPathKind.GREAT_CIRCLE,
            utcBounds = PreviewUtcBounds(
                departureUtc = Instant.parse("2026-12-24T23:00:00Z"),
                arrivalUtc = Instant.parse("2026-12-25T02:00:00Z"),
            ),
        )

        val events = PreviewSun.along(input)?.sunriseSunsetEvents.orEmpty()

        assertEquals(2, events.size)
        assertEquals(setOf(true, false), events.map { it.rising }.toSet())
        assertEquals(events.map { it.approximateUtc to it.rising }.distinct().size, events.size)
    }

    @Test
    fun `a westbound route keeps the sunset late and ahead of the aircraft`() {
        val input = route(
            origin = GeoPoint(0.0, -135.0),
            destination = GeoPoint(0.0, -160.0),
            departureUtc = "2026-12-25T00:00:00Z",
            arrivalUtc = "2026-12-25T05:00:00Z",
        )

        val event = PreviewSun.along(input)?.sunriseSunsetEvents?.singleOrNull()

        assertNotNull(event)
        assertEquals(false, event.rising)
        assertTrue(event.approximateUtc > Instant.parse("2026-12-25T04:00:00Z"))
        assertNull(event.windowSide)
    }

    @Test
    fun `a missing clock leaves time and daylight unknown`() {
        val input = route(
            origin = GeoPoint(0.0, -30.0),
            destination = GeoPoint(0.0, 90.0),
            departureUtc = null,
            arrivalUtc = null,
        )
        val pass = PreviewSun.atPass(input, 0.5)

        assertEquals(0.5, pass.distanceFraction)
        assertNull(pass.approximateUtc)
        assertNull(pass.inDaylight)
        assertNull(PreviewSun.along(input))
    }

    @Test
    fun `pass daylight uses the ground horizon rather than aircraft height`() {
        val passTime = Instant.parse("2026-12-25T00:30:00Z")
        val threshold = thresholdPoint(passTime.toEpochMilliseconds())
        val input = route(
            origin = threshold.copy(lat = threshold.lat - 0.01),
            destination = threshold.copy(lat = threshold.lat + 0.01),
            departureUtc = "2026-12-25T00:00:00Z",
            arrivalUtc = "2026-12-25T01:00:00Z",
        )
        val pass = PreviewSun.atPass(input, 0.5)

        assertEquals(passTime, pass.approximateUtc)
        assertEquals(false, pass.inDaylight)
        assertTrue(pass.assumedHeightMeters > 0.0)
    }

    @Test
    fun `low sun on the left creates one glare interval`() {
        val input = route(
            origin = GeoPoint(0.0, -100.0),
            destination = GeoPoint(1.0, -100.0),
            departureUtc = "2026-12-25T00:00:00Z",
            arrivalUtc = "2026-12-25T01:00:00Z",
        )

        val route = PreviewSun.along(input)
        val interval = route?.glareIntervals?.singleOrNull()

        assertNotNull(route)
        assertNotNull(interval)
        assertEquals(PreviewSunWindowSide.LEFT, interval.windowSide)
        assertEquals(PreviewSunWindowSide.LEFT, route.sunriseSunsetEvents.single().windowSide)
        assertEquals(Instant.parse("2026-12-25T00:00:00Z"), interval.startUtc)
        assertTrue(interval.endUtc < Instant.parse("2026-12-25T01:00:00Z"))
    }

    @Test
    fun `a sunset exactly ahead has no window side`() {
        val input = route(
            origin = GeoPoint(0.0, -100.0),
            destination = GeoPoint(0.0, -105.0),
            departureUtc = "2026-12-25T00:00:00Z",
            arrivalUtc = "2026-12-25T01:00:00Z",
        )
        val pass = PreviewSun.atPass(input, 0.0)
        val sun = PreviewSun.along(input)?.sunriseSunsetEvents?.singleOrNull()

        assertNotNull(pass.approximateUtc)
        assertNotNull(sun)
        assertNull(sun.windowSide)
    }

    private fun route(
        origin: GeoPoint,
        destination: GeoPoint,
        departureUtc: String?,
        arrivalUtc: String?,
    ): PreviewInput {
        val bounds = if (departureUtc == null || arrivalUtc == null) {
            null
        } else {
            PreviewUtcBounds(Instant.parse(departureUtc), Instant.parse(arrivalUtc))
        }
        return PreviewInput(
            flightId = "flight-1",
            origin = PreviewAirport("AAA", origin),
            destination = PreviewAirport("BBB", destination),
            geometry = listOf(PreviewPathPart(listOf(origin, destination))),
            pathKind = PreviewPathKind.GREAT_CIRCLE,
            utcBounds = bounds,
        )
    }

    private fun thresholdPoint(epochMs: Long): GeoPoint {
        val sun = FlightJourneyEngine.subsolarPoint(epochMs)
        val latitude = sun.latitude + 90 + 0.833
        return GeoPoint(latitude, sun.longitude)
    }
}

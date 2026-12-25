package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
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
    fun `solar pass follows normalized preview seek even near antipodes and aliases`() {
        val routes = listOf(
            listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 180.0)),
            listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 179.99996)),
            listOf(GeoPoint(0.0, 179.0), GeoPoint(0.0, 180.0), GeoPoint(0.0, -180.0)),
            listOf(GeoPoint(89.0, 0.0), GeoPoint(90.0, 0.0), GeoPoint(90.0, 120.0)),
        )
        for (points in routes) {
            val part = PreviewPathPart(points)
            val path = PreviewPath(part)
            val input = route(points.first(), points.last(), null, null).copy(geometry = listOf(part))
            for (fraction in listOf(0.0, 0.25, 0.5, 0.75, 0.999999, 1.0)) {
                val expected = assertNotNull(path.seek(path.totalDistanceMeters * fraction))
                val actual = PreviewSun.atPass(input, fraction)
                assertEquals(expected.point, actual.point)
                assertEquals(expected.courseDegrees, actual.courseDegrees, 1e-9)
            }
        }
        // Independent expected position rejects the raw ambiguous great-circle path.
        val nearAntipode = route(GeoPoint(0.0, 0.0), GeoPoint(0.0, 179.99996), null, null)
        assertTrue(Geodesic.distanceMeters(PreviewSun.atPass(nearAntipode, 0.25).point, GeoPoint(45.0, 0.0)) < 10.0)
        assertTrue(
            Geodesic.distanceMeters(PreviewSun.atPass(nearAntipode, 0.999999).point, nearAntipode.destination.point) < 30.0,
        )
    }

    @Test
    fun `real sunrise just before a route gap survives the sampling boundary`() {
        val input = route(
            origin = GeoPoint(0.0, 60.0),
            destination = GeoPoint(0.0, 120.0),
            departureUtc = "2026-12-24T23:00:00Z",
            arrivalUtc = "2026-12-25T02:00:00Z",
        )
        val event = assertNotNull(assertNotNull(PreviewSun.along(input)).sunriseSunsetEvents.singleOrNull())
        val bounds = assertNotNull(input.utcBounds)
        val start = bounds.departureUtc.toEpochMilliseconds()
        val end = bounds.arrivalUtc.toEpochMilliseconds()
        val eventTime = event.approximateUtc.toEpochMilliseconds()
        // The known first part ends after sunrise, but before the next 5-minute
        // grid sample. Former cross-gap suppression discarded this transition.
        val nextGrid = start + ((eventTime - start) / 300_000 + 1) * 300_000
        val boundaryTime = eventTime + (nextGrid - eventTime) / 2
        val boundaryFraction = (boundaryTime - start).toDouble() / (end - start)
        val boundary = 60.0 + 60.0 * boundaryFraction
        val gapRoute = input.copy(
            destination = PreviewAirport("BBB", GeoPoint(0.0, 120.1)),
            geometry = listOf(
                PreviewPathPart(listOf(input.origin.point, GeoPoint(0.0, boundary))),
                PreviewPathPart(listOf(GeoPoint(0.0, boundary + 0.1), GeoPoint(0.0, 120.1))),
            ),
        )
        val retained = assertNotNull(assertNotNull(PreviewSun.along(gapRoute)).sunriseSunsetEvents.singleOrNull())
        assertTrue(retained.rising)
        assertTrue(kotlin.math.abs(retained.approximateUtc.toEpochMilliseconds() - eventTime) < 60_000)
    }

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
    fun `a winter westbound route keeps the sunset late and to the south`() {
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
        assertEquals(PreviewSunWindowSide.LEFT, event.windowSide)
    }

    @Test
    fun `cumulative route position follows each leg and never jumps to the final segment`() {
        val origin = GeoPoint(0.0, 0.0)
        val corner = GeoPoint(0.0, 2.0)
        val destination = GeoPoint(2.0, 2.0)
        val input = PreviewInput(
            flightId = "flight-1",
            origin = PreviewAirport("AAA", origin),
            destination = PreviewAirport("BBB", destination),
            geometry = listOf(PreviewPathPart(listOf(origin, corner, corner, destination))),
            pathKind = PreviewPathKind.GREAT_CIRCLE,
        )
        val firstLeg = PreviewSun.atPass(input, 0.25)
        val secondLeg = PreviewSun.atPass(input, 0.75)
        assertTrue(kotlin.math.abs(firstLeg.point.lat) < 0.001)
        assertTrue(kotlin.math.abs(firstLeg.point.lon - 1.0) < 0.001)
        assertTrue(kotlin.math.abs(secondLeg.point.lat - 1.0) < 0.001)
        assertTrue(kotlin.math.abs(secondLeg.point.lon - 2.0) < 0.001)
        assertTrue(kotlin.math.abs(PreviewSun.atPass(input, 0.0).point.lon - origin.lon) < 0.001)
        assertTrue(kotlin.math.abs(PreviewSun.atPass(input, 1.0).point.lat - destination.lat) < 0.001)
    }

    @Test
    fun `a gap from daylight to darkness is not a fabricated sunset`() {
        val origin = GeoPoint(0.0, 170.0)
        val destination = GeoPoint(0.0, 1.0)
        val input = PreviewInput(
            flightId = "flight-1",
            origin = PreviewAirport("AAA", origin),
            destination = PreviewAirport("BBB", destination),
            geometry = listOf(
                PreviewPathPart(listOf(origin, GeoPoint(0.0, 171.0))),
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), destination)),
            ),
            pathKind = PreviewPathKind.FILED,
            utcBounds = PreviewUtcBounds(
                Instant.parse("2026-12-25T00:00:00Z"),
                Instant.parse("2026-12-25T01:00:00Z"),
            ),
        )
        assertEquals(true, PreviewSun.atPass(input, 0.25).inDaylight)
        assertEquals(false, PreviewSun.atPass(input, 0.75).inDaylight)
        assertTrue(assertNotNull(PreviewSun.along(input)).sunriseSunsetEvents.isEmpty())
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
    fun `sight daylight uses its own ground point at the same route pass time`() {
        val input = route(
            origin = GeoPoint(0.0, 0.0),
            destination = GeoPoint(0.0, 10.0),
            departureUtc = "2026-12-25T00:00:00Z",
            arrivalUtc = "2026-12-25T01:00:00Z",
        )
        val time = Instant.parse("2026-12-25T00:30:00Z")
        val sun = FlightJourneyEngine.subsolarPoint(time.toEpochMilliseconds())
        val lit = GeoPoint(sun.latitude + 89.0, sun.longitude)
        val dark = GeoPoint(sun.latitude + 92.5, sun.longitude)
        val litPass = PreviewSun.atPass(input, 0.5, sightPoint = lit)
        val darkPass = PreviewSun.atPass(input, 0.5, sightPoint = dark)
        assertEquals(time, litPass.approximateUtc)
        assertEquals(litPass.approximateUtc, darkPass.approximateUtc)
        assertEquals(litPass.point, darkPass.point)
        assertEquals(true, litPass.inDaylight)
        assertEquals(false, darkPass.inDaylight)
        assertNull(PreviewSun.atPass(input, 0.5, sightPoint = GeoPoint(91.0, 0.0)).inDaylight)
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
        assertEquals(true, isSunUp(pass.point, passTime.toEpochMilliseconds(), pass.assumedHeightMeters))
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
    fun `an equinox sunset nearly ahead does not claim a window side`() {
        val input = route(
            origin = GeoPoint(0.0, -100.0),
            destination = GeoPoint(0.0, -105.0),
            departureUtc = "2026-03-20T00:00:00Z",
            arrivalUtc = "2026-03-20T02:00:00Z",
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
        val latitude = sun.latitude + 90 + 0.833 + 0.05
        return GeoPoint(latitude, sun.longitude)
    }
}

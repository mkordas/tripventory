package io.tripventory.shared.airport

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.api.AirportRunwayListSerializer
import kotlinx.serialization.json.Json
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunwayOverlayTest {
    private val scales = listOf(2.0, 8.0, 32.0)

    @Test
    fun `centreline endpoints stay within one logical pixel at three scales`() {
        val runway = krkRunway()
        val le = GeoPoint(runway.le.latitude!!, runway.le.longitude!!)
        val he = GeoPoint(runway.he.latitude!!, runway.he.longitude!!)
        val centre = Geodesic.centroid(listOf(le, he))
        for (metersPerPixel in scales) {
            val camera = localCamera(centre, metersPerPixel)
            val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
            assertEquals(2, overlay.centreline.size)
            assertTrue(overlay.centreline[0].distanceTo(camera.project(le)) <= 1.0)
            assertTrue(overlay.centreline[1].distanceTo(camera.project(he)) <= 1.0)
            assertEquals(-713.6325778104665 / (metersPerPixel / 2.0), overlay.centreline[0].x, 1.0)
            assertEquals(277.9877005839745 / (metersPerPixel / 2.0), overlay.centreline[0].y, 1.0)
            assertTrue(overlay.markers[0].position.distanceTo(camera.project(le)) <= 1.0)
            assertTrue(overlay.markers[1].position.distanceTo(camera.project(he)) <= 1.0)
            assertEquals(overlay.markers[0].position, overlay.markers[0].label)
            assertEquals(overlay.markers[1].position, overlay.markers[1].label)
        }
    }

    @Test
    fun `selecting the opposite end reverses the centreline and heading`() {
        val runway = krkRunway()
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        val fromLe = assertNotNull(RunwayOverlay.project(runway, "07", camera))
        val fromHe = assertNotNull(RunwayOverlay.project(runway, "25", camera))
        assertEquals(RunwayEndIdentity.LE, fromLe.selected)
        assertEquals(RunwayEndIdentity.HE, fromHe.selected)
        assertEquals(fromLe.centreline[0], fromHe.centreline[1])
        assertEquals(fromLe.centreline[1], fromHe.centreline[0])
        val delta = abs(((fromHe.headingDegrees - fromLe.headingDegrees) % 360.0 + 360.0) % 360.0 - 180.0)
        assertTrue(delta < 1.0, "reversed heading delta was $delta")
        assertEquals(RunwayHeadingSource.TRUE_HEADING, fromLe.headingSource)
    }

    @Test
    fun `nonreciprocal published headings change travel heading but not physical geometry`() {
        val original = krkRunway()
        val runway = original.copy(
            le = original.le.copy(trueHeadingDegrees = 82.0, displacedThresholdMeters = 120.0),
            he = original.he.copy(trueHeadingDegrees = 240.0, displacedThresholdMeters = 80.0)
        )
        val camera = localCamera(GeoPoint(50.075, 19.800), 2.0)
        val fromLe = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
        val fromHe = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.HE, camera))
        assertEquals(82.0, fromLe.headingDegrees)
        assertEquals(240.0, fromHe.headingDegrees)
        assertEquals(fromLe.outline, fromHe.outline)
        assertEquals(fromLe.thresholdTicks, fromHe.thresholdTicks)
        val length = Geodesic.distanceMeters(fromLe.start, fromLe.end)
        fromLe.thresholdTicks.forEach { tick ->
            val total = Geodesic.distanceMeters(fromLe.start, tick.geographic) +
                Geodesic.distanceMeters(tick.geographic, fromLe.end)
            assertEquals(length, total, 0.001)
        }
    }

    @Test
    fun `invalid known displacement is omitted and invalid width does not invent an outline`() {
        val original = krkRunway()
        val camera = localCamera(GeoPoint(50.075, 19.800), 2.0)
        for (invalid in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, 100_000.0)) {
            val runway = original.copy(widthMeters = Double.NaN,
                le = original.le.copy(displacedThresholdMeters = invalid))
            val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
            assertNull(overlay.outline)
            assertEquals(listOf(RunwayEndIdentity.HE), overlay.thresholdTicks.map { it.identity })
            assertEquals(2, overlay.markers.size)
        }
    }

    @Test
    fun `decoded unknown and invalid displacement do not invent threshold ticks`() {
        val camera = localCamera(GeoPoint(50.075, 19.800), 2.0)
        val rows = assertNotNull(Json.decodeFromString(AirportRunwayListSerializer, """
            [
              {"runwayId":"absent","sourceEdition":"2026-12","widthMeters":45.0,
               "le":{"designator":"07","latitude":50.070,"longitude":19.780},
               "he":{"designator":"25","latitude":50.080,"longitude":19.820,"displacedThresholdMeters":0}},
              {"runwayId":"invalid","sourceEdition":"2026-12","widthMeters":45.0,
               "le":{"designator":"07","latitude":50.070,"longitude":19.780,"displacedThresholdMeters":-100},
               "he":{"designator":"25","latitude":50.080,"longitude":19.820,"displacedThresholdMeters":0}}
            ]
        """.trimIndent()))
        assertEquals(2, rows.size)
        rows.forEach { runway ->
            assertNull(runway.le.displacedThresholdMeters)
            assertEquals(0.0, runway.he.displacedThresholdMeters)
            val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
            assertEquals(2, overlay.markers.size)
            assertEquals(2, overlay.centreline.size)
            val tick = overlay.thresholdTicks.single()
            assertEquals(RunwayEndIdentity.HE, tick.identity)
            assertTrue(Geodesic.distanceMeters(overlay.end, tick.geographic) < 1e-6)
        }
    }

    @Test
    fun `parallel strips stay distinct`() {
        val north = krkRunway(id = "n", latShift = 0.0018, le = "07L", he = "25R")
        val south = krkRunway(id = "s", latShift = -0.0018, le = "07R", he = "25L")
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        val overlays = RunwayOverlay.projectAll(listOf(north, south), RunwayEndIdentity.LE, camera)
        assertEquals(listOf("n", "s"), overlays.map { it.runwayId })
        assertEquals(RunwayEndIdentity.LE, RunwayOverlay.identityOf(north, "07L"))
        assertEquals(RunwayEndIdentity.LE, RunwayOverlay.identityOf(south, "07R"))
        assertNull(RunwayOverlay.identityOf(north, "07R"))
        val northMid = midpoint(overlays[0].centreline)
        val southMid = midpoint(overlays[1].centreline)
        assertTrue(northMid.distanceTo(southMid) > 10.0)
        assertTrue(overlays[0].outline != null && overlays[1].outline != null)
        assertTrue(overlays[0].outline!![0].distanceTo(overlays[1].outline!![0]) > 5.0)
    }

    @Test
    fun `date line strip stays a short local centreline`() {
        val runway = AirportRunwayDto(
            runwayId = "dl",
            sourceEdition = "2026-12",
            lengthMeters = 2200.0,
            widthMeters = 45.0,
            le = AirportRunwayEndDto("09", 12.0, 179.990, trueHeadingDegrees = 90.0),
            he = AirportRunwayEndDto("27", 12.0, -179.990, trueHeadingDegrees = 270.0)
        )
        val camera = localCamera(GeoPoint(12.0, 180.0), 8.0)
        val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
        val le = GeoPoint(12.0, 179.990)
        val he = GeoPoint(12.0, -179.990)
        val lengthPx = overlay.centreline[0].distanceTo(overlay.centreline[1])
        assertEquals(2175.3040184006572, Geodesic.distanceMeters(le, he), 1e-6)
        assertTrue(overlay.centreline[0].distanceTo(camera.project(le)) <= 1.0)
        assertTrue(overlay.centreline[1].distanceTo(camera.project(he)) <= 1.0)
        assertTrue(lengthPx < 500.0, "date-line centreline spanned $lengthPx px")
        assertEquals(271.91300230008216, lengthPx, 1.0)
        overlay.outline!!.forEach { corner ->
            assertTrue(abs(corner.x) < 200.0, "date-line outline left the local camera: $corner")
        }
        val reverse = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.HE, camera))
        assertEquals(overlay.outline, reverse.outline)
        val displaced = runway.copy(le = runway.le.copy(displacedThresholdMeters = 1300.0))
        val shifted = assertNotNull(RunwayOverlay.project(displaced, RunwayEndIdentity.LE, camera))
        val tick = shifted.thresholdTicks.single { it.identity == RunwayEndIdentity.LE }
        assertTrue(tick.geographic.lon < 0.0)
        assertEquals(1300.0, Geodesic.distanceMeters(le, tick.geographic), 0.001)
        assertEquals(Geodesic.distanceMeters(le, he),
            Geodesic.distanceMeters(le, tick.geographic) + Geodesic.distanceMeters(tick.geographic, he), 0.001)
        val naiveSpan = abs(179.990 - (-179.990))
        assertTrue(naiveSpan > 300.0)
    }

    @Test
    fun `unknown width stays a line`() {
        val runway = krkRunway().copy(widthMeters = null)
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
        assertNull(overlay.outline)
        assertEquals(false, overlay.widthKnown)
        assertEquals(2, overlay.centreline.size)
        assertEquals(2, overlay.thresholdTicks.size)
        overlay.thresholdTicks.forEach { tick ->
            assertEquals(tick.from, tick.to)
            assertEquals(camera.project(tick.geographic), tick.from)
        }
    }

    @Test
    fun `missing coordinates skip the strip without inventing a centroid`() {
        val runway = krkRunway().copy(he = krkRunway().he.copy(latitude = null, longitude = null))
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        assertNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
    }

    @Test
    fun `designator is never treated as a true bearing`() {
        val runway = krkRunway().copy(
            le = krkRunway().le.copy(trueHeadingDegrees = null),
            he = krkRunway().he.copy(trueHeadingDegrees = null)
        )
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        val overlay = assertNotNull(RunwayOverlay.project(runway, "07", camera))
        val geodesic = Geodesic.initialBearingDegrees(overlay.start, overlay.end)
        assertEquals(RunwayHeadingSource.GEODESIC_ENDPOINTS, overlay.headingSource)
        assertEquals(68.7018107398107, overlay.headingDegrees, 1e-9)
        assertEquals(geodesic, overlay.headingDegrees, 1e-9)
        assertTrue(abs(overlay.headingDegrees - 70.0) > 1.0)
    }

    @Test
    fun `displaced thresholds sit inward from the physical ends`() {
        val runway = krkRunway().copy(
            le = krkRunway().le.copy(displacedThresholdMeters = 120.0),
            he = krkRunway().he.copy(displacedThresholdMeters = 80.0)
        )
        val camera = localCamera(GeoPoint(50.075, 19.800), 2.0)
        val overlay = assertNotNull(RunwayOverlay.project(runway, RunwayEndIdentity.LE, camera))
        val leTick = overlay.thresholdTicks.single { it.identity == RunwayEndIdentity.LE }
        val heTick = overlay.thresholdTicks.single { it.identity == RunwayEndIdentity.HE }
        assertTrue(Geodesic.distanceMeters(overlay.start, leTick.geographic) in 119.0..121.0)
        assertTrue(Geodesic.distanceMeters(overlay.end, heTick.geographic) in 79.0..81.0)
        assertTrue(camera.project(leTick.geographic).distanceTo(overlay.markers[0].position) > 1.0)
    }

    @Test
    fun `closed strips are not drawable`() {
        val camera = localCamera(GeoPoint(50.075, 19.800), 4.0)
        assertNull(RunwayOverlay.project(krkRunway().copy(closed = true), RunwayEndIdentity.LE, camera))
    }

    @Test
    fun `water and helipad pairs are not drawable`() {
        val camera = localCamera(GeoPoint(58.354657, -134.5857625), 4.0)
        val water = AirportRunwayDto(
            runwayId = "pajn-water",
            sourceEdition = "2026-12",
            lengthMeters = 1458.0,
            widthMeters = 45.0,
            surface = "WATER",
            closed = false,
            le = AirportRunwayEndDto("08W", 58.356339, -134.597842),
            he = AirportRunwayEndDto("26W", 58.352975, -134.573683)
        )
        val helipad = krkRunway().copy(
            runwayId = "heli",
            surface = "CON",
            le = AirportRunwayEndDto("H1", 50.070, 19.780),
            he = AirportRunwayEndDto("H1", 50.080, 19.820)
        )
        val wat = AirportRunwayDto(
            runwayId = "22k-wat",
            sourceEdition = "2026-12",
            lengthMeters = 1524.0,
            widthMeters = 61.0,
            surface = "WAT",
            closed = false,
            le = AirportRunwayEndDto("03", 38.935556, -98.517222),
            he = AirportRunwayEndDto("21", 38.947434, -98.50841)
        )
        val namedHelipad = krkRunway().copy(
            runwayId = "heli-north",
            surface = "CON",
            le = AirportRunwayEndDto("H-NORTH", 50.070, 19.780),
            he = AirportRunwayEndDto("H-SOUTH", 50.080, 19.820)
        )
        assertNull(RunwayOverlay.project(water, RunwayEndIdentity.LE, camera))
        assertNull(RunwayOverlay.project(wat, RunwayEndIdentity.LE, camera))
        assertNull(RunwayOverlay.project(krkRunway().copy(surface = "WATER-E"), RunwayEndIdentity.LE, camera))
        assertNull(RunwayOverlay.project(helipad, RunwayEndIdentity.LE, camera))
        assertNull(RunwayOverlay.project(namedHelipad, RunwayEndIdentity.LE, camera))
        assertNull(RunwayOverlay.project(krkRunway().copy(kind = "HELIPAD"), RunwayEndIdentity.LE, camera))
        assertNotNull(RunwayOverlay.project(krkRunway().copy(surface = "ASP"), RunwayEndIdentity.LE, camera))
    }

    private fun krkRunway(
        id: String = "r1",
        latShift: Double = 0.0,
        le: String = "07",
        he: String = "25"
    ) = AirportRunwayDto(
        runwayId = id,
        sourceEdition = "2026-12",
        lengthMeters = 2550.0,
        widthMeters = 45.0,
        closed = false,
        le = AirportRunwayEndDto(le, 50.070 + latShift, 19.780, trueHeadingDegrees = 70.5, displacedThresholdMeters = 0.0),
        he = AirportRunwayEndDto(he, 50.080 + latShift, 19.820, trueHeadingDegrees = 250.5, displacedThresholdMeters = 0.0)
    )

    private fun localCamera(centre: GeoPoint, metersPerPixel: Double) = RunwayCameraTransform { point ->
        val dLon = shortestLonDelta(point.lon, centre.lon)
        val dLat = point.lat - centre.lat
        val metersPerDegLat = Geodesic.EARTH_RADIUS_M * PI / 180.0
        val metersPerDegLon = metersPerDegLat * cos(centre.lat * PI / 180.0)
        RunwayScreenPoint(
            x = dLon * metersPerDegLon / metersPerPixel,
            y = -dLat * metersPerDegLat / metersPerPixel
        )
    }

    private fun shortestLonDelta(lon: Double, centreLon: Double): Double {
        var delta = Geodesic.normalizeLon(lon) - Geodesic.normalizeLon(centreLon)
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        return delta
    }

    private fun midpoint(points: List<RunwayScreenPoint>): RunwayScreenPoint =
        RunwayScreenPoint((points[0].x + points[1].x) * 0.5, (points[0].y + points[1].y) * 0.5)
}

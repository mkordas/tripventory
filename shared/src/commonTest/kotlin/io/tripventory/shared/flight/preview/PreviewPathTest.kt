package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.math.PI
import kotlin.math.abs

class PreviewPathTest {
    @Test
    fun equivalentTerminalCoordinatesKeepIncomingCourseAndActualEndpoint() {
        val cases = listOf(
            listOf(GeoPoint(0.0, 179.0), GeoPoint(0.0, 180.0), GeoPoint(0.0, -180.0)),
            listOf(GeoPoint(89.0, 0.0), GeoPoint(90.0, 0.0), GeoPoint(90.0, 120.0)),
            listOf(GeoPoint(0.0, -1.0), GeoPoint(0.0, 0.0), GeoPoint(0.0, 1e-13)),
        )
        for (points in cases) {
            val ordinary = PreviewPath(PreviewPathPart(points.dropLast(1)))
            val aliased = PreviewPath(PreviewPathPart(points))
            assertEquals(ordinary.totalDistanceMeters, aliased.totalDistanceMeters)
            val expected = assertNotNull(ordinary.seek(ordinary.totalDistanceMeters))
            val actual = assertNotNull(aliased.seek(aliased.totalDistanceMeters))
            assertEquals(points.last(), actual.point)
            assertEquals(expected.courseDegrees, actual.courseDegrees, 1e-9)
            assertEquals(
                ordinary.seek(ordinary.totalDistanceMeters - 1.0),
                aliased.seek(aliased.totalDistanceMeters - 1.0),
            )
        }
    }

    @Test
    fun equivalentDatelineStartKeepsActualOriginAndOutgoingCourse() {
        val points = listOf(GeoPoint(0.0, 180.0), GeoPoint(0.0, -180.0), GeoPoint(0.0, -179.0))
        val path = PreviewPath(PreviewPathPart(points))
        val start = assertNotNull(path.seek(0.0))
        assertEquals(points.first(), start.point)
        assertEquals(90.0, start.courseDegrees, 1e-9)
    }

    @Test
    fun antipodalAndNearAntipodalSeekFollowConnectedDeterministicArc() {
        val origin = GeoPoint(0.0, 0.0)
        for (destination in listOf(GeoPoint(0.0, 180.0), GeoPoint(0.0, 179.99996))) {
            val path = PreviewPath(PreviewPathPart(listOf(origin, destination)))
            val quarter = assertNotNull(path.seek(path.totalDistanceMeters / 4))
            assertTrue(Geodesic.distanceMeters(quarter.point, GeoPoint(45.0, 0.0)) < 10.0)
            assertTrue(abs(path.totalDistanceMeters - PI * Geodesic.EARTH_RADIUS_M) < 10.0)
            val end = assertNotNull(path.seek(path.totalDistanceMeters))
            assertEquals(destination, end.point)
            val beforeEnd = assertNotNull(path.seek(path.totalDistanceMeters - 1.0))
            assertTrue(Geodesic.distanceMeters(beforeEnd.point, destination) in 0.9..1.1)
        }
        // Outside the fallback threshold, retain the actual equatorial minor arc.
        val ordinary = PreviewPath(PreviewPathPart(listOf(origin, GeoPoint(0.0, 179.9998))))
        val quarter = assertNotNull(ordinary.seek(ordinary.totalDistanceMeters / 4))
        assertTrue(Geodesic.distanceMeters(quarter.point, GeoPoint(0.0, 44.99995)) < 1.0)
    }

    @Test
    fun repeatedSeeksReturnIdenticalPositions() {
        val path = PreviewPath(
            PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 1.0), GeoPoint(0.0, 2.0))),
        )
        val atEighty = path.seek(path.totalDistanceMeters * 0.8)
        val atFive = path.seek(path.totalDistanceMeters * 0.05)
        val againAtEighty = path.seek(path.totalDistanceMeters * 0.8)

        assertEquals(atEighty, againAtEighty)
        assertNotNull(atFive)
        assertEquals(path.totalDistanceMeters * 0.8, assertNotNull(atEighty).distanceAlongMeters)
    }

    @Test
    fun zeroLengthSegmentsDoNotDistortSeekingAndLastPointUsesIncomingCourse() {
        val path = PreviewPath(
            PreviewPathPart(
                listOf(
                    GeoPoint(0.0, 0.0),
                    GeoPoint(0.0, 0.0),
                    GeoPoint(0.0, 1.0),
                    GeoPoint(0.0, 1.0),
                ),
            ),
        )
        val start = assertNotNull(path.seek(0.0))
        val end = assertNotNull(path.seek(path.totalDistanceMeters))

        assertEquals(90.0, start.courseDegrees, 1.0)
        assertEquals(90.0, end.courseDegrees, 1.0)
        assertEquals(GeoPoint(0.0, 1.0), end.point)
    }

    @Test
    fun interiorZeroLengthSegmentUsesOutgoingCourse() {
        val path = PreviewPath(
            PreviewPathPart(
                listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0), GeoPoint(0.0, 1.0), GeoPoint(0.0, 2.0)),
            ),
        )
        val atInterior = assertNotNull(path.seek(Geodesic.distanceMeters(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0))))

        assertEquals(90.0, atInterior.courseDegrees, 1.0)
        assertEquals(GeoPoint(0.0, 1.0), atInterior.point)
    }
}

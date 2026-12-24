package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PreviewPathTest {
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

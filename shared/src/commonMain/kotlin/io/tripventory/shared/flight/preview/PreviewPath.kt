package io.tripventory.shared.flight.preview

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.flight.journey.FlightJourneyEngine

data class PreviewPathPosition(
    val point: GeoPoint,
    val courseDegrees: Double,
    val distanceAlongMeters: Double,
)

/** One contiguous preview route part, seekable by exact cumulative great-circle metres. */
class PreviewPath(private val part: PreviewPathPart) {
    private val points = FlightJourneyEngine.resolveAmbiguousPreviewPath(part.points)
    private val segmentDistances = DoubleArray(points.lastIndex) {
        Geodesic.previewSegmentDistanceMeters(points[it], points[it + 1])
    }
    private val cumulativeDistances = DoubleArray(points.size)

    init {
        for (i in segmentDistances.indices) {
            cumulativeDistances[i + 1] = cumulativeDistances[i] + segmentDistances[i]
        }
    }

    val totalDistanceMeters: Double
        get() = cumulativeDistances.last()

    fun seek(distanceAlongMeters: Double): PreviewPathPosition? {
        if (!distanceAlongMeters.isFinite()) return null
        val target = distanceAlongMeters.coerceIn(0.0, totalDistanceMeters)
        if (totalDistanceMeters == 0.0) {
            return PreviewPathPosition(points.first(), 0.0, 0.0)
        }

        val found = cumulativeDistances.asList().binarySearch(target)
        var segmentIndex = if (target == totalDistanceMeters) {
            points.lastIndex - 1
        } else {
            if (found >= 0) found else -found - 2
        }
        if (target == totalDistanceMeters) {
            while (segmentIndex > 0 && segmentDistances[segmentIndex] == 0.0) {
                segmentIndex--
            }
        }
        if (target == 0.0) {
            segmentIndex = 0
        }
        if (target < totalDistanceMeters && found >= 0) {
            while (segmentIndex < points.lastIndex - 1 && segmentDistances[segmentIndex] == 0.0) {
                segmentIndex++
            }
        }
        segmentIndex = segmentIndex.coerceIn(0, points.lastIndex - 1)
        if (segmentDistances[segmentIndex] == 0.0) {
            while (segmentIndex < points.lastIndex - 1 && segmentDistances[segmentIndex] == 0.0) {
                segmentIndex++
            }
        }

        val distanceIntoSegment = target - cumulativeDistances[segmentIndex]
        val fraction = (distanceIntoSegment / segmentDistances[segmentIndex]).coerceIn(0.0, 1.0)
        val (position, course) = FlightJourneyEngine.interpolateGreatCircle(
            GeoCoordinate(points[segmentIndex].lat, points[segmentIndex].lon),
            GeoCoordinate(points[segmentIndex + 1].lat, points[segmentIndex + 1].lon),
            fraction,
        )
        return PreviewPathPosition(
            point = when (target) {
                0.0 -> points.first()
                totalDistanceMeters -> points.last()
                else -> GeoPoint(position.latitude, position.longitude)
            },
            courseDegrees = course,
            distanceAlongMeters = target,
        )
    }
}

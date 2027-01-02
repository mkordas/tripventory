package io.tripventory.compose.map

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.floor

/** A point whose longitude may lie past ±180 so a route over the antimeridian stays one continuous line. */
internal data class UnwrappedPoint(val latitude: Double, val longitude: Double)

/**
 * Walks the points in order and moves each by whole turns of 360° so that no leg is longer than half the world: Tokyo (139°)
 * then Los Angeles (-118°) becomes 139° then 242°. The whole route is then shifted so its middle lies inside [-180, 180).
 */
internal fun unwrapLongitudes(points: List<GeoCoordinate>): List<UnwrappedPoint> {
    if (points.isEmpty()) return emptyList()
    val longitudes = DoubleArray(points.size)
    longitudes[0] = points[0].longitude
    for (i in 1 until points.size) {
        var lon = points[i].longitude
        while (lon - longitudes[i - 1] > 180.0) lon -= 360.0
        while (lon - longitudes[i - 1] < -180.0) lon += 360.0
        longitudes[i] = lon
    }
    val centre = (longitudes.min() + longitudes.max()) / 2.0
    val shift = -360.0 * floor((centre + 180.0) / 360.0)
    return points.mapIndexed { i, p -> UnwrappedPoint(p.latitude, longitudes[i] + shift) }
}

/** The copies of the world (in whole turns of 360°) that a route spanning [minLongitude]..[maxLongitude] touches. */
internal fun worldCopiesFor(minLongitude: Double, maxLongitude: Double): List<Int> =
    (-1..1).filter { k -> maxLongitude >= -180.0 + 360.0 * k && minLongitude <= 180.0 + 360.0 * k }

/**
 * Shortest arc of longitudes covering every interval, as (west, east) with east possibly above 180 so a group that
 * straddles the antimeridian (Fiji, Chukotka) stays compact. Found by cutting the circle at its widest empty gap.
 */
internal fun minimalMapLongitudeArc(intervals: List<Pair<Double, Double>>): Pair<Double, Double> {
    if (intervals.isEmpty()) return 0.0 to 0.0
    val merged = ArrayList<Pair<Double, Double>>()
    for (iv in intervals.sortedBy { it.first }) {
        val last = merged.lastOrNull()
        if (last != null && iv.first <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, iv.second) else merged += iv
    }
    var bestGap = merged.first().first + 360.0 - merged.last().second
    var cut = -1
    for (i in 0 until merged.lastIndex) {
        val gap = merged[i + 1].first - merged[i].second
        if (gap > bestGap) { bestGap = gap; cut = i }
    }
    if (cut < 0) return merged.first().first to merged.last().second
    return merged[cut + 1].first to merged[cut].second + 360.0
}

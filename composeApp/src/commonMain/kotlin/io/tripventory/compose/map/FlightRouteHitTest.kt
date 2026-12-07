package io.tripventory.compose.map

import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap
import kotlin.math.max
import kotlin.math.min

/** Finds the drawn flight route nearest to a tap, in the same pixel space as the Robinson atlas canvas. */
internal object FlightRouteHitTest {
    /**
     * @param x tap position in map pixels (already corrected for zoom and pan)
     * @param tolerance maximum distance in map pixels between the tap and the line
     */
    fun nearest(map: FlightRouteMap, x: Float, y: Float, width: Float, height: Float, tolerance: Float): FlightRoute? {
        var best: FlightRoute? = null
        var bestDistance = tolerance * tolerance
        for (route in map.routes) {
            for (segment in route.segments) {
                for (i in 0 until segment.size - 1) {
                    val (ax, ay) = WorldMapProjection.project(segment[i].longitude, segment[i].latitude)
                    val (bx, by) = WorldMapProjection.project(segment[i + 1].longitude, segment[i + 1].latitude)
                    val d = distanceSquared(x, y, ax * width, ay * height, bx * width, by * height)
                    if (d <= bestDistance) {
                        bestDistance = d
                        best = route
                    }
                }
            }
        }
        return best
    }

    internal fun distanceSquared(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared == 0f) 0f else max(0f, min(1f, ((px - ax) * dx + (py - ay) * dy) / lengthSquared))
        val cx = ax + t * dx
        val cy = ay + t * dy
        return (px - cx) * (px - cx) + (py - cy) * (py - cy)
    }
}

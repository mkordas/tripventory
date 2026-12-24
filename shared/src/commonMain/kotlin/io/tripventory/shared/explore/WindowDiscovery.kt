package io.tripventory.shared.explore

import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.*

enum class WindowSide { LEFT, RIGHT, AHEAD, BEHIND, BELOW, UNKNOWN }

data class WindowView(
    val place: ExplorePlace, val hit: Hit, val side: WindowSide,
    val secondsToClosest: Int?, val closestMeters: Double
)

fun windowSide(course: Double?, bearing: Double, meters: Double): WindowSide {
    if (meters < 1500) return WindowSide.BELOW
    if (course == null || !course.isFinite() || !bearing.isFinite()) return WindowSide.UNKNOWN
    val relative = FlightJourneyEngine.normalizeBearing(bearing - course)
    return when {
        relative < 15 || relative >= 345 -> WindowSide.AHEAD
        relative < 165 -> WindowSide.RIGHT
        relative <= 195 -> WindowSide.BEHIND
        else -> WindowSide.LEFT
    }
}

/** Short straight-track forecast, never a visit or a claim about weather. */
fun ExploreIndex.windowViews(
    origin: GeoPoint, course: Double?, speedMps: Double?, altitudeMeters: Double?, preferred: WindowSide?
): List<WindowView> {
    val horizon = altitudeMeters?.takeIf { it.isFinite() && it > 0 }?.let {
        sqrt(it * (2.0 * Geodesic.EARTH_RADIUS_M + it))
    } ?: 45_000.0
    val speed = speedMps?.takeIf { it in 30.0..380.0 }
    val heading = course?.takeIf { it in 0.0..360.0 }
    return within(origin, min(160_000.0, horizon + (speed ?: 0.0) * 600)).mapNotNull { hit ->
        val place = findById(hit.placeId) ?: return@mapNotNull null
        val angle = ((hit.initialBearingDegrees - (heading ?: hit.initialBearingDegrees)) * PI / 180)
        val along = cos(angle) * hit.distanceMeters
        val eta = if (heading != null && speed != null) (along / speed).roundToInt() else null
        val closest = if (eta != null && eta in 1..600) abs(sin(angle)) * hit.distanceMeters else hit.distanceMeters
        val natural = place.unescoKind == UnescoKind.NATURAL || place.unescoKind == UnescoKind.MIXED
        if (closest > min(horizon, if (natural) 90_000.0 else 30_000.0)) return@mapNotNull null
        val side = windowSide(heading, hit.initialBearingDegrees, hit.distanceMeters)
        val effectiveSide = if (side == WindowSide.AHEAD && heading != null && eta != null && eta in 1..600) {
            val rel = FlightJourneyEngine.normalizeBearing(hit.initialBearingDegrees - heading)
            when {
                rel > 0.0 && rel < 180.0 -> WindowSide.RIGHT
                rel > 180.0 -> WindowSide.LEFT
                else -> side
            }
        } else side
        if (preferred != null && effectiveSide != preferred) return@mapNotNull null
        WindowView(place, hit, effectiveSide, eta?.takeIf { it in 1..600 }, closest)
    }.sortedWith(compareBy<WindowView> {
        (if (it.side == WindowSide.BEHIND) 50_000 else 0) +
            (if (it.place.unescoKind == UnescoKind.NATURAL) -12_000 else 0) +
            it.closestMeters + it.hit.distanceMeters * 0.2
    }.thenBy { it.place.prominence }.thenBy { it.place.id })
}

data class HorizonEvent(val rising: Boolean, val epochMs: Long, val bearing: Double)

/** Next horizon crossings at a fixed coordinate. No network, assumed flight plan or device timezone. */
fun horizonEvents(point: GeoPoint, now: Long, altitudeMeters: Double? = null): List<HorizonEvent> {
    if (!point.isValid) return emptyList()
    val lat = point.lat * PI / 180
    val height = altitudeMeters?.takeIf { it in 0.0..20000.0 } ?: 0.0
    val threshold = sin(-0.833 * PI / 180 - acos(Geodesic.EARTH_RADIUS_M / (Geodesic.EARTH_RADIUS_M + height)))
    fun light(time: Long): Boolean {
        val sun = FlightJourneyEngine.subsolarPoint(time)
        val dec = sun.latitude * PI / 180
        return sin(lat) * sin(dec) + cos(lat) * cos(dec) * cos((sun.longitude - point.lon) * PI / 180) > threshold
    }
    val events = mutableListOf<HorizonEvent>()
    var before = light(now)
    for (step in 1..288) {
        var high = now + step * 300_000L
        val after = light(high)
        if (after != before) {
            var low = high - 300_000L
            repeat(10) {
                val mid = (low + high) / 2
                if (light(mid) == before) low = mid else high = mid
            }
            val sun = FlightJourneyEngine.subsolarPoint(high)
            events += HorizonEvent(after, high, Geodesic.initialBearingDegrees(point, GeoPoint(sun.latitude, sun.longitude)))
            before = after
        }
    }
    return events
}

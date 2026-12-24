package io.tripventory.achievements.application

import io.tripventory.shared.domain.FlightDistanceCalculator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** A bounded search for 10 actual collected attractions within 50 km of one collected point.
 * Unit-sphere cells avoid a latitude cutoff or an antimeridian/pole special case. */
internal object LocalLensMembership {
    const val SET_ID = "TEN_CURATED_POINTS_IN_FIFTY_KM"
    private const val LIMIT = 10
    private const val RADIUS_KM = 50.0
    private val cell = 2 * sin(RADIUS_KM / FlightDistanceCalculator.MEAN_EARTH_RADIUS_KM / 2)
    data class Point(val id: String, val latitude: Double, val longitude: Double)
    private data class Cell(val x: Int, val y: Int, val z: Int)

    fun witnesses(points: List<Point>): Set<String> {
        fun key(point: Point): Cell {
            val lat = point.latitude * PI / 180
            val lon = point.longitude * PI / 180
            return Cell(floor(cos(lat) * cos(lon) / cell).toInt(), floor(cos(lat) * sin(lon) / cell).toInt(), floor(sin(lat) / cell).toInt())
        }
        val valid = points.groupBy { it.id }.values.mapNotNull { it.distinct().singleOrNull() }
            .filter { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }.sortedBy { it.id }
        val cells = valid.groupBy(::key)
        var best = emptySet<String>()
        for (anchor in valid) {
            val k = key(anchor)
            val found = linkedSetOf(anchor.id)
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                for (other in cells[Cell(k.x + dx, k.y + dy, k.z + dz)].orEmpty()) {
                    val km = FlightDistanceCalculator.tryGreatCircleKm(anchor.latitude, anchor.longitude, other.latitude, other.longitude)
                    if (km != null && km <= RADIUS_KM) found += other.id
                    if (found.size == LIMIT) return found
                }
            }
            if (found.size > best.size) best = found
        }
        return best
    }
}

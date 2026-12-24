package io.tripventory.shared.explore

import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/** Whether the Sun is above the local horizon at a fixed point and UTC instant. */
fun isSunUp(point: GeoPoint, epochMs: Long, heightMeters: Double? = null): Boolean? {
    if (!point.isValid) return null

    val latitude = point.lat * PI / 180
    val height = heightMeters?.takeIf { it.isFinite() && it in 0.0..20_000.0 } ?: 0.0
    val threshold = sin(
        -0.833 * PI / 180 - acos(Geodesic.EARTH_RADIUS_M / (Geodesic.EARTH_RADIUS_M + height))
    )
    val sun = FlightJourneyEngine.subsolarPoint(epochMs)
    val declination = sun.latitude * PI / 180

    return sin(latitude) * sin(declination) +
        cos(latitude) * cos(declination) * cos((sun.longitude - point.lon) * PI / 180) > threshold
}

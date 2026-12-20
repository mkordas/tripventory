package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.min

data class Geofence(
    val placeId: String,
    val center: GeoPoint,
    val radiusM: Double,
)

data class RearmRegion(
    val center: GeoPoint,
    val radiusM: Double,
    val afterMovementM: Double,
)

data class GeofencePlan(
    val geofences: List<Geofence>,
    val rearm: RearmRegion?,
    val reservedSlot: Boolean,
)

object GeofencePlanner {
    const val MIN_GEOFENCE_RADIUS_M = 150.0
    const val MAX_GEOFENCES = 100
    const val MAX_SEARCH_RADIUS_M = 1_000_000.0
    const val MAX_REARM_RADIUS_M = 100_000.0
    const val REARM_AFTER_MOVEMENT_M = 1_000.0

    fun plan(
        here: GeoPoint,
        index: ExploreIndex,
        state: ExploreState,
        limit: Int,
        profiles: (String) -> VisitProfile? = { null },
    ): GeofencePlan {
        require(limit in 1..MAX_GEOFENCES) { "limit must be in 1..$MAX_GEOFENCES" }
        if (!here.isValid) return GeofencePlan(emptyList(), null, reservedSlot = true)

        val hits = index.nearest(here, MAX_SEARCH_RADIUS_M, limit + 1) { place ->
            isEligible(place, state, place.id)
        }
        if (hits.isEmpty()) return GeofencePlan(emptyList(), null, reservedSlot = true)

        val selected = hits.take(limit)
        val geofences = selected.map { hit ->
            Geofence(
                placeId = hit.placeId,
                center = hit.matchedPoint,
                radiusM = profileRadiusM(profiles(hit.placeId), hit.matchedPoint),
            )
        }
        val maxMonitoredRadius = geofences.maxOf { it.radiusM }
        val omitted = hits.getOrNull(limit)
        val rearm = if (omitted == null) {
            RearmRegion(here, min(maxMonitoredRadius + REARM_AFTER_MOVEMENT_M, MAX_REARM_RADIUS_M), REARM_AFTER_MOVEMENT_M)
        } else {
            val gap = (omitted.distanceMeters - maxMonitoredRadius).coerceAtLeast(MIN_GEOFENCE_RADIUS_M)
            RearmRegion(here, min(gap, REARM_AFTER_MOVEMENT_M), REARM_AFTER_MOVEMENT_M)
        }
        return GeofencePlan(geofences, rearm, reservedSlot = true)
    }

    private fun isEligible(place: ExplorePlace?, state: ExploreState, placeId: String): Boolean {
        if (place == null) return false
        val projection = state.project(placeId)
        if (projection.hasOpenWant) return true
        return place.autoVisit in setOf(AutoVisitMode.AUTO, AutoVisitMode.SUGGEST) && !projection.isBeen
    }

    private fun profileRadiusM(profile: VisitProfile?, center: GeoPoint): Double {
        if (profile == null || profile.problems().isNotEmpty()) return MIN_GEOFENCE_RADIUS_M
        val zones = profile.visitZones + profile.suggestionZones
        if (zones.isEmpty()) return MIN_GEOFENCE_RADIUS_M

        var radius = MIN_GEOFENCE_RADIUS_M
        for (zone in zones) {
            zone.circle?.let { circle ->
                radius = maxOf(
                    radius,
                    Geodesic.distanceMeters(center, GeoPoint(circle.lat, circle.lon)) + circle.radiusM,
                )
            }
            zone.rings?.forEach { ring ->
                ring.forEach { position ->
                    radius = maxOf(
                        radius,
                        Geodesic.distanceMeters(center, GeoPoint(position[1], position[0])),
                    )
                }
            }
        }
        return min(radius, MAX_SEARCH_RADIUS_M)
    }
}

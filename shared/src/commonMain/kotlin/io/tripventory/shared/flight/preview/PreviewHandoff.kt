package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlinx.datetime.Instant

/** A sight the planned route passes, ordered by cumulative distance along the whole route. */
data class PlannedSight(
    val placeId: String,
    val name: String,
    val point: GeoPoint,
    val alongRouteMeters: Double,
    /** Approximate pass time from the scheduled duration; null when the flight has no clock. */
    val approximateUtc: Instant?,
    /** Side from the planned route's own course; a live fix replaces it. */
    val plannedSide: WindowAdviceSide,
)

/** One flight whose planned sights may be carried into Flight Mode. In-memory only: never an observed track. */
data class HandoffRoute(
    val input: PreviewInput,
    val sights: List<PlannedSight>,
    val flightNumber: String? = null,
)

/** Live position projected onto the planned route. */
data class HandoffLocation(
    val alongRouteMeters: Double,
    val offRouteMeters: Double,
    val courseDegrees: Double,
)

data class HandoffSight(
    val sight: PlannedSight,
    /** Live-position side; null only when no course can be derived. */
    val side: WindowAdviceSide?,
    /** Distance still to fly to the sight; null without a live position. */
    val aheadMeters: Double?,
)

sealed interface HandoffView {
    /** The aircraft is more than [PreviewHandoff.OFF_ROUTE_METERS] from the planned route. */
    data object OffRoute : HandoffView

    /** [approximate] is true without a live fix: times come only from the schedule. */
    data class Coming(val sights: List<HandoffSight>, val approximate: Boolean) : HandoffView
}

object PreviewHandoff {
    const val OFF_ROUTE_METERS = 50_000.0
    const val PASSED_METERS = 20_000.0

    /** Flights whose scheduled window contains [now]; needs UTC bounds, so date-only flights never qualify. */
    fun inWindow(inputs: List<PreviewInput>, now: Instant): List<PreviewInput> = inputs
        .filter { input -> input.utcBounds?.let { now >= it.departureUtc && now < it.arrivalUtc } == true }
        .distinctBy { it.flightId }
        .sortedWith(compareBy({ it.utcBounds?.departureUtc }, { it.flightId }))

    /** Planned sights from the shared engine's advice; eligibility and scoring are never recomputed here. */
    fun plan(input: PreviewInput, advice: WindowAdviceResult): HandoffRoute {
        val starts = partStarts(input)
        val sights = (advice.leftSights + advice.rightSights)
            .distinctBy { it.place.id }
            .map { s ->
                PlannedSight(
                    placeId = s.place.id,
                    name = s.place.name,
                    point = s.pass.pass.matchedPoint,
                    alongRouteMeters = starts[s.pass.pathPartIndex] + s.pass.pass.distanceAlongMeters,
                    approximateUtc = s.approximatePassUtc,
                    plannedSide = if (s.pass.pass.sideOffsetMeters < 0) WindowAdviceSide.LEFT else WindowAdviceSide.RIGHT,
                )
            }
            .sortedWith(compareBy({ it.alongRouteMeters }, { it.placeId }))
        return HandoffRoute(input, sights)
    }

    /** Nearest point of the planned route; null when the position is invalid. */
    fun locate(input: PreviewInput, position: GeoPoint): HandoffLocation? {
        if (!position.isValid) return null
        val starts = partStarts(input)
        var best: HandoffLocation? = null
        input.geometry.forEachIndexed { partIndex, part ->
            val path = PreviewPath(part)
            val resolved = FlightJourneyEngine.resolveAmbiguousPreviewPath(part.points)
            var cumulative = 0.0
            for (i in 0 until resolved.lastIndex) {
                val length = Geodesic.previewSegmentDistanceMeters(resolved[i], resolved[i + 1])
                val (closest, distance) = Geodesic.closestPointOnSegment(position, resolved[i], resolved[i + 1])
                if (best == null || distance < best!!.offRouteMeters) {
                    val along = (cumulative + Geodesic.distanceMeters(resolved[i], closest).coerceIn(0.0, length))
                        .coerceIn(0.0, path.totalDistanceMeters)
                    val course = path.seek(along)?.courseDegrees ?: 0.0
                    best = HandoffLocation(starts[partIndex] + along, distance, course)
                }
                cumulative += length
            }
        }
        return best
    }

    /**
     * The live position always decides which sights remain and on which side. Without a fix the
     * whole planned list stays, flagged approximate. More than 50 km from the route hides it.
     */
    fun view(route: HandoffRoute, position: GeoPoint?, liveCourseDegrees: Double? = null): HandoffView {
        if (position == null) {
            return HandoffView.Coming(route.sights.map { HandoffSight(it, it.plannedSide, null) }, approximate = true)
        }
        val location = locate(route.input, position) ?: return HandoffView.Coming(
            route.sights.map { HandoffSight(it, it.plannedSide, null) }, approximate = true,
        )
        if (location.offRouteMeters > OFF_ROUTE_METERS) return HandoffView.OffRoute
        val course = liveCourseDegrees?.takeIf { it.isFinite() && it >= 0.0 && it < 360.0 } ?: location.courseDegrees
        val coming = route.sights
            .filter { location.alongRouteMeters - it.alongRouteMeters < PASSED_METERS }
            .map { sight ->
                val bearing = Geodesic.initialBearingDegrees(position, sight.point)
                val delta = FlightJourneyEngine.signedAngleDelta(course, bearing)
                HandoffSight(
                    sight = sight,
                    side = when {
                        !delta.isFinite() || Geodesic.distanceMeters(position, sight.point) < 1.0 ||
                            kotlin.math.abs(delta) < 1e-6 || kotlin.math.abs(delta) > 180.0 - 1e-6 -> null
                        delta < 0 -> WindowAdviceSide.LEFT
                        else -> WindowAdviceSide.RIGHT
                    },
                    aheadMeters = (sight.alongRouteMeters - location.alongRouteMeters).coerceAtLeast(0.0),
                )
            }
        return HandoffView.Coming(coming, approximate = false)
    }

    private fun partStarts(input: PreviewInput): DoubleArray {
        val starts = DoubleArray(input.geometry.size)
        var cumulative = 0.0
        input.geometry.forEachIndexed { i, part ->
            starts[i] = cumulative
            cumulative += PreviewPath(part).totalDistanceMeters
        }
        return starts
    }
}

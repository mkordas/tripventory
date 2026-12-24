package io.tripventory.compose.flight.journey

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.PositionSource
import io.tripventory.shared.flight.journey.ReplayFrame

internal data class JourneyDisplayedPath(
    val segments: List<List<GeoCoordinate>>,
    val source: PositionSource,
)

/** Route provenance belongs to the track, not to the latest aircraft fix. */
internal fun journeyDisplayedPath(
    recorded: List<GeoCoordinate>,
    fallback: List<GeoCoordinate>,
    gaps: Set<Int>,
    positionSource: PositionSource,
    synthetic: Boolean,
    replaying: Boolean,
    frame: ReplayFrame?,
    progress: Double?,
    cancelled: Boolean = false,
): JourneyDisplayedPath {
    val estimateSource = if (replaying) PositionSource.ESTIMATED_HISTORICAL_ROUTE else PositionSource.ESTIMATED
    if (cancelled || (replaying && frame == null)) return JourneyDisplayedPath(emptyList(), PositionSource.UNAVAILABLE)
    val usesTrack = recorded.size >= 2 && (!replaying || frame?.fromRecordedTrack == true)
    if (usesTrack) {
        val points = if (replaying && frame != null) {
            val end = frame.segmentIndex.coerceIn(0, recorded.lastIndex)
            recorded.subList(0, end + 1) + listOfNotNull(frame.position.takeUnless { frame.inGap })
        } else recorded
        val cuts = listOf(0) + gaps.filter { it in 1 until points.size }.sorted() + points.size
        val segments = cuts.zipWithNext { start, end -> points.subList(start, end) }
        val source = when {
            synthetic -> estimateSource
            replaying -> PositionSource.RECORDED_TRAJECTORY
            positionSource == PositionSource.LIVE_OBSERVED -> PositionSource.LIVE_OBSERVED
            positionSource == PositionSource.LAST_KNOWN -> PositionSource.LAST_KNOWN
            // DTO track points are observed (or explicitly synthetic), even if the current fix is absent or estimated.
            else -> PositionSource.RECORDED_TRAJECTORY
        }
        return JourneyDisplayedPath(segments, source)
    }
    if (!replaying && positionSource == PositionSource.UNAVAILABLE) return JourneyDisplayedPath(emptyList(), positionSource)
    // Never connect a live off-route fix to a guessed route; the aircraft marker is independent.
    val fraction = progress?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
    if (fallback.size < 2 || fraction <= 0.0) return JourneyDisplayedPath(emptyList(), estimateSource)
    val at = frame?.takeIf { replaying && !it.fromRecordedTrack }?.position
        ?: FlightJourneyEngine.interpolateGreatCircle(fallback.first(), fallback.last(), fraction).first
    return JourneyDisplayedPath(listOf(FlightRouteGeometry.greatCircle(fallback.first(), at, maxStepDegrees = 2.0)), estimateSource)
}

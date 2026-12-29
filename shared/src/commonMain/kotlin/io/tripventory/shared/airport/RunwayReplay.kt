package io.tripventory.shared.airport

import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.LIVE_POSITION_FRESHNESS_SECONDS
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.math.round
import kotlin.time.Instant

/** Archive policy classification mapped from [FlightJourneyDto.archiveState]. */
enum class RunwayTrackArchiveRestriction {
    /** No archive restriction attached to the live or transient payload. */
    NONE,

    /** Persisted Wingbits historical track eligible for offline replay (never a runway assignment). */
    SAVED,

    /** Session-only track; may be overlaid in memory during this session, never persisted offline. */
    SESSION_ONLY,

    /** Archive access is restricted; overlay samples are withheld. */
    RESTRICTED,

    /** Archive quota limit reached; track cannot be persisted. */
    LIMIT,

    /** Historical track archive is unavailable for this flight. */
    UNAVAILABLE,

    /** Unrecognized archive state; fails closed and withholds overlay samples. */
    UNKNOWN
}

/** Observed track freshness relative to [FlightJourneyDto.evaluatedAtUtc]. */
enum class RunwayTrackFreshness {
    /** Live observation within [LIVE_POSITION_FRESHNESS_SECONDS]. */
    FRESH,

    /** Observation is older than [LIVE_POSITION_FRESHNESS_SECONDS] or marked [PositionSource.LAST_KNOWN]. */
    STALE,

    /** Completed-flight historical recording; not live telemetry. */
    HISTORICAL,

    /** Non-observed source or missing/invalid timestamps. */
    UNKNOWN
}

/** Why no observed track geometry is returned for an airport viewport overlay. */
enum class RunwayReplayBlockReason {
    RESTRICTED_ARCHIVE,
    NON_OBSERVED_SOURCE,
    NO_SAMPLES_IN_VIEWPORT
}

/**
 * One point along an airport-viewport observed track overlay.
 * [isObservedSample] is false for synthetic viewport-edge clip vertices, which never fabricate telemetry or timestamps.
 */
data class RunwayTrackSample(
    val point: GeoPoint,
    val recordedAtUtc: String?,
    val isObservedSample: Boolean,
    val screenPoint: RunwayScreenPoint? = null
)

/** Contiguous non-gap observed polyline clipped to the airport viewport (always >= 2 points). */
data class RunwayTrackSegment(
    val samples: List<RunwayTrackSample>,
    /** True when split from the previous sample by a timestamp gap or an invalid coordinate. */
    val precededByGap: Boolean
)

/**
 * Read-time, non-persistent overlay of an observed flight track clipped to an airport viewport.
 *
 * By invariant ([EARTH_PREVIEW.md#airport]), an observed track overlay alone never establishes,
 * badges, or persists a runway assignment—even when it passes directly over a strip or between
 * close parallel strips.
 */
data class RunwayReplayOverlay(
    val flightId: String,
    val positionSource: PositionSource,
    val providerCode: String?,
    val isSynthetic: Boolean,
    val archiveState: String,
    val archiveRestriction: RunwayTrackArchiveRestriction,
    val freshness: RunwayTrackFreshness,
    val segments: List<RunwayTrackSegment>,
    val isolatedSamples: List<RunwayTrackSample>,
    val sourceSampleCount: Int,
    val observedSamplesInViewport: Int,
    /** Count of timestamp/invalid/non-increasing gaps reported by [FlightJourneyEngine.gapIndices]. */
    val gapSplitCount: Int,
    /** Track-level archive eligibility (matches `JourneyOffline.offlineSnapshot`); never authorizes persisting a runway selection. */
    val canPersistTrack: Boolean,
    val blockedReason: RunwayReplayBlockReason?
) {
    /** True when the track is stale or last-known. */
    val isStale: Boolean get() = freshness == RunwayTrackFreshness.STALE

    /** True when at least one polyline segment or isolated observed sample is visible in the viewport. */
    val hasOverlayGeometry: Boolean get() = segments.isNotEmpty() || isolatedSamples.isNotEmpty()

    /** An observed track overlay never claims an actual runway assignment. */
    val claimsActualRunway: Boolean get() = false

    /** An observed track overlay never authorizes an actual-runway badge. */
    val actualRunwayBadgeAllowed: Boolean get() = false

    /** Derived runway selections are never persisted from track overlays. */
    val persistDerivedRunwaySelection: Boolean get() = false
}

/**
 * TV-1219: clip available observed flight track samples to an airport viewport and split timestamp
 * gaps using [FlightJourneyEngine.gapIndices], while preserving provenance and archive restrictions.
 * Pure read-time helper; performs no I/O and persists no runway selection.
 */
object RunwayReplay {
    private const val FRESHNESS_MS = LIVE_POSITION_FRESHNESS_SECONDS * 1000L
    private const val EPS = 1e-12

    fun overlay(
        journey: FlightJourneyDto,
        viewport: GeoBounds,
        camera: RunwayCameraTransform? = null
    ): RunwayReplayOverlay {
        val positionSource = parsePositionSource(journey.positionSource)
        val archiveRestriction = classifyArchiveState(journey.archiveState)
        val track = journey.flownTrack
        val isObserved = positionSource.isObserved()
        val freshness = evaluateFreshness(positionSource, track, journey.evaluatedAtUtc)
        val canPersistTrack = archiveRestriction == RunwayTrackArchiveRestriction.SAVED &&
            journey.providerCode == "WINGBITS" &&
            !journey.isSynthetic &&
            journey.status != "CANCELLED" &&
            track.size >= 2 &&
            isObserved

        if (archiveRestriction == RunwayTrackArchiveRestriction.RESTRICTED ||
            archiveRestriction == RunwayTrackArchiveRestriction.UNKNOWN
        ) {
            return emptyOverlay(
                journey = journey,
                positionSource = positionSource,
                archiveRestriction = archiveRestriction,
                freshness = freshness,
                canPersistTrack = false,
                blockedReason = RunwayReplayBlockReason.RESTRICTED_ARCHIVE
            )
        }

        if (!isObserved) {
            return emptyOverlay(
                journey = journey,
                positionSource = positionSource,
                archiveRestriction = archiveRestriction,
                freshness = freshness,
                canPersistTrack = false,
                blockedReason = RunwayReplayBlockReason.NON_OBSERVED_SOURCE
            )
        }

        if (!viewport.isValidViewport() || track.isEmpty()) {
            return emptyOverlay(
                journey = journey,
                positionSource = positionSource,
                archiveRestriction = archiveRestriction,
                freshness = freshness,
                canPersistTrack = canPersistTrack,
                blockedReason = RunwayReplayBlockReason.NO_SAMPLES_IN_VIEWPORT
            )
        }

        val gaps = FlightJourneyEngine.gapIndices(track)
        val segments = mutableListOf<RunwayTrackSegment>()
        val isolatedSamples = mutableListOf<RunwayTrackSample>()
        var currentRun = mutableListOf<RunwayTrackSample>()
        var currentPrecededByGap = false
        var observedInViewport = 0
        var lastValidIndex = -1

        fun flushRun() {
            if (currentRun.size >= 2) {
                segments.add(RunwayTrackSegment(currentRun.toList(), currentPrecededByGap))
            } else if (currentRun.size == 1 && currentRun[0].isObservedSample) {
                isolatedSamples.add(currentRun[0])
            }
            currentRun = mutableListOf()
            currentPrecededByGap = false
        }

        for (i in track.indices) {
            val dto = track[i]
            val point = dto.toGeoPointOrNull()
            if (point == null) {
                flushRun()
                continue
            }
            val inside = viewport.contains(point)
            if (inside) observedInViewport++

            val prevIdx = lastValidIndex
            lastValidIndex = i

            if (prevIdx < 0) {
                if (inside) {
                    currentRun.add(sampleOf(point, dto.recordedAtUtc, observed = true, camera = camera))
                }
                continue
            }

            val hasGap = ((prevIdx + 1)..i).any { it in gaps } || i - prevIdx > 1
            if (hasGap) {
                flushRun()
                if (inside) {
                    currentPrecededByGap = true
                    currentRun.add(sampleOf(point, dto.recordedAtUtc, observed = true, camera = camera))
                }
                continue
            }

            val prevDto = track[prevIdx]
            val prevPoint = GeoPoint(prevDto.latitude, prevDto.longitude).normalized()
            val clipped = clipSegment(prevPoint, point, viewport)
            if (clipped == null) {
                flushRun()
                continue
            }

            val (startClip, endClip, isDegenerate) = clipped
            val degenerateEdge = isDegenerate || startClip.point == endClip.point
            if (currentRun.isEmpty()) {
                val pushStart = startClip.isOriginal || !degenerateEdge
                if (pushStart) {
                    currentRun.add(
                        sampleOf(
                            point = startClip.point,
                            recordedAtUtc = if (startClip.isOriginal) prevDto.recordedAtUtc else null,
                            observed = startClip.isOriginal,
                            camera = camera
                        )
                    )
                }
            }
            val endSample = sampleOf(
                point = endClip.point,
                recordedAtUtc = if (endClip.isOriginal) dto.recordedAtUtc else null,
                observed = endClip.isOriginal,
                camera = camera
            )
            val last = currentRun.lastOrNull()
            val shouldAppendEnd = when {
                last == null -> endClip.isOriginal
                endClip.isOriginal -> last.point != endSample.point || last.recordedAtUtc != endSample.recordedAtUtc
                else -> !degenerateEdge && last.point != endSample.point
            }
            if (shouldAppendEnd) {
                currentRun.add(endSample)
            }
            if (!endClip.isOriginal) {
                // Segment exited the viewport; break the run so a later re-entry never bridges outside.
                flushRun()
            }
        }
        flushRun()

        val hasGeometry = segments.isNotEmpty() || isolatedSamples.isNotEmpty()
        return RunwayReplayOverlay(
            flightId = journey.flightId,
            positionSource = positionSource,
            providerCode = journey.providerCode,
            isSynthetic = journey.isSynthetic,
            archiveState = journey.archiveState,
            archiveRestriction = archiveRestriction,
            freshness = freshness,
            segments = segments,
            isolatedSamples = isolatedSamples,
            sourceSampleCount = track.size,
            observedSamplesInViewport = observedInViewport,
            gapSplitCount = gaps.size,
            canPersistTrack = canPersistTrack,
            blockedReason = if (hasGeometry) null else RunwayReplayBlockReason.NO_SAMPLES_IN_VIEWPORT
        )
    }

    internal fun classifyArchiveState(raw: String): RunwayTrackArchiveRestriction =
        when (raw.trim().uppercase()) {
            "", "NONE", "LINKED", "QUEUED", "LINK_AVAILABLE", "CAN_QUEUE" -> RunwayTrackArchiveRestriction.NONE
            "SAVED" -> RunwayTrackArchiveRestriction.SAVED
            "SESSION" -> RunwayTrackArchiveRestriction.SESSION_ONLY
            "RESTRICTED" -> RunwayTrackArchiveRestriction.RESTRICTED
            "LIMIT" -> RunwayTrackArchiveRestriction.LIMIT
            "UNAVAILABLE" -> RunwayTrackArchiveRestriction.UNAVAILABLE
            else -> RunwayTrackArchiveRestriction.UNKNOWN
        }

    internal fun parsePositionSource(raw: String): PositionSource =
        PositionSource.entries.firstOrNull { it.name == raw.trim().uppercase() } ?: PositionSource.UNAVAILABLE

    private fun PositionSource.isObserved(): Boolean = when (this) {
        PositionSource.LIVE_OBSERVED,
        PositionSource.LAST_KNOWN,
        PositionSource.RECORDED_TRAJECTORY -> true
        PositionSource.ESTIMATED,
        PositionSource.ESTIMATED_HISTORICAL_ROUTE,
        PositionSource.UNAVAILABLE -> false
    }

    private fun evaluateFreshness(
        source: PositionSource,
        track: List<FlightTrackPointDto>,
        evaluatedAtUtc: String
    ): RunwayTrackFreshness = when (source) {
        PositionSource.RECORDED_TRAJECTORY -> RunwayTrackFreshness.HISTORICAL
        PositionSource.LAST_KNOWN -> RunwayTrackFreshness.STALE
        PositionSource.LIVE_OBSERVED -> {
            val evaluatedMs = parseEpochMs(evaluatedAtUtc) ?: return RunwayTrackFreshness.UNKNOWN
            val latestMs = track.mapNotNull { parseEpochMs(it.recordedAtUtc) }.maxOrNull()
                ?: return RunwayTrackFreshness.UNKNOWN
            val ageMs = evaluatedMs - latestMs
            when {
                ageMs < 0L -> RunwayTrackFreshness.UNKNOWN
                ageMs <= FRESHNESS_MS -> RunwayTrackFreshness.FRESH
                else -> RunwayTrackFreshness.STALE
            }
        }
        PositionSource.ESTIMATED,
        PositionSource.ESTIMATED_HISTORICAL_ROUTE,
        PositionSource.UNAVAILABLE -> RunwayTrackFreshness.UNKNOWN
    }

    private fun parseEpochMs(isoUtc: String): Long? =
        runCatching { Instant.parse(isoUtc).toEpochMilliseconds() }.getOrNull()

    private fun FlightTrackPointDto.toGeoPointOrNull(): GeoPoint? {
        val point = GeoPoint(latitude, longitude)
        return if (point.isValid) point.normalized() else null
    }

    private fun GeoBounds.isValidViewport(): Boolean =
        south.isFinite() && north.isFinite() && west.isFinite() && east.isFinite() &&
            south in -90.0..90.0 && north in -90.0..90.0 &&
            west in -180.0..180.0 && east in -180.0..180.0 &&
            south <= north

    private fun sampleOf(
        point: GeoPoint,
        recordedAtUtc: String?,
        observed: Boolean,
        camera: RunwayCameraTransform?
    ): RunwayTrackSample = RunwayTrackSample(
        point = point,
        recordedAtUtc = recordedAtUtc,
        isObservedSample = observed,
        screenPoint = camera?.project(point)
    )

    private fun emptyOverlay(
        journey: FlightJourneyDto,
        positionSource: PositionSource,
        archiveRestriction: RunwayTrackArchiveRestriction,
        freshness: RunwayTrackFreshness,
        canPersistTrack: Boolean,
        blockedReason: RunwayReplayBlockReason
    ) = RunwayReplayOverlay(
        flightId = journey.flightId,
        positionSource = positionSource,
        providerCode = journey.providerCode,
        isSynthetic = journey.isSynthetic,
        archiveState = journey.archiveState,
        archiveRestriction = archiveRestriction,
        freshness = freshness,
        segments = emptyList(),
        isolatedSamples = emptyList(),
        sourceSampleCount = journey.flownTrack.size,
        observedSamplesInViewport = 0,
        gapSplitCount = 0,
        canPersistTrack = canPersistTrack,
        blockedReason = blockedReason
    )

    private data class ClippedVertex(val point: GeoPoint, val isOriginal: Boolean)
    private data class ClippedSegment(val start: ClippedVertex, val end: ClippedVertex, val isDegenerate: Boolean)

    /**
     * Liang-Barsky clip of segment `[a, b]` against [viewport] in unwrapped local longitude space
     * so antimeridian-crossing viewports and strips stay intact.
     */
    private fun clipSegment(
        a: GeoPoint,
        b: GeoPoint,
        viewport: GeoBounds
    ): ClippedSegment? {
        val span = if (viewport.west <= viewport.east) {
            viewport.east - viewport.west
        } else {
            (viewport.east + 360.0) - viewport.west
        }
        val clipLon = span < 360.0 - 1e-9

        val aLat = a.lat
        val bLat = b.lat
        val dLat = bLat - aLat

        val aLonRaw = Geodesic.normalizeLon(a.lon)
        var dLon = Geodesic.normalizeLon(b.lon) - aLonRaw
        if (dLon > 180.0) dLon -= 360.0
        if (dLon < -180.0) dLon += 360.0

        val aLon: Double
        val minLon: Double
        val maxLon: Double
        if (clipLon) {
            minLon = viewport.west
            maxLon = viewport.west + span
            val viewportMid = viewport.west + span * 0.5
            val segMid = aLonRaw + dLon * 0.5
            val shift = round((viewportMid - segMid) / 360.0) * 360.0
            aLon = aLonRaw + shift
        } else {
            aLon = aLonRaw
            minLon = -180.0
            maxLon = 180.0
        }

        var t0 = 0.0
        var t1 = 1.0

        fun clipEdge(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= -EPS
            val r = q / p
            if (p < 0.0) {
                if (r > t1) return false
                if (r > t0) t0 = r
            } else {
                if (r < t0) return false
                if (r < t1) t1 = r
            }
            return true
        }

        if (!clipEdge(-dLat, aLat - viewport.south)) return null
        if (!clipEdge(dLat, viewport.north - aLat)) return null
        if (clipLon) {
            if (!clipEdge(-dLon, aLon - minLon)) return null
            if (!clipEdge(dLon, maxLon - aLon)) return null
        }

        if (t0 > t1) return null

        val startOriginal = t0 <= EPS
        val endOriginal = t1 >= 1.0 - EPS
        val startPoint = if (startOriginal) a.normalized() else GeoPoint(
            (aLat + dLat * t0).coerceIn(-90.0, 90.0),
            Geodesic.normalizeLon(aLon + dLon * t0)
        )
        val endPoint = if (endOriginal) b.normalized() else GeoPoint(
            (aLat + dLat * t1).coerceIn(-90.0, 90.0),
            Geodesic.normalizeLon(aLon + dLon * t1)
        )
        return ClippedSegment(
            start = ClippedVertex(startPoint, startOriginal),
            end = ClippedVertex(endPoint, endOriginal),
            isDegenerate = t1 - t0 <= EPS
        )
    }
}

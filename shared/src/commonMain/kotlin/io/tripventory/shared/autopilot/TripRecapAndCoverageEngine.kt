package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.DateTimeUnit
import kotlin.time.Instant
import kotlin.math.round

/**
 * Daily Recap, Trip/Journey Recap, and honest Regional Coverage engine (AP13).
 *
 * - Never assigns global coverage from a small sample.
 * - Omits percentage when denominator has no valid basis.
 * - Handles timezone crossings and late sync cleanly (one recap updated on corrections).
 */

@Serializable
data class DailyRecap(
    val localDate: String,
    val zones: List<String>,
    val totalDistanceKm: Double,
    val distanceByModeKm: Map<AutopilotMode, Double>,
    val walkingDistanceKm: Double,
    val filteredElevationGainM: Double,
    val movingTimeMinutes: Long,
    val stoppedTimeMinutes: Long,
    val newDiscoveriesCount: Int,
    val exceptional9PlusCount: Int,
    val bestDiscoveryName: String?,
    val bestDiscoveryScore: Double?,
    val revision: Int = 1
)

@Serializable
data class RegionalCoverageReport(
    val regionLabel: String,
    val visitedCount: Int,
    val totalQualifiedCount: Int?,
    val coveragePercent: Double?, // null when denominator is unknown/zero
    val sourceLabel: String,
    val datasetVersion: String,
    val criteriaLabel: String,
    val nextTimeSuggestions: List<RadarCandidate>
)

@Serializable
data class TripRecap(
    val title: String,
    val days: List<DailyRecap>,
    val totalDistanceKm: Double,
    val totalCountriesCount: Int,
    val totalDiscoveriesCount: Int,
    val topHighlightName: String?,
    val topHighlightScore: Double?,
    val scoreSummary: LiveTripScoreSummary,
    val coverage: RegionalCoverageReport?,
    val storyCardAspect: String = "9:16"
)

class TripRecapAndCoverageEngine(
    private val scoringEngine: LiveTripScoringEngine = LiveTripScoringEngine()
) {
    // Half-open intervals: midnight belongs to the new day. When a segment
    // has no interior fixes, distribute its totals by elapsed time, not wall hours.
    private fun slices(segment: AutopilotSegment): List<AutopilotSegment> {
        if (segment.isPrivate) return emptyList()
        if (segment.startLocalDate == segment.endLocalDate || segment.durationMillis == 0L) return listOf(segment)
        val zone = runCatching { TimeZone.of(segment.startZoneId) }.getOrDefault(TimeZone.UTC)
        val pieces = mutableListOf<AutopilotSegment>()
        var cursor = segment.startEpochMillis
        while (cursor < segment.endEpochMillis) {
            val day = Instant.fromEpochMilliseconds(cursor).toLocalDateTime(zone).date
            val midnight = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
            val until = minOf(segment.endEpochMillis, midnight)
            if (until <= cursor) break
            val fraction = (until - cursor).toDouble() / segment.durationMillis
            pieces += segment.copy(
                startEpochMillis = cursor, endEpochMillis = until,
                startLocalDate = day.toString(), endLocalDate = day.toString(),
                distanceMeters = segment.distanceMeters * fraction,
                elevationGainMeters = segment.elevationGainMeters * fraction
            )
            cursor = until
        }
        return pieces
    }

    /** Allocate already-filtered totals by measured movement, preserving the original segment totals. */
    private fun measuredSlices(segment: AutopilotSegment, fixes: List<AutopilotSample>): List<AutopilotSegment> {
        if (segment.isPrivate) return emptyList()
        if (segment.startLocalDate == segment.endLocalDate && segment.startZoneId == segment.endZoneId) return listOf(segment)
        val track = fixes.filter {
            it.sessionId == segment.tripId && it.sequenceNo in segment.startSequenceNo..segment.endSequenceNo &&
                it.epochMillis in segment.startEpochMillis..segment.endEpochMillis
        }.sortedBy { it.sequenceNo }
        if (track.size < 2 || track.first().epochMillis != segment.startEpochMillis ||
            track.last().epochMillis != segment.endEpochMillis) return slices(segment)
        val edges = mutableListOf<AutopilotSegment>()
        for (index in 1 until track.size) {
            val a = track[index - 1]
            val b = track[index]
            if (b.discontinuityBefore || b.epochMillis <= a.epochMillis || b.sequenceNo != a.sequenceNo + 1) return slices(segment)
            val distance = AutopilotGeo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            if (!distance.isFinite()) return slices(segment)
            val rise = if (a.altitudeMeters != null && b.altitudeMeters != null)
                (b.altitudeMeters - a.altitudeMeters).coerceAtLeast(0.0) else 0.0
            edges += segment.copy(
                startEpochMillis = a.epochMillis, endEpochMillis = b.epochMillis,
                startZoneId = a.zoneId, endZoneId = b.zoneId,
                startLocalDate = a.localDate, endLocalDate = b.localDate,
                startSequenceNo = a.sequenceNo, endSequenceNo = b.sequenceNo,
                distanceMeters = distance, elevationGainMeters = rise
            )
        }
        val distance = edges.sumOf { it.distanceMeters }
        val rise = edges.sumOf { it.elevationGainMeters }
        return edges.flatMap { edge ->
            val elapsed = edge.durationMillis.toDouble() / segment.durationMillis
            val distanceWeight = if (distance > 0) edge.distanceMeters / distance else elapsed
            val riseWeight = if (rise > 0) edge.elevationGainMeters / rise else elapsed
            slices(edge.copy(distanceMeters = segment.distanceMeters * distanceWeight,
                elevationGainMeters = segment.elevationGainMeters * riseWeight))
        }
    }

    fun buildDays(
        segments: List<AutopilotSegment>,
        discoveries: List<ConfirmedDiscoveryFact>,
        fixes: List<AutopilotSample>,
        revision: Int = 1
    ): List<DailyRecap> {
        val pieces = segments.flatMap { measuredSlices(it, fixes) }
        val byDate = pieces.groupBy { it.startLocalDate }
        return dailyDates(pieces, discoveries).map { day ->
            buildDailyRecap(day, byDate[day].orEmpty(), discoveries, revision)
        }
    }

    fun dailyDates(segments: List<AutopilotSegment>, discoveries: List<ConfirmedDiscoveryFact>): List<String> =
        (segments.flatMap(::slices).map { it.startLocalDate } +
            discoveries.filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly }.mapNotNull { it.localDate })
            .filter { it.isNotBlank() }.distinct().sorted()

    fun buildDailyRecap(
        localDate: String,
        segments: List<AutopilotSegment>,
        discoveries: List<ConfirmedDiscoveryFact>,
        revision: Int = 1
    ): DailyRecap {
        val daySegs = segments.flatMap(::slices).filter { it.startLocalDate == localDate }
        val zones = daySegs.flatMap { listOf(it.startZoneId, it.endZoneId) }.distinct().sorted()
        val byMode = linkedMapOf<AutopilotMode, Double>()
        var movingMs = 0L
        var stoppedMs = 0L
        var elevGain = 0.0
        for (seg in daySegs) {
            if (seg.mode == AutopilotMode.IDLE || seg.mode == AutopilotMode.TRANSFER) {
                stoppedMs += seg.durationMillis
            } else {
                movingMs += seg.durationMillis
                val km = seg.distanceMeters / 1000.0
                byMode[seg.mode] = (byMode[seg.mode] ?: 0.0) + km
                elevGain += seg.elevationGainMeters
            }
        }
        val totalKm = round(byMode.values.sum() * 100.0) / 100.0
        val walkKm = round(((byMode[AutopilotMode.WALK] ?: 0.0) + (byMode[AutopilotMode.RUN] ?: 0.0) + (byMode[AutopilotMode.TREKKING] ?: 0.0)) * 100.0) / 100.0
        val unique = discoveries.filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly && it.localDate == localDate }.distinctBy { it.geoEntityId }
        val best = unique.filter { it.score != null }.maxByOrNull { it.score!! }
        return DailyRecap(
            localDate = localDate,
            zones = zones,
            totalDistanceKm = totalKm,
            distanceByModeKm = byMode,
            walkingDistanceKm = walkKm,
            filteredElevationGainM = round(elevGain),
            movingTimeMinutes = movingMs / 60_000L,
            stoppedTimeMinutes = stoppedMs / 60_000L,
            newDiscoveriesCount = unique.count { it.isFirstVisit },
            exceptional9PlusCount = unique.count { (it.score ?: 0.0) >= 9.0 },
            bestDiscoveryName = best?.name,
            bestDiscoveryScore = best?.score,
            revision = revision
        )
    }

    /** Compute honest regional coverage; omits percentage when denominator is null or zero. */
    fun buildCoverage(
        regionLabel: String,
        qualifiedCandidates: List<RadarCandidate>,
        denominatorReliable: Boolean,
        sourceLabel: String,
        datasetVersion: String,
        criteriaLabel: String
    ): RegionalCoverageReport {
        val unique = qualifiedCandidates.distinctBy { it.geoEntityId }
        val visited = unique.count { it.visited }
        val total = if (denominatorReliable && unique.isNotEmpty()) unique.size else null
        val pct = total?.let { round((visited * 1000.0) / it) / 10.0 }
        val nextTime = unique
            .filterNot { it.visited }
            .sortedWith(compareByDescending<RadarCandidate> { it.score ?: -1.0 }.thenBy { it.name })
            .take(12)
        return RegionalCoverageReport(
            regionLabel = regionLabel,
            visitedCount = visited,
            totalQualifiedCount = total,
            coveragePercent = pct,
            sourceLabel = sourceLabel,
            datasetVersion = datasetVersion,
            criteriaLabel = criteriaLabel,
            nextTimeSuggestions = nextTime
        )
    }

    fun buildTripRecap(
        title: String,
        segments: List<AutopilotSegment>,
        discoveries: List<ConfirmedDiscoveryFact>,
        coverage: RegionalCoverageReport? = null,
        revision: Int = 1,
        fixes: List<AutopilotSample> = emptyList()
    ): TripRecap {
        val daily = buildDays(segments, discoveries, fixes, revision)
        val totalKm = round(segments.filter { !it.isPrivate && it.mode != AutopilotMode.IDLE && it.mode != AutopilotMode.TRANSFER }.sumOf { it.distanceMeters } / 10.0) / 100.0
        val confirmed = discoveries.filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly }.distinctBy { it.geoEntityId }
        val best = confirmed.filter { it.score != null }.maxByOrNull { it.score!! }
        return TripRecap(
            title = title,
            days = daily,
            totalDistanceKm = totalKm,
            totalCountriesCount = confirmed.map { it.countryCode }.filter { it.isNotBlank() }.distinct().size,
            totalDiscoveriesCount = confirmed.size,
            topHighlightName = best?.name,
            topHighlightScore = best?.score,
            scoreSummary = scoringEngine.scoreTrip(confirmed),
            coverage = coverage
        )
    }
}

fun captureLocalTime(epochMs: Long): Pair<String, String> {
    val zone = TimeZone.currentSystemDefault()
    return zone.id to Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).date.toString()
}

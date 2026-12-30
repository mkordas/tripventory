package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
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
    fun buildDailyRecap(
        localDate: String,
        segments: List<AutopilotSegment>,
        discoveries: List<ConfirmedDiscoveryFact>,
        revision: Int = 1
    ): DailyRecap {
        val daySegs = segments.filter { !it.isPrivate && (it.startLocalDate == localDate || it.endLocalDate == localDate) }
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
                byMode[seg.mode] = round(((byMode[seg.mode] ?: 0.0) + km) * 100.0) / 100.0
                elevGain += seg.elevationGainMeters
            }
        }
        val totalKm = round(byMode.values.sum() * 100.0) / 100.0
        val walkKm = round(((byMode[AutopilotMode.WALK] ?: 0.0) + (byMode[AutopilotMode.RUN] ?: 0.0) + (byMode[AutopilotMode.TREKKING] ?: 0.0)) * 100.0) / 100.0
        val unique = discoveries.filter { it.confirmed && !it.isAirportOnly }.distinctBy { it.geoEntityId }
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
        revision: Int = 1
    ): TripRecap {
        val dates = segments.flatMap { listOf(it.startLocalDate, it.endLocalDate) }.filter { it.isNotBlank() }.distinct().sorted()
        val daily = dates.map { d -> buildDailyRecap(d, segments, discoveries, revision) }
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

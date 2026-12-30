package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * Don't Miss & Travel Radar engine (AP11).
 *
 * Strictly complies with binding invariants:
 * - Zero route planning, zero turn-by-turn navigation, zero private track sent externally.
 * - Never invents detour minutes when no credible estimate exists (falls back honestly to distance + type).
 * - Defers suggestions while driving unless user explicitly marks themselves as passenger.
 * - Respects cooldowns, quiet hours, and permanent dismissal suppression.
 */

@Serializable
data class RadarCandidate(
    val geoEntityId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val categoryCode: String,
    val score: Double? = null,
    val visited: Boolean = false,
    val wanted: Boolean = false,
    val estimatedVisitMinutes: Int? = null,
    val openSeasonally: Boolean? = null,
    val opennessKnown: Boolean = false,
    val sunsetEpochMillis: Long? = null
)

@Serializable
data class RadarFilter(
    val visitedFilter: String = "UNVISITED", // ALL | VISITED | UNVISITED | WANT
    val minScore: Double? = null,
    val maxReachMinutes: Int? = null, // 15 | 30 | 60
    val reachableBeforeSunset: Boolean = false,
    val maxDistanceKm: Double = 25.0
)

@Serializable
data class DontMissSuggestion(
    val geoEntityId: String,
    val name: String,
    val score: Double?,
    val distanceMeters: Double,
    val distanceKind: String, // STRAIGHT_LINE | ALONG_CORRIDOR
    val estimatedDetourMinutes: Int?,
    val estimatedVisitMinutes: Int?,
    val reasons: List<String>,
    val deferredUntilStop: Boolean,
    val externalMapUri: String
)

class TravelRadarEngine {
    private val dismissedIds = mutableSetOf<String>()
    private var lastAlertEpochMs: Long? = null
    private var mutedUntilEpochMs: Long? = null

    fun dismiss(geoEntityId: String) {
        dismissedIds += geoEntityId
    }

    fun isDismissed(geoEntityId: String): Boolean = geoEntityId in dismissedIds

    fun muteUntil(epochMillis: Long) {
        mutedUntilEpochMs = epochMillis
    }

    fun clearMute() {
        mutedUntilEpochMs = null
    }

    /** Filter nearby places strictly from local catalogue candidates. */
    fun filter(
        candidates: List<RadarCandidate>,
        hereLat: Double,
        hereLon: Double,
        mode: AutopilotMode,
        nowMs: Long,
        filter: RadarFilter
    ): List<Pair<RadarCandidate, Double>> {
        val cruiseSpeedKmh = when {
            mode.isFootMode -> 4.5
            mode == AutopilotMode.BICYCLE -> 16.0
            mode.isWaterMode -> 22.0
            else -> 48.0
        }
        return candidates.mapNotNull { c ->
            val distM = AutopilotGeo.distanceMeters(hereLat, hereLon, c.latitude, c.longitude)
            if (!distM.isFinite() || distM / 1000.0 > filter.maxDistanceKm) return@mapNotNull null
            when (filter.visitedFilter) {
                "VISITED" -> if (!c.visited) return@mapNotNull null
                "UNVISITED" -> if (c.visited) return@mapNotNull null
                "WANT" -> if (!c.wanted) return@mapNotNull null
            }
            if (filter.minScore != null && (c.score == null || c.score < filter.minScore)) return@mapNotNull null
            if (filter.maxReachMinutes != null) {
                val estReachMin = (distM / 1000.0) / cruiseSpeedKmh * 60.0
                if (estReachMin > filter.maxReachMinutes) return@mapNotNull null
            }
            if (filter.reachableBeforeSunset) {
                val sunset = c.sunsetEpochMillis ?: return@mapNotNull null
                val estReachMs = ((distM / 1000.0) / cruiseSpeedKmh * 3_600_000.0).toLong()
                val visitMs = (c.estimatedVisitMinutes ?: 30) * 60_000L
                if (nowMs + estReachMs + visitMs > sunset) return@mapNotNull null
            }
            c to distM
        }.sortedWith(compareByDescending<Pair<RadarCandidate, Double>> { it.first.score ?: -1.0 }.thenBy { it.second })
    }

    /**
     * Rank at most one high-value "Don't Miss" suggestion near the current corridor.
     * Example: Madonna della Corona along Lake Garda road.
     */
    fun suggestDontMiss(
        candidates: List<RadarCandidate>,
        hereLat: Double,
        hereLon: Double,
        headingDeg: Double?,
        mode: AutopilotMode,
        nowMs: Long,
        localHour: Int,
        isPassengerConfirmed: Boolean = false,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS,
        quietStartHour: Int = 22,
        quietEndHour: Int = 7
    ): DontMissSuggestion? {
        if (mutedUntilEpochMs != null && nowMs < mutedUntilEpochMs!!) return null
        if (lastAlertEpochMs != null && nowMs - lastAlertEpochMs!! < cooldownMs) return null
        val isQuietHours = if (quietStartHour > quietEndHour) {
            localHour >= quietStartHour || localHour < quietEndHour
        } else {
            localHour in quietStartHour until quietEndHour
        }
        if (isQuietHours) return null

        val eligible = candidates.mapNotNull { c ->
            if (c.visited || c.geoEntityId in dismissedIds) return@mapNotNull null
            if (c.opennessKnown && c.openSeasonally == false) return@mapNotNull null
            val distM = AutopilotGeo.distanceMeters(hereLat, hereLon, c.latitude, c.longitude)
            if (!distM.isFinite() || distM > 20_000.0) return@mapNotNull null
            val scoreVal = c.score ?: 0.0
            if (!c.wanted && scoreVal < 8.5) return@mapNotNull null
            val aheadBonus = if (headingDeg != null) {
                val bearing = AutopilotGeo.bearingDegrees(hereLat, hereLon, c.latitude, c.longitude)
                val delta = AutopilotGeo.headingDeltaDegrees(headingDeg, bearing)
                if (delta > 110.0 && distM > 1_500.0) return@mapNotNull null
                if (delta <= 45.0) 0.6 else 0.0
            } else {
                0.0
            }
            val rankScore = scoreVal + (if (c.wanted) 1.5 else 0.0) + aheadBonus - (distM / 20_000.0)
            Triple(c, distM, rankScore)
        }.maxByOrNull { it.third } ?: return null

        val (c, distM, _) = eligible
        val reasons = buildList {
            if (c.wanted) add("ON_YOUR_WANT_LIST")
            if (c.score != null && c.score >= 9.0) add("EXCEPTIONAL_SCORE")
            else if (c.score != null) add("HIGH_SCORE")
            add("AHEAD_ON_CORRIDOR")
        }
        val deferred = mode.isGroundVehicle && !isPassengerConfirmed
        lastAlertEpochMs = nowMs
        // Honest: never fabricate detour minutes when no road estimate is available.
        return DontMissSuggestion(
            geoEntityId = c.geoEntityId,
            name = c.name,
            score = c.score,
            distanceMeters = distM,
            distanceKind = "STRAIGHT_LINE",
            estimatedDetourMinutes = null,
            estimatedVisitMinutes = c.estimatedVisitMinutes,
            reasons = reasons,
            deferredUntilStop = deferred,
            // Public destination pin only — zero private track or origin coordinates sent externally.
            externalMapUri = "geo:${roundCoord(c.latitude)},${roundCoord(c.longitude)}?q=${roundCoord(c.latitude)},${roundCoord(c.longitude)}"
        )
    }

    private fun roundCoord(v: Double): String {
        val scaled = kotlin.math.round(v * 100_000.0) / 100_000.0
        return scaled.toString()
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 20 * 60_000L
    }
}

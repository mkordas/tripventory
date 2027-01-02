package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable
import kotlin.math.round

/**
 * Live Trip Score, border hysteresis, Country #N welcome, Travel Fingerprint delta,
 * and Records/Achievements recalculation (AP12).
 *
 * Strictly preserves domain invariants:
 * - Descriptive local Live Trip Score = mean of up to 5 highest distinct confirmed rated places,
 *   plus separate category diversity count. NEVER alters global TP, rarity, or scoring weights.
 * - Airport never credits city; transit/takeoff never credits country.
 * - Country border crossing event is separated from qualified country credit.
 */

@Serializable
data class ConfirmedDiscoveryFact(
    val geoEntityId: String,
    val name: String,
    val categoryCode: String,
    val countryCode: String,
    val score: Double?, // 0..10 scale when known, null when unrated (never 0!)
    val confirmed: Boolean,
    val isFirstVisit: Boolean,
    val altitudeMeters: Double? = null,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val isAirportOnly: Boolean = false,
    val isTransitOnly: Boolean = false,
    val episodeId: String? = null,
    val tripId: String? = null,
    val visitId: String? = null,
    val suggestionId: String? = null,
    val source: String = "AUTO_VISIT",
    val epochMillis: Long? = null,
    val localDate: String? = null,
    val pendingSync: Boolean = false,
    val hasCoordinates: Boolean = true
)

@Serializable
data class LiveTripScoreSummary(
    val formulaVersion: String = FORMULA_VERSION,
    val descriptiveScore: Double?, // null when zero distinct confirmed rated places
    val topContributors: List<String>,
    val ratedUniqueCount: Int,
    val unratedUniqueCount: Int,
    val diversityCategoryCount: Int,
    val diversityCategories: List<String>
) {
    companion object {
        const val FORMULA_VERSION = "live-trip-score-v1-top5-mean"
    }
}

@Serializable
data class BorderCrossingEvent(
    val fromCountryCode: String,
    val toCountryCode: String,
    val atEpochMillis: Long,
    val isGeographicEventOnly: Boolean = true,
    val qualifiesCountryCredit: Boolean = false,
    val countryOrdinalNumber: Int? = null
)

@Serializable
data class TravelFingerprintDelta(
    val newCountryCode: String,
    val ordinalNumber: Int,
    val accentHex: String = "#D4B87E", // Champagne Gold
    val animationDurationMs: Long = 4_000L,
    val reducedMotionStatic: Boolean = false
)

@Serializable
data class AutopilotRecordsSummary(
    val totalCarKm: Double,
    val highestPointMeters: Double?,
    val highestPointName: String?,
    val northernmostLat: Double?,
    val southernmostLat: Double?,
    val easternmostLon: Double?,
    val westernmostLon: Double?,
    val top100Count: Int,
    val islandCount: Int,
    val firstModesSeen: Set<AutopilotMode>
)

class LiveTripScoringEngine {
    /** Compute versioned descriptive Live Trip Score over confirmed unique discoveries. */
    fun scoreTrip(discoveries: List<ConfirmedDiscoveryFact>): LiveTripScoreSummary {
        val uniqueConfirmed = discoveries
            .filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly }
            .distinctBy { it.geoEntityId }

        val rated = uniqueConfirmed
            .filter { it.score != null && it.score.isFinite() }
            .sortedWith(compareByDescending<ConfirmedDiscoveryFact> { it.score ?: 0.0 }.thenBy { it.geoEntityId })
        val top5 = rated.take(5)
        val mean = if (top5.isEmpty()) null else {
            val raw = top5.sumOf { it.score!! } / top5.size.toDouble()
            round(raw * 100.0) / 100.0
        }
        val categories = uniqueConfirmed.map { it.categoryCode }.filter { it.isNotBlank() }.distinct().sorted()
        return LiveTripScoreSummary(
            descriptiveScore = mean,
            topContributors = top5.map { it.geoEntityId },
            ratedUniqueCount = rated.size,
            unratedUniqueCount = uniqueConfirmed.size - rated.size,
            diversityCategoryCount = categories.size,
            diversityCategories = categories
        )
    }

    /**
     * Border crossing hysteresis detector: requires [requiredConsecutiveFixes] inside the new country
     * AND separation from the last accepted country event so GPS oscillation at a border produces at most one event.
     */
    class BorderCrossingDetector(
        private val requiredConsecutiveFixes: Int = 3,
        private val minDwellMs: Long = 120_000L
    ) {
        private var currentCountry: String? = null
        private var pendingCountry: String? = null
        private var pendingCount: Int = 0
        private var pendingSinceMs: Long = 0L

        fun seedCountry(iso3: String) {
            currentCountry = iso3
        }

        fun offer(
            countryCode: String?,
            atMs: Long,
            accuracyMeters: Double,
            hasQualifiedVisitInNewCountry: Boolean = false,
            priorCountedCountries: Set<String> = emptySet(),
            isAirportTransitOnly: Boolean = false
        ): BorderCrossingEvent? {
            if (countryCode.isNullOrBlank() || accuracyMeters > 80.0) return null
            if (currentCountry == null) {
                currentCountry = countryCode
                return null
            }
            if (countryCode == currentCountry) {
                pendingCountry = null
                pendingCount = 0
                return null
            }
            if (pendingCountry != countryCode) {
                pendingCountry = countryCode
                pendingCount = 1
                pendingSinceMs = atMs
                return null
            }
            pendingCount += 1
            if (pendingCount < requiredConsecutiveFixes || atMs - pendingSinceMs < minDwellMs) {
                return null
            }
            val from = currentCountry!!
            currentCountry = countryCode
            pendingCountry = null
            pendingCount = 0
            val credit = hasQualifiedVisitInNewCountry && !isAirportTransitOnly && countryCode !in priorCountedCountries
            val ordinal = if (credit) priorCountedCountries.size + 1 else null
            return BorderCrossingEvent(
                fromCountryCode = from,
                toCountryCode = countryCode,
                atEpochMillis = atMs,
                isGeographicEventOnly = !credit,
                qualifiesCountryCredit = credit,
                countryOrdinalNumber = ordinal
            )
        }
    }

    /** Create Champagne Gold Travel Fingerprint addition delta for a newly counted country (never twice). */
    fun countryWelcomeDelta(
        countryCode: String,
        alreadyCountedCountries: Set<String>,
        reducedMotion: Boolean = false
    ): TravelFingerprintDelta? {
        if (countryCode.isBlank() || countryCode in alreadyCountedCountries) return null
        return TravelFingerprintDelta(
            newCountryCode = countryCode,
            ordinalNumber = alreadyCountedCountries.size + 1,
            reducedMotionStatic = reducedMotion
        )
    }

    /** Recalculate live records from canonical segments and confirmed visits (re-runs cleanly after edits/undo). */
    fun computeRecords(
        segments: List<AutopilotSegment>,
        discoveries: List<ConfirmedDiscoveryFact>,
        top100Ids: Set<String> = emptySet(),
        previousModes: Set<AutopilotMode> = emptySet()
    ): AutopilotRecordsSummary {
        val validSegments = segments.filter { !it.isPrivate && !it.isTransit }
        val carKm = validSegments
            .filter { it.mode == AutopilotMode.CAR || it.mode == AutopilotMode.MOTORCYCLE }
            .sumOf { it.distanceMeters } / 1000.0
        val validDiscoveries = discoveries.filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly }.distinctBy { it.geoEntityId }
        val positioned = validDiscoveries.filter { it.hasCoordinates && (it.latitude != 0.0 || it.longitude != 0.0) }
        val highest = validDiscoveries.filter { it.altitudeMeters != null }.maxByOrNull { it.altitudeMeters!! }
        val currentModes = validSegments.map { it.mode }.filter { it != AutopilotMode.IDLE && it != AutopilotMode.UNKNOWN && it != AutopilotMode.TRANSFER }.toSet()
        return AutopilotRecordsSummary(
            totalCarKm = round(carKm * 100.0) / 100.0,
            highestPointMeters = highest?.altitudeMeters,
            highestPointName = highest?.name,
            northernmostLat = positioned.maxOfOrNull { it.latitude },
            southernmostLat = positioned.minOfOrNull { it.latitude },
            easternmostLon = positioned.maxOfOrNull { it.longitude },
            westernmostLon = positioned.minOfOrNull { it.longitude },
            top100Count = validDiscoveries.count { it.geoEntityId in top100Ids },
            islandCount = validDiscoveries.count { it.categoryCode == "ISLAND" },
            firstModesSeen = currentModes - previousModes
        )
    }
}

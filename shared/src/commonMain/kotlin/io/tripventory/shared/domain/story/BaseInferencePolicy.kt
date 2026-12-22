package io.tripventory.shared.domain.story

import kotlinx.serialization.Serializable

/** One historical or story trip's origin observation for deterministic base inference (§9, OD-60). */
data class TripStartObservation(
    val journeyId: String,
    val geoEntityId: String,
    val label: String,
    val entityType: String, // CITY | TERRITORIAL_UNIT
    val countryGeoEntityId: String? = null,
    val countryLabel: String? = null,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val year: Int? = null,
    /** Origins filled in from a saved or inferred base are NEVER counted (prevents self-confirming loops). */
    val originSource: String // EXPLICIT | NARRATIVE | SAVED_BASE | INFERRED_BASE | UNKNOWN
)

data class SavedTravelBase(
    val geoEntityId: String,
    val label: String,
    val entityType: String,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val isCurrent: Boolean,
    val startYear: Int? = null,
    val endYear: Int? = null
)

data class RejectedBaseGuess(
    val geoEntityId: String,
    val periodStartYear: Int?,
    val periodEndYear: Int?,
    val tripCountAtRejection: Int
)

@Serializable
data class InferredBaseResult(
    val geoEntityId: String,
    val label: String,
    val entityType: String,
    val countryCode: String? = null,
    val flagEmoji: String? = null,
    val periodStartYear: Int? = null,
    val periodEndYear: Int? = null,
    val tripCount: Int,
    val reason: String
)

enum class OriginResolutionSource { EXPLICIT, NARRATIVE, SAVED_BASE, INFERRED_BASE, UNKNOWN }

data class ResolvedOrigin(
    val geoEntityId: String?,
    val label: String?,
    val entityType: String?,
    val source: OriginResolutionSource,
    val reason: String? = null,
    val inferred: Boolean = false
)

/**
 * Pure deterministic travel-base inference policy (§9, OD-60).
 *
 * Rules:
 * 1. Counts ONE start per journey/trip (never every leg, connection, return leg, or onward hop).
 * 2. Never counts origins whose source is `SAVED_BASE` or `INFERRED_BASE` (no self-confirming guesses).
 * 3. Infers per period so a move (e.g. Poland -> UK) yields two bases, not one global winner.
 * 4. Undated trips do not decide a period.
 * 5. Requires >= 2 trips and a strict clear leader; ties or thin evidence stay unknown.
 * 6. Uses city when trips consistently start in one city, otherwise country.
 * 7. Respects rejected guesses unless materially new evidence (strictly higher trip count) exists.
 * 8. Never credits a base as a visited country or city.
 */
object BaseInferencePolicy {
    const val MIN_TRIPS = 2

    fun inferBases(
        observations: List<TripStartObservation>,
        rejected: List<RejectedBaseGuess> = emptyList()
    ): List<InferredBaseResult> {
        // Count only explicit/narrative starts, one per unique journeyId.
        val eligible = observations
            .filter { it.originSource == "EXPLICIT" || it.originSource == "NARRATIVE" }
            .distinctBy { it.journeyId }
        val dated = eligible.filter { it.year != null }.sortedBy { it.year }
        if (dated.size < MIN_TRIPS) return emptyList()

        // Split into periods wherever the dominant country changes consecutively (detects moves like Poland -> UK).
        val periods = segmentPeriods(dated)
        val results = mutableListOf<InferredBaseResult>()
        for ((startYear, endYear, group) in periods) {
            val winner = pickWinner(group, startYear, endYear) ?: continue
            val blocked = rejected.any { r ->
                r.geoEntityId == winner.geoEntityId &&
                    r.periodStartYear == winner.periodStartYear &&
                    r.periodEndYear == winner.periodEndYear &&
                    winner.tripCount <= r.tripCountAtRejection
            }
            if (!blocked) results += winner
        }
        return results
    }

    /** Exact §9 precedence: explicit -> narrative -> saved valid at time -> saved current (if plausible) -> inferred -> unknown. */
    fun resolveOrigin(
        explicitGeoId: String?,
        explicitLabel: String?,
        narrativeGeoId: String?,
        narrativeLabel: String?,
        tripYear: Int?,
        savedBases: List<SavedTravelBase>,
        inferredBases: List<InferredBaseResult>
    ): ResolvedOrigin {
        if (!explicitGeoId.isNullOrBlank() || !explicitLabel.isNullOrBlank()) {
            return ResolvedOrigin(explicitGeoId, explicitLabel, null, OriginResolutionSource.EXPLICIT, null, false)
        }
        if (!narrativeGeoId.isNullOrBlank() || !narrativeLabel.isNullOrBlank()) {
            return ResolvedOrigin(narrativeGeoId, narrativeLabel, null, OriginResolutionSource.NARRATIVE, "From your story", false)
        }
        // Saved base valid at tripYear
        if (tripYear != null) {
            val historicalMatch = savedBases.firstOrNull { base ->
                val afterStart = base.startYear == null || tripYear >= base.startYear
                val beforeEnd = base.endYear == null || tripYear <= base.endYear
                afterStart && beforeEnd
            }
            if (historicalMatch != null) {
                return ResolvedOrigin(
                    historicalMatch.geoEntityId,
                    historicalMatch.label,
                    historicalMatch.entityType,
                    OriginResolutionSource.SAVED_BASE,
                    "Your travel base (${historicalMatch.label})",
                    inferred = true
                )
            }
        }
        // Saved current base only if plausible (not ruled out by startYear > tripYear)
        val current = savedBases.firstOrNull { it.isCurrent }
        if (current != null && (tripYear == null || current.startYear == null || tripYear >= current.startYear)) {
            return ResolvedOrigin(
                current.geoEntityId,
                current.label,
                current.entityType,
                OriginResolutionSource.SAVED_BASE,
                "Your current travel base (${current.label})",
                inferred = true
            )
        }
        // Inferred base matching the period (or sole inferred base when tripYear is null)
        val inferredMatch = if (tripYear != null) {
            inferredBases.firstOrNull { b ->
                (b.periodStartYear == null || tripYear >= b.periodStartYear) &&
                    (b.periodEndYear == null || tripYear <= b.periodEndYear)
            }
        } else {
            inferredBases.singleOrNull()
        }
        if (inferredMatch != null) {
            return ResolvedOrigin(
                inferredMatch.geoEntityId,
                inferredMatch.label,
                inferredMatch.entityType,
                OriginResolutionSource.INFERRED_BASE,
                inferredMatch.reason,
                inferred = true
            )
        }
        return ResolvedOrigin(null, null, null, OriginResolutionSource.UNKNOWN, null, false)
    }

    private fun segmentPeriods(dated: List<TripStartObservation>): List<Triple<Int, Int, List<TripStartObservation>>> {
        fun countryKey(o: TripStartObservation): String = o.countryGeoEntityId ?: o.geoEntityId
        val segments = mutableListOf<MutableList<TripStartObservation>>()
        for (obs in dated) {
            val current = segments.lastOrNull()
            if (current == null || countryKey(current.last()) == countryKey(obs)) {
                if (current == null) segments += mutableListOf(obs) else current += obs
            } else {
                // Only split into a new period if the new country appears >= MIN_TRIPS times consecutively or later in the block.
                val remainingSame = dated.dropWhile { it !== obs }.count { countryKey(it) == countryKey(obs) }
                if (remainingSame >= MIN_TRIPS) {
                    segments += mutableListOf(obs)
                } else {
                    current += obs
                }
            }
        }
        // Merge tiny trailing noise segments back if there's only one observation.
        val merged = mutableListOf<MutableList<TripStartObservation>>()
        for (seg in segments) {
            if (merged.isNotEmpty() && seg.size < MIN_TRIPS && seg.all { countryKey(it) != countryKey(merged.last().first()) }) {
                merged.last() += seg
            } else {
                merged += seg
            }
        }
        return merged.map { group ->
            Triple(group.minOf { it.year!! }, group.maxOf { it.year!! }, group)
        }
    }

    private fun pickWinner(
        group: List<TripStartObservation>,
        startYear: Int,
        endYear: Int
    ): InferredBaseResult? {
        if (group.size < MIN_TRIPS) return null
        fun countryKey(o: TripStartObservation): String = o.countryGeoEntityId ?: o.geoEntityId
        val byCountry = group.groupBy(::countryKey).entries.sortedByDescending { it.value.size }
        val topCountry = byCountry.first()
        val runnerUpCount = byCountry.getOrNull(1)?.value?.size ?: 0
        // Tie or thin evidence -> stay unknown!
        if (topCountry.value.size < MIN_TRIPS || topCountry.value.size == runnerUpCount) return null

        val countryTrips = topCountry.value
        val cities = countryTrips.filter { it.entityType == "CITY" }
        val topCity = cities.groupBy { it.geoEntityId }.entries.sortedByDescending { it.value.size }.firstOrNull()
        val consistentCity = topCity != null &&
            topCity.value.size >= MIN_TRIPS &&
            topCity.value.size.toDouble() / countryTrips.size >= 0.75

        return if (consistentCity) {
            val sample = topCity!!.value.first()
            InferredBaseResult(
                geoEntityId = sample.geoEntityId,
                label = sample.label,
                entityType = "CITY",
                countryCode = sample.countryCode,
                flagEmoji = sample.flagEmoji,
                periodStartYear = startYear,
                periodEndYear = endYear,
                tripCount = topCity.value.size,
                reason = "Most of your trips start in ${sample.label}"
            )
        } else {
            val sample = countryTrips.first()
            val label = sample.countryLabel ?: sample.label
            val id = sample.countryGeoEntityId ?: sample.geoEntityId
            InferredBaseResult(
                geoEntityId = id,
                label = label,
                entityType = "TERRITORIAL_UNIT",
                countryCode = sample.countryCode,
                flagEmoji = sample.flagEmoji,
                periodStartYear = startYear,
                periodEndYear = endYear,
                tripCount = countryTrips.size,
                reason = "Most of your trips start in $label"
            )
        }
    }
}

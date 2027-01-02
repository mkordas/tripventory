package io.tripventory.compose.autopilot

import io.tripventory.compose.autovisit.AutoVisitArrival
import io.tripventory.compose.autovisit.AutoVisitSuggestion
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.RadarCandidate
import io.tripventory.shared.autopilot.RegionalCoverageReport
import io.tripventory.shared.autopilot.TripRecapAndCoverageEngine
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Canonical discovery episode scoped strictly to one `(accountNamespace, tripId)` (R04 / R05).
 * Separates historical lifetime visits ("been before") from discoveries made during the active Trip.
 */
@Serializable
data class TripDiscoveryEpisode(
    val episodeId: String,
    val tripId: String,
    val geoEntityId: String,
    val visitId: String? = null,
    val suggestionId: String? = null,
    val source: String = "AUTO_VISIT", // AUTO_VISIT | SUGGESTION | MANUAL_CHECKIN | TRIP_LINKED
    val confirmed: Boolean = true,
    val pendingSync: Boolean = false,
    val epochMillis: Long? = null,
    val localDate: String? = null,
    val wasAlreadyBeenBeforeTrip: Boolean = false
)

@Serializable
private data class StoredTripEpisodesEnvelope(
    val byTripId: Map<String, List<TripDiscoveryEpisode>> = emptyMap(),
    val undoneEpisodeIds: Set<String> = emptySet(),
    val pendingUndoRetryIds: Set<String> = emptySet()
)

data class TripDiscoveryProjectionResult(
    val discoveries: List<ConfirmedDiscoveryFact>,
    val bestDiscovery: ConfirmedDiscoveryFact?,
    val coverageReport: RegionalCoverageReport?,
    val priorLifetimeBeenIds: Set<String>
)

/**
 * Persists trip-scoped discovery episodes & undone tombstones, builds honest trip-isolated
 * [ConfirmedDiscoveryFact] projections, and computes regional [RegionalCoverageReport] without
 * ever leaking a historical 9.9 visit into a new trip or fabricating `(0.0, 0.0)` coordinates.
 */
class AutopilotDiscoveryProjector(
    private val storage: OfflineCacheStorage?,
    private val accountNamespace: String,
    private val recapEngine: TripRecapAndCoverageEngine
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val storageKey = "tripventory.autopilot.trip_episodes.v1.$accountNamespace"

    private var byTrip: MutableMap<String, MutableList<TripDiscoveryEpisode>> = mutableMapOf()
    private var undoneEpisodeIds: MutableSet<String> = mutableSetOf()
    private var pendingUndoRetryIds: MutableSet<String> = mutableSetOf()

    init {
        loadFromStorage()
    }

    fun recordEpisode(episode: TripDiscoveryEpisode) {
        if (episode.episodeId in undoneEpisodeIds) return
        val list = byTrip.getOrPut(episode.tripId) { mutableListOf() }
        val existingIdx = list.indexOfFirst {
            it.episodeId == episode.episodeId ||
                (episode.visitId != null && it.visitId == episode.visitId)
        }
        if (existingIdx >= 0) {
            list[existingIdx] = episode
        } else {
            list += episode
        }
        persist()
    }

    fun episodesForTrip(tripId: String): List<TripDiscoveryEpisode> =
        byTrip[tripId]?.filterNot { it.episodeId in undoneEpisodeIds }.orEmpty()

    fun isUndone(episodeId: String): Boolean = episodeId in undoneEpisodeIds

    fun pendingUndoRetries(): Set<String> = pendingUndoRetryIds.toSet()

    fun markPendingUndoRetry(episodeId: String) {
        pendingUndoRetryIds += episodeId
        persist()
    }

    fun clearPendingUndoRetry(episodeId: String) {
        if (pendingUndoRetryIds.remove(episodeId)) persist()
    }

    fun markEpisodeUndone(episodeId: String) {
        undoneEpisodeIds += episodeId
        pendingUndoRetryIds.remove(episodeId)
        persist()
    }

    /** A visit activity normally has its own ID, distinct from the recording activity.
     * Bind only with matching on-device evidence and an unambiguous owner. */
    fun captureArrival(
        arrival: AutoVisitArrival, active: RoadTripDto, trips: List<RoadTripDto>,
        samples: List<io.tripventory.shared.autopilot.AutopilotSample>,
        segments: List<AutopilotSegment>, zones: List<io.tripventory.shared.autopilot.LocalPrivacyZone>,
        place: PlaceSnapshotEntryDto?, explore: ExploreState
    ) {
        val id = "arr-${arrival.visitId}"
        if (id in undoneEpisodeIds || byTrip.values.any { entries -> entries.any { it.visitId == arrival.visitId } }) return
        val owner = trips.firstOrNull { it.activityId.isNotBlank() && it.activityId == arrival.activityId }
        if (owner != null && owner.id != active.id) return
        val direct = active.activityId.isNotBlank() && arrival.activityId == active.activityId
        if (!direct) {
            val lat = place?.latitude ?: return
            val lon = place.longitude ?: return
            if (lat == 0.0 && lon == 0.0 || zones.any { it.contains(lat, lon) }) return
            if (trips.any { other ->
                other.id != active.id && (other.startedAt?.take(10) ?: "") <= arrival.localDate &&
                    (other.endedAt?.take(10) ?: "9999-12-31") >= arrival.localDate
            }) return
            val nearby = samples.any { fix ->
                fix.sessionId == active.id && fix.localDate == arrival.localDate && fix.accuracyMeters in 0.0..50.0 &&
                    !fix.isMock && zones.none { it.contains(fix.latitude, fix.longitude) } &&
                    segments.none { (it.isPrivate || it.mode == io.tripventory.shared.autopilot.AutopilotMode.PLANE) &&
                        (fix.sequenceNo in it.startSequenceNo..it.endSequenceNo ||
                            fix.epochMillis in it.startEpochMillis..it.endEpochMillis) } &&
                    io.tripventory.shared.autopilot.AutopilotGeo.distanceMeters(lat, lon, fix.latitude, fix.longitude) <= 100.0
            }
            if (!nearby) return
        }
        recordEpisode(TripDiscoveryEpisode(
            episodeId = id, tripId = active.id, geoEntityId = arrival.placeId, visitId = arrival.visitId,
            localDate = arrival.localDate, wasAlreadyBeenBeforeTrip = priorVisit(arrival, explore)
        ))
    }

    private fun priorVisit(arrival: AutoVisitArrival, explore: ExploreState): Boolean {
        val evidence = explore.evidencesByPlace[arrival.placeId].orEmpty().filter { it.active }
        val earlier = evidence.any { it.evidenceId != arrival.visitId && it.evidenceId != arrival.activityId &&
            it.latestKnownDate?.toString()?.let { date -> date < arrival.localDate } == true }
        return earlier || byTrip.values.any { entries -> entries.any { previous ->
            previous.confirmed && previous.episodeId !in undoneEpisodeIds && previous.visitId != arrival.visitId &&
                previous.geoEntityId == arrival.placeId && previous.localDate?.let { it < arrival.localDate } == true
        } }
    }

    /**
     * Build discoveries strictly for [trip] (or empty when [trip] is null).
     *
     * Rules:
     * - Historical `explore.footprintBeenIds` populate [priorLifetimeBeenIds] ("been before") ONLY.
     * - A place qualifies as a discovery of [trip] ONLY when backed by:
     *   (a) a persisted [TripDiscoveryEpisode] for `trip.id`, or
     *   (b) a live [AutoVisitArrival] whose `activityId == trip.activityId` or whose `localDate`
     *       falls cleanly inside `[tripStartLocalDate, tripEndLocalDate]` (never assigning a DATE_ONLY
     *       entry to two trips when [trip] has no clear window or another trip owns it).
     *   (c) a live [AutoVisitSuggestion] whose `detectedAtMs` falls inside `[tripStartMs, tripEndMs]`.
     * - Repeat visits remain visible with `isFirstVisit = false`.
     * - Places missing coordinates keep `hasCoordinates = false` so maps never draw `(0.0, 0.0)`.
     */
    fun project(
        trip: RoadTripDto?,
        segments: List<AutopilotSegment>,
        allPlacesById: Map<String, PlaceSnapshotEntryDto>,
        explore: ExploreState,
        arrivals: List<AutoVisitArrival>,
        suggestions: List<AutoVisitSuggestion>,
        suppressedPlaceIds: Set<String>,
        allCandidates: List<RadarCandidate>,
        installedPackCountries: Set<String>,
        knownTrips: List<RoadTripDto> = emptyList()
    ): TripDiscoveryProjectionResult {
        if (trip == null) {
            return TripDiscoveryProjectionResult(emptyList(), null, null, explore.footprintBeenIds)
        }
        val tripStartMs = parseInstantMs(trip.startedAt) ?: segments.minOfOrNull { it.startEpochMillis }
        val tripEndMs = parseInstantMs(trip.endedAt)
            ?: segments.maxOfOrNull { it.endEpochMillis }
            ?: if (trip.status == "RECORDING") Long.MAX_VALUE else null
        val tripStartDate = trip.startedAt?.take(10) ?: segments.minOfOrNull { it.startLocalDate }
        val tripEndDate = trip.endedAt?.take(10) ?: segments.maxOfOrNull { it.endLocalDate }

        val mergedEpisodes = LinkedHashMap<String, TripDiscoveryEpisode>()
        episodesForTrip(trip.id).forEach { ep ->
            mergedEpisodes[ep.episodeId] = ep
        }

        val currentTripVisitIds = mergedEpisodes.values.mapNotNull { it.visitId }.toMutableSet()

        // Match live AutoVisit arrivals strictly to THIS trip (activityId or unique non-ambiguous timestamp/date window).
        for (arr in arrivals) {
            val epId = "arr-${arr.visitId}"
            if (epId in undoneEpisodeIds || arr.visitId in currentTripVisitIds) continue
            val ownedByActivity = trip.activityId.isNotBlank() && arr.activityId == trip.activityId
            val ownedByDate = !ownedByActivity &&
                arr.activityId.isBlank() &&
                tripStartDate != null &&
                tripEndDate != null &&
                arr.localDate in tripStartDate..tripEndDate &&
                (knownTrips + trip).distinctBy { it.id }.none { other ->
                    if (other.id == trip.id) false else {
                        val from = other.startedAt?.take(10)
                        val through = other.endedAt?.take(10)
                        (from == null || from <= arr.localDate) && (through == null || through >= arr.localDate)
                    }
                }
            if (ownedByActivity || ownedByDate) {
                val alreadyInOtherTrip = byTrip.any { (tid, eps) ->
                    tid != trip.id && eps.any { it.visitId == arr.visitId }
                }
                if (!alreadyInOtherTrip) {
                    val alreadyBeenBefore = priorVisit(arr, explore)
                    mergedEpisodes[epId] = TripDiscoveryEpisode(
                        episodeId = epId,
                        tripId = trip.id,
                        geoEntityId = arr.placeId,
                        visitId = arr.visitId,
                        source = "AUTO_VISIT",
                        confirmed = true,
                        pendingSync = false,
                        localDate = arr.localDate,
                        wasAlreadyBeenBeforeTrip = alreadyBeenBefore
                    )
                    if (ownedByActivity) recordEpisode(mergedEpisodes.getValue(epId))
                    currentTripVisitIds += arr.visitId
                }
            }
        }

        // Match pending suggestions whose detected timestamp falls cleanly inside this trip window.
        for (sug in suggestions) {
            val epId = "sug-${sug.id}"
            if (epId in undoneEpisodeIds || sug.placeId in suppressedPlaceIds) continue
            val inWindow = tripStartMs != null && tripEndMs != null && sug.detectedAtMs in tripStartMs..tripEndMs
            if (inWindow && epId !in mergedEpisodes) {
                mergedEpisodes[epId] = TripDiscoveryEpisode(
                    episodeId = epId,
                    tripId = trip.id,
                    geoEntityId = sug.placeId,
                    suggestionId = sug.id,
                    source = "SUGGESTION",
                    confirmed = false,
                    pendingSync = true,
                    epochMillis = sug.detectedAtMs,
                    wasAlreadyBeenBeforeTrip = sug.placeId in explore.footprintBeenIds
                )
            }
        }

        // Prior lifetime visits = footprint minus places whose ONLY visit is a new un-prior episode in this trip.
        val newFirstVisitPlaceIds = mergedEpisodes.values
            .filter { it.confirmed && !it.wasAlreadyBeenBeforeTrip && it.source != "SUGGESTION" }
            .map { it.geoEntityId }
            .toSet()
        val priorLifetimeBeenIds = explore.footprintBeenIds - newFirstVisitPlaceIds

        // Include explicit historical evidence markers cleanly when deciding repeat visits.
        val discoveries = mergedEpisodes.values
            .filterNot { it.episodeId in undoneEpisodeIds }
            .filterNot { it.source == "SUGGESTION" && it.geoEntityId in suppressedPlaceIds }
            .mapNotNull { ep ->
                val place = allPlacesById[ep.geoEntityId]
                val name = place?.name ?: return@mapNotNull null
                val realScore = place.explore?.publishedScore?.score?.totalTenThousandths?.div(10_000.0)
                val lat = place.latitude
                val lon = place.longitude
                val hasCoords = lat != null && lon != null && lat.isFinite() && lon.isFinite() && (lat != 0.0 || lon != 0.0)
                val earlierEvidence = ep.localDate?.let { date ->
                        explore.evidencesByPlace[ep.geoEntityId].orEmpty().any { row ->
                            row.active && row.evidenceId != ep.visitId &&
                                row.latestKnownDate?.toString()?.let { it < date } == true
                        }
                    } == true
                val isFirst = !earlierEvidence && !ep.wasAlreadyBeenBeforeTrip && ep.geoEntityId !in priorLifetimeBeenIds
                ConfirmedDiscoveryFact(
                    geoEntityId = ep.geoEntityId,
                    name = name,
                    categoryCode = place.categoryCode ?: place.entityType,
                    countryCode = place.countryIso3 ?: "UNK",
                    score = realScore,
                    confirmed = ep.confirmed,
                    isFirstVisit = isFirst,
                    latitude = if (hasCoords) lat else 0.0,
                    longitude = if (hasCoords) lon else 0.0,
                    isAirportOnly = place.entityType == "AIRPORT",
                    episodeId = ep.episodeId,
                    tripId = ep.tripId,
                    visitId = ep.visitId,
                    suggestionId = ep.suggestionId,
                    source = ep.source,
                    epochMillis = ep.epochMillis,
                    localDate = ep.localDate,
                    pendingSync = ep.pendingSync,
                    hasCoordinates = hasCoords
                )
            }
            .sortedWith(compareByDescending<ConfirmedDiscoveryFact> { it.confirmed }.thenByDescending { it.epochMillis ?: 0L })

        val bestDiscovery = discoveries
            .filter { it.confirmed && !it.isAirportOnly && !it.isTransitOnly && it.score?.isFinite() == true }
            .maxWithOrNull(compareBy<ConfirmedDiscoveryFact> { it.score ?: -1.0 }.thenBy { it.geoEntityId })

        // Honest regional Coverage scoped strictly to active trip countries / installed pack countries.
        // Never use the entire world catalogue as local coverage, and NEVER hardcode denominatorReliable = true.
        val regionCountries = buildSet {
            discoveries.map { it.countryCode }.filter { it.isNotBlank() && it != "UNK" }.forEach(::add)
            if (isEmpty()) addAll(installedPackCountries)
        }
        val regionalCandidates = if (regionCountries.isNotEmpty()) {
            allCandidates.filter { c ->
                val iso = allPlacesById[c.geoEntityId]?.countryIso3
                iso != null && iso in regionCountries
            }
        } else {
            emptyList()
        }
        val coverageReport = if (regionalCandidates.isNotEmpty()) {
            recapEngine.buildCoverage(
                regionLabel = regionCountries.sorted().joinToString(" · "),
                qualifiedCandidates = regionalCandidates,
                denominatorReliable = false, // Partial client cache is NOT a verified complete regional denominator.
                sourceLabel = "Tripventory local catalogue",
                datasetVersion = explore.catalogueEdition ?: "local-cache",
                criteriaLabel = "Regional subset (${regionCountries.sorted().joinToString(", ")}) · denominator unverified"
            )
        } else {
            null
        }

        return TripDiscoveryProjectionResult(
            discoveries = discoveries,
            bestDiscovery = bestDiscovery,
            coverageReport = coverageReport,
            priorLifetimeBeenIds = priorLifetimeBeenIds
        )
    }

    private fun loadFromStorage() {
        val raw = storage?.getStringOrNull(storageKey) ?: return
        val env = runCatching { json.decodeFromString<StoredTripEpisodesEnvelope>(raw) }.getOrNull() ?: return
        byTrip = env.byTripId.mapValues { (_, list) -> list.toMutableList() }.toMutableMap()
        undoneEpisodeIds = env.undoneEpisodeIds.toMutableSet()
        pendingUndoRetryIds = env.pendingUndoRetryIds.toMutableSet()
    }

    private fun persist() {
        storage?.putString(
            storageKey,
            json.encodeToString(
                StoredTripEpisodesEnvelope(
                    byTripId = byTrip.mapValues { (_, v) -> v.toList() },
                    undoneEpisodeIds = undoneEpisodeIds.toSet(),
                    pendingUndoRetryIds = pendingUndoRetryIds.toSet()
                )
            )
        )
    }
}

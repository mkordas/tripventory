package io.tripventory.shared.offline

import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.explore.EvidenceChronology
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.FulfilmentStatus
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/**
 * Result of projecting server [ExploreStateDto] plus causal outbox mutations at read time (`RV-01`).
 *
 * Conflicted streams are held back and exposed in [conflicts] so they are never optimistically
 * projected or silently resolved.
 */
data class ExploreOverlayResult(
    val state: ExploreState,
    val serverRevision: String? = null,
    val catalogueEdition: String? = null,
    val intentRevisionsByPlace: Map<String, String> = emptyMap(),
    val appliedPending: Int = 0,
    val heldBack: Int = 0,
    val conflicts: List<PendingMutation> = emptyList(),
    val uncertainPlaces: Set<String> = emptySet(),
    val editionMismatch: Boolean = false,
)

/**
 * Pure client-side read-time overlay merging an account's cached [ExploreStateDto] with pending
 * outbox mutations (`VISIT_CREATE`, `VISIT_UPDATE`, `TRIP_HISTORICAL_UPSERT`, `ACTIVITY_SOFT_DELETE`,
 * `ACTIVITY_RESTORE`, and `WANT_MUTATE`).
 */
object OfflineExploreOverlay {
    private val json = Json { ignoreUnknownKeys = true }

    fun project(
        serverState: ExploreStateDto?,
        outbox: List<PendingMutation>,
        knownActivityToEvidence: Map<String, Set<String>> = emptyMap(),
        expectedCatalogueEdition: String? = null,
        isStale: Boolean = false,
        fullHistory: ExploreHistoryDto? = null,
    ): ExploreOverlayResult {
        val conflictedStreams = outbox.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
        val (active, held) = outbox.partition { streamOf(it) !in conflictedStreams }
        val conflicts = outbox.filter { it.state == MutationState.CONFLICT }

        val evidencesByPlace = LinkedHashMap<String, MutableList<PlaceEvidence>>()
        val seenEvidenceIdsByPlace = LinkedHashMap<String, MutableSet<String>>()
        val unrepresentedByPlace = LinkedHashMap<String, Int>()
        val wantEpisodesByPlace = LinkedHashMap<String, MutableList<WantEpisode>>()
        val seenEpisodeIdsByPlace = LinkedHashMap<String, MutableSet<String>>()
        val intentRevisions = LinkedHashMap<String, String>()
        val uncertainPlaces = LinkedHashSet<String>()
        val pendingActivityToEvidence = LinkedHashMap<String, MutableSet<String>>()
        val projectedWantRevisions = LinkedHashMap<String, String>()
        val replayedUndo = HashMap<String, LocalUndoContext>()

        // 1. Seed from authoritative server snapshot.
        for (place in serverState?.places.orEmpty()) {
            val placeId = place.geoEntityId
            intentRevisions[placeId] = place.intentRevision
            projectedWantRevisions[placeId] = place.intentRevision
            val seeded = ArrayList<PlaceEvidence>(place.evidence.size + 1)
            val seenIds = seenEvidenceIdsByPlace.getOrPut(placeId) { HashSet() }
            for (ev in place.evidence) {
                if (seenIds.add(ev.evidenceId)) seeded.add(ev.toPlaceEvidence())
            }
            val fulfilledBy = place.fulfilledBy
            if (fulfilledBy != null && seenIds.add(fulfilledBy.evidenceId)) {
                seeded.add(fulfilledBy.toPlaceEvidence())
            }
            if (seeded.isNotEmpty()) {
                evidencesByPlace[placeId] = seeded
            }
            place.currentIntent?.let { dto ->
                val seenEpisodes = seenEpisodeIdsByPlace.getOrPut(placeId) { HashSet() }
                if (seenEpisodes.add(dto.episodeId)) {
                    wantEpisodesByPlace.getOrPut(placeId) { mutableListOf() }.add(dto.toWantEpisode())
                }
            }
        }

        // 1b. Merge revision-bound full history so repeat visits (3+) and closed Want episodes survive projection.
        if (fullHistory != null && serverState != null &&
            fullHistory.revision == serverState.revision &&
            fullHistory.catalogueEdition == serverState.catalogueEdition
        ) {
            for (entry in fullHistory.entries) {
                entry.evidence?.let { ev ->
                    val placeId = ev.geoEntityId
                    val seenIds = seenEvidenceIdsByPlace.getOrPut(placeId) { HashSet() }
                    if (seenIds.add(ev.evidenceId)) {
                        evidencesByPlace.getOrPut(placeId) { mutableListOf() }.add(ev.toPlaceEvidence())
                    }
                }
                entry.fulfilledBy?.let { ev ->
                    val placeId = ev.geoEntityId
                    val seenIds = seenEvidenceIdsByPlace.getOrPut(placeId) { HashSet() }
                    if (seenIds.add(ev.evidenceId)) {
                        evidencesByPlace.getOrPut(placeId) { mutableListOf() }.add(ev.toPlaceEvidence())
                    }
                }
                entry.intent?.let { dto ->
                    val placeId = dto.geoEntityId
                    val seenEpisodes = seenEpisodeIdsByPlace.getOrPut(placeId) { HashSet() }
                    if (seenEpisodes.add(dto.episodeId)) {
                        wantEpisodesByPlace.getOrPut(placeId) { mutableListOf() }.add(dto.toWantEpisode())
                    }
                }
            }
        }

        for (place in serverState?.places.orEmpty()) {
            val placeId = place.geoEntityId
            val seededSize = evidencesByPlace[placeId]?.size ?: 0
            val unrepresented = (place.evidenceCount - seededSize).coerceAtLeast(0)
            if (unrepresented > 0) {
                unrepresentedByPlace[placeId] = unrepresented
            }
        }

        // 2. Replay non-conflicted pending mutations in causal order.
        for (mutation in active) {
            val payload = runCatching { json.parseToJsonElement(mutation.payloadJson).jsonObject }.getOrNull() ?: continue
            when (mutation.mutationType) {
                "VISIT_CREATE" -> applyVisitCreate(mutation, payload, evidencesByPlace, pendingActivityToEvidence)
                "VISIT_UPDATE" -> applyVisitUpdate(payload, evidencesByPlace, uncertainPlaces)
                "TRIP_HISTORICAL_UPSERT" -> applyTripUpsert(
                    mutation, payload, evidencesByPlace, knownActivityToEvidence, pendingActivityToEvidence, uncertainPlaces
                )
                "ACTIVITY_SOFT_DELETE" -> applySoftDelete(
                    payload, evidencesByPlace, unrepresentedByPlace, knownActivityToEvidence, pendingActivityToEvidence, uncertainPlaces
                )
                "ACTIVITY_RESTORE" -> applyRestore(
                    payload, evidencesByPlace, knownActivityToEvidence, pendingActivityToEvidence, uncertainPlaces
                )
                "WANT_MUTATE" -> applyWantMutate(
                    mutation, payload, evidencesByPlace, wantEpisodesByPlace,
                    projectedWantRevisions, replayedUndo, uncertainPlaces,
                )
            }
        }

        // 3. Derive surviving Been set without dropping unrepresented evidence.
        val footprintBeenIds = LinkedHashSet<String>()
        val touchedEvidencePlaces = LinkedHashSet<String>().apply {
            addAll(evidencesByPlace.keys)
            addAll(unrepresentedByPlace.keys)
        }
        for (placeId in touchedEvidencePlaces) {
            val activeCount = evidencesByPlace[placeId].orEmpty().count { it.active }
            val unrepresented = unrepresentedByPlace[placeId] ?: 0
            if (activeCount > 0) {
                footprintBeenIds.add(placeId)
            } else if (unrepresented > 0) {
                // Known representative rows were deleted, but server reported additional surviving evidence.
                footprintBeenIds.add(placeId)
                uncertainPlaces.add(placeId)
            }
        }

        val editionMismatch = expectedCatalogueEdition != null &&
            serverState != null &&
            serverState.catalogueEdition != expectedCatalogueEdition
        val effectivePartial = uncertainPlaces.isNotEmpty()
        val effectiveStale = isStale || editionMismatch || serverState == null
        val revisionToken = serverState?.revision?.hashCode()?.toLong() ?: 0L

        val exploreState = ExploreState(
            footprintBeenIds = footprintBeenIds,
            evidencesByPlace = evidencesByPlace.mapValues { (_, list) -> list.toList() },
            wantEpisodesByPlace = wantEpisodesByPlace.mapValues { (_, list) -> list.toList() },
            catalogueEdition = serverState?.catalogueEdition,
            revision = revisionToken,
            isPartial = effectivePartial,
            isStale = effectiveStale,
        )

        return ExploreOverlayResult(
            state = exploreState,
            serverRevision = serverState?.revision,
            catalogueEdition = serverState?.catalogueEdition,
            intentRevisionsByPlace = intentRevisions,
            appliedPending = active.size,
            heldBack = held.size,
            conflicts = conflicts,
            uncertainPlaces = uncertainPlaces,
            editionMismatch = editionMismatch,
        )
    }

    private fun applyVisitCreate(
        mutation: PendingMutation,
        payload: JsonObject,
        evidencesByPlace: MutableMap<String, MutableList<PlaceEvidence>>,
        pendingActivityToEvidence: MutableMap<String, MutableSet<String>>,
    ) {
        val visit = payload["visit"]?.jsonObject ?: return
        val placeId = visit.str("geoEntityId") ?: return
        val precision = parsePrecision(visit.str("precision"))
        val start = parseDate(visit.str("startsOn"))
        val end = parseDate(visit.str("endsOn")) ?: start
        val evidence = PlaceEvidence(
            evidenceId = mutation.clientMutationId,
            placeId = placeId,
            precision = precision,
            startDate = if (precision == EvidencePrecision.UNKNOWN) null else start,
            endDate = if (precision == EvidencePrecision.UNKNOWN) null else end,
            active = true,
        )
        evidencesByPlace.getOrPut(placeId) { mutableListOf() }.add(evidence)
        pendingActivityToEvidence.getOrPut(mutation.clientMutationId) { linkedSetOf() }.add(mutation.clientMutationId)
    }

    private fun applyVisitUpdate(
        payload: JsonObject,
        evidencesByPlace: MutableMap<String, MutableList<PlaceEvidence>>,
        uncertainPlaces: MutableSet<String>,
    ) {
        val raw = payload["visitUpdate"] ?: return
        val update = runCatching { json.decodeFromJsonElement(VisitUpdatePayload.serializer(), raw) }.getOrNull() ?: return
        val precision = parsePrecision(update.precision)
        val start = if (precision == EvidencePrecision.UNKNOWN) null else parseDate(update.startsOn)
        val end = if (precision == EvidencePrecision.UNKNOWN) null else (parseDate(update.endsOn) ?: start)

        var matched = false
        for (list in evidencesByPlace.values) {
            for (index in list.indices) {
                if (list[index].evidenceId == update.visitId) {
                    list[index] = list[index].copy(precision = precision, startDate = start, endDate = end)
                    matched = true
                }
            }
        }
        if (!matched) {
            uncertainPlaces.add(update.geoEntityId)
        }
    }

    private fun applyTripUpsert(
        mutation: PendingMutation,
        payload: JsonObject,
        evidencesByPlace: MutableMap<String, MutableList<PlaceEvidence>>,
        knownActivityToEvidence: Map<String, Set<String>>,
        pendingActivityToEvidence: MutableMap<String, MutableSet<String>>,
        uncertainPlaces: MutableSet<String>,
    ) {
        val raw = payload["tripHistoricalUpsert"] ?: return
        val trip = runCatching { json.decodeFromJsonElement(TripHistoricalUpsertPayload.serializer(), raw) }.getOrNull() ?: return
        val tripKey = trip.tripId ?: mutation.clientMutationId
        val stopPrefix = "$tripKey:"

        // Remove prior pending stops for this trip before re-adding its latest stop list.
        for (list in evidencesByPlace.values) {
            list.removeAll { it.evidenceId.startsWith(stopPrefix) }
        }
        if (trip.tripId != null) {
            val knownStops = knownActivityToEvidence[trip.tripId].orEmpty()
            if (knownStops.isNotEmpty()) {
                for (list in evidencesByPlace.values) {
                    for (index in list.indices) {
                        if (list[index].evidenceId in knownStops) {
                            list[index] = list[index].copy(active = false)
                        }
                    }
                }
            } else if (trip.cityStops.isEmpty()) {
                // Replacing an existing server trip without knowing its prior stops requires a refresh.
                uncertainPlaces.addAll(evidencesByPlace.keys)
            }
        }

        val createdIds = pendingActivityToEvidence.getOrPut(tripKey) { linkedSetOf() }
        createdIds.clear()
        trip.cityStops.filterNot { it.transit }.forEachIndexed { index, stop ->
            val target = stop.visitTargetId?.takeUnless { it == stop.geoEntityId }
            // The pending outbox is not proof of a server-reviewed OD-64 mapping. Do not ink either
            // identity until the server confirms the exact route/visit target; keep both uncertain.
            if (target != null) {
                uncertainPlaces.add(stop.geoEntityId)
                uncertainPlaces.add(target)
                return@forEachIndexed
            }
            val arrival = parseDate(stop.arrivalOn)
            val departure = parseDate(stop.departureOn)
            // Never inherit trip dates when a stop has no recorded arrival or departure day (EXPLORE_STATE.md).
            val (precision, start, end) = when {
                arrival == null && departure == null -> Triple(EvidencePrecision.UNKNOWN, null, null)
                arrival == null || departure == null || arrival == departure -> {
                    val day = arrival ?: departure
                    Triple(EvidencePrecision.EXACT_DAY, day, day)
                }
                arrival <= departure -> Triple(EvidencePrecision.DATE_RANGE, arrival, departure)
                else -> Triple(EvidencePrecision.UNKNOWN, null, null)
            }
            val evidenceId = "$stopPrefix$index"
            evidencesByPlace.getOrPut(stop.geoEntityId) { mutableListOf() }.add(
                PlaceEvidence(
                    evidenceId = evidenceId,
                    placeId = stop.geoEntityId,
                    precision = precision,
                    startDate = start,
                    endDate = end,
                    active = true,
                )
            )
            createdIds.add(evidenceId)
        }
    }

    private fun applySoftDelete(
        payload: JsonObject,
        evidencesByPlace: MutableMap<String, MutableList<PlaceEvidence>>,
        unrepresentedByPlace: MutableMap<String, Int>,
        knownActivityToEvidence: Map<String, Set<String>>,
        pendingActivityToEvidence: Map<String, Set<String>>,
        uncertainPlaces: MutableSet<String>,
    ) {
        val raw = payload["activitySoftDelete"] ?: return
        val delete = runCatching { json.decodeFromJsonElement(ActivitySoftDeletePayload.serializer(), raw) }.getOrNull() ?: return
        val targetIds = buildSet {
            add(delete.activityId)
            delete.evidenceId?.let(::add)
            knownActivityToEvidence[delete.activityId]?.let(::addAll)
            pendingActivityToEvidence[delete.activityId]?.let(::addAll)
        }
        var matched = false
        for (list in evidencesByPlace.values) {
            for (index in list.indices) {
                if (list[index].evidenceId in targetIds && list[index].active) {
                    list[index] = list[index].copy(active = false)
                    matched = true
                }
            }
        }
        if (!matched && delete.geoEntityId != null) {
            val placeId = delete.geoEntityId
            val unrepresented = unrepresentedByPlace[placeId] ?: 0
            if (unrepresented > 0) {
                unrepresentedByPlace[placeId] = unrepresented - 1
            }
            uncertainPlaces.add(placeId)
        }
    }

    private fun applyRestore(
        payload: JsonObject,
        evidencesByPlace: MutableMap<String, MutableList<PlaceEvidence>>,
        knownActivityToEvidence: Map<String, Set<String>>,
        pendingActivityToEvidence: Map<String, Set<String>>,
        uncertainPlaces: MutableSet<String>,
    ) {
        val raw = payload["activityRestore"] ?: return
        val restore = runCatching { json.decodeFromJsonElement(ActivityRestorePayload.serializer(), raw) }.getOrNull() ?: return
        val targetIds = buildSet {
            add(restore.activityId)
            restore.evidenceId?.let(::add)
            knownActivityToEvidence[restore.activityId]?.let(::addAll)
            pendingActivityToEvidence[restore.activityId]?.let(::addAll)
        }
        var matched = false
        for (list in evidencesByPlace.values) {
            for (index in list.indices) {
                if (list[index].evidenceId in targetIds && !list[index].active) {
                    list[index] = list[index].copy(active = true)
                    matched = true
                }
            }
        }
        if (!matched && restore.geoEntityId != null) {
            uncertainPlaces.add(restore.geoEntityId)
        }
    }

    private data class LocalUndoContext(val createdEpisodeId: String?, val previous: WantEpisode?)

    private fun applyWantMutate(
        mutation: PendingMutation,
        payload: JsonObject,
        evidencesByPlace: Map<String, List<PlaceEvidence>>,
        wantEpisodesByPlace: MutableMap<String, MutableList<WantEpisode>>,
        projectedRevisions: MutableMap<String, String>,
        replayedUndo: MutableMap<String, LocalUndoContext>,
        uncertainPlaces: MutableSet<String>,
    ) {
        val raw = payload["wantMutation"] ?: return
        val command = runCatching { json.decodeFromJsonElement(WantMutationPayload.serializer(), raw) }.getOrNull() ?: return
        val placeId = command.geoEntityId
        // A stale base or missing causal predecessor must not overwrite newer authoritative intent.
        if (command.expectedIntentRevision != (projectedRevisions[placeId] ?: "0") ||
            command.dependsOnMutationId?.let { command.expectedIntentRevision != "pending:$it" } == true
        ) {
            uncertainPlaces.add(placeId)
            return
        }
        projectedRevisions[placeId] = "pending:${mutation.clientMutationId}"
        val episodes = wantEpisodesByPlace.getOrPut(placeId) { mutableListOf() }
        val currentIdx = episodes.indexOfLast { it.isOpen }
        val current = if (currentIdx >= 0) episodes[currentIdx] else null
        val activeEvidences = evidencesByPlace[placeId].orEmpty().filter { it.active }
        val occurredMs = command.clientOccurredAt?.let(::parseInstantMillis) ?: mutation.createdAtEpochMillis
        val occurredDate = epochMillisToUtcDate(occurredMs)

        when (command.action) {
            WantAction.SET -> {
                if (current != null && ExploreState.evaluateFulfilment(current, activeEvidences) !is FulfilmentStatus.Fulfilled) {
                    return
                }
                if (current != null) {
                    val closeDate = if (occurredDate >= current.wantedOn) occurredDate else current.wantedOn
                    val closeMs = maxOf(current.wantedAtEpochMs ?: occurredMs, occurredMs)
                    episodes[currentIdx] = current.copy(closedOn = closeDate, closedAtEpochMs = closeMs)
                }
                val createdId = "pending:${mutation.clientMutationId}"
                replayedUndo[mutation.clientMutationId] = LocalUndoContext(createdId, current)
                // Offline client clock is always uncertain until the server records canonical order/time.
                episodes.add(
                    WantEpisode(
                        episodeId = createdId,
                        placeId = placeId,
                        wantedOn = occurredDate,
                        wantedAtEpochMs = occurredMs,
                        wantedAtUncertain = true,
                        version = (current?.version ?: 0L) + 1L,
                    )
                )
            }
            WantAction.CLEAR -> {
                if (current != null) {
                    replayedUndo[mutation.clientMutationId] = LocalUndoContext(null, current)
                    val closeDate = if (occurredDate >= current.wantedOn) occurredDate else current.wantedOn
                    val closeMs = maxOf(current.wantedAtEpochMs ?: occurredMs, occurredMs)
                    episodes[currentIdx] = current.copy(closedOn = closeDate, closedAtEpochMs = closeMs)
                }
            }
            WantAction.LINK -> {
                val evidenceId = command.evidenceId ?: return
                if (current == null) return
                val target = activeEvidences.firstOrNull { it.evidenceId == evidenceId } ?: return
                if (ExploreState.evaluateChronology(target, current) == EvidenceChronology.DOES_NOT_FULFIL) return
                episodes[currentIdx] = current.copy(explicitFulfilmentEvidenceId = evidenceId)
            }
            WantAction.UNLINK -> {
                if (current != null) {
                    episodes[currentIdx] = current.copy(explicitFulfilmentEvidenceId = null)
                }
            }
            WantAction.UNDO -> {
                // Pending originals are reversible from this replay, never from a stale UI snapshot.
                // Synced originals use the server's canonical episode IDs and predecessor chronology.
                val context = if (command.dependsOnMutationId != null && command.dependsOnMutationId == command.episodeId) {
                    replayedUndo[command.dependsOnMutationId]
                } else if (command.dependsOnMutationId == null) {
                    command.undoContext?.let { LocalUndoContext(it.createdEpisodeId, it.previous?.toWantEpisode()) }
                } else null
                if (context == null) {
                    uncertainPlaces.add(placeId)
                    return
                }
                val previous = context.previous
                if (current?.episodeId != context.createdEpisodeId ||
                    previous?.let { it.placeId != placeId || !it.isOpen || it.episodeId == context.createdEpisodeId } == true
                ) {
                    uncertainPlaces.add(placeId)
                    return
                }
                if (currentIdx >= 0) episodes.removeAt(currentIdx)
                if (previous != null) {
                    episodes.removeAll { it.episodeId == previous.episodeId }
                    episodes.add(previous)
                }
            }
            WantAction.DELETE_HISTORY -> {
                val episodeId = command.episodeId ?: return
                if (current != null && current.episodeId == episodeId) return
                episodes.removeAll { it.episodeId == episodeId }
            }
        }
    }

    private fun ExploreEvidenceDto.toPlaceEvidence(): PlaceEvidence {
        val parsedPrecision = parsePrecision(datePrecision)
        val start = if (parsedPrecision == EvidencePrecision.UNKNOWN) null else parseDate(startsOn)
        val end = if (parsedPrecision == EvidencePrecision.UNKNOWN) null else (parseDate(endsOn) ?: start)
        return PlaceEvidence(
            evidenceId = evidenceId,
            placeId = geoEntityId,
            precision = parsedPrecision,
            startDate = start,
            endDate = end,
            active = true,
        )
    }

    private fun WantEpisodeDto.toWantEpisode(): WantEpisode {
        val startMs = parseInstantMillis(wantedAt)
        val startDate = startMs?.let(::epochMillisToUtcDate) ?: parseDate(wantedAt.take(10)) ?: LocalDate(1970, 1, 1)
        val endMs = closedAt?.let(::parseInstantMillis)
        val endDate = endMs?.let(::epochMillisToUtcDate) ?: closedAt?.let { parseDate(it.take(10)) }
        return WantEpisode(
            episodeId = episodeId,
            placeId = geoEntityId,
            wantedOn = startDate,
            wantedAtEpochMs = startMs,
            wantedAtUncertain = wantedTimeUncertain,
            closedOn = if (endDate != null && endDate < startDate) startDate else endDate,
            closedAtEpochMs = if (endMs != null && startMs != null && endMs < startMs) startMs else endMs,
            explicitFulfilmentEvidenceId = linkedEvidenceId,
            version = rowVersion,
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

    private fun parsePrecision(raw: String?): EvidencePrecision = when (raw?.uppercase()) {
        "EXACT_INSTANT" -> EvidencePrecision.EXACT_INSTANT
        "EXACT_DAY" -> EvidencePrecision.EXACT_DAY
        "DATE_RANGE" -> EvidencePrecision.DATE_RANGE
        "MONTH" -> EvidencePrecision.MONTH
        "YEAR" -> EvidencePrecision.YEAR
        else -> EvidencePrecision.UNKNOWN
    }

    private fun parseDate(raw: String?): LocalDate? = raw?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun parseInstantMillis(raw: String): Long? =
        runCatching { Instant.parse(raw).toEpochMilliseconds() }.getOrNull()

    private fun epochMillisToUtcDate(epochMillis: Long): LocalDate =
        Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.UTC).date
}

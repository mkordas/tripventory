package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.WantEpisode
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import io.tripventory.shared.offline.ExploreOverlayResult
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineExploreOverlay
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.SyncSummary
import io.tripventory.shared.offline.WantMutationEnvelope
import io.tripventory.shared.offline.WantMutationPayload
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

/** Freshness / staleness indicator surfaced to Explore UI so stale or partial state is always labelled. */
enum class ExploreFreshness {
    FRESH,
    STALE_OFFLINE,
    STALE_EDITION_MISMATCH,
    STALE_QUOTA_EXCEEDED,
    PARTIAL_UNCERTAIN,
}

/** Account-scoped snapshot combining cached server Explore state and pending causal outbox mutations. */
data class ExploreStoreSnapshot(
    val accountNamespace: String,
    val state: ExploreState = ExploreState.EMPTY,
    val serverRevision: String? = null,
    val catalogueEdition: String? = null,
    val intentRevisionsByPlace: Map<String, String> = emptyMap(),
    val freshness: ExploreFreshness = ExploreFreshness.STALE_OFFLINE,
    val appliedPendingCount: Int = 0,
    val heldBackCount: Int = 0,
    val conflicts: List<PendingMutation> = emptyList(),
    val uncertainPlaces: Set<String> = emptySet(),
    val quotaExceeded: Boolean = false,
    val editionMismatch: Boolean = false,
    val lastError: String? = null,
) {
    val isStale: Boolean get() = freshness != ExploreFreshness.FRESH
}

/**
 * Account-scoped client store for private Explore state and offline Want operations (`TV-807`).
 *
 * - Keeps private state strictly isolated per [accountNamespace] in [OfflineReadCache] and [OfflineOutbox].
 * - Overlays pending causal mutations via [OfflineExploreOverlay] at read time without mutating server records.
 * - Enforces atomic edition/revision refresh with strong ETag revalidation and explicit stale labels.
 * - Handles storage quota failures non-fatally and exposes explicit conflict recovery (discard or retry at latest revision).
 */
class ExploreStateStore(
    val accountNamespace: String,
    private val api: TravelDataApi,
    private val readCache: OfflineReadCache,
    private val outbox: OfflineOutbox,
    private val syncEngine: OfflineSyncEngine? = null,
    private val clockEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val onCatalogueRefreshRequired: (suspend () -> String?)? = null,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private var cachedServerState: ExploreStateDto? = null
    private var expectedEdition: String? = null
    private var offlineStale: Boolean = true
    private var quotaExceeded: Boolean = false
    private var lastError: String? = null

    private val _snapshot = MutableStateFlow(ExploreStoreSnapshot(accountNamespace = accountNamespace))
    val snapshot: StateFlow<ExploreStoreSnapshot> = _snapshot.asStateFlow()

    /** Loads the account's cached Explore state and projects any pending outbox mutations. */
    suspend fun loadCached(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        cachedServerState = readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer())
        emitProjectedLocked()
    }

    /**
     * Atomically refreshes server Explore state using `If-None-Match`.
     *
     * On catalogue edition mismatch, invokes [onCatalogueRefreshRequired] if provided and otherwise labels
     * the state [ExploreFreshness.STALE_EDITION_MISMATCH]. On storage quota failure, keeps the refreshed
     * state in memory and labels [ExploreFreshness.STALE_QUOTA_EXCEEDED].
     */
    suspend fun refresh(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        if (cachedServerState == null) {
            cachedServerState = readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer())
        }
        return@withLock try {
            when (val fetch = api.exploreState(knownRevision = cachedServerState?.revision)) {
                ExploreStateFetch.NotModified -> {
                    offlineStale = false
                    lastError = null
                }
                is ExploreStateFetch.Updated -> {
                    val updated = fetch.state
                    val refreshCatalogue = onCatalogueRefreshRequired
                    if (expectedEdition != null && updated.catalogueEdition != expectedEdition && refreshCatalogue != null) {
                        val refreshedEdition = runCatching { refreshCatalogue() }.getOrNull()
                        if (refreshedEdition != null) expectedEdition = refreshedEdition
                    }
                    cachedServerState = updated
                    offlineStale = false
                    lastError = null
                    val saveResult = readCache.save(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(), updated)
                    quotaExceeded = saveResult is LocalWriteResult.QuotaExceeded || saveResult is LocalWriteResult.Failed
                }
            }
            emitProjectedLocked()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            offlineStale = true
            lastError = error.message ?: "Explore state could not be refreshed"
            emitProjectedLocked()
        }
    }

    /**
     * Queues a revisioned Want mutation (`SET`, `CLEAR`, `LINK`, `UNLINK`, `DELETE_HISTORY`) in the causal
     * `ENTITY:<geoEntityId>` outbox stream and updates [snapshot] immediately.
     *
     * Always records `clientOccurredAt` so both client and server treat offline timing as uncertain.
     */
    suspend fun enqueueWant(
        geoEntityId: String,
        action: WantAction,
        episodeId: String? = null,
        evidenceId: String? = null,
        operationId: String = outbox.newClientMutationId(),
        undoPrevious: WantEpisode? = null,
    ): PendingMutation = mutex.withLock {
        if (cachedServerState == null) {
            cachedServerState = readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer())
        }
        val nowMs = clockEpochMillis()
        val pending = outbox.pending()
        require(pending.none { it.state == MutationState.CONFLICT && streamOf(it) == MutationStream.entity(geoEntityId) }) {
            "Resolve the pending conflict before changing this Want."
        }
        val existingPendingForPlace = pending.lastOrNull { item ->
            if (item.mutationType != "WANT_MUTATE" || item.state != MutationState.PENDING) return@lastOrNull false
            val env = runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson) }.getOrNull()
            env?.wantMutation?.geoEntityId == geoEntityId
        }
        if (action == WantAction.UNDO) {
            require(existingPendingForPlace == null || existingPendingForPlace.clientMutationId == episodeId) {
                "A later Want operation is pending."
            }
        }
        val serverIntentRevision = cachedServerState?.places
            ?.firstOrNull { it.geoEntityId == geoEntityId }
            ?.intentRevision
            ?: "0"
        val receipt = if (action == WantAction.UNDO && existingPendingForPlace == null) {
            val acknowledged = requireNotNull(outbox.appliedWantReceipts()[checkNotNull(episodeId)]) {
                "The original Want operation has not been applied."
            }
            require(acknowledged.undoContext != null) { "The original Want operation is no longer reversible." }
            require(offlineStale || serverIntentRevision == acknowledged.intentRevision) {
                "A later Want operation has changed this place."
            }
            acknowledged
        } else null
        val (expectedRev, dependsOn) = if (existingPendingForPlace != null) {
            "pending:${existingPendingForPlace.clientMutationId}" to existingPendingForPlace.clientMutationId
        } else {
            (receipt?.intentRevision ?: serverIntentRevision) to null
        }
        val envelope = WantMutationEnvelope(
            WantMutationPayload(
                geoEntityId = geoEntityId,
                expectedIntentRevision = expectedRev,
                action = action,
                episodeId = episodeId,
                evidenceId = evidenceId,
                clientOccurredAt = Instant.fromEpochMilliseconds(nowMs).toString(),
                dependsOnMutationId = dependsOn,
                undoPrevious = undoPrevious.takeIf { receipt == null },
                undoContext = receipt?.undoContext,
            )
        )
        val payloadJson = json.encodeToString(WantMutationEnvelope.serializer(), envelope)
        val queued = outbox.enqueue(
            mutationType = "WANT_MUTATE",
            payloadJson = payloadJson,
            createdAtEpochMillis = nowMs,
            clientMutationId = operationId,
        )
        emitProjectedLocked()
        queued
    }

    /** Only the latest pending or acknowledged original operation can be reversed. */
    internal suspend fun eligibleUndoOperations(operations: Map<String, String>): Set<String> = mutex.withLock {
        val pending = outbox.pending().filter { it.mutationType == "WANT_MUTATE" }
        val latestByPlace = pending.mapNotNull { item ->
            runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation.geoEntityId }
                .getOrNull()?.let { it to item }
        }.toMap()
        val receipts = outbox.appliedWantReceipts()
        operations.filter { (operationId, placeId) ->
            val latest = latestByPlace[placeId]
            if (latest != null) latest.clientMutationId == operationId && latest.state == MutationState.PENDING
            else receipts[operationId]?.let { receipt ->
                receipt.undoContext != null && (offlineStale ||
                    receipt.intentRevision == (_snapshot.value.intentRevisionsByPlace[placeId] ?: "0"))
            } == true
        }.keys
    }

    /** Read one place's revision-bound private history, not the global history feed. */
    suspend fun closedHistory(placeId: String, revision: String): List<WantEpisodeDto> {
        val result = mutableListOf<WantEpisodeDto>()
        var offset = 0
        do {
            val page = api.explorePlaceHistory(placeId, revision, offset, 100)
            check(page.revision == revision)
            result += page.entries.mapNotNull { it.intent }.filter { it.geoEntityId == placeId && it.closedAt != null }
            val next = page.nextOffset ?: break
            check(next > offset)
            offset = next
        } while (true)
        return result.sortedByDescending { it.wantedAt }
    }

    /** Re-projects [snapshot] from cached server state and the latest outbox contents (e.g. after visit/trip edits). */
    suspend fun recompute(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        emitProjectedLocked()
    }

    /** Drains pending outbox mutations via [syncEngine] and then refreshes authoritative Explore state atomically. */
    suspend fun syncAndRefresh(expectedCatalogueEdition: String? = expectedEdition): SyncSummary {
        val summary = syncEngine?.syncOnce() ?: SyncSummary(0, 0, outbox.pending().size)
        refresh(expectedCatalogueEdition)
        return summary
    }

    /** Explicit conflict recovery: discards a conflicted mutation and recomputes state. */
    suspend fun discardConflict(clientMutationId: String): ExploreStoreSnapshot = mutex.withLock {
        outbox.discard(clientMutationId)
        emitProjectedLocked()
    }

    /**
     * Explicit conflict recovery for a conflicted `WANT_MUTATE`: refreshes authoritative server state,
     * updates the mutation's `expectedIntentRevision` to the server's latest revision, and moves it back
     * to `PENDING` so the next sync retries it with user intent preserved.
     */
    suspend fun retryConflictWithLatestRevision(
        clientMutationId: String,
        expectedCatalogueEdition: String? = expectedEdition,
    ): ExploreStoreSnapshot {
        refresh(expectedCatalogueEdition)
        return mutex.withLock {
            val target = outbox.pending().firstOrNull {
                it.clientMutationId == clientMutationId && it.state == MutationState.CONFLICT && it.mutationType == "WANT_MUTATE"
            } ?: throw IllegalArgumentException("Conflicted Want mutation was not found")
            val env = json.decodeFromString(WantMutationEnvelope.serializer(), target.payloadJson)
            require(env.wantMutation.action != WantAction.UNDO) { "Undo cannot be rebased over a newer change." }
            val latestRev = cachedServerState?.places
                ?.firstOrNull { it.geoEntityId == env.wantMutation.geoEntityId }
                ?.intentRevision
                ?: "0"
            val refreshedPayload = json.encodeToString(
                WantMutationEnvelope.serializer(),
                WantMutationEnvelope(
                    env.wantMutation.copy(
                        expectedIntentRevision = latestRev,
                        dependsOnMutationId = null,
                    )
                )
            )
            outbox.resolveConflict(clientMutationId, refreshedPayload, newBaseVersion = null)
            emitProjectedLocked()
        }
    }

    /** Clears all private Explore state from memory and the account's local cache (e.g. on sign-out). */
    suspend fun clearPrivateState() = mutex.withLock {
        readCache.remove(OfflineReadCache.KEY_EXPLORE_STATE)
        cachedServerState = null
        offlineStale = true
        quotaExceeded = false
        lastError = null
        _snapshot.value = ExploreStoreSnapshot(accountNamespace = accountNamespace)
    }

    private suspend fun emitProjectedLocked(): ExploreStoreSnapshot {
        val pending = outbox.pending()
        val activityIndex = buildActivityEvidenceIndex()
        val overlay = OfflineExploreOverlay.project(
            serverState = cachedServerState,
            outbox = pending,
            knownActivityToEvidence = activityIndex,
            expectedCatalogueEdition = expectedEdition,
            isStale = offlineStale || quotaExceeded,
        )
        val freshness = resolveFreshness(overlay)
        val next = ExploreStoreSnapshot(
            accountNamespace = accountNamespace,
            state = overlay.state,
            serverRevision = overlay.serverRevision,
            catalogueEdition = overlay.catalogueEdition,
            intentRevisionsByPlace = overlay.intentRevisionsByPlace,
            freshness = freshness,
            appliedPendingCount = overlay.appliedPending,
            heldBackCount = overlay.heldBack,
            conflicts = overlay.conflicts,
            uncertainPlaces = overlay.uncertainPlaces,
            quotaExceeded = quotaExceeded,
            editionMismatch = overlay.editionMismatch,
            lastError = lastError,
        )
        _snapshot.value = next
        return next
    }

    private fun resolveFreshness(overlay: ExploreOverlayResult): ExploreFreshness = when {
        overlay.editionMismatch -> ExploreFreshness.STALE_EDITION_MISMATCH
        quotaExceeded -> ExploreFreshness.STALE_QUOTA_EXCEEDED
        offlineStale || cachedServerState == null -> ExploreFreshness.STALE_OFFLINE
        overlay.uncertainPlaces.isNotEmpty() -> ExploreFreshness.PARTIAL_UNCERTAIN
        else -> ExploreFreshness.FRESH
    }

    private fun buildActivityEvidenceIndex(): Map<String, Set<String>> {
        val index = LinkedHashMap<String, MutableSet<String>>()
        val timeline = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
        if (timeline != null) {
            for (entry in timeline) {
                index.getOrPut(entry.activityId) { linkedSetOf() }.add(entry.id)
            }
            return index
        }
        val visits = readCache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer()))
        if (visits != null) {
            for (visit in visits) {
                index.getOrPut(visit.activityId) { linkedSetOf() }.add(visit.id)
            }
        }
        return index
    }

    companion object {
        private val responseJson = Json { ignoreUnknownKeys = true }

        /**
         * Callback for `KtorOfflineMutationTransport.onMutationApplied` that advances any chained offline
         * `WANT_MUTATE` queued behind [mutation] to the server-returned `intentRevision`.
         */
        suspend fun onWantMutationApplied(outbox: OfflineOutbox, mutation: PendingMutation, responseBody: String) {
            if (mutation.mutationType != "WANT_MUTATE") return
            val result = responseJson.decodeFromString(WantMutationResultDto.serializer(), responseBody)
            require(result.intentRevision.isNotBlank())
            outbox.advanceChainedWantRevision(mutation.clientMutationId, result.intentRevision, result.undoContext)
        }
    }
}

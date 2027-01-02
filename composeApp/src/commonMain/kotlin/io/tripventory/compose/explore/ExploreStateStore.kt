package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreHistoryEntryDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import io.tripventory.shared.offline.ExploreOverlayResult
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.AcknowledgedWant
import io.tripventory.shared.offline.OfflineExploreOverlay
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.SyncSummary
import io.tripventory.shared.offline.WantMutationEnvelope
import io.tripventory.shared.offline.WantMutationPayload
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import io.tripventory.shared.experience.TravelerInterestPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

// Ktor's Wasm fetch rejection resumes with kotlin.Error rather than Exception.
// Normalize only transport failures; preserve cancellation and leave local projection failures alone.
private inline fun <T> readExploreTransport(block: () -> T): T =
    try {
        block()
    } catch (error: Error) {
        // Only the plain Error emitted by Ktor commonFetch is a recoverable read failure.
        if (error::class != Error::class || error.message != "Fail to fetch") throw error
        throw IllegalStateException(error.message, error)
    }

/** Freshness / staleness indicator surfaced to Explore UI so stale or partial state is always labelled. */
enum class ExploreFreshness {
    FRESH,
    STALE_OFFLINE,
    AUTHORIZATION_DENIED,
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
    val pendingHistoryDeletes: Set<String> = emptySet(),
    val acknowledgedClosedHistory: List<WantEpisodeDto> = emptyList(),
    /** Cached state can drive controls, but history requests require a live revision. */
    val historyRevision: String? = null,
    val historyLoaded: Boolean = false,
    val historyLoading: Boolean = false,
    val historyError: String? = null,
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
internal data class WantEdit(val placeId: String, val action: WantAction, val episodeId: String? = null, val evidenceId: String? = null)

@Serializable
data class ExperienceFitConstraints(
    val maxMinutes: Int? = null,
    val admissionBudgetMajor: Long? = null,
    val admissionCurrency: String? = null,
) {
    /** Drops out-of-range or orphaned budget fields so corrupted cache values cannot fail domain checks. */
    fun sanitized(): ExperienceFitConstraints {
        val safeMinutes = maxMinutes?.takeIf { it > 0 }
        val safeCurrency = admissionCurrency?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val safeBudget = admissionBudgetMajor
            ?.takeIf { it in 0..1_000_000_000 && safeCurrency != null }
        return ExperienceFitConstraints(
            maxMinutes = safeMinutes,
            admissionBudgetMajor = safeBudget,
            admissionCurrency = safeCurrency,
        )
    }
}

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
    private var cachedFullHistory: ExploreHistoryDto? = null
    private var activeHistoryRevision: String? = null
    private var historyLoading: Boolean = false
    private var historyError: String? = null
    private var expectedEdition: String? = null
    private var offlineStale: Boolean = true
    private var revalidatedRevision: String? = null
    private var syncingHistoryCount = 0
    private var quotaExceeded: Boolean = false
    private var lastError: String? = null

    private val _snapshot = MutableStateFlow(ExploreStoreSnapshot(accountNamespace = accountNamespace))
    val snapshot: StateFlow<ExploreStoreSnapshot> = _snapshot.asStateFlow()
    private val readKey = OfflineReadCache.KEY_EXPLORE_STATE
    private val ownerEpoch = readCache.privateReadRevocations.value.accountEpoch
    private fun ownerCurrent() = ownerEpoch == readCache.privateReadRevocations.value.accountEpoch
    private fun canDisplay() = ownerCurrent() && !readCache.privateReadDenied(readKey)

    /** Unlike a temporary outage, an authoritative refusal must not show any old projection. */
    private fun hidePrivateProjectionLocked(): ExploreStoreSnapshot {
        cachedServerState = null
        cachedFullHistory = null
        activeHistoryRevision = null
        revalidatedRevision = null
        historyLoading = false
        historyError = null
        quotaExceeded = false
        offlineStale = true
        lastError = null
        return ExploreStoreSnapshot(accountNamespace, freshness = ExploreFreshness.AUTHORIZATION_DENIED)
            .also { _snapshot.value = it }
    }

    private suspend fun denyLocked(attempt: Long): ExploreStoreSnapshot {
        if (!ownerCurrent() || !readCache.currentPrivateRead(readKey, attempt)) return emitProjectedLocked()
        // Retire UI state before any durable storage suspension. The outbox is deliberately untouched.
        val hidden = hidePrivateProjectionLocked()
        readCache.resolvePrivateRead(readKey, attempt, allowed = false, evictOnFailure = listOf(readKey))
        return hidden
    }

    /** Loads the account's cached Explore state and projects any pending outbox mutations. */
    suspend fun loadCached(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        if (!canDisplay()) return@withLock hidePrivateProjectionLocked()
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
        refreshLocked(expectedCatalogueEdition)
    }

    private suspend fun refreshLocked(expectedCatalogueEdition: String?): ExploreStoreSnapshot {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        if (!ownerCurrent()) return hidePrivateProjectionLocked()
        val recovering = readCache.privateReadDenied(readKey)
        if (recovering) hidePrivateProjectionLocked()
        else if (cachedServerState == null) {
            cachedServerState = readCache.load(readKey, ExploreStateDto.serializer())
        }
        val attempt = readCache.beginPrivateRead(readKey)
        fun current() = ownerCurrent() && readCache.currentPrivateRead(readKey, attempt)
        return try {
            val observedAcks = outbox.acknowledgedWantChanges().mapTo(hashSetOf()) { it.operationId }
            if (!current()) return emitProjectedLocked()
            val fetch = readExploreTransport { api.exploreState(knownRevision = cachedServerState?.revision) }
            currentCoroutineContext().ensureActive()
            if (!current()) return emitProjectedLocked()
            when (fetch) {
                ExploreStateFetch.NotModified -> {
                    // No fresh body cannot re-authorize an older, explicitly refused copy.
                    if (recovering || !canDisplay()) return hidePrivateProjectionLocked()
                    offlineStale = false
                    lastError = null
                }
                is ExploreStateFetch.Updated -> {
                    val updated = fetch.state
                    val refreshCatalogue = onCatalogueRefreshRequired
                    if (expectedEdition != null && updated.catalogueEdition != expectedEdition && refreshCatalogue != null) {
                        val refreshedEdition = runCatching { refreshCatalogue() }.getOrNull()
                        currentCoroutineContext().ensureActive()
                        if (!current()) return emitProjectedLocked()
                        if (refreshedEdition != null) expectedEdition = refreshedEdition
                    }
                    if (recovering && !readCache.grantExploreState(attempt, updated, ::current)) return hidePrivateProjectionLocked()
                    currentCoroutineContext().ensureActive()
                    if (!current() || !canDisplay()) return emitProjectedLocked()
                    cachedServerState = updated
                    if (cachedFullHistory?.revision != updated.revision) {
                        cachedFullHistory = null
                        historyError = null
                    }
                    offlineStale = false
                    lastError = null
                    // Typed recovery already confirmed the replacement and denial-marker removal.
                    val saveResult = if (recovering) LocalWriteResult.Stored else readCache.save(readKey, ExploreStateDto.serializer(), updated)
                    quotaExceeded = saveResult is LocalWriteResult.QuotaExceeded || saveResult is LocalWriteResult.Failed
                }
            }
            revalidatedRevision = cachedServerState?.revision
            if (observedAcks.isNotEmpty()) {
                val current = cachedServerState
                if (current != null) {
                    var persisted = !quotaExceeded && readCache.confirmsPersisted(
                        OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(), current,
                    )
                    if (!current() || !canDisplay()) return emitProjectedLocked()
                    // A previous cache write may have failed even if this GET was NotModified.
                    if (!persisted) {
                        val saved = readCache.save(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(), current)
                        persisted = saved == LocalWriteResult.Stored && readCache.confirmsPersisted(
                            OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(), current,
                        )
                    }
                    if (!current() || !canDisplay()) return emitProjectedLocked()
                    quotaExceeded = !persisted
                    if (persisted) outbox.confirmWantRefresh(observedAcks)
                }
            }
            emitProjectedLocked()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!current()) return emitProjectedLocked()
            if (isAuthoritativeDenial(error)) return denyLocked(attempt)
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
    ): PendingMutation = enqueueEdits(listOf(WantEdit(geoEntityId, action, episodeId, evidenceId)), listOf(operationId)).single()

    /** One queue write and one projection for an independent batch, or no writes on validation failure. */
    internal suspend fun enqueueWantBatch(edits: List<WantEdit>): List<PendingMutation> =
        enqueueEdits(edits, edits.map { outbox.newClientMutationId() })

    private suspend fun enqueueEdits(edits: List<WantEdit>, ids: List<String>): List<PendingMutation> = mutex.withLock {
        if (edits.isEmpty()) return@withLock emptyList()
        check(canDisplay()) { "Explore access must be revalidated before editing" }
        require(edits.map { it.placeId }.toSet().size == edits.size)
        if (cachedServerState == null) {
            cachedServerState = readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer())
        }
        val nowMs = clockEpochMillis()
        val pending = outbox.pending()
        val blocked = pending.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
        val latestByPlace = pending.mapNotNull { item ->
            if (item.mutationType != "WANT_MUTATE" || item.state != MutationState.PENDING) null
            else runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation.geoEntityId }
                .getOrNull()?.let { it to item }
        }.toMap()
        val receipts = outbox.appliedWantReceipts()
        val revisions = acknowledgedServerState()?.places.orEmpty().associate { it.geoEntityId to it.intentRevision }
        val commands = edits.zip(ids).map { (edit, operationId) ->
            val (geoEntityId, action, episodeId, evidenceId) = edit
            require(MutationStream.entity(geoEntityId) !in blocked) { "Resolve the pending conflict before changing this Want." }
            val predecessor = latestByPlace[geoEntityId]
            if (action == WantAction.UNDO) {
                require(predecessor == null || predecessor.clientMutationId == episodeId) { "A later Want operation is pending." }
            }
            val serverRevision = revisions[geoEntityId] ?: "0"
            val receipt = if (action == WantAction.UNDO && predecessor == null) {
                val acknowledged = requireNotNull(receipts[checkNotNull(episodeId)]) { "The original Want operation has not been applied." }
                require(acknowledged.undoContext != null) { "The original Want operation is no longer reversible." }
                require(serverRevision == acknowledged.intentRevision) { "A later Want operation has changed this place." }
                acknowledged
            } else null
            val expected = predecessor?.let { "pending:${it.clientMutationId}" } ?: receipt?.intentRevision ?: serverRevision
            val envelope = WantMutationEnvelope(WantMutationPayload(
                geoEntityId = geoEntityId,
                expectedIntentRevision = expected,
                action = action,
                episodeId = episodeId,
                evidenceId = evidenceId,
                clientOccurredAt = Instant.fromEpochMilliseconds(nowMs).toString(),
                dependsOnMutationId = predecessor?.clientMutationId,
                undoContext = receipt?.undoContext,
            ))
            PendingMutation(operationId, "WANT_MUTATE", json.encodeToString(WantMutationEnvelope.serializer(), envelope),
                createdAtEpochMillis = nowMs)
        }
        check(canDisplay()) { "Explore access must be revalidated before editing" }
        val queued = outbox.enqueueBatch(commands)
        emitProjectedLocked()
        queued
    }

    /** Only the latest pending or acknowledged original operation can be reversed. */
    internal suspend fun eligibleUndoOperations(operations: Map<String, String>): Set<String> = mutex.withLock {
        if (!canDisplay()) return@withLock emptySet()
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
                receipt.undoContext != null && receipt.intentRevision == (_snapshot.value.intentRevisionsByPlace[placeId] ?: "0")
            } == true
        }.keys
    }

    /** Read one place's revision-bound private history, not the global history feed. */
    suspend fun closedHistory(placeId: String, revision: String): List<WantEpisodeDto> {
        val stamp = readCache.privateReadRevocations.value
        fun current() = canDisplay() && stamp.currentFor(readCache.privateReadRevocations.value, readKey) &&
            _snapshot.value.historyRevision == revision
        if (!current()) return emptyList()
        val result = mutableListOf<WantEpisodeDto>()
        var offset = 0
        try {
            do {
                val page = api.explorePlaceHistory(placeId, revision, offset, 100)
                currentCoroutineContext().ensureActive()
                if (!current()) return emptyList()
                check(page.revision == revision)
                result += page.entries.mapNotNull { it.intent }.filter { it.geoEntityId == placeId && it.closedAt != null }
                val next = page.nextOffset ?: break
                check(next > offset)
                offset = next
            } while (true)
        } catch (error: Exception) {
            if (isAuthoritativeDenial(error)) mutex.withLock {
                if (current()) denyLocked(readCache.beginPrivateRead(readKey))
            }
            throw error
        }
        return if (current()) result.sortedByDescending { it.wantedAt } else emptyList()
    }

    /**
     * Loads the full revision-bound Explore history (`GET /api/v1/explore/state/history`) so the
     * Atlas ledger and Time Machine can project repeat visits (3+) and closed/fulfilled Want episodes.
     *
     * Never requests history against an unvalidated cached revision (`historyRevision == null`).
     */
    suspend fun ensureFullHistory(forceRetry: Boolean = false): ExploreStoreSnapshot {
        val targetRevision: String
        val edition: String
        val stamp = readCache.privateReadRevocations.value
        fun permitted() = canDisplay() && stamp.currentFor(readCache.privateReadRevocations.value, readKey)
        mutex.withLock {
            if (!canDisplay()) return hidePrivateProjectionLocked()
            if (!permitted()) return _snapshot.value
            val liveRevision = _snapshot.value.historyRevision ?: return _snapshot.value
            if (!forceRetry && cachedFullHistory?.revision == liveRevision) return _snapshot.value
            if (historyLoading && activeHistoryRevision == liveRevision) return _snapshot.value
            targetRevision = liveRevision
            edition = cachedServerState?.catalogueEdition ?: return _snapshot.value
            activeHistoryRevision = targetRevision
            historyLoading = true
            historyError = null
            emitProjectedLocked()
        }
        return try {
            val allEntries = mutableListOf<ExploreHistoryEntryDto>()
            var offset = 0
            var pages = 0
            while (pages < MAX_HISTORY_PAGES) {
                val page = readExploreTransport { api.exploreHistory(targetRevision, offset, HISTORY_PAGE_SIZE) }
                currentCoroutineContext().ensureActive()
                if (!permitted()) return mutex.withLock { emitProjectedLocked() }
                check(page.revision == targetRevision) { "Explore history revision mismatch" }
                allEntries += page.entries
                val next = page.nextOffset ?: break
                check(next > offset) { "Explore history pagination did not advance" }
                offset = next
                pages += 1
            }
            check(pages < MAX_HISTORY_PAGES) { "Explore history exceeded page limit" }
            mutex.withLock {
                if (permitted() && activeHistoryRevision == targetRevision && _snapshot.value.historyRevision == targetRevision) {
                    cachedFullHistory = ExploreHistoryDto(edition, targetRevision, allEntries, null)
                    historyLoading = false
                    historyError = null
                    emitProjectedLocked()
                } else {
                    if (permitted() && activeHistoryRevision == targetRevision) historyLoading = false
                    _snapshot.value
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (permitted() && activeHistoryRevision == targetRevision) {
                        historyLoading = false
                        emitProjectedLocked()
                    }
                }
            }
            throw cancelled
        } catch (error: Exception) {
            mutex.withLock {
                if (permitted() && activeHistoryRevision == targetRevision && isAuthoritativeDenial(error)) {
                    denyLocked(readCache.beginPrivateRead(readKey))
                } else if (permitted() && activeHistoryRevision == targetRevision) {
                    historyLoading = false
                    historyError = error.message ?: "Explore history could not be loaded"
                    emitProjectedLocked()
                } else {
                    _snapshot.value
                }
            }
        }
    }

    /** Re-projects [snapshot] from cached server state and the latest outbox contents (e.g. after visit/trip edits). */
    suspend fun recompute(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        emitProjectedLocked()
    }

    /** Suspends new revision-bound reads until synchronization's authoritative refresh. */
    suspend fun syncAndRefresh(
        expectedCatalogueEdition: String? = expectedEdition,
        refreshUnloaded: Boolean = true,
    ): SyncSummary {
        mutex.withLock {
            syncingHistoryCount++
            invalidateHistoryLocked()
        }
        var invalidationHeld = true
        try {
            val summary = syncEngine?.syncOnce() ?: SyncSummary(0, 0, outbox.pending().size)
            mutex.withLock {
                // Any independent refresh during sync may have validated the pre-mutation revision.
                invalidateHistoryLocked()
                syncingHistoryCount--
                invalidationHeld = false
                if (refreshUnloaded || _snapshot.value.serverRevision != null) {
                    refreshLocked(expectedCatalogueEdition)
                }
            }
            return summary
        } finally {
            if (invalidationHeld) {
                withContext(NonCancellable) {
                    mutex.withLock {
                        syncingHistoryCount--
                        invalidateHistoryLocked()
                    }
                }
            }
        }
    }

    private fun invalidateHistoryLocked() {
        revalidatedRevision = null
        _snapshot.value = _snapshot.value.copy(historyRevision = null)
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
            check(canDisplay()) { "Explore access must be revalidated before retrying" }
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

    private val _personalInterests = MutableStateFlow(experienceInterests())
    val personalInterests: StateFlow<Set<TravelerInterestPreset>> = _personalInterests.asStateFlow()
    private val _personalConstraints = MutableStateFlow(experienceFitConstraints())
    val personalConstraints: StateFlow<ExperienceFitConstraints> = _personalConstraints.asStateFlow()

    /** Settings may use a separate store; refresh the shared detail state when entering a page. */
    fun refreshPersonalPreferences() {
        _personalInterests.value = experienceInterests()
        _personalConstraints.value = experienceFitConstraints()
    }

    /** Account-local preference, not part of universal ratings or public profile data. */
    fun experienceInterests(): Set<TravelerInterestPreset> =
        readCache.load(OfflineReadCache.KEY_EXPERIENCE_INTERESTS, ListSerializer(String.serializer()))
            .orEmpty().mapNotNull { name -> TravelerInterestPreset.entries.firstOrNull { it.name == name } }.toSet()

    fun saveExperienceInterests(interests: Set<TravelerInterestPreset>) {
        readCache.save(OfflineReadCache.KEY_EXPERIENCE_INTERESTS, ListSerializer(String.serializer()),
            interests.map { it.name }.sorted())
        _personalInterests.value = interests.toSet()
    }

    /** Account-local time and currency-specific admission budget for Personal Experience Fit. */
    fun experienceFitConstraints(): ExperienceFitConstraints =
        (readCache.load(OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS, ExperienceFitConstraints.serializer())
            ?: ExperienceFitConstraints()).sanitized()

    fun saveExperienceFitConstraints(constraints: ExperienceFitConstraints) {
        val sanitized = constraints.sanitized()
        readCache.save(OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS, ExperienceFitConstraints.serializer(), sanitized)
        _personalConstraints.value = sanitized
    }

    /** Clears all private Explore state from memory and the account's local cache (e.g. on sign-out). */
    suspend fun clearPrivateState() = mutex.withLock {
        outbox.clearWantAcknowledgements()
        readCache.remove(OfflineReadCache.KEY_EXPLORE_STATE)
        readCache.remove(OfflineReadCache.KEY_EXPERIENCE_INTERESTS)
        readCache.remove(OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS)
        _personalInterests.value = emptySet()
        _personalConstraints.value = ExperienceFitConstraints()
        cachedServerState = null
        cachedFullHistory = null
        activeHistoryRevision = null
        historyLoading = false
        historyError = null
        offlineStale = true
        quotaExceeded = false
        lastError = null
        _snapshot.value = ExploreStoreSnapshot(accountNamespace = accountNamespace)
    }

    // Do not advance the global ETag: acknowledgements only replace the known per-place intent.
    // Reconcile in causal order and never replay over a different, possibly newer revision.
    private suspend fun acknowledgedServerState(): ExploreStateDto? =
        reconcileAcknowledgements(outbox.acknowledgedWantChanges()).first

    private fun reconcileAcknowledgements(changes: List<AcknowledgedWant>): Pair<ExploreStateDto?, List<AcknowledgedWant>> {
        val base = cachedServerState ?: return null to emptyList()
        if (changes.isEmpty()) return base to emptyList()
        val places = base.places.associateByTo(linkedMapOf()) { it.geoEntityId }
        val applicable = mutableListOf<AcknowledgedWant>()
        for (change in changes) {
            val applied = change.result.appliedIntent ?: continue
            val existing = places[applied.geoEntityId]
            val revision = existing?.intentRevision ?: "0"
            if (revision == change.result.intentRevision) {
                // Cache already contains this acknowledgement; its history hint is still valid.
                applicable += change
                continue
            }
            if (revision != change.baseRevision) continue
            val seed = existing ?: ExplorePlaceStateDto(applied.geoEntityId, ExplorePlaceStatus.GHOST, "0", 0, emptyList())
            places[applied.geoEntityId] = seed.copy(
                intentRevision = change.result.intentRevision,
                currentIntent = applied.currentIntent,
            )
            applicable += change
        }
        return base.copy(places = places.values.toList()) to applicable
    }

    private suspend fun emitProjectedLocked(): ExploreStoreSnapshot {
        if (!canDisplay()) return hidePrivateProjectionLocked()
        val pending = outbox.pending()
        val activityIndex = buildActivityEvidenceIndex()
        val (base, acknowledgements) = reconcileAcknowledgements(outbox.acknowledgedWantChanges())
        val deletedIds = acknowledgements.mapNotNull { it.deletedEpisodeId }.toSet()
        val closedAcks = acknowledgements.mapNotNull { it.result.closedIntent }
        val closedAckIds = closedAcks.mapTo(HashSet()) { it.episodeId }
        val matchingHistory = cachedFullHistory?.takeIf { it.revision == base?.revision && it.catalogueEdition == base?.catalogueEdition }
        val effectiveHistory = if (base != null && (matchingHistory != null || closedAcks.isNotEmpty())) {
            val baseEntries = matchingHistory?.entries.orEmpty()
                .filterNot { entry ->
                    val id = entry.intent?.episodeId
                    id != null && (id in deletedIds || id in closedAckIds)
                }
            val existingEpisodeIds = baseEntries.mapNotNullTo(HashSet()) { it.intent?.episodeId }
            val appended = closedAcks
                .filter { it.episodeId !in deletedIds && existingEpisodeIds.add(it.episodeId) }
                .map { ExploreHistoryEntryDto(intent = it) }
            ExploreHistoryDto(
                catalogueEdition = matchingHistory?.catalogueEdition ?: base.catalogueEdition,
                revision = base.revision,
                entries = baseEntries + appended,
                nextOffset = null,
            )
        } else null
        val overlay = OfflineExploreOverlay.project(
            serverState = base,
            outbox = pending,
            knownActivityToEvidence = activityIndex,
            expectedCatalogueEdition = expectedEdition,
            isStale = offlineStale || quotaExceeded,
            fullHistory = effectiveHistory,
        )
        val freshness = resolveFreshness(overlay)
        val liveHistoryRevision = overlay.serverRevision?.takeIf {
            syncingHistoryCount == 0 && !offlineStale && !overlay.editionMismatch && it == revalidatedRevision
        }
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
            pendingHistoryDeletes = pending.mapNotNull { item ->
                if (item.state != MutationState.PENDING || item.mutationType != "WANT_MUTATE") null
                else runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation }
                    .getOrNull()?.takeIf { it.action == WantAction.DELETE_HISTORY }?.episodeId
            }.toSet() + deletedIds,
            acknowledgedClosedHistory = closedAcks,
            historyRevision = liveHistoryRevision,
            historyLoaded = matchingHistory != null,
            historyLoading = historyLoading && activeHistoryRevision == liveHistoryRevision,
            historyError = historyError?.takeIf { activeHistoryRevision == liveHistoryRevision },
        )
        if (!canDisplay()) return hidePrivateProjectionLocked()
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
        private const val HISTORY_PAGE_SIZE = 100
        private const val MAX_HISTORY_PAGES = 200
        private val responseJson = Json { ignoreUnknownKeys = true }

        /**
         * Callback for `KtorOfflineMutationTransport.onMutationApplied` that advances any chained offline
         * `WANT_MUTATE` queued behind [mutation] to the server-returned `intentRevision`.
         */
        suspend fun onWantMutationApplied(outbox: OfflineOutbox, mutation: PendingMutation, responseBody: String) {
            if (mutation.mutationType != "WANT_MUTATE") return
            val result = responseJson.decodeFromString(WantMutationResultDto.serializer(), responseBody)
            require(result.intentRevision.isNotBlank())
            outbox.advanceChainedWantRevision(mutation.clientMutationId, result.intentRevision, result.undoContext, result.appliedIntent, result.closedIntent)
        }
    }
}

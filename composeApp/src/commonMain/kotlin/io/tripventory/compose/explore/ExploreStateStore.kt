package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
    val privateReadStamp: PrivateReadRevocations? = null,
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
    private var cachedAccessStamp: PrivateReadRevocations? = null
    private var projectionUnavailable = false
    private var stateReadAttempt: Long? = null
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
    private val privateKey = OfflineReadCache.KEY_EXPLORE_STATE

    private fun deniedSnapshot() = ExploreStoreSnapshot(accountNamespace = accountNamespace,
        freshness = ExploreFreshness.AUTHORIZATION_DENIED, lastError = "Explore access unavailable")

    private fun stampCurrent(stamp: PrivateReadRevocations): Boolean =
        stamp.currentFor(readCache.privateReadRevocations.value, privateKey)

    private fun visibleSnapshot(): ExploreStoreSnapshot {
        val value = _snapshot.value
        return if (readCache.privateReadDenied(privateKey) || value.privateReadStamp?.let { !stampCurrent(it) } == true)
            deniedSnapshot() else value
    }

    // No new long-lived coroutine or retained Compose scene: each collector tracks the cache's
    // authoritative marker/epoch, including a deny+grant coalesced while this store was offscreen.
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    val snapshot: StateFlow<ExploreStoreSnapshot> = object : StateFlow<ExploreStoreSnapshot> {
        override val value: ExploreStoreSnapshot get() = visibleSnapshot()
        override val replayCache: List<ExploreStoreSnapshot> get() = listOf(value)
        override suspend fun collect(collector: FlowCollector<ExploreStoreSnapshot>): Nothing {
            combine(_snapshot, readCache.privateReadRevocations, readCache.privateReadDenials) { _, _, _ -> value }
                .distinctUntilChanged().collect { collector.emit(it) }
            awaitCancellation()
        }
    }

    private fun clearServerProjection() {
        cachedServerState = null
        cachedAccessStamp = null
        projectionUnavailable = true
        cachedFullHistory = null
        activeHistoryRevision = null
        historyLoading = false
        historyError = null
        revalidatedRevision = null
        offlineStale = true
        quotaExceeded = false
        lastError = null
        _snapshot.value = deniedSnapshot()
    }

    private fun invalidateCachedAccess(): Boolean {
        if (readCache.privateReadDenied(privateKey) || cachedAccessStamp?.let { !stampCurrent(it) } == true) {
            clearServerProjection()
            return true
        }
        return false
    }

    private fun bindHistoryRead(): TravelDataApi? {
        val stamp = readCache.privateReadRevocations.value
        return api.forExploreStateRead(accountNamespace) { stampCurrent(stamp) && !readCache.privateReadDenied(privateKey) }
    }

    private suspend fun denyCurrentRead(attempt: Long) {
        // Hide immediately, before posting the durable marker. The pending outbox and its receipts remain intact.
        clearServerProjection()
        readCache.resolvePrivateRead(privateKey, attempt, false, listOf(privateKey))
    }

    /** Loads the account's cached Explore state and projects any pending outbox mutations. */
    suspend fun loadCached(expectedCatalogueEdition: String? = expectedEdition): ExploreStoreSnapshot = mutex.withLock {
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        invalidateCachedAccess()
        if (readCache.privateReadDenied(privateKey)) return@withLock deniedSnapshot()
        cachedAccessStamp = readCache.privateReadRevocations.value
        projectionUnavailable = false
        cachedServerState = readCache.load(privateKey, ExploreStateDto.serializer())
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

    /** Reconcile an acknowledged first visit without sending unrelated pending outbox work. */
    internal suspend fun refreshAfterQuickVisit(scopedApi: TravelDataApi): ExploreStoreSnapshot = mutex.withLock {
        refreshLocked(expectedEdition, scopedApi)
    }

    private suspend fun refreshLocked(
        expectedCatalogueEdition: String?,
        quickVisitApi: TravelDataApi? = null,
    ): ExploreStoreSnapshot {
        invalidateCachedAccess()
        if (expectedCatalogueEdition != null) expectedEdition = expectedCatalogueEdition
        val recovering = readCache.privateReadDenied(privateKey)
        if (!recovering && cachedServerState == null) {
            cachedAccessStamp = readCache.privateReadRevocations.value
            cachedServerState = readCache.load(privateKey, ExploreStateDto.serializer())
        }
        if (OfflineMode.disconnected.value) {
            if (quickVisitApi != null) throw CancellationException("Explore disconnected")
            offlineStale = true
            return emitProjectedLocked()
        }
        val stamp = readCache.privateReadRevocations.value
        val attempt = readCache.beginPrivateRead(privateKey)
        stateReadAttempt = attempt
        val scopedApi = quickVisitApi ?: api.forExploreStateRead(accountNamespace) {
            stampCurrent(stamp) && readCache.currentPrivateRead(privateKey, attempt)
        }
        if (scopedApi == null) {
            clearServerProjection()
            return deniedSnapshot()
        }
        fun checkCurrent() {
            if (!stampCurrent(stamp) || !readCache.currentPrivateRead(privateKey, attempt) ||
                !scopedApi.isExploreStateReadCurrent()) {
                throw CancellationException("Explore owner or read authorization changed")
            }
        }
        checkCurrent()
        return try {
            val observedAcks = outbox.acknowledgedWantChanges().mapTo(hashSetOf()) { it.operationId }
            checkCurrent()
            // Never send an old ETag when recovering; only an actual matching full 200 may grant.
            val knownRevision = cachedServerState?.revision.takeUnless { recovering }
            val fetch = readExploreTransport { scopedApi.exploreState(knownRevision = knownRevision) }
            checkCurrent()
            when (fetch) {
                ExploreStateFetch.NotModified -> {
                    check(!recovering && knownRevision != null) { "Explore recovery requires a fresh state" }
                    projectionUnavailable = false
                    offlineStale = false
                    lastError = null
                }
                is ExploreStateFetch.Updated -> {
                    val updated = fetch.state
                    val refreshCatalogue = onCatalogueRefreshRequired
                    if (expectedEdition != null && updated.catalogueEdition != expectedEdition && refreshCatalogue != null) {
                        val refreshedEdition = runCatching { refreshCatalogue() }.getOrNull()
                        checkCurrent()
                        if (refreshedEdition != null) expectedEdition = refreshedEdition
                    }
                    if (recovering) {
                        // This typed grant verifies the exact current payload before retiring its durable refusal.
                        if (!readCache.grantExploreState(attempt, updated) { stampCurrent(stamp) &&
                            readCache.currentPrivateRead(privateKey, attempt) && scopedApi.isExploreStateReadCurrent() }) return deniedSnapshot()
                        checkCurrent()
                        if (readCache.privateReadDenied(privateKey)) return deniedSnapshot()
                        quotaExceeded = false
                    } else {
                        checkCurrent()
                        val saved = readCache.save(privateKey, ExploreStateDto.serializer(), updated)
                        quotaExceeded = saved is LocalWriteResult.QuotaExceeded || saved is LocalWriteResult.Failed
                    }
                    cachedAccessStamp = readCache.privateReadRevocations.value
                    projectionUnavailable = false
                    cachedServerState = updated
                    if (cachedFullHistory?.revision != updated.revision) {
                        cachedFullHistory = null
                        historyError = null
                    }
                    offlineStale = false
                    lastError = null
                }
            }
            revalidatedRevision = cachedServerState?.revision
            if (observedAcks.isNotEmpty()) {
                val current = cachedServerState
                if (current != null) {
                    var persisted = !quotaExceeded && readCache.confirmsPersisted(privateKey, ExploreStateDto.serializer(), current)
                    checkCurrent()
                    if (!persisted) {
                        val saved = readCache.save(privateKey, ExploreStateDto.serializer(), current)
                        persisted = saved == LocalWriteResult.Stored && readCache.confirmsPersisted(privateKey, ExploreStateDto.serializer(), current)
                    }
                    checkCurrent()
                    quotaExceeded = !persisted
                    if (persisted) outbox.confirmWantRefresh(observedAcks)
                }
            }
            checkCurrent()
            emitProjectedLocked(::checkCurrent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            checkCurrent() // An old/wrong-login 401/403 is never authority for this account.
            if (isAuthoritativeDenial(error)) {
                denyCurrentRead(attempt)
                if (quickVisitApi != null) throw error
                return deniedSnapshot()
            }
            if (recovering || readCache.privateReadDenied(privateKey)) return deniedSnapshot()
            offlineStale = true
            lastError = error.message ?: "Explore state could not be refreshed"
            emitProjectedLocked(::checkCurrent)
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
        check(!projectionUnavailable && !invalidateCachedAccess() && !readCache.privateReadDenied(privateKey)) { "Explore access unavailable" }
        val writeStamp = readCache.privateReadRevocations.value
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
        check(stampCurrent(writeStamp) && !readCache.privateReadDenied(privateKey)) { "Explore access unavailable" }
        val queued = outbox.enqueueBatch(commands)
        emitProjectedLocked()
        queued
    }

    /** Only the latest pending or acknowledged original operation can be reversed. */
    internal suspend fun eligibleUndoOperations(operations: Map<String, String>): Set<String> = mutex.withLock {
        if (invalidateCachedAccess() || projectionUnavailable) return@withLock emptySet()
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
        val selected = mutex.withLock {
            if (invalidateCachedAccess() || snapshot.value.historyRevision != revision) return emptyList()
            Triple(requireNotNull(bindHistoryRead()), stateReadAttempt, readCache.privateReadRevocations.value)
        }
        val (scoped, requestAttempt, stamp) = selected
        fun checkCurrent() {
            if (!scoped.isExploreStateReadCurrent() || !stampCurrent(stamp) || snapshot.value.historyRevision != revision)
                throw CancellationException("Explore history access changed")
        }
        val result = mutableListOf<WantEpisodeDto>()
        var offset = 0
        do {
            val page = try { scoped.explorePlaceHistory(placeId, revision, offset, 100) }
            catch (error: Exception) {
                if (isAuthoritativeDenial(error)) mutex.withLock {
                    if (scoped.isExploreStateReadCurrent() && stampCurrent(stamp) && stateReadAttempt == requestAttempt)
                        denyCurrentRead(readCache.beginPrivateRead(privateKey))
                }
                throw error
            }
            checkCurrent()
            check(page.revision == revision)
            result += page.entries.mapNotNull { it.intent }.filter { it.geoEntityId == placeId && it.closedAt != null }
            val next = page.nextOffset ?: break
            check(next > offset)
            offset = next
        } while (true)
        checkCurrent()
        return result.sortedByDescending { it.wantedAt }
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
        val scoped: TravelDataApi
        val requestAttempt: Long?
        val stamp: PrivateReadRevocations
        mutex.withLock {
            if (invalidateCachedAccess()) return snapshot.value
            val liveRevision = snapshot.value.historyRevision ?: return snapshot.value
            scoped = bindHistoryRead() ?: return snapshot.value
            requestAttempt = stateReadAttempt
            stamp = readCache.privateReadRevocations.value
            if (!forceRetry && cachedFullHistory?.revision == liveRevision) return snapshot.value
            if (historyLoading && activeHistoryRevision == liveRevision) return snapshot.value
            targetRevision = liveRevision
            edition = cachedServerState?.catalogueEdition ?: return snapshot.value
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
                val page = readExploreTransport { scoped.exploreHistory(targetRevision, offset, HISTORY_PAGE_SIZE) }
                if (!scoped.isExploreStateReadCurrent() || !stampCurrent(stamp))
                    throw CancellationException("Explore history access changed")
                check(page.revision == targetRevision) { "Explore history revision mismatch" }
                allEntries += page.entries
                val next = page.nextOffset ?: break
                check(next > offset) { "Explore history pagination did not advance" }
                offset = next
                pages += 1
            }
            check(pages < MAX_HISTORY_PAGES) { "Explore history exceeded page limit" }
            mutex.withLock {
                if (scoped.isExploreStateReadCurrent() && stampCurrent(stamp) && activeHistoryRevision == targetRevision && snapshot.value.historyRevision == targetRevision) {
                    cachedFullHistory = ExploreHistoryDto(edition, targetRevision, allEntries, null)
                    historyLoading = false
                    historyError = null
                    emitProjectedLocked()
                } else {
                    if (stampCurrent(stamp) && activeHistoryRevision == targetRevision) historyLoading = false
                    snapshot.value
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock {
                    if (stampCurrent(stamp) && activeHistoryRevision == targetRevision) {
                        historyLoading = false
                        emitProjectedLocked()
                    }
                }
            }
            throw cancelled
        } catch (error: Exception) {
            mutex.withLock {
                if (isAuthoritativeDenial(error) && scoped.isExploreStateReadCurrent() && stampCurrent(stamp) &&
                    stateReadAttempt == requestAttempt) {
                    denyCurrentRead(readCache.beginPrivateRead(privateKey))
                    return@withLock deniedSnapshot()
                }
                if (stampCurrent(stamp) && activeHistoryRevision == targetRevision) {
                    historyLoading = false
                    historyError = error.message ?: "Explore history could not be loaded"
                    emitProjectedLocked()
                } else {
                    snapshot.value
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
        stillAllowed: () -> Boolean = { true },
    ): SyncSummary {
        mutex.withLock {
            check(stillAllowed()) { "Explore action access changed" }
            syncingHistoryCount++
            invalidateHistoryLocked()
        }
        var invalidationHeld = true
        try {
            check(stillAllowed()) { "Explore action access changed" }
            val summary = syncEngine?.syncOnce(stillAllowed = stillAllowed) ?: SyncSummary(0, 0, outbox.pending().size)
            mutex.withLock {
                // Any independent refresh during sync may have validated the pre-mutation revision.
                invalidateHistoryLocked()
                syncingHistoryCount--
                invalidationHeld = false
                if (stillAllowed() && (refreshUnloaded || _snapshot.value.serverRevision != null)) {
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
        val originalEpoch = snapshot.value.accessEpoch()
        check(originalEpoch != null) { "Explore conflict access unavailable" }
        val refreshed = refresh(expectedCatalogueEdition)
        val access = refreshed.closedHistoryAccess()?.takeIf { it.epoch == originalEpoch }
        fun current(): Boolean {
            val live = snapshot.value
            return access != null && live.closedHistoryAccess() == access &&
                live.historyRevision == access.revision && live.lastError == null
        }
        check(current()) { "Explore conflict refresh unavailable" }
        return mutex.withLock {
            check(current()) { "Explore conflict refresh unavailable" }
            val target = outbox.pending().firstOrNull {
                it.clientMutationId == clientMutationId && it.state == MutationState.CONFLICT && it.mutationType == "WANT_MUTATE"
            } ?: throw IllegalArgumentException("Conflicted Want mutation was not found")
            check(current()) { "Explore conflict access changed" }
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
            outbox.resolveConflict(clientMutationId, refreshedPayload, newBaseVersion = null, stillAllowed = ::current)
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
        cachedAccessStamp = null
        projectionUnavailable = true
        stateReadAttempt = null
        cachedServerState = null
        cachedFullHistory = null
        activeHistoryRevision = null
        historyLoading = false
        historyError = null
        offlineStale = true
        quotaExceeded = false
        lastError = null
        _snapshot.value = deniedSnapshot()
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

    private suspend fun emitProjectedLocked(checkCurrent: () -> Unit = {}): ExploreStoreSnapshot {
        if (invalidateCachedAccess() || projectionUnavailable) return deniedSnapshot()
        val stamp = cachedAccessStamp ?: readCache.privateReadRevocations.value.also { cachedAccessStamp = it }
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
            privateReadStamp = stamp,
        )
        checkCurrent()
        if (invalidateCachedAccess() || !stampCurrent(stamp)) return deniedSnapshot()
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

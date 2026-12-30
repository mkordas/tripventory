package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.api.WantUndoContextDto
import io.tripventory.shared.api.WantEpisodeDto
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.random.Random

@Serializable
enum class MutationState { PENDING, CONFLICT }

/** No access tokens or secrets are stored in the outbox. payloadJson contains only the requested edit. */
@Serializable
data class PendingMutation(
    val clientMutationId: String,
    val mutationType: String,
    val payloadJson: String,
    val baseVersion: Long? = null,
    val createdAtEpochMillis: Long,
    val state: MutationState = MutationState.PENDING,
    val conflictMessage: String? = null,
    /** Acknowledged Want kept in the same durable queue until the server cache is safely persisted. */
    val acknowledgement: AcknowledgedWant? = null,
) {
    init {
        require(clientMutationId.matches(Regex("[0-9a-fA-F-]{36}"))) { "clientMutationId must be a UUID" }
        require(mutationType in OFFLINE_MUTATION_TYPES) { "Mutation type is not supported offline" }
        require(payloadJson.isNotBlank()) { "Mutation payload cannot be blank" }
        require(baseVersion == null || baseVersion >= 0)
    }
}

/** Persists stable client mutation IDs on Android, iOS and web through multiplatform-settings. */
interface PendingMutationStore {
    suspend fun pending(): List<PendingMutation>
    suspend fun pendingById(clientMutationId: String): PendingMutation? = pending().firstOrNull { it.clientMutationId == clientMutationId }
    suspend fun tryBeginSend(expected: PendingMutation): Boolean = true
    suspend fun endSend(clientMutationId: String) = Unit
    suspend fun remove(clientMutationId: String)
    suspend fun markConflict(clientMutationId: String, message: String)
}

/** A canonical acknowledgement not yet covered by a successful Explore GET. */
@Serializable
data class AcknowledgedWant(
    val operationId: String,
    val baseRevision: String,
    val result: WantMutationResultDto,
    val deletedEpisodeId: String? = null,
)

class OfflineOutbox(
    private val settings: OfflineCacheStorage,
    namespace: String,
    private val autoVisitCipher: AutoVisitPayloadCipher = UnavailableAutoVisitCipher
) : PendingMutationStore {
    constructor(
        settings: Settings = Settings(),
        namespace: String = "local",
        autoVisitCipher: AutoVisitPayloadCipher = UnavailableAutoVisitCipher
    ) : this(SettingsCacheStorage(settings), namespace, autoVisitCipher)

    // One lock per process, not per instance: a background Travel Mode burst and the open app each hold an outbox
    // for the same account, and every write replaces the whole queue.
    private val mutex get() = processMutex
    private val tripChanges = MutableStateFlow(0L)
    val tripRevisions = tripChanges.asStateFlow()
    internal fun tripChanged() = tripChanges.update { it + 1 }

    suspend fun hasReadyTrip(): Boolean {
        for (item in pending()) {
            if (streamOf(item) != MutationStream.TIMELINE) continue
            if (item.state == MutationState.CONFLICT) return false
            if (item.mutationType == QueuedPastTrips.MUTATION_TYPE) {
                return !OfflineTripDraft.isEditing(item.clientMutationId)
            }
        }
        return false
    }

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    // Recent receipts support session Undo after the corresponding cache refresh.
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()
    private val wantReceipts = LinkedHashMap<String, WantMutationResultDto>()
    private var cachedById: Map<String, PendingMutation> = emptyMap()
    private var cachedRaw: String? = null
    private var cachedItems: List<PendingMutation> = emptyList()

    init {
        require(namespace.matches(Regex("[A-Za-z0-9._-]{1,200}"))) {
            "Offline outbox namespace must be a non-empty opaque account identifier"
        }
    }
    internal val storageKey = "tripventory.offline.outbox.v1.$namespace"

    suspend fun enqueue(
        mutationType: String,
        payloadJson: String,
        createdAtEpochMillis: Long,
        baseVersion: Long? = null,
        clientMutationId: String = randomUuid()
    ): PendingMutation = mutex.withLock {
        val current = read()
        current.firstOrNull { it.clientMutationId == clientMutationId }?.let { return@withLock it }
        requirePendingQueueCapacity(current.size)
        val item = resolveAppliedWantDependency(
            PendingMutation(clientMutationId, mutationType, payloadJson, baseVersion, createdAtEpochMillis)
        )
        write(current + item)
        item
    }

    /** Persist an immutable manual visit before its first network attempt. */
    suspend fun prepareManualVisit(payloadJson: String, operationId: String, createdAtEpochMillis: Long): PendingMutation = mutex.withLock {
        val current = read()
        current.firstOrNull { it.clientMutationId == operationId }?.let {
            require(it.mutationType == "VISIT_CREATE" && !isAutomaticVisitMutation(it) && it.payloadJson == payloadJson) {
                "A pending visit operation cannot be reused for a different request"
            }
            return@withLock it
        }
        requirePendingQueueCapacity(current.size)
        val item = PendingMutation(operationId, "VISIT_CREATE", payloadJson, createdAtEpochMillis = createdAtEpochMillis)
        write(current + item)
        item
    }

    /** The direct form and replay share one process-wide send claim and the same per-stream FIFO. */
    override suspend fun tryBeginSend(expected: PendingMutation): Boolean = mutex.withLock {
        val current = read()
        val item = current.firstOrNull { it.clientMutationId == expected.clientMutationId && it.acknowledgement == null }
            ?: return@withLock false
        // The queue may have changed while the sender waited for this mutex. Never send an
        // earlier snapshot and then acknowledge/remove a newer revision of the same ID.
        if (item != expected || item.state != MutationState.PENDING ||
            (item.mutationType == QueuedPastTrips.MUTATION_TYPE && OfflineTripDraft.isEditing(item.clientMutationId))
        ) return@withLock false
        val first = current.firstOrNull { it.acknowledgement == null && streamOf(it) == streamOf(item) }
        if (first?.clientMutationId != item.clientMutationId) return@withLock false
        activeSends.add(storageKey to item.clientMutationId)
    }

    override suspend fun endSend(clientMutationId: String) {
        mutex.withLock { activeSends.remove(storageKey to clientMutationId) }
    }

    /** Enqueue independent edits in one durable write; capacity failure leaves the entire batch untouched. */
    suspend fun enqueueBatch(items: List<PendingMutation>): List<PendingMutation> = mutex.withLock {
        if (items.isEmpty()) return@withLock emptyList()
        val current = read()
        require(items.map { it.clientMutationId }.toSet().size == items.size)
        val byId = current.associateBy { it.clientMutationId }
        val added = items.filterNot { it.clientMutationId in byId }.map { resolveAppliedWantDependency(it) }
        require(current.size + added.size <= MAX_PENDING_MUTATIONS) { "The offline edit queue is full." }
        val blocked = current.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
        require(added.none { streamOf(it) in blocked }) { "Resolve the pending conflict before editing." }
        if (added.isNotEmpty()) write(current + added)
        val all = byId + added.associateBy { it.clientMutationId }
        items.map { all.getValue(it.clientMutationId) }
    }

    /**
     * Drops queued items matching [drop] and appends [items] in ONE durable write, so a revocation can never be
     * stored while the receipts it cancels stay queued. Returns the dropped items.
     */
    suspend fun replaceMatching(items: List<PendingMutation>, drop: (PendingMutation) -> Boolean): List<PendingMutation> =
        mutex.withLock {
            val (dropped, kept) = read().partition { it.acknowledgement == null && drop(it) }
            val ids = kept.mapTo(hashSetOf()) { it.clientMutationId }
            val next = kept + items.filter { ids.add(it.clientMutationId) }
            require(next.size <= MAX_PENDING_MUTATIONS || next.size <= kept.size + dropped.size) { "The offline edit queue is full." }
            if (dropped.isNotEmpty() || next.size != kept.size) write(next)
            dropped
        }

    /** A capture may stop while awaiting the process-wide queue lock. Check the
     * live registration inside that lock immediately before the non-suspending write. */
    suspend fun enqueueAutomaticReceiptIfAllowed(mutation: PendingMutation, stillAllowed: () -> Boolean): Boolean = mutex.withLock {
        require(mutation.mutationType == "VISIT_CREATE" && isAutomaticVisitMutation(mutation))
        val current = read()
        requirePendingQueueCapacity(current.size)
        if (!stillAllowed()) return@withLock false
        if (current.none { it.clientMutationId == mutation.clientMutationId }) write(current + mutation)
        true
    }

    /** Two emergency slots are reserved only for stopping automatic collection, never ordinary edits. */
    suspend fun enqueueAutomaticConsentSafety(
        mutation: PendingMutation,
        drop: (PendingMutation) -> Boolean,
        dropWhenFull: (PendingMutation) -> Boolean = { false },
    ) = mutex.withLock {
        require(mutation.mutationType == AUTO_VISIT_CONSENT_MUTATION && mutation.state == MutationState.PENDING && mutation.acknowledgement == null)
        val current = read()
        val kept = current.filterNot { it.acknowledgement == null && isAutomaticVisitMutation(it) && drop(it) }
        val base = if (kept.any { it.clientMutationId == mutation.clientMutationId }) kept else kept + mutation
        val next = if (base.size <= MAX_PENDING_MUTATIONS + 2 || base.size <= current.size) {
            base
        } else {
            val compacted = kept.filterNot { it.acknowledgement == null && isAutomaticVisitMutation(it) && dropWhenFull(it) }
            if (compacted.any { it.clientMutationId == mutation.clientMutationId }) compacted else compacted + mutation
        }
        require(next.size <= MAX_PENDING_MUTATIONS + 2 || next.size <= current.size) { "The offline edit queue is full." }
        if (next != current) write(next)
    }

    /**
     * Keeps one queued command per [clientMutationId] while a form is still being edited: a still-pending
     * item gets the newest payload (so autosave never queues the same trip twice). A conflicted item is
     * never overwritten; callers must not reuse the id of an item that already left the queue (the server
     * would replay the old result and drop the new payload), see `OfflineTripDraft`.
     */
    suspend fun upsertPending(
        clientMutationId: String, mutationType: String, payloadJson: String, createdAtEpochMillis: Long
    ): PendingMutation = mutex.withLock {
        // An already claimed payload is immutable until its sender finishes. The form's
        // existing failure path keeps its draft and reports that the save did not succeed.
        require((storageKey to clientMutationId) !in activeSends) { "Queued mutation is currently being sent" }
        val current = read()
        val existing = current.firstOrNull { it.clientMutationId == clientMutationId }
        if (existing == null) {
            requirePendingQueueCapacity(current.size)
            val item = PendingMutation(clientMutationId, mutationType, payloadJson, null, createdAtEpochMillis)
            write(current + item)
            return@withLock item
        }
        require(existing.state == MutationState.PENDING && existing.acknowledgement == null && existing.mutationType == mutationType) { "Queued mutation can no longer be replaced" }
        val replaced = existing.copy(payloadJson = payloadJson)
        write(current.map { if (it.clientMutationId == clientMutationId) replaced else it })
        replaced
    }

    override suspend fun pending(): List<PendingMutation> = mutex.withLock { read().filter { it.acknowledgement == null } }

    override suspend fun pendingById(clientMutationId: String): PendingMutation? = mutex.withLock {
        read()
        cachedById[clientMutationId]?.takeIf { it.acknowledgement == null }
    }

    override suspend fun remove(clientMutationId: String) = mutex.withLock {
        val current = read()
        val next = current.filterNot { it.clientMutationId == clientMutationId && it.acknowledgement == null }
        if (next != current) write(next)
    }

    override suspend fun markConflict(clientMutationId: String, message: String) = mutex.withLock {
        write(read().map {
            if (it.clientMutationId == clientMutationId && it.acknowledgement == null) it.copy(state = MutationState.CONFLICT, conflictMessage = message)
            else it
        })
    }

    /** Explicit user resolution: discard a mutation or replace it with a freshly reviewed payload/version. */
    suspend fun discard(clientMutationId: String) = mutex.withLock {
        val current = read()
        // Discard the explicitly rejected operation and its exact, now meaningless Undo.
        // Leave other user edits intact: their own conflict requires an explicit decision.
        if (current.any { it.clientMutationId == clientMutationId && it.acknowledgement != null }) return@withLock
        val removed = linkedSetOf(clientMutationId)
        for (item in current) {
            val command = wantCommand(item) ?: continue
            if (command.action == WantAction.UNDO && command.episodeId in removed) removed.add(item.clientMutationId)
        }
        write(current.filterNot { it.clientMutationId in removed })
        removed.forEach { wantReceipts.remove(it) }
        if (current.any { it.mutationType == QueuedPastTrips.MUTATION_TYPE }) tripChanged()
    }

    suspend fun resolveConflict(clientMutationId: String, replacementPayloadJson: String, newBaseVersion: Long?) = mutex.withLock {
        require(replacementPayloadJson.isNotBlank())
        val found = read().any { it.clientMutationId == clientMutationId && it.state == MutationState.CONFLICT }
        require(found) { "Conflict mutation was not found" }
        write(read().map {
            if (it.clientMutationId == clientMutationId) it.copy(
                payloadJson = replacementPayloadJson, baseVersion = newBaseVersion,
                state = MutationState.PENDING, conflictMessage = null
            ) else it
        })
        if (read().any { it.mutationType == QueuedPastTrips.MUTATION_TYPE }) tripChanged()
    }

    /**
     * After a `WANT_MUTATE` applies and returns [newIntentRevision], advance any still-pending Want mutation
     * that was explicitly chained onto [completedMutationId] so it sends the authoritative revision.
     */
    suspend fun advanceChainedWantRevision(
        completedMutationId: String,
        newIntentRevision: String,
        undoContext: WantUndoContextDto? = null,
        appliedIntent: WantAppliedIntentDto? = null,
        closedIntent: WantEpisodeDto? = null,
    ) = mutex.withLock {
        val result = WantMutationResultDto(newIntentRevision, undoContext, appliedIntent, closedIntent)
        val current = read()
        val original = cachedById[completedMutationId]?.let(::wantCommand)
        val acknowledgement = if (appliedIntent != null && original != null) AcknowledgedWant(
            completedMutationId, original.expectedIntentRevision, result,
            original.episodeId.takeIf { original.action == WantAction.DELETE_HISTORY },
        ) else null
        // Persist the acknowledgement and advance its descendants in ONE write before sync removes anything.
        val updated = current.map { item ->
            when {
                item.clientMutationId == completedMutationId && acknowledgement != null ->
                    item.copy(acknowledgement = acknowledgement)
                item.mutationType == "WANT_MUTATE" && completedMutationId in item.payloadJson ->
                    resolveAppliedWantDependency(item, mapOf(completedMutationId to result))
                else -> item
            }
        }
        if (updated != current) write(updated)
        wantReceipts[completedMutationId] = result
        if (wantReceipts.size > MAX_PENDING_MUTATIONS) wantReceipts.remove(wantReceipts.keys.first())
    }

    /** In-memory acknowledgements also cover Undo queued just after a sync completed. */
    suspend fun appliedWantReceipts(): Map<String, WantMutationResultDto> = mutex.withLock {
        wantReceipts + read().mapNotNull { item -> item.acknowledgement?.let { it.operationId to it.result } }.toMap()
    }

    suspend fun acknowledgedWantChanges(): List<AcknowledgedWant> = mutex.withLock { read().mapNotNull { it.acknowledgement } }

    /** Retire only acknowledged rows observed before the GET, once the new cache is durable. */
    suspend fun confirmWantRefresh(ids: Set<String>) = mutex.withLock {
        val current = read()
        val next = current.filterNot { it.acknowledgement != null && it.clientMutationId in ids }
        if (next != current) write(next)
    }

    suspend fun clearWantAcknowledgements() = mutex.withLock {
        val current = read()
        val next = current.filter { it.acknowledgement == null }
        if (next != current) write(next)
        wantReceipts.clear()
    }

    private fun wantCommand(item: PendingMutation): WantMutationPayload? =
        if (item.mutationType == "WANT_MUTATE") {
            runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation }.getOrNull()
        } else null

    private fun resolveAppliedWantDependency(item: PendingMutation, receipts: Map<String, WantMutationResultDto> = wantReceipts): PendingMutation {
        if (item.mutationType != "WANT_MUTATE" || item.state != MutationState.PENDING || item.acknowledgement != null) return item
        val env = runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson) }.getOrNull()
            ?: return item
        val command = env.wantMutation
        val dependency = command.dependsOnMutationId ?: return item
        val receipt = receipts[dependency] ?: cachedById[dependency]?.acknowledgement?.result ?: return item
        val next = command.copy(
            expectedIntentRevision = receipt.intentRevision,
            dependsOnMutationId = null,
            undoContext = if (command.action == WantAction.UNDO) receipt.undoContext else null,
        )
        return item.copy(payloadJson = json.encodeToString(WantMutationEnvelope.serializer(), WantMutationEnvelope(next)))
    }

    /** Account erasure only: removes the whole stored queue, also one that cannot be read and acknowledged entries. */
    suspend fun clear() = mutex.withLock {
        settings.remove(storageKey)
        cachedRaw = null
        cachedItems = emptyList()
        cachedById = emptyMap()
        wantReceipts.clear()
    }

    private fun read(): List<PendingMutation> {
        val raw = settings.getStringOrNull(storageKey)
        if (raw == cachedRaw) return cachedItems
        val stored = raw?.let { decodePendingMutations(it, json) }.orEmpty()
        var droppedAuto = false
        val decoded = stored.mapNotNull { item ->
            if (!item.payloadJson.startsWith(AutoVisitPayloadCipher.ENVELOPE_PREFIX)) {
                item
            } else if (!autoVisitCipher.isAvailable) {
                // Caller lacks a hardware cipher (e.g. non-UI tool/test); preserve ciphertext untouched rather than dropping.
                item
            } else {
                val plain = autoVisitCipher.decrypt(item.payloadJson)
                if (plain == null) {
                    // Key lost or ciphertext tampered: drop ONLY the auto-visit item; preserve manual edits.
                    droppedAuto = true
                    null
                } else {
                    item.copy(payloadJson = plain)
                }
            }
        }
        if (droppedAuto) {
            write(decoded)
            return decoded
        }
        cachedRaw = raw
        cachedItems = decoded
        cachedById = decoded.associateBy { it.clientMutationId }
        return decoded
    }

    private fun write(items: List<PendingMutation>) {
        val persisted = if (autoVisitCipher.isAvailable) {
            items.map { item ->
                if (streamOf(item) == MutationStream.AUTO_VISIT &&
                    !item.payloadJson.startsWith(AutoVisitPayloadCipher.ENVELOPE_PREFIX)
                ) {
                    val sealed = autoVisitCipher.encrypt(item.payloadJson)
                        ?: error("Failed to encrypt AUTO_VISIT payload")
                    item.copy(payloadJson = sealed)
                } else {
                    item
                }
            }
        } else {
            items
        }
        val raw = json.encodeToString(ListSerializer(PendingMutation.serializer()), persisted)
        settings.putString(storageKey, raw)
        cachedRaw = raw
        cachedItems = items
        cachedById = items.associateBy { it.clientMutationId }
        _changes.value++
    }

    /** A fresh stable id for a form that may be queued several times while it is edited (see [upsertPending]). */
    fun newClientMutationId(): String = randomUuid()

    private fun randomUuid(): String {
        val hex = "0123456789abcdef"
        val chars = CharArray(36) { '0' }
        for (index in intArrayOf(8, 13, 18, 23)) chars[index] = '-'
        for (index in chars.indices) {
            if (chars[index] == '-') continue
            chars[index] = hex[Random.nextInt(hex.length)]
        }
        chars[14] = '4'
        chars[19] = hex[(Random.nextInt(4) + 8)]
        return chars.concatToString()
    }

    private companion object {
        val processMutex = Mutex()
        val activeSends = mutableSetOf<Pair<String, String>>()
    }
}

internal const val MAX_PENDING_MUTATIONS = 10_000

internal fun requirePendingQueueCapacity(currentCount: Int, maximum: Int = MAX_PENDING_MUTATIONS) {
    require(currentCount >= 0 && maximum > 0) { "Offline queue capacity values are invalid" }
    require(currentCount < maximum) { "The offline edit queue is full. Sync or resolve pending edits before recording more data." }
}

internal fun decodePendingMutations(raw: String, json: Json): List<PendingMutation> = try {
    json.decodeFromString(ListSerializer(PendingMutation.serializer()), raw)
} catch (error: Exception) {
    // Fail closed: silently returning an empty queue would make the next write overwrite
    // locally queued travel edits. Keep the original value untouched for recovery.
    throw IllegalStateException(
        "The offline queue is unreadable. Local edits were left untouched; export/recover the stored queue before continuing.",
        error
    )
}

sealed interface MutationSendResult {
    data object Applied : MutationSendResult
    data object AppliedNewActualManualFlight : MutationSendResult
    data class Conflict(val message: String) : MutationSendResult
    data class RetryableFailure(val message: String) : MutationSendResult
    /** Not acceptable yet: this stream waits for a later sync while every other stream continues. */
    data class Deferred(val message: String) : MutationSendResult
    /** The server refused automatic evidence. It is dropped without an award; there is no user edit to resolve. */
    data class Discarded(val message: String) : MutationSendResult
}

fun interface MutationTransport {
    suspend fun send(mutation: PendingMutation): MutationSendResult
}

/** [discarded] counts refused automatic receipts: their optimistic projection must be recomputed. */
data class SyncSummary(val applied: Int, val conflicts: Int, val remaining: Int, val confirmedExplicitManualFlight: Boolean = false, val discarded: Int = 0)

/**
 * Per-stream FIFO sync (see [MutationStream]). Inside a stream it stops at the first conflict or transient
 * failure and never drops a rejected item, so later edits cannot leapfrog a missing mutation. Other streams
 * keep syncing past a conflict; a transient failure (usually the network) stops the whole run.
 */
class OfflineSyncEngine(private val outbox: PendingMutationStore, private val transport: MutationTransport) {
    private val syncMutex = Mutex()

    suspend fun syncOnce(explicitManualFlightId: String? = null): SyncSummary = syncMutex.withLock {
        var confirmedExplicitManualFlight = false
        var applied = 0
        var conflicts = 0
        var discarded = 0
        val blocked = mutableSetOf<MutationStream>()
        for (mutation in outbox.pending()) {
            val stream = streamOf(mutation)
            if (stream in blocked) continue
            val current = outbox.pendingById(mutation.clientMutationId) ?: continue
            if (current.state == MutationState.CONFLICT ||
                (current.mutationType == QueuedPastTrips.MUTATION_TYPE && OfflineTripDraft.isEditing(current.clientMutationId))
            ) {
                blocked += stream
                continue
            }
            // Cancellation of a prior account must never start another transport call.
            currentCoroutineContext().ensureActive()
            if (!outbox.tryBeginSend(current)) { blocked += stream; continue }
            try {
                currentCoroutineContext().ensureActive()
                when (val result = transport.send(current)) {
                    MutationSendResult.Applied -> { outbox.remove(current.clientMutationId); applied++ }
                    MutationSendResult.AppliedNewActualManualFlight -> {
                        outbox.remove(current.clientMutationId)
                        applied++
                        if (current.clientMutationId == explicitManualFlightId && current.mutationType == "FLIGHT_MANUAL_CREATE") {
                            confirmedExplicitManualFlight = true
                        }
                    }
                    is MutationSendResult.Conflict -> {
                        outbox.markConflict(current.clientMutationId, result.message)
                        conflicts++
                        blocked += stream
                    }
                    is MutationSendResult.Discarded -> { outbox.remove(current.clientMutationId); discarded++ }
                    is MutationSendResult.Deferred -> blocked += stream
                    is MutationSendResult.RetryableFailure -> break
                }
            } finally {
                withContext(NonCancellable) { outbox.endSend(current.clientMutationId) }
            }
        }
        SyncSummary(applied, conflicts, outbox.pending().size, confirmedExplicitManualFlight = confirmedExplicitManualFlight, discarded = discarded)
    }
}

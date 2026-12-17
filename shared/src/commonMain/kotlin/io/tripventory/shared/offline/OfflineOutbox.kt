package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.api.WantUndoContextDto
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
    val conflictMessage: String? = null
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
    suspend fun remove(clientMutationId: String)
    suspend fun markConflict(clientMutationId: String, message: String)
}

/** A canonical acknowledgement not yet covered by a successful Explore GET. */
data class AcknowledgedWant(
    val operationId: String,
    val baseRevision: String,
    val result: WantMutationResultDto,
    val deletedEpisodeId: String? = null,
)

class OfflineOutbox(
    private val settings: Settings = Settings(),
    namespace: String = "local"
) : PendingMutationStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    // Session-local acknowledgements; only queued undo commands persist their context.
    private val wantReceipts = LinkedHashMap<String, WantMutationResultDto>()
    private val acknowledgedWants = LinkedHashMap<String, AcknowledgedWant>()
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

    /** Enqueue independent edits in one durable write; capacity failure leaves the entire batch untouched. */
    suspend fun enqueueBatch(items: List<PendingMutation>): List<PendingMutation> = mutex.withLock {
        if (items.isEmpty()) return@withLock emptyList()
        val current = read()
        require(items.map { it.clientMutationId }.toSet().size == items.size)
        val byId = current.associateBy { it.clientMutationId }
        val added = items.filterNot { it.clientMutationId in byId }.map(::resolveAppliedWantDependency)
        require(current.size + added.size <= MAX_PENDING_MUTATIONS) { "The offline edit queue is full." }
        val blocked = current.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
        require(added.none { streamOf(it) in blocked }) { "Resolve the pending conflict before editing." }
        if (added.isNotEmpty()) write(current + added)
        val all = byId + added.associateBy { it.clientMutationId }
        items.map { all.getValue(it.clientMutationId) }
    }

    /**
     * Keeps one queued command per [clientMutationId] while a form is still being edited: a still-pending
     * item gets the newest payload (so autosave never queues the same trip twice). A conflicted item is
     * never overwritten; callers must not reuse the id of an item that already left the queue (the server
     * would replay the old result and drop the new payload), see `queuePastTripOffline`.
     */
    suspend fun upsertPending(
        clientMutationId: String, mutationType: String, payloadJson: String, createdAtEpochMillis: Long
    ): PendingMutation = mutex.withLock {
        val current = read()
        val existing = current.firstOrNull { it.clientMutationId == clientMutationId }
        if (existing == null) {
            requirePendingQueueCapacity(current.size)
            val item = PendingMutation(clientMutationId, mutationType, payloadJson, null, createdAtEpochMillis)
            write(current + item)
            return@withLock item
        }
        require(existing.state == MutationState.PENDING && existing.mutationType == mutationType) { "Queued mutation can no longer be replaced" }
        val replaced = existing.copy(payloadJson = payloadJson)
        write(current.map { if (it.clientMutationId == clientMutationId) replaced else it })
        replaced
    }

    override suspend fun pending(): List<PendingMutation> = mutex.withLock { read() }

    override suspend fun remove(clientMutationId: String) = mutex.withLock {
        write(read().filterNot { it.clientMutationId == clientMutationId })
    }

    override suspend fun markConflict(clientMutationId: String, message: String) = mutex.withLock {
        write(read().map {
            if (it.clientMutationId == clientMutationId) it.copy(state = MutationState.CONFLICT, conflictMessage = message)
            else it
        })
    }

    /** Explicit user resolution: discard a mutation or replace it with a freshly reviewed payload/version. */
    suspend fun discard(clientMutationId: String) = mutex.withLock {
        val current = read()
        // Discard the explicitly rejected operation and its exact, now meaningless Undo.
        // Leave other user edits intact: their own conflict requires an explicit decision.
        val removed = linkedSetOf(clientMutationId)
        for (item in current) {
            val command = wantCommand(item) ?: continue
            if (command.action == WantAction.UNDO && command.episodeId in removed) removed.add(item.clientMutationId)
        }
        write(current.filterNot { it.clientMutationId in removed })
        removed.forEach { wantReceipts.remove(it); acknowledgedWants.remove(it) }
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
    ) = mutex.withLock {
        val result = WantMutationResultDto(newIntentRevision, undoContext, appliedIntent)
        wantReceipts[completedMutationId] = result
        if (wantReceipts.size > MAX_PENDING_MUTATIONS) wantReceipts.remove(wantReceipts.keys.first())
        val current = read()
        val original = current.firstOrNull { it.clientMutationId == completedMutationId }?.let(::wantCommand)
        if (appliedIntent != null && original != null) {
            acknowledgedWants[completedMutationId] = AcknowledgedWant(
                completedMutationId, original.expectedIntentRevision, result,
                original.episodeId.takeIf { original.action == WantAction.DELETE_HISTORY },
            )
        }
        val updated = current.map { item ->
            if (item.mutationType == "WANT_MUTATE" && completedMutationId in item.payloadJson) resolveAppliedWantDependency(item) else item
        }
        if (updated != current) write(updated)
    }

    /** In-memory acknowledgements also cover Undo queued just after a sync completed. */
    suspend fun appliedWantReceipts(): Map<String, WantMutationResultDto> = mutex.withLock { wantReceipts.toMap() }

    suspend fun acknowledgedWantChanges(): List<AcknowledgedWant> = mutex.withLock { acknowledgedWants.values.toList() }

    /** Retire only acknowledgements observed before the successful GET started. */
    suspend fun confirmWantRefresh(ids: Set<String>) = mutex.withLock { ids.forEach { acknowledgedWants.remove(it) } }

    private fun wantCommand(item: PendingMutation): WantMutationPayload? =
        if (item.mutationType == "WANT_MUTATE") {
            runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation }.getOrNull()
        } else null

    private fun resolveAppliedWantDependency(item: PendingMutation): PendingMutation {
        if (item.mutationType != "WANT_MUTATE" || item.state != MutationState.PENDING) return item
        val env = runCatching { json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson) }.getOrNull()
            ?: return item
        val command = env.wantMutation
        val dependency = command.dependsOnMutationId ?: return item
        val receipt = wantReceipts[dependency] ?: return item
        val next = command.copy(
            expectedIntentRevision = receipt.intentRevision,
            dependsOnMutationId = null,
            undoContext = if (command.action == WantAction.UNDO) receipt.undoContext else null,
        )
        return item.copy(payloadJson = json.encodeToString(WantMutationEnvelope.serializer(), WantMutationEnvelope(next)))
    }

    private fun read(): List<PendingMutation> {
        val raw = settings.getStringOrNull(storageKey)
        if (raw == cachedRaw) return cachedItems
        val decoded = raw?.let { decodePendingMutations(it, json) }.orEmpty()
        cachedRaw = raw
        cachedItems = decoded
        return decoded
    }

    private fun write(items: List<PendingMutation>) {
        val raw = json.encodeToString(ListSerializer(PendingMutation.serializer()), items)
        settings.putString(storageKey, raw)
        cachedRaw = raw
        cachedItems = items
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
    data class Conflict(val message: String) : MutationSendResult
    data class RetryableFailure(val message: String) : MutationSendResult
}

fun interface MutationTransport {
    suspend fun send(mutation: PendingMutation): MutationSendResult
}

data class SyncSummary(val applied: Int, val conflicts: Int, val remaining: Int)

/**
 * Per-stream FIFO sync (see [MutationStream]). Inside a stream it stops at the first conflict or transient
 * failure and never drops a rejected item, so later edits cannot leapfrog a missing mutation. Other streams
 * keep syncing past a conflict; a transient failure (usually the network) stops the whole run.
 */
class OfflineSyncEngine(private val outbox: PendingMutationStore, private val transport: MutationTransport) {
    private val syncMutex = Mutex()

    suspend fun syncOnce(): SyncSummary = syncMutex.withLock {
        var applied = 0
        var conflicts = 0
        val blocked = mutableSetOf<MutationStream>()
        for (mutation in outbox.pending()) {
            val stream = streamOf(mutation)
            if (stream in blocked) continue
            val current = outbox.pending().firstOrNull { it.clientMutationId == mutation.clientMutationId } ?: continue
            if (current.state == MutationState.CONFLICT) { blocked += stream; continue }
            when (val result = transport.send(current)) {
                MutationSendResult.Applied -> { outbox.remove(current.clientMutationId); applied++ }
                is MutationSendResult.Conflict -> {
                    outbox.markConflict(current.clientMutationId, result.message)
                    conflicts++
                    blocked += stream
                }
                is MutationSendResult.RetryableFailure -> break
            }
        }
        SyncSummary(applied, conflicts, outbox.pending().size)
    }
}

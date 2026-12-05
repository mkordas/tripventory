package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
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
        require(
            mutationType in setOf(
                "FLIGHT_SELECT",
                "FLIGHT_MANUAL_CREATE",
                "FLIGHT_MANUAL_CORRECTION",
                "VISIT_CREATE",
                "ROAD_TRIP_TRACK_APPEND",
                "COUNTRY_PREFERENCES_UPDATE"
            )
        ) { "Mutation type is not supported offline" }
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

class OfflineOutbox(
    private val settings: Settings = Settings(),
    namespace: String = "local"
) : PendingMutationStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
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
        val item = PendingMutation(clientMutationId, mutationType, payloadJson, baseVersion, createdAtEpochMillis)
        write(current + item)
        item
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
    suspend fun discard(clientMutationId: String) = remove(clientMutationId)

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

    private fun read(): List<PendingMutation> {
        val raw = settings.getStringOrNull(storageKey) ?: return emptyList()
        return decodePendingMutations(raw, json)
    }

    private fun write(items: List<PendingMutation>) {
        settings.putString(storageKey, json.encodeToString(ListSerializer(PendingMutation.serializer()), items))
    }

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

/** FIFO sync. It stops on the first transport failure and never drops a rejected or conflicting item. */
class OfflineSyncEngine(private val outbox: PendingMutationStore, private val transport: MutationTransport) {
    suspend fun syncOnce(): SyncSummary {
        var applied = 0
        var conflicts = 0
        // Mutations are causally ordered (GPS sequence numbers are one example). Stop at the
        // first conflict or transient failure so later edits cannot leapfrog a missing mutation.
        for (mutation in outbox.pending()) {
            if (mutation.state == MutationState.CONFLICT) break
            when (val result = transport.send(mutation)) {
                MutationSendResult.Applied -> { outbox.remove(mutation.clientMutationId); applied++ }
                is MutationSendResult.Conflict -> {
                    outbox.markConflict(mutation.clientMutationId, result.message)
                    conflicts++
                    break
                }
                is MutationSendResult.RetryableFailure -> break
            }
        }
        val remaining = outbox.pending().size
        return SyncSummary(applied, conflicts, remaining)
    }
}

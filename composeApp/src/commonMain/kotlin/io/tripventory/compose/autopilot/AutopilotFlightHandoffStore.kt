package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationSample
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class FlightHandoffPhase {
    PENDING_SEND,
    REMOTE_COMMITTED,
    LOCAL_MOVED,
    RESUMING
}

@Serializable
data class StoredHandoffFix(
    val discontinuity: Boolean = false,
    val clientSampleId: String? = null,
    val recordedAt: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Double? = null,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null,
    val ageMillis: Long? = null,
    val isMock: Boolean = false
) {
    fun toDeviceSample(): DeviceLocationSample? {
        if (discontinuity) return null
        val id = clientSampleId ?: return null
        val ts = recordedAt ?: return null
        val lat = latitude ?: return null
        val lon = longitude ?: return null
        val acc = accuracyMeters ?: return null
        return DeviceLocationSample(
            clientSampleId = id,
            recordedAt = ts,
            latitude = lat,
            longitude = lon,
            accuracyMeters = acc,
            altitudeMeters = altitudeMeters,
            speedMetersPerSecond = speedMetersPerSecond,
            headingDegrees = headingDegrees,
            ageMillis = ageMillis,
            isMock = isMock
        )
    }

    companion object {
        fun from(sample: DeviceLocationSample?): StoredHandoffFix = if (sample == null) {
            StoredHandoffFix(discontinuity = true)
        } else {
            StoredHandoffFix(
                discontinuity = false,
                clientSampleId = sample.clientSampleId,
                recordedAt = sample.recordedAt,
                latitude = sample.latitude,
                longitude = sample.longitude,
                accuracyMeters = sample.accuracyMeters,
                altitudeMeters = sample.altitudeMeters,
                speedMetersPerSecond = sample.speedMetersPerSecond,
                headingDegrees = sample.headingDegrees,
                ageMillis = sample.ageMillis,
                isMock = sample.isMock
            )
        }
    }
}

@Serializable
data class PendingFlightHandoffState(
    val accountId: String,
    val sourceTripId: String,
    val request: FlightSplitRequestDto,
    val phase: FlightHandoffPhase = FlightHandoffPhase.PENDING_SEND,
    val localOnly: Boolean = false,
    val resolvedNextTripId: String? = null,
    val nextTripTitle: String? = null,
    val startedAtMs: Long,
    val bufferedFixes: List<StoredHandoffFix> = emptyList()
)

@Serializable
private data class HandoffIndexEnvelope(
    val sourceTripIds: Set<String> = emptySet()
)

/**
 * Durable, mutex-serialized, crash-safe store for Smart Flight Split handoffs (v4 §3 / N02 / G04).
 */
class AutopilotFlightHandoffStore(
    private val storage: OfflineCacheStorage?,
    private val accountNamespace: String
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val indexKey = "autopilot.flightHandoff.index.$accountNamespace"
    private val entryPrefix = "autopilot.flightHandoff.$accountNamespace."

    fun load(sourceTripId: String): PendingFlightHandoffState? {
        val raw = storage?.getStringOrNull(entryKey(sourceTripId)) ?: return null
        val state = runCatching { json.decodeFromString<PendingFlightHandoffState>(raw) }.getOrNull() ?: return null
        return state.takeIf { it.accountId == accountNamespace && it.sourceTripId == sourceTripId }
    }

    fun pendingForAccount(): List<PendingFlightHandoffState> =
        loadIndex().mapNotNull { load(it) }.sortedBy { it.startedAtMs }

    suspend fun begin(
        sourceTripId: String,
        request: FlightSplitRequestDto,
        localOnly: Boolean,
        startedAtMs: Long
    ): PendingFlightHandoffState = mutex.withLock {
        val existing = load(sourceTripId)
        if (existing != null) {
            check(
                existing.request.clientMutationId == request.clientMutationId &&
                    existing.request.flightSegmentId == request.flightSegmentId &&
                    existing.request.finishAtEpochMillis == request.finishAtEpochMillis
            ) { "Conflicting pending flight handoff for trip $sourceTripId" }
            return@withLock existing
        }
        val state = PendingFlightHandoffState(
            accountId = accountNamespace,
            sourceTripId = sourceTripId,
            request = request,
            phase = FlightHandoffPhase.PENDING_SEND,
            localOnly = localOnly,
            nextTripTitle = request.nextTripTitle,
            startedAtMs = startedAtMs
        )
        writeVerified(state)
        state
    }

    suspend fun appendBufferedFix(sourceTripId: String, sample: DeviceLocationSample?): PendingFlightHandoffState? = mutex.withLock {
        val cur = load(sourceTripId) ?: return@withLock null
        val incoming = StoredHandoffFix.from(sample)
        if (!incoming.discontinuity && incoming.clientSampleId != null &&
            cur.bufferedFixes.any { it.clientSampleId == incoming.clientSampleId }
        ) {
            return@withLock cur
        }
        if (incoming.discontinuity && cur.bufferedFixes.lastOrNull()?.discontinuity == true) {
            return@withLock cur
        }
        val updated = cur.copy(bufferedFixes = cur.bufferedFixes + incoming)
        writeVerified(updated)
        updated
    }

    suspend fun markRemoteCommitted(
        sourceTripId: String,
        nextTripId: String?,
        localOnly: Boolean
    ): PendingFlightHandoffState? = mutex.withLock {
        val cur = load(sourceTripId) ?: return@withLock null
        val nextPhase = if (cur.phase == FlightHandoffPhase.LOCAL_MOVED || cur.phase == FlightHandoffPhase.RESUMING) {
            cur.phase
        } else {
            FlightHandoffPhase.REMOTE_COMMITTED
        }
        val updated = cur.copy(
            phase = nextPhase,
            resolvedNextTripId = nextTripId ?: cur.resolvedNextTripId,
            localOnly = cur.localOnly || localOnly
        )
        writeVerified(updated)
        updated
    }

    suspend fun markLocalMoved(sourceTripId: String, nextTripId: String?): PendingFlightHandoffState? = mutex.withLock {
        val cur = load(sourceTripId) ?: return@withLock null
        val updated = cur.copy(
            phase = FlightHandoffPhase.LOCAL_MOVED,
            resolvedNextTripId = nextTripId ?: cur.resolvedNextTripId
        )
        writeVerified(updated)
        updated
    }

    suspend fun markResuming(sourceTripId: String): PendingFlightHandoffState? = mutex.withLock {
        val cur = load(sourceTripId) ?: return@withLock null
        val updated = cur.copy(phase = FlightHandoffPhase.RESUMING)
        writeVerified(updated)
        updated
    }

    suspend fun clear(sourceTripId: String) = mutex.withLock {
        val store = storage ?: return@withLock
        store.remove(entryKey(sourceTripId))
        val updatedIds = loadIndex() - sourceTripId
        if (updatedIds.isEmpty()) {
            store.remove(indexKey)
            store.awaitPersistence()
        } else {
            val encoded = json.encodeToString(HandoffIndexEnvelope(updatedIds))
            store.putString(indexKey, encoded)
            persistAndVerify(store, indexKey, encoded)
            store.awaitPersistence()
        }
    }

    suspend fun clearAllForAccount() = mutex.withLock {
        val store = storage ?: return@withLock
        loadIndex().forEach { store.remove(entryKey(it)) }
        store.remove(indexKey)
        store.awaitPersistence()
    }

    private suspend fun writeVerified(state: PendingFlightHandoffState) {
        val store = checkNotNull(storage) { "Durable storage required for flight handoff" }
        val key = entryKey(state.sourceTripId)
        val encoded = json.encodeToString(state)
        store.putString(key, encoded)
        persistAndVerify(store, key, encoded)
        val ids = loadIndex() + state.sourceTripId
        val idxEncoded = json.encodeToString(HandoffIndexEnvelope(ids))
        store.putString(indexKey, idxEncoded)
        persistAndVerify(store, indexKey, idxEncoded)
    }

    private suspend fun persistAndVerify(store: OfflineCacheStorage, key: String, expected: String) {
        when (store.awaitPersistenceFor(setOf(key))) {
            false -> error("Flight handoff persistence failed for $key")
            null -> store.awaitPersistence()
            true -> Unit
        }
        check(store.getPrimaryStringOrNull(key) == expected) { "Flight handoff read-back mismatch for $key" }
    }

    private fun entryKey(sourceTripId: String): String = "$entryPrefix$sourceTripId"

    private fun loadIndex(): Set<String> {
        val raw = storage?.getStringOrNull(indexKey) ?: return emptySet()
        return runCatching { json.decodeFromString<HandoffIndexEnvelope>(raw).sourceTripIds }.getOrDefault(emptySet())
    }
}

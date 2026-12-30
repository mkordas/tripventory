package io.tripventory.compose.autopilot

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.autopilot.AutopilotGeo
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.AutopilotSha256
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Chunked durable local-only track store (R02 / AP01 / AP03 / AP18).
 *
 * Guarantees:
 * - O(1) append cost per sample: writes ONLY the current open chunk (<= 500 samples) + tiny manifest.
 * - Full-resolution durability past 2,000, 10,000, and 100,000+ samples while keeping live RAM bounded.
 * - Per-chunk SHA-256 integrity envelope so a corrupt tail write never destroys sealed prior chunks.
 * - Deduplicates samples by `sampleId` and `sequenceNo`.
 * - Durable local trip index so `loadInitial()` / `openCockpit()` / `finish()` never drop local-only trips
 *   when `roadTripApi.list()` does not know about them.
 * - Automatically reads & migrates legacy `tripventory.autopilot.local_track.v1.*` entries.
 */
@Serializable
data class LocalTrackManifest(
    val tripId: String,
    val activityId: String = "local-act-$tripId",
    val title: String = "Local recording",
    val travelMode: String = "CAR",
    val startedAt: String? = null,
    val endedAt: String? = null,
    val status: String = "RECORDING",
    val localOnly: Boolean = true,
    val chunkCount: Int = 0,
    val sampleCount: Long = 0L,
    val lastSequenceNo: Long = -1L,
    val distanceMeters: Double = 0.0,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastUpdatedAtMs: Long = 0L,
    val rowVersion: Long = 1L
) {
    fun toRoadTripDto(): RoadTripDto = RoadTripDto(
        id = tripId,
        activityId = activityId,
        title = title,
        captureMode = "GPS_RECORDING",
        status = status,
        startedAt = startedAt,
        endedAt = endedAt,
        rowVersion = rowVersion,
        createdAt = startedAt ?: "",
        trackPointCount = sampleCount,
        lastSequenceNo = lastSequenceNo.takeIf { it >= 0L },
        travelMode = travelMode,
        distanceKm = kotlin.math.round((distanceMeters / 1000.0) * 100.0) / 100.0
    )
}

@Serializable
private data class LocalTrackIndexEnvelope(
    val manifests: Map<String, LocalTrackManifest> = emptyMap()
)

@Serializable
private data class LocalTrackChunkEnvelope(
    val chunkIndex: Int,
    val sha256: String,
    val samples: List<AutopilotSample>
)

@Serializable
private data class LegacyStoredLocalTrack(
    val tripId: String,
    val localOnly: Boolean,
    val samples: List<AutopilotSample> = emptyList(),
    val completedSegments: List<AutopilotSegment> = emptyList()
)

class AutopilotLocalTrackStore(
    private val storage: OfflineCacheStorage?,
    private val accountId: String = "local",
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val indexKey = "tripventory.autopilot.track_index.v2.$accountId"
    private val chunkPrefix = "tripventory.autopilot.track_chunk.v2.$accountId."
    private val segPrefix = "tripventory.autopilot.track_segs.v2.$accountId."
    private val discontinuityPrefix = "tripventory.autopilot.track_break.v1.$accountId."
    private val pendingBreaks = mutableSetOf<String>()
    private val markerRevisions = mutableMapOf<String, Long>()
    // Never overwrite an uncertain manifest/chunk after an asynchronous failure. Reopen storage first.
    private var unverifiedWrite = false
    private val legacyPrefix = "tripventory.autopilot.local_track.v1.$accountId."

    private var manifests: MutableMap<String, LocalTrackManifest> = loadIndex().toMutableMap()
    private var cachedTripId: String? = null
    private var cachedChunkIndex: Int = -1
    private var cachedChunkSamples: MutableList<AutopilotSample> = mutableListOf()
    private var cachedChunkIds: MutableSet<String> = mutableSetOf()
    private var cachedChunkSeqs: MutableSet<Long> = mutableSetOf()

    fun listManifests(): List<LocalTrackManifest> {
        refreshIndexFromStorageIfEmpty()
        return manifests.values.sortedByDescending { it.lastUpdatedAtMs }
    }

    fun listLocalTrips(): List<RoadTripDto> = listManifests().map { it.toRoadTripDto() }

    fun getManifest(tripId: String): LocalTrackManifest? {
        refreshIndexFromStorageIfEmpty()
        return manifests[tripId] ?: migrateLegacyIfPresent(tripId)
    }

    fun ensureTripRegistered(trip: RoadTripDto, localOnly: Boolean, nowMs: Long) {
        val existing = manifests[trip.id]
        val updated = if (existing == null) {
            LocalTrackManifest(
                tripId = trip.id,
                activityId = trip.activityId,
                title = trip.title.ifBlank { "Local recording" },
                travelMode = trip.travelMode,
                startedAt = trip.startedAt ?: trip.createdAt.takeIf { it.isNotBlank() },
                endedAt = trip.endedAt,
                status = trip.status,
                localOnly = localOnly,
                lastUpdatedAtMs = nowMs
            )
        } else {
            existing.copy(
                title = trip.title.ifBlank { existing.title },
                localOnly = existing.localOnly || localOnly,
                status = trip.status,
                endedAt = trip.endedAt ?: existing.endedAt,
                lastUpdatedAtMs = nowMs
            )
        }
        manifests[trip.id] = updated
        persistIndex()
    }

    fun markLocalOnly(tripId: String, nowMs: Long) {
        val cur = manifests[tripId] ?: LocalTrackManifest(tripId = tripId, localOnly = true, lastUpdatedAtMs = nowMs)
        manifests[tripId] = cur.copy(localOnly = true, lastUpdatedAtMs = nowMs)
        persistIndex()
    }

    /** Only an opaque boolean is stored, never the protected sample or interruption time. */
    fun markDiscontinuity(tripId: String) {
        pendingBreaks.add(tripId)
        markerRevisions[tripId] = (markerRevisions[tripId] ?: 0L) + 1L
        storage?.putString(discontinuityPrefix + tripId, "1")
    }

    fun hasPendingDiscontinuity(tripId: String): Boolean =
        tripId in pendingBreaks || storage?.getStringOrNull(discontinuityPrefix + tripId) == "1"

    /**
     * The pending bit is removed only after a public sample bearing the break and its manifest
     * have both been durably written. A crash before removal conservatively repeats a break.
     * Earlier in-flight or duplicate samples must never consume the pending bit.
     */
    suspend fun appendSampleAfterDiscontinuity(
        trip: RoadTripDto, sample: AutopilotSample, localOnly: Boolean, nowMs: Long,
        eligibleToConsume: Boolean
    ): AutopilotSample? {
        val revision = markerRevisions[trip.id]
        val consume = eligibleToConsume && hasPendingDiscontinuity(trip.id)
        val publicSample = sample.copy(discontinuityBefore = sample.discontinuityBefore || consume)
        check(!unverifiedWrite) { "Local track storage must be reopened after an unverified write" }
        try {
            if (!appendSample(trip, publicSample, localOnly, nowMs)) return null
            val store = storage
            if (store != null) {
                val expected = mapOf(
                    chunkKey(trip.id, cachedChunkIndex) to encodeChunk(cachedChunkIndex, cachedChunkSamples),
                    indexKey to json.encodeToString(LocalTrackIndexEnvelope(manifests.toMap()))
                )
                // The fence confirms completion, while primary-only readback detects failed writes
                // (IndexedDB drops failed values; legacy copies cannot prove this attempt).
                val receipt = store.awaitPersistenceFor(expected.keys) ?: run { store.awaitPersistence(); true }
                check(receipt && expected.all { (key, bytes) -> store.getPrimaryStringOrNull(key) == bytes }) {
                    "Local track sample or manifest could not be verified"
                }
            }
        } catch (failure: Exception) {
            unverifiedWrite = true
            throw failure
        }
        if (consume && markerRevisions[trip.id] == revision) {
            storage?.remove(discontinuityPrefix + trip.id)
            pendingBreaks.remove(trip.id)
        }
        return publicSample
    }

    /**
     * O(1) durable append of one sample. Writes ONLY the current open chunk + tiny manifest.
     * Returns true when newly appended, false when deduplicated.
     */
    fun appendSample(trip: RoadTripDto, sample: AutopilotSample, localOnly: Boolean, nowMs: Long): Boolean {
        check(!unverifiedWrite) { "Local track storage must be reopened after an unverified write" }
        val store = storage ?: return true
        val manifest = manifests[trip.id] ?: migrateLegacyIfPresent(trip.id) ?: LocalTrackManifest(
            tripId = trip.id,
            activityId = trip.activityId,
            title = trip.title.ifBlank { "Local recording" },
            travelMode = trip.travelMode,
            startedAt = trip.startedAt ?: trip.createdAt.takeIf { it.isNotBlank() },
            status = trip.status,
            localOnly = localOnly,
            lastUpdatedAtMs = nowMs
        )

        ensureOpenChunkLoaded(trip.id, manifest.chunkCount)
        // Deduplicate against open chunk (and monotonicity guard against already sealed samples).
        if (sample.sampleId in cachedChunkIds || sample.sequenceNo in cachedChunkSeqs) return false
        if (manifest.lastSequenceNo >= 0L && sample.sequenceNo <= manifest.lastSequenceNo && cachedChunkSamples.size >= chunkSize) {
            return false
        }

        // Roll to a new chunk once open chunk reaches chunkSize.
        if (cachedChunkSamples.size >= chunkSize) {
            cachedChunkIndex += 1
            cachedChunkSamples = mutableListOf()
            cachedChunkIds = mutableSetOf()
            cachedChunkSeqs = mutableSetOf()
        } else if (cachedChunkIndex < 0) {
            cachedChunkIndex = 0
        }

        cachedChunkSamples.add(sample)
        cachedChunkIds.add(sample.sampleId)
        cachedChunkSeqs.add(sample.sequenceNo)

        val chunkBytes = encodeChunk(cachedChunkIndex, cachedChunkSamples)
        store.putString(chunkKey(trip.id, cachedChunkIndex), chunkBytes)

        val addedDist = if (!sample.discontinuityBefore && manifest.lastLat != null && manifest.lastLon != null) {
            AutopilotGeo.distanceMeters(manifest.lastLat, manifest.lastLon, sample.latitude, sample.longitude)
                .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        } else 0.0

        val nextManifest = manifest.copy(
            title = trip.title.ifBlank { manifest.title },
            localOnly = manifest.localOnly || localOnly,
            chunkCount = maxOf(manifest.chunkCount, cachedChunkIndex + 1),
            sampleCount = manifest.sampleCount + 1L,
            lastSequenceNo = maxOf(manifest.lastSequenceNo, sample.sequenceNo),
            distanceMeters = manifest.distanceMeters + addedDist,
            lastLat = sample.latitude,
            lastLon = sample.longitude,
            lastUpdatedAtMs = nowMs,
            rowVersion = manifest.rowVersion + 1L
        )
        manifests[trip.id] = nextManifest
        persistIndex()
        return true
    }

    /**
     * Batch append (used for migration and bulk tests) that writes each chunk only once.
     */
    fun appendSamplesBatch(trip: RoadTripDto, samples: List<AutopilotSample>, localOnly: Boolean, nowMs: Long) {
        if (samples.isEmpty()) return
        check(!unverifiedWrite) { "Local track storage must be reopened after an unverified write" }
        val store = storage ?: return
        val manifest = manifests[trip.id] ?: LocalTrackManifest(
            tripId = trip.id,
            activityId = trip.activityId,
            title = trip.title.ifBlank { "Local recording" },
            travelMode = trip.travelMode,
            startedAt = trip.startedAt ?: trip.createdAt.takeIf { it.isNotBlank() },
            status = trip.status,
            localOnly = localOnly,
            lastUpdatedAtMs = nowMs
        )
        ensureOpenChunkLoaded(trip.id, manifest.chunkCount)
        if (cachedChunkIndex < 0) cachedChunkIndex = 0
        var count = manifest.sampleCount
        var lastSeq = manifest.lastSequenceNo
        var dist = manifest.distanceMeters
        var lastLat = manifest.lastLat
        var lastLon = manifest.lastLon
        var chunkDirty = false

        for (s in samples) {
            if (s.sampleId in cachedChunkIds || s.sequenceNo in cachedChunkSeqs) continue
            if (cachedChunkSamples.size >= chunkSize) {
                if (chunkDirty) {
                    store.putString(chunkKey(trip.id, cachedChunkIndex), encodeChunk(cachedChunkIndex, cachedChunkSamples))
                    chunkDirty = false
                }
                cachedChunkIndex += 1
                cachedChunkSamples = mutableListOf()
                cachedChunkIds = mutableSetOf()
                cachedChunkSeqs = mutableSetOf()
            }
            cachedChunkSamples.add(s)
            cachedChunkIds.add(s.sampleId)
            cachedChunkSeqs.add(s.sequenceNo)
            chunkDirty = true
            if (!s.discontinuityBefore && lastLat != null && lastLon != null) {
                dist += AutopilotGeo.distanceMeters(lastLat, lastLon, s.latitude, s.longitude)
                    .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            }
            lastLat = s.latitude
            lastLon = s.longitude
            count += 1L
            lastSeq = maxOf(lastSeq, s.sequenceNo)
        }
        if (chunkDirty) {
            store.putString(chunkKey(trip.id, cachedChunkIndex), encodeChunk(cachedChunkIndex, cachedChunkSamples))
        }
        manifests[trip.id] = manifest.copy(
            localOnly = manifest.localOnly || localOnly,
            chunkCount = maxOf(manifest.chunkCount, cachedChunkIndex + 1),
            sampleCount = count,
            lastSequenceNo = lastSeq,
            distanceMeters = dist,
            lastLat = lastLat,
            lastLon = lastLon,
            lastUpdatedAtMs = nowMs,
            rowVersion = manifest.rowVersion + 1L
        )
        persistIndex()
    }

    fun saveSegments(tripId: String, segments: List<AutopilotSegment>) {
        storage?.putString(segKey(tripId), json.encodeToString(segments))
    }

    fun loadSegments(tripId: String): List<AutopilotSegment> {
        val raw = storage?.getStringOrNull(segKey(tripId))
        if (raw != null) {
            return runCatching { json.decodeFromString<List<AutopilotSegment>>(raw) }.getOrDefault(emptyList())
        }
        migrateLegacyIfPresent(tripId)
        val migratedRaw = storage?.getStringOrNull(segKey(tripId)) ?: return emptyList()
        return runCatching { json.decodeFromString<List<AutopilotSegment>>(migratedRaw) }.getOrDefault(emptyList())
    }

    fun loadAllSamples(tripId: String): List<AutopilotSample> {
        val manifest = getManifest(tripId) ?: return emptyList()
        val out = ArrayList<AutopilotSample>(manifest.sampleCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        val seenIds = HashSet<String>()
        for (idx in 0 until manifest.chunkCount) {
            val chunk = readVerifiedChunk(tripId, idx) ?: continue
            for (s in chunk) {
                if (seenIds.add(s.sampleId)) out.add(s)
            }
        }
        return out.sortedBy { it.sequenceNo }
    }

    fun loadTailSamples(tripId: String, maxCount: Int): List<AutopilotSample> {
        val manifest = getManifest(tripId) ?: return emptyList()
        if (manifest.chunkCount <= 0 || maxCount <= 0) return emptyList()
        val tail = ArrayDeque<AutopilotSample>()
        for (idx in (manifest.chunkCount - 1) downTo 0) {
            val chunk = readVerifiedChunk(tripId, idx) ?: continue
            for (i in (chunk.size - 1) downTo 0) {
                tail.addFirst(chunk[i])
                if (tail.size >= maxCount) return tail.toList()
            }
        }
        return tail.toList()
    }

    fun markFinished(tripId: String, endedAtIso: String, nowMs: Long) {
        val cur = manifests[tripId] ?: return
        manifests[tripId] = cur.copy(status = "COMPLETED", endedAt = endedAtIso, lastUpdatedAtMs = nowMs)
        persistIndex()
    }

    fun deleteTrack(tripId: String) {
        val cur = manifests.remove(tripId)
        if (cur != null) {
            for (idx in 0 until cur.chunkCount) storage?.remove(chunkKey(tripId, idx))
        }
        storage?.remove(segKey(tripId))
        storage?.remove(discontinuityPrefix + tripId)
        pendingBreaks.remove(tripId)
        markerRevisions.remove(tripId)
        if (cachedTripId == tripId) {
            cachedTripId = null
            cachedChunkIndex = -1
            cachedChunkSamples.clear()
            cachedChunkIds.clear()
            cachedChunkSeqs.clear()
        }
        persistIndex()
    }

    private fun ensureOpenChunkLoaded(tripId: String, chunkCount: Int) {
        val targetIndex = (chunkCount - 1).coerceAtLeast(0)
        if (cachedTripId == tripId && cachedChunkIndex == targetIndex) return
        cachedTripId = tripId
        cachedChunkIndex = targetIndex
        val loaded = if (chunkCount > 0) readVerifiedChunk(tripId, targetIndex).orEmpty() else emptyList()
        cachedChunkSamples = loaded.toMutableList()
        cachedChunkIds = loaded.mapTo(mutableSetOf()) { it.sampleId }
        cachedChunkSeqs = loaded.mapTo(mutableSetOf()) { it.sequenceNo }
    }

    private fun readVerifiedChunk(tripId: String, index: Int): List<AutopilotSample>? {
        val raw = storage?.getStringOrNull(chunkKey(tripId, index)) ?: return null
        val env = runCatching { json.decodeFromString<LocalTrackChunkEnvelope>(raw) }.getOrNull() ?: return null
        val expected = AutopilotSha256.hex(json.encodeToString(env.samples).encodeToByteArray())
        return if (expected == env.sha256) env.samples else null
    }

    private fun encodeChunk(index: Int, samples: List<AutopilotSample>): String {
        val samplesJson = json.encodeToString(samples)
        val digest = AutopilotSha256.hex(samplesJson.encodeToByteArray())
        return json.encodeToString(LocalTrackChunkEnvelope(index, digest, samples))
    }

    private fun migrateLegacyIfPresent(tripId: String): LocalTrackManifest? {
        val raw = storage?.getStringOrNull("$legacyPrefix$tripId") ?: return null
        val legacy = runCatching { json.decodeFromString<LegacyStoredLocalTrack>(raw) }.getOrNull() ?: return null
        val fakeTrip = RoadTripDto(
            id = tripId,
            activityId = "local-act-$tripId",
            title = "Local recording",
            captureMode = "GPS_RECORDING",
            status = "RECORDING",
            rowVersion = 1L,
            createdAt = legacy.samples.firstOrNull()?.localDate ?: ""
        )
        appendSamplesBatch(fakeTrip, legacy.samples, legacy.localOnly, legacy.samples.lastOrNull()?.epochMillis ?: 0L)
        if (legacy.completedSegments.isNotEmpty()) saveSegments(tripId, legacy.completedSegments)
        return manifests[tripId]
    }

    private fun chunkKey(tripId: String, idx: Int): String = "$chunkPrefix$tripId.$idx"
    private fun segKey(tripId: String): String = "$segPrefix$tripId"

    private fun refreshIndexFromStorageIfEmpty() {
        if (manifests.isEmpty()) {
            manifests = loadIndex().toMutableMap()
        }
    }

    private fun loadIndex(): Map<String, LocalTrackManifest> {
        val raw = storage?.getStringOrNull(indexKey) ?: return emptyMap()
        return runCatching { json.decodeFromString<LocalTrackIndexEnvelope>(raw).manifests }.getOrDefault(emptyMap())
    }

    private fun persistIndex() {
        check(!unverifiedWrite) { "Local track storage must be reopened after an unverified write" }
        storage?.putString(indexKey, json.encodeToString(LocalTrackIndexEnvelope(manifests.toMap())))
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 500
    }
}

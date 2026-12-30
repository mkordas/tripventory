package io.tripventory.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.streamOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Owned by the signed-in composition. The Trips lazy item can disappear at any time. */
internal class RoadCaptureSession(
    private val source: DeviceLocationRecorder,
    private val scope: CoroutineScope,
    private val offlineOutbox: OfflineOutbox,
    private val sync: suspend () -> Unit,
) : DeviceLocationRecorder by source {
    private val writes = Mutex()
    private val offlineJson = Json { ignoreUnknownKeys = true }
    var generation = 0L
        private set
    private var upload: Job? = null
    private var uploadGeneration: Long? = null
    private val observedSampleIds = mutableSetOf<String>()
    private var next = 0L
    var trip by mutableStateOf<RoadTripDto?>(null)
        private set
    var running by mutableStateOf(false)
        private set
    var finishing by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    override fun stop() {
        generation++
        if (running) {
            running = false
            source.stop()
        }
    }

    fun clear() {
        stop()
        trip = null
        message = null
        next = 0
        finishing = false
        observedSampleIds.clear()
    }

    suspend fun restore(active: RoadTripDto?) {
        val version = generation
        writes.withLock {
            if (version != generation || finishing) return
            if (active?.id != trip?.id) clear()
            if (active == null) return
            val restoringGeneration = generation
            val last = active.lastSequenceNo ?: -1L
            val pending = queuedTrackPoints(active.id)
            if (restoringGeneration != generation || finishing) return
            observedSampleIds.addAll(pending.map { it.clientSampleId })
            val queued = pending.filter { it.sequenceNo > last }
            next = maxOf(next, (queued.maxOfOrNull { it.sequenceNo } ?: last) + 1)
            trip = active.copy(trackPointCount = maxOf(trip?.trackPointCount ?: 0L, active.trackPointCount + queued.size))
        }
    }

    suspend fun finish(api: RoadTripApi) = finish { id -> api.stopRecording(id) }

    internal suspend fun finish(stopRecording: suspend (String) -> Unit) {
        val id = checkNotNull(trip).id
        check(!finishing) { "GPS stop already in progress" }
        finishing = true
        stop()
        val version = generation
        fun current() = generation == version && trip?.id == id && !running && finishing
        try {
            writes.withLock { /* Drain callbacks accepted before stop. */ }
            upload?.join()
            check(current())
            sync()
            check(current())
            check(queuedTrackPoints(id).isEmpty())
            check(current())
            stopRecording(id)
            if (current()) clear()
        } finally {
            if (generation == version) finishing = false
        }
    }

    fun begin(languageTag: String, strings: UiStrings, onPermissionFailure: () -> Unit = {}) {
        val id = trip?.id ?: return
        if (running || finishing) return
        val version = ++generation
        running = true
        message = null
        source.start(languageTag, { sample ->
            if (version == generation) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                writes.withLock {
                    if (trip?.id != id || sample.clientSampleId in observedSampleIds) return@withLock
                    val point = RoadTripTrackPointRequestDto(
                        sample.clientSampleId, next, sample.recordedAt, sample.latitude, sample.longitude,
                        sample.accuracyMeters, sample.altitudeMeters, sample.speedMetersPerSecond, sample.headingDegrees
                    )
                    cancellableRunCatching { queuePoint(id, point) }.onFailure {
                        if (version == generation) {
                            stop()
                            message = strings.text(UiTextWorld.GPS_STORE_FAILED, strings.text(UiText.GENERIC_ERROR))
                        }
                        return@withLock
                    }
                    val current = trip?.takeIf { it.id == id } ?: return@withLock
                    observedSampleIds.add(point.clientSampleId)
                    next++
                    trip = current.copy(trackPointCount = current.trackPointCount + 1)
                    if (version == generation) {
                        message = strings.text(UiTextWorld.GPS_SAMPLE_QUEUED)
                        requestSync(id, version, strings)
                    }
                }
            }
        }, { error ->
            if (version == generation) {
                stop()
                message = localizedLocationError(strings, error)
                if (trip?.trackPointCount == 0L && error in setOf(
                        DeviceLocationError.PRECISE_LOCATION_REQUIRED, DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED,
                        DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED
                    )) onPermissionFailure()
            }
        })
    }

    // Slow network calls must never delay the next durable write.
    private fun requestSync(id: String, version: Long, strings: UiStrings) {
        val previous = upload?.takeIf { it.isActive }
        if (previous != null && uploadGeneration == version) return
        // A stopped generation may still be unwinding a slow sync when the
        // traveller resumes. Queue its successor even if no second sample follows.
        uploadGeneration = version
        upload = scope.launch {
            previous?.join()
            if (generation != version || trip?.id != id) return@launch
            do {
                val before = next
                val result = cancellableRunCatching {
                    sync()
                    offlineOutbox.pending().filter { streamOf(it) == MutationStream.tripTrack(id) }
                }
                if (generation != version) return@launch
                val pending = result.getOrNull()
                message = when {
                    pending == null -> strings.text(UiTextWorld.GPS_SYNC_FAILED, strings.text(UiText.GENERIC_ERROR))
                    pending.any { it.state == MutationState.CONFLICT } -> {
                        stop()
                        strings.text(UiTextWorld.GPS_CONFLICT)
                    }
                    pending.isEmpty() -> strings.text(UiTextWorld.GPS_TRACK_SAVED)
                    else -> strings.text(UiTextWorld.GPS_QUEUE_WAITING)
                }
            } while (generation == version && before != next)
        }
    }

    private suspend fun queuedTrackPoints(tripId: String): List<RoadTripTrackPointRequestDto> = offlineOutbox.pending()
        .asSequence()
        .filter { it.mutationType == "ROAD_TRIP_TRACK_APPEND" }
        .mapNotNull { mutation -> runCatching {
            offlineJson.decodeFromString<RoadTripTrackAppendOfflinePayload>(mutation.payloadJson).roadTripTrackAppend
        }.getOrNull() }
        .filter { it.tripId == tripId }
        .flatMap { it.points.asSequence() }
        .sortedBy { it.sequenceNo }
        .toList()

    private suspend fun queuePoint(tripId: String, point: RoadTripTrackPointRequestDto) {
        val payload = offlineJson.encodeToString(RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(tripId, listOf(point))))
        val stored = offlineOutbox.enqueue(
            mutationType = "ROAD_TRIP_TRACK_APPEND",
            payloadJson = payload,
            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
            // Replaying the same device sample reuses its mutation ID, not a second command.
            clientMutationId = point.clientSampleId
        )
        check(stored.mutationType == "ROAD_TRIP_TRACK_APPEND" && stored.payloadJson == payload) {
            "GPS sample ID already belongs to a different durable command"
        }
    }
}

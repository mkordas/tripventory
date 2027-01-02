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
    private val accountStillCurrent: () -> Boolean = { true },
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
    private var routeIncarnation = 0L
    private var disposed = false

    private fun accountCurrent() = !disposed && accountStillCurrent()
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
        routeIncarnation++
        stop()
        trip = null
        message = null
        next = 0
        finishing = false
        observedSampleIds.clear()
    }

    fun dispose() {
        disposed = true
        clear()
    }

    suspend fun restore(active: RoadTripDto?) {
        val version = generation
        writes.withLock {
            if (!accountCurrent() || version != generation || finishing) return
            if (active?.id != trip?.id) clear()
            if (active == null) return
            val restoringGeneration = generation
            val last = active.lastSequenceNo ?: -1L
            val pending = queuedTrackPoints(active.id)
            if (!accountCurrent() || restoringGeneration != generation || finishing) return
            observedSampleIds.addAll(pending.map { it.clientSampleId })
            val queued = pending.filter { it.sequenceNo > last }
            next = maxOf(next, (queued.maxOfOrNull { it.sequenceNo } ?: last) + 1)
            trip = active.copy(trackPointCount = maxOf(trip?.trackPointCount ?: 0L, active.trackPointCount + queued.size))
        }
    }

    suspend fun finish(api: RoadTripApi) = finish { id ->
        val stopped = api.stopRecording(id)
        check(stopped.id == id && stopped.status == "COMPLETED" && stopped.captureMode == "GPS_RECORDING")
    }

    internal suspend fun finish(stopRecording: suspend (String) -> Unit) {
        check(accountCurrent()) { "GPS account changed" }
        val id = checkNotNull(trip).id
        check(!finishing) { "GPS stop already in progress" }
        finishing = true
        val version = generation + 1
        fun current() = accountCurrent() && generation == version && trip?.id == id && !running && finishing
        try {
            stop()
            writes.withLock { /* Drain callbacks accepted before stop. */ }
            upload?.join()
            check(current())
            // Validate the queue before transport could discard malformed commands.
            val pending = queueForStop(id)
            check(current())
            if (pending.conflicted) throw RoadStopBlocked(RoadStopBlock.QUEUE_CONFLICT)
            if (pending.points.isNotEmpty()) {
                // A failed unrelated sync must not block stopping a fully uploaded recording.
                // Only send stop after this trip's own durable queue has drained.
                cancellableRunCatching { sync() }
                check(current())
                val remaining = queueForStop(id)
                if (remaining.conflicted) throw RoadStopBlocked(RoadStopBlock.QUEUE_CONFLICT)
                if (remaining.points.isNotEmpty()) throw RoadStopBlocked(RoadStopBlock.QUEUED_POINTS)
            }
            check(current())
            cancellableRunCatching { stopRecording(id) }.getOrElse { failure ->
                if (failure is ApiCallException) throw failure
                // The server might have committed the stop even when its response was lost.
                throw RoadStopBlocked(RoadStopBlock.UNCONFIRMED, failure)
            }
            check(current())
            clear()
        } finally {
            if (generation == version) finishing = false
        }
    }

    fun begin(languageTag: String, strings: UiStrings, onPermissionFailure: () -> Unit = {}) {
        val id = trip?.id ?: return
        if (!accountCurrent() || running || finishing) return
        val version = ++generation
        val incarnation = routeIncarnation
        // Stop/finish drains fixes accepted before stop; clear/disposal/account change never does.
        fun routeCurrent() = accountCurrent() && routeIncarnation == incarnation && trip?.id == id
        running = true
        message = null
        source.start(languageTag, { sample ->
            if (routeCurrent() && version == generation) scope.launch(start = CoroutineStart.UNDISPATCHED) {
                writes.withLock {
                    if (!routeCurrent() || sample.clientSampleId in observedSampleIds) return@withLock
                    val point = RoadTripTrackPointRequestDto(
                        sample.clientSampleId, next, sample.recordedAt, sample.latitude, sample.longitude,
                        sample.accuracyMeters, sample.altitudeMeters, sample.speedMetersPerSecond, sample.headingDegrees
                    )
                    val written = cancellableRunCatching { queuePoint(id, point, ::routeCurrent) }.getOrElse {
                        if (routeCurrent() && version == generation) {
                            stop()
                            message = strings.text(UiTextWorld.GPS_STORE_FAILED, strings.text(UiText.GENERIC_ERROR))
                        }
                        return@withLock
                    }
                    if (!written || !routeCurrent()) return@withLock
                    val current = trip?.takeIf { it.id == id } ?: return@withLock
                    observedSampleIds.add(point.clientSampleId)
                    next++
                    trip = current.copy(trackPointCount = current.trackPointCount + 1)
                    if (routeCurrent() && version == generation) {
                        message = strings.text(UiTextWorld.GPS_SAMPLE_QUEUED)
                        requestSync(id, version, strings)
                    }
                }
            }
        }, { error ->
            if (routeCurrent() && version == generation) {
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
            if (!accountCurrent() || generation != version || trip?.id != id) return@launch
            do {
                val before = next
                val result = cancellableRunCatching {
                    sync()
                    offlineOutbox.pending().filter { streamOf(it) == MutationStream.tripTrack(id) }
                }
                if (!accountCurrent() || generation != version) return@launch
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
            } while (accountCurrent() && generation == version && before != next)
        }
    }

    private data class QueuedTrack(val points: List<RoadTripTrackPointRequestDto>, val conflicted: Boolean)

    private suspend fun queuedTrack(tripId: String): QueuedTrack {
        val relevant = offlineOutbox.pending().asSequence()
            .filter { it.mutationType == "ROAD_TRIP_TRACK_APPEND" }
            .map { mutation ->
                // An unreadable track mutation might belong to this trip. Never finish or rewind through it.
                mutation to offlineJson.decodeFromString<RoadTripTrackAppendOfflinePayload>(mutation.payloadJson).roadTripTrackAppend
            }
            .filter { (_, payload) -> payload.tripId == tripId }.toList()
        // An empty pending append is malformed, not evidence that the route was uploaded.
        require(relevant.all { it.second.points.isNotEmpty() })
        return QueuedTrack(relevant.flatMap { it.second.points }.sortedBy { it.sequenceNo },
            relevant.any { it.first.state == MutationState.CONFLICT })
    }

    private suspend fun queuedTrackPoints(tripId: String) = queuedTrack(tripId).points

    private suspend fun queueForStop(tripId: String) = cancellableRunCatching { queuedTrack(tripId) }.getOrElse {
        throw RoadStopBlocked(RoadStopBlock.LOCAL_QUEUE_UNREADABLE, it)
    }

    private suspend fun queuePoint(tripId: String, point: RoadTripTrackPointRequestDto, stillAllowed: () -> Boolean): Boolean {
        val payload = offlineJson.encodeToString(RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(tripId, listOf(point))))
        val stored = offlineOutbox.enqueueRoadTrackPointIfAllowed(
            payloadJson = payload,
            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
            // Replaying the same device sample reuses its mutation ID, not a second command.
            clientMutationId = point.clientSampleId,
            stillAllowed = stillAllowed
        ) ?: return false
        check(stored.mutationType == "ROAD_TRIP_TRACK_APPEND" && stored.payloadJson == payload) {
            "GPS sample ID already belongs to a different durable command"
        }
        return true
    }
}

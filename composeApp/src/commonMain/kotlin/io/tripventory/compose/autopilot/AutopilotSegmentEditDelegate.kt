package io.tripventory.compose.autopilot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.TrackCleanupAndEditEngine
import io.tripventory.shared.autopilot.TrackEditHistory
import io.tripventory.shared.autopilot.TrackEditSnapshot
import io.tripventory.shared.autopilot.AutopilotSha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Segment & point-level topology edit delegate (N08 / G10).
 * Keeps `AutopilotAccountController.kt` focused and strictly under 48 KB.
 */
internal class AutopilotSegmentEditDelegate(
    private val scope: CoroutineScope,
    private val autopilotApi: AutopilotApi,
    private val captureSession: AutopilotCaptureSession?,
    private val effectiveSegments: () -> List<AutopilotSegment>,
    private val selectedTripProvider: () -> RoadTripDto?,
    private val activeTripTitleProvider: () -> String,
    private val canSyncCloud: (tripId: String) -> Boolean,
    private val clockMs: () -> Long,
    private val onSegmentsUpdated: (List<AutopilotSegment>) -> Unit,
    private val onReloadAfterTopology: suspend (targetTripId: String) -> Unit,
    private val onError: (String?) -> Unit,
    private val onRecomputePanels: suspend () -> Unit
) {
    private val editEngine = TrackCleanupAndEditEngine()
    private var editHistory = TrackEditHistory()

    var canUndoEdit by mutableStateOf(false)
        private set
    var topologyConflictMessage by mutableStateOf<String?>(null)
        private set

    fun resetHistory() {
        editHistory = TrackEditHistory()
        canUndoEdit = false
        topologyConflictMessage = null
    }

    fun clearConflict() {
        topologyConflictMessage = null
    }

    fun splitSegment(segmentId: String) {
        val current = effectiveSegments()
        val target = current.firstOrNull { it.id == segmentId } ?: return
        val splitMs = target.startEpochMillis + target.durationMillis / 2L
        val splitSeq = target.startSequenceNo + ((target.endSequenceNo - target.startSequenceNo) / 2L)
        editHistory.push(TrackEditSnapshot(current, activeTripTitleProvider(), clockMs()))
        val (updated, _) = editEngine.splitSegment(current, segmentId, splitMs, splitSeq)
        applySegmentUpdate(updated)
    }

    fun mergePrevious(segmentId: String) {
        val current = effectiveSegments()
        val idx = current.indexOfFirst { it.id == segmentId }
        if (idx <= 0) return
        val prev = current[idx - 1]
        editHistory.push(TrackEditSnapshot(current, activeTripTitleProvider(), clockMs()))
        val (updated, _) = editEngine.mergeAdjacent(current, prev.id, segmentId)
        applySegmentUpdate(updated)
    }

    fun toggleSegmentPrivate(segmentId: String) {
        val current = effectiveSegments()
        val target = current.firstOrNull { it.id == segmentId } ?: return
        editHistory.push(TrackEditSnapshot(current, activeTripTitleProvider(), clockMs()))
        val updated = editEngine.updateSegment(current, segmentId, isPrivate = !target.isPrivate)
        applySegmentUpdate(updated)
    }

    fun overrideSegmentMode(segmentId: String, mode: AutopilotMode) {
        val current = effectiveSegments()
        val target = current.firstOrNull { it.id == segmentId } ?: return
        if (target.mode == mode) return
        editHistory.push(TrackEditSnapshot(current, activeTripTitleProvider(), clockMs()))
        val updated = editEngine.updateSegment(current, segmentId, newMode = mode)
        applySegmentUpdate(updated)
    }

    fun splitTripAtSample(sample: AutopilotSample, newTripTitle: String? = null) {
        val trip = selectedTripProvider() ?: return
        if (captureSession?.trip?.id == trip.id && captureSession.running) {
            onError("Stop recording before splitting this trip at a GPS point.")
            return
        }
        if (!canSyncCloud(trip.id)) {
            onError("Point-level server split requires a synced trip.")
            return
        }
        topologyConflictMessage = null
        val mutId = deterministicMutationUuid("tsplit:${trip.id}:${sample.sequenceNo}:${trip.rowVersion}")
        val req = SplitRoadTripRequestDto(
            splitSequenceNo = sample.sequenceNo,
            splitAtEpochMillis = sample.epochMillis,
            newTripTitle = newTripTitle,
            clientMutationId = mutId,
            expectedRowVersion = trip.rowVersion
        )
        scope.launch {
            runCatching {
                autopilotApi.splitTrip(trip.id, req)
                onReloadAfterTopology(trip.id)
                onRecomputePanels()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.message.orEmpty()
                if ("409" in msg || "CONFLICT" in msg.uppercase() || "VERSION" in msg.uppercase()) {
                    topologyConflictMessage = msg
                }
                onError(msg.ifBlank { "Split failed" })
            }
        }
    }

    fun mergeSelectedTripWith(otherTrip: RoadTripDto, mergedTitle: String? = null) {
        val trip = selectedTripProvider() ?: return
        if (trip.id == otherTrip.id) return
        if (!canSyncCloud(trip.id) || !canSyncCloud(otherTrip.id)) {
            onError("Merging trips requires both trips to be synced.")
            return
        }
        topologyConflictMessage = null
        val mutId = deterministicMutationUuid("tmerge:${trip.id}:${otherTrip.id}:${trip.rowVersion}:${otherTrip.rowVersion}")
        val req = MergeRoadTripsRequestDto(
            firstTripId = trip.id,
            secondTripId = otherTrip.id,
            mergedTitle = mergedTitle,
            clientMutationId = mutId,
            expectedRowVersion = trip.rowVersion,
            secondExpectedRowVersion = otherTrip.rowVersion
        )
        scope.launch {
            runCatching {
                autopilotApi.mergeTrips(req)
                onReloadAfterTopology(trip.id)
                onRecomputePanels()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.message.orEmpty()
                if ("409" in msg || "CONFLICT" in msg.uppercase() || "VERSION" in msg.uppercase()) {
                    topologyConflictMessage = msg
                }
                onError(msg.ifBlank { "Merge failed" })
            }
        }
    }

    fun undoLastEdit() {
        val current = effectiveSegments()
        val prev = editHistory.undo(TrackEditSnapshot(current, activeTripTitleProvider(), clockMs())) ?: return
        applySegmentUpdate(prev.segments)
    }

    private fun applySegmentUpdate(updated: List<AutopilotSegment>) {
        val tripId = selectedTripProvider()?.id ?: captureSession?.trip?.id ?: return
        if (updated.any { it.tripId != tripId }) return
        onSegmentsUpdated(updated)
        val session = captureSession
        if (session?.trip?.id == tripId) {
            session.replaceLiveSegments(updated)
        } else if (session?.localTrackStore?.getManifest(tripId) != null) {
            session.localTrackStore.saveSegments(tripId, updated)
        }
        canUndoEdit = editHistory.canUndo
        if (canSyncCloud(tripId)) {
            scope.launch {
                runCatching { autopilotApi.upsertSegments(tripId, updated.map { it.toDto() }) }
                    .onFailure { if (it is CancellationException) throw it; onError(it.message) }
            }
        }
        scope.launch { onRecomputePanels() }
    }

    private fun deterministicMutationUuid(seed: String): String {
        val hex = AutopilotSha256.hex(seed.encodeToByteArray())
        val variantByte = (hex.substring(16, 18).toInt(16) and 0x3F) or 0x80
        val variantHex = variantByte.toString(16).padStart(2, '0')
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-5${hex.substring(13, 16)}-$variantHex${hex.substring(18, 20)}-${hex.substring(20, 32)}"
    }
}

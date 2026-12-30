package io.tripventory.shared.autopilot

import kotlinx.serialization.Serializable

/**
 * Smart Cleanup, Magic Split & Merge engine with Undo/Redo and auditable raw-vs-cleaned separation (AP10).
 */

@Serializable
enum class SampleRejectionReason {
    POOR_ACCURACY,
    SPEED_SPIKE,
    GPS_JUMP,
    STATIONARY_DRIFT,
    MOCK_FLAGGED
}

@Serializable
data class CleanedTrackPoint(
    val sample: AutopilotSample,
    val kept: Boolean,
    val rejectionReason: SampleRejectionReason? = null,
    val gapBeforeMs: Long? = null,
    val probableTunnelBefore: Boolean = false
)

@Serializable
data class TrackCleanupResult(
    val rawPoints: List<AutopilotSample>,
    val annotatedPoints: List<CleanedTrackPoint>,
    val cleanedPoints: List<AutopilotSample>,
    val rejectedCount: Int,
    val tunnelGaps: List<Pair<Long, Long>>
) {
    /** Reconstructed tunnel spans are explicitly marked and NEVER count as visit or record evidence. */
    val reconstructedGapCount: Int get() = tunnelGaps.size
}

@Serializable
data class EditImpactPreview(
    val action: String,
    val beforeSegmentCount: Int,
    val afterSegmentCount: Int,
    val beforeDistanceMeters: Double,
    val afterDistanceMeters: Double,
    val affectedVisitCount: Int,
    val preservesManualNames: Boolean = true,
    val distanceToleranceMeters: Double = 5.0
) {
    val distanceConserved: Boolean
        get() = kotlin.math.abs(afterDistanceMeters - beforeDistanceMeters) <= distanceToleranceMeters
}

@Serializable
data class TrackEditSnapshot(
    val segments: List<AutopilotSegment>,
    val label: String,
    val atEpochMillis: Long
)

class TrackCleanupAndEditEngine {
    /**
     * Separate observed raw track from cleaned view without ever deleting raw samples.
     * Detects speed spikes, teleport jumps, stationary drift, and tunnel/signal gaps.
     */
    fun cleanTrack(
        rawSamples: List<AutopilotSample>,
        maxAccuracyMeters: Double = 60.0,
        maxSpeedMps: Double = 320.0
    ): TrackCleanupResult {
        if (rawSamples.isEmpty()) return TrackCleanupResult(emptyList(), emptyList(), emptyList(), 0, emptyList())
        val ordered = rawSamples.sortedWith(compareBy<AutopilotSample> { it.epochMillis }.thenBy { it.sequenceNo })
        val annotated = mutableListOf<CleanedTrackPoint>()
        val cleaned = mutableListOf<AutopilotSample>()
        val tunnelGaps = mutableListOf<Pair<Long, Long>>()
        var lastKept: AutopilotSample? = null

        for (sample in ordered) {
            var reason: SampleRejectionReason? = null
            if (sample.isMock) {
                reason = SampleRejectionReason.MOCK_FLAGGED
            } else if (!sample.accuracyMeters.isFinite() || sample.accuracyMeters > maxAccuracyMeters) {
                reason = SampleRejectionReason.POOR_ACCURACY
            } else if (lastKept != null) {
                val dtSec = ((sample.epochMillis - lastKept.epochMillis) / 1000.0).coerceAtLeast(0.001)
                val distM = AutopilotGeo.distanceMeters(lastKept.latitude, lastKept.longitude, sample.latitude, sample.longitude)
                val impliedMps = distM / dtSec
                if (!distM.isFinite() || impliedMps > maxSpeedMps && dtSec < 120.0) {
                    reason = SampleRejectionReason.SPEED_SPIKE
                } else if (distM > 5_000.0 && dtSec < 10.0) {
                    reason = SampleRejectionReason.GPS_JUMP
                } else if ((lastKept.speedMps ?: 0.0) < 0.3 && (sample.speedMps ?: 0.0) < 0.3 &&
                    distM < minOf(lastKept.accuracyMeters, sample.accuracyMeters) * 0.6 && !sample.isStationaryHeartbeat
                ) {
                    reason = SampleRejectionReason.STATIONARY_DRIFT
                }
            }

            val gapMs = if (reason == null && lastKept != null) sample.epochMillis - lastKept.epochMillis else null
            val isTunnel = if (gapMs != null && lastKept != null && gapMs >= TUNNEL_GAP_MS) {
                val distM = AutopilotGeo.distanceMeters(lastKept.latitude, lastKept.longitude, sample.latitude, sample.longitude)
                distM in 150.0..40_000.0
            } else {
                false
            }
            if (isTunnel && lastKept != null) {
                tunnelGaps += lastKept.epochMillis to sample.epochMillis
            }
            val kept = reason == null
            annotated += CleanedTrackPoint(sample, kept, reason, gapMs, isTunnel)
            if (kept) {
                cleaned += sample
                lastKept = sample
            }
        }
        return TrackCleanupResult(
            rawPoints = ordered,
            annotatedPoints = annotated,
            cleanedPoints = cleaned,
            rejectedCount = ordered.size - cleaned.size,
            tunnelGaps = tunnelGaps
        )
    }

    /** Split one segment cleanly at [splitSequenceNo], conserving distance within tolerance. */
    fun splitSegment(
        segments: List<AutopilotSegment>,
        segmentId: String,
        splitAtEpochMs: Long,
        splitSequenceNo: Long,
        splitDistanceFraction: Double = 0.5
    ): Pair<List<AutopilotSegment>, EditImpactPreview> {
        val target = segments.firstOrNull { it.id == segmentId }
            ?: return segments to EditImpactPreview("SPLIT_NOOP", segments.size, segments.size, 0.0, 0.0, 0)
        val clampedFraction = splitDistanceFraction.coerceIn(0.0, 1.0)
        val firstDist = target.distanceMeters * clampedFraction
        val secondDist = target.distanceMeters - firstDist
        val firstElev = target.elevationGainMeters * clampedFraction
        val secondElev = target.elevationGainMeters - firstElev
        val safeSplitMs = splitAtEpochMs.coerceIn(target.startEpochMillis, target.endEpochMillis)

        val a = target.copy(
            id = "${target.id}:a",
            endEpochMillis = safeSplitMs,
            endSequenceNo = splitSequenceNo.coerceIn(target.startSequenceNo, target.endSequenceNo),
            distanceMeters = firstDist,
            elevationGainMeters = firstElev
        )
        val b = target.copy(
            id = "${target.id}:b",
            startEpochMillis = safeSplitMs,
            startSequenceNo = (splitSequenceNo + 1).coerceIn(target.startSequenceNo, target.endSequenceNo),
            distanceMeters = secondDist,
            elevationGainMeters = secondElev
        )
        val beforeDist = segments.sumOf { it.distanceMeters }
        val updated = segments.flatMap { if (it.id == segmentId) listOf(a, b) else listOf(it) }
        val afterDist = updated.sumOf { it.distanceMeters }
        return updated to EditImpactPreview("SPLIT", segments.size, updated.size, beforeDist, afterDist, 0)
    }

    /** Merge two adjacent segments without duplicating distance, flights, or visits. */
    fun mergeAdjacent(
        segments: List<AutopilotSegment>,
        firstId: String,
        secondId: String,
        preferredMode: AutopilotMode? = null
    ): Pair<List<AutopilotSegment>, EditImpactPreview> {
        val i1 = segments.indexOfFirst { it.id == firstId }
        val i2 = segments.indexOfFirst { it.id == secondId }
        if (i1 < 0 || i2 < 0 || kotlin.math.abs(i1 - i2) != 1) {
            return segments to EditImpactPreview("MERGE_NOOP", segments.size, segments.size, 0.0, 0.0, 0)
        }
        val first = segments[minOf(i1, i2)]
        val second = segments[maxOf(i1, i2)]
        val mode = preferredMode ?: if (first.distanceMeters >= second.distanceMeters) first.mode else second.mode
        val merged = first.copy(
            id = first.id,
            mode = mode,
            endEpochMillis = maxOf(first.endEpochMillis, second.endEpochMillis),
            endZoneId = second.endZoneId,
            endLocalDate = second.endLocalDate,
            endSequenceNo = maxOf(first.endSequenceNo, second.endSequenceNo),
            distanceMeters = first.distanceMeters + second.distanceMeters,
            elevationGainMeters = first.elevationGainMeters + second.elevationGainMeters,
            linkedFlightId = first.linkedFlightId ?: second.linkedFlightId,
            isPrivate = first.isPrivate || second.isPrivate,
            manualOverride = preferredMode != null || first.manualOverride || second.manualOverride,
            provenance = if (preferredMode != null) FactProvenance.MANUAL_OVERRIDE else first.provenance
        )
        val beforeDist = segments.sumOf { it.distanceMeters }
        val updated = segments.toMutableList().apply {
            val lo = minOf(i1, i2)
            removeAt(lo + 1)
            set(lo, merged)
        }
        val afterDist = updated.sumOf { it.distanceMeters }
        return updated to EditImpactPreview("MERGE", segments.size, updated.size, beforeDist, afterDist, 0)
    }

    /** Manually override segment mode/privacy/transit — always wins across subsequent recomputation. */
    fun updateSegment(
        segments: List<AutopilotSegment>,
        segmentId: String,
        newMode: AutopilotMode? = null,
        isPrivate: Boolean? = null,
        isTransit: Boolean? = null
    ): List<AutopilotSegment> = segments.map { seg ->
        if (seg.id != segmentId) seg else seg.copy(
            mode = newMode ?: seg.mode,
            confidence = if (newMode != null) 1.0 else seg.confidence,
            reason = if (newMode != null) "MANUAL_OVERRIDE" else seg.reason,
            provenance = if (newMode != null) FactProvenance.MANUAL_OVERRIDE else seg.provenance,
            manualOverride = seg.manualOverride || newMode != null,
            isPrivate = isPrivate ?: seg.isPrivate,
            isTransit = isTransit ?: seg.isTransit
        )
    }

    /** Snap a boundary timestamp to the nearest stationary/IDLE stop within [snapWindowMs]. */
    fun snapBoundaryToStop(
        segments: List<AutopilotSegment>,
        targetEpochMs: Long,
        snapWindowMs: Long = 120_000L
    ): Long {
        val candidates = segments
            .filter { it.mode == AutopilotMode.IDLE || it.mode == AutopilotMode.TRANSFER }
            .flatMap { listOf(it.startEpochMillis, it.endEpochMillis) }
        val nearest = candidates.minByOrNull { kotlin.math.abs(it - targetEpochMs) } ?: return targetEpochMs
        return if (kotlin.math.abs(nearest - targetEpochMs) <= snapWindowMs) nearest else targetEpochMs
    }

    companion object {
        const val TUNNEL_GAP_MS = 60_000L
    }
}

/** Bounded transactional Undo/Redo stack preserving manual names and edits across sessions. */
class TrackEditHistory(private val maxDepth: Int = 32) {
    private val undoStack = ArrayDeque<TrackEditSnapshot>()
    private val redoStack = ArrayDeque<TrackEditSnapshot>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(snapshot: TrackEditSnapshot) {
        undoStack.addLast(snapshot)
        while (undoStack.size > maxDepth) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: TrackEditSnapshot): TrackEditSnapshot? {
        val prev = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: TrackEditSnapshot): TrackEditSnapshot? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }
}

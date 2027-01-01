package io.tripventory.autopilot

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.autopilot.AutopilotGeo
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Transactional, point-aware topology operations for completed GPS & historical road trips (N08 / G10).
 *
 * Guarantees:
 * - Actively `RECORDING` trips cannot be split/merged/undone mid-capture (`GPS_TRACK_TOPOLOGY_UNSUPPORTED`).
 * - When `expectedRowVersion` / `secondExpectedRowVersion` are provided, stale two-device edits fail with 409
 *   (`ROW_VERSION_CONFLICT`). Passing `null` preserves backward compatibility for older clients.
 * - Point-aware `splitTrip` moves `road_trip_track_point` rows with `sequence_no > splitSequenceNo` into the new trip
 *   re-indexed `0..k-1`, marks `discontinuity_before = true` on new seq 0, clamps straddling privacy masks so no
 *   time-based mask window is ever narrowed, blocks moving a private segment that overlaps left-side timestamps,
 *   and records a full reversible snapshot.
 * - Point-aware `mergeTrips` shifts second trip points & segments by `+offset` (never leaving overlapping ranges
 *   across pointless historical trips) with `discontinuity_before = true` at the seam, preserves privacy & manual
 *   overrides, and soft-deletes the absorbed trip.
 * - `undoLastOp` validates `op_kind`, `trip_id`, straddling `leftSegmentId` ownership, and exact row counts before
 *   restoring points, segments, and soft-deleted activities atomically.
 */
@Service
class RoadTripTopologyService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val objectMapper: ObjectMapper
) {
    private data class TrackPointRow(
        val id: UUID,
        val seq: Long,
        val recordedAt: Instant,
        val lat: Double,
        val lon: Double,
        val discontinuityBefore: Boolean
    )

    private data class SegmentRow(
        val id: UUID,
        val startSeq: Long,
        val endSeq: Long,
        val startMs: Long,
        val endMs: Long,
        val distanceMeters: Double,
        val isPrivate: Boolean,
        val manualOverride: Boolean,
        val mode: String,
        val confidence: Double,
        val reason: String,
        val rulesVersion: String,
        val provenance: String,
        val activityLabel: String?,
        val startZoneId: String,
        val endZoneId: String,
        val startLocalDate: String,
        val endLocalDate: String,
        val elevationGainMeters: Double,
        val linkedFlightId: UUID?,
        val isTransit: Boolean
    )

    @Transactional
    fun splitTrip(userId: UUID, tripId: UUID, request: SplitRoadTripRequestDto): Map<String, String> {
        timelineLock.lockIfExists(userId)
        require(request.splitSequenceNo >= 0L) { "splitSequenceNo must be non-negative" }
        val mutationId = parseUuid(request.clientMutationId, "clientMutationId")
        existingEditOp(userId, mutationId)?.let { (opKind, opTripId, snap) ->
            if (opKind != "SPLIT" || opTripId != tripId) {
                throw ConflictException("clientMutationId already used for another operation", kind = "TRIP_MUTATION_CONFLICT")
            }
            val prevNew = snap.get("splitTripId")?.asString()
            return buildMap {
                put("operationId", mutationId.toString())
                put("tripId", tripId.toString())
                put("firstTripId", tripId.toString())
                if (!prevNew.isNullOrBlank()) put("secondTripId", prevNew)
            }
        }

        val row = jdbc.query(
            """SELECT e.id, e.activity_id, e.title, e.travel_mode, e.capture_mode, e.status,
                      e.journey_id, e.row_version, e.started_at, e.ended_at
                 FROM road_trip_entry e
                 JOIN activity a ON a.id = e.activity_id AND a.user_id = e.user_id
                WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL
                FOR UPDATE OF e""".trimIndent(),
            { rs, _ ->
                mapOf(
                    "activityId" to rs.getObject("activity_id", UUID::class.java).toString(),
                    "title" to rs.getString("title"),
                    "mode" to rs.getString("travel_mode"),
                    "captureMode" to rs.getString("capture_mode"),
                    "status" to rs.getString("status"),
                    "journeyId" to (rs.getObject("journey_id", UUID::class.java)?.toString() ?: ""),
                    "rowVersion" to rs.getLong("row_version").toString(),
                    "startedAt" to (rs.getTimestamp("started_at")?.toInstant()?.toString() ?: ""),
                    "endedAt" to (rs.getTimestamp("ended_at")?.toInstant()?.toString() ?: "")
                )
            },
            tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip not found")

        if (row["captureMode"] == "GPS_RECORDING" && row["status"] == "RECORDING") {
            throw activeRecordingConflict()
        }
        val currentVersion = row["rowVersion"]!!.toLong()
        if (request.expectedRowVersion != null && request.expectedRowVersion != currentVersion) {
            throw ConflictException("Road trip version conflict", kind = "ROW_VERSION_CONFLICT")
        }

        val newActivityId = UUID.randomUUID()
        val newTripId = UUID.randomUUID()
        val splitInstant = Instant.ofEpochMilli(request.splitAtEpochMillis)
        val journeyUuid = row["journeyId"]?.takeIf { it.isNotBlank() }?.let(UUID::fromString)
        val isGps = row["captureMode"] == "GPS_RECORDING"
        val origEndedAt = row["endedAt"]?.takeIf { it.isNotBlank() }?.let(Instant::parse)

        val hiddenBefore = privatePointIds(userId, tripId)
        val allPoints = if (isGps) loadPoints(userId, tripId) else emptyList()
        val rightPoints = allPoints.filter { it.seq > request.splitSequenceNo }
        val leftPoints = allPoints.filter { it.seq <= request.splitSequenceNo }
        val newStartedAt = rightPoints.firstOrNull()?.recordedAt ?: if (isGps) splitInstant else null
        val newEndedAt = rightPoints.lastOrNull()?.recordedAt ?: if (isGps) (origEndedAt ?: splitInstant) else null
        val firstNewEndedAt = leftPoints.lastOrNull()?.recordedAt ?: if (isGps) splitInstant else origEndedAt
        val pointOffset = rightPoints.firstOrNull()?.seq ?: 0L

        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', NULL, NULL)",
            newActivityId, userId
        )
        jdbc.update(
            """INSERT INTO road_trip_entry(id, activity_id, user_id, title, travel_mode, capture_mode, status, started_at, ended_at, journey_id, row_version)
               VALUES (?, ?, ?, ?, ?, ?, 'COMPLETED', ?, ?, ?, 1)""".trimIndent(),
            newTripId, newActivityId, userId,
            request.newTripTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(140) ?: "${row["title"]} (part 2)",
            row["mode"], row["captureMode"],
            newStartedAt?.let(Timestamp::from),
            newEndedAt?.let(Timestamp::from),
            journeyUuid
        )

        var firstMovedPointOrigDiscontinuity = false
        if (rightPoints.isNotEmpty()) {
            firstMovedPointOrigDiscontinuity = rightPoints.first().discontinuityBefore
            val updatedPts = jdbc.update(
                """UPDATE road_trip_track_point
                      SET road_trip_id = ?,
                          sequence_no = sequence_no - ?,
                          discontinuity_before = discontinuity_before OR (sequence_no = ?)
                    WHERE user_id = ? AND road_trip_id = ? AND sequence_no > ?""",
                newTripId, pointOffset, rightPoints.first().seq, userId, tripId, request.splitSequenceNo
            )
            if (updatedPts != rightPoints.size) throw staleTopology("Track points changed during split")
            jdbc.update(
                "UPDATE road_trip_entry SET ended_at = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                firstNewEndedAt?.let(Timestamp::from), tripId, userId
            )
        } else {
            jdbc.update(
                "UPDATE road_trip_entry SET row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                tripId, userId
            )
        }

        val lockedSegs = loadSegmentsForUpdate(userId, tripId)
        val movedIds = mutableListOf<String>()
        val straddleRestore = mutableListOf<Map<String, Any?>>()
        val seqShift = if (rightPoints.isNotEmpty()) pointOffset else 0L

        for (seg in lockedSegs) {
            if (seg.startSeq > request.splitSequenceNo) {
                // Fail closed if moving a right-side private segment would unmask any left-side timestamp.
                if (seg.isPrivate && leftPoints.any { it.recordedAt.toEpochMilli() in seg.startMs..seg.endMs }) {
                    throw staleTopology("Cannot move a private time mask overlapping remaining source points")
                }
                val changed = jdbc.update(
                    """UPDATE road_trip_segment
                          SET trip_id = ?, start_sequence_no = start_sequence_no - ?, end_sequence_no = end_sequence_no - ?,
                              row_version = row_version + 1, updated_at = now()
                        WHERE id = ? AND user_id = ? AND trip_id = ?""",
                    newTripId, seqShift, seqShift, seg.id, userId, tripId
                )
                if (changed != 1) throw staleTopology("Trip segments changed during split")
                movedIds += seg.id.toString()
            } else if (seg.startSeq <= request.splitSequenceNo && seg.endSeq > request.splitSequenceNo && rightPoints.isNotEmpty()) {
                val leftSegPts = leftPoints.filter { it.seq in seg.startSeq..request.splitSequenceNo }
                val rightSegPts = rightPoints.filter { it.seq in (request.splitSequenceNo + 1L)..seg.endSeq }
                val leftDist = computeDistance(leftSegPts)
                val rightDist = computeDistance(rightSegPts)
                val clampedSplitMs = request.splitAtEpochMillis.coerceIn(seg.startMs, seg.endMs)
                val leftEndMs = if (seg.isPrivate) {
                    maxOf(leftSegPts.lastOrNull()?.recordedAt?.toEpochMilli() ?: clampedSplitMs, clampedSplitMs)
                        .coerceIn(seg.startMs, seg.endMs)
                } else {
                    (leftSegPts.lastOrNull()?.recordedAt?.toEpochMilli() ?: clampedSplitMs)
                        .coerceIn(seg.startMs, seg.endMs)
                }
                val rightStartMs = if (seg.isPrivate) {
                    minOf(rightSegPts.firstOrNull()?.recordedAt?.toEpochMilli() ?: clampedSplitMs, clampedSplitMs)
                        .coerceIn(seg.startMs, seg.endMs)
                } else {
                    (rightSegPts.firstOrNull()?.recordedAt?.toEpochMilli() ?: clampedSplitMs)
                        .coerceIn(seg.startMs, seg.endMs)
                }
                val rightStartZone = if (rightSegPts.isNotEmpty()) "UTC" else seg.startZoneId
                val rightStartDate = LocalDate.ofInstant(Instant.ofEpochMilli(rightStartMs), ZoneOffset.UTC).toString()
                val rightSegId = UUID.randomUUID()
                val leftUpdated = jdbc.update(
                    """UPDATE road_trip_segment
                          SET end_sequence_no = ?, end_epoch_ms = ?, distance_meters = ?, row_version = row_version + 1, updated_at = now()
                        WHERE id = ? AND user_id = ? AND trip_id = ?""",
                    request.splitSequenceNo, leftEndMs, leftDist, seg.id, userId, tripId
                )
                if (leftUpdated != 1) throw staleTopology("Straddling segment changed during split")
                jdbc.update(
                    """INSERT INTO road_trip_segment(
                           id, user_id, trip_id, mode, confidence, reason, rules_version, provenance, activity_label,
                           start_epoch_ms, end_epoch_ms, start_zone_id, end_zone_id, start_local_date, end_local_date,
                           start_sequence_no, end_sequence_no, distance_meters, elevation_gain_m, linked_flight_id,
                           is_private, is_transit, manual_override, row_version, updated_at
                       ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,now())""",
                    rightSegId, userId, newTripId, seg.mode, seg.confidence, seg.reason, seg.rulesVersion, seg.provenance,
                    seg.activityLabel, rightStartMs, seg.endMs, rightStartZone, seg.endZoneId,
                    rightStartDate, seg.endLocalDate, (rightSegPts.firstOrNull()?.seq ?: (request.splitSequenceNo + 1L)) - seqShift,
                    seg.endSeq - seqShift, rightDist, 0.0, seg.linkedFlightId, seg.isPrivate, seg.isTransit, seg.manualOverride
                )
                movedIds += rightSegId.toString()
                straddleRestore += mapOf(
                    "leftSegmentId" to seg.id.toString(),
                    "rightSegmentId" to rightSegId.toString(),
                    "origEndSeq" to seg.endSeq,
                    "origEndMs" to seg.endMs,
                    "origDistance" to seg.distanceMeters
                )
            }
        }

        requirePrivatePointsStillHidden(hiddenBefore, userId, tripId, newTripId)
        val snapshot = linkedMapOf<String, Any?>(
            "postSegmentVersions" to segmentVersions(userId, tripId, newTripId),
            "splitTripId" to newTripId.toString(),
            "splitSequenceNo" to request.splitSequenceNo,
            "seqShift" to seqShift,
            "movedSegmentIds" to movedIds,
            "movedPointCount" to rightPoints.size,
            "movedPointIds" to rightPoints.map { it.id.toString() },
            "firstMovedPointOrigDiscontinuity" to firstMovedPointOrigDiscontinuity,
            "origEndedAt" to origEndedAt?.toString(),
            "straddleSegments" to straddleRestore
        )
        recordEditOp(userId, tripId, mutationId, "SPLIT", snapshot)
        return mapOf(
            "operationId" to mutationId.toString(),
            "firstTripId" to tripId.toString(),
            "secondTripId" to newTripId.toString(),
            "movedPointCount" to rightPoints.size.toString()
        )
    }

    @Transactional
    fun mergeTrips(userId: UUID, request: MergeRoadTripsRequestDto): Map<String, String> {
        timelineLock.lockIfExists(userId)
        val mutationId = parseUuid(request.clientMutationId, "clientMutationId")
        val firstId = parseUuid(request.firstTripId, "firstTripId")
        val secondId = parseUuid(request.secondTripId, "secondTripId")
        if (firstId == secondId) throw ConflictException("Cannot merge a trip with itself")

        existingEditOp(userId, mutationId)?.let { (opKind, opTripId, _) ->
            if (opKind != "MERGE" || opTripId != firstId) {
                throw ConflictException("clientMutationId already used for another operation", kind = "TRIP_MUTATION_CONFLICT")
            }
            return mapOf("operationId" to mutationId.toString(), "mergedTripId" to firstId.toString())
        }

        // Lock both trips in deterministic UUID order to prevent deadlocks.
        val rows = mutableMapOf<UUID, Triple<String, String, Long>>()
        for (id in listOf(firstId, secondId).sorted()) {
            val info = jdbc.query(
                """SELECT e.capture_mode, e.status, e.row_version
                     FROM road_trip_entry e JOIN activity a ON a.id = e.activity_id AND a.user_id = e.user_id
                    WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL
                    FOR UPDATE OF e""",
                { rs, _ -> Triple(rs.getString("capture_mode"), rs.getString("status"), rs.getLong("row_version")) },
                id, userId
            ).singleOrNull() ?: throw NotFoundException("Road trip not found")
            if (info.first == "GPS_RECORDING" && info.second == "RECORDING") throw activeRecordingConflict()
            rows[id] = info
        }
        val firstVer = rows.getValue(firstId).third
        val secondVer = rows.getValue(secondId).third
        if (request.expectedRowVersion != null && request.expectedRowVersion != firstVer) {
            throw ConflictException("First road trip version conflict", kind = "ROW_VERSION_CONFLICT")
        }
        if (request.secondExpectedRowVersion != null && request.secondExpectedRowVersion != secondVer) {
            throw ConflictException("Second road trip version conflict", kind = "ROW_VERSION_CONFLICT")
        }

        val hiddenBefore = privatePointIds(userId, firstId, secondId)
        val firstPoints = loadPoints(userId, firstId)
        val secondPoints = loadPoints(userId, secondId)
        val maxFirstPointSeq = firstPoints.maxOfOrNull { it.seq } ?: -1L
        val firstSegs = loadSegmentsForUpdate(userId, firstId)
        val secondSegs = loadSegmentsForUpdate(userId, secondId)
        val maxFirstSegSeq = firstSegs.maxOfOrNull { it.endSeq } ?: -1L
        val offset = if (firstSegs.isNotEmpty() || firstPoints.isNotEmpty() || secondPoints.isNotEmpty()) {
            maxOf(maxFirstPointSeq, maxFirstSegSeq) + 1L
        } else {
            0L
        }
        val origFirstEndedAt = jdbc.queryForObject(
            "SELECT ended_at FROM road_trip_entry WHERE id = ? AND user_id = ?",
            Timestamp::class.java, firstId, userId
        )?.toInstant()
        val origFirstTitle = jdbc.queryForObject(
            "SELECT title FROM road_trip_entry WHERE id = ? AND user_id = ?",
            String::class.java, firstId, userId
        )

        var firstMovedPointOrigDiscontinuity = false
        if (secondPoints.isNotEmpty()) {
            firstMovedPointOrigDiscontinuity = secondPoints.first().discontinuityBefore
            val updatedPts = jdbc.update(
                """UPDATE road_trip_track_point
                      SET road_trip_id = ?,
                          sequence_no = sequence_no + ?,
                          discontinuity_before = discontinuity_before OR (sequence_no = ?)
                    WHERE user_id = ? AND road_trip_id = ?""",
                firstId, offset, secondPoints.first().seq, userId, secondId
            )
            if (updatedPts != secondPoints.size) throw staleTopology("Track points changed during merge")
        }

        val movedIds = secondSegs.map { it.id.toString() }
        val movedCount = jdbc.update(
            """UPDATE road_trip_segment
                  SET trip_id = ?,
                      start_sequence_no = start_sequence_no + ?,
                      end_sequence_no = end_sequence_no + ?,
                      row_version = row_version + 1,
                      updated_at = now()
                WHERE user_id = ? AND trip_id = ?""",
            firstId, offset, offset, userId, secondId
        )
        if (movedCount != secondSegs.size) throw staleTopology("Trip segments changed during merge")

        val mergedEndedAt = listOfNotNull(origFirstEndedAt, secondPoints.lastOrNull()?.recordedAt).maxOrNull()
        jdbc.update(
            """UPDATE road_trip_entry
                  SET title = COALESCE(?, title),
                      ended_at = COALESCE(?, ended_at),
                      row_version = row_version + 1,
                      updated_at = now()
                WHERE id = ? AND user_id = ?""",
            request.mergedTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(140),
            mergedEndedAt?.let(Timestamp::from),
            firstId, userId
        )

        val secondActivityId = jdbc.queryForObject(
            "SELECT activity_id FROM road_trip_entry WHERE id = ? AND user_id = ?",
            UUID::class.java, secondId, userId
        )
        if (secondActivityId != null) {
            jdbc.update(
                "UPDATE activity SET status_before_delete = status, status = 'SOFT_DELETED', deleted_at = now(), updated_at = now() WHERE id = ? AND user_id = ?",
                secondActivityId, userId
            )
        }

        requirePrivatePointsStillHidden(hiddenBefore, userId, firstId, secondId)
        recordEditOp(
            userId, firstId, mutationId, "MERGE",
            linkedMapOf(
                "postSegmentVersions" to segmentVersions(userId, firstId, secondId),
                "mergedSecondTripId" to secondId.toString(),
                "movedSegmentIds" to movedIds,
                "movedPointIds" to secondPoints.map { it.id.toString() },
                "movedPointCount" to secondPoints.size,
                "seqOffset" to offset,
                "firstMovedPointOrigDiscontinuity" to firstMovedPointOrigDiscontinuity,
                "origFirstEndedAt" to origFirstEndedAt?.toString(),
                "origFirstTitle" to origFirstTitle
            )
        )
        return mapOf(
            "operationId" to mutationId.toString(),
            "mergedTripId" to firstId.toString(),
            "movedPointCount" to secondPoints.size.toString()
        )
    }

    @Transactional
    fun undoLastOp(userId: UUID, tripId: UUID): Map<String, Any> {
        timelineLock.lockIfExists(userId)
        ensureTripOwned(userId, tripId)
        val op = jdbc.query(
            """SELECT o.id, o.op_kind, o.snapshot_json::text AS snap
                 FROM road_trip_edit_op o
                WHERE o.user_id = ? AND o.trip_id = ? AND o.op_kind <> 'UNDO'
                  AND NOT EXISTS (
                      SELECT 1 FROM road_trip_edit_op u
                       WHERE u.user_id = o.user_id AND u.op_kind = 'UNDO'
                         AND u.snapshot_json->>'undoneOpId' = o.id::text
                  )
                ORDER BY o.created_at DESC LIMIT 1""".trimIndent(),
            { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("op_kind"), rs.getString("snap")) },
            userId, tripId
        ).firstOrNull() ?: throw NotFoundException("No editable operation to undo")

        val node = objectMapper.readTree(op.third)
        when (op.second) {
            "MERGE" -> undoMerge(userId, tripId, node)
            "SPLIT" -> undoSplit(userId, tripId, node)
            else -> throw ConflictException("This operation cannot be undone through topology history", kind = "TRIP_UNDO_UNSUPPORTED")
        }
        recordEditOp(userId, tripId, UUID.randomUUID(), "UNDO", mapOf("undoneOpId" to op.first.toString(), "undoneKind" to op.second))
        return mapOf("undoneOpId" to op.first.toString(), "undoneKind" to op.second)
    }

    private fun undoMerge(userId: UUID, tripId: UUID, node: JsonNode) {
        val secondId = snapshotUuid(node.get("mergedSecondTripId"))
        val moved = snapshotSegmentIds(node)
        if (secondId == tripId) throw staleTopology("Invalid merge history")
        ensureNotActivelyRecording(userId, tripId, secondId)
        requireUnchangedSegmentVersions(node, userId, tripId, secondId)
        val hiddenBefore = privatePointIds(userId, tripId, secondId)
        val expectedPointIds = optionalUuidList(node.get("movedPointIds"))
        val seqOffset = node.get("seqOffset")?.asLong() ?: 0L
        if (expectedPointIds == null && hasAnyPoints(userId, tripId, secondId)) {
            throw activeRecordingConflict()
        }
        val currentFirstSegs = lockedSegmentIds(userId, tripId)
        val currentSecondSegs = lockedSegmentIds(userId, secondId)
        if (!currentFirstSegs.containsAll(moved) || currentSecondSegs.isNotEmpty()) {
            throw staleTopology("Merge cannot be undone because segment ownership changed")
        }
        if (expectedPointIds != null && expectedPointIds.isNotEmpty()) {
            val actualIds = jdbc.query(
                "SELECT id FROM road_trip_track_point WHERE user_id = ? AND road_trip_id = ? AND sequence_no >= ? ORDER BY sequence_no FOR UPDATE",
                { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, tripId, seqOffset
            )
            if (actualIds.toSet() != expectedPointIds.toSet() || hasAnyPoints(userId, secondId)) {
                throw staleTopology("Merge cannot be undone because track points changed")
            }
            val origDisc = node.get("firstMovedPointOrigDiscontinuity")?.asBoolean() ?: false
            jdbc.update(
                """UPDATE road_trip_track_point
                      SET road_trip_id = ?, sequence_no = sequence_no - ?,
                          discontinuity_before = CASE WHEN id = ? THEN ? ELSE discontinuity_before END
                    WHERE user_id = ? AND road_trip_id = ? AND sequence_no >= ?""",
                secondId, seqOffset, expectedPointIds.first(), origDisc, userId, tripId, seqOffset
            )
        }
        for (id in moved) {
            val changed = jdbc.update(
                """UPDATE road_trip_segment
                      SET trip_id = ?, start_sequence_no = start_sequence_no - ?, end_sequence_no = end_sequence_no - ?,
                          row_version = row_version + 1, updated_at = now()
                    WHERE id = ? AND user_id = ? AND trip_id = ?""",
                secondId, seqOffset, seqOffset, id, userId, tripId
            )
            if (changed != 1) throw staleTopology("Segment no longer belongs to its original trip")
        }
        val origEnd = node.get("origFirstEndedAt")?.asString()?.takeIf { it.isNotBlank() }?.let(Instant::parse)
        val origTitle = node.get("origFirstTitle")?.asString()?.takeIf { it.isNotBlank() }
        jdbc.update(
            "UPDATE road_trip_entry SET title = COALESCE(?, title), ended_at = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
            origTitle, origEnd?.let(Timestamp::from), tripId, userId
        )
        val restored = jdbc.update(
            """UPDATE activity a SET status = COALESCE(a.status_before_delete, 'COMPLETED'), deleted_at = NULL, updated_at = now()
               FROM road_trip_entry e WHERE e.id = ? AND e.user_id = ? AND a.id = e.activity_id AND a.user_id = e.user_id
                 AND a.status = 'SOFT_DELETED' AND a.deleted_at IS NOT NULL""".trimIndent(),
            secondId, userId
        )
        if (restored != 1) throw staleTopology("The merged trip has already been changed")
        requirePrivatePointsStillHidden(hiddenBefore, userId, tripId, secondId)
    }

    private fun undoSplit(userId: UUID, tripId: UUID, node: JsonNode) {
        val splitId = snapshotUuid(node.get("splitTripId"))
        val moved = snapshotSegmentIds(node)
        if (splitId == tripId) throw staleTopology("Invalid split history")
        ensureNotActivelyRecording(userId, tripId, splitId)
        requireUnchangedSegmentVersions(node, userId, tripId, splitId)
        val hiddenBefore = privatePointIds(userId, tripId, splitId)
        val expectedPointIds = optionalUuidList(node.get("movedPointIds"))
        val seqShift = node.get("seqShift")?.asLong() ?: 0L
        if (expectedPointIds == null && hasAnyPoints(userId, tripId, splitId)) {
            throw activeRecordingConflict()
        }
        if (lockedSegmentIds(userId, splitId) != moved) {
            throw staleTopology("Split cannot be undone because segment ownership changed")
        }
        val straddles = node.get("straddleSegments")?.takeIf { it.isArray }?.values().orEmpty().toList()
        // Validate every straddling left half BEFORE deleting any right half!
        val leftRows = straddles.map { s ->
            val leftId = snapshotUuid(s.get("leftSegmentId"))
            val rightId = snapshotUuid(s.get("rightSegmentId"))
            val origEndSeq = s.get("origEndSeq").asLong()
            val origEndMs = s.get("origEndMs").asLong()
            val origDistance = s.get("origDistance").asDouble()
            val exists = jdbc.query(
                "SELECT start_sequence_no, start_epoch_ms FROM road_trip_segment WHERE id = ? AND user_id = ? AND trip_id = ? FOR UPDATE",
                { rs, _ -> rs.getLong(1) to rs.getLong(2) }, leftId, userId, tripId
            ).singleOrNull() ?: throw staleTopology("Straddling left segment was moved or deleted")
            if (exists.first > origEndSeq || exists.second > origEndMs) {
                throw staleTopology("Straddling left segment bounds no longer match snapshot")
            }
            Triple(leftId to rightId, origEndSeq to origEndMs, origDistance)
        }
        if (expectedPointIds != null && expectedPointIds.isNotEmpty()) {
            val actualSplitPoints = jdbc.query(
                "SELECT id FROM road_trip_track_point WHERE user_id = ? AND road_trip_id = ? ORDER BY sequence_no FOR UPDATE",
                { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, splitId
            )
            if (actualSplitPoints.toSet() != expectedPointIds.toSet()) {
                throw staleTopology("Split cannot be undone because track points changed")
            }
            val origDisc = node.get("firstMovedPointOrigDiscontinuity")?.asBoolean() ?: false
            jdbc.update(
                """UPDATE road_trip_track_point
                      SET road_trip_id = ?, sequence_no = sequence_no + ?,
                          discontinuity_before = CASE WHEN id = ? THEN ? ELSE discontinuity_before END
                    WHERE user_id = ? AND road_trip_id = ?""",
                tripId, seqShift, expectedPointIds.first(), origDisc, userId, splitId
            )
        }
        val straddleRightIds = leftRows.map { it.first.second }.toSet()
        for (id in moved - straddleRightIds) {
            val changed = jdbc.update(
                """UPDATE road_trip_segment
                      SET trip_id = ?, start_sequence_no = start_sequence_no + ?, end_sequence_no = end_sequence_no + ?,
                          row_version = row_version + 1, updated_at = now()
                    WHERE id = ? AND user_id = ? AND trip_id = ?""",
                tripId, seqShift, seqShift, id, userId, splitId
            )
            if (changed != 1) throw staleTopology("Segment no longer belongs to its original trip")
        }
        for ((ids, bounds, origDistance) in leftRows) {
            val deletedRight = jdbc.update("DELETE FROM road_trip_segment WHERE id = ? AND user_id = ? AND trip_id = ?", ids.second, userId, splitId)
            if (deletedRight != 1) throw staleTopology("Straddling right segment changed before undo")
            val restoredLeft = jdbc.update(
                """UPDATE road_trip_segment
                      SET end_sequence_no = ?, end_epoch_ms = ?, distance_meters = ?, row_version = row_version + 1, updated_at = now()
                    WHERE id = ? AND user_id = ? AND trip_id = ?""",
                bounds.first, bounds.second, origDistance, ids.first, userId, tripId
            )
            if (restoredLeft != 1) throw staleTopology("Straddling left segment changed before undo")
        }
        val origEnd = node.get("origEndedAt")?.asString()?.takeIf { it.isNotBlank() }?.let(Instant::parse)
        jdbc.update(
            "UPDATE road_trip_entry SET ended_at = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
            origEnd?.let(Timestamp::from), tripId, userId
        )
        val deleted = jdbc.update(
            """UPDATE activity a SET status_before_delete = a.status, status = 'SOFT_DELETED', deleted_at = now(), updated_at = now()
               FROM road_trip_entry e WHERE e.id = ? AND e.user_id = ? AND a.id = e.activity_id AND a.user_id = e.user_id
                 AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            splitId, userId
        )
        if (deleted != 1) throw staleTopology("The split trip has already been changed")
        requirePrivatePointsStillHidden(hiddenBefore, userId, tripId, splitId)
    }

    private fun ensureNotActivelyRecording(userId: UUID, vararg tripIds: UUID) {
        for (id in tripIds.distinct().sorted()) {
            val recording = jdbc.query(
                "SELECT capture_mode, status FROM road_trip_entry WHERE user_id = ? AND id = ? FOR UPDATE",
                { rs, _ -> rs.getString("capture_mode") == "GPS_RECORDING" && rs.getString("status") == "RECORDING" },
                userId, id
            ).singleOrNull() ?: throw NotFoundException("Road trip not found")
            if (recording) throw activeRecordingConflict()
        }
    }

    private fun hasAnyPoints(userId: UUID, vararg tripIds: UUID): Boolean = tripIds.any { id ->
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM road_trip_track_point WHERE user_id = ? AND road_trip_id = ?)",
            Boolean::class.java, userId, id
        ) == true
    }

    private fun loadPoints(userId: UUID, tripId: UUID): List<TrackPointRow> = jdbc.query(
        """SELECT id, sequence_no, recorded_at, latitude, longitude, discontinuity_before
             FROM road_trip_track_point
            WHERE user_id = ? AND road_trip_id = ?
            ORDER BY sequence_no ASC FOR UPDATE""",
        { rs, _ ->
            TrackPointRow(
                id = rs.getObject("id", UUID::class.java),
                seq = rs.getLong("sequence_no"),
                recordedAt = rs.getTimestamp("recorded_at").toInstant(),
                lat = rs.getDouble("latitude"),
                lon = rs.getDouble("longitude"),
                discontinuityBefore = rs.getBoolean("discontinuity_before")
            )
        }, userId, tripId
    )

    private fun loadSegmentsForUpdate(userId: UUID, tripId: UUID): List<SegmentRow> = jdbc.query(
        """SELECT id, start_sequence_no, end_sequence_no, start_epoch_ms, end_epoch_ms, distance_meters,
                  is_private, manual_override, mode, confidence, reason, rules_version, provenance, activity_label,
                  start_zone_id, end_zone_id, start_local_date, end_local_date, elevation_gain_m, linked_flight_id, is_transit
             FROM road_trip_segment WHERE user_id = ? AND trip_id = ? ORDER BY start_sequence_no ASC FOR UPDATE""",
        { rs, _ ->
            SegmentRow(
                id = rs.getObject("id", UUID::class.java),
                startSeq = rs.getLong("start_sequence_no"),
                endSeq = rs.getLong("end_sequence_no"),
                startMs = rs.getLong("start_epoch_ms"),
                endMs = rs.getLong("end_epoch_ms"),
                distanceMeters = rs.getDouble("distance_meters"),
                isPrivate = rs.getBoolean("is_private"),
                manualOverride = rs.getBoolean("manual_override"),
                mode = rs.getString("mode"),
                confidence = rs.getDouble("confidence"),
                reason = rs.getString("reason"),
                rulesVersion = rs.getString("rules_version"),
                provenance = rs.getString("provenance"),
                activityLabel = rs.getString("activity_label"),
                startZoneId = rs.getString("start_zone_id"),
                endZoneId = rs.getString("end_zone_id"),
                startLocalDate = rs.getString("start_local_date"),
                endLocalDate = rs.getString("end_local_date"),
                elevationGainMeters = rs.getDouble("elevation_gain_m"),
                linkedFlightId = rs.getObject("linked_flight_id", UUID::class.java),
                isTransit = rs.getBoolean("is_transit")
            )
        }, userId, tripId
    )

    private fun computeDistance(points: List<TrackPointRow>): Double =
        points.zipWithNext().sumOf { (a, b) ->
            if (b.discontinuityBefore) 0.0 else AutopilotGeo.distanceMeters(a.lat, a.lon, b.lat, b.lon)
        }

    /** Snapshot every segment, including the unmoved half. A privacy or bounds
     * edit between topology and undo is a new intent that undo must not erase. */
    private fun segmentVersions(userId: UUID, vararg tripIds: UUID): List<Map<String, Any>> =
        tripIds.sorted().flatMap { tripId ->
            jdbc.query(
                "SELECT id, row_version FROM road_trip_segment WHERE user_id = ? AND trip_id = ? ORDER BY id FOR UPDATE",
                { rs, _ -> mapOf("id" to rs.getObject("id", UUID::class.java).toString(),
                    "trip" to tripId.toString(), "version" to rs.getLong("row_version")) },
                userId, tripId
            )
        }

    private fun requireUnchangedSegmentVersions(node: JsonNode, userId: UUID, vararg tripIds: UUID) {
        val expected = node.get("postSegmentVersions")?.takeIf { it.isArray }?.values()?.map { item ->
            val id = snapshotUuid(item.get("id"))
            val trip = snapshotUuid(item.get("trip"))
            val version = item.get("version")?.takeIf { it.isIntegralNumber }?.asLong()
                ?: throw staleTopology("Incomplete segment version history")
            mapOf("id" to id.toString(), "trip" to trip.toString(), "version" to version)
        } ?: throw staleTopology("Trip topology history lacks exact segment versions")
        if (expected != segmentVersions(userId, *tripIds)) throw staleTopology("Trip segments changed since the topology edit")
    }

    /** The same sequence-and-time privacy predicates used by the public track
     * projection. Track ownership changes must not turn a hidden fix public. */
    private fun privatePointIds(userId: UUID, vararg tripIds: UUID): Set<UUID> =
        tripIds.flatMap { tripId ->
            jdbc.query(
                """SELECT p.id FROM road_trip_track_point p
                   WHERE p.user_id = ? AND p.road_trip_id = ? AND EXISTS (
                       SELECT 1 FROM road_trip_segment s
                       WHERE s.user_id = p.user_id AND s.trip_id = p.road_trip_id AND s.is_private
                         AND (p.sequence_no BETWEEN s.start_sequence_no AND s.end_sequence_no
                           OR floor(extract(epoch FROM p.recorded_at) * 1000) BETWEEN s.start_epoch_ms AND s.end_epoch_ms)
                   )""",
                { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, tripId
            )
        }.toSet()

    private fun requirePrivatePointsStillHidden(before: Set<UUID>, userId: UUID, vararg tripIds: UUID) {
        if (before.isNotEmpty() && !privatePointIds(userId, *tripIds).containsAll(before)) {
            throw staleTopology("The topology edit would disclose protected track points")
        }
    }

    private fun lockedSegmentIds(userId: UUID, tripId: UUID): Set<UUID> = jdbc.query(
        "SELECT id FROM road_trip_segment WHERE user_id = ? AND trip_id = ? FOR UPDATE",
        { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, tripId
    ).toSet()

    private fun ensureTripOwned(userId: UUID, tripId: UUID) {
        val count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM road_trip_entry e JOIN activity a ON a.id = e.activity_id WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL",
            Int::class.java, tripId, userId
        ) ?: 0
        if (count == 0) throw NotFoundException("Road trip not found")
    }

    private fun existingEditOp(userId: UUID, mutationId: UUID): Triple<String, UUID, JsonNode>? =
        jdbc.query(
            "SELECT op_kind, trip_id, snapshot_json::text FROM road_trip_edit_op WHERE user_id = ? AND client_mutation_id = ?",
            { rs, _ -> Triple(rs.getString(1), rs.getObject(2, UUID::class.java), objectMapper.readTree(rs.getString(3))) },
            userId, mutationId
        ).firstOrNull()

    private fun recordEditOp(userId: UUID, tripId: UUID, mutationId: UUID, kind: String, snapshot: Map<String, Any?>) {
        val json = objectMapper.writeValueAsString(snapshot)
        jdbc.update(
            "INSERT INTO road_trip_edit_op(id, user_id, trip_id, client_mutation_id, op_kind, snapshot_json) VALUES (?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT (user_id, client_mutation_id) DO NOTHING",
            UUID.randomUUID(), userId, tripId, mutationId, kind, json
        )
    }

    private fun staleTopology(message: String) = ConflictException(message, kind = "TRIP_SEGMENT_OWNERSHIP_CONFLICT")
    private fun activeRecordingConflict() = ConflictException(
        "GPS trip split, merge or topology undo is unavailable until recorded point privacy can be preserved",
        kind = "GPS_TRACK_TOPOLOGY_UNSUPPORTED"
    )
    private fun snapshotUuid(node: JsonNode?): UUID =
        node?.let { runCatching { UUID.fromString(it.asString()) }.getOrNull() }
            ?: throw staleTopology("Incomplete or invalid trip topology history")
    private fun snapshotSegmentIds(node: JsonNode): Set<UUID> {
        val ids = node.get("movedSegmentIds")?.takeIf { it.isArray }
            ?: throw staleTopology("Trip topology history does not identify its original segments")
        val parsed = ids.values().map { snapshotUuid(it) }
        if (parsed.size != parsed.toSet().size) throw staleTopology("Invalid duplicate segment history")
        return parsed.toSet()
    }
    private fun optionalUuidList(node: JsonNode?): List<UUID>? =
        node?.takeIf { it.isArray }?.values()?.map { snapshotUuid(it) }
}

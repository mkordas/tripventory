package io.tripventory.autopilot

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.domain.SnapshotTokenCodec
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTogetherSegmentSummaryDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.JsonNode
import java.security.SecureRandom
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

private val ALLOWED_PROVENANCE = setOf("OBSERVED", "INFERRED", "PLANNED", "RECONSTRUCTED", "UNKNOWN", "MANUAL_OVERRIDE")
private val ALLOWED_PROFILES = setOf("SMART", "PRECISION", "BATTERY_SAVER")
private val ALLOWED_POLICIES = setOf("NEW_TRIP_AFTER_DESTINATION_FLIGHT", "SINGLE_JOURNEY_UNTIL_RETURN", "ASK_WHEN_AMBIGUOUS")
private val ALLOWED_ROLES = setOf("CO_TRAVELER", "GUEST", "OBSERVER")
private val ALLOWED_SCOPES = setOf("TRIP", "SEGMENT", "JOURNEY")

@Service
class RoadTripSegmentService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val objectMapper: ObjectMapper
) {
    fun listSegments(userId: UUID, tripId: UUID): List<RoadTripSegmentDto> {
        ensureTripOwned(userId, tripId)
        return jdbc.query(
            """SELECT id, trip_id, mode, confidence, reason, rules_version, provenance, activity_label,
                      start_epoch_ms, end_epoch_ms, start_zone_id, end_zone_id, start_local_date, end_local_date,
                      start_sequence_no, end_sequence_no, distance_meters, elevation_gain_m, linked_flight_id,
                      is_private, is_transit, manual_override, row_version
                 FROM road_trip_segment
                WHERE user_id = ? AND trip_id = ?
                ORDER BY start_sequence_no ASC, start_epoch_ms ASC""".trimIndent(),
            { rs, _ ->
                RoadTripSegmentDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    tripId = rs.getObject("trip_id", UUID::class.java).toString(),
                    mode = rs.getString("mode"),
                    confidence = rs.getDouble("confidence"),
                    reason = rs.getString("reason"),
                    rulesVersion = rs.getString("rules_version"),
                    provenance = rs.getString("provenance"),
                    activityLabel = rs.getString("activity_label"),
                    startEpochMillis = rs.getLong("start_epoch_ms"),
                    endEpochMillis = rs.getLong("end_epoch_ms"),
                    startZoneId = rs.getString("start_zone_id"),
                    endZoneId = rs.getString("end_zone_id"),
                    startLocalDate = rs.getString("start_local_date"),
                    endLocalDate = rs.getString("end_local_date"),
                    startSequenceNo = rs.getLong("start_sequence_no"),
                    endSequenceNo = rs.getLong("end_sequence_no"),
                    distanceMeters = rs.getDouble("distance_meters"),
                    elevationGainMeters = rs.getDouble("elevation_gain_m"),
                    linkedFlightId = rs.getObject("linked_flight_id", UUID::class.java)?.toString(),
                    isPrivate = rs.getBoolean("is_private"),
                    isTransit = rs.getBoolean("is_transit"),
                    manualOverride = rs.getBoolean("manual_override"),
                    rowVersion = rs.getLong("row_version")
                )
            },
            userId, tripId
        )
    }

    @Transactional
    fun upsertSegments(userId: UUID, tripId: UUID, incoming: List<RoadTripSegmentDto>): List<RoadTripSegmentDto> {
        timelineLock.lockIfExists(userId)
        ensureTripOwned(userId, tripId)
        require(incoming.size <= 500) { "Too many segments in one batch" }

        // Preserve any existing manual overrides unless the incoming row is explicitly MANUAL_OVERRIDE.
        val existingManualIds = jdbc.query(
            "SELECT id FROM road_trip_segment WHERE user_id = ? AND trip_id = ? AND manual_override = TRUE",
            { rs, _ -> rs.getObject("id", UUID::class.java) },
            userId, tripId
        ).toSet()

        val prior = listSegments(userId, tripId)
        for (seg in incoming) {
            val segId = stableUuidOrNull(seg.id) ?: UUID.nameUUIDFromBytes("seg:$userId:$tripId:${seg.id}".toByteArray())
            if (segId in existingManualIds && !seg.manualOverride) continue
            require(seg.provenance in ALLOWED_PROVENANCE) { "Unsupported provenance ${seg.provenance}" }
            require(seg.confidence in 0.0..1.0) { "Confidence out of range" }
            require(seg.endEpochMillis >= seg.startEpochMillis) { "Invalid segment timestamps" }
            require(seg.endSequenceNo >= seg.startSequenceNo) { "Invalid segment sequence range" }
            require(seg.distanceMeters >= 0.0 && seg.distanceMeters.isFinite()) { "Invalid segment distance" }
            val flightUuid = seg.linkedFlightId?.let { parseUuidOwnedFlight(userId, it) }

            val changed = jdbc.update(
                """INSERT INTO road_trip_segment(
                       id, user_id, trip_id, mode, confidence, reason, rules_version, provenance, activity_label,
                       start_epoch_ms, end_epoch_ms, start_zone_id, end_zone_id, start_local_date, end_local_date,
                       start_sequence_no, end_sequence_no, distance_meters, elevation_gain_m, linked_flight_id,
                       is_private, is_transit, manual_override, row_version, updated_at
                   ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,1,now())
                   ON CONFLICT (id) DO UPDATE SET
                       mode = EXCLUDED.mode,
                       confidence = EXCLUDED.confidence,
                       reason = EXCLUDED.reason,
                       rules_version = EXCLUDED.rules_version,
                       provenance = EXCLUDED.provenance,
                       activity_label = EXCLUDED.activity_label,
                       start_epoch_ms = EXCLUDED.start_epoch_ms,
                       end_epoch_ms = EXCLUDED.end_epoch_ms,
                       start_zone_id = EXCLUDED.start_zone_id,
                       end_zone_id = EXCLUDED.end_zone_id,
                       start_local_date = EXCLUDED.start_local_date,
                       end_local_date = EXCLUDED.end_local_date,
                       start_sequence_no = EXCLUDED.start_sequence_no,
                       end_sequence_no = EXCLUDED.end_sequence_no,
                       distance_meters = EXCLUDED.distance_meters,
                       elevation_gain_m = EXCLUDED.elevation_gain_m,
                       linked_flight_id = EXCLUDED.linked_flight_id,
                       is_private = EXCLUDED.is_private,
                       is_transit = EXCLUDED.is_transit,
                       manual_override = EXCLUDED.manual_override,
                       row_version = road_trip_segment.row_version + 1,
                       updated_at = now()
                   WHERE road_trip_segment.user_id = EXCLUDED.user_id AND road_trip_segment.trip_id = EXCLUDED.trip_id""".trimIndent(),
                segId, userId, tripId, seg.mode.uppercase().take(32), seg.confidence, seg.reason.take(120),
                seg.rulesVersion.take(64), seg.provenance, seg.activityLabel?.take(64),
                seg.startEpochMillis, seg.endEpochMillis, seg.startZoneId.take(64), seg.endZoneId.take(64),
                seg.startLocalDate.take(16), seg.endLocalDate.take(16), seg.startSequenceNo, seg.endSequenceNo,
                seg.distanceMeters, seg.elevationGainMeters.coerceAtLeast(0.0), flightUuid,
                seg.isPrivate, seg.isTransit, seg.manualOverride
            )
            if (changed != 1) throw staleTopology("Segment no longer belongs to this trip")
        }
        recordEditOp(userId, tripId, UUID.randomUUID(), "SEGMENTS_UPSERT", mapOf("priorSegments" to prior))
        return listSegments(userId, tripId)
    }

    @Transactional
    fun updateMetadata(userId: UUID, tripId: UUID, request: UpdateRoadTripMetadataRequestDto) {
        timelineLock.lockIfExists(userId)
        ensureTripOwned(userId, tripId)
        val journeyUuid = request.journeyId?.let {
            val id = parseUuid(it, "journeyId")
            val owned = jdbc.queryForObject(
                "SELECT COUNT(*) FROM travel_journey WHERE id = ? AND user_id = ?",
                Int::class.java, id, userId
            ) ?: 0
            if (owned == 0) throw NotFoundException("Journey not found")
            id
        }
        val title = request.title?.trim()?.takeIf { it.isNotEmpty() }?.take(140)
        val updated = if (request.expectedRowVersion != null) {
            jdbc.update(
                """UPDATE road_trip_entry
                      SET title = COALESCE(?, title),
                          notes = COALESCE(?, notes),
                          journey_id = COALESCE(?, journey_id),
                          row_version = row_version + 1,
                          updated_at = now()
                    WHERE id = ? AND user_id = ? AND row_version = ?""".trimIndent(),
                title, request.notes?.take(2_000), journeyUuid, tripId, userId, request.expectedRowVersion
            )
        } else {
            jdbc.update(
                """UPDATE road_trip_entry
                      SET title = COALESCE(?, title),
                          notes = COALESCE(?, notes),
                          journey_id = COALESCE(?, journey_id),
                          row_version = row_version + 1,
                          updated_at = now()
                    WHERE id = ? AND user_id = ?""".trimIndent(),
                title, request.notes?.take(2_000), journeyUuid, tripId, userId
            )
        }
        if (updated == 0) throw ConflictException("Road trip version conflict")
        recordEditOp(userId, tripId, UUID.randomUUID(), "METADATA", mapOf("title" to (title ?: ""), "journeyId" to (journeyUuid?.toString() ?: "")))
    }

    @Transactional
    fun splitTrip(userId: UUID, tripId: UUID, request: SplitRoadTripRequestDto): Map<String, String> {
        timelineLock.lockIfExists(userId)
        val mutationId = parseUuid(request.clientMutationId, "clientMutationId")
        existingEditOpId(userId, mutationId)?.let { return mapOf("operationId" to it.toString(), "tripId" to tripId.toString()) }
        val row = jdbc.query(
            """SELECT e.id, e.activity_id, e.title, e.travel_mode, e.capture_mode, e.status, e.journey_id
                 FROM road_trip_entry e
                 JOIN activity a ON a.id = e.activity_id AND a.user_id = e.user_id
                WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL""".trimIndent(),
            { rs, _ ->
                mapOf(
                    "activityId" to rs.getObject("activity_id", UUID::class.java).toString(),
                    "title" to rs.getString("title"),
                    "mode" to rs.getString("travel_mode"),
                    "captureMode" to rs.getString("capture_mode"),
                    "status" to rs.getString("status"),
                    "journeyId" to (rs.getObject("journey_id", UUID::class.java)?.toString() ?: "")
                )
            },
            tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip not found")

        ensureNoCapturedTrackTopologyEdit(userId, tripId)
        val newActivityId = UUID.randomUUID()
        val newTripId = UUID.randomUUID()
        val splitInstant = Instant.ofEpochMilli(request.splitAtEpochMillis)
        val journeyUuid = row["journeyId"]?.takeIf { it.isNotBlank() }?.let(UUID::fromString)

        val isGps = row["captureMode"] == "GPS_RECORDING"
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
            if (isGps) Timestamp.from(splitInstant) else null,
            if (isGps) Timestamp.from(splitInstant) else null,
            journeyUuid
        )
        val movedIds = jdbc.query(
            "SELECT id FROM road_trip_segment WHERE user_id = ? AND trip_id = ? AND start_sequence_no > ? FOR UPDATE",
            { rs, _ -> rs.getObject("id", UUID::class.java).toString() },
            userId, tripId, request.splitSequenceNo
        )
        val movedCount = jdbc.update(
            "UPDATE road_trip_segment SET trip_id = ?, row_version = row_version + 1, updated_at = now() WHERE user_id = ? AND trip_id = ? AND start_sequence_no > ?",
            newTripId, userId, tripId, request.splitSequenceNo
        )
        if (movedCount != movedIds.size) throw staleTopology("Trip segments changed during split")
        recordEditOp(userId, tripId, mutationId, "SPLIT", mapOf("splitTripId" to newTripId.toString(), "splitSequenceNo" to request.splitSequenceNo, "movedSegmentIds" to movedIds))
        return mapOf("operationId" to mutationId.toString(), "firstTripId" to tripId.toString(), "secondTripId" to newTripId.toString())
    }

    @Transactional
    fun mergeTrips(userId: UUID, request: MergeRoadTripsRequestDto): Map<String, String> {
        timelineLock.lockIfExists(userId)
        val mutationId = parseUuid(request.clientMutationId, "clientMutationId")
        val firstId = parseUuid(request.firstTripId, "firstTripId")
        val secondId = parseUuid(request.secondTripId, "secondTripId")
        if (firstId == secondId) throw ConflictException("Cannot merge a trip with itself")
        ensureTripOwned(userId, firstId)
        ensureTripOwned(userId, secondId)
        existingEditOpId(userId, mutationId)?.let { return mapOf("operationId" to it.toString(), "mergedTripId" to firstId.toString()) }
        ensureNoCapturedTrackTopologyEdit(userId, firstId, secondId)

        val movedIds = jdbc.query(
            "SELECT id FROM road_trip_segment WHERE user_id = ? AND trip_id = ? FOR UPDATE",
            { rs, _ -> rs.getObject("id", UUID::class.java).toString() },
            userId, secondId
        )
        val movedCount = jdbc.update(
            "UPDATE road_trip_segment SET trip_id = ?, row_version = row_version + 1, updated_at = now() WHERE user_id = ? AND trip_id = ?",
            firstId, userId, secondId
        )
        if (movedCount != movedIds.size) throw staleTopology("Trip segments changed during merge")
        if (!request.mergedTitle.isNullOrBlank()) {
            jdbc.update(
                "UPDATE road_trip_entry SET title = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                request.mergedTitle!!.trim().take(140), firstId, userId
            )
        }
        // Soft-delete the absorbed trip (preserves history/audit per OD-08).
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
        recordEditOp(userId, firstId, mutationId, "MERGE", mapOf("mergedSecondTripId" to secondId.toString(), "movedSegmentIds" to movedIds))
        return mapOf("operationId" to mutationId.toString(), "mergedTripId" to firstId.toString())
    }

    @Transactional
    fun flightSplit(userId: UUID, tripId: UUID, request: FlightSplitRequestDto): FlightSplitResponseDto {
        timelineLock.lockIfExists(userId)
        val mutationId = parseUuid(request.clientMutationId, "clientMutationId")
        val flightId = parseUuidOwnedFlight(userId, request.flightSegmentId)
        ensureTripOwned(userId, tripId)
        existingEditOpId(userId, mutationId)?.let {
            val previous = jdbc.query(
                """SELECT snapshot_json->>'flightId', snapshot_json->>'nextTripId',
                          snapshot_json->>'finishMs', snapshot_json->>'startMs'
                     FROM road_trip_edit_op
                    WHERE id = ? AND user_id = ? AND trip_id = ? AND op_kind = 'FLIGHT_SPLIT'""",
                { rs, _ -> List(4) { index -> rs.getString(index + 1) } }, it, userId, tripId
            ).singleOrNull()
            require(previous != null && previous[0] == flightId.toString()) { "Conflicting flight mutation" }
            val nextId = previous[1]?.takeIf { id -> id.isNotBlank() }
            require((nextId != null) == request.startNextTrip &&
                (previous[2] == null || (previous[2] == request.finishAtEpochMillis.toString() &&
                    previous[3] == request.nextTripStartEpochMillis?.toString()))) { "Flight mutation changed" }
            return FlightSplitResponseDto(tripId.toString(), flightId.toString(), nextId, null, mutationId.toString())
        }

        val startedAt = jdbc.queryForObject(
            "SELECT started_at FROM road_trip_entry WHERE id = ? AND user_id = ? FOR UPDATE",
            Timestamp::class.java, tripId, userId
        )?.toInstant()
        val rawFinish = Instant.ofEpochMilli(request.finishAtEpochMillis)
        require(startedAt == null || !rawFinish.isBefore(startedAt)) { "Flight precedes recording" }
        require(request.startNextTrip == (request.nextTripStartEpochMillis != null))
        val endMs = request.nextTripStartEpochMillis ?: request.finishAtEpochMillis
        require(endMs >= request.finishAtEpochMillis)
        val finishInstant = rawFinish
        val changed = jdbc.update(
            """UPDATE road_trip_entry SET status = 'COMPLETED', ended_at = ?, row_version = row_version + 1, updated_at = now()
                 WHERE id = ? AND user_id = ? AND status = 'RECORDING' AND capture_mode = 'GPS_RECORDING'""",
            Timestamp.from(finishInstant), tripId, userId
        )
        if (changed != 1) throw staleTopology("Flight split requires the active recording")
        // A trip started at the gate may have no occupied ground interval.
        val groundStart = startedAt?.takeIf { it.isBefore(finishInstant) }
        val activityChanged = jdbc.update(
            """UPDATE activity SET status = 'COMPLETED', occupied_start_at = ?, occupied_end_at = ?,
                      row_version = row_version + 1, updated_at = now()
                 WHERE user_id = ? AND id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)
                   AND deleted_at IS NULL""",
            groundStart?.let { Timestamp.from(it) }, groundStart?.let { Timestamp.from(finishInstant) }, userId, tripId
        )
        if (activityChanged != 1) throw staleTopology("Recording activity changed")
        val existing = listSegments(userId, tripId)
        if (request.startNextTrip && existing.any { it.endEpochMillis >= endMs }) {
            throw staleTopology("Resolve edits overlapping the landing before splitting")
        }
        // Use the same classifier and gap checks as the phone. A scheduled flight alone
        // never supplies coordinates, distance or a synthetic airport-to-airport polyline.
        val points = jdbc.query(
            """SELECT client_sample_id, sequence_no, recorded_at, latitude, longitude, accuracy_meters,
                      altitude_meters, speed_mps, discontinuity_before
                 FROM road_trip_track_point WHERE user_id = ? AND road_trip_id = ? AND recorded_at >= ?
                 ORDER BY sequence_no""",
            { rs, _ ->
                val time = rs.getTimestamp("recorded_at").toInstant()
                io.tripventory.shared.autopilot.AutopilotSample(
                    sampleId = rs.getString("client_sample_id"), sessionId = tripId.toString(),
                    accountId = userId.toString(), sequenceNo = rs.getLong("sequence_no"),
                    epochMillis = time.toEpochMilli(), zoneId = "UTC",
                    localDate = LocalDate.ofInstant(time, java.time.ZoneOffset.UTC).toString(),
                    latitude = rs.getDouble("latitude"), longitude = rs.getDouble("longitude"),
                    accuracyMeters = rs.getDouble("accuracy_meters"),
                    altitudeMeters = rs.getDouble("altitude_meters").takeUnless { rs.wasNull() },
                    speedMps = rs.getDouble("speed_mps").takeUnless { rs.wasNull() },
                    discontinuityBefore = rs.getBoolean("discontinuity_before")
                )
            }, userId, tripId, Timestamp.from(finishInstant)
        ).filter { !request.startNextTrip || it.epochMillis < endMs }
        val hint = io.tripventory.shared.autopilot.GeoContextHint(activeFlightMatchId = flightId.toString())
        val legs = io.tripventory.shared.autopilot.TransportClassifier().segment(
            tripId.toString(), points, points.associate { it.sampleId to hint }
        ).filter { leg ->
            leg.mode == io.tripventory.shared.autopilot.AutopilotMode.PLANE &&
                leg.endSequenceNo > leg.startSequenceNo && existing.none {
                    it.startSequenceNo <= leg.endSequenceNo && it.endSequenceNo >= leg.startSequenceNo
                }
        }
        // Keep the link in the edit record even when the cabin had no GPS reception.
        for (leg in legs) {
            val linkId = UUID.nameUUIDFromBytes("flight-link:$userId:$tripId:$flightId:${leg.startSequenceNo}".toByteArray())
            jdbc.update(
                """INSERT INTO road_trip_segment(
                       id, user_id, trip_id, mode, confidence, reason, rules_version, provenance,
                       start_epoch_ms, end_epoch_ms, start_zone_id, end_zone_id, start_local_date, end_local_date,
                       start_sequence_no, end_sequence_no, distance_meters, linked_flight_id, row_version
                   ) VALUES (?, ?, ?, 'PLANE', ?, 'SMART_FLIGHT_SPLIT', ?, 'INFERRED',
                             ?, ?, 'UTC', 'UTC', ?, ?, ?, ?, ?, ?, 1)""",
                linkId, userId, tripId, leg.confidence, leg.rulesVersion,
                leg.startEpochMillis, leg.endEpochMillis, leg.startLocalDate, leg.endLocalDate,
                leg.startSequenceNo, leg.endSequenceNo, leg.distanceMeters, flightId
            )
        }

        var nextTripId: UUID? = null
        if (request.startNextTrip && request.nextTripStartEpochMillis != null) {
            val nextAct = UUID.randomUUID()
            nextTripId = UUID.randomUUID()
            val nextStart = Instant.ofEpochMilli(request.nextTripStartEpochMillis!!)
            jdbc.update(
                "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'CAR_TRIP', 'CONFIRMED', NULL, NULL)",
                nextAct, userId
            )
            jdbc.update(
                """INSERT INTO road_trip_entry(id, activity_id, user_id, title, travel_mode, capture_mode, status, started_at, row_version)
                   VALUES (?, ?, ?, ?, 'CAR', 'GPS_RECORDING', 'RECORDING', ?, 1)""".trimIndent(),
                nextTripId, nextAct, userId,
                request.nextTripTitle?.trim()?.takeIf { it.isNotEmpty() }?.take(140) ?: "Next leg",
                Timestamp.from(nextStart)
            )
            // Move, rather than duplicate, the landing fix and any accepted tail. This
            // transaction shares the source row lock with road-trip append.
            jdbc.update(
                """WITH tail AS (
                       SELECT id, row_number() OVER (ORDER BY sequence_no) - 1 AS new_seq
                         FROM road_trip_track_point
                        WHERE user_id = ? AND road_trip_id = ? AND recorded_at >= ?
                   )
                   UPDATE road_trip_track_point p
                      SET road_trip_id = ?, sequence_no = tail.new_seq,
                          discontinuity_before = p.discontinuity_before OR tail.new_seq = 0
                     FROM tail WHERE p.id = tail.id AND p.user_id = ? AND p.road_trip_id = ?""",
                userId, tripId, Timestamp.from(nextStart), nextTripId, userId, tripId
            )
        }
        recordEditOp(userId, tripId, mutationId, "FLIGHT_SPLIT", mapOf("flightId" to flightId.toString(), "nextTripId" to (nextTripId?.toString() ?: ""),
            "finishMs" to request.finishAtEpochMillis, "startMs" to request.nextTripStartEpochMillis))
        return FlightSplitResponseDto(tripId.toString(), flightId.toString(), nextTripId?.toString(), null, mutationId.toString())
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
            "MERGE" -> {
                val secondId = snapshotUuid(node.get("mergedSecondTripId"))
                val moved = snapshotSegmentIds(node)
                if (secondId == tripId) throw staleTopology("Invalid merge history")
                ensureNoCapturedTrackTopologyEdit(userId, tripId, secondId)
                // Never pull a moved segment from another trip, even if it is still owned
                // by the same account. Verify the whole snapshot before any mutation.
                if (!lockedSegmentIds(userId, tripId).containsAll(moved) || lockedSegmentIds(userId, secondId).isNotEmpty()) {
                    throw staleTopology("Merge cannot be undone because segment ownership changed")
                }
                moveExactSegments(userId, tripId, secondId, moved)
                val restored = jdbc.update(
                    """UPDATE activity a SET status = COALESCE(a.status_before_delete, 'COMPLETED'), deleted_at = NULL, updated_at = now()
                       FROM road_trip_entry e WHERE e.id = ? AND e.user_id = ? AND a.id = e.activity_id AND a.user_id = e.user_id
                         AND a.status = 'SOFT_DELETED' AND a.deleted_at IS NOT NULL""".trimIndent(),
                    secondId, userId
                )
                if (restored != 1) throw staleTopology("The merged trip has already been changed")
            }
            "SPLIT" -> {
                val splitId = snapshotUuid(node.get("splitTripId"))
                val moved = snapshotSegmentIds(node)
                if (splitId == tripId) throw staleTopology("Invalid split history")
                ensureNoCapturedTrackTopologyEdit(userId, tripId, splitId)
                // Older split snapshots omitted their moved IDs. Fail closed rather than
                // moving all current destination rows, which may include unrelated edits.
                if (lockedSegmentIds(userId, splitId) != moved) {
                    throw staleTopology("Split cannot be undone because segment ownership changed")
                }
                moveExactSegments(userId, splitId, tripId, moved)
                val deleted = jdbc.update(
                    """UPDATE activity a SET status_before_delete = a.status, status = 'SOFT_DELETED', deleted_at = now(), updated_at = now()
                       FROM road_trip_entry e WHERE e.id = ? AND e.user_id = ? AND a.id = e.activity_id AND a.user_id = e.user_id
                         AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
                    splitId, userId
                )
                if (deleted != 1) throw staleTopology("The split trip has already been changed")
            }
            // These operations have no server-side restoration implementation. Segment
            // mode/privacy undo is a normal owner/trip-scoped upsert from the local history.
            else -> throw ConflictException("This operation cannot be undone through topology history", kind = "TRIP_UNDO_UNSUPPORTED")
        }
        recordEditOp(userId, tripId, UUID.randomUUID(), "UNDO", mapOf("undoneOpId" to op.first.toString(), "undoneKind" to op.second))
        return mapOf("undoneOpId" to op.first.toString(), "undoneKind" to op.second)
    }

    private fun staleTopology(message: String): ConflictException =
        ConflictException(message, kind = "TRIP_SEGMENT_OWNERSHIP_CONFLICT")

    private fun snapshotUuid(node: JsonNode?): UUID =
        node?.let { runCatching { UUID.fromString(it.asString()) }.getOrNull() }
            ?: throw staleTopology("Incomplete or invalid trip topology history")

    private fun snapshotSegmentIds(node: JsonNode): Set<UUID> {
        val ids = node.get("movedSegmentIds")?.takeIf { it.isArray }
            ?: throw staleTopology("Trip topology history does not identify its original segments")
        val parsed: List<UUID> = ids.values().map { snapshotUuid(it) }
        if (parsed.size != parsed.toSet().size) throw staleTopology("Invalid duplicate segment history")
        return parsed.toSet()
    }

    private fun lockedSegmentIds(userId: UUID, tripId: UUID): Set<UUID> = jdbc.query(
        "SELECT id FROM road_trip_segment WHERE user_id = ? AND trip_id = ? FOR UPDATE",
        { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, tripId
    ).toSet()

    private fun moveExactSegments(userId: UUID, from: UUID, to: UUID, segments: Set<UUID>) {
        segments.forEach { id ->
            val changed = jdbc.update(
                "UPDATE road_trip_segment SET trip_id = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ? AND trip_id = ?",
                to, id, userId, from
            )
            if (changed != 1) throw staleTopology("Segment no longer belongs to its original trip")
        }
    }

    /** The current topology operations move segment metadata, not point rows.
     * Moving a protection range away from its original GPS fixes would expose them.
     * Preserve the recording and reject the edit until point-aware split/merge/undo exists.
     */
    private fun ensureNoCapturedTrackTopologyEdit(userId: UUID, vararg tripIds: UUID) {
        // The append path takes this same trip-row lock. A no-point check must not race
        // a concurrent upload, and an active recording could append after this edit.
        for (id in tripIds.distinct().sorted()) {
            val recording = jdbc.query(
                "SELECT capture_mode, status FROM road_trip_entry WHERE user_id = ? AND id = ? FOR UPDATE",
                { rs, _ -> rs.getString("capture_mode") == "GPS_RECORDING" && rs.getString("status") == "RECORDING" },
                userId, id
            ).singleOrNull() ?: throw NotFoundException("Road trip not found")
            val hasPoints = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM road_trip_track_point WHERE user_id = ? AND road_trip_id = ?)",
                Boolean::class.java, userId, id
            ) == true
            if (recording || hasPoints) throw ConflictException(
                "GPS trip split, merge or topology undo is unavailable until recorded point privacy can be preserved",
                kind = "GPS_TRACK_TOPOLOGY_UNSUPPORTED"
            )
        }
    }

    private fun ensureTripOwned(userId: UUID, tripId: UUID) {
        val count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM road_trip_entry e JOIN activity a ON a.id = e.activity_id WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL",
            Int::class.java, tripId, userId
        ) ?: 0
        if (count == 0) throw NotFoundException("Road trip not found")
    }

    private fun parseUuidOwnedFlight(userId: UUID, raw: String): UUID {
        val id = parseUuid(raw, "flightSegmentId")
        val count = jdbc.queryForObject(
            "SELECT COUNT(*) FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL",
            Int::class.java, id, userId
        ) ?: 0
        if (count == 0) throw NotFoundException("Flight segment not found")
        return id
    }

    private fun existingEditOpId(userId: UUID, mutationId: UUID): UUID? =
        jdbc.query("SELECT id FROM road_trip_edit_op WHERE user_id = ? AND client_mutation_id = ?", { rs, _ -> rs.getObject("id", UUID::class.java) }, userId, mutationId).firstOrNull()

    private fun recordEditOp(userId: UUID, tripId: UUID, mutationId: UUID, kind: String, snapshot: Map<String, Any?>) {
        val json = objectMapper.writeValueAsString(snapshot)
        jdbc.update(
            "INSERT INTO road_trip_edit_op(id, user_id, trip_id, client_mutation_id, op_kind, snapshot_json) VALUES (?, ?, ?, ?, ?, ?::jsonb) ON CONFLICT (user_id, client_mutation_id) DO NOTHING",
            UUID.randomUUID(), userId, tripId, mutationId, kind, json
        )
    }
}

@Service
class AutoVisitManagementService(private val jdbc: JdbcTemplate) {
    fun status(userId: UUID): AutoVisitStatusDto {
        val epoch = jdbc.query(
            """SELECT id, epoch_revision, standing_foreground, background_started_at, background_ends_at, revoked_at
                 FROM auto_visit_consent_epoch
                WHERE user_id = ?
                ORDER BY epoch_revision DESC LIMIT 1""".trimIndent(),
            { rs, _ ->
                Triple(
                    rs.getObject("id", UUID::class.java).toString() to rs.getLong("epoch_revision"),
                    rs.getBoolean("standing_foreground") to (rs.getTimestamp("revoked_at") != null),
                    rs.getTimestamp("background_started_at")?.toInstant()?.toString() to rs.getTimestamp("background_ends_at")?.toInstant()?.toString()
                )
            },
            userId
        ).firstOrNull()
        val suppressed = jdbc.queryForObject(
            "SELECT COUNT(*) FROM auto_visit_suppression WHERE user_id = ?",
            Int::class.java, userId
        ) ?: 0
        return AutoVisitStatusDto(
            activeEpochId = epoch?.first?.first,
            epochRevision = epoch?.first?.second ?: 0L,
            foregroundEnabled = epoch?.second?.first ?: false,
            backgroundStartedAt = epoch?.third?.first,
            backgroundEndsAt = epoch?.third?.second,
            revoked = epoch?.second?.second ?: false,
            suppressedCount = suppressed
        )
    }

    fun listSuppressions(userId: UUID): List<AutoVisitSuppressionDto> = jdbc.query(
        """SELECT geo_entity_id, reason, updated_at
             FROM auto_visit_suppression
            WHERE user_id = ?
            ORDER BY updated_at DESC""".trimIndent(),
        { rs, _ ->
            AutoVisitSuppressionDto(
                geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                reason = rs.getString("reason"),
                suppressedAt = rs.getTimestamp("updated_at").toInstant().toString()
            )
        },
        userId
    )

    @Transactional
    fun clearSuppression(userId: UUID, geoEntityId: UUID) {
        jdbc.update("DELETE FROM auto_visit_suppression WHERE user_id = ? AND geo_entity_id = ?", userId, geoEntityId)
    }

    @Transactional
    fun resetAllSuppressions(userId: UUID) {
        jdbc.update("DELETE FROM auto_visit_suppression WHERE user_id = ?", userId)
    }

    @Transactional
    fun revokeAll(userId: UUID) {
        jdbc.update("UPDATE auto_visit_consent_epoch SET revoked_at = now() WHERE user_id = ? AND revoked_at IS NULL", userId)
    }
}

@Service
class AutopilotPreferencesService(private val jdbc: JdbcTemplate) {
    fun get(userId: UUID): AutopilotPreferencesDto = jdbc.query(
        """SELECT enabled, profile, flight_split_policy, auto_finish_on_flight, auto_start_after_flight,
                  on_device_only, cloud_track_sync, smart_alerts, driving_mute, anonymous_quality_counters
             FROM autopilot_preferences WHERE user_id = ?""".trimIndent(),
        { rs, _ ->
            AutopilotPreferencesDto(
                enabled = rs.getBoolean("enabled"),
                profile = rs.getString("profile"),
                flightSplitPolicy = rs.getString("flight_split_policy"),
                autoFinishOnFlight = rs.getBoolean("auto_finish_on_flight"),
                autoStartAfterFlight = rs.getBoolean("auto_start_after_flight"),
                onDeviceOnly = rs.getBoolean("on_device_only"),
                cloudTrackSync = rs.getBoolean("cloud_track_sync"),
                smartAlerts = rs.getBoolean("smart_alerts"),
                drivingMute = rs.getBoolean("driving_mute"),
                anonymousQualityCounters = rs.getBoolean("anonymous_quality_counters")
            )
        },
        userId
    ).firstOrNull() ?: AutopilotPreferencesDto()

    @Transactional
    fun update(userId: UUID, prefs: AutopilotPreferencesDto): AutopilotPreferencesDto {
        require(prefs.profile in ALLOWED_PROFILES) { "Invalid profile" }
        require(prefs.flightSplitPolicy in ALLOWED_POLICIES) { "Invalid flightSplitPolicy" }
        val effectiveCloudSync = if (prefs.onDeviceOnly) false else prefs.cloudTrackSync
        jdbc.update(
            """INSERT INTO autopilot_preferences(
                   user_id, enabled, profile, flight_split_policy, auto_finish_on_flight, auto_start_after_flight,
                   on_device_only, cloud_track_sync, smart_alerts, driving_mute, anonymous_quality_counters, updated_at
               ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
               ON CONFLICT (user_id) DO UPDATE SET
                   enabled = EXCLUDED.enabled,
                   profile = EXCLUDED.profile,
                   flight_split_policy = EXCLUDED.flight_split_policy,
                   auto_finish_on_flight = EXCLUDED.auto_finish_on_flight,
                   auto_start_after_flight = EXCLUDED.auto_start_after_flight,
                   on_device_only = EXCLUDED.on_device_only,
                   cloud_track_sync = EXCLUDED.cloud_track_sync,
                   smart_alerts = EXCLUDED.smart_alerts,
                   driving_mute = EXCLUDED.driving_mute,
                   anonymous_quality_counters = EXCLUDED.anonymous_quality_counters,
                   updated_at = now()""".trimIndent(),
            userId, prefs.enabled, prefs.profile, prefs.flightSplitPolicy, prefs.autoFinishOnFlight,
            prefs.autoStartAfterFlight, prefs.onDeviceOnly, effectiveCloudSync, prefs.smartAlerts,
            prefs.drivingMute, prefs.anonymousQualityCounters
        )
        return prefs.copy(cloudTrackSync = effectiveCloudSync)
    }

    @Transactional
    fun recordQualityCounter(userId: UUID, req: AutopilotQualityCounterRequestDto) {
        val prefs = get(userId)
        if (!prefs.anonymousQualityCounters) return
        require(req.metricKey.matches(Regex("^[a-z0-9_.-]{3,64}$"))) { "Invalid metric key" }
        require(req.countDelta in 1..10_000L) { "Invalid count delta" }
        val day = LocalDate.parse(req.bucketDay)
        jdbc.update(
            """INSERT INTO autopilot_quality_counter(user_id, bucket_day, metric_key, count_value)
               VALUES (?, ?, ?, ?)
               ON CONFLICT (user_id, bucket_day, metric_key) DO UPDATE SET
                   count_value = autopilot_quality_counter.count_value + EXCLUDED.count_value""".trimIndent(),
            userId, Date.valueOf(day), req.metricKey, req.countDelta
        )
    }
}

@Service
class TravelTogetherService(private val jdbc: JdbcTemplate) {
    private val random = SecureRandom()

    fun listShares(userId: UUID): List<TravelTogetherShareDto> = jdbc.query(
        """SELECT s.id, s.trip_id, s.segment_id, s.title, s.scope, s.visibility, s.visible_from_at,
                  s.live_position_enabled, s.expires_at, s.revoked_at,
                  (SELECT COUNT(*) FROM travel_together_participant p WHERE p.share_id = s.id AND p.left_at IS NULL AND p.removed_at IS NULL) AS pcount
             FROM travel_together_share s
            WHERE s.owner_user_id = ?
            ORDER BY s.created_at DESC""".trimIndent(),
        { rs, _ ->
            TravelTogetherShareDto(
                id = rs.getObject("id", UUID::class.java).toString(),
                tripId = rs.getObject("trip_id", UUID::class.java)?.toString(),
                segmentId = rs.getObject("segment_id", UUID::class.java)?.toString(),
                title = rs.getString("title"),
                scope = rs.getString("scope"),
                visibility = rs.getString("visibility"),
                visibleFromAt = rs.getTimestamp("visible_from_at")?.toInstant()?.toString(),
                livePositionEnabled = rs.getBoolean("live_position_enabled"),
                expiresAt = rs.getTimestamp("expires_at").toInstant().toString(),
                revoked = rs.getTimestamp("revoked_at") != null,
                participantCount = rs.getInt("pcount")
            )
        },
        userId
    )

    @Transactional
    fun createShare(userId: UUID, req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto {
        require(req.scope in ALLOWED_SCOPES) { "Invalid scope" }
        val hours = req.expiresInHours.coerceIn(1, 720)
        val tripId = req.tripId?.let { parseUuid(it, "tripId") }
        val segmentId = req.segmentId?.let { parseUuid(it, "segmentId") }
        if (tripId != null) {
            val ownedTrip = jdbc.queryForObject(
                "SELECT COUNT(*) FROM road_trip_entry e JOIN activity a ON a.id = e.activity_id WHERE e.id = ? AND e.user_id = ? AND a.deleted_at IS NULL",
                Int::class.java, tripId, userId
            ) ?: 0
            if (ownedTrip == 0) throw NotFoundException("Road trip not found")
        }
        if (segmentId != null) {
            val ownedSeg = jdbc.queryForObject(
                "SELECT COUNT(*) FROM road_trip_segment WHERE id = ? AND user_id = ?",
                Int::class.java, segmentId, userId
            ) ?: 0
            if (ownedSeg == 0) throw NotFoundException("Segment not found")
        }
        val id = UUID.randomUUID()
        val expiresAt = Instant.now().plus(hours.toLong(), ChronoUnit.HOURS)
        val visibleFrom = req.visibleFromAt?.let(Instant::parse)
        jdbc.update(
            """INSERT INTO travel_together_share(id, owner_user_id, trip_id, segment_id, title, scope, visibility, visible_from_at, live_position_enabled, expires_at)
               VALUES (?, ?, ?, ?, ?, ?, 'ONLY_ME', ?, ?, ?)""".trimIndent(),
            id, userId, tripId, segmentId, req.title.trim().take(120).ifEmpty { "Shared trip" },
            req.scope, visibleFrom?.let(Timestamp::from), req.livePositionEnabled, Timestamp.from(expiresAt)
        )
        return TravelTogetherShareDto(
            id = id.toString(),
            tripId = tripId?.toString(),
            segmentId = segmentId?.toString(),
            title = req.title.trim().take(120).ifEmpty { "Shared trip" },
            scope = req.scope,
            visibility = "ONLY_ME",
            visibleFromAt = visibleFrom?.toString(),
            livePositionEnabled = req.livePositionEnabled,
            expiresAt = expiresAt.toString(),
            revoked = false,
            participantCount = 0
        )
    }

    @Transactional
    fun createInvite(userId: UUID, shareId: UUID, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto {
        require(req.role in ALLOWED_ROLES) { "Invalid role" }
        val shareExpiry = jdbc.query(
            "SELECT expires_at FROM travel_together_share WHERE id = ? AND owner_user_id = ? AND revoked_at IS NULL AND expires_at > now()",
            { rs, _ -> rs.getTimestamp("expires_at").toInstant() },
            shareId, userId
        ).firstOrNull() ?: throw NotFoundException("Share not found")
        val rawBytes = ByteArray(32).also(random::nextBytes)
        val token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes)
        val hash = SnapshotTokenCodec.sha256Hex(token)
        val inviteId = UUID.randomUUID()
        val requestedExpiry = Instant.now().plus(req.expiresInHours.coerceIn(1, 720).toLong(), ChronoUnit.HOURS)
        val expiresAt = if (requestedExpiry.isAfter(shareExpiry)) shareExpiry else requestedExpiry
        jdbc.update(
            """INSERT INTO travel_together_invite(id, share_id, owner_user_id, role, token_hash, token_prefix, expires_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            inviteId, shareId, userId, req.role, hash, token.take(12), Timestamp.from(expiresAt)
        )
        jdbc.update(
            "UPDATE travel_together_share SET visibility = 'LINK_ACTIVE' WHERE id = ? AND owner_user_id = ? AND revoked_at IS NULL",
            shareId, userId
        )
        return TravelTogetherInviteResponseDto(inviteId.toString(), shareId.toString(), req.role, token, expiresAt.toString())
    }

    @Transactional
    fun revokeShare(userId: UUID, shareId: UUID) {
        val updated = jdbc.update(
            "UPDATE travel_together_share SET revoked_at = now(), visibility = 'ONLY_ME' WHERE id = ? AND owner_user_id = ?",
            shareId, userId
        )
        if (updated == 0) throw NotFoundException("Share not found")
        jdbc.update("UPDATE travel_together_invite SET revoked_at = now() WHERE share_id = ? AND revoked_at IS NULL", shareId)
        jdbc.update("UPDATE travel_together_participant SET removed_at = now() WHERE share_id = ? AND removed_at IS NULL", shareId)
    }

    /** Public read strictly by opaque header token; uniform 404 on unknown/expired/revoked. Zero coordinates leaked. */
    fun readPublic(rawToken: String?): PublicTravelTogetherViewDto {
        val token = rawToken?.trim().orEmpty()
        if (!token.startsWith(TOKEN_PREFIX) || token.length < 28) throw NotFoundException("Share unavailable")
        val hash = SnapshotTokenCodec.sha256Hex(token)
        val row = jdbc.query(
            """SELECT s.id, s.trip_id, s.segment_id, s.title, s.scope, s.visible_from_at, s.live_position_enabled, s.owner_user_id
                 FROM travel_together_invite i
                 JOIN travel_together_share s ON s.id = i.share_id
                WHERE i.token_hash = ?
                  AND i.revoked_at IS NULL AND i.expires_at > now()
                  AND s.revoked_at IS NULL AND s.expires_at > now()
                  AND s.visibility = 'LINK_ACTIVE'""".trimIndent(),
            { rs, _ ->
                mapOf(
                    "shareId" to rs.getObject("id", UUID::class.java).toString(),
                    "tripId" to (rs.getObject("trip_id", UUID::class.java)?.toString() ?: ""),
                    "segmentId" to (rs.getObject("segment_id", UUID::class.java)?.toString() ?: ""),
                    "title" to rs.getString("title"),
                    "scope" to rs.getString("scope"),
                    "visibleFrom" to (rs.getTimestamp("visible_from_at")?.toInstant()?.toEpochMilli()?.toString() ?: "0"),
                    "live" to rs.getBoolean("live_position_enabled").toString(),
                    "ownerId" to rs.getObject("owner_user_id", UUID::class.java).toString()
                )
            },
            hash
        ).firstOrNull() ?: throw NotFoundException("Share unavailable")

        val floorMs = row["visibleFrom"]!!.toLong()
        val ownerId = UUID.fromString(row["ownerId"]!!)
        val tripId = row["tripId"]?.takeIf { it.isNotBlank() }?.let(UUID::fromString)
        val segmentId = row["segmentId"]?.takeIf { it.isNotBlank() }?.let(UUID::fromString)

        val summaries = if (tripId != null || segmentId != null) {
            val clauses = mutableListOf(
                "s.user_id = ?", "s.is_private = FALSE", "s.start_epoch_ms >= ?", "a.deleted_at IS NULL",
                """NOT EXISTS (SELECT 1 FROM road_trip_segment hidden
                    WHERE hidden.user_id = s.user_id AND hidden.trip_id = s.trip_id AND hidden.is_private
                      AND ((hidden.start_sequence_no <= s.end_sequence_no AND hidden.end_sequence_no >= s.start_sequence_no)
                        OR (hidden.start_epoch_ms <= s.end_epoch_ms AND hidden.end_epoch_ms >= s.start_epoch_ms)))""".trimIndent(),
                """NOT EXISTS (SELECT 1 FROM road_trip_track_point p
                    WHERE p.user_id = s.user_id AND p.road_trip_id = s.trip_id AND p.discontinuity_before
                      AND (p.sequence_no >= s.start_sequence_no AND p.sequence_no <= s.end_sequence_no
                        OR floor(extract(epoch FROM p.recorded_at) * 1000) >= s.start_epoch_ms
                        AND floor(extract(epoch FROM p.recorded_at) * 1000) <= s.end_epoch_ms))""".trimIndent()
            )
            val params = mutableListOf<Any>(ownerId, floorMs)
            if (tripId != null) {
                clauses += "s.trip_id = ?"
                params += tripId
            }
            if (segmentId != null) {
                clauses += "s.id = ?"
                params += segmentId
            }
            jdbc.query(
                """SELECT s.mode, s.start_local_date, s.end_local_date, s.distance_meters
                     FROM road_trip_segment s
                     JOIN road_trip_entry e ON e.id = s.trip_id AND e.user_id = s.user_id
                     JOIN activity a ON a.id = e.activity_id AND a.user_id = s.user_id
                    WHERE ${clauses.joinToString(" AND ")}
                    ORDER BY s.start_epoch_ms ASC""".trimIndent(),
                { rs, _ ->
                    PublicTogetherSegmentSummaryDto(
                        mode = rs.getString("mode"),
                        startLocalDate = rs.getString("start_local_date"),
                        endLocalDate = rs.getString("end_local_date"),
                        distanceKm = kotlin.math.round(rs.getDouble("distance_meters") / 10.0) / 100.0
                    )
                },
                *params.toTypedArray()
            )
        } else emptyList()

        return PublicTravelTogetherViewDto(
            shareId = row["shareId"]!!,
            title = row["title"]!!,
            scope = row["scope"]!!,
            visibleFromAt = if (floorMs > 0L) Instant.ofEpochMilli(floorMs).toString() else null,
            livePositionEnabled = row["live"]!!.toBoolean(),
            segmentSummaries = summaries
        )
    }

    companion object {
        const val TOKEN_PREFIX = "tvt_tok_"
        const val HEADER_NAME = "Tripventory-Together-Token"
    }
}

private fun parseUuid(raw: String, field: String): UUID =
    runCatching { UUID.fromString(raw.trim()) }.getOrElse { throw IllegalArgumentException("Invalid UUID for $field") }

private fun stableUuidOrNull(raw: String): UUID? =
    runCatching { UUID.fromString(raw.trim()) }.getOrNull()

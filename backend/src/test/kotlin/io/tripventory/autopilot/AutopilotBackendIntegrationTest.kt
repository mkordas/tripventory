package io.tripventory.autopilot

import io.tripventory.archive.infrastructure.jdbc.JdbcPersonalArchiveRepository
import io.tripventory.backend.LocalE2eSupportController
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.roadtrips.api.forTrackClient
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/**
 * Full PostGIS integration suite for Autopilot (AP01, AP05, AP07, AP10, AP17, AP18, AP20).
 * Uses isolated database `tripventory_autopilot_test` with demo data disabled.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false", "tripventory.local.user-id=77777777-7777-4777-8777-777777777771"]
)
@ActiveProfiles("local")
class AutopilotBackendIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var segments: RoadTripSegmentService
    @Autowired private lateinit var autoVisitMgmt: AutoVisitManagementService
    @Autowired private lateinit var prefs: AutopilotPreferencesService
    @Autowired private lateinit var together: TravelTogetherService
    @Autowired private lateinit var e2eSupport: LocalE2eSupportController
    @Autowired private lateinit var archiveRepo: JdbcPersonalArchiveRepository
    @Autowired private lateinit var roadTrips: io.tripventory.roadtrips.application.RoadTripService

    private val owner = UUID.fromString("77777777-7777-4777-8777-777777777771")
    private val stranger = UUID.fromString("77777777-7777-4777-8777-777777777772")
    private val http = HttpClient.newHttpClient()

    @BeforeEach
    fun setupUsers() {
        ensureUser(owner, "owner-synth@example.test")
        ensureUser(stranger, "stranger-synth@example.test")
        jdbc.update("DELETE FROM travel_together_share WHERE owner_user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM road_trip_segment WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM road_trip_edit_op WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM autopilot_preferences WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM autopilot_quality_counter WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM flight_activity WHERE user_id IN (?, ?)", owner, stranger)
        jdbc.update("DELETE FROM activity WHERE user_id IN (?, ?)", owner, stranger)
    }

    private fun ensureUser(id: UUID, @Suppress("UNUSED_PARAMETER") email: String) {
        jdbc.update(
            "INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING",
            id
        )
    }

    private fun createTrip(userId: UUID, title: String = "Lake Garda Drive"): UUID {
        val actId = UUID.randomUUID()
        val tripId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', NULL, NULL)",
            actId, userId
        )
        jdbc.update(
            "INSERT INTO road_trip_entry(id, activity_id, user_id, title, travel_mode, capture_mode, status, started_at, ended_at, row_version) VALUES (?, ?, ?, ?, 'CAR', 'GPS_RECORDING', 'COMPLETED', now() - interval '1 hour', now(), 1)",
            tripId, actId, userId, title
        )
        return tripId
    }

    @Test
    fun flightSplitMovesLandingOnceAndKeepsMeasuredAirborneGeometry() {
        val trip = createTrip(owner)
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", trip)
        val flight = UUID.randomUUID()
        val departure = Instant.now().minusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        val landing = departure.plusSeconds(540)
        val dep = java.sql.Timestamp.from(departure)
        val arr = java.sql.Timestamp.from(landing)
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'PLANNED', ?, ?)",
            flight, owner, dep, arr
        )
        val airports = jdbc.query(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code IS NOT NULL ORDER BY geo_entity_id LIMIT 2",
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        )
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                     origin_airport_id, destination_airport_id,
                     scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                     scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, flight_status)
                 VALUES (?, ?, 'MANUAL', ?, 'FR123', ?, ?, ?, 'UTC', '+00:00', ?, ?, 'UTC', '+00:00', ?, 'PLANNED')""",
            flight, owner, flight.toString(), airports[0], airports[1],
            departure.atOffset(java.time.ZoneOffset.UTC).toLocalDateTime(), dep,
            landing.atOffset(java.time.ZoneOffset.UTC).toLocalDateTime(), arr
        )
        val points = listOf(-30L, 10L, 20L, 30L, 540L, 550L).mapIndexed { i, delay ->
            io.tripventory.roadtrips.application.TrackPointInput(
                UUID.randomUUID(), i.toLong(), departure.plusSeconds(delay), 45.0, 10.0 + i * 0.02, 5.0,
                speedMetersPerSecond = if (i in 1..3) 170.0 else 4.0
            )
        }
        roadTrips.appendTrackPoints(owner, trip, points)
        val request = FlightSplitRequestDto(flight.toString(), departure.toEpochMilli(), true,
            landing.toEpochMilli(), clientMutationId = UUID.randomUUID().toString())
        val result = segments.flightSplit(owner, trip, request)
        assertEquals(result, segments.flightSplit(owner, trip, request))
        val next = UUID.fromString(checkNotNull(result.nextTripId))
        val air = segments.listSegments(owner, trip).single { it.linkedFlightId == flight.toString() }
        assertEquals(1L, air.startSequenceNo)
        assertEquals(3L, air.endSequenceNo)
        assertTrue(air.distanceMeters in 3000.0..3300.0)
        val before = roadTrips.get(owner, trip).trackPoints
        val after = roadTrips.get(owner, next).trackPoints
        assertEquals(points.take(4).map { it.clientSampleId }, before.map { it.clientSampleId })
        assertEquals(points.takeLast(2).map { it.clientSampleId }, after.map { it.clientSampleId })
        assertEquals(listOf(0L, 1L), after.map { it.sequenceNo })
        assertTrue(after.first().discontinuityBefore)
        assertThrows(IllegalArgumentException::class.java) {
            segments.flightSplit(owner, trip, request.copy(nextTripStartEpochMillis = landing.plusSeconds(1).toEpochMilli()))
        }
    }

    @Test
    fun discontinuousPublicTrackPersistsRoundTripAndExcludesHiddenDistance() {
        val tripId = createTrip(owner)
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", tripId)
        val at = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.MICROS)
        fun point(seq: Long, lat: Double, gap: Boolean = false) =
            io.tripventory.roadtrips.application.TrackPointInput(
                UUID.randomUUID(), seq, at.plusMillis(seq), lat, 10.0, 6.0,
                discontinuityBefore = gap
            )
        val points = listOf(point(0, 45.0), point(1, 46.0, true), point(2, 46.001))
        roadTrips.appendTrackPoints(owner, tripId, points)
        val detail = roadTrips.get(owner, tripId)
        assertEquals(listOf(false, true, false), detail.trackPoints.map { it.discontinuityBefore })
        assertTrue(detail.distanceKm!! in 0.10..0.12)
        // Retrying the identical request is safe; silently stripping the break is not.
        roadTrips.appendTrackPoints(owner, tripId, points)
        assertThrows(io.tripventory.common.ConflictException::class.java) {
            roadTrips.appendTrackPoints(owner, tripId, listOf(points[1].copy(discontinuityBefore = false)))
        }
    }

    @Test
    fun laterPrivateSegmentsRedactCapturedCoordinatesAcrossRoadAndArchiveExportsAndOldClients() {
        val tripId = createTrip(owner)
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", tripId)
        val at = Instant.now().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        val points = listOf(0L, 1L, 2L, 4L, 5L, 6L, 7L).map { seq ->
            io.tripventory.roadtrips.application.TrackPointInput(
                UUID.randomUUID(), seq, at.plusMillis(seq * 1000L), 45.0 + seq * 0.001, 10.0, 6.0
            )
        }
        roadTrips.appendTrackPoints(owner, tripId, points)
        fun hidden(startSeq: Long, endSeq: Long, startMs: Long, endMs: Long) = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = tripId.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = startMs, endEpochMillis = endMs, startZoneId = "UTC", endZoneId = "UTC",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10",
            startSequenceNo = startSeq, endSequenceNo = endSeq, distanceMeters = 0.0,
            isPrivate = true, manualOverride = true
        )
        val start = at.toEpochMilli()
        segments.upsertSegments(owner, tripId, listOf(
            hidden(1, 1, start, start), // seq-only test uses time outside every public sample
            hidden(100, 100, start + 2000, start + 2000), // time-only
            hidden(101, 101, start + 4500, start + 4600) // private interval with no sampled points
        ).mapIndexed { i, s -> if (i == 0) s.copy(startEpochMillis = start - 100, endEpochMillis = start - 100) else s })
        val detail = roadTrips.get(owner, tripId)
        val visible = listOf(0L, 4L, 5L, 6L, 7L)
        val gaps = listOf(true, true, true, false, false)
        assertEquals(visible, detail.trackPoints.map { it.sequenceNo })
        assertEquals(gaps, detail.trackPoints.map { it.discontinuityBefore })
        assertTrue(detail.distanceKm!! in 0.20..0.24)
        val archived = archiveRepo.loadRoadTrips(owner).single { it.tripId == tripId.toString() }
        assertEquals(visible, archived.trackPoints.map { it.sequenceNo })
        assertEquals(gaps, archived.trackPoints.map { it.discontinuityBefore })
        val archiveGpx = io.tripventory.shared.domain.PersonalArchiveGpx.toGpxXml(archived)
        assertFalse("45.001" in archiveGpx)
        assertFalse("45.002" in archiveGpx)
        assertEquals(3, Regex("<trkseg>").findAll(archiveGpx).count())
        val legacy = detail.forTrackClient(false)
        assertTrue(legacy.trackPoints.isEmpty())
        assertEquals(visible, detail.forTrackClient(true).trackPoints.map { it.sequenceNo })
        // Privacy projection does not erase any unrelated original owner records.
        assertEquals(7, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripId))
        // Metadata-only split/merge would move protection ranges away from these original points.
        // Fail closed until actual point-aware topology edits are implemented.
        val splitDenied = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.splitTrip(owner, tripId, SplitRoadTripRequestDto(0, start, "Unsafe split", UUID.randomUUID().toString()))
        }
        assertEquals("GPS_TRACK_TOPOLOGY_UNSUPPORTED", splitDenied.kind)
        val other = createTrip(owner)
        val mergeDenied = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.mergeTrips(owner, MergeRoadTripsRequestDto(other.toString(), tripId.toString(), "Unsafe merge", UUID.randomUUID().toString()))
        }
        assertEquals("GPS_TRACK_TOPOLOGY_UNSUPPORTED", mergeDenied.kind)
        assertEquals(visible, roadTrips.get(owner, tripId).trackPoints.map { it.sequenceNo })
    }

    @Test
    fun topologyUndoCannotMoveSegmentOwnershipAwayFromNewlyRecordedPoints() {
        val tripId = createTrip(owner)
        val now = Instant.now().minusSeconds(1)
        val result = segments.splitTrip(owner, tripId, SplitRoadTripRequestDto(0, now.toEpochMilli(), "Part two", UUID.randomUUID().toString()))
        val splitId = UUID.fromString(result.getValue("secondTripId"))
        // Simulate points becoming available after an earlier metadata-only operation.
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", splitId)
        roadTrips.appendTrackPoints(owner, splitId, listOf(io.tripventory.roadtrips.application.TrackPointInput(
            UUID.randomUUID(), 0, now, 45.0, 10.0, 6.0
        )))
        val denied = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.undoLastOp(owner, tripId)
        }
        assertEquals("GPS_TRACK_TOPOLOGY_UNSUPPORTED", denied.kind)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, splitId))
        assertEquals("RECORDING", jdbc.queryForObject("SELECT status FROM road_trip_entry WHERE id = ?", String::class.java, splitId))
    }

    @Test
    fun autoVisitManagementStatusSuppressionsAndRevokeAllWorkOnPostgres() {
        jdbc.update("DELETE FROM auto_visit_suppression WHERE user_id = ?", owner)
        jdbc.update("DELETE FROM auto_visit_consent_epoch WHERE user_id = ?", owner)
        val epochId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO auto_visit_consent_epoch(id, user_id, epoch_revision, standing_foreground) VALUES (?, ?, 3, TRUE)",
            epochId, owner
        )
        val geoId = jdbc.queryForObject("SELECT id FROM geo_entity LIMIT 1", UUID::class.java)!!
        jdbc.update(
            "INSERT INTO auto_visit_suppression(user_id, geo_entity_id, suppression_revision, reason) VALUES (?, ?, 1, 'SUGGESTION_DISMISS')",
            owner, geoId
        )

        val st = autoVisitMgmt.status(owner)
        assertEquals(epochId.toString(), st.activeEpochId)
        assertEquals(3L, st.epochRevision)
        assertTrue(st.foregroundEnabled)
        assertFalse(st.revoked)
        assertEquals(1, st.suppressedCount)

        val list = autoVisitMgmt.listSuppressions(owner)
        assertEquals(1, list.size)
        assertEquals(geoId.toString(), list.single().geoEntityId)

        autoVisitMgmt.revokeAll(owner)
        assertTrue(autoVisitMgmt.status(owner).revoked)

        autoVisitMgmt.clearSuppression(owner, geoId)
        assertEquals(0, autoVisitMgmt.listSuppressions(owner).size)

        autoVisitMgmt.resetAllSuppressions(owner)
        assertEquals(0, autoVisitMgmt.status(owner).suppressedCount)
    }

    @Test
    fun segmentsPreserveManualOverridesAndSupportSplitMergeUndo() {
        val tripId = createTrip(owner)
        val seg1 = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = tripId.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = 1_000L, endEpochMillis = 5_000L, startZoneId = "Europe/Rome", endZoneId = "Europe/Rome",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 10,
            distanceMeters = 12_000.0, manualOverride = true
        )
        val seg2 = seg1.copy(
            id = UUID.randomUUID().toString(), mode = "FERRY", provenance = "INFERRED", manualOverride = false,
            startEpochMillis = 6_000L, endEpochMillis = 9_000L, startSequenceNo = 11, endSequenceNo = 20, distanceMeters = 5_000.0
        )
        val saved = segments.upsertSegments(owner, tripId, listOf(seg1, seg2))
        assertEquals(2, saved.size)

        // Incoming inferred overwrite must NOT clobber seg1 manual override.
        val afterOverwrite = segments.upsertSegments(owner, tripId, listOf(seg1.copy(mode = "BUS", manualOverride = false, provenance = "INFERRED")))
        assertEquals("CAR", afterOverwrite.first { it.id == seg1.id }.mode)

        // Split moves seg2 into a new trip cleanly.
        val split = segments.splitTrip(owner, tripId, SplitRoadTripRequestDto(10, 5_500L, "Ferry Leg", UUID.randomUUID().toString()))
        val secondTripId = UUID.fromString(split["secondTripId"])
        assertEquals(1, segments.listSegments(owner, tripId).size)
        assertEquals(1, segments.listSegments(owner, secondTripId).size)

        // Merge brings them back together and soft-deletes second trip.
        val merge = segments.mergeTrips(owner, MergeRoadTripsRequestDto(tripId.toString(), secondTripId.toString(), "Combined Garda", UUID.randomUUID().toString()))
        assertEquals(tripId.toString(), merge["mergedTripId"])
        assertEquals(2, segments.listSegments(owner, tripId).size)

        // Undo restores the soft-deleted second trip.
        val undone = segments.undoLastOp(owner, tripId)
        assertEquals("MERGE", undone["undoneKind"])

        // Stranger cannot read owner's segments.
        assertThrows(NotFoundException::class.java) { segments.listSegments(stranger, tripId) }
    }

    @Test
    fun pointAwareGpsSplitMergeConflictAndUndoPreservePrivacyAndVersions() {
        val tripId = createTrip(owner)
        val at = Instant.now().minusSeconds(300).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', started_at = ?, ended_at = NULL WHERE id = ?", java.sql.Timestamp.from(at), tripId)
        val sampleIds = (0..5).map { UUID.randomUUID() }
        roadTrips.appendTrackPoints(owner, tripId, sampleIds.mapIndexed { i, id ->
            io.tripventory.roadtrips.application.TrackPointInput(
                id, i.toLong(), at.plusSeconds(i * 10L), 45.76 + i * 0.01, 10.80, 5.0
            )
        })
        // Complete the recording so point-aware topology editing is permitted.
        roadTrips.stopRecording(owner, tripId)
        val tripEnd = java.sql.Timestamp.from(at.plusSeconds(50))
        jdbc.update("UPDATE road_trip_entry SET ended_at = ? WHERE id = ?", tripEnd, tripId)
        jdbc.update("UPDATE activity SET occupied_end_at = ? WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", tripEnd, tripId)
        val privSeg = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = tripId.toString(), mode = "CAR", confidence = 0.95,
            reason = "MANUAL", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = at.toEpochMilli(), endEpochMillis = at.plusSeconds(50).toEpochMilli(),
            startZoneId = "UTC", endZoneId = "UTC", startLocalDate = "2026-07-10", endLocalDate = "2026-07-10",
            startSequenceNo = 0L, endSequenceNo = 5L, distanceMeters = 5_000.0, isPrivate = true, manualOverride = true
        )
        segments.upsertSegments(owner, tripId, listOf(privSeg))

        val currentVersion = jdbc.queryForObject("SELECT row_version FROM road_trip_entry WHERE id = ?", Long::class.java, tripId)!!
        // Stale device version must fail with 409 ROW_VERSION_CONFLICT.
        val conflict = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.splitTrip(owner, tripId, SplitRoadTripRequestDto(2L, at.plusSeconds(25).toEpochMilli(), "Part 2", UUID.randomUUID().toString(), expectedRowVersion = currentVersion - 1L))
        }
        assertEquals("ROW_VERSION_CONFLICT", conflict.kind)

        // Real point-aware split at sequence 2 (points 0..2 stay on tripId; 3..5 move to part2 re-indexed 0..2).
        val split = segments.splitTrip(owner, tripId, SplitRoadTripRequestDto(2L, at.plusSeconds(25).toEpochMilli(), "Part 2", UUID.randomUUID().toString(), expectedRowVersion = currentVersion))
        val part2Id = UUID.fromString(split.getValue("secondTripId"))
        assertEquals("3", split["movedPointCount"])
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripId))
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, part2Id))
        assertEquals(true, jdbc.queryForObject("SELECT discontinuity_before FROM road_trip_track_point WHERE road_trip_id = ? AND sequence_no = 0", Boolean::class.java, part2Id))
        // Straddling private segment must remain private on BOTH halves — zero leaked coordinates!
        assertTrue(roadTrips.get(owner, tripId).trackPoints.isEmpty())
        assertTrue(roadTrips.get(owner, part2Id).trackPoints.isEmpty())
        assertTrue(segments.listSegments(owner, part2Id).single().isPrivate)

        // Undo split restores all 6 points and original single private segment on tripId.
        val undoneSplit = segments.undoLastOp(owner, tripId)
        assertEquals("SPLIT", undoneSplit["undoneKind"])
        assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripId))
        assertEquals(1, segments.listSegments(owner, tripId).size)
        assertTrue(segments.listSegments(owner, tripId).single().isPrivate)
        assertTrue(roadTrips.get(owner, tripId).trackPoints.isEmpty())

        // Completed second trip merge + undo round-trip preserves privacy & exact sample counts.
        val otherTripId = createTrip(owner, "Second Leg")
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', started_at = ?, ended_at = NULL WHERE id = ?", java.sql.Timestamp.from(at.plusSeconds(120)), otherTripId)
        roadTrips.appendTrackPoints(owner, otherTripId, listOf(
            io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 0L, at.plusSeconds(120), 46.0, 10.9, 5.0),
            io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 1L, at.plusSeconds(130), 46.01, 10.9, 5.0)
        ))
        roadTrips.stopRecording(owner, otherTripId)
        val firstVer = jdbc.queryForObject("SELECT row_version FROM road_trip_entry WHERE id = ?", Long::class.java, tripId)!!
        val secondVer = jdbc.queryForObject("SELECT row_version FROM road_trip_entry WHERE id = ?", Long::class.java, otherTripId)!!
        val merge = segments.mergeTrips(owner, MergeRoadTripsRequestDto(tripId.toString(), otherTripId.toString(), "Merged", UUID.randomUUID().toString(), firstVer, secondVer))
        assertEquals("2", merge["movedPointCount"])
        assertEquals(8, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripId))
        val undoneMerge = segments.undoLastOp(owner, tripId)
        assertEquals("MERGE", undoneMerge["undoneKind"])
        assertEquals(6, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripId))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, otherTripId))
    }

    @Test
    fun staleMergeUndoCannotStealPrivateSegmentFromThirdTripOrPartiallyRestore() {
        val first = createTrip(owner)
        val second = createTrip(owner)
        val third = createTrip(owner)
        val now = Instant.now().minusSeconds(1)
        val at = now.toEpochMilli()
        val protected = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = second.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = at, endEpochMillis = at + 1000, startZoneId = "UTC", endZoneId = "UTC",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 0, endSequenceNo = 1,
            distanceMeters = 1_000.0, isPrivate = true, manualOverride = true
        )
        val other = protected.copy(id = UUID.randomUUID().toString(), isPrivate = false, startSequenceNo = 10, endSequenceNo = 11)
        segments.upsertSegments(owner, second, listOf(protected, other))
        segments.mergeTrips(owner, MergeRoadTripsRequestDto(first.toString(), second.toString(), "First merge", UUID.randomUUID().toString()))
        segments.mergeTrips(owner, MergeRoadTripsRequestDto(third.toString(), first.toString(), "Later merge", UUID.randomUUID().toString()))
        // Restore the original first trip, with one segment returned but one still owned by third.
        // This is a stale historical snapshot, not an instruction to pull any owner-wide segment.
        jdbc.update("""UPDATE activity SET status = COALESCE(status_before_delete, 'COMPLETED'), deleted_at = NULL
                         WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)""", first)
        jdbc.update("UPDATE road_trip_segment SET trip_id = ? WHERE id = ?", first, UUID.fromString(other.id))
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", third)
        roadTrips.appendTrackPoints(owner, third, listOf(io.tripventory.roadtrips.application.TrackPointInput(
            UUID.randomUUID(), 0, now, 45.0, 10.0, 6.0
        )))
        assertTrue(roadTrips.get(owner, third).trackPoints.isEmpty())

        val denied = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.undoLastOp(owner, first)
        }
        assertEquals("TRIP_SEGMENT_OWNERSHIP_CONFLICT", denied.kind)
        assertEquals(third, jdbc.queryForObject("SELECT trip_id FROM road_trip_segment WHERE id = ?", UUID::class.java, UUID.fromString(protected.id)))
        assertEquals(first, jdbc.queryForObject("SELECT trip_id FROM road_trip_segment WHERE id = ?", UUID::class.java, UUID.fromString(other.id)))
        assertEquals("SOFT_DELETED", jdbc.queryForObject("SELECT status FROM activity WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", String::class.java, second))
        assertTrue(roadTrips.get(owner, third).trackPoints.isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM road_trip_edit_op WHERE trip_id = ? AND op_kind = 'UNDO'", Int::class.java, first))

        // Stale segment privacy/mode updates may not silently act like successful local undo.
        val editDenied = assertThrows(io.tripventory.common.ConflictException::class.java) {
            segments.upsertSegments(owner, first, listOf(protected.copy(tripId = first.toString(), isPrivate = false)))
        }
        assertEquals("TRIP_SEGMENT_OWNERSHIP_CONFLICT", editDenied.kind)
        assertTrue(roadTrips.get(owner, third).trackPoints.isEmpty())
    }

    @Test
    fun topologyUndoPreservesPrivacyEditsOnExistingSegmentIds() {
        val trip = createTrip(owner)
        val right = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = trip.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = 1000L, endEpochMillis = 2000L, startZoneId = "UTC", endZoneId = "UTC",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 2,
            distanceMeters = 100.0, manualOverride = true
        )
        segments.upsertSegments(owner, trip, listOf(right))
        val split = segments.splitTrip(owner, trip, SplitRoadTripRequestDto(0, 500L, "Part two", UUID.randomUUID().toString()))
        val destination = UUID.fromString(split.getValue("secondTripId"))
        // Same segment ID, new explicit privacy intent. An ownership-only snapshot
        // cannot detect that the mask was edited after splitting.
        segments.upsertSegments(owner, destination, listOf(right.copy(tripId = destination.toString(), isPrivate = true)))
        val stale = assertThrows(io.tripventory.common.ConflictException::class.java) { segments.undoLastOp(owner, trip) }
        assertEquals("TRIP_SEGMENT_OWNERSHIP_CONFLICT", stale.kind)
        assertTrue(segments.listSegments(owner, destination).single().isPrivate)
        assertTrue(segments.listSegments(owner, trip).isEmpty())
    }

    @Test
    fun staleSplitUndoRejectsMissingSnapshotAndExtraDestinationSegments() {
        val trip = createTrip(owner)
        val segment = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = trip.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = 1000L, endEpochMillis = 2000L, startZoneId = "UTC", endZoneId = "UTC",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 2,
            distanceMeters = 100.0, isPrivate = true, manualOverride = true
        )
        segments.upsertSegments(owner, trip, listOf(segment))
        val split = segments.splitTrip(owner, trip, SplitRoadTripRequestDto(0, 500L, "Part two", UUID.randomUUID().toString()))
        val destination = UUID.fromString(split.getValue("secondTripId"))
        // New segment added after split must not be swept into first by a broad UPDATE.
        val extra = segment.copy(id = UUID.randomUUID().toString(), tripId = destination.toString(), startSequenceNo = 3, endSequenceNo = 4)
        segments.upsertSegments(owner, destination, listOf(extra))
        val stale = assertThrows(io.tripventory.common.ConflictException::class.java) { segments.undoLastOp(owner, trip) }
        assertEquals("TRIP_SEGMENT_OWNERSHIP_CONFLICT", stale.kind)
        assertEquals(setOf(segment.id, extra.id), segments.listSegments(owner, destination).map { it.id }.toSet())
        // Simulate older history lacking the explicit moved IDs: this is not reversible safely.
        jdbc.update("UPDATE road_trip_edit_op SET snapshot_json = snapshot_json - 'movedSegmentIds' WHERE trip_id = ? AND op_kind = 'SPLIT'", trip)
        val missing = assertThrows(io.tripventory.common.ConflictException::class.java) { segments.undoLastOp(owner, trip) }
        assertEquals("TRIP_SEGMENT_OWNERSHIP_CONFLICT", missing.kind)
        assertEquals(setOf(segment.id, extra.id), segments.listSegments(owner, destination).map { it.id }.toSet())
    }

    @Test
    fun togetherWithholdsManualSummaryStartingAtRecordedBreak() {
        val trip = createTrip(owner)
        jdbc.update("UPDATE road_trip_entry SET status = 'RECORDING', ended_at = NULL WHERE id = ?", trip)
        val now = Instant.now().minusSeconds(2)
        val start = now.toEpochMilli()
        roadTrips.appendTrackPoints(owner, trip, listOf(
            io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 0, now, 45.0, 10.0, 6.0),
            io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 1, now.plusSeconds(1), 46.0, 10.0, 6.0, discontinuityBefore = true)
        ))
        val stale = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = trip.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "MANUAL_OVERRIDE",
            startEpochMillis = start + 1000, endEpochMillis = start + 1000, startZoneId = "UTC", endZoneId = "UTC",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 1,
            distanceMeters = 111_000.0, manualOverride = true
        )
        segments.upsertSegments(owner, trip, listOf(stale))
        val share = together.createShare(owner, CreateTravelTogetherShareRequestDto(tripId = trip.toString(), title = "Public", scope = "TRIP", expiresInHours = 24))
        val invite = together.createInvite(owner, UUID.fromString(share.id), CreateTravelTogetherInviteRequestDto("OBSERVER", 12))
        assertTrue(together.readPublic(invite.token).segmentSummaries.isEmpty())
    }

    @Test
    fun preferencesEnforceOnDeviceOnlyAndQualityCounterOptIn() {
        val defaults = prefs.get(owner)
        assertFalse(defaults.enabled)
        assertTrue(defaults.onDeviceOnly)

        val updated = prefs.update(owner, AutopilotPreferencesDto(enabled = true, onDeviceOnly = true, cloudTrackSync = true, anonymousQualityCounters = false))
        assertFalse(updated.cloudTrackSync, "onDeviceOnly must suppress cloudTrackSync")

        prefs.recordQualityCounter(owner, AutopilotQualityCounterRequestDto("auto_visit.accept", 3, "2026-12-30"))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM autopilot_quality_counter WHERE user_id = ?", Int::class.java, owner))

        prefs.update(owner, updated.copy(anonymousQualityCounters = true))
        prefs.recordQualityCounter(owner, AutopilotQualityCounterRequestDto("auto_visit.accept", 3, "2026-12-30"))
        assertEquals(3L, jdbc.queryForObject("SELECT count_value FROM autopilot_quality_counter WHERE user_id = ?", Long::class.java, owner))
    }

    @Test
    fun travelTogetherEnforcesMidTripFloorPrivacyAndRevocationWithCorsAndUniform404() {
        val tripId = createTrip(owner, "Garda Shared")
        val privateSeg = RoadTripSegmentDto(
            id = UUID.randomUUID().toString(), tripId = tripId.toString(), mode = "CAR", confidence = 0.9,
            reason = "ROAD", rulesVersion = "v1", provenance = "OBSERVED",
            startEpochMillis = 1_000L, endEpochMillis = 2_000L, startZoneId = "Europe/Rome", endZoneId = "Europe/Rome",
            startLocalDate = "2026-07-10", endLocalDate = "2026-07-10", startSequenceNo = 1, endSequenceNo = 5,
            distanceMeters = 2_000.0, isPrivate = true
        )
        val earlySeg = privateSeg.copy(id = UUID.randomUUID().toString(), isPrivate = false, startEpochMillis = 3_000L, endEpochMillis = 4_000L, startSequenceNo = 6, endSequenceNo = 10)
        val lateSeg = privateSeg.copy(id = UUID.randomUUID().toString(), isPrivate = false, startEpochMillis = 10_000L, endEpochMillis = 12_000L, startSequenceNo = 11, endSequenceNo = 20, distanceMeters = 8_000.0)
        val overlapping = lateSeg.copy(
            id = UUID.randomUUID().toString(), startSequenceNo = 3, endSequenceNo = 4,
            distanceMeters = 123_000.0
        )
        segments.upsertSegments(owner, tripId, listOf(privateSeg, earlySeg, lateSeg, overlapping))

        val share = together.createShare(
            owner,
            CreateTravelTogetherShareRequestDto(
                tripId = tripId.toString(), title = "Garda Trip", scope = "TRIP",
                visibleFromAt = Instant.ofEpochMilli(8_000L).toString(), livePositionEnabled = false, expiresInHours = 48
            )
        )
        assertEquals("ONLY_ME", share.visibility)
        assertThrows(NotFoundException::class.java) {
            together.createShare(
                stranger,
                CreateTravelTogetherShareRequestDto(tripId = tripId.toString(), title = "Spoof", scope = "TRIP")
            )
        }
        val invite = together.createInvite(owner, UUID.fromString(share.id), CreateTravelTogetherInviteRequestDto("OBSERVER", 24))

        // Public view exposes ONLY non-private segments >= visibleFromAt.
        val resp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/travel-together"))
                .header(TravelTogetherService.HEADER_NAME, invite.token)
                .GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, resp.statusCode())
        assertEquals("no-store", resp.headers().firstValue("Cache-Control").orElse(""))
        assertEquals("noindex", resp.headers().firstValue("X-Robots-Tag").orElse(""))
        assertTrue(resp.body().contains("8.0"))
        assertFalse(resp.body().contains("2.0"))
        assertFalse(resp.body().contains("123.0"))

        // Unknown token -> 404.
        val unknownResp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/travel-together"))
                .header(TravelTogetherService.HEADER_NAME, "tvt_tok_UNKNOWN_SYNTH_TOKEN_000000000000000")
                .GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(404, unknownResp.statusCode())

        // Revocation returns same 404 immediately.
        together.revokeShare(owner, UUID.fromString(share.id))
        val revokedResp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/travel-together"))
                .header(TravelTogetherService.HEADER_NAME, invite.token)
                .GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(404, revokedResp.statusCode())

        // CORS preflight permits Tripventory-Together-Token.
        val preflight = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/travel-together"))
                .header("Origin", "http://localhost:8080")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", TravelTogetherService.HEADER_NAME)
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(preflight.statusCode() in 200..204)
    }

    @Test
    fun e2eResetClearsAutopilotAndAutoVisitAcrossSuccessiveRuns() {
        createTrip(owner)
        prefs.update(owner, AutopilotPreferencesDto(enabled = true, anonymousQualityCounters = true))
        prefs.recordQualityCounter(owner, AutopilotQualityCounterRequestDto("gps.fix", 2, "2026-12-30"))
        together.createShare(owner, CreateTravelTogetherShareRequestDto(title = "Reset Test", scope = "JOURNEY"))
        e2eSupport.resetCurrentUserTravelData()
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_entry WHERE user_id = ?", Int::class.java, owner))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM autopilot_preferences WHERE user_id = ?", Int::class.java, owner))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM travel_together_share WHERE owner_user_id = ?", Int::class.java, owner))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM autopilot_quality_counter WHERE user_id = ?", Int::class.java, owner))
    }

    @Test
    fun accountErasureCascadesAllAutopilotRows() {
        val tempUser = UUID.randomUUID()
        ensureUser(tempUser, "erase-synth-${tempUser}@example.test")
        val tripId = createTrip(tempUser)
        prefs.update(tempUser, AutopilotPreferencesDto(enabled = true))
        together.createShare(tempUser, CreateTravelTogetherShareRequestDto(tripId = tripId.toString(), title = "Erase Me"))
        archiveRepo.eraseAllUserData(tempUser)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_entry WHERE user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_segment WHERE user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM road_trip_edit_op WHERE user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM autopilot_preferences WHERE user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM travel_together_share WHERE owner_user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM travel_together_invite WHERE owner_user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM travel_together_participant WHERE participant_user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM autopilot_quality_counter WHERE user_id = ?", Int::class.java, tempUser))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE id = ?", Int::class.java, tempUser))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun datasource(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_autopilot_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

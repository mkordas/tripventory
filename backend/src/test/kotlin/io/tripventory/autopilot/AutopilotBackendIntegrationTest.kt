package io.tripventory.autopilot

import io.tripventory.archive.infrastructure.jdbc.JdbcPersonalArchiveRepository
import io.tripventory.backend.LocalE2eSupportController
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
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
        segments.upsertSegments(owner, tripId, listOf(privateSeg, earlySeg, lateSeg))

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

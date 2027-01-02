package io.tripventory.archive

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.shared.api.ArchiveValidationResultDto
import io.tripventory.shared.api.PersonalArchiveDto
import io.tripventory.shared.domain.PersonalArchiveValidator
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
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
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.zip.ZipInputStream

/** TV-272: versioned JSON/ZIP personal archive export, round-trip validator, and synchronous GDPR erasure. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class AccountArchiveAndErasureIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var archiveService: PersonalArchiveService
    private val http: HttpClient = HttpClient.newHttpClient()

    private val localUserId: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val userId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777771")
    private val otherUserId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777772")

    @BeforeEach
    fun resetUsers() {
        archiveService.eraseAccount(userId)
        archiveService.eraseAccount(otherUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
    }

    private fun seedRichUserData(targetUserId: UUID) {
        val airports = jdbc.queryForList("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code IS NOT NULL ORDER BY current_iata_code ASC LIMIT 2", UUID::class.java)
        val originAirport = airports[0]
        val destAirport = airports[1]
        val cityId = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' LIMIT 1", UUID::class.java)!!
        val countryId = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' LIMIT 1", UUID::class.java)!!

        // OIDC identity + first-party auth session/tokens (PII & sessions that GDPR erasure must wipe)
        val sessionId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO oidc_identity(id, issuer, subject, user_id) VALUES (?, 'https://accounts.google.com', ?, ?)",
            UUID.randomUUID(), "sub-$targetUserId", targetUserId
        )
        jdbc.update(
            """
            INSERT INTO auth_session(id, user_id, oidc_issuer, oidc_subject, email, display_name, client_platform, expires_at)
            VALUES (?, ?, 'https://accounts.google.com', ?, 'traveler@example.com', 'Alex Traveler', 'WEB', now() + interval '7 days')
            """.trimIndent(),
            sessionId, targetUserId, "sub-$targetUserId"
        )
        val refreshHash = ("refresh-$targetUserId").padEnd(64, '0').take(64)
        val accessHash = ("access-$targetUserId").padEnd(64, '0').take(64)
        jdbc.update(
            "INSERT INTO auth_refresh_token(id, session_id, token_hash, expires_at) VALUES (?, ?, ?, now() + interval '7 days')",
            UUID.randomUUID(), sessionId, refreshHash
        )
        jdbc.update(
            "INSERT INTO auth_access_token(id, session_id, user_id, token_hash, expires_at) VALUES (?, ?, ?, ?, now() + interval '1 hour')",
            UUID.randomUUID(), sessionId, targetUserId, accessHash
        )

        // Flight + override + booking + audit
        val flightActId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', '2026-03-01T08:00:00Z', '2026-03-01T10:30:00Z')",
            flightActId, targetUserId
        )
        jdbc.update(
            """
            INSERT INTO flight_activity(
                activity_id, user_id, activity_type, provider_code, provider_candidate_id, flight_number,
                origin_airport_id, destination_airport_id,
                scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                flight_status, time_precision
            ) VALUES (
                ?, ?, 'FLIGHT', 'MANUAL', ?, 'LO381',
                ?, ?,
                '2026-03-01 09:00:00', 'Europe/Warsaw', '+01:00', '2026-03-01T08:00:00Z',
                '2026-03-01 11:30:00', 'Europe/Berlin', '+01:00', '2026-03-01T10:30:00Z',
                'COMPLETED', 'EXACT_INSTANT'
            )
            """.trimIndent(),
            flightActId, targetUserId, "cand-$flightActId", originAirport, destAirport
        )
        jdbc.update(
            "INSERT INTO flight_country_stay_override(activity_id, user_id, mode) VALUES (?, ?, 'COUNT')",
            flightActId, targetUserId
        )
        jdbc.update(
            "INSERT INTO flight_booking_detail(activity_id, user_id, booking_code) VALUES (?, ?, 'ABC123')",
            flightActId, targetUserId
        )
        jdbc.update(
            """
            INSERT INTO flight_change_audit(id, user_id, activity_id, change_source, changed_fields, previous_values, new_values)
            VALUES (?, ?, ?, 'MANUAL_USER', '["flight_number"]'::jsonb, '{"flight_number":"LO380"}'::jsonb, '{"flight_number":"LO381"}'::jsonb)
            """.trimIndent(),
            UUID.randomUUID(), targetUserId, flightActId
        )

        // Road trip with GPS track point
        val tripActId = UUID.randomUUID()
        val tripId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', '2026-03-02T09:00:00Z', '2026-03-02T12:00:00Z')",
            tripActId, targetUserId
        )
        jdbc.update(
            """
            INSERT INTO road_trip_entry(id, user_id, activity_id, title, title_is_custom, capture_mode, travel_mode, status, started_at, ended_at)
            VALUES (?, ?, ?, 'Coastal Drive', TRUE, 'GPS_RECORDING', 'CAR', 'COMPLETED', '2026-03-02T09:00:00Z', '2026-03-02T12:00:00Z')
            """.trimIndent(),
            tripId, targetUserId, tripActId
        )
        jdbc.update(
            """
            INSERT INTO road_trip_track_point(id, road_trip_id, user_id, client_sample_id, sequence_no, recorded_at, latitude, longitude, accuracy_meters, altitude_meters, location)
            VALUES (?, ?, ?, ?, 0, '2026-03-02T09:05:00Z', 47.3769, 8.5417, 4.5, 408.0, ST_SetSRID(ST_MakePoint(8.5417, 47.3769), 4326))
            """.trimIndent(),
            UUID.randomUUID(), tripId, targetUserId, UUID.randomUUID()
        )

        // Visit + country scope
        val visitActId = UUID.randomUUID()
        val visitId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')",
            visitActId, targetUserId
        )
        jdbc.update(
            """
            INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, source, notes)
            VALUES (?, ?, ?, ?, 'EXACT_DAY', '2026-03-02', '2026-03-02', 'MANUAL_USER', 'Great stop')
            """.trimIndent(),
            visitId, targetUserId, visitActId, cityId
        )
        jdbc.update(
            "INSERT INTO visit_episode_country_scope(visit_episode_id, country_geo_entity_id) VALUES (?, ?)",
            visitId, countryId
        )

        // Activity relation
        jdbc.update(
            "INSERT INTO activity_relation(id, user_id, activity_id, related_activity_id, relation_type) VALUES (?, ?, ?, ?, 'EXPLICITLY_RELATED')",
            UUID.randomUUID(), targetUserId, flightActId, tripActId
        )

        // User collection + member
        val collectionId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO collection(id, owner_user_id, name, description, collection_kind) VALUES (?, ?, 'My Favorites', 'Top spots', 'USER_COLLECTION')",
            collectionId, targetUserId
        )
        jdbc.update(
            "INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)",
            UUID.randomUUID(), collectionId, cityId
        )

        // Preferences & counting options
        jdbc.update(
            "INSERT INTO user_country_category_preference(user_id, category_code, included) VALUES (?, 'DISPUTED_AREA', TRUE)",
            targetUserId
        )
        jdbc.update(
            "INSERT INTO user_country_counting_options(user_id, count_western_sahara_city_visits, transit_threshold_minutes, allow_manual_country_marking) VALUES (?, FALSE, 240, TRUE)",
            targetUserId
        )

        // Import batch provenance
        val batchId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema) VALUES (?, ?, 'a,b', ?, 'COMMITTED', 'NATIVE')",
            batchId, targetUserId, "0".repeat(64)
        )
    }

    @Test
    fun `airport briefing archive includes owned private history and notes, excludes other owners and erases successors`() {
        val airportId = requireNotNull(jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code IS NOT NULL ORDER BY current_iata_code LIMIT 1", UUID::class.java))
        val iata = requireNotNull(jdbc.queryForObject("SELECT current_iata_code FROM airport_detail WHERE geo_entity_id=?", String::class.java, airportId))
        val old = UUID.randomUUID()
        val replacement = UUID.randomUUID()
        val otherCard = UUID.randomUUID()
        val ownFingerprint = "a".repeat(64)
        jdbc.update("""
            INSERT INTO user_lounge_access(id,user_id,program,alias,visits_limit,visits_used,active,archived_at,create_request_sha256,version,created_at,updated_at)
            VALUES (?,?,'PRIORITY_PASS','Own archived card',5,0,false,'2026-01-03T10:00:00Z',?,3,'2026-01-01T10:00:00Z','2026-01-03T10:00:00Z')
            """.trimIndent(),old,userId,ownFingerprint)
        jdbc.update("""
            INSERT INTO user_lounge_access(id,user_id,program,alias,create_request_sha256,replaces_archived_id,replaces_archived_version,created_at,updated_at)
            VALUES (?,?,'PRIORITY_PASS','Own replacement',?,?,3,'2026-01-04T10:00:00Z','2026-01-04T10:00:00Z')
            """.trimIndent(),replacement,userId,"b".repeat(64),old)
        jdbc.update("INSERT INTO user_lounge_access(id,user_id,program,alias,create_request_sha256) VALUES (?,?,'PRIORITY_PASS','Other private card',?)",
            otherCard,otherUserId,"c".repeat(64))
        jdbc.update("""
            INSERT INTO user_lounge_visits(id,user_id,access_id,airport_id,airport_iata,branch_id,visited_at,created_at,undone_at)
            VALUES (?,?,?,?,?,'fixture','2026-01-02T10:00:00Z','2026-01-02T10:00:00Z','2026-01-03T10:00:00Z')
            """.trimIndent(),UUID.randomUUID(),userId,old,airportId,iata)
        jdbc.update("INSERT INTO flight_terminal_alert_prefs(user_id,enabled) VALUES (?,false)",userId)
        jdbc.update("""
            INSERT INTO baggage_check_reports(id,user_id,airport_id,airport_iata,operating_airline,local_departure_date,flight_segment_key,retracted)
            VALUES (?,?,?,?,'FR','2026-01-02','fixture',true)
            """.trimIndent(),UUID.randomUUID(),userId,airportId,iata)
        jdbc.update("INSERT INTO wifi_speed_reports(id,user_id,airport_id,airport_iata,network_id,login_notes) VALUES (?,?,?,?,?,?)",
            UUID.randomUUID(),userId,airportId,iata,"fixture","Own private login note")
        jdbc.update("INSERT INTO wifi_speed_reports(id,user_id,airport_id,airport_iata,network_id,login_notes) VALUES (?,?,?,?,?,?)",
            UUID.randomUUID(),otherUserId,airportId,iata,"fixture-other","Other private login note")

        val archive = archiveService.exportArchive(userId)
        val data = requireNotNull(archive.airportBriefing)
        assertEquals(2,data.loungeAccess.size)
        assertTrue(data.loungeAccess.single { it.access.id == old.toString() }.access.replaced)
        assertEquals(old.toString(),data.loungeAccess.single { it.access.id == replacement.toString() }.replacesArchivedId)
        assertTrue(data.loungeVisits.single().visit.undone)
        assertEquals(airportId.toString(),data.loungeVisits.single().visit.airportId)
        assertEquals(false,data.alertPreferences?.preferences?.enabled)
        assertTrue(data.baggageReports.single().retracted)
        assertEquals("Own private login note",data.wifiReports.single().report.loginNotes)
        assertEquals(2,archive.account.counts.loungeAccess)
        assertEquals(1,archive.account.counts.loungeVisits)
        assertEquals(1,archive.account.counts.baggageReports)
        assertEquals(1,archive.account.counts.wifiReports)
        val json = archiveService.exportArchiveJson(userId)
        assertFalse(json.contains("Other private"))
        assertFalse(json.contains(ownFingerprint))
        assertTrue(archiveService.validateArchiveJson(json).valid)
        assertTrue(archiveService.validateArchiveJson(json).warnings.isEmpty())
        assertTrue(archiveService.validateArchiveZip(archiveService.exportArchiveZip(userId)).valid)

        archiveService.eraseAccount(userId)
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM user_lounge_access WHERE user_id=?",Int::class.java,userId))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM user_lounge_visits WHERE user_id=?",Int::class.java,userId))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM flight_terminal_alert_prefs WHERE user_id=?",Int::class.java,userId))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM baggage_check_reports WHERE user_id=?",Int::class.java,userId))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM wifi_speed_reports WHERE user_id=?",Int::class.java,userId))
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM user_lounge_access WHERE user_id=?",Int::class.java,otherUserId))
        assertEquals("Other private login note",archiveService.exportArchive(otherUserId).airportBriefing?.wifiReports?.single()?.report?.loginNotes)
    }

    @Test
    fun `json and zip archive export round-trip cleanly with gpx tracks and zero validation issues`() {
        seedRichUserData(userId)

        val jsonText = archiveService.exportArchiveJson(userId)
        val jsonValidation = archiveService.validateArchiveJson(jsonText)
        assertTrue(jsonValidation.valid, "Expected valid JSON export, got errors=${jsonValidation.errors}")
        assertTrue(jsonValidation.warnings.isEmpty(), "Expected zero warnings, got ${jsonValidation.warnings}")
        assertEquals(PersonalArchiveDto.CURRENT_SCHEMA_VERSION, jsonValidation.schemaVersion)
        assertEquals(1, jsonValidation.summary?.flights)
        assertEquals(1, jsonValidation.summary?.trips)
        assertEquals(1, jsonValidation.summary?.trackPoints)
        assertEquals(1, jsonValidation.summary?.visits)
        assertEquals(1, jsonValidation.summary?.collections)
        assertEquals(1, jsonValidation.summary?.flightStayOverrides)
        assertEquals(1, jsonValidation.summary?.countryCategoryPreferences)
        assertEquals(1, jsonValidation.summary?.flightAuditEntries)
        assertEquals(1, jsonValidation.summary?.activityRelations)
        assertEquals(1, jsonValidation.summary?.importBatches)

        // Ensure PII / auth tokens never leak into exported JSON
        assertFalse(jsonText.contains("refresh-hash-"))
        assertFalse(jsonText.contains("access-hash-"))
        assertFalse(jsonText.contains("traveler@example.com"))

        // ZIP archive contains manifest.json, archive.json, and gpx/trip-<id>.gpx
        val zipBytes = archiveService.exportArchiveZip(userId)
        val zipValidation = archiveService.validateArchiveZip(zipBytes)
        assertTrue(zipValidation.valid, "Expected valid ZIP export, got errors=${zipValidation.errors}")

        val entryNames = mutableListOf<String>()
        var gpxContent: String? = null
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryNames += entry.name
                if (entry.name.startsWith("gpx/trip-") && entry.name.endsWith(".gpx")) {
                    gpxContent = zis.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        assertTrue("manifest.json" in entryNames)
        assertTrue("archive.json" in entryNames)
        assertNotNull(gpxContent)
        assertTrue(gpxContent!!.contains("<gpx version=\"1.1\""))
        assertTrue(gpxContent.contains("lat=\"47.3769\" lon=\"8.5417\""))
    }

    @Test
    fun `synchronous gdpr account erasure removes all user data and sessions without affecting other users or system sets`() {
        seedRichUserData(userId)
        seedRichUserData(otherUserId)
        val systemSetsBefore = jdbc.queryForObject("SELECT count(*) FROM collection WHERE owner_user_id IS NULL", Int::class.java)!!

        val response = archiveService.eraseAccount(userId)
        assertEquals(userId.toString(), response.erasedUserId)
        assertEquals(1, response.deletedCounts["app_user"])
        assertEquals(1, response.deletedCounts["oidc_identity"])
        assertEquals(1, response.deletedCounts["auth_session"])
        assertEquals(1, response.deletedCounts["auth_refresh_token"])
        assertEquals(1, response.deletedCounts["auth_access_token"])

        // Zero rows remaining for erased user across all user-scoped tables
        val tablesWithUserId = listOf(
            "oidc_identity", "auth_session", "auth_access_token", "activity", "activity_relation",
            "flight_activity", "flight_change_audit", "flight_country_stay_override", "flight_booking_detail",
            "flight_quality_issue", "road_trip_entry", "road_trip_city_stop", "road_trip_track_point",
            "visit_episode", "csv_import_batch", "sync_mutation",
            "user_country_category_preference", "user_country_counting_options"
        )
        tablesWithUserId.forEach { table ->
            val count = jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, userId)
            assertEquals(0, count, "Expected 0 rows in $table for erased user")
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id = ?", Int::class.java, userId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM collection WHERE owner_user_id = ?", Int::class.java, userId))

        // Other user and global system sets are completely untouched
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id = ?", Int::class.java, otherUserId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, otherUserId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM auth_session WHERE user_id = ?", Int::class.java, otherUserId))
        assertEquals(systemSetsBefore, jdbc.queryForObject("SELECT count(*) FROM collection WHERE owner_user_id IS NULL", Int::class.java))
    }

    @Test
    fun `http endpoints export json and zip, validate archive, reject bad format, and erase account`() {
        fun uri(path: String) = URI.create("http://localhost:$port$path")

        val jsonResp = http.send(HttpRequest.newBuilder(uri("/api/v1/account/export?format=json")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, jsonResp.statusCode())
        assertEquals("no-store", jsonResp.headers().firstValue("Cache-Control").orElse(null))
        assertTrue(jsonResp.headers().firstValue("Content-Disposition").orElse("").contains(".json"))
        val body = jsonResp.body()
        assertTrue(PersonalArchiveValidator.validateJson(body).valid)

        val zipResp = http.send(HttpRequest.newBuilder(uri("/api/v1/account/export?format=zip")).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200, zipResp.statusCode())
        assertEquals("application/zip", zipResp.headers().firstValue("Content-Type").orElse(null))
        assertTrue(archiveService.validateArchiveZip(zipResp.body()).valid)

        val badResp = http.send(HttpRequest.newBuilder(uri("/api/v1/account/export?format=xml")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(400, badResp.statusCode())

        val validateResp = http.send(
            HttpRequest.newBuilder(uri("/api/v1/account/archive/validate"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, validateResp.statusCode())
        assertTrue(validateResp.body().contains("\"valid\":true"))

        val deleteResp = http.send(HttpRequest.newBuilder(uri("/api/v1/account")).DELETE().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, deleteResp.statusCode())
        assertEquals("no-store", deleteResp.headers().firstValue("Cache-Control").orElse(null))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM app_user WHERE id = ?", Int::class.java, localUserId))
        // Re-seed local user so subsequent tests in the same suite see it
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_account_archive_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

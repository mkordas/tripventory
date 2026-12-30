package io.tripventory.visits

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.VisitProfileCatalogLoader
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.common.ConflictException
import io.tripventory.visits.application.AutoVisitCommitService
import io.tripventory.visits.application.AutoVisitConsentEpochCommand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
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
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** TV-821: GPS_AUTOMATIC visits commit coordinate-free receipts through the existing visit API. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.autovisit.auto-enabled=true"]
)
@ActiveProfiles("local")
class AutoVisitApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var visitProfiles: VisitProfileCatalogLoader
    @Autowired private lateinit var consent: AutoVisitCommitService
    @Autowired private lateinit var circles: SharingCircleService
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val mapper = ObjectMapper()
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")
    /** Fixture profile id from autovisit-fixture; never delete the geo row (FKs from catalogue tests). */
    private val qualified = UUID.fromString("a0000000-0000-4000-8000-000000000001")
    private val placeId = qualified
    private val receiptZone = "Europe/Paris"
    private val receiptDay = LocalDate.now(ZoneId.of(receiptZone)).minusDays(2)

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", demoUser)
        jdbc.update("DELETE FROM live_moment WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)", demoUser)
        jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM auto_visit_receipt WHERE geo_entity_id = ?", placeId)
        jdbc.update("DELETE FROM auto_visit_suppression WHERE geo_entity_id = ?", placeId)
        jdbc.update(
            "DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE geo_entity_id = ?)",
            placeId,
        )
        jdbc.update("DELETE FROM visit_episode WHERE geo_entity_id = ?", placeId)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM auto_visit_receipt WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM auto_visit_suppression WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM auto_visit_detection_tombstone WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM auto_visit_consent_epoch WHERE user_id = ?", demoUser)
        jdbc.update(
            "DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE user_id = ?)",
            demoUser,
        )
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", demoUser)
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Auto fixture', 'ACTIVE') ON CONFLICT (id) DO UPDATE SET lifecycle_status = 'ACTIVE'",
            placeId
        )
        jdbc.update(
            "INSERT INTO place_detail(geo_entity_id, category_code) VALUES (?, 'LANDMARK') ON CONFLICT (geo_entity_id) DO UPDATE SET category_code = 'LANDMARK'",
            placeId
        )
    }

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun registerConsent(epochId: UUID = UUID.randomUUID(), revision: Long = 1L) {
        assertEquals(204, call(
            "POST", "/api/v1/visits/auto/consent-epochs",
            """{"epochId":"$epochId","epochRevision":$revision,"standingForeground":true}"""
        ).statusCode())
    }

    private fun receiptJson(
        epochId: UUID,
        revision: Long,
        detectionId: UUID,
        day: LocalDate = receiptDay,
        zone: String = receiptZone,
        start: Instant = day.atStartOfDay(ZoneId.of(zone)).plusHours(10).toInstant(),
        created: Instant = start.plusSeconds(615),
    ): String {
        val bundle = visitProfiles.bundle.version
        val end = start.plusSeconds(610)
        return """
        {
          "geoEntityId":"$placeId",
          "precision":"EXACT_DAY",
          "startsOn":"$day",
          "endsOn":"$day",
          "source":"GPS_AUTOMATIC",
          "autoVisitReceipt":{
            "profileVersion":"$bundle",
            "consentEpochId":"$epochId",
            "consentEpochRevision":$revision,
            "firstFixAt":"$start",
            "lastFixAt":"$end",
            "localDate":"$day",
            "zoneId":"$zone",
            "independentFixCount":3,
            "worstAccuracyM":15,
            "trigger":"FOREGROUND",
            "detectionId":"$detectionId",
            "deviceCreatedAt":"$created"
          }
        }
        """.trimIndent()
    }

    private fun registerConsentAndSharing(): UUID {
        val circle = UUID.fromString(circles.createCircle(demoUser, "Test circle").id)
        circles.grantConsent(demoUser, circle, LiveConsentKind.PLACES, null)
        // Synthetic fixture: consent was granted before the captured dwell, not merely
        // before synchronization. The delivery gate also checks occurrence time.
        jdbc.update("UPDATE circle_consent SET granted_at = ? WHERE circle_id = ? AND consent_kind = 'PLACES'",
            Timestamp.from(observation.minusSeconds(3 * 3600)), circle)
        return UUID.randomUUID().also { registerConsent(it) }
    }

    private val observation = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(10)

    private fun recentReceipt(epoch: UUID, delaySeconds: Long = 5): String {
        val start = observation.minusSeconds(delaySeconds + 610)
        return receiptJson(
            epoch, 1, UUID.randomUUID(), day = start.atZone(ZoneId.of(receiptZone)).toLocalDate(),
            start = start, created = observation,
        )
    }

    private fun assertNoMoment() {
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, demoUser))
    }

    @Test
    fun `AUTO at two hours records only canonical place and visit once with separate clocks`() {
        val body = recentReceipt(registerConsentAndSharing(), delaySeconds = 7200)
        val before = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val response = call("POST", "/api/v1/visits", body)
        assertEquals(201, response.statusCode(), response.body())
        val after = Instant.now()
        assertEquals(201, call("POST", "/api/v1/visits", body).statusCode())
        val row = jdbc.queryForMap(
            """SELECT kind, origin, source_ref, place_entity_id, occurred_at, observed_at, processed_at,
                      zone_id, local_date, payload::text AS payload
                 FROM live_moment WHERE user_id = ?""", demoUser,
        )
        assertEquals("AUTO_VISIT_CONFIRMED", row["origin"])
        assertEquals("AT_ATTRACTION", row["kind"])
        assertEquals(placeId, row["place_entity_id"])
        assertEquals(mapper.readTree(response.body()).path("id").asString(), row["source_ref"])
        assertEquals("{}", row["payload"])
        assertEquals(receiptZone, row["zone_id"])
        assertEquals(observation.minusSeconds(7200).atZone(ZoneId.of(receiptZone)).toLocalDate().toString(), row["local_date"].toString())
        assertEquals(observation.minusSeconds(7200), (row["occurred_at"] as Timestamp).toInstant())
        assertEquals(observation, (row["observed_at"] as Timestamp).toInstant())
        val circle = jdbc.queryForObject("SELECT id FROM sharing_circle WHERE user_id = ?", UUID::class.java, demoUser)!!
        assertTrue(circles.mayReachCircle(demoUser, circle, io.tripventory.shared.livemoments.LiveMomentKind.AT_ATTRACTION,
            (row["occurred_at"] as Timestamp).toInstant()))
        assertTrue((row["processed_at"] as Timestamp).toInstant() in before..after)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, demoUser))
    }

    @Test
    fun `dwell crossing midnight retains first-fix visit date and occurrence-day announcement key`() {
        val epoch = registerConsentAndSharing()
        val end = observation.minusSeconds(5)
        val start = end.minusSeconds(610)
        // Choose a deterministic synthetic offset that makes the final fix
        // 00:05 local time regardless of CI's real UTC clock.
        val utcSecondOfDay = Math.floorMod(end.epochSecond, 86400L)
        val offsetSeconds = Math.floorMod(300L - utcSecondOfDay + 43200L, 86400L) - 43200L
        val zone = java.time.ZoneOffset.ofTotalSeconds(offsetSeconds.toInt())
        val firstDay = start.atZone(zone).toLocalDate()
        val occurrenceDay = end.atZone(zone).toLocalDate()
        assertEquals(firstDay.plusDays(1), occurrenceDay)
        val body = receiptJson(epoch, 1, UUID.randomUUID(), day = firstDay, zone = zone.id,
            start = start, created = observation)
        val response = call("POST", "/api/v1/visits", body)
        assertEquals(201, response.statusCode(), response.body())
        val visitId = UUID.fromString(mapper.readTree(response.body()).path("id").asString())
        assertEquals(firstDay, jdbc.queryForObject("SELECT starts_on FROM visit_episode WHERE id = ?", java.sql.Date::class.java, visitId)!!.toLocalDate())
        val row = jdbc.queryForMap("SELECT local_date, dedup_key FROM live_moment WHERE user_id = ?", demoUser)
        assertEquals(occurrenceDay.toString(), row["local_date"].toString())
        assertEquals("AT_ATTRACTION:$placeId:$occurrenceDay", row["dedup_key"])
    }

    @Test
    fun `device seal over two hours after dwell suppresses only the moment`() {
        val response = call("POST", "/api/v1/visits", recentReceipt(registerConsentAndSharing(), delaySeconds = 7201))
        assertEquals(201, response.statusCode(), response.body())
        assertNoMoment()
        assertEquals("STALE_OCCURRENCE", jdbc.queryForObject(
            "SELECT reason FROM live_moment_suppression WHERE user_id = ?", String::class.java, demoUser,
        ))
    }

    @Test
    fun `late offline processing saves history without announcing`() {
        val epoch = registerConsentAndSharing()
        val sealedAt = observation.minusSeconds(901)
        val start = sealedAt.minusSeconds(615)
        val body = receiptJson(epoch, 1, UUID.randomUUID(),
            day = start.atZone(ZoneId.of(receiptZone)).toLocalDate(), start = start, created = sealedAt)
        val response = call("POST", "/api/v1/visits", body)
        assertEquals(201, response.statusCode(), response.body())
        assertNoMoment()
        assertEquals("SYNC_REPLAY", jdbc.queryForObject(
            "SELECT reason FROM live_moment_suppression WHERE user_id = ?", String::class.java, demoUser,
        ))
    }

    @Test
    fun `GPS consent alone saves history without sharing`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val response = call("POST", "/api/v1/visits", recentReceipt(epoch))
        assertEquals(201, response.statusCode(), response.body())
        assertNoMoment()
        assertEquals("NO_CONSENT", jdbc.queryForObject(
            "SELECT reason FROM live_moment_suppression WHERE user_id = ?", String::class.java, demoUser,
        ))
    }

    @Test
    fun `revoked GPS epoch cannot publish even with active sharing`() {
        val epoch = registerConsentAndSharing()
        val body = recentReceipt(epoch)
        assertEquals(204, call(
            "POST", "/api/v1/visits/auto/consent-epochs",
            """{"epochId":"$epoch","epochRevision":1,"standingForeground":true,"revokedAt":"${Instant.now()}"}""",
        ).statusCode())
        assertEquals(409, call("POST", "/api/v1/visits", body).statusCode())
        assertNoMoment()
    }

    @Test
    fun `suggestion-only profile cannot claim AUTO but explicit here-now uses its own origin`() {
        val body = recentReceipt(registerConsentAndSharing())
        jdbc.update("UPDATE place_detail SET category_code = 'PARK' WHERE geo_entity_id = ?", placeId)
        try {
            assertEquals(409, call("POST", "/api/v1/visits", body).statusCode())
            assertNoMoment()
            val confirmed = call(
                "POST", "/api/v1/live/here-now",
                """{"placeId":"$placeId","observedAt":"$observation","deviceZone":"$receiptZone","clientMutationId":"${UUID.randomUUID()}"}""",
            )
            assertEquals(200, confirmed.statusCode(), confirmed.body())
            assertEquals("LIVE_HERE_NOW", jdbc.queryForObject(
                "SELECT origin FROM live_moment WHERE user_id = ?", String::class.java, demoUser,
            ))
        } finally {
            jdbc.update("UPDATE place_detail SET category_code = 'LANDMARK' WHERE geo_entity_id = ?", placeId)
        }
    }

    @Test
    fun `automatic visit is idempotent by detectionId and manual visit wins`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val detection = UUID.randomUUID()
        val first = call("POST", "/api/v1/visits", receiptJson(epoch, 1, detection))
        assertEquals(201, first.statusCode(), first.body())
        val retry = call("POST", "/api/v1/visits", receiptJson(epoch, 1, detection))
        assertEquals(201, retry.statusCode())
        assertEquals(mapper.readTree(first.body()).path("id"), mapper.readTree(retry.body()).path("id"))
        assertEquals("GPS_AUTOMATIC", mapper.readTree(first.body()).path("source").asString())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))

        assertEquals(409, call("POST", "/api/v1/visits", """{"geoEntityId":"$placeId","precision":"UNKNOWN"}""").statusCode())
        val blocked = call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID()))
        assertEquals(409, blocked.statusCode())
    }

    @Test
    fun `a second country through the canonical city makes a first automatic receipt ineligible`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val countries = jdbc.query(
            """SELECT e.id FROM geo_entity e JOIN territorial_unit_detail td ON td.geo_entity_id = e.id
                WHERE e.entity_type = 'TERRITORIAL_UNIT' AND td.unit_kind = 'SOVEREIGN_STATE'
                ORDER BY e.id LIMIT 2""".trimIndent(),
        ) { rs, _ -> rs.getObject(1, UUID::class.java) }
        assertEquals(2, countries.size)
        val city = UUID.randomUUID()
        val relations = List(3) { UUID.randomUUID() }
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', 'Auto fixture city', 'ACTIVE')", city)
        try {
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
                relations[0], countries[0], placeId)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')",
                relations[1], countries[1], city)
            jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TEST')",
                relations[2], city, placeId)
            val response = call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID()))
            assertEquals(409, response.statusCode(), response.body())
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::int FROM auto_visit_receipt WHERE user_id = ?", Int::class.java, demoUser))
        } finally {
            relations.forEach { jdbc.update("DELETE FROM geo_entity_relationship WHERE id = ?", it) }
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", city)
        }
    }

    @Test
    fun `manual visit before automatic blocks a later receipt`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$placeId","precision":"UNKNOWN"}""").statusCode())
        assertEquals(409, call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID())).statusCode())
    }

    @Test
    fun `revocation during capture and reset epoch reject unsynced receipts`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val detection = UUID.randomUUID()
        val revokedDuringCapture = receiptDay.atStartOfDay(ZoneId.of(receiptZone)).plusHours(10).plusMinutes(5).toInstant()
        assertEquals(204, call(
            "POST", "/api/v1/visits/auto/consent-epochs",
            """{"epochId":"$epoch","epochRevision":1,"standingForeground":true,"revokedAt":"$revokedDuringCapture"}"""
        ).statusCode())
        assertEquals(409, call("POST", "/api/v1/visits", receiptJson(epoch, 1, detection)).statusCode())

        registerConsent(UUID.randomUUID(), 2L)
        assertEquals(409, call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID())).statusCode())
    }

    @Test
    fun `revoked epoch is terminal but repeating the same revocation is idempotent`() {
        val epoch = UUID.randomUUID()
        val enrolled = AutoVisitConsentEpochCommand(epoch, 1, standingForeground = true)
        val revokedAt = Instant.parse("2026-01-01T10:00:00Z")
        val revoked = enrolled.copy(revokedAt = revokedAt)
        consent.upsertConsentEpoch(demoUser, enrolled)
        consent.upsertConsentEpoch(demoUser, revoked)
        consent.upsertConsentEpoch(demoUser, revoked)
        assertThrows(ConflictException::class.java) { consent.upsertConsentEpoch(demoUser, enrolled) }
        assertThrows(ConflictException::class.java) {
            consent.upsertConsentEpoch(demoUser, enrolled.copy(epochRevision = 2))
        }
        assertEquals(revokedAt, jdbc.query(
            "SELECT revoked_at FROM auto_visit_consent_epoch WHERE user_id = ? AND id = ?",
            { rs, _ -> rs.getTimestamp(1).toInstant() }, demoUser, epoch,
        ).single())
        consent.upsertConsentEpoch(demoUser, enrolled.copy(epochId = UUID.randomUUID(), epochRevision = 2))
    }

    @Test
    fun `normal stop narrows an active interval without allowing a same-revision extension`() {
        val epoch = UUID.randomUUID()
        val started = Instant.parse("2026-01-01T10:00:00Z")
        val initial = AutoVisitConsentEpochCommand(epoch, 1, standingForeground = false,
            backgroundStartedAt = started, backgroundEndsAt = started.plusSeconds(3_600))
        val stopped = initial.copy(backgroundEndsAt = started.plusSeconds(1_800))
        consent.upsertConsentEpoch(demoUser, initial)
        consent.upsertConsentEpoch(demoUser, stopped)
        consent.upsertConsentEpoch(demoUser, stopped)
        assertThrows(ConflictException::class.java) { consent.upsertConsentEpoch(demoUser, initial) }
        assertThrows(ConflictException::class.java) {
            consent.upsertConsentEpoch(demoUser, stopped.copy(standingForeground = true))
        }
        assertEquals(stopped.backgroundEndsAt, jdbc.query(
            "SELECT background_ends_at FROM auto_visit_consent_epoch WHERE user_id = ? AND id = ?",
            { rs, _ -> rs.getTimestamp(1).toInstant() }, demoUser, epoch,
        ).single())
    }

    @Test
    fun `delayed reset cannot lower an existing tombstone revision`() {
        val detection = UUID.randomUUID()
        consent.tombstoneDetection(demoUser, detection, 3)
        consent.tombstoneDetection(demoUser, detection, 2)
        assertEquals(3L, jdbc.query(
            "SELECT epoch_revision FROM auto_visit_detection_tombstone WHERE user_id = ? AND detection_id = ?",
            { rs, _ -> rs.getLong(1) }, demoUser, detection,
        ).single())
    }

    @Test
    fun `future receipts and future device seal times are not recorded`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val future = call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID(), day = receiptDay.plusDays(4)))
        assertEquals(400, future.statusCode(), future.body())
        val sealedInFuture = receiptJson(epoch, 1, UUID.randomUUID()).replace(
            Regex("(\"deviceCreatedAt\":\")[^\"]+"),
        ) { match -> match.groupValues[1] + Instant.now().plusSeconds(86_400) }
        val invalidSeal = call("POST", "/api/v1/visits", sealedInFuture)
        assertEquals(400, invalidSeal.statusCode(), invalidSeal.body())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)::int FROM auto_visit_receipt WHERE user_id = ?", Int::class.java, demoUser))
    }

    @Test
    fun `revocation cancels an earlier receipt that was never synced but still permits existing replay`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val committed = receiptJson(epoch, 1, UUID.randomUUID(), day = receiptDay.minusDays(1))
        assertEquals(201, call("POST", "/api/v1/visits", committed).statusCode())
        val revoked = receiptDay.atStartOfDay(ZoneId.of(receiptZone)).plusHours(11).toInstant()
        assertEquals(204, call(
            "POST", "/api/v1/visits/auto/consent-epochs",
            """{"epochId":"$epoch","epochRevision":1,"standingForeground":true,"revokedAt":"$revoked"}""",
        ).statusCode())
        // Remove the existing, different day's visit from the new-award path by checking its
        // specific rejection reason. Replay itself must not create another record.
        val queued = call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID()))
        assertEquals(409, queued.statusCode(), queued.body())
        assertTrue(queued.body().contains("This automatic-visit consent epoch has been revoked."), queued.body())
        assertEquals(201, call("POST", "/api/v1/visits", committed).statusCode())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM auto_visit_receipt WHERE user_id = ?", Int::class.java, demoUser))
    }

    @Test
    fun `an expired receipt is rejected`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val response = call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID(), day = receiptDay.minusDays(30)))
        assertEquals(400, response.statusCode(), response.body())
    }

    @Test
    fun `undo soft-delete records suppression`() {
        val epoch = UUID.randomUUID()
        registerConsent(epoch)
        val detection = UUID.randomUUID()
        val created = call("POST", "/api/v1/visits", receiptJson(epoch, 1, detection))
        assertEquals(201, created.statusCode(), created.body())
        val id = mapper.readTree(created.body()).path("id").asString()
        assertEquals(204, call("DELETE", "/api/v1/visits/$id").statusCode())
        assertTrue(
            jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM auto_visit_suppression WHERE user_id = ? AND geo_entity_id = ?)",
                Boolean::class.java, demoUser, placeId
            )!!
        )
        assertEquals(
            409,
            call("POST", "/api/v1/visits", receiptJson(epoch, 1, UUID.randomUUID())).statusCode()
        )
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.visit-profiles.root") { "autovisit-fixture/catalogue" }
        }
    }
}
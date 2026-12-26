package io.tripventory.visits

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.privacy.application.LiveCollectibles
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityCardExtras
import io.tripventory.visits.application.HereNowCommand
import io.tripventory.visits.application.HereNowService
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.sql.SQLException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TV-1060 PostGIS integration tests for `POST /api/v1/live/here-now`, visit reuse, Undo, ordinary visit silence,
 * replay suppression, double-tap concurrency and coordinate/origin rejection.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false"],
)
@ActiveProfiles("local")
class HereNowIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var sharingCircles: SharingCircleService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var entityCardExtras: JdbcEntityCardExtras
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var collectibles: LiveCollectibles
    @Autowired private lateinit var liveMoments: LiveMomentRecorder
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val user: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

    private val franceId: UUID = UUID.fromString("10000000-0000-4000-8000-000000000003")
    private val parisCityId: UUID = UUID.fromString("20000000-0000-4000-8000-000000000003")
    private val farmingtonCityId: UUID = UUID.fromString("20000000-0000-4000-8000-000000000004")
    private val cdgAirportId: UUID = UUID.fromString("30000000-0000-4000-8000-000000000003")

    private val inCityAttractionId: UUID = UUID.fromString("60000000-0000-4000-8000-000000000101")
    private val remoteAttractionId: UUID = UUID.fromString("60000000-0000-4000-8000-000000000102")
    private val closedAttractionId: UUID = UUID.fromString("60000000-0000-4000-8000-000000000103")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", user)
        jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", user)
        jdbc.update("DELETE FROM live_moment WHERE user_id = ?", user)
        jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", user)
        jdbc.update("DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)", user)
        jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", user)
        jdbc.update("DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE user_id = ?)", user)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", user)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", user)

        // Ensure Paris carries its canonical GeoNames capital identity so it is a visible city (OD-11).
        jdbc.update(
            """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
               VALUES (?, ?, 'GEONAMES', '2988507') ON CONFLICT DO NOTHING""".trimIndent(),
            UUID.nameUUIDFromBytes("TV1060:GEONAMES:PARIS".toByteArray()),
            parisCityId,
        )

        // Seed synthetic attractions: one inside Paris's WITHIN_CITY_BOUNDARY, one outside any city boundary, one closed.
        seedAttraction(inCityAttractionId, "Synthetic Eiffel View", "ACTIVE")
        seedAttraction(remoteAttractionId, "Synthetic Alpine Peak", "ACTIVE")
        seedAttraction(closedAttractionId, "Synthetic Closed Pavilion", "CLOSED")
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TV1060_TEST') ON CONFLICT DO NOTHING""".trimIndent(),
            UUID.nameUUIDFromBytes("TV1060:REL:IN_CITY".toByteArray()),
            parisCityId,
            inCityAttractionId,
        )
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'LOCATED_IN', 'TV1060_TEST') ON CONFLICT DO NOTHING""".trimIndent(),
            UUID.nameUUIDFromBytes("TV1060:REL:REMOTE_COUNTRY".toByteArray()),
            franceId,
            remoteAttractionId,
        )
    }

    private fun seedAttraction(id: UUID, name: String, lifecycle: String) {
        jdbc.update(
            """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
               VALUES (?, 'ATTRACTION', ?, ?)
               ON CONFLICT (id) DO UPDATE SET lifecycle_status = EXCLUDED.lifecycle_status""".trimIndent(),
            id,
            name,
            lifecycle,
        )
    }

    private fun grantPlacesConsent(circleName: String = "Family", historicalFixture: Boolean = true): UUID {
        val circleId = UUID.fromString(sharingCircles.createCircle(user, circleName).id)
        sharingCircles.grantConsent(user, circleId, LiveConsentKind.PLACES, null)
        if (historicalFixture) jdbc.update("UPDATE circle_consent SET granted_at = ? WHERE circle_id = ?",
            java.sql.Timestamp.from(Instant.now().minusSeconds(300)), circleId)
        return circleId
    }

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
        builder.method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun postHereNow(
        placeId: UUID,
        observedAt: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS),
        deviceZone: String = "Europe/Paris",
        clientMutationId: UUID = UUID.randomUUID(),
    ): HttpResponse<String> = call(
        "POST",
        "/api/v1/live/here-now",
        """{"placeId":"$placeId","observedAt":"$observedAt","deviceZone":"$deviceZone","clientMutationId":"$clientMutationId"}""",
    )

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun stringArray(node: JsonNode): List<String> = (0 until node.size()).map { node.get(it).asString() }

    @Test
    fun `here-now on attraction creates today visit records AT_ATTRACTION with boundary city and sets no-store`() {
        grantPlacesConsent("Family")
        val now = Instant.now()
        val expectedDay = now.atZone(ZoneId.of("Europe/Paris")).toLocalDate()

        val response = postHereNow(inCityAttractionId, observedAt = now, deviceZone = "Europe/Paris")
        assertEquals(200, response.statusCode(), response.body())
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))

        val body = json(response)
        assertFalse(body["visitReused"].asBoolean())
        assertEquals("EXACT_DAY", body["visit"]["precision"].asString())
        assertEquals(expectedDay.toString(), body["visit"]["startsOn"].asString())
        assertEquals(expectedDay.toString(), body["visit"]["endsOn"].asString())

        assertEquals("RECORDED", body["moment"]["status"].asString())
        assertEquals("AT_ATTRACTION", body["moment"]["kind"].asString())
        assertEquals(listOf("Family"), stringArray(body["moment"]["sharedWithCircles"]))

        val momentId = UUID.fromString(body["moment"]["momentId"].asString())
        val stored = jdbc.queryForMap(
            "SELECT kind, origin, place_entity_id, source_ref, payload::text AS payload FROM live_moment WHERE id = ?",
            momentId,
        )
        assertEquals("AT_ATTRACTION", stored["kind"])
        assertEquals("LIVE_HERE_NOW", stored["origin"])
        assertEquals(inCityAttractionId, stored["place_entity_id"])
        assertEquals(body["visit"]["id"].asString(), stored["source_ref"])
        val payload = objectMapper.readTree(stored["payload"] as String)
        assertEquals(parisCityId.toString(), payload["cityEntityId"].asString())

        // Remote attraction without WITHIN_CITY_BOUNDARY omits cityEntityId from payload.
        val remoteResponse = postHereNow(remoteAttractionId, observedAt = now, deviceZone = "Europe/Paris")
        assertEquals(200, remoteResponse.statusCode(), remoteResponse.body())
        val remoteMomentId = UUID.fromString(json(remoteResponse)["moment"]["momentId"].asString())
        val remotePayloadJson = jdbc.queryForObject(
            "SELECT payload::text FROM live_moment WHERE id = ?",
            String::class.java,
            remoteMomentId,
        )
        assertTrue(objectMapper.readTree(remotePayloadJson).path("cityEntityId").isMissingNode)
    }

    @Test
    fun `here-now accepts visible city and rejects invisible city country airport closed attraction and unknown place`() {
        grantPlacesConsent("Family")
        val parisDetail = json(call("GET", "/api/v1/entities/$parisCityId"))
        assertTrue(parisDetail.path("visibleCity").asBoolean(false), "Paris must report visibleCity=true")
        val farmingtonDetail = json(call("GET", "/api/v1/entities/$farmingtonCityId"))
        assertFalse(farmingtonDetail.path("visibleCity").asBoolean(false), "Farmington must report visibleCity=false")

        val visibleCityRes = postHereNow(parisCityId)
        assertEquals(200, visibleCityRes.statusCode(), visibleCityRes.body())
        assertEquals("ARRIVED_CITY", json(visibleCityRes)["moment"]["kind"].asString())
        assertEquals("RECORDED", json(visibleCityRes)["moment"]["status"].asString())

        assertEquals(409, postHereNow(farmingtonCityId).statusCode())
        assertEquals(409, postHereNow(franceId).statusCode())
        assertEquals(409, postHereNow(cdgAirportId).statusCode())
        assertEquals(409, postHereNow(closedAttractionId).statusCode())
        assertEquals(404, postHereNow(UUID.randomUUID()).statusCode())
    }

    @Test
    fun `live collectible snapshot blocks concurrent reclassification of old transits`() {
        sharingCircles.grantConsent(user, grantPlacesConsent(), LiveConsentKind.COLLECTIBLES, null)
        val included = countries.progress(user, null).categoryProgress.filter { it.included }.map { it.code }.toSet()
        // Pre-existing rows exercise the UPDATE path, independent of foreign key checks on insert.
        countries.updateIncludedCategories(user, included, null, null, transitThresholdMinutes = 360)
        val concurrent = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        TransactionTemplate(transactionManager).executeWithoutResult {
            checkNotNull(collectibles.beforeWrite(user))
            val failure = assertThrows(DataAccessException::class.java) {
                concurrent.executeWithoutResult {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'")
                    countries.updateIncludedCategories(user, included, null, null, transitThresholdMinutes = 60)
                }
            }
            assertEquals("55P03", (failure.mostSpecificCause as SQLException).sqlState)
            assertEquals(360, countries.progress(user, null).transitThresholdMinutes)
        }
    }

    @Test
    fun `live collectible universe grows when territories are enabled`() {
        sharingCircles.grantConsent(user, grantPlacesConsent(), LiveConsentKind.COLLECTIBLES, null)
        TransactionTemplate(transactionManager).executeWithoutResult { status ->
            status.setRollbackOnly()
            val members = setOf("UN_MEMBER_STATE")
            countries.updateIncludedCategories(user, members, null, null)
            val original = checkNotNull(collectibles.beforeWrite(user)).universe
            countries.updateIncludedCategories(user, members + "DEPENDENT_TERRITORY", null, null)
            val expanded = checkNotNull(collectibles.beforeWrite(user)).universe
            assertTrue(original.isNotEmpty())
            assertTrue(expanded.size > original.size)
        }
    }

    @Test
    fun `live collectible keeps permanent country key when visit is deleted and re-added`() {
        val circle = UUID.fromString(sharingCircles.createCircle(user, "Family").id)
        sharingCircles.grantConsent(user, circle, LiveConsentKind.COLLECTIBLES, null)
        val first = postHereNow(parisCityId, Instant.now())
        assertEquals(200, first.statusCode(), first.body())
        val visitId = UUID.fromString(json(first)["visit"]["id"].asString())
        val query = "SELECT source_ref FROM live_moment WHERE user_id = ? AND dedup_key = ?"
        val key = "NEW_COUNTRY:$franceId"
        assertEquals(visitId.toString(), jdbc.queryForObject(query, String::class.java, user, key))
        visits.softDelete(user, visitId)
        val second = postHereNow(parisCityId, Instant.now())
        assertEquals(200, second.statusCode(), second.body())
        assertFalse(json(second)["visitReused"].asBoolean())
        assertEquals(listOf(visitId.toString()), jdbc.queryForList(query, String::class.java, user, key))
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM live_moment WHERE user_id = ? AND dedup_key = ? AND deleted_at IS NULL",
            Int::class.java, user, key,
        ))
    }

    @Test
    fun `ordinary visits with Today or a past date store zero moments even with PLACES consent`() {
        sharingCircles.grantConsent(user, grantPlacesConsent(), LiveConsentKind.COLLECTIBLES, null)
        val today = LocalDate.now(ZoneOffset.UTC)
        val pastDate = today.minusDays(10)

        val todayVisit = call(
            "POST",
            "/api/v1/visits",
            """{"geoEntityId":"$inCityAttractionId","precision":"EXACT_DAY","startsOn":"$today","endsOn":"$today"}""",
        )
        assertEquals(201, todayVisit.statusCode(), todayVisit.body())

        val pastVisit = call(
            "POST",
            "/api/v1/visits",
            """{"geoEntityId":"$remoteAttractionId","precision":"EXACT_DAY","startsOn":"$pastDate","endsOn":"$pastDate"}""",
        )
        assertEquals(201, pastVisit.statusCode(), pastVisit.body())

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, user))

        // Calling here-now on the place that already has today's visit reuses that exact visit instead of duplicating it.
        val hereNowRes = postHereNow(inCityAttractionId, observedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS), deviceZone = "UTC")
        assertEquals(200, hereNowRes.statusCode(), hereNowRes.body())
        val hereNowBody = json(hereNowRes)
        assertTrue(hereNowBody["visitReused"].asBoolean())
        assertEquals(json(todayVisit)["id"].asString(), hereNowBody["visit"]["id"].asString())
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
                Int::class.java,
                user,
                inCityAttractionId,
            ),
        )
    }

    @Test
    fun `past-date observation and replay after 15 minutes are suppressed as SYNC_REPLAY and never live`() {
        grantPlacesConsent("Family")
        val replay16m = Instant.now().minus(Duration.ofMinutes(16)).truncatedTo(ChronoUnit.SECONDS)
        val replayRes = postHereNow(inCityAttractionId, observedAt = replay16m, deviceZone = "UTC")
        assertEquals(200, replayRes.statusCode(), replayRes.body())
        val replayBody = json(replayRes)
        assertEquals("SUPPRESSED", replayBody["moment"]["status"].asString())
        assertEquals("SYNC_REPLAY", replayBody["moment"]["suppressionReason"].asString())
        assertTrue(replayBody.path("moment").path("momentId").let { it.isMissingNode || it.isNull })

        val pastDateInstant = Instant.now().minus(Duration.ofDays(3)).truncatedTo(ChronoUnit.SECONDS)
        val pastRes = postHereNow(remoteAttractionId, observedAt = pastDateInstant, deviceZone = "UTC")
        assertEquals(200, pastRes.statusCode(), pastRes.body())
        assertEquals("SUPPRESSED", json(pastRes)["moment"]["status"].asString())
        assertEquals("SYNC_REPLAY", json(pastRes)["moment"]["suppressionReason"].asString())
        val savedDay = LocalDate.parse(json(pastRes)["visit"]["startsOn"].asString())
        assertEquals(pastDateInstant.atZone(ZoneOffset.UTC).toLocalDate(), savedDay)
        assertEquals(savedDay.toString(), json(pastRes)["visit"]["endsOn"].asString())

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count FROM live_moment_suppression WHERE user_id = ? AND kind = 'AT_ATTRACTION' AND reason = 'SYNC_REPLAY'",
                Int::class.java,
                user,
            ),
        )
    }

    @Test
    fun `same mutation replay across local midnight reuses the originally observed visit day`() {
        // Historical fixed clocks avoid fixture dependency on the current wall-clock time.
        val midnight = LocalDate.now(ZoneOffset.UTC).minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()
        val beforeMidnight = midnight.minusSeconds(30)
        val afterMidnight = midnight.plus(Duration.ofMinutes(20))
        val command = HereNowCommand(inCityAttractionId, beforeMidnight, ZoneOffset.UTC, UUID.randomUUID())
        fun captureAt(at: Instant, input: HereNowCommand): io.tripventory.shared.api.HereNowResponseDto {
            val service = HereNowService(jdbc, visits, entityCardExtras, liveMoments, sharingCircles, collectibles,
                Clock.fixed(at, ZoneOffset.UTC))
            // Direct service instance supplies a deterministic clock; its real collaborators still
            // use the actual database transaction and timeline lock.
            return checkNotNull(TransactionTemplate(transactionManager).execute { service.capture(user, input) })
        }
        val first = captureAt(beforeMidnight, command)
        val replay = captureAt(afterMidnight, command)
        val originalDay = beforeMidnight.atZone(ZoneOffset.UTC).toLocalDate().toString()
        assertFalse(first.visitReused)
        assertTrue(replay.visitReused)
        assertEquals(first.visit.id, replay.visit.id)
        assertEquals(originalDay, first.visit.startsOn)
        assertEquals(originalDay, replay.visit.startsOn)
        assertEquals("SYNC_REPLAY", replay.moment.suppressionReason)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
            Int::class.java, user, inCityAttractionId))

        // Even within the ordinary two-minute live tolerance, a future local day is
        // ambiguous. Saving before midnight and replaying afterwards must not credit both days.
        val futureCommand = command.copy(placeId = remoteAttractionId,
            observedAt = midnight.plusSeconds(30), clientMutationId = UUID.randomUUID())
        val conflict = assertThrows(ConflictException::class.java) { captureAt(beforeMidnight, futureCommand) }
        assertEquals("LIVE_CAPTURE_CLOCK_SKEW", conflict.kind)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
            Int::class.java, user, remoteAttractionId))
        val corrected = captureAt(afterMidnight, futureCommand)
        assertEquals(midnight.atZone(ZoneOffset.UTC).toLocalDate().toString(), corrected.visit.startsOn)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
            Int::class.java, user, remoteAttractionId))

        // Same-day clock skew keeps the existing private-visit behavior and live policy.
        val noon = midnight.minus(Duration.ofHours(12))
        val sameDay = captureAt(noon, futureCommand.copy(observedAt = noon.plus(Duration.ofMinutes(5)),
            clientMutationId = UUID.randomUUID()))
        assertEquals(originalDay, sameDay.visit.startsOn)
        assertEquals("CLOCK_SKEW", sameDay.moment.suppressionReason)
    }

    @Test
    fun `consent granted after observation suppresses the moment without consuming a later eligible key`() {
        val observed = Instant.now().minusSeconds(10)
        val circle = grantPlacesConsent("Later consent", historicalFixture = false)
        val response = postHereNow(inCityAttractionId, observedAt = observed, deviceZone = "UTC")
        assertEquals(200, response.statusCode(), response.body())
        val moment = json(response)["moment"]
        assertEquals("SUPPRESSED", moment["status"].asString())
        assertEquals("NO_CONSENT", moment["suppressionReason"].asString())
        assertFalse(sharingCircles.mayReachCircle(user, circle, io.tripventory.shared.livemoments.LiveMomentKind.AT_ATTRACTION, observed))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        val next = postHereNow(inCityAttractionId, observedAt = Instant.now(), deviceZone = "UTC")
        assertEquals(200, next.statusCode(), next.body())
        assertEquals("RECORDED", json(next)["moment"]["status"].asString())
        assertEquals(listOf("Later consent"), stringArray(json(next)["moment"]["sharedWithCircles"]))
    }

    @Test
    fun `undo inside 30s deletes outbox soft-deletes moment and keeps the visit`() {
        grantPlacesConsent("Family")
        val response = postHereNow(inCityAttractionId)
        assertEquals(200, response.statusCode(), response.body())
        val body = json(response)
        val visitId = UUID.fromString(body["visit"]["id"].asString())
        val momentId = UUID.fromString(body["moment"]["momentId"].asString())

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, momentId))

        val undoRes = call("DELETE", "/api/v1/live/moments/$momentId")
        assertEquals(204, undoRes.statusCode(), undoRes.body())

        // Outbox row removed (nothing will be pushed) and moment soft-deleted.
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, momentId))
        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM live_moment WHERE id = ?", Timestamp::class.java, momentId))

        // Underlying visit stays active and untouched.
        val activeVisits = jdbc.queryForObject(
            """SELECT count(*) FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                WHERE v.id = ? AND v.user_id = ? AND a.deleted_at IS NULL AND a.status = 'COMPLETED'""".trimIndent(),
            Int::class.java,
            visitId,
            user,
        )
        assertEquals(1, activeVisits)
    }

    @Test
    fun `double tap and concurrent taps store one visit and one moment`() {
        grantPlacesConsent("Family")
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                pool.submit<HttpResponse<String>> {
                    barrier.await(5, TimeUnit.SECONDS)
                    postHereNow(inCityAttractionId, observedAt = now, deviceZone = "Europe/Paris")
                }
            }
            val responses = futures.map { it.get(15, TimeUnit.SECONDS) }
            responses.forEach { assertEquals(200, it.statusCode(), it.body()) }
            val statuses = responses.map { json(it)["moment"]["status"].asString() }.sorted()
            assertEquals(listOf("RECORDED", "SUPPRESSED"), statuses)
        } finally {
            pool.shutdownNow()
        }

        // A third sequential tap reuses the visit and produces DUPLICATE suppression.
        val third = postHereNow(inCityAttractionId, observedAt = now, deviceZone = "Europe/Paris")
        assertEquals(200, third.statusCode(), third.body())
        assertTrue(json(third)["visitReused"].asBoolean())
        assertEquals("DUPLICATE", json(third)["moment"]["suppressionReason"].asString())

        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
                Int::class.java,
                user,
                inCityAttractionId,
            ),
        )
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox", Int::class.java))
    }

    @Test
    fun `here-now creates today visit even when place already has a past-date visit`() {
        grantPlacesConsent("Family")
        val pastDate = LocalDate.now(ZoneOffset.UTC).minusYears(1)
        val pastVisit = call(
            "POST",
            "/api/v1/visits",
            """{"geoEntityId":"$inCityAttractionId","precision":"EXACT_DAY","startsOn":"$pastDate","endsOn":"$pastDate"}""",
        )
        assertEquals(201, pastVisit.statusCode(), pastVisit.body())

        val liveRes = postHereNow(inCityAttractionId, deviceZone = "UTC")
        assertEquals(200, liveRes.statusCode(), liveRes.body())
        val liveBody = json(liveRes)
        assertFalse(liveBody["visitReused"].asBoolean())
        assertEquals("RECORDED", liveBody["moment"]["status"].asString())
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?",
                Int::class.java,
                user,
                inCityAttractionId,
            ),
        )
    }

    @Test
    fun `requests carrying coordinates forged origins adversarial unicode or malformed zones are rejected with 400`() {
        grantPlacesConsent("Family")
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val mut = UUID.randomUUID()
        val overlongZone = "Europe/" + "a".repeat(70)
        val forbiddenPayloads = listOf(
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","latitude":48.8584,"longitude":2.2945}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","lat":48.8584,"lng":2.2945}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","Latitude":48.8584,"Longitude":2.2945}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","coordinates":[2.2945,48.8584]}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","origin":"LIVE_HERE_NOW"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","ORIGIN":"LIVE_HERE_NOW"}""",
            // JSON Unicode-escaped "origin" and "lat" keys must still be caught by the strict allowlist.
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","\u006f\u0072\u0069\u0067\u0069\u006e":"LIVE_HERE_NOW"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","\u006c\u0061\u0074":48.8584}""",
            // Case-variant and zero-width-space-injected keys.
            """{"PlaceId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            """{"placeId\u200B":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            // Control characters (NUL / CRLF) and BiDi/zero-width format characters in values must be rejected before trim.
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"\u0000UTC\r\n","clientMutationId":"$mut"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"Europe/Paris\u202E","clientMutationId":"$mut"}""",
            """{"placeId":"$inCityAttractionId\u200B","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"$overlongZone","clientMutationId":"$mut"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut","confidence":"HIGH"}""",
            """{"placeId":"$inCityAttractionId","observedAt":"$now","deviceZone":"Mars/Olympus","clientMutationId":"$mut"}""",
            """{"placeId":"not-a-uuid","observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            """{"placeId":null,"observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            """{"placeId":{"lat":48.8584},"observedAt":"$now","deviceZone":"UTC","clientMutationId":"$mut"}""",
            """[]""",
        )
        forbiddenPayloads.forEach { payload ->
            val res = call("POST", "/api/v1/live/here-now", payload)
            assertEquals(400, res.statusCode(), "Expected 400 for payload: $payload, got ${res.body()}")
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `future local date observation is rejected before recording any private or shared fact`() {
        grantPlacesConsent("Family")
        val futureSkewed = Instant.now().plus(Duration.ofDays(5))
        val res = postHereNow(inCityAttractionId, observedAt = futureSkewed, deviceZone = "UTC")
        assertEquals(409, res.statusCode(), res.body())
        assertEquals("LIVE_CAPTURE_CLOCK_SKEW", json(res)["conflict"].asString())
        assertEquals("Check your device's date and time, then try again.", json(res)["reason"].asString())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_suppression WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `without PLACES consent here-now saves visit and suppresses moment as NO_CONSENT`() {
        val response = postHereNow(inCityAttractionId)
        assertEquals(200, response.statusCode(), response.body())
        val body = json(response)
        assertEquals("SUPPRESSED", body["moment"]["status"].asString())
        assertEquals("NO_CONSENT", body["moment"]["suppressionReason"].asString())
        assertTrue(body.path("moment").path("momentId").let { it.isMissingNode || it.isNull })
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ?", Int::class.java, user))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_here_now_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

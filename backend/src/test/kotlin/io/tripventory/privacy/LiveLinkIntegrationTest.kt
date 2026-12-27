package io.tripventory.privacy

import io.tripventory.backend.LocalE2eSupportController
import io.tripventory.backend.LocalStoryStubState
import io.tripventory.backend.TripventoryApplication
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.privacy.domain.SnapshotTokenCodec
import io.tripventory.security.ProductionOidcSecurityIntegrationTest
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(ProductionOidcSecurityIntegrationTest.FakeIssuerConfiguration::class)
class LiveLinkIntegrationTest {
    @LocalServerPort private var port = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var mapper: ObjectMapper
    private val http = HttpClient.newHttpClient()
    private lateinit var circle: UUID
    private lateinit var owner: UUID
    private lateinit var token: String
    private lateinit var link: String
    private val start = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600)

    @BeforeEach
    fun setup() {
        jdbc.update("DELETE FROM abuse_rate_limit_bucket")
        val created = send("/sharing/circles", "POST", OWNER, """{"name":"Example circle"}""")
        assertEquals(201, created.statusCode())
        circle = UUID.fromString(json(created).path("id").asString())
        owner = checkNotNull(jdbc.queryForObject("SELECT user_id FROM sharing_circle WHERE id=?", UUID::class.java, circle))
        jdbc.update("DELETE FROM live_moment WHERE user_id=?", owner)
        jdbc.update("UPDATE app_user SET first_name='Alex', first_name_source='USER' WHERE id=?", owner)
        val issued = issue(Instant.now().plus(30, ChronoUnit.DAYS))
        assertEquals(201, issued.statusCode())
        token = json(issued).path("token").asString()
        link = json(issued).path("id").asString()
    }

    @Test
    fun ownerOnlyAndUniformFailure() {
        assertTrue(SnapshotTokenCodec.isSyntacticallyValid(token))
        val row = jdbc.queryForMap("SELECT token_hash,token_prefix FROM live_link WHERE id=?", UUID.fromString(link))
        assertEquals(SnapshotTokenCodec.sha256Hex(token), row["token_hash"])
        assertEquals(SnapshotTokenCodec.prefixOf(token), row["token_prefix"])
        assertEquals(400, issue(Instant.now().plus(31, ChronoUnit.DAYS)).statusCode())
        assertEquals(400, issue(start).statusCode())
        assertEquals(400, send("/sharing/circles/$circle/links", "POST", OWNER, "{}").statusCode())
        assertEquals(401, send("/sharing/circles/$circle/links", "POST").statusCode())
        assertEquals(404, issue(Instant.now().plusSeconds(600), OTHER).statusCode())
        assertEquals(404, send("/sharing/links/$link", "DELETE", OTHER).statusCode())
        assertEquals(200, get().statusCode())
        val unknown = send(PATH, secret = SnapshotTokenCodec.generateToken())
        assertEquals(404, unknown.statusCode())
        assertEquals("", unknown.body())
        assertEquals(404, send(PATH).statusCode())
        val expired = json(issue(Instant.now().plusSeconds(600)))
        jdbc.update(
            "UPDATE live_link SET created_at=now()-interval '2 days', expires_at=now()-interval '1 day' WHERE id=?",
            UUID.fromString(expired.path("id").asString()),
        )
        val stale = send(PATH, secret = expired.path("token").asString())
        repeat(2) { assertEquals(204, send("/sharing/links/$link", "DELETE", OWNER).statusCode()) }
        for (result in listOf(get(), stale)) {
            assertEquals(404, result.statusCode())
            assertEquals(unknown.body(), result.body())
            assertHeaders(result)
        }
    }

    @Test
    fun revokeAllDeletionAndErasure() {
        assertEquals(204, send("/sharing/revoke-all", "POST", OWNER).statusCode())
        grant("PLACES")
        assertEquals(404, get().statusCode())
        val fresh = json(issue(Instant.now().plusSeconds(600))).path("token").asString()
        assertEquals(200, send(PATH, secret = fresh).statusCode())
        assertEquals(204, send("/sharing/circles/$circle", "DELETE", OWNER).statusCode())
        assertEquals(404, send(PATH, secret = fresh).statusCode())
        jdbc.update("DELETE FROM sharing_circle WHERE id=?", circle)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_link WHERE circle_id=?", Int::class.java, circle))
    }

    @Test
    fun methodCorsBearerAndLogs(output: CapturedOutput) {
        val preflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1$PATH"))
            .header("Origin", "https://app.tripventory.example")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", HEADER)
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build()
        val cors = http.send(preflight, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, cors.statusCode())
        assertTrue(cors.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains(HEADER, true))
        assertEquals(401, send(PATH, "POST").statusCode())
        assertEquals(401, send(PATH, bearer = token, secret = token).statusCode())
        grant("PLACES")
        record("ARRIVED_CITY", place("CITY"), 5, 65)
        val response = get()
        assertTrue(response.body().contains("Example Town"))
        assertFalse(output.all.contains("Example Town"))
        assertEquals(200, response.statusCode())
        assertHeaders(response)
        assertFalse(response.uri().toString().contains(token))
        assertFalse(response.body().contains(token))
        assertTrue(output.all.contains("GET /api/v1/public/live 200"))
        assertFalse(output.all.contains(SnapshotTokenCodec.prefixOf(token)))
    }

    @Test
    fun grantWindowUndoLateArrivalAndCursorSurviveDeletion() {
        val place = place("CITY")
        val first = record("ARRIVED_CITY", place, 300, 360)
        assertEquals(0, page().path("moments").size())
        grant("PLACES")
        record("ARRIVED_CITY", place, -1, 150)
        record("ARRIVED_CITY", place, 600, 3645)
        val before = page()
        assertEquals(1, before.path("moments").size())
        assertEquals(first.toString(), before.path("moments").path(0).path("id").asString())
        val cursor = before.path("cursor").asString()
        val late = record("ARRIVED_CITY", place, 0, 765)
        assertEquals(late.toString(), page("?since=$cursor").path("moments").path(0).path("id").asString())
        jdbc.update("UPDATE live_moment SET deleted_at=now() WHERE id=?", first)
        assertEquals(1, page().path("moments").size())
        val after = page("?since=$cursor")
        assertEquals(1, after.path("moments").size())
        assertEquals(late.toString(), after.path("moments").path(0).path("id").asString())
        jdbc.update("UPDATE circle_consent SET revoked_at=now() WHERE circle_id=?", circle)
        grant("PLACES", 1)
        assertEquals(0, page().path("moments").size())
        assertEquals(404, get("?since=invalid").statusCode())
        jdbc.update("UPDATE circle_consent SET expires_at=now()-interval '1 minute' WHERE circle_id=?", circle)
        record("ARRIVED_CITY", place, 100, 160)
        assertEquals(0, page().path("moments").size())
    }

    @Test
    fun twoConsentsGeometryAndClosedProjection() {
        grant("COLLECTIBLES")
        val country = place("TERRITORIAL_UNIT")
        record("NEW_COUNTRY", country, 1, 60, """{"ordinal":44,"denominator":193,"latitude":99,"address":"PRIVATE"}""")
        for (consent in listOf(false, true)) {
            if (consent) grant("NOTIFICATION_DETAIL")
            for (detail in listOf(false, true)) {
                val result = page("?detail=$detail")
                val generic = result.path("generic").asString()
                assertEquals("New live moment", generic)
                val text = result.path("notification").asString()
                if (consent && detail) assertTrue(text.startsWith("Alex · Country #44 of 193: ")) else assertEquals(generic, text)
            }
        }
        assertTrue(json(send("$PATH?detail=true", secret = token, language = "pl-PL"))
            .path("notification").asString().contains("Kraj nr 44"))
        grant("PLACES")
        grant("FLIGHTS")
        val cursor = page().path("cursor").asString()
        record("COLLECTION_MILESTONE", null, 2, 61, """{"count":10}""")
        assertEquals("Alex · Milestone: Countries — 10", page("?detail=true&since=$cursor").path("notification").asString())
        record("AT_ATTRACTION", place("ATTRACTION"), 3, 62)
        record("ARRIVED_CITY", place("CITY"), 4, 63)
        val airport = place("AIRPORT")
        record("LANDED", airport, 5, 64, """{"departureAirportEntityId":"$airport"}""")
        val result = page("?detail=true")
        assertEquals("Alex · 5 new moments", result.path("notification").asString())
        assertFalse(result.toString().contains("PRIVATE"))
        val moments = result.path("moments")
        val allowed = setOf("id", "kind", "templateKey", "placeEntityId", "placeName", "localTime",
            "point", "departurePoint", "ordinal", "denominator", "count", "artKey")
        for (index in 0..4) {
            val m = moments.path(index)
            assertTrue(allowed.containsAll(m.properties().map { it.key }.toSet()))
            assertEquals(index <= 2, m.path("point").isObject)
            assertEquals(index == 0, m.path("departurePoint").isObject)
            if (index <= 2) assertEquals(setOf("latitude", "longitude"), m.path("point").properties().map { it.key }.toSet())
        }
    }

    @Test
    fun malformedHeadersUseIpLimitWithoutCreatingLinkBuckets() {
        for (invalid in listOf("", "not-a-live-token", "tvs_invalid")) {
            val response = send(PATH, secret = invalid)
            assertEquals(404, response.statusCode())
            assertHeaders(response)
        }
        val duplicate = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1$PATH"))
            .header(HEADER, token).header(HEADER, token).GET().build()
        val rejected = http.send(duplicate, HttpResponse.BodyHandlers.ofString())
        assertEquals(404, rejected.statusCode())
        assertHeaders(rejected)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM abuse_rate_limit_bucket WHERE scope='live_link'", Int::class.java))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM abuse_rate_limit_bucket WHERE scope='live_ip'", Int::class.java))
        assertEquals(200, get().statusCode())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM abuse_rate_limit_bucket WHERE scope='live_link'", Int::class.java))
    }

    @Test
    fun unresolvedSetMilestoneIsNeverRelabeledAsCountriesAndBadIdsDoNotBreakFeed() {
        grant("COLLECTIBLES")
        grant("NOTIFICATION_DETAIL")
        val missing = record("COLLECTION_MILESTONE", null, 2, 60,
            """{"collectionId":"${UUID.randomUUID()}","count":10}""")
        val first = page("?detail=true")
        assertEquals(missing.toString(), first.path("moments").path(0).path("id").asString())
        assertFalse(first.path("moments").path(0).path("placeName").isString)
        assertEquals(first.path("generic").asString(), first.path("notification").asString())
        val bad = record("COLLECTION_MILESTONE", null, 3, 70, """{"collectionId":"not-a-uuid","count":11}""")
        val second = page("?detail=true&since=${first.path("cursor").asString()}")
        assertEquals(1, second.path("moments").size())
        assertEquals(bad.toString(), second.path("moments").path(0).path("id").asString())
        assertFalse(second.path("moments").path(0).path("placeName").isString)
        assertEquals(second.path("generic").asString(), second.path("notification").asString())
        val countries = record("COLLECTION_MILESTONE", null, 4, 80, """{"count":12}""")
        val third = page("?detail=true&since=${second.path("cursor").asString()}")
        assertEquals(countries.toString(), third.path("moments").path(0).path("id").asString())
        assertEquals("Alex · Milestone: Countries — 12", third.path("notification").asString())
    }

    @Test
    fun tiedVisibilityAndIncrementalBacklog() {
        grant("PLACES")
        val empty = page().path("cursor").asString()
        val city = place("CITY")
        val ids = List(52) { record("ARRIVED_CITY", city, 1, 60).toString() }.sortedDescending()
        fun idsOf(result: JsonNode): List<String> {
            val moments = result.path("moments")
            assertTrue(moments.isArray, "Expected an array of public moments")
            // Jackson 3 JsonNode.map maps the node itself, not array elements.
            return moments.values().map { it.path("id").asString() }
        }
        assertEquals(ids.take(50), idsOf(page()))
        val batch = page("?since=$empty")
        assertEquals(ids.drop(2), idsOf(batch))
        assertEquals(ids.take(2), idsOf(page("?since=${batch.path("cursor").asString()}")))
    }

    @Test
    fun resetCascadesThroughCirclesInSuccessiveScenarios() {
        val reset = LocalE2eSupportController(jdbc, object : CurrentUserProvider {
            override fun requireUserId(): UUID = owner
        }, LocalStoryStubState())
        repeat(2) { scenario ->
            if (scenario > 0) {
                val created = send("/sharing/circles", "POST", OWNER, """{"name":"Second example"}""")
                circle = UUID.fromString(json(created).path("id").asString())
                token = json(issue(Instant.now().plusSeconds(600))).path("token").asString()
            }
            assertEquals(200, get().statusCode())
            reset.resetCurrentUserTravelData()
            assertEquals(404, get().statusCode())
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_link WHERE circle_id=?", Int::class.java, circle))
        }
    }

    @Test
    fun bothRateLimitsApply() {
        for (scope in listOf("live_ip", "live_link")) {
            jdbc.update("DELETE FROM abuse_rate_limit_bucket")
            repeat(12) { assertEquals(200, get().statusCode()) }
            assertEquals(1, jdbc.update("DELETE FROM abuse_rate_limit_bucket WHERE scope<>?", scope))
            val denied = get()
            assertEquals(429, denied.statusCode())
            assertTrue(denied.headers().firstValue("Retry-After").isPresent)
            assertFalse(denied.body().contains(SnapshotTokenCodec.prefixOf(token)))
        }
    }

    private fun assertHeaders(response: HttpResponse<String>) {
        fun header(key: String) = response.headers().firstValue(key).orElse("")
        assertEquals("no-store", header("Cache-Control"))
        assertEquals("noindex", header("X-Robots-Tag"))
        assertEquals("no-referrer", header("Referrer-Policy"))
        assertEquals("default-src 'self'", header("Content-Security-Policy"))
    }

    private fun grant(kind: String, offset: Long = 0) {
        jdbc.update(
            """INSERT INTO circle_consent(id,circle_id,consent_kind,granted_at,expires_at)
               VALUES (?,?,?,?,now()+interval '1 day')""",
            UUID.randomUUID(), circle, kind, Timestamp.from(start.plusSeconds(offset)),
        )
    }

    private fun place(type: String): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id,entity_type,canonical_name,lifecycle_status) VALUES (?,?,'Example Town','ACTIVE')", id, type)
        jdbc.update(
            """INSERT INTO geo_entity_geometry(id,geo_entity_id,geom,source_code)
               VALUES (?,?,ST_SetSRID(ST_Point(12.5,35.5),4326),'TEST')""", UUID.randomUUID(), id,
        )
        if (type == "AIRPORT") jdbc.update("INSERT INTO airport_detail(geo_entity_id,timezone_id) VALUES (?,'UTC')", id)
        return id
    }

    private fun record(kind: String, place: UUID?, occurred: Long, visible: Long, payload: String = "{}"): UUID {
        val id = UUID.randomUUID()
        val time = Timestamp.from(start.plusSeconds(occurred))
        jdbc.update(
            """INSERT INTO live_moment(id,user_id,kind,origin,place_entity_id,source_ref,occurred_at,observed_at,
               processed_at,visible_at,local_date,zone_id,dedup_key,payload)
               VALUES (?,?,?,'LIVE_HERE_NOW',?,'TEST',?,?,?,?,current_date,'UTC',?,?::jsonb)""",
            id, owner, kind, place, time, time, Timestamp.from(start.plusSeconds(visible - 45)),
            Timestamp.from(start.plusSeconds(visible)), id.toString(), payload,
        )
        return id
    }

    private fun issue(expiry: Instant, bearer: String = OWNER) =
        send("/sharing/circles/$circle/links", "POST", bearer, """{"expiresAt":"$expiry"}""")

    private fun get(query: String = "") = send(PATH + query, secret = token)
    private fun page(query: String = ""): JsonNode {
        val response = get(query)
        assertEquals(200, response.statusCode(), "Live page must return HTTP 200")
        return json(response)
    }
    private fun json(response: HttpResponse<String>): JsonNode = mapper.readTree(response.body())

    private fun send(
        path: String, method: String = "GET", bearer: String? = null, body: String = "",
        secret: String? = null, language: String = "en",
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1$path"))
            .header("Content-Type", "application/json").header("Accept-Language", language)
            .method(method, HttpRequest.BodyPublishers.ofString(body))
        bearer?.let { request.header("Authorization", "Bearer $it") }
        secret?.let { request.header(HEADER, it) }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    companion object {
        private const val OWNER = "user-a-token"
        private const val OTHER = "user-b-token"
        private const val PATH = "/public/live"
        private const val HEADER = "Tripventory-Live-Link"

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            ProductionOidcSecurityIntegrationTest.properties(registry)
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_live_link_test") }
            registry.add("tripventory.abuse-limits.public-snapshots.capacity") { "12" }
            registry.add("tripventory.abuse-limits.public-snapshots.refill-per-minute") { "1" }
        }
    }
}

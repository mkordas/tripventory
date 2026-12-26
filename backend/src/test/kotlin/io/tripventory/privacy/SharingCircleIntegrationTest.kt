package io.tripventory.privacy

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.UserTimelineLock
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveMomentKind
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
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** TV-1051: circle and consent endpoints against the real schema. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class SharingCircleIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var archive: PersonalArchiveService
    @Autowired private lateinit var links: io.tripventory.privacy.application.LiveLinkService
    @Autowired private lateinit var service: SharingCircleService
    @Autowired private lateinit var mapper: ObjectMapper
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var lock: UserTimelineLock
    private val http: HttpClient = HttpClient.newHttpClient()
    private val user: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @Test
    fun localLiveLinkPreflight() {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/public/live"))
            .header("Origin", "http://localhost:8080")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", "Tripventory-Live-Link")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertTrue(response.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("Tripventory-Live-Link", true))
    }

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", user)
        jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", user)
    }

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/sharing$path"))
            .header("Content-Type", "application/json")
            .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun circles(): SharingCirclesResponseDto {
        val response = call("GET", "/circles")
        assertEquals(200, response.statusCode())
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""))
        return mapper.readValue(response.body(), SharingCirclesResponseDto::class.java)
    }

    private fun create(name: String): SharingCircleDto {
        val response = call("POST", "/circles", """{"name":"$name"}""")
        assertEquals(201, response.statusCode(), response.body())
        return mapper.readValue(response.body(), SharingCircleDto::class.java)
    }

    @Test
    fun `consent lifecycle over HTTP`() {
        assertTrue(circles().circles.isEmpty())
        val family = create("Family")
        val friends = create("Friends")
        assertTrue(circles().circles.all { it.consents.isEmpty() })
        val familyId = UUID.fromString(family.id)

        LiveConsentKind.entries.forEach { kind ->
            val granted = call("PUT", "/circles/${family.id}/consents/$kind")
            assertEquals(200, granted.statusCode(), granted.body())
            val consent = mapper.readValue(granted.body(), CircleConsentDto::class.java)
            assertEquals(Duration.ofDays(14), Duration.between(Instant.parse(consent.grantedAt), Instant.parse(consent.expiresAt)))
        }
        val expiry = Instant.now().plus(Duration.ofDays(3)).toString()
        assertEquals(200, call("PUT", "/circles/${friends.id}/consents/PLACES", """{"expiresAt":"$expiry"}""").statusCode())
        val repeated = call("PUT", "/circles/${friends.id}/consents/PLACES")
        assertEquals(200, repeated.statusCode())
        assertEquals(
            Instant.parse(expiry).truncatedTo(ChronoUnit.MILLIS),
            Instant.parse(mapper.readValue(repeated.body(), CircleConsentDto::class.java).expiresAt),
            "a repeated request keeps the chosen expiry",
        )
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM circle_consent WHERE circle_id = ?", Int::class.java, UUID.fromString(friends.id)))
        assertEquals(LiveConsentKind.entries, circles().circles.single { it.id == family.id }.consents.map { it.kind })

        val moment = Instant.now()
        assertTrue(service.mayReachCircle(user, familyId, LiveMomentKind.AT_ATTRACTION, moment))
        assertEquals(204, call("DELETE", "/circles/${family.id}/consents/PLACES").statusCode())
        assertFalse(service.mayReachCircle(user, familyId, LiveMomentKind.AT_ATTRACTION, moment))
        assertTrue(service.mayReachCircle(user, familyId, LiveMomentKind.LANDED, moment))

        assertEquals(204, call("DELETE", "/circles/${friends.id}").statusCode())
        assertEquals(404, call("DELETE", "/circles/${friends.id}").statusCode())
        assertEquals(listOf(family.id), circles().circles.map { it.id })
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sharing_circle WHERE user_id = ? AND deleted_at IS NOT NULL", Int::class.java, user))

        assertEquals(204, call("POST", "/revoke-all").statusCode())
        assertTrue(circles().circles.single().consents.isEmpty())
        assertTrue(service.consentedKinds(user).isEmpty())
        assertEquals(200, call("PUT", "/circles/${family.id}/consents/PLACES").statusCode(), "a new grant after a revoke")
    }

    @Test
    fun `active expiry HTTP update waits for a concurrent revoke and cannot revive it`() {
        val circle = create("Family")
        val id = UUID.fromString(circle.id)
        assertEquals(200, call("PUT", "/circles/${circle.id}/consents/PLACES").statusCode())
        assertEquals(200, call("PUT", "/circles/${circle.id}/consents/FLIGHTS").statusCode())
        val initial = circles().circles.single().consents
        val expiry = Instant.now().plus(Duration.ofDays(7)).toString()
        fun body(expected: List<CircleConsentDto>) =
            mapper.writeValueAsString(io.tripventory.shared.api.UpdateCircleConsentExpiryRequestDto(expiry, expected))
        assertEquals(204, call("PUT", "/circles/${circle.id}/consent-expiry", body(initial)).statusCode())
        val current = circles().circles.single().consents
        assertEquals(initial.map { it.id }, current.map { it.id })
        assertEquals(409, call("PUT", "/circles/${circle.id}/consent-expiry", body(initial)).statusCode())
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val revoking = pool.submit {
                transactions.executeWithoutResult {
                    lock.lock(user)
                    service.revokeConsent(user, id, LiveConsentKind.PLACES)
                    held.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
            }
            assertTrue(held.await(30, TimeUnit.SECONDS))
            val started = CountDownLatch(1)
            val updating = pool.submit<HttpResponse<String>> {
                started.countDown()
                call("PUT", "/circles/${circle.id}/consent-expiry", body(current))
            }
            assertTrue(started.await(30, TimeUnit.SECONDS))
            Thread.sleep(100)
            assertFalse(updating.isDone, "expiry update must share the revocation lock")
            release.countDown()
            revoking.get(30, TimeUnit.SECONDS)
            assertEquals(409, updating.get(30, TimeUnit.SECONDS).statusCode())
            assertEquals(current.filter { it.kind == LiveConsentKind.FLIGHTS }, circles().circles.single().consents)
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM circle_consent WHERE circle_id = ?", Int::class.java, id))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `an expired consent is off and can be granted again`() {
        val circle = create("Family")
        val id = UUID.fromString(circle.id)
        jdbc.update(
            """INSERT INTO circle_consent(id, circle_id, consent_kind, granted_at, expires_at)
               VALUES (?, ?, 'PLACES', now() - interval '2 days', now() - interval '1 day')""",
            UUID.randomUUID(), id,
        )
        assertTrue(circles().circles.single().consents.isEmpty())
        assertFalse(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, Instant.now().minus(Duration.ofHours(36))))
        assertEquals(200, call("PUT", "/circles/${circle.id}/consents/PLACES").statusCode())
        assertFalse(service.mayReachCircle(user, id, LiveMomentKind.AT_ATTRACTION, Instant.now().minus(Duration.ofHours(36))))
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update(
                """INSERT INTO circle_consent(id, circle_id, consent_kind, granted_at, expires_at)
                   VALUES (?, ?, 'PLACES', now(), now() + interval '1 day')""",
                UUID.randomUUID(), id,
            )
        }
    }

    @Test
    fun `invalid input is a 400`() {
        val circle = create("Family")
        val tooLate = Instant.now().plus(Duration.ofDays(31)).toString()
        listOf("""{"name":"  "}""", """{"name":null}""", "{}", "{").forEach {
            assertEquals(400, call("POST", "/circles", it).statusCode(), it)
        }
        assertEquals(400, call("PUT", "/circles/${circle.id}/consents/PLACES", """{"expiresAt":"$tooLate"}""").statusCode())
        assertEquals(400, call("PUT", "/circles/${circle.id}/consents/PLACES", """{"expiresAt":"2020-01-01T00:00:00Z"}""").statusCode())
        assertEquals(400, call("PUT", "/circles/${circle.id}/consents/EVERYTHING").statusCode())
        assertEquals(400, call("DELETE", "/circles/not-a-uuid").statusCode())
        assertTrue(circles().circles.single().consents.isEmpty())
        val bodiless = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/sharing/circles/${circle.id}/consents/PLACES"))
                .PUT(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, bodiless.statusCode(), "a grant needs neither body nor content type")
    }

    @Test
    fun `parallel grants keep one open consent, and grants and revokes wait for the user lock`() {
        val id = UUID.fromString(create("Family").id)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val grants = (1..16).map { pool.submit { service.grantConsent(user, id, LiveConsentKind.PLACES, null) } }
            grants.forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM circle_consent WHERE circle_id = ?", Int::class.java, id))

            // While another transaction holds the user's lock, neither a grant nor a revoke may pass it.
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            val holder = pool.submit {
                transactions.executeWithoutResult {
                    lock.lock(user)
                    held.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
            }
            assertTrue(held.await(30, TimeUnit.SECONDS))
            val waiting = listOf(
                pool.submit { service.grantConsent(user, id, LiveConsentKind.FLIGHTS, null) },
                pool.submit { service.revokeAll(user) },
            )
            Thread.sleep(300)
            assertTrue(waiting.none { it.isDone }, "both wait for the lock")
            release.countDown()
            (waiting + holder).forEach { it.get(30, TimeUnit.SECONDS) }
            // The order of the two is open: FLIGHTS may be a new consent after the revoke, PLACES cannot survive it.
            assertFalse(LiveConsentKind.PLACES in service.consentedKinds(user))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `another account's circle is a 404 and erasure removes everything of one account`() {
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        val foreign = UUID.fromString(service.createCircle(other, "Theirs").id)
        service.grantConsent(other, foreign, LiveConsentKind.PLACES, null)
        val deleted = UUID.fromString(service.createCircle(other, "Old").id)
        service.grantConsent(other, deleted, LiveConsentKind.FLIGHTS, null)
        service.deleteCircle(other, deleted)
        val mine = create("Family")
        assertEquals(200, call("PUT", "/circles/${mine.id}/consents/PLACES").statusCode())

        assertEquals(404, call("PUT", "/circles/$foreign/consents/FLIGHTS").statusCode())
        assertEquals(404, call("DELETE", "/circles/$foreign/consents/PLACES").statusCode())
        assertEquals(404, call("DELETE", "/circles/$foreign").statusCode())
        val gone = create("Gone").id.also { assertEquals(204, call("DELETE", "/circles/$it").statusCode()) }
        listOf(gone, UUID.randomUUID().toString()).forEach {
            assertEquals(404, call("PUT", "/circles/$it/consents/PLACES").statusCode())
            assertEquals(404, call("DELETE", "/circles/$it/consents/PLACES").statusCode())
            assertEquals(404, call("DELETE", "/circles/$it").statusCode())
        }
        assertEquals(204, call("POST", "/revoke-all").statusCode())
        assertEquals(setOf(LiveConsentKind.PLACES), service.consentedKinds(other), "still theirs")
        assertFalse(circles().circles.any { it.id == foreign.toString() })

        val link = links.issue(other, foreign, java.time.Instant.now().plusSeconds(600).toString())
        val counts = archive.eraseAccount(other).deletedCounts
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_link WHERE id=?", Int::class.java, UUID.fromString(link.id)))
        assertEquals(2, counts["sharing_circle"])
        assertEquals(2, counts["circle_consent"])
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM sharing_circle WHERE user_id = ?", Int::class.java, other))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM circle_consent WHERE circle_id IN (?, ?)", Int::class.java, foreign, deleted))
        assertEquals(1, circles().circles.size, "the other account keeps its circle")
    }

    @Test
    fun `active links are listed without secrets and leave the list on revoke`() {
        val family = create("Family")
        val soon = java.time.Instant.now().plusSeconds(600).toString()
        val first = links.issue(user, UUID.fromString(family.id), soon)
        val second = links.issue(user, UUID.fromString(family.id), soon)
        val listed = circles().circles.single().links
        assertEquals(setOf(first.id, second.id), listed.map { it.id }.toSet())
        val raw = call("GET", "/circles").body()
        assertFalse(raw.contains(first.token) || raw.contains(second.token), "the secret is never listed again")

        links.revoke(user, UUID.fromString(first.id))
        assertEquals(listOf(second.id), circles().circles.single().links.map { it.id })
        assertEquals(204, call("POST", "/revoke-all").statusCode())
        assertTrue(circles().circles.single().links.isEmpty())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_sharing_circle_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

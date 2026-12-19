package io.tripventory.privacy

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.api.UpdatePrivacyScopeRequestDto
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
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** TV-271: ONLY_ME granular visibility engine and revocable redacted snapshot share links. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class PrivacyVisibilityIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var archiveService: PersonalArchiveService
    @Autowired private lateinit var objectMapper: ObjectMapper
    private val http: HttpClient = HttpClient.newHttpClient()

    private val localUserId: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun resetPrivacyState() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("DELETE FROM redacted_share_snapshot WHERE user_id = ?", localUserId)
        jdbc.update("DELETE FROM user_privacy_scope WHERE user_id = ?", localUserId)
    }

    @Test
    fun `enforces fail-closed ONLY_ME defaults and serves revocable redacted snapshots`() {
        // 1. Default settings: all scopes are ONLY_ME and no active links exist.
        val initialResponse = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, initialResponse.statusCode())
        val initial = objectMapper.readValue(initialResponse.body(), PrivacySettingsResponseDto::class.java)
        assertEquals(PrivacyVisibilityDto.ONLY_ME, initial.defaultVisibility)
        assertTrue(initial.scopes.all { it.visibility == PrivacyVisibilityDto.ONLY_ME })
        assertTrue(initial.activeSnapshots.isEmpty())

        // 2. Attempting to widen raw data scopes fails with 400.
        val lockedAttempt = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/scopes/FLIGHTS_AND_ROUTES"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(UpdatePrivacyScopeRequestDto(PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(400, lockedAttempt.statusCode())

        // 3. Creating a snapshot for a locked raw scope still fails with 400.
        val blockedRawSnapshot = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/snapshots"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.FLIGHTS_AND_ROUTES))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(400, blockedRawSnapshot.statusCode())

        // 4. Pressing Share on WRAPPED_SUMMARY from ONLY_ME automatically enables SHARE_LINK_SNAPSHOT and creates the link.
        val createWrapped = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/snapshots"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(201, createWrapped.statusCode())
        val createdWrapped = objectMapper.readValue(createWrapped.body(), CreatedRedactedSnapshotDto::class.java)
        assertTrue(createdWrapped.sharePath.startsWith("/api/v1/public/snapshots/tvs_snap_"))

        val afterAutoEnableResponse = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, afterAutoEnableResponse.statusCode())
        val afterAutoEnable = objectMapper.readValue(afterAutoEnableResponse.body(), PrivacySettingsResponseDto::class.java)
        assertEquals(
            PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT,
            afterAutoEnable.scopes.first { it.scope == PrivacyScopeDto.WRAPPED_SUMMARY }.visibility
        )
        assertEquals(
            PrivacyVisibilityDto.ONLY_ME,
            afterAutoEnable.scopes.first { it.scope == PrivacyScopeDto.TROPHY_CABINET }.visibility
        )

        val publicWrapped = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port${createdWrapped.sharePath}")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, publicWrapped.statusCode())
        assertEquals("no-store", publicWrapped.headers().firstValue("Cache-Control").orElse(""))
        assertEquals("noindex, nofollow", publicWrapped.headers().firstValue("X-Robots-Tag").orElse(""))

        val rawBody = publicWrapped.body()
        assertFalse(rawBody.contains("flightNumber"))
        assertFalse(rawBody.contains("bookingCode"))
        assertFalse(rawBody.contains("latitude"))
        assertFalse(rawBody.contains("trackPoints"))
        assertFalse(rawBody.contains(localUserId.toString()))
        val parsedPublic = objectMapper.readValue(rawBody, PublicRedactedSnapshotDto::class.java)
        assertEquals(PrivacyScopeDto.WRAPPED_SUMMARY, parsedPublic.scope)
        assertNotNull(parsedPublic.wrappedSummary)

        // 6. Issue a Trophy snapshot and revoke it explicitly -> 404.
        val createTrophy = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/snapshots"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.TROPHY_CABINET))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(201, createTrophy.statusCode())
        val createdTrophy = objectMapper.readValue(createTrophy.body(), CreatedRedactedSnapshotDto::class.java)

        val revokeTrophy = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/snapshots/${createdTrophy.snapshot.id}"))
                .DELETE()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(204, revokeTrophy.statusCode())

        val afterRevoke = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port${createdTrophy.sharePath}")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(404, afterRevoke.statusCode())

        // 7. Switching WRAPPED_SUMMARY back to ONLY_ME immediately invalidates the Wrapped link -> 404.
        val lockWrapped = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/privacy/scopes/WRAPPED_SUMMARY"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(UpdatePrivacyScopeRequestDto(PrivacyVisibilityDto.ONLY_ME))))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, lockWrapped.statusCode())

        val afterLock = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port${createdWrapped.sharePath}")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(404, afterLock.statusCode())
    }

    @Test
    fun `studio HTTP route cannot re-enable revoked sharing or create another scope`() {
        val root = "http://localhost:$port/api/v1/privacy"
        fun json(path: String, method: String, body: Any): HttpResponse<String> = http.send(
            HttpRequest.newBuilder(URI.create("$root/$path"))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        fun visibility(value: PrivacyVisibilityDto) = json(
            "scopes/WRAPPED_SUMMARY", "PUT", UpdatePrivacyScopeRequestDto(value)
        )
        val route = "snapshots/wrapped-studio"
        val wrapped = CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY, year = 2025)
        assertEquals(409, json(route, "POST", wrapped).statusCode())
        assertEquals(400, json(route, "POST", CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.TROPHY_CABINET)).statusCode())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM redacted_share_snapshot WHERE user_id = ?", Int::class.java, localUserId))

        assertEquals(200, visibility(PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT).statusCode())
        val issued = json(route, "POST", wrapped)
        assertEquals(201, issued.statusCode())
        assertEquals("no-store", issued.headers().firstValue("Cache-Control").orElse(""))
        val snapshot = objectMapper.readValue(issued.body(), CreatedRedactedSnapshotDto::class.java)
        assertEquals(2025, snapshot.snapshot.periodYear)

        assertEquals(200, visibility(PrivacyVisibilityDto.ONLY_ME).statusCode())
        assertEquals(409, json(route, "POST", wrapped).statusCode())
        val replay = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port${snapshot.sharePath}")).GET().build(),
            HttpResponse.BodyHandlers.discarding()
        )
        assertEquals(404, replay.statusCode())
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM redacted_share_snapshot WHERE user_id = ? AND revoked_at IS NULL", Int::class.java, localUserId
        ))
    }

    @Test
    fun `studio uses the scheduled origin day at New Year without changing Settings snapshots`() {
        val root = "http://localhost:$port"
        fun post(path: String, data: String): HttpResponse<String> = http.send(
            HttpRequest.newBuilder(URI.create("$root$path"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(data)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        // 00:30 Jan 1 at the origin is still Dec 31 UTC. The Studio includes it in 2025.
        val flight = post(
            "/api/v1/flights/manual",
            """{"clientMutationId":"${UUID.randomUUID()}","flight":{"flightNumber":"LO3912",
                "originIata":"KRK","destinationIata":"FRA","departure":{"localDateTime":"2025-01-01T00:30"},
                "arrival":{"localDateTime":"2025-01-01T02:05"},"status":"COMPLETED"}}""",
        )
        assertEquals(201, flight.statusCode())
        fun snapshot(suffix: String, year: Int): PublicRedactedSnapshotDto {
            val issued = post(
                "/api/v1/privacy/snapshots$suffix",
                objectMapper.writeValueAsString(CreateRedactedSnapshotRequestDto(PrivacyScopeDto.WRAPPED_SUMMARY, year)),
            )
            assertEquals(201, issued.statusCode())
            val created = objectMapper.readValue(issued.body(), CreatedRedactedSnapshotDto::class.java)
            val read = http.send(
                HttpRequest.newBuilder(URI.create("$root${created.sharePath}")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, read.statusCode())
            return objectMapper.readValue(read.body(), PublicRedactedSnapshotDto::class.java)
        }
        // Settings retains UTC/effective-departure semantics and its explicit opt-in behavior.
        assertEquals(1, snapshot("", 2024).wrappedSummary?.flights)
        assertEquals(0, snapshot("", 2025).wrappedSummary?.flights)
        val studio = snapshot("/wrapped-studio", 2025)
        assertEquals(2025, studio.periodYear)
        assertEquals(1, studio.wrappedSummary?.flights)
        assertEquals(0, snapshot("/wrapped-studio", 2024).wrappedSummary?.flights)
    }

    @Test
    fun `account erasure deletes privacy scopes and redacted snapshots`() {
        val tempUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", tempUser)
        jdbc.update(
            "INSERT INTO user_privacy_scope(user_id, scope, visibility) VALUES (?, 'WRAPPED_SUMMARY', 'SHARE_LINK_SNAPSHOT')",
            tempUser
        )
        jdbc.update(
            """INSERT INTO redacted_share_snapshot(id, user_id, scope, token_hash, token_prefix, title, payload_json)
               VALUES (?, ?, 'WRAPPED_SUMMARY', ?, 'tvs_snap_test', 'Lifetime', '{"scope":"WRAPPED_SUMMARY"}'::jsonb)""".trimIndent(),
            UUID.randomUUID(),
            tempUser,
            "a".repeat(64)
        )

        val result = archiveService.eraseAccount(tempUser)
        assertEquals(1, result.deletedCounts["user_privacy_scope"])
        assertEquals(1, result.deletedCounts["redacted_share_snapshot"])
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_privacy_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

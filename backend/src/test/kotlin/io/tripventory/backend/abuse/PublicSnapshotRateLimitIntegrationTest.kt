package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
import org.springframework.transaction.PlatformTransactionManager
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class PublicSnapshotRateLimitIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var properties: AbuseLimitProperties
    private val http = HttpClient.newHttpClient()

    @BeforeEach
    fun clearBuckets() {
        jdbc.update("DELETE FROM abuse_rate_limit_bucket")
    }

    @Test
    fun `public snapshot reads return 429 with Retry-After and persist across fresh limiter instances`() {
        val url = "http://127.0.0.1:$port/api/v1/public/snapshots/tvs_snap_SYNTH00000000000000000000000000000000000002"
        var saw429 = false
        repeat(5) {
            val response = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() == 429) {
                saw429 = true
                assertEquals(1, response.headers().allValues("Retry-After").size)
                assertTrue(response.headers().firstValue("Retry-After").orElse("").toLong() >= 1)
                assertTrue(response.body().contains("too_many_requests"))
            }
        }
        assertEquals(true, saw429)

        // Verify the bucket is durable in PostgreSQL and enforced by a brand-new limiter instance (restart/replica).
        val restartedLimiter = JdbcIpRateLimiter(jdbc, transactionManager, properties)
        val identityHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey,
            "127.0.0.1",
            properties.hashKey,
        )
        val retryAfter = restartedLimiter.tryConsume(
            AbuseLimitScope.PUBLIC_SNAPSHOTS,
            identityHash,
            properties.publicSnapshots,
        )
        assertNotNull(retryAfter, "Exhausted public snapshot bucket must survive restart across fresh limiter instances")
        assertTrue(retryAfter!! >= 1L)
    }

    @Test
    fun `unconfigured key shares one durable scope bucket without storing address-derived identifiers`() {
        assertTrue(properties.hashKey.isBlank())
        val clock = Clock.fixed(Instant.now(), ZoneOffset.UTC)
        val scope = AbuseLimitScope.PUBLIC_SNAPSHOTS
        val limits = properties.publicSnapshots
        fun key(address: String) = TokenBucketIpLimiter.hashClientIdentity(scope.storageKey, address, properties.hashKey)
        val first = JdbcIpRateLimiter(jdbc, transactionManager, properties, clock)
        val restarted = JdbcIpRateLimiter(jdbc, transactionManager, properties, clock)
        val a = key("192.0.2.1")
        assertEquals(a, key("198.51.100.2"))
        assertEquals(a, key("2001:db8::3"))
        assertNull(first.tryConsume(scope, a, limits))
        assertNull(restarted.tryConsume(scope, key("198.51.100.2"), limits))
        assertNotNull(restarted.tryConsume(scope, key("2001:db8::3"), limits))
        assertEquals(listOf(a), jdbc.queryForList(
            "SELECT identity_hash FROM abuse_rate_limit_bucket WHERE scope = ?", String::class.java, scope.storageKey,
        ))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_snapshot_rate_limit_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.abuse-limits.hash-key") { "" }
            registry.add("tripventory.abuse-limits.public-snapshots.capacity") { 2 }
            registry.add("tripventory.abuse-limits.public-snapshots.refill-per-minute") { 1 }
        }
    }
}

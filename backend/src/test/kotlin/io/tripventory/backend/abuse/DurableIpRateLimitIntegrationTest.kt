package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ApiExceptionHandler
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource

@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(DurableIpRateLimitIntegrationTest.OfflineJwtConfiguration::class)
class DurableIpRateLimitIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var dataSource: DataSource
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var properties: AbuseLimitProperties
    @Autowired private lateinit var problems: ApiExceptionHandler
    @Autowired private lateinit var objectMapper: ObjectMapper

    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @BeforeEach
    fun cleanBuckets() {
        jdbc.update("DELETE FROM abuse_rate_limit_bucket")
    }

    @Test
    fun `demo code attempts share a deployment wide durable bucket across distinct IPs and replicas`() {
        val path = io.tripventory.identity.demo.DemoSessions.BASE
        repeat(properties.authSessions.capacity + 1) { index ->
            val filter = newFilterInstance()
            val req = MockHttpServletRequest("POST", path).apply { servletPath = path; remoteAddr = "192.0.2.${index + 1}" }
            val res = MockHttpServletResponse()
            filter.doFilter(req, res, MockFilterChain())
            assertEquals(if (index == properties.authSessions.capacity) 429 else 200, res.status)
        }
        assertEquals(1, bucketRowCount(AbuseLimitScope.DEMO_CODE))
        assertEquals(properties.authSessions.capacity + 1, bucketRowCount(AbuseLimitScope.DEMO_IP))
        assertEquals(0, bucketRowCount(AbuseLimitScope.AUTH_SESSIONS))
    }

    @Test
    fun `sign-in limits survive across independent replicas and restarts on real HTTP endpoints`() {
        // Instance 1 (real HTTP server): 2 of 3 allowed requests hit AuthSessionController (401, not 429).
        repeat(2) {
            val res = postRefresh()
            assertEquals(401, res.statusCode(), "Under-limit sign-in refresh must reach controller unchanged")
        }

        // Replica B: completely separate JdbcTemplate + JdbcIpRateLimiter + AbuseLimitFilter sharing only PostgreSQL.
        val replicaB = newFilterInstance()
        val replicaReq = MockHttpServletRequest("POST", "/api/v1/auth/sessions/google").apply {
            servletPath = "/api/v1/auth/sessions/google"
            remoteAddr = "127.0.0.1"
        }
        val replicaResp = MockHttpServletResponse()
        replicaB.doFilter(replicaReq, replicaResp, MockFilterChain())
        assertEquals(200, replicaResp.status, "3rd token across replicas must consume the last shared slot")

        // Instance 1 now sees the exhausted bucket written by Replica B -> 429 with single Retry-After.
        val limitedOnInstance1 = postRefresh()
        assertEquals(429, limitedOnInstance1.statusCode())
        assertEquals(1, limitedOnInstance1.headers().allValues("Retry-After").size)
        assertTrue(limitedOnInstance1.headers().firstValue("Retry-After").orElse("").toLong() >= 1)
        assertEquals("no-store", limitedOnInstance1.headers().firstValue("Cache-Control").orElse(""))
        val problemJson = objectMapper.readTree(limitedOnInstance1.body())
        assertEquals("too_many_requests", problemJson.path("code").asString())
        assertTrue(problemJson.path("detail").asString().isNotBlank())
        assertTrue(problemJson.path("requestId").asString().isNotBlank())

        // Simulated restart: discard Replica B and instantiate a brand-new filter/limiter pointing at PostgreSQL.
        val restarted = newFilterInstance()
        val restartReq = MockHttpServletRequest("POST", "/api/v1/auth/sessions/logout").apply {
            servletPath = "/api/v1/auth/sessions/logout"
            remoteAddr = "127.0.0.1"
        }
        val restartResp = MockHttpServletResponse()
        restarted.doFilter(restartReq, restartResp, MockFilterChain())
        assertEquals(429, restartResp.status, "Rate-limit exhaustion must survive full instance restart")
        assertTrue(restartResp.getHeader(HttpHeaders.RETRY_AFTER)!!.toLong() >= 1)
    }

    @Test
    fun `public snapshot limits survive across independent replicas and restarts on GET and HEAD`() {
        val path = "/api/v1/public/snapshots/$SYNTH_SHARE_TOKEN"
        // Instance 1 (real HTTP server): 2 of 3 allowed requests reach PublicSnapshotController (404, not 429).
        repeat(2) {
            val res = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(404, res.statusCode(), "Under-limit public snapshot read must reach controller unchanged")
        }

        // Replica B consumes the 3rd token via HEAD.
        val replicaB = newFilterInstance()
        val headReq = MockHttpServletRequest("HEAD", path).apply {
            servletPath = path
            remoteAddr = "127.0.0.1"
        }
        val headResp = MockHttpServletResponse()
        replicaB.doFilter(headReq, headResp, MockFilterChain())
        assertEquals(200, headResp.status)

        // Instance 1 immediately rejects the 4th GET request with 429 + Retry-After.
        val limited = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(429, limited.statusCode())
        assertEquals(1, limited.headers().allValues("Retry-After").size)
        assertTrue(limited.headers().firstValue("Retry-After").orElse("").toLong() >= 1)

        // Brand-new instance after restart continues enforcing the exact same bucket.
        val restarted = newFilterInstance()
        val restartReq = MockHttpServletRequest("GET", path).apply {
            servletPath = path
            remoteAddr = "127.0.0.1"
        }
        val restartResp = MockHttpServletResponse()
        restarted.doFilter(restartReq, restartResp, MockFilterChain())
        assertEquals(429, restartResp.status)
    }

    @Test
    fun `concurrent requests across multiple replica instances never exceed configured capacity`() {
        val frozenClock = MutableClock(Instant.parse("2099-01-01T12:00:00Z"))
        val replicaA = newLimiterInstance(clock = frozenClock)
        val replicaB = newLimiterInstance(clock = frozenClock)
        val limits = AbuseLimitProperties.IpBucketLimits(capacity = 5, refillPerMinute = 1)
        val coldHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.AUTH_SESSIONS.storageKey,
            "203.0.113.55",
            properties.hashKey,
        )

        val pool = Executors.newFixedThreadPool(16)
        try {
            // Race 1: cold bucket (40 simultaneous requests racing initial INSERT + UPDATE across 2 replicas).
            val coldResults = pool.invokeAll(
                (1..40).map { idx ->
                    val limiter = if (idx % 2 == 0) replicaA else replicaB
                    Callable { limiter.tryConsume(AbuseLimitScope.AUTH_SESSIONS, coldHash, limits) }
                },
            ).map { it.get(30, TimeUnit.SECONDS) }

            assertEquals(5, coldResults.count { it == null }, "Cold-bucket concurrent race must allow exactly capacity=5")
            assertEquals(35, coldResults.count { it != null && it >= 1L })

            // Race 2: warm bucket after exactly 2 tokens refill (+120s at 1/min -> 2 tokens available).
            frozenClock.advance(Duration.ofSeconds(120))
            val warmResults = pool.invokeAll(
                (1..30).map { idx ->
                    val limiter = if (idx % 2 == 0) replicaA else replicaB
                    Callable { limiter.tryConsume(AbuseLimitScope.AUTH_SESSIONS, coldHash, limits) }
                },
            ).map { it.get(30, TimeUnit.SECONDS) }

            assertEquals(2, warmResults.count { it == null }, "Warm-bucket refill race must allow exactly 2 refilled tokens")
            assertEquals(28, warmResults.count { it != null && it >= 1L })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `exact refill and scheduled retention purge delete expired rows without removing active buckets`() {
        val scheduled = JdbcIpRateLimiter::class.java
            .getDeclaredMethod("purgeExpiredBuckets")
            .getAnnotation(Scheduled::class.java)
        assertNotNull(scheduled, "purgeExpiredBuckets must carry @Scheduled")
        assertTrue(scheduled.fixedDelay > 0L, "Scheduled purge must define a positive fixedDelay")

        val clock = MutableClock(Instant.parse("2099-01-01T15:00:00Z"))
        val limiter = newLimiterInstance(clock = clock)
        val limits = AbuseLimitProperties.IpBucketLimits(capacity = 2, refillPerMinute = 60)
        val hash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey,
            "198.51.100.44",
            properties.hashKey,
        )

        assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))
        assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))

        clock.advance(Duration.ofMillis(500))
        assertEquals(1L, limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))

        clock.advance(Duration.ofMillis(500)) // +1000ms total: 1 token refilled
        assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))
        assertEquals(1L, limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))

        // At +2999ms from start (+1999ms from last consumption), full capacity needs 2000ms -> still active.
        clock.advance(Duration.ofMillis(1_999))
        assertEquals(0, limiter.purgeExpiredBuckets())
        assertEquals(1, bucketRowCount(AbuseLimitScope.PUBLIC_SNAPSHOTS))

        // At +2000ms from last consumption, bucket is back at full capacity -> purged cleanly.
        clock.advance(Duration.ofMillis(1))
        assertEquals(1, limiter.purgeExpiredBuckets())
        assertEquals(0, bucketRowCount(AbuseLimitScope.PUBLIC_SNAPSHOTS))
    }

    @Test
    fun `reclaiming a dedicated slot preserves overflow debt and refills independently across replicas`() {
        val clock = MutableClock(Instant.parse("2099-01-01T00:00:00Z"))
        val bounded = properties.copy(maxBucketsPerScope = 1)
        val first = newLimiterInstance(customProperties = bounded, clock = clock)
        val second = newLimiterInstance(customProperties = bounded, clock = clock)
        val scope = AbuseLimitScope.AUTH_SESSIONS
        val limits = AbuseLimitProperties.IpBucketLimits(capacity = 2, refillPerMinute = 1)
        fun client(n: Int) = TokenBucketIpLimiter.hashClientIdentity(scope.storageKey, "192.0.2.$n", bounded.hashKey)

        assertNull(first.tryConsume(scope, client(1), limits))
        clock.advance(Duration.ofSeconds(50))
        repeat(2) { assertNull(second.tryConsume(scope, client(2), limits)) }

        // At t=60 the original slot expires, but the overflow client is still 50s short of a token.
        clock.advance(Duration.ofSeconds(10))
        assertEquals(50L, first.tryConsume(scope, client(2), limits))
        assertEquals(50L, second.tryConsume(scope, client(2), limits))
        assertEquals(2, bucketRowCount(scope))

        // At t=110 both the promoted client and the shared bucket have earned exactly one token.
        clock.advance(Duration.ofSeconds(50))
        assertNull(second.tryConsume(scope, client(2), limits))
        assertEquals(60L, first.tryConsume(scope, client(2), limits))
        assertNull(first.tryConsume(scope, client(3), limits))
        assertEquals(60L, second.tryConsume(scope, client(3), limits))
        assertEquals(2, bucketRowCount(scope))
    }

    @Test
    fun `high-cardinality IP churn stays strictly bounded and recovers after expiry`() {
        val clock = MutableClock(Instant.parse("2099-01-01T16:00:00Z"))
        val boundedProps = properties.copy(maxBucketsPerScope = 3)
        val limiter = newLimiterInstance(customProperties = boundedProps, clock = clock)
        val limits = AbuseLimitProperties.IpBucketLimits(capacity = 2, refillPerMinute = 1)

        // Fill all 3 tracked slots with distinct synthetic IPs (each uses 1 of 2 tokens).
        val trackedHashes = (1..3).map { i ->
            TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey, "192.0.2.$i", boundedProps.hashKey)
        }
        trackedHashes.forEach { hash ->
            assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))
        }
        assertEquals(3, bucketRowCount(AbuseLimitScope.PUBLIC_SNAPSHOTS))

        // Flood concurrently with 12 unseen IPs -> must share the single __overflow__ bucket (capacity 2).
        val unseenHashes = (10..21).map { i ->
            TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey, "192.0.2.$i", boundedProps.hashKey)
        }
        val pool = Executors.newFixedThreadPool(8)
        try {
            val overflowResults = pool.invokeAll(
                unseenHashes.map { hash ->
                    Callable { limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits) }
                },
            ).map { it.get(30, TimeUnit.SECONDS) }

            assertEquals(2, overflowResults.count { it == null }, "Shared overflow bucket must cap unseen IPs to capacity=2")
            assertEquals(10, overflowResults.count { it != null && it >= 1L })
        } finally {
            pool.shutdownNow()
        }

        // Physical table cardinality is strictly bounded at maxBucketsPerScope (3) + 1 (__overflow__).
        assertEquals(4, bucketRowCount(AbuseLimitScope.PUBLIC_SNAPSHOTS))

        // Already-tracked IPs were NOT evicted and still retain their own remaining token.
        trackedHashes.forEach { hash ->
            assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))
            assertNotNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, hash, limits))
        }

        // After expiry window elapses (120s for capacity=2, refill=1/min), new IPs purge stale slots and reclaim per-IP rows.
        clock.advance(Duration.ofSeconds(121))
        val freshHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey,
            "192.0.2.200",
            boundedProps.hashKey,
        )
        assertNull(limiter.tryConsume(AbuseLimitScope.PUBLIC_SNAPSHOTS, freshHash, limits))
        val storedKeys = jdbc.query(
            "SELECT identity_hash FROM abuse_rate_limit_bucket WHERE scope = ?",
            { rs, _ -> rs.getString(1) },
            AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey,
        )
        assertTrue(freshHash in storedKeys, "After stale rows expire, new identities should receive dedicated buckets again")
        assertTrue(storedKeys.size <= boundedProps.maxBucketsPerScope)
    }

    @Test
    fun `persisted rows and logs never expose raw IPs, tokens, HMAC keys, or bucket hashes`(output: CapturedOutput) {
        val rawProxy = "198.51.100.9"
        val rawClientIp = "203.0.113.77"
        val trustedProps = properties.copy(trustedProxies = listOf(rawProxy))
        val filter = newFilterInstance(customProperties = trustedProps)

        // Trigger both public snapshot and sign-in buckets (including 429s) for the same client IP.
        repeat(4) {
            val snapReq = MockHttpServletRequest("GET", "/api/v1/public/snapshots/$SYNTH_SHARE_TOKEN").apply {
                servletPath = "/api/v1/public/snapshots/$SYNTH_SHARE_TOKEN"
                remoteAddr = rawProxy
                addHeader("X-Forwarded-For", rawClientIp)
            }
            filter.doFilter(snapReq, MockHttpServletResponse(), MockFilterChain())

            val authReq = MockHttpServletRequest("POST", "/api/v1/auth/sessions/google").apply {
                servletPath = "/api/v1/auth/sessions/google"
                remoteAddr = rawProxy
                addHeader("X-Forwarded-For", rawClientIp)
            }
            filter.doFilter(authReq, MockHttpServletResponse(), MockFilterChain())
        }

        val rows = jdbc.query(
            "SELECT scope, identity_hash FROM abuse_rate_limit_bucket",
            { rs, _ -> rs.getString("scope") to rs.getString("identity_hash") },
        )
        assertEquals(2, rows.size)
        val byScope = rows.toMap()
        val authHash = byScope[AbuseLimitScope.AUTH_SESSIONS.storageKey]!!
        val snapshotHash = byScope[AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey]!!
        assertNotEquals(authHash, snapshotHash, "Same IP across scopes must persist unlinkable hashes")

        rows.forEach { (_, hash) ->
            assertEquals(64, hash.length)
            assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
            assertFalse(hash.contains(rawClientIp))
            assertFalse(hash.contains(rawProxy))
            assertFalse(hash.contains(SYNTH_SHARE_TOKEN))
            assertFalse(hash.contains(SYNTH_HASH_KEY))
        }

        val logs = output.all
        assertFalse(logs.contains(rawClientIp), "Raw client IP must never appear in logs")
        assertFalse(logs.contains(rawProxy), "Proxy IP must never appear in logs")
        assertFalse(logs.contains(SYNTH_SHARE_TOKEN), "Public share token must never appear in logs")
        assertFalse(logs.contains(SYNTH_HASH_KEY), "HMAC hashKey must never appear in logs")
        assertFalse(logs.contains(authHash), "Persisted bucket digest must never appear in logs")
        assertFalse(logs.contains(snapshotHash), "Persisted bucket digest must never appear in logs")
    }

    private fun postRefresh(): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/auth/sessions/refresh"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{}"))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun newLimiterInstance(
        customProperties: AbuseLimitProperties = properties,
        clock: Clock? = null,
    ): JdbcIpRateLimiter = JdbcIpRateLimiter(JdbcTemplate(dataSource), transactionManager, customProperties, clock)

    private fun newFilterInstance(
        customProperties: AbuseLimitProperties = properties,
        clock: Clock? = null,
    ): AbuseLimitFilter = AbuseLimitFilter(
        properties = customProperties,
        limiter = newLimiterInstance(customProperties, clock),
        problems = problems,
        objectMapper = objectMapper,
    )

    private fun bucketRowCount(scope: AbuseLimitScope): Int =
        jdbc.query(
            "SELECT COUNT(*) FROM abuse_rate_limit_bucket WHERE scope = ?",
            { rs, _ -> rs.getInt(1) },
            scope.storageKey,
        ).firstOrNull() ?: 0

    private class MutableClock(initial: Instant) : Clock() {
        private val current = AtomicReference(initial)
        fun advance(delta: Duration) {
            current.updateAndGet { it.plus(delta) }
        }
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current.get()
    }

    @TestConfiguration
    class OfflineJwtConfiguration {
        @Bean
        @Primary
        fun jwtDecoder(): JwtDecoder = JwtDecoder { throw BadJwtException("synthetic offline decoder") }
    }

    companion object {
        private const val SYNTH_SHARE_TOKEN = "tvs_snap_SYNTH00000000000000000000000000000000000001"
        private const val SYNTH_HASH_KEY = "synth-durable-rate-limit-hmac-key-2026"

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_durable_rate_limit_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.security.google.allowed-issuers") { "https://accounts.google.com,accounts.google.com" }
            registry.add("tripventory.security.google.allowed-audiences") { "tripventory-web-client.apps.googleusercontent.com" }
            registry.add("tripventory.security.google.jwks-uri") { "https://www.googleapis.com/oauth2/v3/certs" }
            registry.add("tripventory.security.session.cookie-secure") { "false" }
            registry.add("tripventory.abuse-limits.auth-sessions.capacity") { 3 }
            registry.add("tripventory.abuse-limits.auth-sessions.refill-per-minute") { 1 }
            registry.add("tripventory.abuse-limits.public-snapshots.capacity") { 3 }
            registry.add("tripventory.abuse-limits.public-snapshots.refill-per-minute") { 1 }
            registry.add("tripventory.abuse-limits.hash-key") { SYNTH_HASH_KEY }
        }
    }
}

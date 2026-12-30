package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AiParseQuotaIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var repository: JdbcAiParseQuotaRepository
    @Autowired private lateinit var limits: AbuseLimitProperties

    private val user = UUID.randomUUID()
    private val clock = Clock.fixed(Instant.parse("2026-01-01T23:59:59Z"), ZoneOffset.UTC)
    private val day = LocalDate.now(clock)

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", user)
        jdbc.update("DELETE FROM ai_parse_user_daily WHERE user_id = ?", user)
        jdbc.update("DELETE FROM ai_parse_global_daily WHERE usage_day = ?", day)
    }

    @AfterEach
    fun tearDown() {
        jdbc.update("DELETE FROM ai_parse_user_daily WHERE user_id = ?", user)
        jdbc.update("DELETE FROM app_user WHERE id = ?", user)
        jdbc.update("DELETE FROM ai_parse_global_daily WHERE usage_day = ?", day)
    }

    @Test
    fun `concurrent reservations never exceed the per-user daily cap`() {
        val limit = 5
        val service = AiParseQuotaService(limits, repository, clock)
        val pool = Executors.newFixedThreadPool(16)
        try {
            val results = pool.invokeAll(
                (1..40).map {
                    Callable {
                        try {
                            service.reserve(user)
                            true
                        } catch (_: TooManyRequestsException) {
                            false
                        }
                    }
                }
            ).map { it.get(30, TimeUnit.SECONDS) }
            assertEquals(limit, results.count { it })
            assertEquals(limit, repository.currentUserCount(user, day))
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_ai_parse_quota_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.abuse-limits.ai-parse.per-user-daily") { 5 }
            registry.add("tripventory.abuse-limits.ai-parse.global-daily") { 0 }
        }
    }
}
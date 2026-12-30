package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AiParseGlobalQuotaIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var limits: AbuseLimitProperties
    @Autowired private lateinit var repository: JdbcAiParseQuotaRepository

    private val user = UUID.randomUUID()
    private val other = UUID.randomUUID()
    private val beforeMidnight = Instant.parse("2026-01-01T23:59:59.999Z")
    private val day = LocalDate.ofInstant(beforeMidnight, ZoneOffset.UTC)
    private val clock = Clock.fixed(beforeMidnight, ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT DO NOTHING", user, other)
    }

    @AfterEach
    fun tearDown() {
        jdbc.update("DELETE FROM ai_parse_user_daily")
        jdbc.update("DELETE FROM ai_parse_global_daily")
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", user, other)
    }

    @Test
    fun `global cap blocks further reservations across users`() {
        val service = AiParseQuotaService(limits, repository, clock)
        service.reserve(user)
        assertThrows(AiParseGlobalLimitException::class.java) { service.reserve(other) }
    }

    @Test
    fun `a reservation crossing midnight uses one day for both counters`() {
        val service = AiParseQuotaService(limits, repository, crossingMidnightClock())
        service.reserve(user)
        assertEquals(1, repository.currentUserCount(user, day))
        assertEquals(1, repository.currentGlobalCount(day))
        assertEquals(0, repository.currentUserCount(user, day.plusDays(1)))
        assertEquals(0, repository.currentGlobalCount(day.plusDays(1)))
    }

    @Test
    fun `a rejected reservation crossing midnight refunds the original day`() {
        repeat(limits.aiParse.perUserDaily) {
            checkNotNull(repository.tryIncrementUser(user, day, limits.aiParse.perUserDaily))
        }
        val service = AiParseQuotaService(limits, repository, crossingMidnightClock())
        assertThrows(TooManyRequestsException::class.java) { service.reserve(user) }
        assertEquals(limits.aiParse.perUserDaily, repository.currentUserCount(user, day))
        assertEquals(0, repository.currentGlobalCount(day))
        assertEquals(0, repository.currentUserCount(user, day.plusDays(1)))
        assertEquals(0, repository.currentGlobalCount(day.plusDays(1)))
    }

    private fun crossingMidnightClock(): Clock = object : Clock() {
        private val reads = AtomicInteger()
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock {
            require(zone == ZoneOffset.UTC)
            return this
        }
        override fun instant(): Instant = if (reads.getAndIncrement() == 0) beforeMidnight else beforeMidnight.plusMillis(1)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_ai_parse_global_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.abuse-limits.ai-parse.per-user-daily") { 10 }
            registry.add("tripventory.abuse-limits.ai-parse.global-daily") { 1 }
        }
    }
}
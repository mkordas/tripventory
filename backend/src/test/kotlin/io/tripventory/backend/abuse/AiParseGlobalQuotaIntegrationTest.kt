package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.AfterEach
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
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AiParseGlobalQuotaIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var service: AiParseQuotaService

    private val user = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", user)
    }

    @AfterEach
    fun tearDown() {
        jdbc.update("DELETE FROM ai_parse_user_daily")
        jdbc.update("DELETE FROM ai_parse_global_daily")
        jdbc.update("DELETE FROM app_user WHERE id = ?", user)
    }

    @Test
    fun `global cap blocks further reservations across users`() {
        service.reserve(user)
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        assertThrows(AiParseGlobalLimitException::class.java) { service.reserve(other) }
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
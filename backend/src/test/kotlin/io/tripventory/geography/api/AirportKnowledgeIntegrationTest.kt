package io.tripventory.geography.api

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportKnowledgeCatalogueSource
import io.tripventory.geography.application.AirportKnowledgeService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate

/**
 * Real PostGIS: the shipped Airport Knowledge shards load against the local airports (the ACTIVE check runs against
 * the database), and the read returns the verified SIN rows, fresh, and no facts for a known airport without rows.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AirportKnowledgeIntegrationTest {
    @Autowired private lateinit var source: AirportKnowledgeCatalogueSource
    @Autowired private lateinit var knowledge: AirportKnowledgeService

    @Test
    fun `shipped shards load against the database and a known airport without rows is unknown`() {
        assertTrue(source.catalogue().factsOf("KRK").isEmpty())
        assertTrue(knowledge.knowledge("KRK", LocalDate.of(2026, 12, 20)).facts.isEmpty())
    }

    @Test
    fun `verified Changi rows load against the database and are not stale`() {
        val facts = knowledge.knowledge("SIN", LocalDate.of(2026, 12, 20)).facts
        assertEquals(setOf("PAY_PER_USE_LOUNGE", "CITY_RAIL_LINK"), facts.map { it.code }.toSet())
        assertTrue(facts.all { !it.stale && it.value == "YES" && it.sourceUrls.single().startsWith("https://www.changiairport.com/") })
    }

    @Test
    fun `a lowercase code resolves like its upper-case airport and a malformed code is rejected`() {
        assertEquals(
            knowledge.knowledge("SIN", LocalDate.of(2026, 12, 20)).facts.map { it.code },
            knowledge.knowledge("sin", LocalDate.of(2026, 12, 20)).facts.map { it.code },
        )
        assertThrows(IllegalArgumentException::class.java) { knowledge.knowledge("1", LocalDate.of(2026, 12, 20)) }
    }

    @Test
    fun `an unknown airport code is not found`() {
        assertThrows(NotFoundException::class.java) { knowledge.knowledge("ZZZ", LocalDate.of(2026, 12, 20)) }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_airport_knowledge_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

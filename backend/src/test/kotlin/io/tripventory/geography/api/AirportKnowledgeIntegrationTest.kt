package io.tripventory.geography.api

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportKnowledgeCatalogueSource
import io.tripventory.geography.application.AirportKnowledgeService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate

/**
 * Real PostGIS: the shipped Airport Knowledge shards load against the local airports (the ACTIVE check runs against
 * the database), and the read returns no facts for a known airport with no recorded rows.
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
        assertEquals(emptyList<Any>(), knowledge.knowledge("KRK", LocalDate.of(2026, 12, 20)).facts)
    }

    @Test
    fun `verified Changi rows load against the database and are not stale`() {
        val facts = knowledge.knowledge("SIN", LocalDate.of(2026, 12, 20)).facts
        assertEquals(setOf("PAY_PER_USE_LOUNGE", "CITY_RAIL_LINK"), facts.map { it.code }.toSet())
        assertTrue(facts.all { !it.stale && it.value == "YES" && it.sourceUrls.single().startsWith("https://www.changiairport.com/") })
    }

    @Test
    fun `an unknown airport code is not found`() {
        assertThrows(NotFoundException::class.java) { knowledge.knowledge("ZZZ", LocalDate.of(2026, 12, 20)) }
    }
}

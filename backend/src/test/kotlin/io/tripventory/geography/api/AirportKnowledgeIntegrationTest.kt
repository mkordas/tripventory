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
    fun `an unknown airport code is not found`() {
        assertThrows(NotFoundException::class.java) { knowledge.knowledge("ZZZ", LocalDate.of(2026, 12, 20)) }
    }
}

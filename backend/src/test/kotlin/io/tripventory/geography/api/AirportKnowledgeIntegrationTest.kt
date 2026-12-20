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
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate

/**
 * Real PostGIS and the production application context: the shipped Airport Knowledge shards load against the local
 * airports (the ACTIVE check runs against the database), the read returns the verified SIN rows, fresh, and no facts
 * for a known airport without rows. The HTTP check goes through the production security chain and Jackson
 * configuration, so the empty list is serialized as `{"facts":[]}` by the same converter the app uses.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AirportKnowledgeIntegrationTest {
    @Autowired private lateinit var source: AirportKnowledgeCatalogueSource
    @Autowired private lateinit var knowledge: AirportKnowledgeService
    @Autowired private lateinit var context: WebApplicationContext

    private val mockMvc: MockMvc by lazy {
        MockMvcBuilders.webAppContextSetup(context).apply<DefaultMockMvcBuilder>(springSecurity()).build()
    }

    @Test
    fun `shipped shards load against the database and a known airport without rows is unknown`() {
        assertTrue(source.catalogue(LocalDate.of(2026, 12, 20)).factsOf("KRK").isEmpty())
        assertTrue(knowledge.knowledge("KRK", LocalDate.of(2026, 12, 20)).facts.isEmpty())
    }

    @Test
    fun `the production HTTP stack serializes a known airport without rows as an empty facts list`() {
        mockMvc.perform(get("/api/v1/airports/KRK/knowledge").with(user("integration-test-user")))
            .andExpect(status().isOk)
            .andExpect(content().string("""{"facts":[]}"""))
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

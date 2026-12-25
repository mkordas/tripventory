package io.tripventory.geography.api

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportKnowledgeCatalogueSource
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.geography.application.AirportKnowledgeService
import io.tripventory.testing.SharedPostgisContainer
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.junit.jupiter.Testcontainers
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Real PostGIS and the production application context: the airport read resolves the active physical identity,
 * returns the verified SIN rows, fresh, and no facts
 * for a known airport without rows. The HTTP check goes through the real MVC dispatch and the application's Jackson
 * configuration, so the empty list is serialized as `{"facts":[]}`. This runs under the `local` profile, whose security
 * chain permits all requests, so authentication is not exercised here; the production security chain is covered by
 * ProductionOidcSecurityIntegrationTest. KRK is absent from the shipped facts; its no-facts case also depends on
 * LocalReferenceDataSeeder, which seeds KRK under the local profile. The HTTP request date comes from a fixed Clock
 * (2026-12-20), so SIN freshness does not depend on the calendar date.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Import(AirportKnowledgeIntegrationTest.FixedClock::class)
class AirportKnowledgeIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    class FixedClock {
        @Bean
        @Primary
        fun fixedClock(): Clock = Clock.fixed(LocalDate.of(2026, 12, 25).atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC)
    }

    private val changi = UUID.nameUUIDFromBytes("OURAIRPORTS:WSSS".toByteArray(Charsets.UTF_8))
    private val heathrow = UUID.nameUUIDFromBytes("OURAIRPORTS:EGLL".toByteArray(Charsets.UTF_8))

    @Autowired private lateinit var source: AirportKnowledgeCatalogueSource
    @Autowired private lateinit var airports: AirportCatalogService
    @Autowired private lateinit var importer: OurAirportsImportService
    @Autowired private lateinit var knowledge: AirportKnowledgeService
    @Autowired private lateinit var context: WebApplicationContext
    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun ensureChangiInLocalAirportCatalogue() {
        // The local profile does not seed Changi. Use the real importer to exercise canonical identity generation.
        if (jdbc.queryForObject("SELECT count(*) FROM airport_detail WHERE current_iata_code = 'SIN'", Int::class.java) == 0) {
            val result = importer.import(
                "ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,icao_code,scheduled_service,timezone_id\n" +
                    "WSSS,large_airport,Singapore Changi Airport,1.3644,103.9915,SG,Singapore,SIN,WSSS,yes,Asia/Singapore\n",
            )
            assertEquals(1, result.importedAirports)
        }
        if (jdbc.queryForObject("SELECT count(*) FROM airport_detail WHERE current_iata_code = 'LHR'", Int::class.java) == 0) {
            val result = importer.import(
                "ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,icao_code,scheduled_service,timezone_id\n" +
                    "EGLL,large_airport,London Heathrow Airport,51.4706,-0.4619,GB,London,LHR,EGLL,yes,Europe/London\n",
            )
            assertEquals(1, result.importedAirports)
        }
    }

    private val mockMvc: MockMvc by lazy {
        MockMvcBuilders.webAppContextSetup(context).build()
    }

    @Test
    fun `shipped shards load against the database and a known airport without rows is unknown`() {
        assertTrue(source.catalogue(LocalDate.of(2026, 12, 24)).factsOf("KRK").isEmpty())
        assertTrue(knowledge.knowledge("KRK", LocalDate.of(2026, 12, 24)).facts.isEmpty())
    }

    @Test
    fun `the production HTTP stack serializes a known airport without rows as an empty facts list`() {
        mockMvc.perform(get("/api/v1/airports/KRK/knowledge"))
            .andExpect(status().isOk)
            .andExpect(content().string("""{"facts":[]}"""))
    }

    @Test
    fun `the production HTTP stack returns the verified Changi facts, not stale, with their official source`() {
        mockMvc.perform(get("/api/v1/airports/SIN/knowledge"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.airportId").value(changi.toString()))
            .andExpect(content().string(containsString("\"code\":\"CITY_RAIL_LINK\"")))
            .andExpect(content().string(containsString("\"code\":\"PAY_PER_USE_LOUNGE\"")))
            .andExpect(content().string(containsString("\"value\":\"YES\"")))
            .andExpect(content().string(not(containsString("\"stale\":true"))))
            .andExpect(content().string(containsString("https://www.changiairport.com/")))
    }

    @Test
    fun `verified Changi rows load against the database and are not stale`() {
        val facts = knowledge.knowledge("SIN", LocalDate.of(2026, 12, 24)).facts
        assertEquals(
            setOf("PAY_PER_USE_LOUNGE", "CITY_RAIL_LINK", "AIRSIDE_SLEEP_AREA", "AIRSIDE_TRANSIT_HOTEL",
                "AIRSIDE_SHOWERS", "FREE_WIFI", "WATER_REFILL"),
            facts.map { it.code }.toSet(),
        )
        assertTrue(facts.all { !it.stale && it.value == "YES" && it.sourceUrls.single().startsWith("https://www.changiairport.com/") })
    }

    @Test
    fun `the production HTTP stack returns newly bound Heathrow facts from top-001-050`() {
        mockMvc.perform(get("/api/v1/airports/LHR/knowledge"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.airportId").value(heathrow.toString()))
            .andExpect(content().string(containsString("\"code\":\"CITY_RAIL_LINK\"")))
            .andExpect(content().string(containsString("\"code\":\"CITY_RAIL_MIN\"")))
            .andExpect(content().string(containsString("\"value\":\"15\"")))
            .andExpect(content().string(containsString("\"code\":\"FREE_WIFI\"")))
            .andExpect(content().string(containsString("\"code\":\"WATER_REFILL\"")))
            .andExpect(content().string(containsString("\"code\":\"AIRSIDE_SHOWERS\"")))
            .andExpect(content().string(not(containsString("\"stale\":true"))))
            .andExpect(content().string(containsString("https://www.heathrow.com/")))
    }

    @Test
    @Transactional
    fun `a reassigned IATA code does not inherit Changi facts from the cache`() {
        val date = LocalDate.of(2026, 12, 24)
        assertTrue(knowledge.knowledge("SIN", date).facts.isNotEmpty())
        assertEquals(1, jdbc.update("UPDATE airport_detail SET current_iata_code = NULL WHERE geo_entity_id = ?", changi))

        val differentAirport = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Different airport', 'ACTIVE')",
            differentAirport,
        )
        jdbc.update(
            "INSERT INTO airport_detail(geo_entity_id, current_iata_code, timezone_id) VALUES (?, 'SIN', 'Asia/Singapore')",
            differentAirport,
        )

        assertTrue(knowledge.knowledge("SIN", date).facts.isEmpty())
    }

    @Test
    @Transactional
    fun `missing Changi does not break cold reads of other airports`() {
        assertEquals(1, jdbc.update("UPDATE airport_detail SET current_iata_code = NULL WHERE geo_entity_id = ?", changi))
        val coldReader = AirportKnowledgeService(airports, AirportKnowledgeCatalogueSource())
        assertTrue(coldReader.knowledge("KRK", LocalDate.of(2026, 12, 24)).facts.isEmpty())
    }

    @Test
    fun `a lowercase code resolves like its upper-case airport and a malformed code is rejected`() {
        assertEquals(
            knowledge.knowledge("SIN", LocalDate.of(2026, 12, 24)).facts.map { it.code },
            knowledge.knowledge("sin", LocalDate.of(2026, 12, 24)).facts.map { it.code },
        )
        assertThrows(IllegalArgumentException::class.java) { knowledge.knowledge("1", LocalDate.of(2026, 12, 24)) }
    }

    @Test
    fun `an unknown airport code is not found`() {
        assertThrows(NotFoundException::class.java) { knowledge.knowledge("ZZZ", LocalDate.of(2026, 12, 24)) }
    }

    @Test
    fun `an unknown airport code over HTTP is 404 with the not_found problem code`() {
        mockMvc.perform(get("/api/v1/airports/ZZZ/knowledge"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("not_found"))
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

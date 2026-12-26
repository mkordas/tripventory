package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import io.tripventory.geography.application.AirportIntelligenceService
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mockingDetails
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.ObjectMapper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class RunwayDetailIntegrationTest {
    @Autowired private lateinit var importer: OurAirportsImportService
    @MockitoSpyBean private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var profiles: AirportIntelligenceService
    @Autowired private lateinit var mapper: ObjectMapper

    @Test
    fun `one ordered runway query follows canonical identity across IATA reuse`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,scheduled_service,iata_code
            TV-OLD,large_airport,Old Hub,50,20,PL,Wieliczka,yes,Q9Z
            TV-NEW,large_airport,New Hub,51,21,PL,Wieliczka,yes,
            """.trimIndent()
        )
        val old = profiles.profile("Q9Z", "en")
        assertNull(old.runways)
        val id = old.airport.geoEntityId
        jdbc.update(
            """INSERT INTO airport_runway (airport_id, runway_id, source_edition, le_designator, he_designator,
                    le_latitude, le_longitude, he_latitude, he_longitude, closed, surface)
               VALUES (?, '1', 'edition-a', '07R', '25L', 50, 20, NULL, NULL, false, 'ASP'),
                      (?, '2', 'edition-a', '07L', '25R', 50, 20, 50.01, 20.02, false, 'ASP')""",
            id, id
        )
        jdbc.update(
            """INSERT INTO airport_runway (airport_id, runway_id, source_edition)
               SELECT ?, n::text, 'edition-a' FROM generate_series(3, 100) n""", id
        )
        jdbc.update("UPDATE airport_detail SET current_iata_code = NULL WHERE geo_entity_id = ?", id)
        jdbc.update("UPDATE airport_detail SET current_iata_code = 'Q9Z' WHERE source_ident = 'TV-NEW'")
        fun queryCount() = mockingDetails(jdbc).invocations.count {
            it.arguments.firstOrNull() is String && it.method.name.startsWith("query")
        }
        clearInvocations(jdbc)
        val replacement = profiles.profile("Q9Z", "en")
        assertEquals("TV-NEW", replacement.airport.sourceIdent)
        assertNull(replacement.runways)
        val emptyCount = queryCount()

        clearInvocations(jdbc)
        val hub = profiles.profile("TV-OLD", "en")
        assertEquals(emptyCount, queryCount())
        // Count only the outer overload, excluding JdbcTemplate's internal delegation.
        assertEquals(1, mockingDetails(jdbc).invocations.count {
            it.arguments.getOrNull(1) is org.springframework.jdbc.core.RowMapper<*> &&
                (it.arguments.firstOrNull() as? String)?.contains("FROM airport_runway") == true
        })
        val rows = requireNotNull(hub.runways)
        assertEquals(100, rows.size)
        assertEquals(listOf("07L", "07R"), rows.take(2).map { it.le.designator })
        assertNull(rows[1].he.latitude)
        assertNull(rows[1].he.longitude)
        val json = mapper.readTree(mapper.writeValueAsString(hub))
        assertEquals(false, json.path("airport").has("runways"))
        val first = json.path("runways")[0]
        assertEquals("2", first.path("runwayId").asString())
        assertEquals("edition-a", first.path("sourceEdition").asString())
        assertEquals("25R", first.path("he").path("designator").asString())
        assertEquals(20.02, rows.first().he.longitude)
        assertEquals(mapper.writeValueAsString(rows), mapper.writeValueAsString(profiles.profile("TV-OLD", "en").runways))
    }

    companion object {
        @JvmStatic @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_runway_detail_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

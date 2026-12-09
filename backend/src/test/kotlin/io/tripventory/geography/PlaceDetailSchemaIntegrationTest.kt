package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class PlaceDetailSchemaIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    private fun entity(type: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, "Place $it")
    }

    @Test
    fun `place detail accepts a cited attraction and rejects uncited visitors and non-attractions`() {
        val place = entity("ATTRACTION")
        jdbc.update(
            "INSERT INTO place_detail(geo_entity_id, category_code, annual_visitors, visitors_source, elevation_meters) VALUES (?, 'PEAK', 40000, 'Park authority 2024', 3200)",
            place
        )
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM place_detail WHERE geo_entity_id = ?", Int::class.java, place))

        val uncited = entity("ATTRACTION")
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, annual_visitors) VALUES (?, 'CAPE', 10)", uncited)
        }
        val city = entity("CITY")
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code) VALUES (?, 'CITY', 'CAPE')", city)
        }
    }

    @Test
    fun `serial places hold several component points on one entity and reject non-point components`() {
        val place = entity("ATTRACTION")
        repeat(3) { i ->
            jdbc.update(
                "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'COMPONENT_POINT', ST_SetSRID(ST_Point(?, 10), 4326), 'TEST')",
                UUID.randomUUID(), place, i.toDouble()
            )
        }
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'COMPONENT_POINT'", Int::class.java, place))
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update(
                "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom) VALUES (?, ?, 'COMPONENT_POINT', ST_GeomFromText('POLYGON((0 0,1 0,1 1,0 0))', 4326))",
                UUID.randomUUID(), place
            )
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_place_detail_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.geography.unesco

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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
class UnescoCatalogImporterIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var importer: UnescoCatalogImporter
    @Autowired private lateinit var loader: UnescoCatalogLoader

    private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args) ?: 0

    @Test
    fun `import is idempotent, keeps serial places as one entity and never merges`() {
        val first = importer.importCatalog()
        val entitiesAfterFirst = count("SELECT COUNT(*)::int FROM geo_entity WHERE entity_type = 'ATTRACTION'")
        val second = importer.importCatalog()
        assertEquals(entitiesAfterFirst, count("SELECT COUNT(*)::int FROM geo_entity WHERE entity_type = 'ATTRACTION'"))
        assertEquals(0, second.createdEntities)
        assertEquals(0, first.unresolvedCountryLinks, "every UNESCO country code must resolve to a territorial unit")
        assertEquals(loader.sites.size, count("SELECT COUNT(*)::int FROM place_detail WHERE unesco_ref IS NOT NULL"))
        assertEquals(first.componentPoints, count("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geometry_role = 'COMPONENT_POINT' AND source_code = 'UNESCO_WHC'"))
        assertEquals(0, count("SELECT COUNT(*)::int FROM geo_entity_relationship WHERE source_code = 'UNESCO_WHC' AND relationship_type = 'WITHIN_CITY_BOUNDARY'"))

        val serial = loader.sites.first { it.components.size > 1 }
        val serialId = UnescoCatalogLoader.entityId(serial.unescoRef)
        assertEquals(serial.components.size, count("SELECT COUNT(*)::int FROM geo_entity_geometry WHERE geo_entity_id = ? AND geometry_role = 'COMPONENT_POINT'", serialId))
        assertEquals(7, count("SELECT COUNT(*)::int FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'UNESCO_WHC'", serialId))
        assertTrue(count("SELECT COUNT(*)::int FROM geo_entity_relationship WHERE child_geo_entity_id = ? AND relationship_type = 'LOCATED_IN'", serialId) >= 1)
    }

    @Test
    fun `an entity already carrying the UNESCO id is reused instead of duplicated`() {
        val site = loader.sites.first { it.unescoRef == "2" }
        // Detach the entity the startup import created, then simulate a pre-existing curated entity with this UNESCO id.
        jdbc.update("UPDATE place_detail SET unesco_ref = NULL WHERE unesco_ref = '2'")
        jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = '2'")
        val preexisting = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Existing Quito')", preexisting)
        jdbc.update("INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref) VALUES (?, 'ATTRACTION', 'LANDMARK', '2')", preexisting)
        importer.importCatalog()
        assertEquals(preexisting, jdbc.queryForObject("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ?", UUID::class.java, site.unescoRef))
        assertEquals(1, count("SELECT COUNT(*)::int FROM place_detail WHERE unesco_ref = '2'"))
        assertEquals(7, count("SELECT COUNT(*)::int FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'UNESCO_WHC'", preexisting))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_unesco_import_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

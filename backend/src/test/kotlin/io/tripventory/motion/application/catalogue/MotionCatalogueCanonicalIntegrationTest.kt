package io.tripventory.motion.application.catalogue

import io.tripventory.backend.TripventoryApplication
import io.tripventory.motion.infrastructure.jdbc.JdbcPublicFactCanonicalLookup
import io.tripventory.motion.infrastructure.jdbc.geometryDigest
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Transactional
class MotionCatalogueCanonicalIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var lookup: JdbcPublicFactCanonicalLookup

    @Test fun `system set counts are reconciled and private collections are not public`() {
        val entity = UUID.randomUUID()
        val setId = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test entity')", entity)
        jdbc.update(
            "INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key) VALUES (?, NULL, 'Test set', 'SYSTEM_SET', 'TV516_TEST', 'test.tv516')",
            setId,
        )
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), setId, entity)
        val record = PublicFactCatalogue.load().first { it.subject == "set:benelux" }
            .copy(subject = "set:tv516_test", n = 1, of = 1)
        assertEquals("set:$setId", lookup.find(record, "en")?.key)
        assertNull(lookup.find(record.copy(n = 2, of = 2), "en"))
        jdbc.update("UPDATE collection_member SET removed_at = now() WHERE collection_id = ?", setId)
        assertNull(lookup.find(record, "en"))

        val user = UUID.randomUUID()
        val privateId = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
        jdbc.update("INSERT INTO collection(id, owner_user_id, name) VALUES (?, ?, 'Private')", privateId, user)
        assertNull(lookup.find(record.copy(subject = "set:$privateId"), "en"))
    }

    @Test fun `canonical geometry requires an exact reviewed pin`() {
        val entity = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test entity')", entity)
        jdbc.update(
            "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(20, 10), 4326), 'TEST')",
            UUID.randomUUID(), entity,
        )
        val geometry = EntityGeometryDto(points = listOf(GeoPointDto(10.0, 20.0)))
        val record = PublicFactCatalogue.load().first().copy(
            subject = "entity:$entity", attribute = "geometry", kind = MotionFactKind.ENTITY,
            valueType = PublicFactValueType.PRESENT, n = null, of = null, unit = null, assetSha256 = geometryDigest(geometry),
        )
        assertEquals(geometry, lookup.find(record, "en")?.geometry)
        assertNull(lookup.find(record.copy(assetSha256 = "0".repeat(64)), "en"))
        val presence = record.copy(attribute = "presence", assetSha256 = "")
        assertNotNull(lookup.find(presence, "en"))
        assertNull(lookup.find(presence, "en")?.geometry)
        jdbc.update("UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(21, 10), 4326) WHERE geo_entity_id = ?", entity)
        assertNull(lookup.find(record, "en"))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_motion_catalogue_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

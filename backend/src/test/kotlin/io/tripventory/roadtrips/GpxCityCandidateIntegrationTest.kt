package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
import io.tripventory.roadtrips.api.RoadTripGpxController
import io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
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

/** TV-254 & TV-279: GPX endpoints and dwell clusters get canonical-city and canonical-landmark candidates from indexed PostGIS lookups only. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class GpxCityCandidateIntegrationTest {
    @Autowired private lateinit var candidates: JdbcGpxCityCandidateRepository
    @Autowired private lateinit var controller: RoadTripGpxController
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Test
    fun `a point in central Paris proposes Paris first`() {
        val found = candidates.nearestCities(48.8566, 2.3522, 25_000.0, 3)
        assertTrue(found.isNotEmpty())
        assertEquals("Paris", found.first().name)
        assertTrue(found.zipWithNext().all { (a, b) -> a.distanceKm <= b.distanceKm })
    }

    @Test
    fun `a point in the middle of the ocean proposes nothing`() {
        assertTrue(candidates.nearestCities(-40.0, -120.0, 25_000.0, 3).isEmpty())
        assertTrue(candidates.nearestLandmarks(-40.0, -120.0, 1_000.0, 3).isEmpty())
    }

    @Test
    fun `a point within 1 km of a canonical attraction proposes it and excludes points beyond 1 km`() {
        val sightId = UUID.randomUUID()
        val nearLat = 48.8584
        val nearLon = 2.2945
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Test Eiffel Tower', 'ACTIVE')",
            sightId
        )
        jdbc.update(
            "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_MakePoint(?, ?), 4326), 'TEST')",
            UUID.randomUUID(), sightId, nearLon, nearLat
        )
        // Add a COMPONENT_POINT 100 m east to verify serial places are deduplicated per entity.
        jdbc.update(
            "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'COMPONENT_POINT', ST_SetSRID(ST_MakePoint(?, ?), 4326), 'TEST')",
            UUID.randomUUID(), sightId, nearLon + 0.0014, nearLat
        )
        try {
            val within = candidates.nearestLandmarks(nearLat, nearLon + 0.001, 1_000.0, 3)
            assertEquals(1, within.count { it.geoEntityId == sightId })
            assertEquals("Test Eiffel Tower", within.first { it.geoEntityId == sightId }.name)
            assertTrue(within.first { it.geoEntityId == sightId }.distanceKm <= 0.1)

            // ~2.2 km north: outside the 1 km landmark radius.
            val outside = candidates.nearestLandmarks(nearLat + 0.02, nearLon, 1_000.0, 3)
            assertTrue(outside.none { it.geoEntityId == sightId })
        } finally {
            jdbc.update("DELETE FROM geo_entity_geometry WHERE geo_entity_id = ?", sightId)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", sightId)
        }
    }

    @Test
    fun `preview proposes both cities and landmarks within 1 km without writing any visits`() {
        val sightId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Test Notre Dame', 'ACTIVE')",
            sightId
        )
        jdbc.update(
            "INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code) VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_MakePoint(2.3499, 48.8530), 4326), 'TEST')",
            UUID.randomUUID(), sightId
        )
        val visitsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM visit_episode", Long::class.java) ?: 0L
        try {
            val gpx = """
                <?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1"><trk><trkseg>
                  <trkpt lat="48.8531" lon="2.3500"><time>2026-07-01T10:00:00Z</time></trkpt>
                  <trkpt lat="48.8566" lon="2.3522"><time>2026-07-01T11:00:00Z</time></trkpt>
                </trkseg></trk></gpx>
            """.trimIndent()
            val preview = controller.preview(gpx)
            assertTrue(preview.suggestions.isNotEmpty())
            val start = preview.suggestions.first()
            assertTrue(start.candidateCities.any { it.name == "Paris" })
            assertTrue(start.candidateLandmarks.any { it.geoEntityId == sightId && it.name == "Test Notre Dame" })
            val visitsAfter = jdbc.queryForObject("SELECT COUNT(*) FROM visit_episode", Long::class.java) ?: 0L
            assertEquals(visitsBefore, visitsAfter)
        } finally {
            jdbc.update("DELETE FROM geo_entity_geometry WHERE geo_entity_id = ?", sightId)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", sightId)
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_gpx_candidate_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

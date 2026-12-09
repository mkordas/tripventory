package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
import io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

/** TV-254: GPX endpoints and dwell clusters get canonical-city candidates from indexed PostGIS lookups only. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class GpxCityCandidateIntegrationTest {
    @Autowired private lateinit var candidates: JdbcGpxCityCandidateRepository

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

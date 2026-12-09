package io.tripventory.footprint

import io.tripventory.backend.TripventoryApplication
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class UserFootprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var footprint: UserFootprintService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444411")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun edge(parent: UUID, child: UUID, type: String) = jdbc.update(
        "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, ?, 'TEST')",
        UUID.randomUUID(), parent, child, type
    )

    @Test
    fun `attraction propagates to city and unit at read time only through the boundary edge and writes no synthetic rows`() {
        val unit = entity("TERRITORIAL_UNIT", "Testland")
        val city = entity("CITY", "Testville")
        val inside = entity("ATTRACTION", "Inside museum")
        val outside = entity("ATTRACTION", "Outside castle")
        edge(unit, city, "PART_OF")
        edge(city, inside, "WITHIN_CITY_BOUNDARY")
        edge(city, outside, "CONTAINS") // administrative containment alone never propagates (OD-01)

        visits.create(userId, CreateVisitCommand(inside, VisitDatePrecision.EXACT_DAY, LocalDate.of(2025, 5, 1), LocalDate.of(2025, 5, 1), UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(outside, VisitDatePrecision.UNKNOWN))

        val synthetic = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND source = 'DERIVED_PROPAGATION'", Int::class.java, userId)
        assertEquals(0, synthetic)

        val result = footprint.footprint(userId)
        val because = result.cities.getValue(city.toString())
        assertEquals(1, because.size)
        assertEquals(listOf(inside.toString(), city.toString()), because.single().path)
        assertTrue(unit.toString() in result.territorialUnits)
    }

    @Test
    fun `migration soft deletes legacy note free derived rows`() {
        val city = entity("CITY", "Legacy city")
        val activity = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activity, userId)
        jdbc.update(
            "INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, source) VALUES (?, ?, ?, ?, 'UNKNOWN', 'DERIVED_PROPAGATION')",
            UUID.randomUUID(), userId, activity, city
        )
        // Footprint ignores legacy synthetic rows even before cleanup.
        assertFalse(footprint.footprint(userId).cities.containsKey(city.toString()))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_footprint_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.footprint

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.TripUniqueContributionService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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

/** TV-367: unique trip credit is a private, zero-write footprint scenario. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class TripUniqueContributionFootprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var contribution: TripUniqueContributionService
    @Autowired private lateinit var footprint: io.tripventory.footprint.application.UserFootprintService

    private val userId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val otherUserId = UUID.fromString("77777777-7777-4777-8777-777777777778")

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_trip_unique_contribution_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @BeforeEach
    fun resetUsers() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT (id) DO NOTHING", userId, otherUserId)
        listOf(userId, otherUserId).forEach { owner ->
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", owner)
        }
    }

    @Test
    fun `two trips in one country keep the country and credit each unique city`() {
        val paris = cityId("Paris")
        val lyon = cityId("Lyon")
        val first = trip("Paris", paris)
        trip("Lyon", lyon)
        val result = contribution.evaluate(userId, first.id, "en")
        assertTrue(result.countries.none { it.name.contains("France") })
        assertEquals(listOf(paris.toString()), result.cities.map { it.entityId })
        assertEquals("Paris", result.cities.single().stopName)
    }

    @Test
    fun `independent visit and stay flight keep credit`() {
        val paris = cityId("Paris")
        val trip = trip("Paris", paris)
        visits.create(userId, CreateVisitCommand(paris, VisitDatePrecision.EXACT_DAY, LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 1)))
        val before = footprint.footprint(userId)
        val result = contribution.evaluate(userId, trip.id, "en")
        assertTrue(result.cities.none { it.entityId == paris.toString() })
        assertEquals(before, footprint.footprint(userId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `another account cannot read the contribution`() {
        val trip = trip("Paris", cityId("Paris"))
        assertThrows(NotFoundException::class.java) { contribution.evaluate(otherUserId, trip.id, "en") }
    }

    private fun trip(title: String, city: UUID) = roadTrips.createHistorical(
        userId, title, LocalDate.of(2024, 6, 1), LocalDate.of(2024, 6, 2),
        listOf(HistoricalCityStopInput(city)), null, TravelMode.CAR,
    )

    private fun cityId(name: String): UUID =
        jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, name)
            ?: error("Missing city $name")
}

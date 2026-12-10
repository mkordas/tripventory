package io.tripventory.achievements

import io.tripventory.achievements.infrastructure.JdbcFlightAchievementFacts
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

/** TV-290: which flights feed Achievements. The local profile provides KRK, FRA and CDG. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class JdbcFlightAchievementFactsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var facts: JdbcFlightAchievementFacts

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun create(origin: String, destination: String, dep: String, arr: String, status: FlightStatus) =
        flights.create(
            userId,
            ManualFlightCommand(UUID.randomUUID(), "XX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status),
        ).activity!!.id

    private fun airportId(iata: String) =
        jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?", UUID::class.java, iata)!!

    @Test
    fun `only completed and diverted live flights count and a diversion uses the actual destination`() {
        create("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", FlightStatus.COMPLETED)
        val cancelled = create("KRK", "CDG", "2020-06-01T08:00", "2020-06-01T10:00", FlightStatus.COMPLETED)
        // The manual service only creates PLANNED or COMPLETED flights, so later statuses are set directly.
        jdbc.update("UPDATE flight_activity SET flight_status = 'CANCELLED' WHERE activity_id = ?", cancelled)
        val deleted = create("FRA", "CDG", "2020-07-01T08:00", "2020-07-01T09:30", FlightStatus.COMPLETED)
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", deleted)
        val diverted = create("CDG", "KRK", "2020-08-01T08:00", "2020-08-01T10:00", FlightStatus.COMPLETED)
        jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED', actual_destination_airport_id = ? WHERE activity_id = ?", airportId("FRA"), diverted)

        val result = facts.completedFlights(userId).map { it.originAirportId to it.destinationAirportId }.toSet()

        assertEquals(setOf(airportId("KRK") to airportId("FRA"), airportId("CDG") to airportId("FRA")), result)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_achievement_facts_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

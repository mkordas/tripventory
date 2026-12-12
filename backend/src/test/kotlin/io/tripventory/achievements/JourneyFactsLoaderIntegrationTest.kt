package io.tripventory.achievements

import io.tripventory.achievements.application.JourneyFactsLoader
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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
import java.util.UUID

/** TV-390: the loader against real SQL. The local profile provides KRK, FRA and CDG. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class JourneyFactsLoaderIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var loader: JourneyFactsLoader

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666671")
    private val otherUserId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666672")

    @BeforeEach
    fun resetUsers() {
        listOf(userId, otherUserId).forEach { id ->
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
            jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
        }
    }

    private fun create(user: UUID, origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) =
        flights.create(
            user,
            ManualFlightCommand(UUID.randomUUID(), "XX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status),
        ).activity!!.id

    private fun airportId(iata: String) =
        jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?", UUID::class.java, iata)!!

    @Test
    fun `loads only the user's eligible actual flights with endpoints, zones and instants`() {
        val kept = create(userId, "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val deleted = create(userId, "FRA", "CDG", "2020-07-01T08:00", "2020-07-01T09:30")
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", deleted)
        create(userId, "CDG", "KRK", "2030-01-01T08:00", "2030-01-01T10:00", FlightStatus.PLANNED)
        val diverted = create(userId, "CDG", "KRK", "2020-08-01T08:00", "2020-08-01T10:00")
        jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED', actual_destination_airport_id = ? WHERE activity_id = ?", airportId("FRA"), diverted)
        create(otherUserId, "KRK", "CDG", "2020-09-01T08:00", "2020-09-01T10:00")

        val facts = loader.load(userId)

        assertEquals(setOf(kept.toString(), diverted.toString()), facts.flights.map { it.segmentId }.toSet())
        val krkFra = facts.flights.first { it.segmentId == kept.toString() }
        assertEquals(airportId("KRK").toString(), krkFra.departure.airport.airportId)
        assertNotNull(krkFra.departure.zone)
        assertNotNull(krkFra.arrival.utcMs)
        val diversion = facts.flights.first { it.segmentId == diverted.toString() }
        assertEquals(airportId("FRA").toString(), diversion.arrival.airport.airportId)
    }

    @Test
    fun `an empty user yields empty facts`() {
        val facts = loader.load(userId)
        assertTrue(facts.flights.isEmpty() && facts.presence.isEmpty() && facts.roadTrips.isEmpty())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_journey_facts_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

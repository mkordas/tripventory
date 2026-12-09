package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

/** TV-202: deleting a road trip only soft-deletes its `activity`; child rows stay and every read ignores the trip. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class RoadTripSoftDeleteIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var roadTrips: RoadTripService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun cityId(name: String): UUID =
        jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, name)
            ?: error("Missing city $name")

    private fun franceVisited(): Boolean =
        countries.progress(userId, "en").countries.single { it.isoAlpha2 == "FR" }.visited

    @Test
    fun `deleting a trip keeps its rows, hides it everywhere and stops counting its country`() {
        val trip = roadTrips.createHistorical(
            userId, "Paris", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(cityId("Paris"))), null, TravelMode.CAR
        )
        assertTrue(franceVisited())

        roadTrips.delete(userId, trip.id)

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE id = ?", Int::class.java, trip.id))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_city_stop WHERE road_trip_id = ?", Int::class.java, trip.id))
        assertEquals(
            "SOFT_DELETED",
            jdbc.queryForObject("SELECT status FROM activity WHERE id = ?", String::class.java, trip.activityId)
        )
        assertTrue(roadTrips.list(userId).isEmpty())
        assertThrows(NotFoundException::class.java) { roadTrips.get(userId, trip.id) }
        assertFalse(franceVisited())
        assertThrows(NotFoundException::class.java) { roadTrips.delete(userId, trip.id) }
    }

    @Test
    fun `a deleted GPS recording no longer blocks starting a new one`() {
        val recording = roadTrips.startRecording(userId, null, null, TravelMode.CAR)
        roadTrips.delete(userId, recording.id)
        val next = roadTrips.startRecording(userId, null, null, TravelMode.CAR)
        assertEquals(1, roadTrips.list(userId).size)
        assertEquals(next.id, roadTrips.list(userId).single().id)
    }
}

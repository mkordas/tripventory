package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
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

/** TV-289: an airport can be a road trip stop (a trip between airports), but it never counts as a city or a country. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class RoadTripAirportStopIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var roadTrips: RoadTripService

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun geoId(sql: String): UUID = jdbc.queryForObject(sql, UUID::class.java) ?: error("Missing reference row: $sql")

    private fun visited(iso: String): Boolean = countries.progress(userId, "en").countries.single { it.isoAlpha2 == iso }.visited

    @Test
    fun `an airport stop is saved with the trip but counts neither as a city nor as a country`() {
        val krakow = geoId("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'KRK'")
        val paris = geoId("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Paris'")

        val trip = roadTrips.createHistorical(
            userId, "Airport trip", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(krakow), HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )

        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM road_trip_city_stop WHERE road_trip_id = ?", Int::class.java, trip.id))
        assertTrue(visited("FR"), "the city stop still counts its country")
        assertFalse(visited("PL"), "the airport stop must not count its country")
        val stops = roadTrips.get(userId, trip.id).cityStops.associateBy { it.geoEntityId }
        assertEquals(emptyList<String>(), stops.getValue(krakow).countryNames, "the airport stop shows no country on the trip")
        assertEquals(listOf("France"), stops.getValue(paris).countryNames)
    }

    @Test
    fun `a stop that is neither a city nor an airport is still refused`() {
        val country = geoId("SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' AND canonical_name = 'Poland'")
        assertThrows(IllegalArgumentException::class.java) {
            roadTrips.createHistorical(
                userId, "Wrong", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 1),
                listOf(HistoricalCityStopInput(country)), null, TravelMode.CAR
            )
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_road_trip_airport_stop_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

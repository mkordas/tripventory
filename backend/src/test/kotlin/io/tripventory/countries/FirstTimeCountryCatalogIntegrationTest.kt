package io.tripventory.countries

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.UpdateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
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
import java.time.LocalDate
import java.util.UUID

/**
 * First recorded visit stars (`TV-1139`) against one Testcontainers account.
 * Local profile seeds Lisbon and LIS.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FirstTimeCountryCatalogIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    @Test
    fun `an undated Portugal visit does not remove the Lisbon trip star until it is dated earlier`() {
        val lisbon = cityId("Lisbon")
        val undated = visits.create(userId, CreateVisitCommand(lisbon, VisitDatePrecision.UNKNOWN))
        val trip = lisbonTrip(LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 4))
        assertEquals(listOf("Portugal"), tripStars(trip.id))

        visits.update(
            userId, undated.id,
            UpdateVisitCommand(undated.rowVersion, VisitDatePrecision.EXACT_DAY, LocalDate.of(2015, 6, 1), LocalDate.of(2015, 6, 1)),
        )
        assertEquals(emptyList<String>(), tripStars(trip.id))
    }

    @Test
    fun `a March month visit and a 4 March landing may share the star until February is confirmed`() {
        val lisbon = cityId("Lisbon")
        visits.create(
            userId,
            CreateVisitCommand(lisbon, VisitDatePrecision.MONTH, LocalDate.of(2019, 3, 1), LocalDate.of(2019, 3, 31)),
        )
        val landing = flyLisbon("2019-03-04")
        assertEquals(listOf("Portugal"), flightStars(landing))

        visits.create(
            userId,
            CreateVisitCommand(lisbon, VisitDatePrecision.EXACT_DAY, LocalDate.of(2019, 2, 10), LocalDate.of(2019, 2, 10)),
        )
        assertEquals(emptyList<String>(), flightStars(landing))
    }

    @Test
    fun `a March trip that holds the 4 March landing gets the star`() {
        val landing = flyLisbon("2019-03-04")
        val trip = lisbonTrip(LocalDate.of(2019, 3, 1), LocalDate.of(2019, 3, 10))
        assertEquals(listOf("Portugal"), tripStars(trip.id))
        assertEquals(listOf("Portugal"), flightStars(landing))
    }

    @Test
    fun `a landing and a trip that start on the same day both get the star`() {
        val landing = flyLisbon("2019-03-04")
        val trip = lisbonTrip(LocalDate.of(2019, 3, 4), LocalDate.of(2019, 3, 10))
        assertEquals(listOf("Portugal"), tripStars(trip.id))
        assertEquals(listOf("Portugal"), flightStars(landing))
    }

    @Test
    fun `deleting a definitely earlier dated visit restores the star on the next read`() {
        val lisbon = cityId("Lisbon")
        val earlier = visits.create(
            userId,
            CreateVisitCommand(lisbon, VisitDatePrecision.EXACT_DAY, LocalDate.of(2015, 6, 1), LocalDate.of(2015, 6, 1)),
        )
        val trip = lisbonTrip(LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 4))
        assertEquals(emptyList<String>(), tripStars(trip.id))

        visits.softDelete(userId, earlier.id)
        assertEquals(listOf("Portugal"), tripStars(trip.id))
    }

    private fun lisbonTrip(startsOn: LocalDate, endsOn: LocalDate) = roadTrips.createHistorical(
        userId, null, startsOn, endsOn, listOf(HistoricalCityStopInput(cityId("Lisbon"))), null, TravelMode.CAR,
    )

    private fun flyLisbon(day: String): UUID = flights.create(
        userId,
        ManualFlightCommand(
            UUID.randomUUID(), "XX100", "KRK", "LIS",
            ManualFlightMoment("${day}T08:00"), ManualFlightMoment("${day}T11:00"),
            FlightStatus.COMPLETED,
        ),
    ).id

    private fun tripStars(tripId: UUID): List<String> =
        countries.firstTimeCountriesByTrip(userId, "en")[tripId].orEmpty().map { it.name }

    private fun flightStars(flightId: UUID): List<String> =
        countries.firstTimeCountriesByFlight(userId, "en")[flightId].orEmpty().map { it.name }

    private fun cityId(name: String): UUID =
        jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, name)
            ?: error("Missing city $name")

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_first_time_country_catalog_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.countries

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

/**
 * Airport-only contacts (`TV-340`) against real flight rows. The local profile provides KRK (Poland), FRA (Germany) and CDG (France).
 * Only landed flights contribute; a planned flight never does, and a collected country is removed from the read.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class AirportContactsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var flights: ManualFlightService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) {
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "XX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status))
    }

    @Test
    fun `a transit landing and a departure are contacts, planned flights add nothing, collected countries drop out`() {
        // Final landing in Poland with no onward flight: a counted stay, so Poland is collected and leaves the read.
        fly("FRA", "KRK", "2020-05-01T08:00", "2020-05-01T09:40")
        // Hub connection at FRA of 20 minutes: a transit landing, so Germany is not collected by this flight.
        fly("KRK", "FRA", "2020-05-02T08:00", "2020-05-02T09:40")
        fly("FRA", "CDG", "2020-05-02T10:00", "2020-05-02T11:30")
        // Planned: must not add a departure from Germany.
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T09:40", FlightStatus.PLANNED)

        val page = countries.airportContacts(userId, "en", page = 0, size = 50)

        val germany = page.items.singleOrNull { it.isoAlpha2 == "DE" }
        assertNotNull(germany, "Germany is reached only through FRA and not collected")
        assertEquals(2, germany!!.departures)
        assertEquals(1, germany.transitLandings)
        assertEquals(0, germany.stayLandings)
        assertEquals(listOf("FRA"), germany.airports.map { it.iata })
        assertEquals("2020-05-01", germany.earliestOn)
        assertEquals("2020-05-02", germany.latestOn)
        assertNull(page.items.singleOrNull { it.isoAlpha2 == "PL" }, "Poland is collected by its counted stay")
        assertNull(page.items.singleOrNull { it.isoAlpha2 == "FR" }, "France is collected by its counted stay")
        assertEquals(0, page.unresolved.contacts)
    }

    @Test
    fun `a page size outside the limit is rejected`() {
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            countries.airportContacts(userId, "en", page = 0, size = 0)
        }
    }

    @Test
    fun `flight read restores the values it omits for ordinary flights`() {
        fun number(value: String, origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) =
            flights.create(userId, ManualFlightCommand(UUID.randomUUID(), value, origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status)).id
        number("XX1", "FRA", "KRK", "2021-01-10T10:00", "2021-01-10T11:40")
        number("XX2", "FRA", "KRK", "2021-02-10T23:00", "2021-02-11T00:40")
        // Local dates only: a landing on the calendar day before departure, as when crossing the date line eastbound.
        val dateLine = number("XX3", "FRA", "KRK", "2021-03-10T10:00", "2021-03-10T11:40")
        jdbc.update(
            """UPDATE flight_activity SET scheduled_arrival_local = scheduled_arrival_local - INTERVAL '1 day',
                      actual_arrival_local = actual_arrival_local - INTERVAL '1 day' WHERE activity_id = ?""", dateLine
        )
        val delayed = number("XX4", "FRA", "KRK", "2021-04-10T22:00", "2021-04-10T23:40")
        jdbc.update(
            """UPDATE flight_activity
                  SET actual_departure_local = scheduled_departure_local + INTERVAL '3 hours', actual_departure_at = scheduled_departure_at + INTERVAL '3 hours',
                      actual_arrival_local = scheduled_arrival_local + INTERVAL '3 hours', actual_arrival_at = scheduled_arrival_at + INTERVAL '3 hours'
                WHERE activity_id = ?""", delayed
        )
        val diverted = number("XX5", "KRK", "FRA", "2021-05-10T10:00", "2021-05-10T11:40")
        jdbc.update(
            """UPDATE flight_activity SET flight_status = 'DIVERTED',
                      actual_destination_airport_id = (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'CDG')
                WHERE activity_id = ?""", diverted
        )
        // A planned onward flight still turns this landing into a transit, but is not a flown flight itself.
        number("XX6", "KRK", "FRA", "2021-06-10T10:00", "2021-06-10T11:40")
        number("XX7", "FRA", "CDG", "2021-06-10T12:00", "2021-06-10T13:10", FlightStatus.PLANNED)

        val overview = countries.overviewFlights(userId).second
        assertEquals(
            listOf(
                "XX1 2021-01-10 2021-01-10 FRA-KRK EXACT_INSTANT false",
                "XX2 2021-02-10 2021-02-10 FRA-KRK EXACT_INSTANT false",
                "XX3 2021-03-10 2021-03-10 FRA-KRK EXACT_INSTANT false",
                "XX4 2021-04-10 2021-04-11 FRA-KRK EXACT_INSTANT false",
                "XX5 2021-05-10 2021-05-10 KRK-CDG EXACT_INSTANT true",
                "XX6 2021-06-10 2021-06-10 KRK-FRA EXACT_INSTANT false",
            ),
            overview.flights.sortedBy { it.flightNumber }.map {
                "${it.flightNumber} ${it.scheduledDepartureDate} ${it.departureDate} ${it.origin?.iata}-${it.destination?.iata} ${it.timePrecision} ${it.diverted}"
            },
        )
        val expectedLandings = listOf(
            "XX1 2021-01-10 true", "XX2 2021-02-11 true", "XX3 2021-03-09 true",
            "XX4 2021-04-11 true", "XX5 2021-05-10 true", "XX6 2021-06-10 false",
        )
        listOf(overview.landings, countries.flightLandings(userId)).forEach { landings ->
            assertEquals(expectedLandings, landings.sortedBy { it.flightNumber }.map { "${it.flightNumber} ${it.arrivedOn} ${it.counted}" })
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_airport_contacts_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

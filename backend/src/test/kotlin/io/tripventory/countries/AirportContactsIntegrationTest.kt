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
        val selected = countries.airportContacts(userId, "en", page = 0, size = 1, preferredUnitId = germany.unitId)
        assertEquals(listOf(germany), selected.items)
        assertEquals(page.totalCount, selected.totalCount)
        val absent = countries.airportContacts(userId, "en", page = 0, size = 1,
            preferredUnitId = UUID.fromString("00000000-0000-4000-8000-000000000001"))
        assertEquals(page.items.take(1), absent.items)
        assertEquals(page.totalCount, absent.totalCount)
    }

    @Test
    fun `a page size outside the limit is rejected`() {
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            countries.airportContacts(userId, "en", page = 0, size = 0)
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

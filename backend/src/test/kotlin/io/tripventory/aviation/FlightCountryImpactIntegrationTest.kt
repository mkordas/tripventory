package io.tripventory.aviation

import io.tripventory.aviation.application.FlightCountryImpactService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
import java.util.UUID

/**
 * TV-101: why a country counts, what adding a flight would change (including countries it removes), the per-landing
 * override and flight removal. The local profile provides KRK (Poland), FRA (Germany) and CDG (France).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FlightCountryImpactIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var impact: FlightCountryImpactService
    @Autowired private lateinit var extras: FlightExtrasService
    @Autowired private lateinit var flightSelection: io.tripventory.aviation.application.FlightSelectionService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    private fun command(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED, number: String = "XX100") =
        ManualFlightCommand(UUID.randomUUID(), number, origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status)

    private fun fly(origin: String, destination: String, dep: String, arr: String, number: String = "XX100") =
        flights.create(userId, command(origin, destination, dep, arr, number = number)).activity!!.id

    private fun visited(iso2: String) = countries.progress(userId, "en").countries.single { it.isoAlpha2 == iso2 }.visited

    @Test
    fun `selected landing matches bulk classification with unrelated history and an onward flight`() {
        val inbound = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", "LH1363")
        val onward = fly("FRA", "CDG", "2020-05-01T12:40", "2020-05-01T14:00", "LH1028")
        val unrelated = fly("CDG", "KRK", "2020-06-02T08:10", "2020-06-02T10:20", "AF1878")
        val all = countries.flightLandings(userId).associateBy { it.flightId }

        assertEquals(all.getValue(inbound), impact.landing(userId, inbound))
        assertEquals(all.getValue(onward), impact.landing(userId, onward))
        assertEquals(all.getValue(unrelated), impact.landing(userId, unrelated))
        assertFalse(all.getValue(inbound).counted, "Do not lose the non-selected onward departure when projecting Frankfurt")
        assertEquals(180L, all.getValue(inbound).stayMinutes)
        assertNull(impact.landing(UUID.randomUUID(), inbound))
        assertNull(impact.landing(userId, UUID.randomUUID()))
    }

    @Test
    fun `a counted country is explained by the landing behind it`() {
        val id = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", "LH1363")
        val reasons = impact.reasons(userId, "en")
        val germany = reasons.single { r -> r.flights.any { it.flightId == id } }
        assertEquals("LH1363", germany.flights.single().flightNumber)
        assertEquals("KRK", germany.flights.single().originIata)
        assertEquals("FRA", germany.flights.single().destinationIata)
        assertTrue(germany.flights.single().counted)
    }

    @Test
    fun `country reasons keep each counted landing and its flight details`() {
        val first = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", "LH1363")
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T09:40", "LH1362")
        val second = fly("KRK", "FRA", "2020-05-05T08:00", "2020-05-05T09:40", "LH1363")

        val germanyId = countries.progress(userId, "en").countries.single { it.isoAlpha2 == "DE" }.geoEntityId
        val reason = impact.reasons(userId, "en").single { it.countryId == germanyId }
        assertEquals(setOf(first, second), reason.flights.map { it.flightId }.toSet())
        assertTrue(reason.flights.all { it.counted && it.originIata == "KRK" && it.destinationIata == "FRA" })
        assertFalse(reason.otherSources)
    }

    @Test
    fun `previewing a flight shows the country it adds and writes nothing`() {
        val before = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId)
        val result = impact.preview(userId, command("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40"), "en")
        assertEquals(listOf("Germany"), result.gained.map { it.name })
        assertTrue(result.lost.isEmpty())
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
        assertFalse(visited("DE"))
    }

    @Test
    fun `a new onward flight that shortens the stay is reported as a loss with its cause`() {
        val arriving = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", "LH1363")
        assertTrue(visited("DE"))
        // Leaves Frankfurt 3 h after landing, below the 6 h limit: Germany becomes transit.
        val result = impact.preview(userId, command("FRA", "CDG", "2020-05-01T12:40", "2020-05-01T14:10"), "en")
        assertEquals(listOf("Germany"), result.lost.map { it.name })
        val cause = result.lost.single().causes.single()
        assertEquals(arriving, cause.flightId)
        assertEquals(180L, cause.stayMinutes)
        assertEquals(360, result.transitThresholdMinutes)
        assertEquals(listOf("France"), result.gained.map { it.name })
        assertTrue(visited("DE"), "the preview must not change the real count")
    }

    @Test
    fun `keeping a country counting overrides the transit rule and survives the new flight`() {
        val arriving = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        extras.setStayOverride(userId, arriving, "COUNT")
        fly("FRA", "CDG", "2020-05-01T12:40", "2020-05-01T14:10")
        assertTrue(visited("DE"))
        assertEquals("COUNT", impact.landing(userId, arriving)!!.overrideMode)
        extras.setStayOverride(userId, arriving, "AUTO")
        assertFalse(visited("DE"))
        assertNull(impact.landing(userId, arriving)!!.overrideMode)
    }

    @Test
    fun `a long stay can be forced to transit`() {
        val arriving = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        assertTrue(visited("DE"))
        extras.setStayOverride(userId, arriving, "TRANSIT")
        assertFalse(visited("DE"))
        assertFalse(impact.landing(userId, arriving)!!.counted)
    }

    @Test
    fun `a preview that cannot be added explains why instead of failing`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val result = impact.preview(userId, command("KRK", "FRA", "2020-05-01T08:30", "2020-05-01T10:00"), "en")
        assertNotNull(result.problem)
        assertTrue(result.gained.isEmpty() && result.lost.isEmpty())
    }

    @Test
    fun `removing a flight takes its country with it and a second removal is not found`() {
        val id = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        assertTrue(visited("DE"))
        extras.remove(userId, id)
        assertFalse(visited("DE"))
        assertThrows(NotFoundException::class.java) { extras.remove(userId, id) }
    }

    @Test
    fun `booking codes are normalised validated and clearable`() {
        val id = fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        assertEquals("ABC123", extras.setBookingCode(userId, id, " abc123 "))
        assertEquals("ABC123", extras.bookingCode(userId, id))
        assertThrows(IllegalArgumentException::class.java) { extras.setBookingCode(userId, id, "no") }
        assertNull(extras.setBookingCode(userId, id, ""))
        assertNull(extras.bookingCode(userId, id))
        assertThrows(NotFoundException::class.java) { extras.bookingCode(userId, UUID.randomUUID()) }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_impact_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    private fun flyDated(origin: String, destination: String, dep: String, arr: String = dep, number: String? = null) = flights.create(
        userId,
        ManualFlightCommand(
            UUID.randomUUID(), number, origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), FlightStatus.COMPLETED,
            io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY
        )
    ).id

    private fun landingOf(id: UUID) = countries.flightLandings(userId).single { it.flightId == id }

    @Test
    fun `date-only flights are listed apart from timed flights, newest first, and vanish when soft-deleted`() {
        val older = flyDated("KRK", "FRA", "2018-05-02", number = "LH1")
        val newer = flyDated("FRA", "KRK", "2019-08-14")

        val listed = flightSelection.listDateOnly(userId)
        assertEquals(listOf(newer, older), listed.map { it.id })
        assertNull(listed.first().flightNumber, "an unknown number stays unknown")
        assertEquals("2019-08-14", listed.first().departureDate.toString())
        assertTrue(flightSelection.list(userId).isEmpty(), "the timed list never carries date-only rows")

        extras.remove(userId, older)
        assertEquals(listOf(newer), flightSelection.listDateOnly(userId).map { it.id })
    }

    @Test
    fun `a date-only flight counts its country without any invented time`() {
        val id = flyDated("KRK", "FRA", "2019-08-14")

        val landing = landingOf(id)
        assertEquals("FRA", landing.destinationIata)
        assertEquals("2019-08-14", landing.arrivedOn)
        assertTrue(landing.counted)
        assertNull(landing.stayMinutes, "no stay length is guessed without clock times")
        assertEquals("", landing.flightNumber)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM activity WHERE id = ? AND occupied_start_at IS NOT NULL", Int::class.java, id))
        assertEquals(
            0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE activity_id = ? AND (scheduled_departure_at IS NOT NULL OR scheduled_arrival_local IS NOT NULL)", Int::class.java, id)
        )
    }

    @Test
    fun `a same-day onward date-only departure from the same airport is transit, the next day is a stay`() {
        val sameDay = flyDated("KRK", "FRA", "2019-08-14")
        flyDated("FRA", "CDG", "2019-08-14")
        assertFalse(landingOf(sameDay).counted)

        val nextDay = flyDated("KRK", "FRA", "2019-09-01")
        flyDated("FRA", "CDG", "2019-09-02")
        assertTrue(landingOf(nextDay).counted)
    }

    @Test
    fun `the user can override a date-only landing with COUNT`() {
        val arriving = flyDated("KRK", "FRA", "2019-08-14")
        flyDated("FRA", "CDG", "2019-08-14")
        assertFalse(landingOf(arriving).counted)

        extras.setStayOverride(userId, arriving, "COUNT")

        assertTrue(landingOf(arriving).counted)
    }

    @Test
    fun `date-only flights stay out of the timed flight list and overlap checks`() {
        flyDated("KRK", "FRA", "2019-08-14")
        fly("KRK", "FRA", "2019-08-14T08:00", "2019-08-14T09:40")

        assertEquals(1, flights.let { jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ? AND time_precision = 'EXACT_INSTANT'", Int::class.java, userId) })
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
    }
}

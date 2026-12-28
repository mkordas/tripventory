package io.tripventory.dashboard

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.dashboard.application.TravelFingerprintService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The fingerprint is a projection of the canonical country history, never a second count of it. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class TravelFingerprintIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var stats: OverviewStatsService
    @Autowired private lateinit var fingerprint: TravelFingerprintService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var catalogue: CountryCatalogService

    private val userId: UUID = UUID.fromString("77777777-6666-4666-8666-666666666601")
    private val otherId: UUID = UUID.fromString("77777777-6666-4666-8666-666666666602")

    @BeforeEach
    fun reset() {
        for (id in listOf(userId, otherId)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
            jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", id)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", id)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", id)
            jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", id)
            jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", id)
        }
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) {
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "LO331", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status))
    }

    private fun visitFrankfurt(precision: VisitDatePrecision, day: LocalDate? = null) {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Frankfurt'", UUID::class.java)!!
        visits.create(userId, CreateVisitCommand(city, precision, day, day, UUID.randomUUID()))
    }

    private fun assertSameCountriesAsOverview() {
        val overview = stats.stats(userId, "UTC", null, "en").countries.map { it.geoEntityId.toString() to it.visits }
        val layers = fingerprint.read(userId, "en").countries.map { it.geoEntityId to it.visits }
        assertEquals(overview.size, layers.size)
        assertEquals(overview.toMap(), layers.toMap())
    }

    @Test
    fun `milestones are the steps of the territory ladder and nothing else`() {
        jdbc.update("INSERT INTO user_country_counting_options(user_id, allow_manual_country_marking) VALUES (?, TRUE)", userId)
        for ((index, name) in listOf("Portugal", "Spain", "Italy", "Greece", "Norway").withIndex()) {
            val country = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' AND canonical_name = ?", UUID::class.java, name)!!
            val day = LocalDate.of(2021, 1 + index, 1)
            visits.create(userId, CreateVisitCommand(country, VisitDatePrecision.EXACT_DAY, day, day, UUID.randomUUID()))
        }
        assertEquals(listOf(null, null, null, null, 5), fingerprint.read(userId, "en").countries.map { it.milestone })
    }

    @Test
    fun `layers are the counted countries once each in order of the first visit`() {
        fly("FRA", "KRK", "2020-06-01T08:00", "2020-06-01T09:40")
        fly("KRK", "CDG", "2021-07-01T08:00", "2021-07-01T10:30")
        fly("CDG", "KRK", "2021-07-09T08:00", "2021-07-09T10:30")
        // A visit without any flight takes part exactly like the others.
        visitFrankfurt(VisitDatePrecision.EXACT_DAY, LocalDate.of(2018, 8, 3))

        val result = fingerprint.read(userId, "en")
        assertEquals(listOf("DE", "PL", "FR"), result.countries.map { it.isoAlpha2 })
        assertEquals(listOf("2018-08-03", "2020-06-01", "2021-07-01"), result.countries.map { it.firstFrom })
        assertEquals(result.countries.map { it.firstFrom }, result.countries.map { it.firstUntil })
        assertTrue(result.countries.all { it.orderCertain }, "$result")
        assertEquals(listOf("EU", "EU", "EU"), result.countries.map { it.continent })
        assertEquals(listOf("DEU", "POL", "FRA"), result.countries.map { it.mapKey ?: it.isoAlpha3 })
        assertSameCountriesAsOverview()
    }

    @Test
    fun `an unknown date is reported as unknown and removes certainty`() {
        fly("KRK", "CDG", "2021-07-01T08:00", "2021-07-01T10:30")
        visitFrankfurt(VisitDatePrecision.UNKNOWN)

        val result = fingerprint.read(userId, "en")
        val germany = result.countries.first { it.isoAlpha2 == "DE" }
        assertEquals("DE", result.countries.first().isoAlpha2)
        assertEquals(null, germany.firstFrom)
        assertEquals(null, germany.firstUntil)
        assertTrue(result.countries.none { it.orderCertain })
        assertSameCountriesAsOverview()
    }

    @Test
    fun `planned journeys add nothing and an empty history stays empty`() {
        assertTrue(fingerprint.read(userId, "en").countries.isEmpty())
        fly("KRK", "FRA", "2090-07-01T08:00", "2090-07-01T10:30", FlightStatus.PLANNED)
        assertTrue(fingerprint.read(userId, "en").countries.isEmpty())
    }

    @Test
    fun `counting choices change the version and the layers, history changes only the layers`() {
        fly("KRK", "CDG", "2021-07-01T08:00", "2021-07-01T10:30")
        val before = fingerprint.read(userId, "en")
        fly("CDG", "FRA", "2021-07-04T08:00", "2021-07-04T10:30")
        val grown = fingerprint.read(userId, "en")
        assertEquals(before.countingVersion, grown.countingVersion)
        assertEquals(before.countries.map { it.geoEntityId }, grown.countries.map { it.geoEntityId }.take(before.countries.size))

        catalogue.updateIncludedCategories(userId, emptySet(), null, "en")
        val none = fingerprint.read(userId, "en")
        assertNotEquals(grown.countingVersion, none.countingVersion)
        assertTrue(none.countries.isEmpty())
        assertSameCountriesAsOverview()
    }

    @Test
    fun `another account sees none of it`() {
        fly("KRK", "CDG", "2021-07-01T08:00", "2021-07-01T10:30")
        assertFalse(fingerprint.read(userId, "en").countries.isEmpty())
        assertTrue(fingerprint.read(otherId, "en").countries.isEmpty())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_travel_fingerprint_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.aviation

import io.tripventory.aviation.application.DiscoveryPromptService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.intelligence.DiscoveryPromptKind
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class DiscoveryPromptIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var prompts: DiscoveryPromptService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var roadTrips: RoadTripService

    private val userId: UUID = UUID.fromString("a6a6a6a6-a6a6-46a6-86a6-a6a6a6a6a601")
    private val otherUserId: UUID = UUID.fromString("a6a6a6a6-a6a6-46a6-86a6-a6a6a6a6a602")
    private val en = LanguagePreferences.fromAcceptLanguage("en")

    @BeforeEach
    fun reset() {
        listOf(userId, otherUserId).forEach { uid ->
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
            jdbc.update("DELETE FROM discovery_prompt_dismissal WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
    }

    private fun flight(uid: UUID, from: String, to: String, dep: String, arr: String, number: String? = null, precision: FlightTimePrecision = FlightTimePrecision.EXACT_INSTANT) =
        manualFlights.create(
            uid,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = number,
                originIata = from,
                destinationIata = to,
                departure = ManualFlightMoment(dep),
                arrival = ManualFlightMoment(arr),
                status = FlightStatus.COMPLETED,
                timePrecision = precision
            )
        )

    @Test
    fun `asks about a borderline layover and keeps the answer a dismissal only`() {
        val first = flight(userId, "KRK", "FRA", "2025-04-12T08:00", "2025-04-12T09:40", "LO401")
        val second = flight(userId, "FRA", "KRK", "2025-04-12T17:00", "2025-04-12T18:40", "LO402")

        val open = prompts.prompts(userId, en)
        val layover = open.prompts.single { it.kind == DiscoveryPromptKind.BORDERLINE_LAYOVER }
        assertEquals(first.id.toString(), layover.flightId)
        assertEquals(second.id.toString(), layover.nextFlightId)
        assertEquals("FRA", layover.args[0])
        assertEquals(0, open.dismissedCount)

        prompts.dismiss(userId, layover.key)
        val afterDismiss = prompts.prompts(userId, en)
        assertTrue(afterDismiss.prompts.none { it.key == layover.key })
        assertEquals(1, afterDismiss.dismissedCount)
        // The flights themselves are untouched and the other user never sees this state.
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
        assertTrue(prompts.prompts(otherUserId, en).prompts.isEmpty())
    }

    @Test
    fun `a stay the user already decided is not asked again`() {
        val first = flight(userId, "KRK", "FRA", "2025-04-12T08:00", "2025-04-12T09:40", "LO401")
        flight(userId, "FRA", "KRK", "2025-04-12T17:00", "2025-04-12T18:40", "LO402")
        jdbc.update("INSERT INTO flight_country_stay_override(activity_id, user_id, mode) VALUES (?, ?, 'COUNT')", first.id, userId)
        // Catalogue sights near the stay may still be suggested; the connection question itself must be gone.
        assertTrue(prompts.prompts(userId, en).prompts.none { it.kind == DiscoveryPromptKind.BORDERLINE_LAYOVER })
    }

    @Test
    fun `same day date-only connection is asked without inventing a time`() {
        flight(userId, "KRK", "FRA", "2025-04-12", "2025-04-12", precision = FlightTimePrecision.DATE_ONLY)
        flight(userId, "FRA", "CDG", "2025-04-12", "2025-04-12", precision = FlightTimePrecision.DATE_ONLY)
        val kinds = prompts.prompts(userId, en).prompts.map { it.kind }
        assertEquals(listOf(DiscoveryPromptKind.DATE_ONLY_LAYOVER), kinds)
    }

    @Test
    fun `open jaw airports in one region are asked about the overland gap`() {
        flight(userId, "KRK", "CDG", "2025-04-12T08:00", "2025-04-12T10:10", "LO501")
        flight(userId, "FRA", "KRK", "2025-04-14T10:00", "2025-04-14T11:40", "LO502")
        // The 2-day stay near CDG may also surface catalogue wonders; this test is about the overland gap only.
        val gaps = prompts.prompts(userId, en).prompts.filter { it.kind == DiscoveryPromptKind.OPEN_JAW_GAP }
        assertEquals(listOf("CDG", "FRA"), gaps.single().args.take(2))
    }

    @Test
    fun `an open jaw prompt links only a unique airport trip with the same stops`() {
        flight(userId, "KRK", "CDG", "2025-04-12T08:00", "2025-04-12T10:10", "LO501")
        flight(userId, "FRA", "KRK", "2025-04-14T10:00", "2025-04-14T11:40", "LO502")
        fun airportId(iata: String) = jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?", UUID::class.java, iata
        ) ?: error("Missing airport $iata")
        val paris = airportId("CDG")
        val frankfurt = airportId("FRA")
        val city = jdbc.queryForObject(
            "SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Paris'", UUID::class.java
        ) ?: error("Missing Paris city")

        roadTrips.createHistorical(
            userId, null, null, null,
            listOf(HistoricalCityStopInput(paris), HistoricalCityStopInput(city), HistoricalCityStopInput(frankfurt)), null, TravelMode.CAR
        )
        assertTrue(prompts.prompts(userId, en).prompts.single { it.kind == DiscoveryPromptKind.OPEN_JAW_GAP }.roadTripId == null)
        // Keep the mixed trip: it must neither match alone nor make the exact airport pair ambiguous.

        val trip = roadTrips.createHistorical(
            userId, null, null, null,
            listOf(HistoricalCityStopInput(paris), HistoricalCityStopInput(frankfurt)), null, TravelMode.CAR
        )
        assertEquals(
            trip.id.toString(),
            prompts.prompts(userId, en).prompts.single { it.kind == DiscoveryPromptKind.OPEN_JAW_GAP }.roadTripId
        )

        roadTrips.createHistorical(
            userId, null, null, null,
            listOf(HistoricalCityStopInput(paris), HistoricalCityStopInput(frankfurt)), null, TravelMode.CAR
        )
        assertTrue(prompts.prompts(userId, en).prompts.single { it.kind == DiscoveryPromptKind.OPEN_JAW_GAP }.roadTripId == null)
    }

    @Test
    fun `the search distance steps from 100 to 500 km and is clamped`() {
        flight(userId, "KRK", "FRA", "2025-04-12T08:00", "2025-04-12T09:40", "LO401")
        flight(userId, "FRA", "KRK", "2025-04-12T17:00", "2025-04-12T18:40", "LO402")
        val first = prompts.prompts(userId, en)
        assertEquals(100, first.radiusKm)
        assertEquals(200, first.nextRadiusKm)
        val widest = prompts.prompts(userId, en, requestedRadiusKm = 9_999)
        assertEquals(500, widest.radiusKm)
        assertEquals(null, widest.nextRadiusKm)
        assertEquals(100, prompts.prompts(userId, en, requestedRadiusKm = -5).radiusKm)
        assertEquals(300, prompts.prompts(userId, en, requestedRadiusKm = 349).radiusKm)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_discovery_prompt_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

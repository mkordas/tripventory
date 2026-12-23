package io.tripventory.aviation

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.timeline.application.LogbookService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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

/**
 * TV-1141: MONTH and YEAR historical flight persistence, readback, correction, soft-delete/restore,
 * airport contacts vs explicit country credit, CSV import recognition, and Logbook projection.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class HistoricalFlightPrecisionIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var selection: FlightSelectionService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var extras: FlightExtrasService
    @Autowired private lateinit var trash: ActivityTrashService
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var csvImport: FlightCsvImportService
    @Autowired private lateinit var logbook: LogbookService
    @Autowired private lateinit var journey: io.tripventory.aviation.application.LiveFlightJourneyService

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM csv_import_row WHERE batch_id IN (SELECT id FROM csv_import_batch WHERE user_id = ?)", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    @Test
    fun `refining a year without a diversion persists the month and leaves destination provenance absent`() {
        val flight = manualFlights.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = null,
                originIata = "KRK",
                destinationIata = "FRA",
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.YEAR,
                departureSpanStart = "2024-01-01",
                departureSpanEnd = "2024-12-31",
            )
        ).dateOnly!!
        val original = selection.listDateOnly(userId).single()
        corrections.correct(
            userId,
            flight.id,
            FlightCorrectionCommand(
                expectedVersion = original.rowVersion,
                timePrecision = FlightTimePrecision.MONTH,
                departureSpanStart = "2024-03-01",
                departureSpanEnd = "2024-03-31",
            )
        )
        val updated = selection.listDateOnly(userId).single()
        assertEquals(FlightTimePrecision.MONTH, updated.timePrecision)
        assertEquals(LocalDate.of(2024, 3, 1), updated.departureSpanStart)
        assertEquals(LocalDate.of(2024, 3, 31), updated.departureSpanEnd)
        assertNull(updated.departureDate)
        assertNull(updated.arrivalDate)
        assertNull(updated.actualDestinationIata)
        assertEquals(original.rowVersion + 1, updated.rowVersion)
        val persisted = jdbc.queryForMap(
            """SELECT f.actual_destination_airport_id, f.actual_destination_source,
                      a.occupied_start_at, a.occupied_end_at
                 FROM flight_activity f JOIN activity a ON a.id = f.activity_id
                WHERE f.activity_id = ? AND f.user_id = ?""",
            flight.id, userId,
        )
        assertNull(persisted["actual_destination_airport_id"])
        assertNull(persisted["actual_destination_source"])
        assertNull(persisted["occupied_start_at"])
        assertNull(persisted["occupied_end_at"])
    }

    @Test
    fun `month and year flights persist, round-trip, edit, soft-delete, restore, and respect explicit country credit`() {
        val monthFlight = manualFlights.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = null,
                originIata = "KRK",
                destinationIata = "FRA",
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.MONTH,
                departureSpanStart = "2024-03-01",
                departureSpanEnd = "2024-03-31",
            )
        ).dateOnly!!

        val yearFlight = manualFlights.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO3912",
                originIata = "KRK",
                destinationIata = "CDG",
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.YEAR,
                carrierCode = "LO",
                departureSpanStart = "2024-01-01",
                departureSpanEnd = "2024-12-31",
            )
        ).dateOnly!!

        val listed = selection.listDateOnly(userId)
        assertEquals(2, listed.size)
        val listedMonth = listed.first { it.id == monthFlight.id }
        val listedYear = listed.first { it.id == yearFlight.id }
        assertEquals(FlightTimePrecision.MONTH, listedMonth.timePrecision)
        assertNull(listedMonth.departureDate)
        assertNull(listedMonth.arrivalDate)
        assertEquals(LocalDate.of(2024, 3, 1), listedMonth.departureSpanStart)
        assertEquals(LocalDate.of(2024, 3, 31), listedMonth.departureSpanEnd)
        assertEquals(FlightTimePrecision.YEAR, listedYear.timePrecision)
        assertNull(listedYear.departureDate)
        assertEquals(LocalDate.of(2024, 1, 1), listedYear.departureSpanStart)
        assertEquals(LocalDate.of(2024, 12, 31), listedYear.departureSpanEnd)

        // Coarse arrivals count their airports, never countries without explicit stay confirmation.
        val landingsBefore = countries.flightLandings(userId).associateBy { it.flightId }
        assertFalse(landingsBefore.getValue(monthFlight.id).counted)
        assertEquals("2024-03", landingsBefore.getValue(monthFlight.id).arrivedOn)
        assertFalse(landingsBefore.getValue(yearFlight.id).counted)
        assertEquals("2024", landingsBefore.getValue(yearFlight.id).arrivedOn)

        val (_, overview) = countries.overviewFlights(userId)
        assertEquals(2, overview.flights.size)
        assertTrue(overview.flights.any { it.timePrecision == "MONTH" && it.departureSpanStart == LocalDate.of(2024, 3, 1) })
        assertTrue(overview.flights.any { it.timePrecision == "YEAR" && it.departureSpanStart == LocalDate.of(2024, 1, 1) })

        // Explicit COUNT override credits Germany; explicit TRANSIT keeps France excluded.
        extras.setStayOverride(userId, monthFlight.id, "COUNT")
        extras.setStayOverride(userId, yearFlight.id, "TRANSIT")
        val landingsAfter = countries.flightLandings(userId).associateBy { it.flightId }
        assertTrue(landingsAfter.getValue(monthFlight.id).counted)
        assertFalse(landingsAfter.getValue(yearFlight.id).counted)

        // Edit MONTH -> YEAR with diversion; verify rowVersion increments and span updates.
        corrections.correct(
            userId,
            monthFlight.id,
            FlightCorrectionCommand(
                expectedVersion = listedMonth.rowVersion,
                status = FlightStatus.DIVERTED,
                actualDestinationIata = "CDG",
                timePrecision = FlightTimePrecision.YEAR,
                departureSpanStart = "2023-01-01",
                departureSpanEnd = "2023-12-31",
                flightNumber = "LH1365",
            )
        )
        val edited = selection.listDateOnly(userId).first { it.id == monthFlight.id }
        assertEquals(FlightTimePrecision.YEAR, edited.timePrecision)
        assertEquals(FlightStatus.DIVERTED, edited.status)
        assertEquals("CDG", edited.actualDestinationIata)
        assertEquals("LH1365", edited.flightNumber)
        assertEquals(LocalDate.of(2023, 1, 1), edited.departureSpanStart)
        val replay = journey.getJourney(userId, monthFlight.id, download = true, identify = true)
        assertEquals("DIVERTED", replay.status)
        assertEquals("FRA", replay.destination?.iataCode)
        assertEquals("CDG", replay.actualDestination?.iataCode)
        assertNull(replay.scheduledDepartureUtc)
        assertNull(replay.providerCode)
        assertTrue(replay.replayAvailable)

        // Logbook exposes precision without fabricating exact-day strings.
        val page = logbook.page(userId, 20, null, null)
        assertTrue(page.entries.any { it.activityId == yearFlight.id && it.datePrecision == "YEAR" })

        // Soft-delete removes from active list; restore brings it back.
        extras.remove(userId, yearFlight.id)
        assertEquals(1, selection.listDateOnly(userId).size)
        trash.restore(userId, yearFlight.id)
        assertEquals(2, selection.listDateOnly(userId).size)
    }

    @Test
    fun `openflights csv import recognizes unambiguous YYYY-MM and YYYY without coercing ambiguous inputs`() {
        val csv = """
            Date,From,To,Flight_Number
            2024-03,KRK,FRA,
            2024,KRK,CDG,LO3912
            03/2024,KRK,FRA,
        """.trimIndent()
        val preview = csvImport.preview(userId, csv)
        assertEquals("READY", preview.rows[0].state)
        assertEquals("MONTH", preview.rows[0].timePrecision)
        assertEquals("2024-03", preview.rows[0].departureLocal)
        assertNull(preview.rows[0].arrivalLocal)

        assertEquals("READY", preview.rows[1].state)
        assertEquals("YEAR", preview.rows[1].timePrecision)
        assertEquals("2024", preview.rows[1].departureLocal)
        assertNull(preview.rows[1].arrivalLocal)

        assertEquals("INVALID", preview.rows[2].state)

        csvImport.commit(userId, preview.batchId)
        val stored = selection.listDateOnly(userId)
        assertEquals(2, stored.size)
        assertTrue(stored.any { it.timePrecision == FlightTimePrecision.MONTH && it.departureSpanStart == LocalDate.of(2024, 3, 1) })
        assertTrue(stored.any { it.timePrecision == FlightTimePrecision.YEAR && it.departureSpanStart == LocalDate.of(2024, 1, 1) })
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_historical_precision_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

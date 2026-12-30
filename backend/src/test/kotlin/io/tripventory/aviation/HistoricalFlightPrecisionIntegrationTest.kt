package io.tripventory.aviation

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.dashboard.application.TravelAnalyticsReadService
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsItemKind
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.collections.application.CollectionService
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.domain.VisitDatePrecision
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
import org.junit.jupiter.api.Assertions.assertThrows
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
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var objectMapper: tools.jackson.databind.ObjectMapper
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var selection: FlightSelectionService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var extras: FlightExtrasService
    @Autowired private lateinit var trash: ActivityTrashService
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var csvImport: FlightCsvImportService
    @Autowired private lateinit var logbook: LogbookService
    @Autowired private lateinit var journey: io.tripventory.aviation.application.LiveFlightJourneyService
    @Autowired private lateinit var analytics: TravelAnalyticsReadService
    @Autowired private lateinit var overviewStats: OverviewStatsService
    @Autowired private lateinit var collections: CollectionService
    @Autowired private lateinit var visits: VisitEpisodeService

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
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
    }

    @Test
    fun `Overview reads only landing lineage while the full landing keeps both endpoint labels`() {
        val flight = manualFlights.create(userId, ManualFlightCommand(UUID.randomUUID(), "LH1363", "KRK", "FRA",
            ManualFlightMoment("2023-02-01T22:30"), ManualFlightMoment("2023-02-02T00:10"), FlightStatus.COMPLETED)).id
        fun uuidArguments(value: Any?): List<UUID> = when (value) {
            is UUID -> listOf(value)
            is Array<*> -> value.flatMap(::uuidArguments)
            else -> emptyList()
        }
        fun lineageIds(): Set<UUID> = org.mockito.Mockito.mockingDetails(jdbc).invocations
            .filter { (it.arguments.firstOrNull() as? String)?.contains("identifier_type = 'IATA_LINEAGE'") == true &&
                it.method.name.startsWith("query") }
            .flatMap { uuidArguments(it.rawArguments) }.toSet()
        org.mockito.Mockito.clearInvocations(jdbc)
        val overview = countries.overviewFlights(userId).second
        val row = overview.flights.single()
        val origin = requireNotNull(row.originAirportId)
        val destination = requireNotNull(row.destinationAirportId)
        assertEquals(setOf(origin.toString(), destination.toString()), overview.footprintAirportIds)
        assertEquals(setOf(destination), lineageIds())
        assertEquals("", overview.landings.single().originIata)
        assertEquals("FRA", overview.landings.single().destinationIata)
        assertEquals("2023-02-02", overview.landings.single().arrivedOn)
        org.mockito.Mockito.clearInvocations(jdbc)
        val selected = requireNotNull(countries.flightLanding(userId, flight))
        assertEquals(setOf(origin, destination), lineageIds())
        assertEquals("KRK", selected.originIata)
        assertEquals("FRA", selected.destinationIata)
        assertEquals(overview.landings.single().arrivedOn, selected.arrivedOn)
    }

    @Test
    fun `period analytics and existing country and overview readers share authoritative historical facts`() {
        fun precise(origin: String, destination: String, dep: String, arr: String, precision: FlightTimePrecision, owner: UUID = userId) =
            manualFlights.create(owner, ManualFlightCommand(UUID.randomUUID(), if (precision == FlightTimePrecision.EXACT_INSTANT) "LH1363" else null, origin, destination,
                ManualFlightMoment(dep), ManualFlightMoment(arr), FlightStatus.COMPLETED, precision)).id
        val dateOnly = precise("KRK", "FRA", "2023-02-01", "2023-02-01", FlightTimePrecision.DATE_ONLY)
        val transit = precise("FRA", "KRK", "2023-02-02", "2023-02-02", FlightTimePrecision.DATE_ONLY)
        extras.setStayOverride(userId, transit, "TRANSIT")
        fun coarse(destination: String, precision: FlightTimePrecision, from: String, to: String) = manualFlights.create(userId,
            ManualFlightCommand(UUID.randomUUID(), null, "KRK", destination, status = FlightStatus.COMPLETED,
                timePrecision = precision, departureSpanStart = from, departureSpanEnd = to)).id
        val month = coarse("CDG", FlightTimePrecision.MONTH, "2023-03-01", "2023-03-31")
        val year = coarse("FRA", FlightTimePrecision.YEAR, "2023-01-01", "2023-12-31")
        extras.setStayOverride(userId, month, "COUNT")
        extras.setStayOverride(userId, year, "TRANSIT")
        val newYear = precise("KRK", "FRA", "2023-12-31T23:00", "2024-01-01T01:00", FlightTimePrecision.EXACT_INSTANT)
        // Analytics reads the same canonical facts without the date-specific IATA
        // labels used by Overview's country airport lists.
        fun lineageQueries() = org.mockito.Mockito.mockingDetails(jdbc).invocations.count {
            (it.arguments.firstOrNull() as? String)?.contains("identifier_type = 'IATA_LINEAGE'") == true &&
                it.method.name.startsWith("query")
        }
        org.mockito.Mockito.clearInvocations(jdbc)
        val (overviewOptions, fullFlights) = countries.overviewFlights(userId)
        assertTrue(lineageQueries() > 0, "Overview keeps the historical landing-label query")
        org.mockito.Mockito.clearInvocations(jdbc)
        val (analyticsOptions, leanFlights) = countries.analyticsFlights(userId)
        assertEquals(0, lineageQueries(), "Analytics skips only the unused historical labels")
        assertEquals(overviewOptions, analyticsOptions)
        assertEquals(fullFlights.flights.associateBy { it.flightId }, leanFlights.flights.associateBy { it.flightId })
        assertEquals(fullFlights.footprintAirportIds, leanFlights.footprintAirportIds)
        assertEquals(fullFlights.contacts, leanFlights.contacts)
        assertEquals(fullFlights.landings.map { it.copy(originIata = "", destinationIata = "") }.associateBy { it.flightId },
            leanFlights.landings.associateBy { it.flightId })
        val period = AnalyticsPeriod.Year(2023)
        org.mockito.Mockito.clearInvocations(jdbc)
        val summary = analytics.summary(userId, period, false, "Pacific/Kiritimati")
        assertEquals(0, lineageQueries(), "The real summary uses the lean read")

        assertEquals(summary, analytics.summary(userId, period, false, "Pacific/Pago_Pago"))
        assertEquals(5, summary.flights.count)
        assertEquals(2, summary.flights.dateOnly)
        assertEquals(1, summary.flights.monthOnly)
        assertEquals(1, summary.flights.yearOnly)
        assertEquals(4, summary.flights.minutesCoverage.missingCount)
        val march = analytics.summary(userId, AnalyticsPeriod.Month(2023, 3), false, "UTC")
        assertEquals(1, march.flights.count)
        assertEquals(1, march.flights.possible)
        val firstPage = analytics.items(userId, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, null, 2, "en")
        val rest = analytics.items(userId, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, firstPage.nextCursor, 3, "en")
        assertEquals(setOf(dateOnly, transit, month, year, newYear).map { it.toString() }.toSet(), (firstPage.items + rest.items).mapNotNull { it.activityId }.toSet())
        assertNull(rest.nextCursor)
        val overview = overviewStats.stats(userId, "Pacific/Pago_Pago", 2023, "en")
        assertEquals(summary.flights.count, overview.flights)
        assertEquals(summary.flights.distanceKm, Math.round(overview.distanceKm))
        assertEquals(1, overview.yearOnlyFlights)
        assertEquals(4, overview.monthly.sumOf { it.flights }, "Unknown month is not January")
        assertEquals(overview.flights, overviewStats.stats(userId, "Pacific/Kiritimati", 2023, "en", studioFlightCalendar = true).flights)
        val nextYear = analytics.summary(userId, AnalyticsPeriod.Year(2024), false, "UTC")
        assertEquals(0, nextYear.flights.count)
        assertEquals(1, nextYear.kinds.single { it.kind == "AIRPORT" }.inPeriod, "New Year arrival belongs to its local arrival year")
        assertEquals(nextYear.kinds.single { it.kind == "AIRPORT" }.inPeriod, overviewStats.stats(userId, "UTC", 2024, "en").airports)
        fun lifetimeCountries() = analytics.summary(userId, AnalyticsPeriod.Lifetime, false, "UTC").kinds.single { it.kind == "COUNTRY" }.inPeriod
        assertEquals(countries.visitedCount(userId), lifetimeCountries())
        assertEquals(2, lifetimeCountries(), "Only counted German and French arrivals; no takeoff country")
        extras.remove(userId, year)
        assertEquals(4, analytics.summary(userId, period, false, "UTC").flights.count)
        trash.restore(userId, year)
        assertEquals(5, analytics.summary(userId, period, false, "UTC").flights.count)
        fun queries() = org.mockito.Mockito.mockingDetails(jdbc).invocations.count {
            it.arguments.firstOrNull() is String && (it.method.name.startsWith("query") || it.method.name == "execute")
        }
        org.mockito.Mockito.clearInvocations(jdbc)
        analytics.summary(userId, AnalyticsPeriod.Lifetime, false, "UTC")
        val lifetimeQueries = queries()
        org.mockito.Mockito.clearInvocations(jdbc)
        analytics.summary(userId, period, true, "UTC")
        assertTrue(lifetimeQueries > 0)
        assertEquals(lifetimeQueries, queries(), "Years and comparisons add no SQL reads")
        val controller = io.tripventory.dashboard.api.TravelAnalyticsController(analytics,
            object : io.tripventory.identity.CurrentUserProvider { override fun requireUserId() = userId }, objectMapper)
        val initial = controller.summary(2023, null, null, null, null, false, "UTC", null)
        val tag = checkNotNull(initial.headers.eTag)
        assertEquals(200, initial.statusCode.value())
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(checkNotNull(initial.body)).joinToString("") { "%02x".format(it) }
        assertEquals("\"$hash\"", tag)
        assertEquals(304, controller.summary(2023, null, null, null, null, false, "UTC", tag).statusCode.value())

        val included = countries.progress(userId, "en").categoryProgress.filter { it.included }.map { it.code }.toSet()
        countries.updateIncludedCategories(userId, included, null, "en", allowManualCountryMarking = true)
        val manualCountry = checkNotNull(jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'ES'", UUID::class.java))
        visits.create(userId, CreateVisitCommand(manualCountry, VisitDatePrecision.UNKNOWN))
        assertEquals(3, lifetimeCountries())
        countries.updateIncludedCategories(userId, included, null, "en", allowManualCountryMarking = false)
        assertEquals(2, lifetimeCountries())
        assertEquals(countries.visitedCount(userId), lifetimeCountries())
        assertThrows(IllegalArgumentException::class.java) {
            analytics.items(userId, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, firstPage.nextCursor, 2, "en")
        }
        countries.updateIncludedCategories(userId, emptySet(), null, "en")
        assertEquals(0, lifetimeCountries())
        assertEquals(0, overviewStats.stats(userId, "UTC", 2023, "en").visitedCountries)
        countries.updateIncludedCategories(userId, included, null, "en")

        // The member-specific source must match the existing collection reader on the exact edition.
        val unescoMember = jdbc.queryForList("""SELECT cm.geo_entity_id FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
            JOIN geo_entity e ON e.id = cm.geo_entity_id WHERE c.system_code = 'WORLD_UNESCO' AND cm.removed_at IS NULL
            AND e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
            AND (SELECT count(*) FROM geo_entity_relationship r JOIN territorial_unit_detail u ON u.geo_entity_id = r.parent_geo_entity_id
                 WHERE r.child_geo_entity_id = e.id) <= 1 ORDER BY cm.geo_entity_id LIMIT 1""", UUID::class.java).single()
        visits.create(userId, CreateVisitCommand(checkNotNull(unescoMember), VisitDatePrecision.EXACT_DAY, LocalDate.of(2022, 1, 1), LocalDate.of(2022, 1, 1)))
        val lifetime = analytics.summary(userId, AnalyticsPeriod.Lifetime, false, "UTC")
        val sets = collections.list(userId).associateBy { it.systemCode }
        assertEquals(sets.getValue("WORLD_UNESCO").visitedCount, lifetime.kinds.single { it.kind == "UNESCO" }.inPeriod)
        assertEquals(sets["TOP_1000_SIGHTS"]?.visitedCount ?: 0, lifetime.kinds.single { it.kind == "SIGHT" }.inPeriod)
        assertTrue(lifetime.kinds.single { it.kind == "UNESCO" }.inPeriod > 0)

        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        try {
            val foreign = precise("KRK", "CDG", "2023-02-02", "2023-02-02", FlightTimePrecision.DATE_ONLY, other)
            assertFalse(analytics.items(userId, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, null, 100, "en").items.any { it.activityId == foreign.toString() })
            assertEquals(1, analytics.summary(other, period, false, "UTC").flights.count)
        } finally {
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", other)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", other)
            jdbc.update("DELETE FROM app_user WHERE id = ?", other)
        }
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
        val divertedAnalytics = analytics.items(userId, AnalyticsPeriod.Year(2023), AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL, null, 30, "en")
            .items.single { it.activityId == monthFlight.id.toString() }
        assertEquals("CDG", divertedAnalytics.destinationIata)
        assertEquals(true, divertedAnalytics.diverted)
        val (_, fullDiverted) = countries.overviewFlights(userId)
        val (_, leanDiverted) = countries.analyticsFlights(userId)
        assertEquals(fullDiverted.flights.associateBy { it.flightId }, leanDiverted.flights.associateBy { it.flightId })
        assertEquals(fullDiverted.landings.map { it.copy(originIata = "", destinationIata = "") }.associateBy { it.flightId },
            leanDiverted.landings.associateBy { it.flightId })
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

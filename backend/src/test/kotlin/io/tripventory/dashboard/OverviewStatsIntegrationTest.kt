package io.tripventory.dashboard

import io.tripventory.backend.TripventoryApplication
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryReasonsService
import io.tripventory.shared.domain.StatisticsCoverageState
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import java.time.LocalDate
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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Overview strip figures: all time by default, one calendar year on request. Uses the local profile airports KRK, FRA, CDG. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class OverviewStatsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var stats: OverviewStatsService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var countryCatalog: CountryCatalogService
    @Autowired private lateinit var countryRepository: io.tripventory.countries.application.CountryCatalogRepository
    @Autowired private lateinit var reasons: CountryReasonsService

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, number: String) {
        flights.create(
            userId,
            ManualFlightCommand(UUID.randomUUID(), number, origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), FlightStatus.COMPLETED)
        )
    }

    @Test
    fun `all time and a single year are counted separately`() {
        fly("KRK", "FRA", "2019-05-01T08:00", "2019-05-01T09:40", "LH1363")
        fly("FRA", "KRK", "2020-06-01T08:00", "2020-06-01T09:40", "LO380")
        fly("KRK", "CDG", "2020-07-01T08:00", "2020-07-01T10:30", "LO331")

        val all = stats.stats(userId, "UTC", null, "en")
        assertEquals(3, all.flights)
        assertEquals(listOf(2020, 2019), all.availableYears)
        assertEquals(3, all.airports)
        assertEquals(2, all.airlines)
        assertTrue(all.distanceKm > 1000.0)
        assertEquals(12, all.monthly.size)
        assertEquals(all.flights, all.monthly.sumOf { it.flights })
        assertEquals(12, stats.stats(userId, "UTC", 2020, "en").monthly.size)
        assertTrue(all.longestFlight != null && all.topAirport != null && all.topRoute != null)
        // Countries come rarest first: estimates never decrease along the list, unknown ones last.
        val visitors = all.countries.map { it.annualVisitors ?: Long.MAX_VALUE }
        assertEquals(visitors.sorted(), visitors)
        assertTrue(all.minutesInAir > 0)
        assertTrue(all.worldPercent > 0.0 && all.totalCountries > 100)

        val y2020 = stats.stats(userId, "UTC", 2020, "en")
        assertEquals(2, y2020.flights)
        assertTrue(y2020.visitedCountries <= all.visitedCountries)
        assertEquals(0, stats.stats(userId, "UTC", 2018, "en").flights)
    }

    @Test
    fun `a day range counts only what lies wholly inside it`() {
        fly("KRK", "FRA", "2019-05-01T08:00", "2019-05-01T09:40", "LH1363")
        fly("KRK", "CDG", "2020-07-01T08:00", "2020-07-01T10:30", "LO331")

        val july = stats.stats(userId, "UTC", null, "en", from = "2020-07-01", to = "2020-07-31")
        assertEquals("2020-07-01" to "2020-07-31", july.from to july.to)
        assertEquals(1, july.flights)
        assertEquals(2, july.airports)
        assertEquals(listOf(2020, 2019), july.availableYears)
        assertEquals(0, stats.stats(userId, "UTC", null, "en", from = "2020-07-02", to = "2020-07-31").flights)
        assertFailsWith<IllegalArgumentException> { stats.stats(userId, "UTC", null, "en", from = "2020-07-01") }
        assertFailsWith<IllegalArgumentException> { stats.stats(userId, "UTC", 2020, "en", from = "2020-07-01", to = "2020-07-31") }
    }

    @Test
    fun `opt in phase timing observes the same Overview response without affecting it`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", "LH1363")
        fly("FRA", "KRK", "2020-06-01T08:00", "2020-06-01T09:40", "LO380")
        val expected = stats.stats(userId, "UTC", null, "en")
        val phases = mutableListOf<Pair<String, Long>>()
        val measured = stats.stats(userId, "UTC", null, "en", phaseObserver = { name, nanos -> phases.add(name to nanos) })
        assertEquals(expected, measured)
        assertEquals(listOf("flight-read", "non-flight-sources", "flight-summary", "country-catalog"), phases.map { it.first })
        assertTrue(phases.all { it.second >= 0 })
    }

    @Test
    fun `date only flights keep air time partial or unknown instead of zero`() {
        fly("KRK", "FRA", "2021-05-01T08:00", "2021-05-01T09:40", "LH1363")
        flights.create(
            userId,
            ManualFlightCommand(
                UUID.randomUUID(), "LO332", "FRA", "KRK",
                ManualFlightMoment("2022-06-01"), ManualFlightMoment("2022-06-01"),
                FlightStatus.COMPLETED, timePrecision = FlightTimePrecision.DATE_ONLY
            )
        )

        val all = stats.stats(userId, "UTC", null, "en")
        assertEquals(2, all.flights)
        assertEquals(100L, all.minutesInAir)
        assertEquals(StatisticsCoverageState.PARTIAL, all.timeInAirCoverage.state)
        assertEquals(1, all.timeInAirCoverage.missingInputs)
        assertEquals(StatisticsCoverageState.COMPLETE, all.distanceCoverage.state)

        val dateOnlyYear = stats.stats(userId, "UTC", 2022, "en")
        assertEquals(1, dateOnlyYear.flights)
        assertEquals(0L, dateOnlyYear.minutesInAir)
        assertEquals(StatisticsCoverageState.UNKNOWN, dateOnlyYear.timeInAirCoverage.state)
        assertEquals(1, dateOnlyYear.timeInAirCoverage.missingInputs)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `MappaMundi preserves exact days for legacy and story visits`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val day = LocalDate.of(2018, 8, 3)
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.EXACT_DAY, day, day, UUID.randomUUID()))
        for (semantics in listOf("UNSPECIFIED", "WINDOW")) {
            assertEquals(1, jdbc.update("UPDATE visit_episode SET date_semantics = ? WHERE user_id = ?", semantics, userId))
            val country = stats.stats(userId, "UTC", null, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }
            assertEquals(io.tripventory.shared.mappamundi.MappaMundiTotals(1, 1, 1, 1, 1, 2018, "EU"), country.mappa)
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `MappaMundi needs explicit stop dates and never stretches trip fallback dates into presence`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val activity = UUID.randomUUID()
        val trip = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'CAR_TRIP', 'COMPLETED')", activity, userId)
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, capture_mode, status, starts_on, ends_on)
               VALUES (?, ?, ?, 'Synthetic route', 'HISTORICAL_CITIES', 'COMPLETED', DATE '2019-12-31', DATE '2020-06-05')""",
            trip, userId, activity
        )
        jdbc.update(
            """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id, arrival_on, departure_on)
               VALUES (?, ?, ?, 0, ?, NULL, NULL), (?, ?, ?, 1, ?, DATE '2020-06-01', DATE '2020-06-03')""",
            UUID.randomUUID(), trip, userId, city, UUID.randomUUID(), trip, userId, city
        )
        val entry = stats.stats(userId, "UTC", null, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }
        assertEquals(io.tripventory.shared.mappamundi.MappaMundiTotals(2, 1, 1, 3, 1, 2020, "EU"), entry.mappa)
        assertEquals(1, entry.visits, "The uncertain trip-level fallback cannot establish a second independent stay")
        assertTrue(entry.visitsAtLeast)
        assertTrue(stats.stats(userId, "UTC", 2019, "en").countries.none { it.isoAlpha2 == COUNTRY_ISO })
        val dated = stats.stats(userId, "UTC", 2020, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }
        assertEquals(1, dated.visits)
        assertEquals(null, dated.mappa)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `MappaMundi counts a recollection window as a visit but only a duration proves days`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val day = LocalDate.of(2018, 8, 3)
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.DATE_RANGE, day, day.plusDays(2), UUID.randomUUID(),
            dateSemantics = io.tripventory.visits.domain.VisitDateSemantics.WINDOW))
        fun totals() = stats.stats(userId, "UTC", null, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }.mappa
        val window = io.tripventory.shared.mappamundi.MappaMundiTotals(1, 1, 0, 0, 1, 2018, "EU")
        assertEquals(window, totals())
        assertEquals(1, jdbc.update("UPDATE visit_episode SET date_semantics = 'DURATION' WHERE user_id = ?", userId))
        assertEquals(window.copy(knownLengths = 1, days = 3), totals())
    }

    @Test
    fun `MappaMundi keeps unknowns separate and counts distinct discoveries from the existing footprint`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val day = LocalDate.of(2018, 8, 3)
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.DATE_RANGE, day, day.plusDays(2), UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.UNKNOWN, stayGroupId = UUID.randomUUID()))
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T10:30", "LH1363")
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T10:30", "LH1364")
        val country = stats.stats(userId, "UTC", null, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }
        assertEquals(io.tripventory.shared.mappamundi.MappaMundiTotals(3, 2, 2, 6, 2, 2018, "EU"), country.mappa)
        assertTrue(stats.stats(userId, "UTC", 2018, "en").countries.all { it.mappa == null })
    }

    @Test
    fun `Mappa cannot add a rejected manual source to a country with valid city and airport evidence`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val countryId = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", UUID::class.java, COUNTRY_ISO)!!
        val categories = countryCatalog.progress(userId, "en").categoryProgress.filter { it.included }.map { it.code }.toSet()
        fun allow(value: Boolean) = countryCatalog.updateIncludedCategories(userId, categories, null, "en", allowManualCountryMarking = value)
        allow(true)
        val day = LocalDate.of(2018, 8, 3)
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.EXACT_DAY, day, day, UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(countryId, VisitDatePrecision.EXACT_DAY, day.minusYears(1), day.minusYears(1), UUID.randomUUID()))
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T10:30", "LH1363")
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T10:30", "LH1364")
        fun entry() = stats.stats(userId, "UTC", null, "en").countries.single { it.geoEntityId == countryId }
        val before = requireNotNull(entry().mappa)
        assertEquals(3, before.episodes)
        assertEquals(2017, before.firstYear)
        assertEquals(2, before.discoveries, "The repeated airport endpoint and city each contribute once")
        allow(false)
        val after = entry()
        val afterTotals = requireNotNull(after.mappa)
        assertEquals(2, afterTotals.episodes)
        assertEquals(2018, afterTotals.firstYear)
        assertEquals(2, afterTotals.discoveries)
        assertEquals(2, after.visits)
        assertEquals(null, stats.stats(userId, "UTC", 2020, "en").countries.single { it.geoEntityId == countryId }.mappa)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `Mappa stay duration never mixes actual and scheduled clocks across confirmed flights`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T10:30", "LH1363")
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T10:30", "LH1364")
        fun flightId(number: String) = jdbc.queryForObject(
            "SELECT activity_id FROM flight_activity WHERE user_id = ? AND flight_number = ?", UUID::class.java, userId, number)!!
        val inbound = flightId("LH1363")
        val onward = flightId("LH1364")
        fun arrivalOnly(id: UUID) = jdbc.update("""UPDATE flight_activity SET
            actual_departure_local=NULL, actual_departure_zone=NULL, actual_departure_offset=NULL,
            actual_departure_at=NULL, actual_departure_source=NULL,
            actual_arrival_source='USER_LIVE_LANDED' WHERE activity_id=?""", id)
        fun scheduleOnly(id: UUID) = jdbc.update("""UPDATE flight_activity SET
            actual_departure_local=NULL, actual_departure_zone=NULL, actual_departure_offset=NULL,
            actual_departure_at=NULL, actual_departure_source=NULL,
            actual_arrival_local=NULL, actual_arrival_zone=NULL, actual_arrival_offset=NULL,
            actual_arrival_at=NULL, actual_arrival_source=NULL WHERE activity_id=?""", id)
        fun knownEnd() = countryCatalog.overviewFlights(userId).second.let { read ->
            assertTrue(read.landings.single { it.flightId == inbound }.counted)
            read.knownStayEnds[inbound]
        }
        fun germany() = stats.stats(userId, "UTC", null, "en").countries.single { it.isoAlpha2 == COUNTRY_ISO }
        val end = LocalDate.of(2020, 5, 3)
        assertEquals(end, knownEnd())
        assertEquals(3, requireNotNull(germany().mappa).days)
        // The database permits legacy actual instants with missing local civil clocks.
        // Never use the scheduled local day as a measured actual endpoint.
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_arrival_local=NULL WHERE activity_id=?", inbound))
        assertEquals(null, knownEnd())
        val missingArrival = requireNotNull(germany().mappa)
        assertEquals(1, missingArrival.episodes)
        assertEquals(0, missingArrival.knownLengths)
        assertEquals(0, missingArrival.days)
        assertEquals(1, germany().visits)
        // This synthetic manual fixture originally has actual local clock equal to schedule.
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_arrival_local=scheduled_arrival_local WHERE activity_id=?", inbound))
        assertEquals(end, knownEnd())
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_departure_local=NULL WHERE activity_id=?", onward))
        assertEquals(null, knownEnd())
        assertEquals(0, requireNotNull(germany().mappa).days)
        assertEquals(1, germany().visits)
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_departure_local=scheduled_departure_local WHERE activity_id=?", onward))
        assertEquals(end, knownEnd())
        assertEquals(1, arrivalOnly(inbound))
        // Actual arrival and actual onward departure still prove the same interval.
        assertEquals(end, knownEnd())
        assertEquals(1, arrivalOnly(onward))
        assertEquals(null, knownEnd(), "An actual arrival and a scheduled onward departure cannot measure a stay")
        val mixed = requireNotNull(germany().mappa)
        assertEquals(1, mixed.episodes)
        assertEquals(1, mixed.visits)
        assertEquals(0, mixed.knownLengths)
        assertEquals(0, mixed.days)
        assertEquals(1, germany().visits, "The canonical confirmed country credit is independent of dwell evidence")
        assertEquals(1, scheduleOnly(inbound))
        assertEquals(null, knownEnd(), "Two nominally scheduled endpoints are insufficient if the onward pair is mixed")
        assertEquals(1, scheduleOnly(onward))
        assertEquals(end, knownEnd(), "Both completed schedule-only pairs preserve the existing coherent estimate")
        assertEquals(3, requireNotNull(germany().mappa).days)
        // Symmetric malformed records can contain orphan actual-local dates without
        // actual instants. Those dates must not leak into a schedule-only dwell interval.
        assertEquals(1, jdbc.update("""UPDATE flight_activity SET actual_arrival_local=scheduled_arrival_local + INTERVAL '1 day'
            WHERE activity_id=?""", inbound))
        assertEquals(null, knownEnd())
        val orphanArrival = requireNotNull(germany().mappa)
        assertEquals(0, orphanArrival.knownLengths)
        assertEquals(0, orphanArrival.days)
        assertEquals(1, germany().visits)
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_arrival_local=NULL WHERE activity_id=?", inbound))
        assertEquals(end, knownEnd())
        assertEquals(1, jdbc.update("""UPDATE flight_activity SET actual_departure_local=scheduled_departure_local + INTERVAL '1 day'
            WHERE activity_id=?""", onward))
        assertEquals(null, knownEnd())
        val orphanDeparture = requireNotNull(germany().mappa)
        assertEquals(0, orphanDeparture.knownLengths)
        assertEquals(0, orphanDeparture.days)
        assertEquals(1, germany().visits)
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_departure_local=NULL WHERE activity_id=?", onward))
        assertEquals(end, knownEnd())
        assertEquals(3, requireNotNull(germany().mappa).days)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `planned onward with the same clock as another completed flight cannot prove measured days`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T10:30", "LH1363")
        fly("FRA", "KRK", "2020-05-03T08:00", "2020-05-03T10:30", "LH1364")
        fly("FRA", "CDG", "2020-05-04T08:00", "2020-05-04T10:30", "LH1041")
        val inbound = jdbc.queryForObject("SELECT activity_id FROM flight_activity WHERE user_id = ? AND flight_number = 'LH1363'", UUID::class.java, userId)!!
        val outbound = jdbc.query("SELECT activity_id FROM flight_activity WHERE user_id = ? AND flight_number IN ('LH1364', 'LH1041') ORDER BY activity_id::text",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId)
        val (planned, completed) = outbound
        // Explicit synthetic legacy tie, never a relaxation of the public flight validator.
        jdbc.update("""UPDATE flight_activity planned SET flight_status = 'PLANNED',
            scheduled_departure_at = COALESCE(completed.actual_departure_at, completed.scheduled_departure_at),
            scheduled_departure_local = COALESCE(completed.actual_departure_local, completed.scheduled_departure_local),
            scheduled_arrival_at = COALESCE(completed.actual_arrival_at, completed.scheduled_arrival_at),
            scheduled_arrival_local = COALESCE(completed.actual_arrival_local, completed.scheduled_arrival_local),
            actual_departure_at = NULL, actual_departure_local = NULL,
            actual_departure_zone = NULL, actual_departure_offset = NULL,
            actual_arrival_at = NULL, actual_arrival_local = NULL,
            actual_arrival_zone = NULL, actual_arrival_offset = NULL
            FROM flight_activity completed WHERE planned.activity_id = ? AND completed.activity_id = ?""".trimIndent(),
            planned, completed)
        val plannedDecision = countryCatalog.overviewFlights(userId).second
        assertTrue(plannedDecision.landings.single { it.flightId == inbound }.counted)
        assertTrue(inbound !in plannedDecision.knownStayEnds, "A planned first onward does not prove a stay duration")
        jdbc.update("UPDATE flight_activity SET flight_status = 'CANCELLED' WHERE activity_id = ?", planned)
        val measured = countryCatalog.overviewFlights(userId).second
        assertTrue(inbound in measured.knownStayEnds, "Removing planned tie restores completed-flight duration evidence")
        assertTrue(countryCatalog.overviewFlights(userId, includeMeasuredStays = false).second.knownStayEnds.isEmpty())
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `unknown diverted destination retains departure context without inventing a country or route`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T10:30", "LH1363")
        fly("FRA", "CDG", "2020-05-03T08:00", "2020-05-03T10:30", "LH1041")
        val inbound = jdbc.queryForObject("SELECT activity_id FROM flight_activity WHERE user_id = ? AND flight_number = 'LH1363'", UUID::class.java, userId)!!
        val diverted = jdbc.queryForObject("SELECT activity_id FROM flight_activity WHERE user_id = ? AND flight_number = 'LH1041'", UUID::class.java, userId)!!
        assertEquals(1, jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED', actual_destination_airport_id = NULL WHERE activity_id = ?", diverted))
        jdbc.update("INSERT INTO flight_country_stay_override(activity_id, user_id, mode) VALUES (?, ?, 'COUNT')", diverted, userId)
        val flightOverview = countryCatalog.overviewFlights(userId).second
        assertEquals(listOf(inbound), flightOverview.landings.map { it.flightId })
        assertEquals(LocalDate.of(2020, 5, 3), flightOverview.knownStayEnds[inbound])
        val unknown = flightOverview.flights.single { it.flightId == diverted }
        assertEquals("FRA", unknown.origin?.iata)
        assertEquals("LH", unknown.carrier)
        assertEquals(null, unknown.destination)
        assertTrue(unknown.departure != null && unknown.arrival != null)
        assertEquals(2, flightOverview.footprintAirportIds.size)
        val contacts = countryRepository.findAirportContacts(userId, countryCatalog.overviewFlights(userId).first.transitThresholdMinutes)
            .filter { it.segmentId == diverted }
        assertEquals(listOf(io.tripventory.countries.application.AirportContactRole.DEPARTURE), contacts.map { it.role })
        assertEquals(listOf("FRA"), contacts.map { it.airportIata })

        val measured = stats.stats(userId, "UTC", null, "en")
        assertEquals(2, measured.flights)
        assertEquals(2, measured.airports)
        assertEquals(1, measured.airlines)
        assertEquals(StatisticsCoverageState.PARTIAL, measured.distanceCoverage.state)
        assertEquals(1, measured.distanceCoverage.missingInputs)
        assertEquals(StatisticsCoverageState.COMPLETE, measured.timeInAirCoverage.state)
        assertTrue(measured.countries.none { it.isoAlpha2 == "FR" })

        // Once the real endpoint becomes known, credit that airport and its country,
        // never the original scheduled destination.
        val krk = flightOverview.flights.single { it.flightId == inbound }.origin!!.id
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_destination_airport_id = ? WHERE activity_id = ?", krk, diverted))
        val resolved = countryCatalog.overviewFlights(userId).second
        assertEquals("KRK", resolved.flights.single { it.flightId == diverted }.destination?.iata)
        assertEquals("PL", resolved.landings.single { it.flightId == diverted }.countryIsoAlpha2)
        assertEquals(StatisticsCoverageState.COMPLETE, stats.stats(userId, "UTC", null, "en").distanceCoverage.state)
        assertEquals(1, jdbc.update("UPDATE flight_activity SET actual_destination_airport_id = NULL WHERE activity_id = ?", diverted))

        // A provider can report a diversion without actual times. The schedule of the
        // airport not reached cannot stand in for the actual flown duration.
        assertEquals(1, jdbc.update("""UPDATE flight_activity SET
            actual_departure_at = NULL, actual_departure_local = NULL,
            actual_departure_zone = NULL, actual_departure_offset = NULL, actual_departure_source = NULL,
            actual_arrival_at = NULL, actual_arrival_local = NULL,
            actual_arrival_zone = NULL, actual_arrival_offset = NULL, actual_arrival_source = NULL
            WHERE activity_id = ?""".trimIndent(), diverted))
        val noClock = countryCatalog.overviewFlights(userId).second
        assertEquals(null, noClock.knownStayEnds[inbound])
        val untimed = noClock.flights.single { it.flightId == diverted }
        assertEquals(null, untimed.departure)
        assertEquals(null, untimed.arrival)
        assertEquals(null, untimed.destination)
        val partial = stats.stats(userId, "UTC", null, "en")
        assertEquals(2, partial.flights)
        assertEquals(StatisticsCoverageState.PARTIAL, partial.timeInAirCoverage.state)
        assertEquals(1, partial.timeInAirCoverage.missingInputs)
        assertEquals(150L, partial.minutesInAir)
        assertTrue(partial.countries.none { it.isoAlpha2 == "FR" })
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `date only flight assigns recorded arrival date to country rather than departure year`() {
        val flight = flights.create(userId, ManualFlightCommand(
            UUID.randomUUID(), "LH1363", "KRK", "FRA",
            ManualFlightMoment("2020-12-31"), ManualFlightMoment("2021-01-01"),
            FlightStatus.COMPLETED, timePrecision = FlightTimePrecision.DATE_ONLY
        ))
        val overview = countryCatalog.overviewFlights(userId).second
        assertEquals("2021-01-01", overview.landings.single { it.flightId == flight.id }.arrivedOn)
        assertEquals(LocalDate.of(2020, 12, 31), overview.flights.single { it.flightId == flight.id }.departureDate)
        assertEquals(listOf(2021, 2020), stats.stats(userId, "UTC", null, "en").availableYears)
        assertEquals(1, stats.stats(userId, "UTC", 2020, "en").flights)
        assertTrue(stats.stats(userId, "UTC", 2020, "en").countries.none { it.isoAlpha2 == "DE" })
        val arrival = stats.stats(userId, "UTC", 2021, "en")
        assertEquals(0, arrival.flights)
        assertTrue(arrival.countries.any { it.isoAlpha2 == "DE" })
    }

    @Test
    fun `a dated city visit counts its country in that year and is explained as a visit, not a flight`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val country = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", UUID::class.java, COUNTRY_ISO)!!
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.EXACT_DAY, LocalDate.of(2018, 8, 3), LocalDate.of(2018, 8, 3), UUID.randomUUID()))

        val y2018 = stats.stats(userId, "UTC", 2018, "en")
        assertTrue(2018 in y2018.availableYears)
        val entry = y2018.countries.first { it.geoEntityId == country }
        assertEquals(1, entry.visits)
        assertTrue(stats.stats(userId, "UTC", 2019, "en").countries.none { it.geoEntityId == country })
        assertTrue(stats.stats(userId, "UTC", null, "en").countries.any { it.geoEntityId == country })

        val reason = reasons.reasons(userId, "en").first { it.countryId == country }
        assertTrue(reason.flights.isEmpty())
        assertEquals(1, reason.visits.size)
        assertEquals("2018-08-03", reason.visits.single().occurredOn)
        assertEquals(false, reason.otherSources)
    }

    @Test
    fun `through a year is cumulative and leaves undated visits to all time`() {
        val city = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, CITY)!!
        val germany = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", UUID::class.java, COUNTRY_ISO)!!
        val france = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'FR'", UUID::class.java)!!
        fly("KRK", "CDG", "2019-05-01T08:00", "2019-05-01T10:30", "LO331")
        fly("CDG", "KRK", "2021-06-01T08:00", "2021-06-01T10:30", "LO332")
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.UNKNOWN, stayGroupId = UUID.randomUUID()))

        val before = stats.stats(userId, "UTC", null, "en", through = 2018)
        assertEquals(2018, before.through)
        assertEquals(0, before.flights)
        assertEquals(0, before.visitedCountries)

        // 2020 has nothing of its own, yet the 2019 flight and France still show: the figures are cumulative.
        val through2020 = stats.stats(userId, "UTC", null, "en", through = 2020)
        assertEquals(1, through2020.flights)
        assertEquals(12, through2020.monthly.size)
        // The last visit shown is the latest one up to 2020, not a later one.
        assertEquals("2019-05-01", through2020.countries.first { it.geoEntityId == france }.lastVisitedOn)
        assertTrue(through2020.countries.none { it.geoEntityId == germany })
        assertEquals(0, stats.stats(userId, "UTC", 2020, "en").flights)

        val through2021 = stats.stats(userId, "UTC", null, "en", through = 2021)
        assertEquals(2, through2021.flights)
        assertTrue(through2021.visitedCountries >= through2020.visitedCountries)
        // The undated Frankfurt visit belongs to "all time" only.
        assertTrue(through2021.countries.none { it.geoEntityId == germany })
        assertTrue(stats.stats(userId, "UTC", null, "en").countries.any { it.geoEntityId == germany })

        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.EXACT_DAY, LocalDate.of(2021, 2, 3),
            LocalDate.of(2021, 2, 3), UUID.randomUUID()))
        val germanyLifetime = stats.stats(userId, "UTC", null, "en").countries.first { it.geoEntityId == germany }
        assertEquals(1, germanyLifetime.visits, "Undated evidence cannot establish a second independent stay")
        assertTrue(germanyLifetime.visitsAtLeast)
        assertEquals(1, stats.stats(userId, "UTC", 2021, "en").countries.first { it.geoEntityId == germany }.visits)
        assertEquals(1, stats.stats(userId, "UTC", null, "en", through = 2021).countries.first { it.geoEntityId == germany }.visits)

        // A later city visit must not leak into the earlier Era's country date.
        visits.create(userId, CreateVisitCommand(city, VisitDatePrecision.EXACT_DAY, LocalDate.of(2023, 5, 5),
            LocalDate.of(2023, 5, 5), UUID.randomUUID()))
        val earlierEra = stats.stats(userId, "UTC", null, "en", through = 2021)
        assertEquals("2021-02-03", earlierEra.countries.first { it.geoEntityId == germany }.lastVisitedOn)
        assertEquals("2023-05-05", stats.stats(userId, "UTC", null, "en").countries.first { it.geoEntityId == germany }.lastVisitedOn)
        assertEquals(through2021.totalCountries, earlierEra.totalCountries)

        assertFailsWith<IllegalArgumentException> { stats.stats(userId, "UTC", 2020, "en", through = 2020) }
    }

    @Test
    fun `Overview agrees with the catalogue when categories replace a country or are all disabled`() {
        fly("KRK", "CDG", "2019-05-01T08:00", "2019-05-01T10:30", "LO331")
        val definitions = countryCatalog.progress(userId, "en").categoryProgress.filter { it.included }.map { it.code }
        val alsoConstituents = definitions.toSet() + "UK_CONSTITUENT_COUNTRY"
        val catalogue = countryCatalog.updateIncludedCategories(userId, alsoConstituents, null, "en")
        val eligible = catalogue.countries.filter { it.counts(alsoConstituents) }
        val overview = stats.stats(userId, "UTC", null, "en")

        assertTrue(eligible.any { it.mapKey == "ENGLAND" })
        assertTrue(eligible.any { it.isoAlpha2 == "FR" && it.visited })
        assertTrue(eligible.none { it.mapKey == "GBR" })
        assertEquals(eligible.size, overview.totalCountries)
        assertEquals(eligible.filter { it.visited }.map { it.geoEntityId }.toSet(), overview.countries.map { it.geoEntityId }.toSet())

        countryCatalog.updateIncludedCategories(userId, emptySet(), null, "en")
        val disabled = stats.stats(userId, "UTC", null, "en")
        assertEquals(0, disabled.totalCountries)
        assertTrue(disabled.countries.isEmpty())
    }

    @Test
    fun `Overview keeps the country denominator with no visible visits`() {
        val empty = stats.stats(userId, "UTC", null, "en")
        assertTrue(empty.totalCountries > 0)
        assertEquals(0, empty.visitedCountries)
        assertTrue(empty.countries.isEmpty())
        assertEquals(0.0, empty.worldPercent)

        val untouchedYear = stats.stats(userId, "UTC", 2018, "en")
        assertEquals(empty.totalCountries, untouchedYear.totalCountries)
        assertTrue(untouchedYear.countries.isEmpty())

        fly("KRK", "CDG", "2019-05-01T08:00", "2019-05-01T10:30", "LO331")
        assertTrue(stats.stats(userId, "UTC", 2019, "en").countries.any { it.isoAlpha2 == "FR" })

        val categories = setOf("UK_CONSTITUENT_COUNTRY")
        val catalogue = countryCatalog.updateIncludedCategories(userId, categories, null, "en")
        val eligible = catalogue.countries.filter { it.counts(categories) }
        assertTrue(eligible.any { it.mapKey == "ENGLAND" })
        assertTrue(eligible.none { it.isoAlpha2 == "FR" })

        val excludedCountry = stats.stats(userId, "UTC", 2019, "en")
        assertEquals(1, excludedCountry.flights)
        assertEquals(eligible.size, excludedCountry.totalCountries)
        assertEquals(0, excludedCountry.visitedCountries)
        assertTrue(excludedCountry.countries.isEmpty())
    }

    companion object {
        private const val CITY = "Frankfurt"
        private const val COUNTRY_ISO = "DE"

        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_overview_stats_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

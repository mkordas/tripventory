package io.tripventory.dashboard

import io.tripventory.backend.TripventoryApplication
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.dashboard.application.TravelAnalyticsFactsLoader
import io.tripventory.countries.application.CountryCatalogService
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
import kotlin.test.assertNull

import io.tripventory.dashboard.application.TravelAnalyticsReadService
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.analytics.*
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import tools.jackson.databind.ObjectMapper

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false", "tripventory.local.user-id=66666666-6666-4666-8666-666666666666"])
@ActiveProfiles("local")
class TravelAnalyticsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var stats: OverviewStatsService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var countryCatalog: CountryCatalogService
    @Autowired private lateinit var loader: TravelAnalyticsFactsLoader
    @Autowired private lateinit var analytics: TravelAnalyticsReadService
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var worldSets: io.tripventory.sets.application.WorldSetCatalogLoader
    @Autowired private lateinit var progress: CollectionProgressReader
    @Autowired private lateinit var mapper: ObjectMapper
    @LocalServerPort private var port: Int = 0
    private val http = HttpClient.newHttpClient()
    private val year = AnalyticsPeriod.Year(2023)
    private val lifetime = AnalyticsPeriod.Lifetime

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

    private fun get(path: String, etag: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/dashboard/analytics$path"))
        if (etag != null) request.header("If-None-Match", etag)
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun day(from: String, to: String, date: String, owner: UUID = userId) = flights.create(owner,
        ManualFlightCommand(UUID.randomUUID(), "LO123", from, to, ManualFlightMoment(date), ManualFlightMoment(date),
            FlightStatus.COMPLETED, FlightTimePrecision.DATE_ONLY)).id

    private fun count(kind: String, period: AnalyticsPeriod = lifetime) =
        analytics.summary(userId, period, false, "UTC").kinds.single { it.kind == kind }.inPeriod

    private fun rows(kind: AnalyticsItemKind, cursor: String? = null, limit: Int = 30) =
        analytics.items(userId, lifetime, kind, AnalyticsStatus.ALL, cursor, limit, "en")

    @Test
    fun countryPagesKeepEvidenceAndCursorScopeWithoutMaterializingFlights() {
        day("KRK", "FRA", "2022-12-03")
        day("FRA", "CDG", "2023-03-12")
        val full = loader.loadSnapshot(userId)
        val lean = loader.loadSnapshot(userId, countriesOnly = true)
        assertEquals(full.preferencesVersion, lean.preferencesVersion)
        assertEquals(full.facts.evidence.filter { it.kind == AnalyticsKind.COUNTRY }, lean.facts.evidence)
        assertEquals(2, full.facts.flights.size)
        assertEquals(0, lean.facts.flights.size)
        for (period in listOf(lifetime, year, AnalyticsPeriod.Month(2023, 3))) {
            for (status in AnalyticsStatus.entries) {
                assertEquals(TravelAnalytics.items(full.facts, period, AnalyticsItemKind.COUNTRY, status),
                    TravelAnalytics.items(lean.facts, period, AnalyticsItemKind.COUNTRY, status))
            }
        }
    }

    @Test
    fun dateOnlyAndCoarseSegmentsStayInTheirRecordedPeriods() {
        val exact = day("KRK", "FRA", "2023-02-01")
        assertEquals(2, count("AIRPORT", year))
        assertEquals(1, count("COUNTRY", year))
        fun coarse(precision: FlightTimePrecision, start: String, end: String) = flights.create(userId,
            ManualFlightCommand(UUID.randomUUID(), null, "FRA", "CDG", status = FlightStatus.COMPLETED,
                timePrecision = precision, departureSpanStart = start, departureSpanEnd = end)).id
        coarse(FlightTimePrecision.MONTH, "2023-04-01", "2023-04-30")
        val annual = coarse(FlightTimePrecision.YEAR, "2023-01-01", "2023-12-31")
        val overview = stats.stats(userId, "UTC", 2023, "en")
        assertEquals(3, overview.flights)
        assertEquals(listOf(1, 1, 1), listOf(overview.dateOnlyFlights, overview.monthOnlyFlights, overview.yearOnlyFlights))
        assertEquals(2, overview.monthly.sumOf { it.flights })
        assertEquals(3, overview.minutesCoverage.missingInputs)
        assertEquals(overview.flights, mapper.readTree(get("?year=2023").body()).path("flights").path("count").asInt())
        for (m in 1..12) {
            val month = analytics.summary(userId, AnalyticsPeriod.Month(2023, m), false, "UTC")
            assertEquals(if (m == 2 || m == 4) 1 else 0, month.flights.count)
            assertEquals(1, month.flights.possible)
        }
        assertEquals(1, count("COUNTRY"))
        jdbc.update("INSERT INTO flight_country_stay_override(activity_id,user_id,mode) VALUES (?,?,'COUNT')", annual, userId)
        assertEquals(2, count("COUNTRY"))
        assertEquals(countryCatalog.visitedCount(userId), count("COUNTRY"))
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", exact)
        assertEquals(2, analytics.summary(userId, year, false, "UTC").flights.count)
        jdbc.update("UPDATE activity SET status = 'COMPLETED', deleted_at = NULL WHERE id = ?", exact)
        assertEquals(3, analytics.summary(userId, year, false, "UTC").flights.count)
    }

    @Test
    fun actualDiversionAndTransitUseOnlyEligibleEndpoints() {
        val diverted = flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "LO123", "KRK", "CDG",
            ManualFlightMoment("2023-04-01T07:00"), ManualFlightMoment("2023-04-01T09:00"), FlightStatus.COMPLETED)).id
        jdbc.update("""UPDATE flight_activity SET flight_status = 'DIVERTED', actual_destination_airport_id =
            (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'FRA') WHERE activity_id = ?""", diverted)
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "LO124", "FRA", "KRK",
            ManualFlightMoment("2023-04-01T10:00"), ManualFlightMoment("2023-04-01T12:00"), FlightStatus.COMPLETED))
        val row = rows(AnalyticsItemKind.FLIGHT).items.single { it.activityId == diverted.toString() }
        assertEquals(true, row.diverted)
        assertEquals("FRA", row.destinationIata)
        assertEquals(2, count("AIRPORT"))
        assertEquals(listOf("PL"), stats.stats(userId, "UTC", null, "en").countries.map { it.isoAlpha2 })
    }

    @Test
    fun unknownDiversionRetainsFlightAndDepartureWithoutInventingAirportOrCountry() {
        val diverted = flights.create(userId,ManualFlightCommand(UUID.randomUUID(),"LO123","KRK","CDG",
            ManualFlightMoment("2023-04-01T07:00"),ManualFlightMoment("2023-04-01T09:00"),FlightStatus.COMPLETED)).id
        jdbc.update("UPDATE flight_activity SET flight_status='DIVERTED' WHERE activity_id=?",diverted)
        val row = rows(AnalyticsItemKind.FLIGHT).items.single()
        assertEquals(diverted.toString(),row.activityId)
        assertEquals(true,row.diverted)
        assertEquals("KRK",row.originIata)
        assertNull(row.destinationIata)
        val summary = analytics.summary(userId,year,false,"UTC")
        assertEquals(1,summary.flights.count)
        assertEquals(0L,summary.flights.distanceKm)
        assertEquals("UNAVAILABLE",summary.flights.distanceCoverage.state)
        assertEquals(1,summary.flights.distanceCoverage.missingCount)
        assertEquals(1,count("AIRPORT",year))
        assertEquals(0,count("COUNTRY",year))
        assertEquals(0,countryCatalog.visitedCount(userId))
        val overview = stats.stats(userId,"UTC",2023,"en")
        assertEquals(1,overview.flights)
        assertEquals(1,overview.airports)
        assertTrue(overview.countries.isEmpty())
    }

    @Test
    fun dateOnlyEndpointsKeepTheirSeparateRecordedDaysAcrossNewYear() {
        flights.create(userId,ManualFlightCommand(UUID.randomUUID(),"LO123","KRK","FRA",
            ManualFlightMoment("2023-12-31"),ManualFlightMoment("2024-01-01"),
            FlightStatus.COMPLETED,FlightTimePrecision.DATE_ONLY))
        val next = AnalyticsPeriod.Year(2024)
        assertEquals(1,analytics.summary(userId,year,false,"UTC").flights.count)
        assertEquals(0,analytics.summary(userId,next,false,"UTC").flights.count)
        assertEquals(1,count("AIRPORT",year))
        assertEquals(1,count("AIRPORT",next))
        assertEquals(0,count("COUNTRY",year))
        assertEquals(1,count("COUNTRY",next))
        val airports = rows(AnalyticsItemKind.AIRPORT).items.associateBy { it.entityId }
        val origin = jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code='KRK'",UUID::class.java)
        val destination = jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code='FRA'",UUID::class.java)
        assertEquals("2023-12-31",airports.getValue(origin.toString()).firstDay)
        assertEquals("2024-01-01",airports.getValue(destination.toString()).firstDay)
    }

    @Test
    fun arrivalOnlyActualCannotBecomeMixedScheduledActualAirMinutes() {
        val id = flights.create(userId,ManualFlightCommand(UUID.randomUUID(),"LO123","KRK","FRA",
            ManualFlightMoment("2023-04-01T07:00"),ManualFlightMoment("2023-04-01T09:00"),FlightStatus.COMPLETED)).id
        jdbc.update("""UPDATE flight_activity SET actual_departure_local=NULL,actual_departure_zone=NULL,
            actual_departure_offset=NULL,actual_departure_at=NULL,actual_departure_source=NULL,
            actual_arrival_source='USER_LIVE_LANDED' WHERE activity_id=?""",id)
        val summary = analytics.summary(userId,year,false,"UTC")
        assertEquals(1,summary.flights.count)
        assertEquals("UNAVAILABLE",summary.flights.minutesCoverage.state)
        assertEquals(1,summary.flights.minutesCoverage.missingCount)
        val overview = stats.stats(userId,"UTC",2023,"en")
        assertEquals(1,overview.minutesCoverage.missingInputs)
        assertEquals(0L,summary.flights.minutesInAir)
    }

    @Test
    fun newYearResponsesAreStablePrivateAndConditional() {
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "LO3912", "KRK", "FRA",
            ManualFlightMoment("2023-01-01T00:30"), ManualFlightMoment("2023-01-01T02:05"), FlightStatus.COMPLETED))
        val other = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", other)
        val foreign = day("FRA", "CDG", "2023-02-01", other)
        val west = get("?year=2023&timeZone=Pacific/Pago_Pago")
        assertEquals(200, west.statusCode())
        assertEquals(west.body(), get("?year=2023&timeZone=Pacific/Kiritimati").body())
        assertEquals(1, mapper.readTree(west.body()).path("flights").path("count").asInt())
        assertEquals(304, get("?year=2023", west.headers().firstValue("ETag").orElseThrow()).statusCode())
        val page = get("/items?kind=FLIGHT")
        assertEquals(200, page.statusCode())
        assertEquals(1, mapper.readTree(page.body()).path("items").size())
        assertTrue(foreign.toString() !in page.body())
        assertEquals(404, get("/items?kind=FLIGHT&activityId=$foreign").statusCode())
        assertEquals(400, get("?year=2023&through=2023").statusCode())
        assertEquals(400, get("/items?kind=FLIGHT&limit=101").statusCode())
    }

    @Test
    fun tiedKeysAndPreferencesAreAccountScoped() {
        day("KRK", "FRA", "2023-03-01")
        val first = rows(AnalyticsItemKind.AIRPORT, limit = 1)
        val cursor = requireNotNull(first.nextCursor)
        val second = rows(AnalyticsItemKind.AIRPORT, cursor, 1)
        val ids = (first.items + second.items).map { requireNotNull(it.entityId) }
        assertEquals(ids.distinct().sorted(), ids)
        assertEquals(2, ids.size)
        assertFailsWith<IllegalArgumentException> { rows(AnalyticsItemKind.COUNTRY, cursor) }
        countryCatalog.updateIncludedCategories(userId, emptySet(), null, "en")
        assertFailsWith<IllegalArgumentException> { rows(AnalyticsItemKind.AIRPORT, cursor) }
        val current = requireNotNull(rows(AnalyticsItemKind.AIRPORT,limit=1).nextCursor)
        // Data can change without a different wall-clock timestamp (e.g. reconciliation).
        jdbc.update("""UPDATE user_country_category_preference SET included=NOT included
            WHERE user_id=? AND category_code=(SELECT min(category_code) FROM user_country_category_preference WHERE user_id=?)""",userId,userId)
        assertFailsWith<IllegalArgumentException> { rows(AnalyticsItemKind.AIRPORT,current) }
        countryCatalog.updateIncludedCategories(userId,emptySet(),null,"en")
        for (period in listOf(lifetime, year, AnalyticsPeriod.Month(2023, 3), AnalyticsPeriod.Through(2024))) {
            assertEquals(0, count("COUNTRY", period))
        }
    }

    @Test
    fun manualMarksTrackOptInAndCatalogueCounts() {
        val categories = countryCatalog.progress(userId, "en").categoryProgress.filter { it.included }.map { it.code }.toSet()
        fun allow(value: Boolean) = countryCatalog.updateIncludedCategories(userId, categories, null, "en",
            allowManualCountryMarking = value)
        allow(true)
        val country = jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'DE'", UUID::class.java)!!
        visits.create(userId, CreateVisitCommand(country, VisitDatePrecision.UNKNOWN, stayGroupId = UUID.randomUUID()))
        assertEquals(1, count("COUNTRY"))
        assertEquals(0, count("COUNTRY", year))
        assertEquals(countryCatalog.visitedCount(userId), count("COUNTRY"))
        allow(false)
        assertEquals(0, count("COUNTRY"))
        assertEquals(countryCatalog.visitedCount(userId), count("COUNTRY"))
    }

    @Test
    fun activeMembershipsAndCountryPropagationRetainTheVisitSpan() {
        val sight = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test tower')", sight)
        val paris = requireNotNull(worldSets.catalog.capitals.single { it.iso3 == "FRA" }.geonameId).toString()
        val city = jdbc.queryForList(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id = ?",
            UUID::class.java, paris
        ).singleOrNull() ?: UUID.randomUUID().also { id ->
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', 'Test capital')", id)
            jdbc.update("INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'GEONAMES', ?)",
                UUID.randomUUID(), id, paris)
            jdbc.update("""INSERT INTO geo_entity_relationship(id, child_geo_entity_id, parent_geo_entity_id, relationship_type, source_code)
                SELECT ?, ?, geo_entity_id, 'LOCATED_IN', 'TEST' FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = 'FRA'""", UUID.randomUUID(), id)
        }
        jdbc.update("""INSERT INTO geo_entity_relationship(id, child_geo_entity_id, parent_geo_entity_id, relationship_type, source_code)
            VALUES (?, ?, ?, 'WITHIN_CITY_BOUNDARY', 'TEST')""", UUID.randomUUID(), sight, city)
        val codes = mapOf("WORLD_UNESCO" to "UNESCO", "TOP_1000_SIGHTS" to "SIGHT")
        for (code in codes.keys) {
            jdbc.update("""INSERT INTO collection(id, name, collection_kind, system_code, name_key)
                VALUES (?, ?, 'SYSTEM_SET', ?, 'test.name') ON CONFLICT DO NOTHING""", UUID.randomUUID(), code, code)
            jdbc.update("""INSERT INTO collection_member(id, collection_id, geo_entity_id)
                SELECT ?, id, ? FROM collection WHERE system_code = ? ON CONFLICT DO NOTHING""",
                UUID.randomUUID(), sight, code)
        }
        visits.create(userId, CreateVisitCommand(sight, VisitDatePrecision.DATE_RANGE,
            LocalDate.of(2023, 12, 31), LocalDate.of(2024, 1, 2), UUID.randomUUID()))
        assertEquals(countryCatalog.visitedCount(userId), count("COUNTRY"))
        val actual = progress.progress(footprint.visitedEntityIds(userId), null)
        for ((code, kind) in codes) {
            assertEquals(1, count(kind))
            assertEquals(actual.single { it.systemCode == code }.collected, count(kind))
        }
        for (kind in codes.values + listOf("COUNTRY", "CITY")) {
            assertEquals(1, count(kind))
            assertEquals(0, count(kind, year))
            assertEquals(1, analytics.summary(userId, year, false, "UTC").kinds.single { it.kind == kind }.possible)
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_analytics_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

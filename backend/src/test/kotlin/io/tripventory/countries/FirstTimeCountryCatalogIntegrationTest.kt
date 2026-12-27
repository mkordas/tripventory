package io.tripventory.countries

import io.tripventory.aviation.application.FlightFirstTimeService
import io.tripventory.aviation.application.FlightHistoryReadService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

/**
 * First recorded visit stars (`TV-1139`) against one Testcontainers account.
 * The local profile seeds Kraków/KRK; this suite inserts Portugal, Lisbon and LIS.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@TestPropertySource(properties = ["tripventory.local.demo-data.enabled=false"])
class FirstTimeCountryCatalogIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var firstTime: FlightFirstTimeService
    @Autowired private lateinit var flightHistory: FlightHistoryReadService
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    @BeforeEach
    fun resetUser() {
        seedPortugalLisbon()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    private fun seedPortugalLisbon() {
        val portugalId = jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'PT' OR iso_3166_1_alpha3 = 'PRT' LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) },
        ).firstOrNull() ?: PORTUGAL_ID.also { id ->
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', 'Portugal', 'ACTIVE') ON CONFLICT (id) DO NOTHING",
                id,
            )
            jdbc.update(
                """INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3, center_latitude, center_longitude, map_key)
                   VALUES (?, 'SOVEREIGN_STATE', 'PT', 'PRT', 39.4, -8.2, 'PRT') ON CONFLICT (geo_entity_id) DO NOTHING""",
                id,
            )
            listOf("UN_MEMBER_STATE", "SOVEREIGN_STATE", "ISO_3166_1_ENTITY").forEach { category ->
                jdbc.update(
                    "INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code) VALUES (?, ?, 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING",
                    id, category,
                )
            }
        }
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', 'Lisbon', 'ACTIVE') ON CONFLICT (id) DO NOTHING",
            LISBON_ID,
        )
        jdbc.update(
            "INSERT INTO city_detail(geo_entity_id, settlement_kind, population) VALUES (?, 'CITY', 545000) ON CONFLICT (geo_entity_id) DO NOTHING",
            LISBON_ID,
        )
        jdbc.update(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(-9.1393, 38.7223), 4326), 'LOCAL_FIXTURE')
               ON CONFLICT (id) DO NOTHING""",
            UUID.nameUUIDFromBytes("LOCAL_FIXTURE:CITY_POINT:$LISBON_ID".toByteArray()),
            LISBON_ID,
        )
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_FIXTURE') ON CONFLICT DO NOTHING""",
            UUID.nameUUIDFromBytes("LOCAL_FIXTURE:$portugalId:$LISBON_ID".toByteArray()),
            portugalId,
            LISBON_ID,
        )
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Lisbon Airport', 'ACTIVE') ON CONFLICT (id) DO NOTHING",
            LIS_AIRPORT_ID,
        )
        jdbc.update(
            """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, city_geo_entity_id, country_geo_entity_id, latitude, longitude, timezone_id)
               VALUES (?, 'LIS', 'LPPT', ?, ?, 38.7742, -9.1342, 'Europe/Lisbon')
               ON CONFLICT (geo_entity_id) DO UPDATE SET timezone_id = COALESCE(airport_detail.timezone_id, EXCLUDED.timezone_id)""",
            LIS_AIRPORT_ID,
            LISBON_ID,
            portugalId,
        )
        jdbc.update(
            "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'IATA', 'LIS', 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
            UUID.nameUUIDFromBytes("$LIS_AIRPORT_ID:IATA".toByteArray()),
            LIS_AIRPORT_ID,
        )
        jdbc.update(
            "INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code) VALUES (?, ?, 'ICAO', 'LPPT', 'LOCAL_FIXTURE') ON CONFLICT (id) DO NOTHING",
            UUID.nameUUIDFromBytes("$LIS_AIRPORT_ID:ICAO".toByteArray()),
            LIS_AIRPORT_ID,
        )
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
            CreateVisitCommand(
                lisbon, VisitDatePrecision.EXACT_DAY, LocalDate.of(2019, 2, 10), LocalDate.of(2019, 2, 10),
                allowRepeat = true,
            ),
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

    @Test
    fun `flight history service opens one repeatable read snapshot for rows and stars`() {
        // Inspect the actual Spring-advised bean, not just a source annotation
        // on the inner marks service. The latter is too late to include list/get.
        assertTrue(AopUtils.isAopProxy(flightHistory))
        val target = AopUtils.getTargetClass(flightHistory)
        val attributes = AnnotationTransactionAttributeSource()
        for (name in listOf("list", "listDateOnly", "detail")) {
            val method = target.methods.single { it.name == name }
            val tx = requireNotNull(attributes.getTransactionAttribute(method, target))
            assertTrue(tx.isReadOnly, "$name must be read only")
            assertEquals(TransactionDefinition.ISOLATION_REPEATABLE_READ, tx.isolationLevel, name)
            assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, tx.propagationBehavior, name)
        }
    }

    @Test
    fun `a dated untimed landing earns its own star rather than a later timed flight`() {
        val historical = flights.create(userId, ManualFlightCommand(
            UUID.randomUUID(), "XX101", "KRK", "LIS",
            ManualFlightMoment("2018-03-04"), ManualFlightMoment("2018-03-04"),
            FlightStatus.COMPLETED, FlightTimePrecision.DATE_ONLY,
        )).id
        val later = flyLisbon("2019-03-04")
        assertEquals(listOf("Portugal"), flightStars(historical))
        assertEquals(emptyList<String>(), flightStars(later))
        assertEquals(mapOf(historical to listOf("Portugal")),
            firstTime.dateOnlyCountryMarks(userId, setOf(historical), "en"))
        assertEquals(emptyMap<UUID, List<String>>(),
            firstTime.dateOnlyCountryMarks(userId, setOf(later), "en"))
        assertEquals(listOf("Portugal"), flightHistory.listDateOnly(userId, "en")
            .single { it.flight.id == historical }.countries)
        assertEquals(emptyList<String>(), flightHistory.list(userId, "en")
            .single { it.flight.id == later }.marks?.firstTimeCountries.orEmpty())
        assertEquals(emptyList<String>(), flightHistory.detail(userId, later, "en").marks?.firstTimeCountries.orEmpty())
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
        private val PORTUGAL_ID: UUID = UUID.nameUUIDFromBytes("LOCAL_FIXTURE:COUNTRY:PT".toByteArray())
        private val LISBON_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000010")
        private val LIS_AIRPORT_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000010")

        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_first_time_country_catalog_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.roadtrips

import io.tripventory.backend.TripventoryApplication
import io.tripventory.dashboard.application.DashboardSummaryRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.backend.seedPolishDemoCityNames
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

/** TV-289: an airport can be a road trip stop (a trip between airports), but it never counts as a city or a country. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class RoadTripAirportStopIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var roadTrips: RoadTripService

    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var dashboard: DashboardSummaryRepository

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    private fun geoId(sql: String): UUID = jdbc.queryForObject(sql, UUID::class.java) ?: error("Missing reference row: $sql")

    private fun visited(iso: String): Boolean = countries.progress(userId, "en").countries.single { it.isoAlpha2 == iso }.visited

    @Test
    fun `an airport stop is saved with the trip but counts neither as a city nor as a country`() {
        val krakow = geoId("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'KRK'")
        val paris = geoId("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Paris'")

        val trip = roadTrips.createHistorical(
            userId, "Airport trip", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(krakow), HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )

        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM road_trip_city_stop WHERE road_trip_id = ?", Int::class.java, trip.id))
        assertTrue(visited("FR"), "the city stop still counts its country")
        assertFalse(visited("PL"), "the airport stop must not count its country")
        val stops = roadTrips.get(userId, trip.id).cityStops.associateBy { it.geoEntityId }
        assertEquals(emptyList<String>(), stops.getValue(krakow).countryNames, "the airport stop shows no country on the trip")
        assertEquals(listOf("France"), stops.getValue(paris).countryNames)
        assertEquals("Paris", stops.getValue(paris).cityName)
        val polish = roadTrips.get(userId, trip.id, languageTag = "pl-PL")
        assertEquals(listOf(krakow, paris), polish.cityStops.map { it.geoEntityId })
        assertTrue((polish.distanceKm ?: 0.0) in 1200.0..1400.0)
        assertTrue(polish.cityStops.first().latitude != null)
        assertEquals("Paryż", polish.cityStops.single { it.geoEntityId == paris }.cityName)
    }

    @Test
    fun `an attraction retains its own id and type alongside an airport`() {
        val attraction = geoId("SELECT id FROM geo_entity WHERE entity_type = 'ATTRACTION' AND lifecycle_status = 'ACTIVE' ORDER BY id LIMIT 1")
        val airport = geoId("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'KRK'")
        val trip = roadTrips.createHistorical(userId, null, null, null,
            listOf(HistoricalCityStopInput(airport), HistoricalCityStopInput(attraction)), null, TravelMode.CAR)
        val stops = roadTrips.get(userId, trip.id).cityStops
        assertEquals(listOf(airport, attraction), stops.map { it.geoEntityId })
        assertEquals(listOf("AIRPORT", "ATTRACTION"), stops.map { it.entityType })
    }

    @Test
    fun `direct sights count in the footprint and country progress only outside transit`() {
        val sight = geoId("""SELECT p.id FROM geo_entity p
            JOIN geo_entity_relationship r ON r.child_geo_entity_id = p.id
            JOIN territorial_unit_detail u ON u.geo_entity_id = r.parent_geo_entity_id
            WHERE p.entity_type = 'ATTRACTION' AND p.lifecycle_status = 'ACTIVE'
              AND r.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
              AND u.iso_3166_1_alpha2 = 'IT' ORDER BY p.id LIMIT 1""")
        val airport = geoId("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'KRK'")
        fun save(transit: Boolean) = roadTrips.createHistorical(userId, null, LocalDate.of(2023, 5, 2), null,
            listOf(HistoricalCityStopInput(airport), HistoricalCityStopInput(sight, transit = transit)), null, TravelMode.CAR)
        val passing = save(true)
        assertTrue(passing.countriesVisited.isEmpty())
        assertTrue(passing.countryFlags.isEmpty())
        assertFalse(visited("IT"))
        assertTrue(footprint.presentAmong(userId, listOf(sight)).isEmpty())
        assertEquals(0, dashboard.findVisitedPlaceCount(userId))
        val staying = save(false)
        assertTrue(staying.countriesVisited.isNotEmpty())
        assertTrue(visited("IT"))
        assertFalse(visited("PL"))
        assertEquals(setOf(sight), footprint.presentAmong(userId, listOf(sight, airport)))
        assertEquals(1, footprint.footprint(userId).places.getValue(sight.toString()).size)
        assertEquals(1, dashboard.findVisitedPlaceCount(userId))
    }

    @Test
    @Transactional
    fun `a cross-border sight without an explicit side counts only as a place`() {
        val sight = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test border park')", sight)
        for (iso in listOf("PL", "DE")) {
            val country = geoId("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = '$iso'")
            jdbc.update(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_DEMO')""", UUID.randomUUID(), country, sight,
            )
        }
        val trip = roadTrips.createHistorical(userId, null, LocalDate.of(2023, 5, 2), null,
            listOf(HistoricalCityStopInput(sight)), null, TravelMode.CAR)
        assertTrue(trip.countriesVisited.isEmpty())
        assertTrue(trip.countryFlags.isEmpty())
        assertTrue(trip.firstTimeCountries.isEmpty())
        assertFalse(visited("PL"))
        assertFalse(visited("DE"))
        assertEquals(setOf(sight), footprint.presentAmong(userId, listOf(sight)))
        assertEquals(1, dashboard.findVisitedPlaceCount(userId))
    }

    @Test
    fun `a country is still refused as a stop`() {
        val country = geoId("SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' AND canonical_name = 'Poland'")
        assertThrows(IllegalArgumentException::class.java) {
            roadTrips.createHistorical(
                userId, "Wrong", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 1),
                listOf(HistoricalCityStopInput(country)), null, TravelMode.CAR
            )
        }
    }

    @Test
    @Transactional
    fun `demo trip stop names localize without rewriting trip data`() {
        val demos = listOf("SK" to "Bratislava", "CZ" to "Prague", "HU" to "Budapest")
        val cityIds = demos.map { (iso, canonical) ->
            val city = UUID.nameUUIDFromBytes("LOCAL_DEMO:CITY:$iso:$canonical".toByteArray())
            val country = geoId("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = '$iso'")
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'CITY', ?) ON CONFLICT (id) DO NOTHING", city, canonical)
            jdbc.update("INSERT INTO city_detail(geo_entity_id, settlement_kind) VALUES (?, 'CITY') ON CONFLICT (geo_entity_id) DO NOTHING", city)
            jdbc.update(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'CONTAINS', 'LOCAL_DEMO') ON CONFLICT DO NOTHING""".trimIndent(),
                UUID.randomUUID(), country, city,
            )
            city
        }
        val trip = roadTrips.createHistorical(
            userId, "My own title", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            cityIds.map { HistoricalCityStopInput(it) }, "My own notes", TravelMode.TRAIN,
        )
        // Also exercise upgrade: the trip exists before the Polish aliases are seeded.
        repeat(2) { seedPolishDemoCityNames(jdbc) }
        val polish = roadTrips.get(userId, trip.id, languageTag = "pl-PL")
        assertEquals(listOf("Bratysława", "Praga", "Budapeszt"), polish.cityStops.map { it.cityName })
        assertEquals(demos.map { it.second }, roadTrips.get(userId, trip.id, languageTag = "en").cityStops.map { it.cityName })
        assertEquals(cityIds, polish.cityStops.map { it.geoEntityId })
        assertEquals("My own title", polish.title)
        assertEquals("My own notes", polish.notes)
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity_name WHERE geo_entity_id = ? AND language_tag = 'pl' AND source_code = 'LOCAL_DEMO'",
            Int::class.java, cityIds.first(),
        ))

        jdbc.update("DELETE FROM geo_entity_name WHERE geo_entity_id = ? AND language_tag = 'pl' AND source_code = 'LOCAL_DEMO'", cityIds.first())
        jdbc.update("INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, source_code) VALUES (?, ?, ?, 'pl', 'REFERENCE')",
            UUID.randomUUID(), cityIds.first(), "Bratysława z katalogu")
        seedPolishDemoCityNames(jdbc)
        assertEquals("Bratysława z katalogu", roadTrips.get(userId, trip.id, languageTag = "pl").cityStops.first().cityName)
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM geo_entity_name WHERE geo_entity_id = ? AND language_tag = 'pl' AND source_code = 'LOCAL_DEMO'",
            Int::class.java, cityIds.first(),
        ))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_road_trip_airport_stop_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

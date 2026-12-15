package io.tripventory.countries

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.countries.application.ConstituentAirportLinker
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.testing.SharedPostgisContainer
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
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * TV-203: airports of GB, BQ, GG, SH and SJ link to their constituent TERRITORIAL_UNIT, and a stay counts the constituent when the
 * split category is on and the sovereign / composite parent when it is off. KRK (Poland) is the departure airport of every flight.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class ConstituentAirportCountingIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var linker: ConstituentAirportLinker
    @Autowired private lateinit var airportCatalog: io.tripventory.geography.application.AirportCatalogService

    private val userId: UUID = UUID.fromString("55555555-5555-4555-8555-555555555555")

    private data class TestAirport(val iata: String, val icao: String, val iso2: String, val zone: String)

    private val airports = listOf(
        TestAirport("LHR", "EGLL", "GB", "Europe/London"),
        TestAirport("EDI", "EGPH", "GB", "Europe/London"),
        TestAirport("BFS", "EGAA", "GB", "Europe/London"),
        TestAirport("CWL", "EGFF", "GB", "Europe/London"),
        TestAirport("BON", "TNCB", "BQ", "America/Kralendijk"),
        TestAirport("SAB", "TNCS", "BQ", "America/Kralendijk"),
        TestAirport("LYR", "ENSB", "SJ", "Arctic/Longyearbyen"),
        TestAirport("HLE", "FHSH", "SH", "Atlantic/St_Helena")
    )

    @BeforeEach
    fun prepare() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
        airports.forEach(::seedAirport)
        linker.reconcile()
    }

    private fun seedAirport(airport: TestAirport) {
        val id = UUID.nameUUIDFromBytes("TV203:${airport.iata}".toByteArray(StandardCharsets.UTF_8))
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?) ON CONFLICT (id) DO NOTHING", id, "${airport.iata} test airport")
        jdbc.update(
            """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, country_geo_entity_id, latitude, longitude, timezone_id)
               VALUES (?, ?, ?, ?, 50.0, 1.0, ?) ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
            id, airport.iata, airport.icao, unitId(isoAlpha2 = airport.iso2), airport.zone
        )
    }

    private fun unitId(isoAlpha2: String? = null, mapKey: String? = null): UUID = when {
        isoAlpha2 != null -> jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", UUID::class.java, isoAlpha2)
        else -> jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE map_key = ?", UUID::class.java, mapKey)
    } ?: error("Missing territory ${isoAlpha2 ?: mapKey}")

    private fun landIn(destination: String, arrivalDay: Int) {
        val day = "2020-05-%02d".format(arrivalDay)
        flights.create(
            userId,
            ManualFlightCommand(UUID.randomUUID(), "XX100", "KRK", destination, ManualFlightMoment("${day}T08:00"), ManualFlightMoment("${day}T20:00"), FlightStatus.COMPLETED)
        )
    }

    private fun includeCategories(vararg extra: String) = countries.updateIncludedCategories(
        userId, setOf("UN_MEMBER_STATE") + extra, null, "en"
    )

    private fun visited(mapKey: String): Boolean = countries.progress(userId, "en").countries.single { it.mapKey == mapKey }.visited

    @Test
    fun `each airport links to exactly one constituent by a LOCATED_IN edge and no ADMIN_REGION row appears`() {
        fun parentOf(iata: String): String? = jdbc.query(
            """SELECT unit.map_key FROM geo_entity_relationship link
                 JOIN airport_detail airport ON airport.geo_entity_id = link.child_geo_entity_id
                 JOIN territorial_unit_detail unit ON unit.geo_entity_id = link.parent_geo_entity_id
                WHERE airport.current_iata_code = ? AND link.relationship_type = 'LOCATED_IN' AND link.source_code = ?""".trimIndent(),
            { rs, _ -> rs.getString(1) }, iata, ConstituentAirportLinker.SOURCE_CODE
        ).singleOrNull()
        assertEquals("ENGLAND", parentOf("LHR"))
        assertEquals("SCOTLAND", parentOf("EDI"))
        assertEquals("NORTHERN_IRELAND", parentOf("BFS"))
        assertEquals("WALES", parentOf("CWL"))
        assertEquals("BONAIRE", parentOf("BON"))
        assertEquals("SABA", parentOf("SAB"))
        assertEquals("SVALBARD", parentOf("LYR"))
        assertEquals("SAINT_HELENA_ISLAND", parentOf("HLE"))
        assertNull(parentOf("KRK"))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM geo_entity WHERE entity_type = 'ADMIN_REGION'", Int::class.java))
    }

    @Test
    fun `airport profile flag uses the linked constituent rather than the composite ISO country`() {
        val saba = airportCatalog.requireByIdentifier("SAB", "en").countryFlag
        val bonaire = airportCatalog.requireByIdentifier("BON", "en").countryFlag
        val scotland = airportCatalog.requireByIdentifier("EDI", "en").countryFlag
        assertEquals(unitId(mapKey = "SABA"), saba?.geoEntityId)
        assertEquals("SABA", saba?.flagAssetKey)
        assertEquals("BONAIRE", bonaire?.mapKey)
        assertEquals("SCOTLAND", scotland?.mapKey)
        assertEquals("PL", airportCatalog.requireByIdentifier("KRK", "en").countryFlag?.isoAlpha2)
    }

    @Test
    fun `reconcile is idempotent and moves an airport whose rule changed`() {
        val before = jdbc.queryForObject("SELECT COUNT(*) FROM geo_entity_relationship WHERE source_code = ?", Int::class.java, ConstituentAirportLinker.SOURCE_CODE)
        linker.reconcile()
        assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM geo_entity_relationship WHERE source_code = ?", Int::class.java, ConstituentAirportLinker.SOURCE_CODE))

        // A stale edge to the wrong constituent is replaced, never accumulated.
        val lhr = jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = 'LHR'", UUID::class.java)
        jdbc.update(
            "UPDATE geo_entity_relationship SET parent_geo_entity_id = ? WHERE child_geo_entity_id = ? AND source_code = ?",
            unitId(mapKey = "SCOTLAND"), lhr, ConstituentAirportLinker.SOURCE_CODE
        )
        linker.reconcile()
        assertEquals(
            listOf(unitId(mapKey = "ENGLAND")),
            jdbc.queryForList(
                "SELECT parent_geo_entity_id FROM geo_entity_relationship WHERE child_geo_entity_id = ? AND source_code = ?",
                UUID::class.java, lhr, ConstituentAirportLinker.SOURCE_CODE
            )
        )
    }

    @Test
    fun `a UK stay counts the United Kingdom while the constituent category is off and the nation when it is on`() {
        landIn("LHR", 1)
        val off = includeCategories()
        assertTrue(visited("GBR"))
        assertTrue(visited("ENGLAND"))
        assertFalse(visited("SCOTLAND"))
        assertEquals(1, off.visitedCount) // the United Kingdom

        val on = includeCategories("UK_CONSTITUENT_COUNTRY")
        assertEquals(1, on.visitedCount) // England alone: the United Kingdom entry is replaced by its four nations
        assertTrue(on.countries.single { it.mapKey == "ENGLAND" }.counts(setOf("UK_CONSTITUENT_COUNTRY")))
        assertFalse(on.countries.single { it.mapKey == "GBR" }.counts(setOf("UK_CONSTITUENT_COUNTRY")))
    }

    @Test
    fun `flights to Heathrow Edinburgh and Belfast count three nations or one United Kingdom`() {
        landIn("LHR", 1)
        landIn("EDI", 3)
        landIn("BFS", 5)
        assertEquals(1, includeCategories().visitedCount)
        assertEquals(3, includeCategories("UK_CONSTITUENT_COUNTRY").visitedCount)
        assertFalse(visited("WALES"))
        assertTrue(visited("SCOTLAND"))
        assertTrue(visited("NORTHERN_IRELAND"))
    }

    @Test
    fun `a short connection through a nation counts neither the nation nor the United Kingdom`() {
        landIn("EDI", 1)
        flights.create(
            userId,
            ManualFlightCommand(UUID.randomUUID(), "XX101", "EDI", "KRK", ManualFlightMoment("2020-05-01T22:00"), ManualFlightMoment("2020-05-02T01:30"), FlightStatus.COMPLETED)
        )
        // 2 h connection in Edinburgh is transit and counts nothing; only the final landing in Poland counts.
        assertEquals(1, includeCategories("UK_CONSTITUENT_COUNTRY").visitedCount)
        assertFalse(visited("SCOTLAND"))
        assertFalse(visited("GBR"))
        assertTrue(visited("POL"))
    }

    @Test
    fun `Saba and Bonaire count their own units when ISO Expanded is on and the composite BES entry when it is off`() {
        landIn("SAB", 1)
        landIn("BON", 3)
        assertTrue(visited("SABA"))
        assertTrue(visited("BONAIRE"))
        assertFalse(visited("SINT_EUSTATIUS"))
        assertTrue(visited("BES"))
        assertFalse(visited("NLD")) // the integral-overseas toggle is off, so the Netherlands stays out
        val off = includeCategories("ISO_3166_1_ENTITY")
        assertTrue(off.countries.single { it.mapKey == "BES" }.counts(setOf("ISO_3166_1_ENTITY")))
        val on = includeCategories("ISO_EXPANDED_BQ")
        assertTrue(on.countries.single { it.mapKey == "SABA" }.counts(setOf("ISO_EXPANDED_BQ")))
        assertFalse(on.countries.single { it.mapKey == "BES" }.counts(setOf("ISO_EXPANDED_BQ")))
        assertEquals(2, on.visitedCount)
    }

    @Test
    fun `Longyearbyen counts Svalbard and Helena Saint Helena Island and each propagates to its composite entity`() {
        landIn("LYR", 1)
        landIn("HLE", 3)
        assertTrue(visited("SVALBARD"))
        assertTrue(visited("SJM"))
        assertFalse(visited("JAN_MAYEN"))
        assertTrue(visited("SAINT_HELENA_ISLAND"))
        assertTrue(visited("SHN"))
        assertFalse(visited("ASCENSION_ISLAND"))
        assertEquals(2, includeCategories("ISO_EXPANDED_SJ", "ISO_EXPANDED_SH").countries.count { it.visited && it.mapKey in setOf("SVALBARD", "SAINT_HELENA_ISLAND") })
    }

    @Test
    fun `the flight landing explanation names the constituent and the overview credits its airport to it`() {
        landIn("EDI", 1)
        val landing = countries.flightLandings(userId).single()
        assertEquals("Scotland", landing.constituentName)
        assertEquals(unitId(mapKey = "SCOTLAND"), landing.constituentId)
        assertEquals(setOf(landing.countryId, unitId(mapKey = "SCOTLAND")), landing.countryEntityIds)
        assertTrue(landing.counted)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_constituent_airport_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

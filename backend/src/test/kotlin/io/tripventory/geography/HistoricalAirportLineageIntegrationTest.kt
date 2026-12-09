package io.tripventory.geography

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

/** TV-223: seeded lineage, date-aware resolution through ManualFlightService, closure blocking and the persisted historical airport. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class HistoricalAirportLineageIntegrationTest {
    @Autowired private lateinit var importer: OurAirportsImportService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var repository: FlightActivityRepository
    @Autowired private lateinit var jdbc: JdbcTemplate

    private val userId: UUID = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @BeforeEach
    fun setUp() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        // The importer reconciles the lineage after loading, so the closed Kai Tak and the open Chek Lap Kok are linked to HKG with dates.
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            VHHX,closed,Kai Tak Airport,22.3292,114.1989,HK,Hong Kong,,VHHX
            VHHH,large_airport,Hong Kong International Airport,22.3089,113.9146,HK,Hong Kong,HKG,VHHH
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Asia/Hong_Kong' WHERE source_ident IN ('VHHX', 'VHHH')")
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Europe/Warsaw' WHERE current_iata_code = 'KRK'")
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) =
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "CX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status)).activity

    private fun airportOf(flightId: UUID, column: String) =
        jdbc.queryForObject("SELECT a.source_ident FROM flight_activity f JOIN airport_detail a ON a.geo_entity_id = f.$column WHERE f.activity_id = ?", String::class.java, flightId)

    @Test
    fun `lineage rows are seeded with dates and citations and reseeding is idempotent`() {
        val rows = jdbc.queryForList(
            "SELECT i.identifier_value, a.source_ident, i.valid_from, i.valid_to, i.source_code FROM geo_entity_identifier i JOIN airport_detail a ON a.geo_entity_id = i.geo_entity_id WHERE i.identifier_type = 'IATA_LINEAGE' AND i.identifier_value = 'HKG' ORDER BY a.source_ident"
        )
        assertEquals(listOf("VHHH", "VHHX"), rows.map { it["source_ident"] })
        assertEquals("1998-07-06", rows.single { it["source_ident"] == "VHHX" }["valid_to"].toString())
        assertEquals("wikipedia:Kai_Tak_Airport", rows.single { it["source_ident"] == "VHHX" }["source_code"])
        importer.import("ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code\nVHHX,closed,Kai Tak Airport,22.3292,114.1989,HK,Hong Kong,,VHHX")
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM geo_entity_identifier WHERE identifier_type = 'IATA_LINEAGE' AND identifier_value = 'HKG'", Int::class.java))
    }

    @Test
    fun `HKG resolves to Kai Tak before the cutover and to Chek Lap Kok after, and the flight reads back as HKG`() {
        val old = fly("KRK", "HKG", "1996-03-01T10:00", "1996-03-02T06:00")
        val new = fly("KRK", "HKG", "2012-03-01T10:00", "2012-03-02T06:00")
        assertEquals("VHHX", airportOf(old.id, "destination_airport_id"))
        assertEquals("VHHH", airportOf(new.id, "destination_airport_id"))
        assertEquals("HKG", repository.findByIdForUser(userId, old.id)!!.candidate.destinationIata)
        assertEquals("HKG", repository.findByIdForUser(userId, new.id)!!.candidate.destinationIata)
    }

    @Test
    fun `the cutover day needs the ICAO code and closed airports reject later flights with their source`() {
        val ambiguous = assertThrows<IllegalArgumentException> { fly("KRK", "HKG", "1998-07-06T10:00", "1998-07-07T06:00") }
        assertTrue("VHHX" in ambiguous.message!!)
        assertEquals("VHHH", airportOf(fly("KRK", "VHHH", "1998-07-06T10:00", "1998-07-07T06:00").id, "destination_airport_id"))
        val closed = assertThrows<IllegalArgumentException> { fly("KRK", "VHHX", "2001-03-01T10:00", "2001-03-02T06:00") }
        assertTrue("wikipedia:Kai_Tak_Airport" in closed.message!!)
    }

    companion object {
        @JvmStatic @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_historical_iata_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

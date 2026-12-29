package io.tripventory.geography

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.imports.OurAirportsCommercialFilter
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
    @Autowired private lateinit var csvImports: io.tripventory.imports.application.FlightCsvImportService
    @Autowired private lateinit var icsImports: io.tripventory.imports.application.FlightIcsImportService
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: io.tripventory.countries.application.CountryCatalogService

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
            VHHX,closed,Kai Tak Airport,22.3292,114.1989,HK,Hong Kong,HKG,VHHX
            VHHH,large_airport,Hong Kong International Airport,22.3089,113.9146,HK,Hong Kong,HKG,VHHH
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Asia/Hong_Kong' WHERE source_ident IN ('VHHX', 'VHHH')")
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Europe/Warsaw' WHERE current_iata_code = 'KRK'")
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) =
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "CX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status)).activity!!

    private fun airportOf(flightId: UUID, column: String) =
        jdbc.queryForObject("SELECT a.source_ident FROM flight_activity f JOIN airport_detail a ON a.geo_entity_id = f.$column WHERE f.activity_id = ?", String::class.java, flightId)

    @Test
    fun `lineage rows are seeded with dates and citations and reseeding is idempotent`() {
        val rows = jdbc.queryForList(
            "SELECT i.identifier_value, a.source_ident, i.valid_from, i.valid_to, i.source_code FROM geo_entity_identifier i JOIN airport_detail a ON a.geo_entity_id = i.geo_entity_id WHERE i.identifier_type = 'IATA_LINEAGE' AND i.identifier_value = 'HKG' ORDER BY a.source_ident"
        )
        assertEquals(listOf("VHHH", "VHHX"), rows.map { it["source_ident"] })
        assertEquals("1998-07-05", rows.single { it["source_ident"] == "VHHX" }["valid_to"].toString())
        assertEquals("https://www.cad.gov.hk/reports/an1998-99/c1_dr.pdf#page=1", rows.single { it["source_ident"] == "VHHX" }["source_code"])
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
        val (_, full) = countries.overviewFlights(userId)
        val (_, lean) = countries.analyticsFlights(userId)
        assertEquals(setOf("HKG"), full.landings.map { it.destinationIata }.toSet())
        assertEquals(full.landings.map { it.copy(originIata = "", destinationIata = "") }.associateBy { it.flightId },
            lean.landings.associateBy { it.flightId })
        assertEquals(full.flights.associateBy { it.flightId }, lean.flights.associateBy { it.flightId })
        assertEquals(2, lean.flights.map { it.destinationAirportId }.toSet().size, "Reused IATA never collapses airport identity")
    }

    @Test
    fun `the cutover day resolves the three-letter code to the new airport while the old airport rejects later flights`() {
        assertEquals("VHHH", airportOf(fly("KRK", "HKG", "1998-07-05T10:00", "1998-07-06T06:00").id, "destination_airport_id"))
        val closed = assertThrows<IllegalArgumentException> { fly("KRK", "VHHX", "2001-03-01T10:00", "2001-03-02T06:00") }
        assertTrue("https://www.cad.gov.hk/reports/an1998-99/c1_dr.pdf#page=1" in closed.message!!)
    }

    @Test
    fun `CSV import resolves both date windows and persists the new holder on the cutover day`() {
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        val csv = listOf(
            "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset",
            "CX100,HKG,KRK,1996-03-01T10:00,Asia/Hong_Kong,+08:00,1996-03-01T22:00,Europe/Warsaw,+01:00",
            "CX101,KRK,HKG,2012-03-01T10:00,Europe/Warsaw,+01:00,2012-03-02T06:00,Asia/Hong_Kong,+08:00",
            "CX102,KRK,HKG,1998-07-05T10:00,Europe/Warsaw,+02:00,1998-07-06T06:00,Asia/Hong_Kong,+08:00"
        ).joinToString("\n")
        val preview = csvImports.preview(userId, csv)
        val rows = preview.rows.associateBy { it.rowNumber }
        assertEquals("READY", rows.getValue(2).state)
        assertEquals("READY", rows.getValue(3).state)
        assertEquals("READY", rows.getValue(4).state)
        csvImports.commit(userId, preview.batchId)
        val ids = jdbc.queryForList("SELECT o.source_ident AS o, d.source_ident AS d FROM flight_activity f JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id WHERE f.user_id = ? ORDER BY f.scheduled_departure_at", userId)
        assertEquals(3, ids.size)
        assertEquals("VHHX", ids[0]["o"])
        assertEquals("VHHH", ids[1]["d"]) // 1998 cutover
        assertEquals("VHHH", ids[2]["d"]) // current airport
    }

    @Test
    fun `filtered seed keeps former civil fields as dated references without current passenger codes`() {
        val raw = """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code,scheduled_service,timezone_id
            CN-0443,small_airport,Yantai Laishan Airport,37.396825,121.369571,CN,Yantai,,,no,Asia/Shanghai
            ZSYT,large_airport,Yantai Penglai International Airport,37.659724,120.978124,CN,Yantai,YNT,ZSYT,yes,Asia/Shanghai
            LLOV,small_airport,Ovda Airport,29.940300,34.935799,IL,Eilat,VDA,LLOV,no,Asia/Jerusalem
            CN-9999,small_airport,Yantai Laishan Airport,37.1,121.3,CN,,,,no,Asia/Shanghai
            EC-0070,heliport,Mariscal Sucre Air Base,0,0,EC,Quito,,,no,America/Guayaquil
        """.trimIndent()
        val filtered = OurAirportsCommercialFilter.commercialAirportsCsv(raw)
        assertEquals(3, importer.import(filtered).importedAirports)
        val references = jdbc.queryForList(
            """
            SELECT source_ident, current_iata_code, scheduled_service FROM airport_detail
            WHERE source_ident IN ('CN-0443', 'LLOV') ORDER BY source_ident
            """.trimIndent()
        )
        assertEquals(listOf("CN-0443", "LLOV"), references.map { it["source_ident"] })
        assertTrue(references.all { it["current_iata_code"] == null && it["scheduled_service"] == false })

        val before = fly("KRK", "YNT", "2015-05-26T10:00", "2015-05-27T06:00")
        val cutover = fly("KRK", "YNT", "2015-05-27T10:00", "2015-05-28T06:00")
        assertEquals("CN-0443", airportOf(before.id, "destination_airport_id"))
        assertEquals("ZSYT", airportOf(cutover.id, "destination_airport_id"))
        assertEquals("YNT", repository.findByIdForUser(userId, before.id)!!.candidate.destinationIata)

        val ovda = fly("KRK", "VDA", "2019-03-30T10:00", "2019-03-30T16:00")
        assertEquals("LLOV", airportOf(ovda.id, "destination_airport_id"))
        assertThrows<IllegalArgumentException> { fly("KRK", "VDA", "2019-04-01T10:00", "2019-04-01T16:00") }
    }

    @Test
    fun `closed source record without current codes resolves Saint Vincent IATA before the transfer`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            VC-0001,closed,E T Joshua Airport,13.1443,-61.210899,VC,Kingstown,,
            TVSA,large_airport,Argyle International Airport,13.159725,-61.148801,VC,Kingstown,SVD,TVSA
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET timezone_id = 'America/St_Vincent' WHERE source_ident IN ('VC-0001', 'TVSA')")

        val before = fly("KRK", "SVD", "2017-02-13T10:00", "2017-02-13T16:00")
        val cutover = fly("KRK", "SVD", "2017-02-14T10:00", "2017-02-14T16:00")
        assertEquals("VC-0001", airportOf(before.id, "destination_airport_id"))
        assertEquals("TVSA", airportOf(cutover.id, "destination_airport_id"))
        assertEquals("SVD", repository.findByIdForUser(userId, before.id)!!.candidate.destinationIata)
        assertEquals("SVD", repository.findByIdForUser(userId, cutover.id)!!.candidate.destinationIata)
    }

    @Test
    fun `Berlin Schoenefeld resolves through the last SXF day before switching to BER`() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            DE-0440,closed,Berlin-Schönefeld Airport,52.380001,13.5225,DE,Berlin,,
            EDDB,large_airport,Berlin Brandenburg Airport,52.361738,13.502341,DE,Berlin,BER,EDDB
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Europe/Berlin' WHERE source_ident IN ('DE-0440', 'EDDB')")

        val old = fly("KRK", "SXF", "2020-10-24T10:00", "2020-10-24T12:00")
        assertEquals("DE-0440", airportOf(old.id, "destination_airport_id"))
        assertEquals("SXF", repository.findByIdForUser(userId, old.id)!!.candidate.destinationIata)
        assertEquals(
            "https://corporate.berlin-airport.de/en/company-media/history/berlin-brandenburg-airport.html",
            jdbc.queryForObject("SELECT source_code FROM geo_entity_identifier WHERE identifier_type = 'IATA_LINEAGE' AND identifier_value = 'SXF'", String::class.java)
        )
        val current = fly("KRK", "BER", "2020-10-25T10:00", "2020-10-25T12:00")
        assertEquals("EDDB", airportOf(current.id, "destination_airport_id"))
        assertThrows<IllegalArgumentException> { fly("KRK", "SXF", "2020-10-25T13:00", "2020-10-25T15:00") }
    }

    private fun importBasel() {
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,iso_country,municipality,iata_code,gps_code
            LFSB,large_airport,EuroAirport Basel-Mulhouse-Freiburg,47.59,7.53,FR,Saint-Louis,BSL,LFSB
            """.trimIndent()
        )
        jdbc.update("UPDATE airport_detail SET timezone_id = 'Europe/Paris' WHERE source_ident = 'LFSB'")
    }

    @Test
    fun `manual flight aliases persist one physical EuroAirport and reject a self route`() {
        importBasel()
        val flight = fly("KRK", "MLH", "2025-03-01T10:00", "2025-03-01T12:00")
        assertEquals("LFSB", airportOf(flight.id, "destination_airport_id"))
        val reverse = fly("EAP", "KRK", "2025-03-02T10:00", "2025-03-02T12:00")
        assertEquals("LFSB", airportOf(reverse.id, "origin_airport_id"))
        assertEquals("BSL", repository.findByIdForUser(userId, flight.id)!!.candidate.destinationIata)
        assertThrows<IllegalArgumentException> { fly("MLH", "EAP", "2025-03-03T10:00", "2025-03-03T12:00") }
    }

    @Test
    fun `CSV aliases share a duplicate key and cannot form a self route`() {
        importBasel()
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        val csv = listOf(
            "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset",
            "LX101,KRK,MLH,2025-03-05T10:00,Europe/Warsaw,+01:00,2025-03-05T12:00,Europe/Paris,+01:00",
            "LX101,KRK,BSL,2025-03-05T10:00,Europe/Warsaw,+01:00,2025-03-05T12:00,Europe/Paris,+01:00",
            "LX102,EAP,MLH,2025-03-06T10:00,Europe/Paris,+01:00,2025-03-06T12:00,Europe/Paris,+01:00"
        ).joinToString("\n")
        val preview = csvImports.preview(userId, csv)
        val rows = preview.rows.associateBy { it.rowNumber }
        assertEquals("READY", rows.getValue(2).state)
        assertEquals("DUPLICATE", rows.getValue(3).state)
        assertEquals("INVALID", rows.getValue(4).state)
        assertTrue(rows.getValue(4).issues.any { it.code == "INVALID_DESTINATION" })
        csvImports.commit(userId, preview.batchId)
        val ids = jdbc.queryForList("SELECT d.source_ident FROM flight_activity f JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id WHERE f.user_id = ?", userId)
        assertEquals(listOf("LFSB"), ids.map { it["source_ident"] })
        val repeat = csvImports.preview(userId, csv.lineSequence().first() + "\n" +
            "LX101,KRK,EAP,2025-03-05T10:00,Europe/Warsaw,+01:00,2025-03-05T12:00,Europe/Paris,+01:00")
        assertEquals("DUPLICATE", repeat.rows.single().state)
    }

    @Test
    fun `manual retries compare stored physical endpoints for both time precisions`() {
        importBasel()
        val exact = ManualFlightCommand(UUID.randomUUID(), "LX101", "MLH", "KRK",
            ManualFlightMoment("2025-03-10T10:00"), ManualFlightMoment("2025-03-10T12:00"), FlightStatus.COMPLETED)
        val day = exact.copy(clientMutationId = UUID.randomUUID(), departure = ManualFlightMoment("2025-03-11"),
            arrival = ManualFlightMoment("2025-03-11"), timePrecision = io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY)
        for (command in listOf(exact, day)) {
            val first = flights.create(userId, command)
            assertTrue(first.created)
            for (alias in listOf("MLH", "EAP", "BSL")) {
                val retry = flights.create(userId, command.copy(originIata = alias))
                assertEquals(false, retry.created)
                assertEquals(first.id, retry.id)
            }
        }
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `calendar preview compares physical airports and rejects self routes`() {
        importBasel()
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        fun event(uid: String, summary: String, day: String, nextDay: String, exact: Boolean = false) = listOf(
            "BEGIN:VEVENT", "UID:$uid",
            if (exact) "DTSTART:${day}T090000Z" else "DTSTART;VALUE=DATE:$day",
            if (exact) "DTEND:${day}T110000Z" else "DTEND;VALUE=DATE:$nextDay",
            "SUMMARY:$summary", "END:VEVENT"
        )
        fun calendar(vararg events: List<String>) =
            (listOf("BEGIN:VCALENDAR", "VERSION:2.0") + events.flatMap { it } + "END:VCALENDAR").joinToString("\r\n")
        val preview = icsImports.preview(userId, calendar(
            event("one", "LX101 KRK -> MLH", "20250312", "20250313"),
            event("two", "LX101 KRK -> BSL", "20250312", "20250313"),
            event("three", "LX102 MLH -> EAP", "20250313", "20250314"),
            event("four", "LX103 KRK -> EAP", "20250314", "20250315", exact = true),
            event("five", "LX103 KRK -> BSL", "20250314", "20250315", exact = true),
            event("six", "LX104 EAP -> MLH", "20250315", "20250316", exact = true)
        ))
        assertEquals(listOf("READY", "DUPLICATE", "INVALID", "READY", "DUPLICATE", "INVALID"), preview.rows.map { it.state })
        assertTrue(preview.rows.filter { it.state == "INVALID" }.all { row -> row.issues.any { it.code == "INVALID_DESTINATION" } })
        icsImports.confirmPassenger(userId, preview.batchId, confirmed = true, passengerName = null)
        icsImports.commit(userId, preview.batchId, passengerConfirmed = true, passengerName = null)
        val repeat = icsImports.preview(userId, calendar(
            event("new-one", "LX101 KRK -> EAP", "20250312", "20250313"),
            event("new-two", "LX103 KRK -> MLH", "20250314", "20250315", exact = true)
        ))
        assertEquals(listOf("DUPLICATE", "DUPLICATE"), repeat.rows.map { it.state })
        assertTrue(repeat.rows.all { row -> row.issues.any { it.code == "ALREADY_IMPORTED" } })
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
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

package io.tripventory.imports

import io.tripventory.backend.TripventoryApplication
import io.tripventory.imports.application.FlightCsvImportService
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
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-252: myFlightradar24 and OpenFlights exports, `DATE_ONLY` rows and the 5,000-row limit. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class CsvSourceFormatsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var imports: FlightCsvImportService

    private val userId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777752")
    private val openFlightsHeader = "Date,From,To,Flight_Number,Airline,Distance,Duration"
    private val fr24Header = "Date,Flight number,From,To,Dep time,Arr time,Duration,Airline"

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    @Test
    fun `semicolon import commits valid rows and detects duplicates across separators`() {
        val csv = openFlightsHeader.replace(',', ';') + "\n" +
            "2019-05-09;FRA;KRK;LH1363;Lufthansa;900;02:00\n" +
            "2019-05-10,KRK,FRA,LH1364,Lufthansa,900,02:00"
        val preview = imports.preview(userId, csv)
        assertEquals(listOf("READY", "INVALID"), preview.rows.map { it.state })
        assertEquals(1, imports.commit(userId, preview.batchId).rows.count { it.state == "COMMITTED" })
        // Identical bytes replay the committed batch; different bytes still deduplicate the saved flight.
        val replay = imports.preview(userId, csv)
        assertEquals(preview.batchId, replay.batchId)
        assertEquals(listOf("COMMITTED", "INVALID"), replay.rows.map { it.state })
        val comma = "$openFlightsHeader\n2019-05-09,FRA,KRK,LH1363,Lufthansa,900,02:00"
        val duplicate = imports.preview(userId, comma).rows.single()
        assertEquals("DUPLICATE", duplicate.state)
        assertTrue(duplicate.issues.any { it.code == "ALREADY_IMPORTED" })
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `semicolon spreadsheet export stages one date-only flight without saving it`() {
        val csv = "\uFEFF\"Date\";From;To;Flight_Number;Airline;Distance;Duration\r\n" +
            "2019-05-09;FRA;KRK;LH1363;\"Carrier, Inc.; Europe\";900;02:00"
        val preview = imports.preview(userId, csv)
        assertEquals("OPENFLIGHTS", preview.sourceSchema)
        val row = preview.rows.single()
        assertEquals("READY", row.state)
        assertEquals("LH1363", row.flightNumber)
        assertEquals("DATE_ONLY", row.timePrecision)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))
    }

    @Test
    fun `openflights rows stay date-only commit without a time and flag duplicates`() {
        val csv = listOf(
            openFlightsHeader,
            "2019-05-02,KRK,FRA,,Lufthansa,900,02:00",
            "2019-05-09,FRA,KRK,LH1363,Lufthansa,900,02:00",
            "2019-05-09,FRA,KRK,LH1363,Lufthansa,900,02:00"
        ).joinToString("\n")

        val preview = imports.preview(userId, csv)
        assertEquals("OPENFLIGHTS", preview.sourceSchema)
        assertEquals(listOf("READY", "READY", "DUPLICATE"), preview.rows.map { it.state })
        assertTrue(preview.rows.all { it.timePrecision == "DATE_ONLY" })
        assertEquals("2019-05-02", preview.rows.first().departureLocal)
        assertNull(preview.rows.first().flightNumber)

        val committed = imports.commit(userId, preview.batchId)
        assertEquals(2, committed.rows.count { it.state == "COMMITTED" })
        assertEquals(2, jdbc.queryForObject(
            "SELECT count(*) FROM flight_activity WHERE user_id = ? AND time_precision = 'DATE_ONLY' AND scheduled_departure_at IS NULL", Int::class.java, userId
        ))
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM activity WHERE user_id = ? AND (occupied_start_at IS NOT NULL OR occupied_end_at IS NOT NULL)", Int::class.java, userId
        ))
        // Re-uploading the committed file finds the saved flights instead of importing them twice.
        val again = imports.preview(userId, csv)
        assertEquals(listOf("DUPLICATE", "DUPLICATE", "DUPLICATE"), again.rows.map { it.state })
        assertTrue(again.rows.take(2).all { row -> row.issues.any { it.code == "ALREADY_IMPORTED" } })
    }

    @Test
    fun `myflightradar24 rows use airport time zones when known and keep the date otherwise`() {
        val zone = jdbc.queryForList("SELECT timezone_id FROM airport_detail WHERE upper(trim(current_iata_code)) = 'KRK'", String::class.java).firstOrNull()
        val csv = listOf(
            fr24Header,
            "2019-05-02,LO3902,\"Krakow / John Paul II (KRK/EPKK)\",\"Frankfurt / Frankfurt am Main (FRA/EDDF)\",08:00:00,09:40:00,01:40:00,LOT",
            "2019-05-03,,\"Frankfurt / Frankfurt am Main (FRA/EDDF)\",\"Krakow / John Paul II (KRK/EPKK)\",,,00:00:00,",
        ).joinToString("\n")

        val preview = imports.preview(userId, csv)
        assertEquals("MYFLIGHTRADAR24", preview.sourceSchema)
        assertEquals(listOf("READY", "READY"), preview.rows.map { it.state })
        // A row without any clock time is never given one.
        assertEquals("DATE_ONLY", preview.rows[1].timePrecision)
        assertEquals("2019-05-03", preview.rows[1].departureLocal)
        if (zone != null) {
            assertEquals("EXACT_INSTANT", preview.rows[0].timePrecision)
            assertEquals("2019-05-02T08:00", preview.rows[0].departureLocal)
        } else {
            assertEquals("DATE_ONLY", preview.rows[0].timePrecision)
            assertTrue(preview.rows[0].issues.any { it.code == "TIMES_NOT_USED_DATE_ONLY" })
        }
        val committed = imports.commit(userId, preview.batchId)
        assertEquals(2, committed.rows.count { it.state == "COMMITTED" })
    }

    @Test
    fun `an unrecognised layout is refused with the supported formats and a bad row is only invalid`() {
        val error = assertFailsWith<IllegalArgumentException> { imports.preview(userId, "when,where\n2020-01-01,Paris") }
        assertTrue(error.message.orEmpty().contains("myFlightradar24"))
        val preview = imports.preview(userId, "$openFlightsHeader\n2019-13-45,KRK,FRA,,,,\n${LocalDate.now().plusYears(1)},KRK,FRA,,,,")
        assertEquals(listOf("INVALID", "INVALID"), preview.rows.map { it.state })
        assertEquals("INVALID_DATE", preview.rows[0].issues.single().code)
        assertEquals("FUTURE_FLIGHT_WITHOUT_TIME", preview.rows[1].issues.single().code)
    }

    @Test
    fun `five thousand rows preview and commit and one more row is refused`() {
        val start = LocalDate.of(2008, 1, 1)
        val rows = (0 until 5000).map { i -> "${start.plusDays(i.toLong())},${if (i % 2 == 0) "KRK,FRA" else "FRA,KRK"},,," }
        val preview = imports.preview(userId, (listOf(openFlightsHeader) + rows).joinToString("\n"))
        assertEquals(5000, preview.rows.count { it.state == "READY" })
        assertEquals(5000, imports.commit(userId, preview.batchId).rows.count { it.state == "COMMITTED" })
        assertFailsWith<IllegalArgumentException> {
            imports.preview(userId, (listOf(openFlightsHeader) + rows + "2030-01-01,KRK,FRA,,,").joinToString("\n"))
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_csv_source_formats_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

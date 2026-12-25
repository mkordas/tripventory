package io.tripventory.imports

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.imports.api.FlightIcsImportController
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.FlightIcsImportService
import io.tripventory.imports.application.FlightImportViews
import io.tripventory.imports.application.ImportedFlightConfirmFlownRequest
import io.tripventory.imports.application.ImportedFlightConfirmationService
import io.tripventory.imports.application.ImportedFlightTimesAffirmation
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
import java.security.MessageDigest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** TV-253: Flighty & App in the Air CSV adapters and staged `.ics` import with mandatory passenger confirmation. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class FlightIcsImportIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var csvImports: FlightCsvImportService
    @Autowired private lateinit var icsImports: FlightIcsImportService
    @Autowired private lateinit var views: FlightImportViews
    @Autowired private lateinit var confirmations: ImportedFlightConfirmationService

    private val userId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777753")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    @Test
    fun `csv and ics batch lookup scopes remain distinct and ics reuse preserves passenger gate`() {
        val nonIcsText = "not,a,valid,calendar"
        val nonIcsDigest = sha256Hex(nonIcsText)
        jdbc.update(
            """INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema)
               VALUES (?, ?, ?, ?, 'PREVIEWED', 'NATIVE')""".trimIndent(),
            UUID.randomUUID(),
            userId,
            nonIcsText,
            nonIcsDigest,
        )
        assertFailsWith<IllegalArgumentException> { icsImports.stagePreview(userId, nonIcsText) }

        val icsLabeledText = "not,a,valid,csv"
        val icsLabeledDigest = sha256Hex(icsLabeledText)
        val icsLabeledBatch = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema)
               VALUES (?, ?, ?, ?, 'PREVIEWED', 'ICS')""".trimIndent(),
            icsLabeledBatch,
            userId,
            icsLabeledText,
            icsLabeledDigest,
        )
        assertEquals(icsLabeledBatch, csvImports.stagePreview(userId, icsLabeledText).batchId)

        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:flight-krk-fra",
            "DTSTART:20240611T060000Z",
            "DTEND:20240611T074000Z",
            "SUMMARY:LO3902 KRK → FRA",
            "END:VEVENT",
            "END:VCALENDAR"
        ).joinToString("\r\n")
        val first = icsImports.stagePreview(userId, ics)
        val second = icsImports.stagePreview(userId, ics)
        assertEquals(first.batchId, second.batchId)
        assertTrue(second.reused)
        val preview = csvImports.readPreview(userId, first.batchId)
        assertTrue(preview.requiresPassengerConfirmation)
        assertFalse(preview.passengerConfirmed)
        assertNotEquals(0, preview.rows.size)
    }

    @Test
    fun `flighty csv previews commits active rows and flags canceled flights as invalid`() {
        val csv = listOf(
            "Date,Airline,Flight,From,To,Canceled,Gate Departure (Scheduled),Gate Arrival (Scheduled)",
            "2023-05-02,LO,3902,KRK,FRA,false,2023-05-02T08:00,2023-05-02T09:40",
            "2023-05-03,LO,3903,FRA,KRK,true,2023-05-03T11:00,2023-05-03T12:40"
        ).joinToString("\n")

        val preview = csvImports.preview(userId, csv)
        assertEquals("FLIGHTY", preview.sourceSchema)
        assertFalse(preview.requiresPassengerConfirmation)
        assertEquals(listOf("READY", "INVALID"), preview.rows.map { it.state })
        assertEquals("LO3902", preview.rows[0].flightNumber)
        assertEquals("CANCELED_FLIGHT", preview.rows[1].issues.single().code)

        val committed = csvImports.commit(userId, preview.batchId)
        assertEquals(1, committed.rows.count { it.state == "COMMITTED" })
    }

    @Test
    fun `app in the air csv previews and commits date-only and timed rows`() {
        val csv = listOf(
            "Airline,Flight,From,To,Departure,Arrival",
            "LH,1363,KRK,FRA,2022-06-10 08:00,2022-06-10 09:40",
            ",,FRA,KRK,2022-06-14,2022-06-14"
        ).joinToString("\n")

        val preview = csvImports.preview(userId, csv)
        assertEquals("APP_IN_THE_AIR", preview.sourceSchema)
        assertEquals(listOf("READY", "READY"), preview.rows.map { it.state })
        assertEquals("DATE_ONLY", preview.rows[1].timePrecision)

        val committed = csvImports.commit(userId, preview.batchId)
        assertEquals(2, committed.rows.count { it.state == "COMMITTED" })
        assertEquals(2, committed.newlyCommittedCount)
        assertEquals(1, committed.newlyConfirmedActualCount)
        assertEquals(0, csvImports.commit(userId, preview.batchId).newlyCommittedCount)
        assertEquals(null, csvImports.readPreview(userId, preview.batchId).newlyCommittedCount)
    }

    @Test
    fun `ics import requires passenger confirmation before commit and detects duplicates on re-upload`() {
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:meeting-1",
            "DTSTART:20240610T100000Z",
            "DTEND:20240610T110000Z",
            "SUMMARY:Weekly Sync",
            "END:VEVENT",
            "BEGIN:VEVENT",
            "UID:flight-krk-fra",
            "DTSTART:20240611T060000Z",
            "DTEND:20240611T074000Z",
            "SUMMARY:LO3902 KRK → FRA",
            "ATTENDEE;CN=\"Alex Traveler\":mailto:alex@example.com",
            "END:VEVENT",
            "BEGIN:VEVENT",
            "UID:flight-fra-krk-day",
            "DTSTART;VALUE=DATE:20240615",
            "DTEND;VALUE=DATE:20240616",
            "SUMMARY:Flight FRA -> KRK",
            "END:VEVENT",
            "END:VCALENDAR"
        ).joinToString("\r\n")

        val preview = icsImports.preview(userId, ics)
        assertEquals("ICS", preview.sourceSchema)
        assertTrue(preview.requiresPassengerConfirmation)
        assertFalse(preview.passengerConfirmed)
        assertEquals(2, preview.rows.size)
        assertEquals("Alex Traveler", preview.rows[0].passengerHint)
        assertEquals("EXACT_INSTANT", preview.rows[0].timePrecision)
        assertEquals("DATE_ONLY", preview.rows[1].timePrecision)

        // Commit MUST fail before passenger-identity confirmation.
        assertFailsWith<ConflictException> {
            icsImports.commit(userId, preview.batchId, passengerConfirmed = false, passengerName = null)
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))

        // Confirm passenger identity, then commit succeeds.
        val confirmed = icsImports.confirmPassenger(userId, preview.batchId, true, "Alex Traveler")
        assertTrue(confirmed.passengerConfirmed)
        assertEquals("Alex Traveler", confirmed.passengerConfirmedName)

        // A commit payload is a precondition, not a way to confirm or restore a revoked decision.
        icsImports.confirmPassenger(userId, preview.batchId, false, "Alex Traveler")
        assertFailsWith<ConflictException> {
            icsImports.commit(userId, preview.batchId, passengerConfirmed = true, passengerName = "Alex Traveler")
        }
        assertFalse(csvImports.readPreview(userId, preview.batchId).passengerConfirmed)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))

        icsImports.confirmPassenger(userId, preview.batchId, true, "Alex Traveler")
        assertFailsWith<ConflictException> {
            icsImports.commit(userId, preview.batchId, passengerConfirmed = true, passengerName = "Different Traveler")
        }
        val committed = icsImports.commit(userId, preview.batchId, passengerConfirmed = true, passengerName = "Alex Traveler")
        assertEquals(2, committed.newlyCommittedCount)
        assertEquals(1, committed.newlyConfirmedActualCount)
        // Simulate the client losing the first response and retrying through the compact path.
        val retried = icsImports.applyCommit(userId, preview.batchId, passengerConfirmed = true, passengerName = " Alex Traveler ")
        assertEquals(0, retried.accepted + retried.pending)
        assertEquals(0, icsImports.commit(userId, preview.batchId, true, "Alex Traveler").newlyCommittedCount)
        val replay = csvImports.readPreview(userId, preview.batchId)
        assertEquals(committed.rows, replay.rows)
        assertEquals("Alex Traveler", replay.passengerConfirmedName)
        assertFailsWith<ConflictException> {
            icsImports.commit(userId, preview.batchId, passengerConfirmed = true, passengerName = "Different Traveler")
        }
        assertEquals("COMMITTED", committed.status)
        assertEquals(2, committed.rows.count { it.state == "COMMITTED" })
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId))

        val controller = FlightIcsImportController(
            icsImports,
            csvImports,
            confirmations,
            views,
            object : CurrentUserProvider {
                override fun requireUserId() = userId
            },
        )
        val flown = controller.confirmFlown(
            preview.batchId,
            ImportedFlightConfirmFlownRequest(
                confirmationId = UUID.randomUUID(),
                affirmFileTimes = ImportedFlightTimesAffirmation.ALL_PAST,
                expectedEligibleCount = 1,
            ),
        )
        assertEquals(1, flown.accepted)
        assertEquals(
            "USER_AFFIRMED_FILE_TIMES",
            jdbc.queryForObject(
                """SELECT actual_departure_source FROM flight_activity
                    WHERE user_id = ? AND time_precision = 'EXACT_INSTANT'""".trimIndent(),
                String::class.java,
                userId,
            ),
        )

        // Re-uploading the committed .ics flags both flights as ALREADY_IMPORTED.
        val again = icsImports.preview(userId, ics)
        assertEquals(listOf("DUPLICATE", "DUPLICATE"), again.rows.map { it.state })
        assertTrue(again.rows.all { row -> row.issues.any { it.code == "ALREADY_IMPORTED" } })
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_ics_import_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    private fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}

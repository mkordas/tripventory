package io.tripventory.aviation

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.application.FlightQualityInboxService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.shared.domain.FlightQualityDetailCode
import io.tripventory.shared.domain.FlightQualityIssueStatus
import io.tripventory.shared.domain.FlightQualityProposalCode
import io.tripventory.shared.domain.FlightQualityResolutionAction
import io.tripventory.shared.domain.FlightQualityRuleId
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FlightQualityInboxIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var inbox: FlightQualityInboxService
    @Autowired private lateinit var imports: FlightCsvImportService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var flightRepository: FlightActivityRepository
    @Autowired private lateinit var objectMapper: ObjectMapper

    private val http = HttpClient.newHttpClient()
    private val userId: UUID = UUID.fromString("88888888-8888-4888-8888-888888888888")
    private val otherUserId: UUID = UUID.fromString("99999999-9999-4999-8999-999999999999")
    private val csvHeader =
        "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
        listOf(userId, otherUserId).forEach { uid ->
            jdbc.update("DELETE FROM flight_quality_issue WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
    }

    @Test
    @Transactional
    fun `unchanged proposal-free findings avoid updates but stale proposals still clear`() {
        val batch = imports.preview(userId, listOf(
            csvHeader,
            "LO401,KRK,FRA,2025-04-10T08:00,Europe/Warsaw,+02:00,2025-04-10T09:40,Europe/Berlin,+02:00",
            "LO402,ZZZ,FRA,2025-04-11T08:00,Europe/Warsaw,+02:00,2025-04-11T09:40,Europe/Berlin,+02:00",
            "LO403,ZZZ,FRA,2025-04-12T08:00,Europe/Warsaw,+02:00,2025-04-12T09:40,Europe/Berlin,+02:00"
        ).joinToString("\n"))
        fun findings(service: FlightQualityInboxService) =
            service.listInbox(userId).issues.filter {
                it.csvBatchId == batch.batchId && it.ruleId == FlightQualityRuleId.MISSING_AIRPORT.name
            }

        val before = findings(inbox).associateBy { it.id }
        assertEquals(2, before.size)
        assertTrue(before.values.all { it.proposedCorrection == null })
        var proposalUpdates = 0
        val countingJdbc = object : JdbcTemplate(requireNotNull(jdbc.dataSource)) {
            override fun update(sql: String, vararg args: Any?): Int {
                if (sql.startsWith("UPDATE flight_quality_issue SET proposed_correction")) proposalUpdates++
                return super.update(sql, *args)
            }
        }
        // The enclosing test transaction keeps the direct service instance under the same timeline lock.
        val measured = FlightQualityInboxService(countingJdbc, flightRepository, corrections, objectMapper)
        assertEquals(before, findings(measured).associateBy { it.id })
        assertEquals(0, proposalUpdates)

        val ids = before.keys.toList()
        jdbc.update("UPDATE flight_quality_issue SET proposed_correction = ?::jsonb WHERE id = ? AND user_id = ?",
            """{"summaryCode":"fixture-stale"}""", ids[0], userId)
        jdbc.update("UPDATE flight_quality_issue SET proposed_correction = 'null'::jsonb WHERE id = ? AND user_id = ?",
            ids[1], userId)
        assertEquals(before, findings(measured).associateBy { it.id })
        assertEquals(2, proposalUpdates, "Both an object and JSON null differ from SQL NULL")
        assertEquals(before, findings(measured).associateBy { it.id })
        assertEquals(2, proposalUpdates, "Once cleared, repeated reads issue no further proposal updates")
    }

    @Test
    fun `surfaces missing airports, impossible durations, ambiguous zones and unconfirmed imports`() {
        // 1. Flight with ambiguous generic UTC zone (instead of Europe/Warsaw)
        val utcCsv = listOf(
            csvHeader,
            "LO502,KRK,FRA,2025-04-15T10:00,UTC,+00:00,2025-04-15T13:40,Europe/Berlin,+02:00"
        ).joinToString("\n")
        val utcPreview = imports.preview(userId, utcCsv)
        imports.commit(userId, utcPreview.batchId)

        // 2. Flight with impossible duration (5 minutes)
        manualFlights.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LH501",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment("2025-04-12T10:00"),
                arrival = ManualFlightMoment("2025-04-12T10:05"),
                status = FlightStatus.COMPLETED
            )
        )

        // 3. Unconfirmed CSV import + invalid CSV row with unknown airport (ZZZ).
        // Imported last: CSV row findings only exist for the user's most recent uncommitted batch.
        val csv = listOf(
            csvHeader,
            "LO401,KRK,FRA,2025-04-10T08:00,Europe/Warsaw,+02:00,2025-04-10T09:40,Europe/Berlin,+02:00",
            "LO402,ZZZ,FRA,2025-04-11T08:00,Europe/Warsaw,+02:00,2025-04-11T09:40,Europe/Berlin,+02:00"
        ).joinToString("\n")
        val preview = imports.preview(userId, csv)
        imports.commit(userId, preview.batchId)

        val result = inbox.listInbox(userId, statusFilter = "OPEN")
        val rules = result.issues.map { it.ruleId }.toSet()
        assertTrue(FlightQualityRuleId.MISSING_AIRPORT.name in rules)
        assertTrue(FlightQualityRuleId.IMPOSSIBLE_DURATION.name in rules)
        assertTrue(FlightQualityRuleId.AMBIGUOUS_ZONE.name in rules)
        assertTrue(FlightQualityRuleId.UNCONFIRMED_IMPORT.name in rules)

        val missingAirport = result.issues.first { it.ruleId == FlightQualityRuleId.MISSING_AIRPORT.name }
        assertEquals(FlightQualityDetailCode.CSV_UNKNOWN_AIRPORT, missingAirport.detailCode)
        assertEquals(preview.batchId, missingAirport.csvBatchId)
        assertEquals(3, missingAirport.csvRowNumber)

        val impossible = result.issues.first { it.ruleId == FlightQualityRuleId.IMPOSSIBLE_DURATION.name }
        assertEquals(FlightQualityDetailCode.DURATION_TOO_SHORT, impossible.detailCode)
        assertNull(impossible.proposedCorrection)

        val ambiguous = result.issues.first { it.ruleId == FlightQualityRuleId.AMBIGUOUS_ZONE.name }
        assertEquals(FlightQualityDetailCode.GENERIC_UTC_ZONE, ambiguous.detailCode)
        assertEquals(FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE, ambiguous.proposedCorrection?.summaryCode)
    }

    @Test
    fun `proposed corrections remain separate until user confirms and resolve applies correction with audit trail`() {
        val csv = listOf(
            csvHeader,
            "LO601,KRK,FRA,2025-03-10T08:00,UTC,+00:00,2025-03-10T10:40,Europe/Berlin,+01:00"
        ).joinToString("\n")
        val preview = imports.preview(userId, csv)
        imports.commit(userId, preview.batchId)

        val open = inbox.listInbox(userId, statusFilter = "OPEN")
        val unconfirmedIssue = open.issues.first { it.ruleId == FlightQualityRuleId.UNCONFIRMED_IMPORT.name }
        val zoneIssue = open.issues.first { it.ruleId == FlightQualityRuleId.AMBIGUOUS_ZONE.name }
        val flightId = assertNotNull(unconfirmedIssue.flightId)

        // Before confirmation, flight_activity must remain UNCONFIRMED with UTC zone
        val beforeStatus = jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId)
        val beforeZone = jdbc.queryForObject("SELECT scheduled_departure_zone FROM flight_activity WHERE activity_id = ?", String::class.java, flightId)
        assertEquals("UNCONFIRMED", beforeStatus)
        assertEquals("UTC", beforeZone)

        // 1. Confirm & resolve zone alignment proposal
        val resolvedZone = inbox.resolve(userId, zoneIssue.id, applyProposedCorrection = true)
        assertEquals(FlightQualityIssueStatus.RESOLVED.name, resolvedZone.status)
        assertEquals(FlightQualityResolutionAction.APPLIED_PROPOSED_CORRECTION, resolvedZone.resolutionAction)
        assertNotNull(resolvedZone.resolvedAt)

        val afterZone = jdbc.queryForObject("SELECT scheduled_departure_zone FROM flight_activity WHERE activity_id = ?", String::class.java, flightId)
        assertEquals("Europe/Warsaw", afterZone)

        // 2. Confirm & resolve unconfirmed import proposal -> flight becomes COMPLETED with actuals and audit trail
        val resolvedConfirm = inbox.resolve(userId, unconfirmedIssue.id, applyProposedCorrection = true)
        assertEquals(FlightQualityIssueStatus.RESOLVED.name, resolvedConfirm.status)
        assertEquals(FlightQualityResolutionAction.APPLIED_PROPOSED_CORRECTION, resolvedConfirm.resolutionAction)

        val afterStatus = jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId)
        val afterActualZone = jdbc.queryForObject("SELECT actual_departure_zone FROM flight_activity WHERE activity_id = ?", String::class.java, flightId)
        assertEquals("COMPLETED", afterStatus)
        assertEquals("Europe/Warsaw", afterActualZone)
        val auditCount = jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ? AND change_source = 'MANUAL_USER'", Int::class.java, flightId)
        assertEquals(2, auditCount)

        // Inbox should now have 0 open issues
        val afterInbox = inbox.listInbox(userId, statusFilter = "OPEN")
        assertEquals(0, afterInbox.openCount)
        assertEquals(2, afterInbox.resolvedCount)
    }

    @Test
    fun `dismiss, reopen, resolve-without-applying, external fix auto-resolve, and invalid transitions enforce lifecycle`() {
        val csv = listOf(
            csvHeader,
            "LO701,KRK,FRA,2025-02-10T08:00,Europe/Warsaw,+01:00,2025-02-10T09:40,Europe/Berlin,+01:00"
        ).joinToString("\n")
        val preview = imports.preview(userId, csv)
        imports.commit(userId, preview.batchId)

        val issue = inbox.listInbox(userId, statusFilter = "OPEN").issues.single()
        val flightId = assertNotNull(issue.flightId)

        // Dismiss leaves flight_activity untouched and persists across refreshes
        val dismissed = inbox.dismiss(userId, issue.id, reason = "Will verify boarding pass later")
        assertEquals(FlightQualityIssueStatus.DISMISSED.name, dismissed.status)
        assertEquals("Will verify boarding pass later", dismissed.dismissReason)
        assertNotNull(dismissed.dismissedAt)
        assertEquals("UNCONFIRMED", jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId))

        val afterDismiss = inbox.listInbox(userId, statusFilter = "OPEN")
        assertEquals(0, afterDismiss.openCount)
        assertEquals(1, afterDismiss.dismissedCount)

        // Resolving or dismissing an already-dismissed issue fails with 409 Conflict
        assertFailsWith<ConflictException> { inbox.resolve(userId, issue.id) }
        assertFailsWith<ConflictException> { inbox.dismiss(userId, issue.id) }

        // Another user cannot see or mutate the issue (404)
        assertFailsWith<NotFoundException> { inbox.reopen(otherUserId, issue.id) }

        // Reopen returns issue to OPEN
        val reopened = inbox.reopen(userId, issue.id)
        assertEquals(FlightQualityIssueStatus.OPEN.name, reopened.status)
        assertNull(reopened.dismissReason)
        assertNull(reopened.dismissedAt)
        assertFailsWith<ConflictException> { inbox.reopen(userId, issue.id) }

        // Fixing the flight externally auto-resolves the OPEN issue on next inbox refresh
        val version = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, flightId)!!
        corrections.correct(
            userId,
            flightId,
            FlightCorrectionCommand(
                expectedVersion = version,
                status = FlightStatus.COMPLETED,
                actualDeparture = FlightMomentInput("2025-02-10T08:00", "Europe/Warsaw", "+01:00"),
                actualArrival = FlightMomentInput("2025-02-10T09:40", "Europe/Berlin", "+01:00")
            )
        )
        val afterExternalFix = inbox.listInbox(userId, statusFilter = "ALL")
        assertEquals(0, afterExternalFix.openCount)
        assertEquals(1, afterExternalFix.resolvedCount)
        assertEquals(FlightQualityResolutionAction.FIXED_EXTERNALLY, afterExternalFix.issues.single().resolutionAction)
    }

    @Test
    fun `resolve with applyProposedCorrection=false marks resolved without mutating flight`() {
        val csv = listOf(
            csvHeader,
            "LO702,KRK,FRA,2025-02-11T08:00,Europe/Warsaw,+01:00,2025-02-11T09:40,Europe/Berlin,+01:00"
        ).joinToString("\n")
        val preview = imports.preview(userId, csv)
        imports.commit(userId, preview.batchId)

        val issue = inbox.listInbox(userId, statusFilter = "OPEN").issues.single()
        val flightId = assertNotNull(issue.flightId)

        val resolved = inbox.resolve(userId, issue.id, applyProposedCorrection = false)
        assertEquals(FlightQualityIssueStatus.RESOLVED.name, resolved.status)
        assertEquals(FlightQualityResolutionAction.MARKED_RESOLVED, resolved.resolutionAction)
        assertEquals("UNCONFIRMED", jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId))
    }

    @Test
    fun `reopen rejects dismissed issue when underlying flight has already been fixed`() {
        val csv = listOf(
            csvHeader,
            "LO703,KRK,FRA,2025-02-12T08:00,Europe/Warsaw,+01:00,2025-02-12T09:40,Europe/Berlin,+01:00"
        ).joinToString("\n")
        val preview = imports.preview(userId, csv)
        imports.commit(userId, preview.batchId)

        val issue = inbox.listInbox(userId, statusFilter = "OPEN").issues.single()
        val flightId = assertNotNull(issue.flightId)
        inbox.dismiss(userId, issue.id, reason = "Will fix manually")

        val version = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, flightId)!!
        corrections.correct(
            userId,
            flightId,
            FlightCorrectionCommand(
                expectedVersion = version,
                status = FlightStatus.COMPLETED,
                actualDeparture = FlightMomentInput("2025-02-12T08:00", "Europe/Warsaw", "+01:00"),
                actualArrival = FlightMomentInput("2025-02-12T09:40", "Europe/Berlin", "+01:00")
            )
        )

        assertFailsWith<ConflictException> { inbox.reopen(userId, issue.id) }
    }

    @Test
    fun `HTTP endpoints and CORS preflight work for quality inbox`() {
        val preflight = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/flights/quality-inbox"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "http://localhost:8080")
                .header("Access-Control-Request-Method", "GET")
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, preflight.statusCode())
        assertEquals("http://localhost:8080", preflight.headers().firstValue("Access-Control-Allow-Origin").orElse(null))

        val disallowed = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/flights/quality-inbox"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST")
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(403, disallowed.statusCode())

        val getResponse = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/flights/quality-inbox"))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, getResponse.statusCode())
        assertTrue(getResponse.body().contains("\"openCount\""))
        assertTrue(getResponse.body().contains("\"countsByRule\""))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_quality_inbox_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

package io.tripventory.imports

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.imports.application.CsvReviewDecision
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.ImportedFlightConfirmFlownRequest
import io.tripventory.imports.application.ImportedFlightSelectedRow
import io.tripventory.imports.application.ImportedFlightConfirmationService
import io.tripventory.imports.application.ImportedFlightTimesAffirmation
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.shared.api.ConfirmedChangeDto
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FlightCsvImportIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var imports: FlightCsvImportService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var confirmations: ImportedFlightConfirmationService

    private val http = HttpClient.newHttpClient()
    private val userId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val otherUserId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777778")
    private val header =
        "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", otherUserId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    @Test
    fun `preview explains duplicate and overlap issues with source row references`() {
        val existing = manualFlights.create(
            userId,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LH100",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment("2025-05-01T08:00"),
                arrival = ManualFlightMoment("2025-05-01T10:00"),
                status = FlightStatus.COMPLETED
            )
        )

        val csv = listOf(
            header,
            // Row 2: valid flight
            "LO200,KRK,FRA,2025-05-02T08:00,Europe/Warsaw,+02:00,2025-05-02T09:40,Europe/Berlin,+02:00",
            // Row 3: exact duplicate of row 2
            "LO200,KRK,FRA,2025-05-02T08:00,Europe/Warsaw,+02:00,2025-05-02T09:40,Europe/Berlin,+02:00",
            // Row 4: overlaps CSV row 2
            "AF300,KRK,CDG,2025-05-02T08:30,Europe/Warsaw,+02:00,2025-05-02T11:00,Europe/Paris,+02:00",
            // Row 5: overlaps existing timeline flight LH100
            "LO400,FRA,CDG,2025-05-01T09:00,Europe/Berlin,+02:00,2025-05-01T10:30,Europe/Paris,+02:00",
            // Row 6: exact match of existing flight LH100
            "LH100,KRK,FRA,2025-05-01T08:00,Europe/Warsaw,+02:00,2025-05-01T10:00,Europe/Berlin,+02:00"
        ).joinToString("\n")

        val preview = imports.preview(userId, csv)
        val rowsByNum = preview.rows.associateBy { it.rowNumber }

        assertEquals("READY", rowsByNum.getValue(2).state)

        val dupRow = rowsByNum.getValue(3)
        assertEquals("DUPLICATE", dupRow.state)
        assertEquals("DUPLICATE_IN_FILE", dupRow.issues.single().code)
        assertEquals(3, dupRow.issues.single().sourceRowNumber)
        assertEquals(listOf(2), dupRow.issues.single().relatedRowNumbers)

        val csvOverlapRow = rowsByNum.getValue(4)
        assertEquals("INVALID", csvOverlapRow.state)
        assertEquals("TIMELINE_OVERLAP", csvOverlapRow.issues.single().code)
        assertEquals(4, csvOverlapRow.issues.single().sourceRowNumber)
        assertEquals(listOf(2), csvOverlapRow.issues.single().relatedRowNumbers)
        assertTrue(csvOverlapRow.issues.single().message.contains("2"))

        val existingOverlapRow = rowsByNum.getValue(5)
        assertEquals("INVALID", existingOverlapRow.state)
        assertEquals("TIMELINE_OVERLAP", existingOverlapRow.issues.single().code)
        assertEquals(5, existingOverlapRow.issues.single().sourceRowNumber)
        assertEquals(emptyList(), existingOverlapRow.issues.single().relatedRowNumbers)
        assertEquals(existing.activity!!.id.toString(), existingOverlapRow.issues.single().relatedActivityId)

        val alreadyImportedRow = rowsByNum.getValue(6)
        assertEquals("DUPLICATE", alreadyImportedRow.state)
        assertEquals("ALREADY_IMPORTED", alreadyImportedRow.issues.single().code)
        assertEquals(6, alreadyImportedRow.issues.single().sourceRowNumber)
        assertEquals(existing.activity.id.toString(), alreadyImportedRow.issues.single().relatedActivityId)
    }

    @Test
    fun `batch review is idempotent on retry and reset-review restarts review cleanly`() {
        // Same number + route + local date as an existing flight (but a different, non-overlapping time) needs review.
        listOf(Triple("LO202", "KRK" to "FRA", "05:00" to "06:40"), Triple("LO203", "FRA" to "CDG", "12:00" to "13:30")).forEach { (number, route, times) ->
            manualFlights.create(
                userId,
                ManualFlightCommand(
                    clientMutationId = UUID.randomUUID(),
                    flightNumber = number,
                    originIata = route.first,
                    destinationIata = route.second,
                    departure = ManualFlightMoment("2025-06-01T${times.first}"),
                    arrival = ManualFlightMoment("2025-06-01T${times.second}"),
                    status = FlightStatus.COMPLETED
                )
            )
        }
        val csv = listOf(
            header,
            "LO201,KRK,FRA,2025-06-01T08:00,Europe/Warsaw,+02:00,2025-06-01T09:40,Europe/Berlin,+02:00",
            "LO202,KRK,FRA,2025-06-01T14:00,Europe/Warsaw,+02:00,2025-06-01T15:40,Europe/Berlin,+02:00",
            "LO203,FRA,CDG,2025-06-01T16:00,Europe/Berlin,+02:00,2025-06-01T17:30,Europe/Paris,+02:00"
        ).joinToString("\n")

        val preview = imports.preview(userId, csv)
        assertEquals("PREVIEWED", preview.status)
        assertEquals(2, preview.rows.count { it.state == "REQUIRES_REVIEW" })

        // Re-uploading the same CSV is idempotent and returns the same batch
        val samePreview = imports.preview(userId, csv)
        assertEquals(preview.batchId, samePreview.batchId)

        // Batch skip both review rows
        val decisions = listOf(CsvReviewDecision(3, keep = false), CsvReviewDecision(4, keep = false))
        val reviewed = imports.review(userId, preview.batchId, decisions)
        assertEquals("SKIPPED", reviewed.rows.first { it.rowNumber == 3 }.state)
        assertTrue(reviewed.rows.first { it.rowNumber == 3 }.reviewed)
        assertEquals("SKIPPED", reviewed.rows.first { it.rowNumber == 4 }.state)

        // Retrying the exact same review request is idempotent
        val retried = imports.review(userId, preview.batchId, decisions)
        assertEquals("SKIPPED", retried.rows.first { it.rowNumber == 3 }.state)
        assertEquals("SKIPPED", retried.rows.first { it.rowNumber == 4 }.state)

        // User can change mind on a reviewed row before commit
        val flipped = imports.review(userId, preview.batchId, listOf(CsvReviewDecision(3, keep = true)))
        assertEquals("READY", flipped.rows.first { it.rowNumber == 3 }.state)
        assertTrue(flipped.rows.first { it.rowNumber == 3 }.reviewed)

        // Reset review returns reviewed rows back to REQUIRES_REVIEW (and leaves unreviewed row 2 READY)
        val reset = imports.resetReview(userId, preview.batchId)
        assertEquals("READY", reset.rows.first { it.rowNumber == 2 }.state)
        assertEquals("REQUIRES_REVIEW", reset.rows.first { it.rowNumber == 3 }.state)
        assertEquals(false, reset.rows.first { it.rowNumber == 3 }.reviewed)
        assertEquals("REQUIRES_REVIEW", reset.rows.first { it.rowNumber == 4 }.state)

        // Reset review is idempotent
        val resetAgain = imports.resetReview(userId, preview.batchId)
        assertEquals("REQUIRES_REVIEW", resetAgain.rows.first { it.rowNumber == 3 }.state)

        // Skip rows 3 & 4 and commit
        imports.review(userId, preview.batchId, decisions)
        val committed = imports.commit(userId, preview.batchId)
        assertEquals("COMMITTED", committed.status)
        assertEquals(1, committed.rows.count { it.state == "COMMITTED" })
        assertEquals(2, committed.rows.count { it.state == "SKIPPED" })

        // Resetting or reviewing an already-committed batch is rejected with 409 Conflict
        assertFailsWith<ConflictException> { imports.resetReview(userId, preview.batchId) }
        assertFailsWith<ConflictException> { imports.review(userId, preview.batchId, decisions) }
    }

    @Test
    fun `same file is isolated by user and never reuses an older unfinished batch after a newer commit`() {
        val csv = listOf(
            header,
            "LO501,KRK,FRA,2025-07-01T08:00,Europe/Warsaw,+02:00,2025-07-01T09:40,Europe/Berlin,+02:00"
        ).joinToString("\n")

        val firstUserBatch = imports.stagePreview(userId, csv).batchId
        val secondUserBatch = imports.stagePreview(otherUserId, csv).batchId
        assertNotEquals(firstUserBatch, secondUserBatch)
        assertEquals(firstUserBatch, imports.stagePreview(userId, csv).batchId)
        assertEquals(secondUserBatch, imports.stagePreview(otherUserId, csv).batchId)

        val digest = MessageDigest.getInstance("SHA-256").digest(csv.toByteArray()).joinToString("") { "%02x".format(it) }
        jdbc.update(
            """INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema)
               VALUES (?, ?, ?, ?, 'COMMITTED', 'NATIVE')""".trimIndent(),
            UUID.randomUUID(),
            userId,
            csv,
            digest,
        )
        assertNotEquals(firstUserBatch, imports.stagePreview(userId, csv).batchId)
    }

    @Test
    fun `repeated and concurrent commits are idempotent and create no duplicate flights`() {
        val csv = listOf(
            header,
            "LO501,KRK,FRA,2025-07-01T08:00,Europe/Warsaw,+02:00,2025-07-01T09:40,Europe/Berlin,+02:00",
            "LO502,FRA,CDG,2025-07-02T08:00,Europe/Berlin,+02:00,2025-07-02T09:30,Europe/Paris,+02:00"
        ).joinToString("\n")

        val preview = imports.preview(userId, csv)

        // Concurrent commit race from 2 threads
        val latch = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = List(2) {
                pool.submit(Callable {
                    latch.await()
                    imports.commit(userId, preview.batchId)
                })
            }
            latch.countDown()
            val results = futures.map { it.get() }
            results.forEach { result ->
                assertEquals("COMMITTED", result.status)
                assertEquals(2, result.rows.count { it.state == "COMMITTED" })
            }
        } finally {
            pool.shutdownNow()
        }

        // Subsequent sequential repeated commit is also idempotent
        val repeated = imports.commit(userId, preview.batchId)
        assertEquals("COMMITTED", repeated.status)
        assertEquals(2, repeated.rows.count { it.state == "COMMITTED" })

        val flightCount = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId)
        assertEquals(2, flightCount)
    }

    @Test
    fun `large 5000-row CSV commits and confirms every past flight in one request`() {
        val startDate = LocalDate.of(2006, 1, 1)
        val dataRows = (0 until 5000).map { i ->
            val date = startDate.plusDays(i.toLong())
            val flightNum = "LO${10000 + i}"
            val (origin, dest) = if (i % 2 == 0) "KRK" to "FRA" else "FRA" to "KRK"
            "$flightNum,$origin,$dest,${date}T08:00,UTC,+00:00,${date}T09:40,UTC,+00:00"
        }
        val csv = (listOf(header) + dataRows).joinToString("\n")

        val preview = imports.preview(userId, csv)
        assertEquals("PREVIEWED", preview.status)
        assertEquals(5000, preview.rows.size)
        assertEquals(5000, preview.rows.count { it.state == "READY" })

        val committed = imports.commit(userId, preview.batchId)
        assertEquals("COMMITTED", committed.status)
        assertEquals(5000, committed.rows.count { it.state == "COMMITTED" })

        // Repeated commit on the large batch is idempotent
        val repeated = imports.commit(userId, preview.batchId)
        assertEquals("COMMITTED", repeated.status)

        val flightCount = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, userId)
        assertEquals(5000, flightCount)

        val confirmed = confirmations.confirm(
            userId,
            preview.batchId,
            ImportedFlightConfirmFlownRequest(
                confirmationId = UUID.randomUUID(),
                affirmFileTimes = ImportedFlightTimesAffirmation.ALL_PAST,
                expectedEligibleCount = 5000,
            ),
        )
        assertEquals(5000, confirmed.accepted)
        assertEquals(
            5000,
            jdbc.queryForObject(
                "SELECT count(*) FROM flight_activity WHERE user_id = ? AND flight_status = 'COMPLETED'",
                Int::class.java,
                userId,
            ),
        )
    }

    @Test
    fun `selected imported flights confirm once reject stale versions and roll back overlaps`() {
        val csv = listOf(
            header,
            "LO601,KRK,FRA,2025-08-01T08:00,Europe/Warsaw,+02:00,2025-08-01T09:40,Europe/Berlin,+02:00",
            "LO602,FRA,CDG,2025-08-02T08:00,Europe/Berlin,+02:00,2025-08-02T09:30,Europe/Paris,+02:00"
        ).joinToString("\n")
        val batchId = imports.commit(userId, imports.preview(userId, csv).batchId).batchId
        val rows = committedRows(batchId)
        assertEquals(2, rows.size)
        assertEquals(listOf("UNCONFIRMED", "UNCONFIRMED"), imports.readPreview(userId, batchId).rows.map { it.flightStatus })

        val request = ImportedFlightConfirmFlownRequest(
            confirmationId = UUID.randomUUID(),
            rows = rows.map { (rowNumber, rowVersion, activityId) ->
                ImportedFlightSelectedRow(
                    activityId = activityId,
                    rowVersion = rowVersion,
                    actualDeparture = FlightMomentInput("2025-08-0${rowNumber}T09:00", "UTC", "+00:00"),
                    actualArrival = FlightMomentInput("2025-08-0${rowNumber}T11:00", "UTC", "+00:00"),
                )
            },
        )
        val result = confirmations.confirm(userId, batchId, request)
        assertEquals(2, result.accepted)
        assertEquals(listOf("COMPLETED", "COMPLETED"), imports.readPreview(userId, batchId).rows.map { it.flightStatus })
        assertTrue(result.totalDiscoveries > 0)
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count(*) FROM flight_activity WHERE user_id = ? AND flight_status = 'COMPLETED' AND actual_departure_source = 'MANUAL_USER'",
                Int::class.java,
                userId,
            ),
        )

        val retry = confirmations.confirm(userId, batchId, request)
        assertEquals(ConfirmedChangeDto(), retry)
        assertFailsWith<ConflictException> {
            val changed = request.rows.first().copy(actualArrival = FlightMomentInput("2025-08-01T11:30", "UTC", "+00:00"))
            confirmations.confirm(userId, batchId, request.copy(rows = listOf(changed) + request.rows.drop(1)))
        }
        assertFailsWith<ConflictException> {
            confirmations.confirm(userId, batchId, request.copy(rows = request.rows.map { it.copy(rowVersion = it.rowVersion - 1) }))
        }

        val overlapping = listOf(
            header,
            "LO701,KRK,FRA,2025-09-01T08:00,Europe/Warsaw,+02:00,2025-09-01T09:40,Europe/Berlin,+02:00",
            "LO702,FRA,CDG,2025-09-02T08:00,Europe/Berlin,+02:00,2025-09-02T09:30,Europe/Paris,+02:00"
        ).joinToString("\n")
        val overlapBatch = imports.commit(userId, imports.preview(userId, overlapping).batchId).batchId
        val overlapRows = committedRows(overlapBatch)
        assertFailsWith<ConflictException> {
            confirmations.confirm(
                userId,
                overlapBatch,
                ImportedFlightConfirmFlownRequest(
                    confirmationId = UUID.randomUUID(),
                    rows = overlapRows.map { (rowNumber, rowVersion, activityId) ->
                        ImportedFlightSelectedRow(
                            activityId = activityId,
                            rowVersion = rowVersion,
                            actualDeparture = FlightMomentInput("2025-09-10T10:00", "UTC", "+00:00"),
                            actualArrival = FlightMomentInput("2025-09-10T12:00", "UTC", "+00:00"),
                        )
                    },
                ),
            )
        }
        assertEquals(
            0,
            jdbc.queryForObject(
                "SELECT count(*) FROM csv_import_row WHERE batch_id = ? AND row_version > 1",
                Int::class.java,
                overlapBatch,
            ),
        )
        assertEquals(
            0,
            jdbc.queryForObject(
                "SELECT count(*) FROM flight_activity WHERE activity_id IN (SELECT committed_activity_id FROM csv_import_row WHERE batch_id = ?) AND flight_status = 'COMPLETED'",
                Int::class.java,
                overlapBatch,
            ),
        )
    }

    @Test
    fun `all past imported flights confirm once skip future rows and stay idempotent under concurrent requests`() {
        val csv = listOf(
            header,
            "LO801,KRK,FRA,2025-10-01T08:00,Europe/Warsaw,+02:00,2025-10-01T09:40,Europe/Berlin,+02:00",
            "LO802,FRA,CDG,2025-10-02T08:00,Europe/Berlin,+02:00,2025-10-02T09:30,Europe/Paris,+02:00",
            "LO803,CDG,KRK,2100-10-03T08:00,Europe/Paris,+02:00,2100-10-03T10:30,Europe/Warsaw,+02:00"
        ).joinToString("\n")
        val batchId = imports.commit(userId, imports.preview(userId, csv).batchId).batchId
        val wrongCount = ImportedFlightConfirmFlownRequest(
            confirmationId = UUID.randomUUID(),
            affirmFileTimes = ImportedFlightTimesAffirmation.ALL_PAST,
            expectedEligibleCount = 1,
        )
        assertFailsWith<ConflictException> { confirmations.confirm(userId, batchId, wrongCount) }

        val request = wrongCount.copy(expectedEligibleCount = 2)
        val latch = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = List(2) {
                pool.submit(Callable { confirmations.confirm(userId, batchId, request) })
            }
            latch.countDown()
            val results = futures.map { it.get() }
            assertEquals(listOf(2, 0), results.map { it.accepted }.sortedDescending())
            assertEquals(0, results.first { it.accepted == 0 }.totalDiscoveries)
        } finally {
            pool.shutdownNow()
        }

        val sources = jdbc.queryForList(
            "SELECT actual_departure_source FROM flight_activity WHERE user_id = ? AND flight_status = 'COMPLETED'",
            String::class.java,
            userId,
        )
        assertEquals(listOf("USER_AFFIRMED_FILE_TIMES", "USER_AFFIRMED_FILE_TIMES"), sources)
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count(*) FROM flight_activity WHERE user_id = ? AND flight_status = 'UNCONFIRMED'",
                Int::class.java,
                userId,
            ),
        )

        val manualFlight = committedRows(batchId).first()
        val manualDeparture = FlightMomentInput("2025-10-01T10:00", "UTC", "+00:00")
        val manualArrival = FlightMomentInput("2025-10-01T12:00", "UTC", "+00:00")
        corrections.correct(
            userId,
            manualFlight.third,
            FlightCorrectionCommand(
                expectedVersion = 1,
                status = FlightStatus.COMPLETED,
                actualDeparture = manualDeparture,
                actualArrival = manualArrival,
            ),
        )
        val afterManualRetry = confirmations.confirm(userId, batchId, request)
        assertEquals(ConfirmedChangeDto(), afterManualRetry)
        assertEquals(
            manualDeparture.localDateTime,
            jdbc.queryForObject(
                "SELECT to_char(actual_departure_local, 'YYYY-MM-DD\"T\"HH24:MI') FROM flight_activity WHERE activity_id = ?",
                String::class.java,
                manualFlight.third,
            ),
        )
    }

    @Test
    fun `a newly eligible cohort with the same count requires a distinct confirmation`() {
        val csv = listOf(
            header,
            "LO851,KRK,FRA,2025-10-01T08:00,Europe/Warsaw,+02:00,2025-10-01T09:40,Europe/Berlin,+02:00",
            "LO852,FRA,CDG,2025-10-03T08:00,Europe/Berlin,+02:00,2025-10-03T09:30,Europe/Paris,+02:00",
        ).joinToString("\n")
        val batchId = imports.commit(userId, imports.preview(userId, csv).batchId).batchId
        val first = ImportedFlightConfirmFlownRequest(
            confirmationId = UUID.randomUUID(),
            affirmFileTimes = ImportedFlightTimesAffirmation.ALL_PAST,
            expectedEligibleCount = 1,
        )
        val beforeSecond = java.time.Instant.parse("2025-10-02T00:00:00Z")
        val afterSecond = java.time.Instant.parse("2025-10-04T00:00:00Z")
        assertEquals(1, confirmations.confirm(userId, batchId, first, beforeSecond).accepted)
        assertEquals(0, confirmations.confirm(userId, batchId, first, afterSecond).accepted)
        val next = first.copy(confirmationId = UUID.randomUUID())
        assertEquals(1, confirmations.confirm(userId, batchId, next, afterSecond).accepted)
        assertEquals(0, confirmations.confirm(userId, batchId, first, afterSecond).accepted)
        assertEquals(0, confirmations.confirm(userId, batchId, next, afterSecond).accepted)
    }

    @Test
    fun `selected confirmation rejects duplicates foreign rows date-only rows cancelled rows and the row cap`() {
        val csv = listOf(
            header,
            "LO901,KRK,FRA,2025-11-01T08:00,Europe/Warsaw,+01:00,2025-11-01T09:40,Europe/Berlin,+01:00",
            "LO902,FRA,CDG,2025-11-02T08:00,Europe/Berlin,+01:00,2025-11-02T09:30,Europe/Paris,+01:00"
        ).joinToString("\n")
        val batchId = imports.commit(userId, imports.preview(userId, csv).batchId).batchId
        val rows = committedRows(batchId)

        val duplicateSelection = ImportedFlightSelectedRow(
            activityId = rows.first().third,
            rowVersion = rows.first().second,
            actualDeparture = FlightMomentInput("2025-11-01T09:00", "UTC", "+00:00"),
            actualArrival = FlightMomentInput("2025-11-01T11:00", "UTC", "+00:00"),
        )
        assertFailsWith<ConflictException> {
            confirmations.confirm(
                userId,
                batchId,
                ImportedFlightConfirmFlownRequest(confirmationId = UUID.randomUUID(), rows = listOf(duplicateSelection, duplicateSelection)),
            )
        }

        val foreignCsv = listOf(
            header,
            "LO903,CDG,KRK,2025-11-03T08:00,Europe/Paris,+01:00,2025-11-03T10:30,Europe/Warsaw,+01:00"
        ).joinToString("\n")
        val foreignBatch = imports.commit(userId, imports.preview(userId, foreignCsv).batchId).batchId
        val foreignRow = committedRows(foreignBatch).first()
        assertFailsWith<ConflictException> {
            confirmations.confirm(
                userId,
                batchId,
                ImportedFlightConfirmFlownRequest(
                    confirmationId = UUID.randomUUID(),
                    rows = listOf(
                        ImportedFlightSelectedRow(
                            activityId = foreignRow.third,
                            rowVersion = foreignRow.second,
                            actualDeparture = duplicateSelection.actualDeparture,
                            actualArrival = duplicateSelection.actualArrival,
                        )
                    ),
                ),
            )
        }

        val dateOnlyCsv = listOf(
            "Airline,Flight,From,To,Departure,Arrival",
            "LH,1363,KRK,FRA,2022-06-10,2022-06-10"
        ).joinToString("\n")
        val dateOnlyBatch = imports.commit(userId, imports.preview(userId, dateOnlyCsv).batchId).batchId
        val dateOnlyRow = committedRows(dateOnlyBatch).first()
        assertFailsWith<ConflictException> {
            confirmations.confirm(
                userId,
                dateOnlyBatch,
                ImportedFlightConfirmFlownRequest(
                    confirmationId = UUID.randomUUID(),
                    rows = listOf(
                        ImportedFlightSelectedRow(
                            activityId = dateOnlyRow.third,
                            rowVersion = dateOnlyRow.second,
                            actualDeparture = duplicateSelection.actualDeparture,
                            actualArrival = duplicateSelection.actualArrival,
                        )
                    ),
                ),
            )
        }

        corrections.correct(
            userId,
            rows.first().third,
            FlightCorrectionCommand(expectedVersion = 0, status = FlightStatus.CANCELLED),
        )
        assertFailsWith<ConflictException> {
            confirmations.confirm(userId, batchId, ImportedFlightConfirmFlownRequest(confirmationId = UUID.randomUUID(), rows = listOf(duplicateSelection)))
        }

        val capDataRows = (0 until 101).map { index ->
            val date = LocalDate.of(2024, 1, 1).plusDays(index.toLong())
            "LO${1000 + index},KRK,FRA,${date}T08:00,UTC,+00:00,${date}T09:40,UTC,+00:00"
        }
        val capCsv = (listOf(header) + capDataRows).joinToString("\n")
        val capBatch = imports.commit(userId, imports.preview(userId, capCsv).batchId).batchId
        assertFailsWith<IllegalArgumentException> {
            confirmations.confirm(
                userId,
                capBatch,
                ImportedFlightConfirmFlownRequest(
                    confirmationId = UUID.randomUUID(),
                    rows = committedRows(capBatch).map { (rowNumber, rowVersion, activityId) ->
                        ImportedFlightSelectedRow(
                            activityId = activityId,
                            rowVersion = rowVersion,
                            actualDeparture = FlightMomentInput("2025-12-0${rowNumber}T09:00", "UTC", "+00:00"),
                            actualArrival = FlightMomentInput("2025-12-0${rowNumber}T11:00", "UTC", "+00:00"),
                        )
                    },
                ),
            )
        }
    }

    private fun committedRows(batchId: UUID): List<Triple<Int, Long, UUID>> =
        jdbc.query(
            """SELECT row_number, row_version, committed_activity_id
               FROM csv_import_row
              WHERE batch_id = ? AND row_state = 'COMMITTED'
              ORDER BY row_number""".trimIndent(),
            { rs, _ -> Triple(rs.getInt(1), rs.getLong(2), rs.getObject(3, UUID::class.java)) },
            batchId,
        )

    @Test
    fun `reset-review endpoint allows browser CORS preflight from allowed local origin`() {
        val batchId = UUID.randomUUID()
        val allowed = HttpRequest.newBuilder(URI("http://localhost:$port/api/v1/imports/flights/csv/$batchId/reset-review"))
            .header("Origin", "http://localhost:8080")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "Authorization, Content-Type")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val response = http.send(allowed, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertEquals("http://localhost:8080", response.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertNotNull(response.headers().firstValue("Access-Control-Allow-Methods").orElse(null))

        val disallowed = HttpRequest.newBuilder(URI("http://localhost:$port/api/v1/imports/flights/csv/$batchId/reset-review"))
            .header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "POST")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        assertEquals(403, http.send(disallowed, HttpResponse.BodyHandlers.ofString()).statusCode())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_csv_import_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

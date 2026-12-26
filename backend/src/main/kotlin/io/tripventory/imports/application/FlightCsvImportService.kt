package io.tripventory.imports.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

@Service
class FlightCsvImportService(
    private val jdbc: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    private val staging: CsvImportStaging,
    private val committer: CsvImportCommitter,
) {
    @Transactional
    fun preview(userId: UUID, csvText: String): CsvImportPreview {
        val staged = stagePreview(userId, csvText)
        return readPreview(userId, staged.batchId).copy(reused = staged.reused)
    }

    /** Stages the file without loading its rows; backs the compact view (`TV-326`). */
    @Transactional
    fun stagePreview(userId: UUID, csvText: String): StagedBatch =
        staging.stagePreview(userId, csvText)

    @Transactional
    fun review(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>): CsvImportPreview {
        applyReview(userId, batchId, decisions)
        return readPreview(userId, batchId)
    }

    /** Applies review decisions without loading rows; backs the compact view (`TV-326`). */
    @Transactional
    fun applyReview(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>) {
        require(decisions.size <= CsvImportStaging.MAX_DATA_ROWS) { "Too many review decisions" }
        require(decisions.map { it.rowNumber }.distinct().size == decisions.size) { "Duplicate row decisions are not allowed" }
        val status = committer.lockBatchStatus(userId, batchId)
        if (status == "COMMITTED") throw ConflictException("CSV import batch is already committed")
        decisions.forEach { decision ->
            if (!decision.keep) {
                // A broken (INVALID) row can only be removed from the import, never kept.
                val removed = jdbc.update(
                    "UPDATE csv_import_row SET row_state = 'SKIPPED', reviewed = TRUE, skipped_invalid = TRUE, row_version = row_version + 1 WHERE batch_id = ? AND row_number = ? AND row_state = 'INVALID'",
                    batchId, decision.rowNumber
                )
                if (removed == 1) return@forEach
            }
            val nextState = if (decision.keep) "READY" else "SKIPPED"
            val updated = jdbc.update(
                """UPDATE csv_import_row
                   SET row_state = ?, reviewed = TRUE, row_version = row_version + 1
                   WHERE batch_id = ? AND row_number = ?
                     AND skipped_invalid = FALSE
                     AND (row_state = 'REQUIRES_REVIEW' OR row_state IN ('READY', 'SKIPPED'))""".trimIndent(),
                nextState, batchId, decision.rowNumber
            )
            if (updated != 1) throw ConflictException("CSV row ${decision.rowNumber} is not waiting for review")
        }
    }

    @Transactional
    fun resetReview(userId: UUID, batchId: UUID): CsvImportPreview {
        applyResetReview(userId, batchId)
        return readPreview(userId, batchId)
    }

    /** Clears decisions without loading rows; backs the compact view (`TV-326`). */
    @Transactional
    fun applyResetReview(userId: UUID, batchId: UUID) {
        val status = committer.lockBatchStatus(userId, batchId)
        if (status == "COMMITTED") throw ConflictException("CSV import batch is already committed")
        jdbc.update(
            """UPDATE csv_import_row
               SET row_state = 'REQUIRES_REVIEW', reviewed = FALSE, row_version = row_version + 1
               WHERE batch_id = ? AND reviewed = TRUE AND skipped_invalid = FALSE AND row_state IN ('READY', 'SKIPPED')""".trimIndent(),
            batchId
        )
    }

    @Transactional
    fun commit(userId: UUID, batchId: UUID): CsvImportPreview {
        val result = applyCommit(userId, batchId)
        return readPreview(userId, batchId).copy(
            newlyCommittedCount = result.accepted + result.pending,
            newlyConfirmedActualCount = result.accepted,
        )
    }

    /** Commits the reviewed batch without loading rows; backs the compact view (`TV-326`). */
    @Transactional
    fun applyCommit(userId: UUID, batchId: UUID): io.tripventory.shared.api.ConfirmedChangeDto =
        committer.applyCommitInternal(userId, batchId, captureResult = false)

    /** Commits and returns bounded attributable discoveries (`?view=result`, `TV-331`). */
    @Transactional
    fun commitResult(userId: UUID, batchId: UUID): io.tripventory.shared.api.ConfirmedChangeDto =
        committer.applyCommitInternal(userId, batchId, captureResult = true)

    @Transactional(readOnly = true)
    fun readPreview(userId: UUID, batchId: UUID): CsvImportPreview {
        val batch = jdbc.query(
            "SELECT status, source_schema, requires_passenger_confirmation, passenger_confirmed, passenger_confirmed_name FROM csv_import_batch WHERE id = ? AND user_id = ?",
            { rs, _ ->
                BatchMeta(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getString(5))
            },
            batchId, userId
        ).firstOrNull() ?: throw NotFoundException("CSV import batch was not found")
        val rows = jdbc.query(
            "SELECT row_number, original_row, row_state, issues::text AS issues, flight_number, reviewed, origin_iata, destination_iata, departure_local, arrival_local, skipped_invalid, time_precision, departure_date, arrival_date, departure_span_start, passenger_hint, " +
                "(SELECT fa.flight_status FROM flight_activity fa WHERE fa.activity_id = r.committed_activity_id " +
                "AND fa.user_id = ?) AS flight_status FROM csv_import_row r WHERE batch_id = ? ORDER BY row_number",
            { rs, _ ->
                val issues: List<CsvImportIssue> = objectMapper.readValue(rs.getString("issues"), objectMapper.typeFactory.constructCollectionType(List::class.java, CsvImportIssue::class.java))
                val precision = rs.getString("time_precision")
                val spanStart = rs.getObject("departure_span_start", LocalDate::class.java)
                val depDisplay = when (precision) {
                    "MONTH" -> spanStart?.toString()?.take(7)
                    "YEAR" -> spanStart?.year?.toString()
                    else -> (rs.getObject("departure_local", LocalDateTime::class.java) ?: rs.getObject("departure_date", LocalDate::class.java))?.toString()
                }
                CsvImportRowPreview(
                    rowNumber = rs.getInt("row_number"),
                    originalRow = rs.getString("original_row"),
                    state = rs.getString("row_state"),
                    issues = issues,
                    flightNumber = rs.getString("flight_number"),
                    reviewed = rs.getBoolean("reviewed"),
                    originIata = rs.getString("origin_iata")?.trim(),
                    destinationIata = rs.getString("destination_iata")?.trim(),
                    departureLocal = depDisplay,
                    arrivalLocal = if (precision == "MONTH" || precision == "YEAR") null else (rs.getObject("arrival_local", LocalDateTime::class.java) ?: rs.getObject("arrival_date", LocalDate::class.java))?.toString(),
                    removed = rs.getBoolean("skipped_invalid"),
                    timePrecision = precision,
                    passengerHint = rs.getString("passenger_hint"),
                    flightStatus = rs.getString("flight_status")
                )
            }, userId, batchId
        )
        return CsvImportPreview(
            batchId = batchId,
            status = batch.status,
            rows = rows,
            sourceSchema = batch.sourceSchema,
            requiresPassengerConfirmation = batch.requiresPassengerConfirmation,
            passengerConfirmed = batch.passengerConfirmed,
            passengerConfirmedName = batch.passengerConfirmedName
        )
    }

    private data class BatchMeta(
        val status: String,
        val sourceSchema: String,
        val requiresPassengerConfirmation: Boolean,
        val passengerConfirmed: Boolean,
        val passengerConfirmedName: String?
    )
}

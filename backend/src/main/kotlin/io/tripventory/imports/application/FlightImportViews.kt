package io.tripventory.imports.application

import io.tripventory.common.NotFoundException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

/** A staged batch and whether an unfinished identical file was continued instead of a new batch (`TV-326`). */
data class StagedBatch(val batchId: UUID, val reused: Boolean = false)

/**
 * Compact batch state for `?view=compact`: status, schema, passenger gate and counts by row state.
 * Carries no rows and no original file text.
 */
data class CsvImportCompactView(
    val batchId: UUID,
    val status: String,
    val sourceSchema: String,
    val requiresPassengerConfirmation: Boolean,
    val passengerConfirmed: Boolean,
    val passengerConfirmedName: String?,
    val reused: Boolean,
    val totalRows: Int,
    val countsByState: Map<String, Int>
)

/** One row of a paged row listing. The original line is deliberately absent. */
data class CsvImportRowSummary(
    val rowNumber: Int,
    val state: String,
    val reviewed: Boolean,
    val removed: Boolean,
    val flightNumber: String?,
    val originIata: String?,
    val destinationIata: String?,
    val departureLocal: String?,
    val arrivalLocal: String?,
    val timePrecision: String,
    val passengerHint: String?,
    val issues: List<CsvImportIssue>,
    /** Set once a READY row is committed; the flight it created. */
    val activityId: String?,
    val flightStatus: String?,
    val rowVersion: Long
)

/** A page of rows ordered by row number; [nextCursor] is null on the last page. */
data class CsvImportRowPage(
    val batchId: UUID,
    val rows: List<CsvImportRowSummary>,
    val nextCursor: Int?
)

/** Read models for the compact import views (`TV-326`). None of these call `readPreview`. */
@Service
class FlightImportViews(private val jdbc: JdbcTemplate, private val objectMapper: ObjectMapper) {
    @Transactional(readOnly = true)
    fun compact(userId: UUID, batchId: UUID, reused: Boolean = false): CsvImportCompactView {
        val batch = batchMeta(userId, batchId)
        val counts = jdbc.query(
            "SELECT row_state, COUNT(*) AS n FROM csv_import_row WHERE batch_id = ? GROUP BY row_state",
            { rs, _ -> rs.getString("row_state") to rs.getInt("n") },
            batchId
        ).toMap()
        return CsvImportCompactView(
            batchId = batchId,
            status = batch.status,
            sourceSchema = batch.sourceSchema,
            requiresPassengerConfirmation = batch.requiresPassengerConfirmation,
            passengerConfirmed = batch.passengerConfirmed,
            passengerConfirmedName = batch.passengerConfirmedName,
            reused = reused,
            totalRows = counts.values.sum(),
            countsByState = counts
        )
    }

    /**
     * Pages rows by row number. [cursor] is the last row number already seen (0 for the first page);
     * [state] optionally filters to one row state. [limit] defaults to 30 and is capped at 100.
     */
    @Transactional(readOnly = true)
    fun rows(userId: UUID, batchId: UUID, state: String?, cursor: Int?, limit: Int?): CsvImportRowPage {
        batchMeta(userId, batchId)
        val pageSize = limit ?: DEFAULT_PAGE_SIZE
        require(pageSize in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        val after = cursor ?: 0
        require(after >= 0) { "cursor must not be negative" }
        if (state != null) require(state in ROW_STATES) { "Unknown row state: $state" }

        val stateClause = if (state == null) "" else "AND r.row_state = ?"
        val args = mutableListOf<Any>(batchId, after)
        if (state != null) args += state
        args += pageSize + 1
        val fetched = jdbc.query(
            """SELECT r.row_number, r.row_state, r.reviewed, r.skipped_invalid, r.flight_number, r.origin_iata,
                      r.destination_iata, r.departure_local, r.departure_date, r.arrival_local, r.arrival_date,
                      r.departure_span_start, r.time_precision, r.passenger_hint, r.issues::text AS issues, r.committed_activity_id,
                      r.row_version, fa.flight_status
               FROM csv_import_row r
               LEFT JOIN flight_activity fa ON fa.activity_id = r.committed_activity_id
               WHERE r.batch_id = ? AND r.row_number > ? $stateClause
               ORDER BY r.row_number
               LIMIT ?""".trimIndent(),
            { rs, _ ->
                val issues: List<CsvImportIssue> = objectMapper.readValue(
                    rs.getString("issues"),
                    objectMapper.typeFactory.constructCollectionType(List::class.java, CsvImportIssue::class.java)
                )
                val precision = rs.getString("time_precision")
                val spanStart = rs.getObject("departure_span_start", LocalDate::class.java)
                val depDisplay = when (precision) {
                    "MONTH" -> spanStart?.toString()?.take(7)
                    "YEAR" -> spanStart?.year?.toString()
                    else -> (rs.getObject("departure_local", LocalDateTime::class.java) ?: rs.getObject("departure_date", LocalDate::class.java))?.toString()
                }
                CsvImportRowSummary(
                    rowNumber = rs.getInt("row_number"),
                    state = rs.getString("row_state"),
                    reviewed = rs.getBoolean("reviewed"),
                    removed = rs.getBoolean("skipped_invalid"),
                    flightNumber = rs.getString("flight_number"),
                    originIata = rs.getString("origin_iata")?.trim(),
                    destinationIata = rs.getString("destination_iata")?.trim(),
                    departureLocal = depDisplay,
                    arrivalLocal = if (precision == "MONTH" || precision == "YEAR") null else (rs.getObject("arrival_local", LocalDateTime::class.java) ?: rs.getObject("arrival_date", LocalDate::class.java))?.toString(),
                    timePrecision = precision,
                    passengerHint = rs.getString("passenger_hint"),
                    issues = issues,
                    activityId = rs.getObject("committed_activity_id", UUID::class.java)?.toString(),
                    flightStatus = rs.getString("flight_status"),
                    rowVersion = rs.getLong("row_version")
                )
            },
            *args.toTypedArray()
        )
        val hasMore = fetched.size > pageSize
        val page = fetched.take(pageSize)
        return CsvImportRowPage(batchId, page, if (hasMore) page.last().rowNumber else null)
    }

    private data class BatchMeta(
        val status: String,
        val sourceSchema: String,
        val requiresPassengerConfirmation: Boolean,
        val passengerConfirmed: Boolean,
        val passengerConfirmedName: String?
    )

    private fun batchMeta(userId: UUID, batchId: UUID): BatchMeta =
        jdbc.query(
            "SELECT status, source_schema, requires_passenger_confirmation, passenger_confirmed, passenger_confirmed_name FROM csv_import_batch WHERE id = ? AND user_id = ?",
            { rs, _ -> BatchMeta(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getString(5)) },
            batchId, userId
        ).firstOrNull() ?: throw NotFoundException("CSV import batch was not found")

    private companion object {
        const val DEFAULT_PAGE_SIZE = 30
        const val MAX_PAGE_SIZE = 100
        val ROW_STATES = setOf("READY", "INVALID", "DUPLICATE", "REQUIRES_REVIEW", "SKIPPED", "COMMITTED")
    }
}

/** `?view=compact` selects the compact response; absent means the existing full payload (`TV-326`). */
fun importViewIsCompact(view: String?): Boolean {
    require(view == null || view == "compact") { "Unknown view: $view" }
    return view == "compact"
}

/** Commit response shapes: full preview (default), compact batch (`TV-326`), or confirmed-change result (`TV-331`). */
enum class ImportCommitView { FULL, COMPACT, RESULT }

fun parseImportCommitView(view: String?): ImportCommitView = when (view) {
    null -> ImportCommitView.FULL
    "compact" -> ImportCommitView.COMPACT
    "result" -> ImportCommitView.RESULT
    else -> throw IllegalArgumentException("Unknown view: $view")
}

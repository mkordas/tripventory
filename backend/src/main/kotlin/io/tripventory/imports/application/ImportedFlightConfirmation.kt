package io.tripventory.imports.application

import io.tripventory.aviation.application.AppliedFlightCorrection
import io.tripventory.aviation.application.CurrentFlight
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.time.LocalDateTime
import java.util.UUID

enum class ImportedFlightTimesAffirmation { ALL_PAST }

data class ImportedFlightSelectedRow(
    val activityId: UUID,
    val rowVersion: Long,
    val actualDeparture: FlightMomentInput,
    val actualArrival: FlightMomentInput,
)

data class ImportedFlightConfirmFlownRequest(
    val confirmationId: UUID,
    val rows: List<ImportedFlightSelectedRow> = emptyList(),
    val affirmFileTimes: ImportedFlightTimesAffirmation? = null,
    val expectedEligibleCount: Int? = null,
)

@Service
class ImportedFlightConfirmationService(
    private val jdbc: JdbcTemplate,
    private val flightRepository: FlightActivityRepository,
    private val corrections: FlightCorrectionService,
    private val confirmedChangeCapture: ConfirmedChangeCapture,
) {
    @Transactional
    fun confirm(
        userId: UUID,
        batchId: UUID,
        request: ImportedFlightConfirmFlownRequest,
        now: Instant = Instant.now(),
    ): ConfirmedChangeDto {
        require(request.rows.isEmpty() || request.affirmFileTimes == null) {
            "Choose either selected rows or all past file times"
        }
        require(request.rows.isNotEmpty() || request.affirmFileTimes != null) {
            "Choose either selected rows or all past file times"
        }
        if (request.rows.isNotEmpty()) {
            require(request.rows.size <= MAX_SELECTED_ROWS) { "At most $MAX_SELECTED_ROWS rows can be confirmed at once" }
            if (request.rows.map { it.activityId }.distinct().size != request.rows.size) {
                throw ConflictException("Each flight can be selected only once")
            }
            require(request.expectedEligibleCount == null) { "The eligible count applies only to all past file times" }
        } else {
            val count = requireNotNull(request.expectedEligibleCount) { "The expected eligible flight count is required" }
            require(count >= 0) { "The expected eligible flight count must be non-negative" }
        }

        flightRepository.lockUserTimeline(userId)
        lockBatch(userId, batchId)
        val fingerprint = fingerprintRequest(request)
        val previous = jdbc.queryForList(
            "SELECT request_fingerprint FROM csv_import_flight_confirmation WHERE batch_id = ? AND confirmation_id = ?",
            String::class.java, batchId, request.confirmationId,
        ).singleOrNull()
        if (previous != null) {
            if (previous != fingerprint) throw ConflictException("This confirmation ID was already used for a different request")
            return ConfirmedChangeDto()
        }

        val result = if (request.rows.isNotEmpty()) confirmSelected(userId, batchId, request.rows)
        else confirmAllPast(userId, batchId, requireNotNull(request.expectedEligibleCount), now)
        jdbc.update(
            "INSERT INTO csv_import_flight_confirmation (batch_id, confirmation_id, request_fingerprint) VALUES (?, ?, ?)",
            batchId, request.confirmationId, fingerprint,
        )
        return result
    }

    private fun fingerprintRequest(request: ImportedFlightConfirmFlownRequest): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(':'.code.toByte())
            digest.update(bytes)
        }
        if (request.rows.isEmpty()) {
            add(requireNotNull(request.affirmFileTimes).name)
            add(request.expectedEligibleCount.toString())
        } else {
            add("SELECTED")
            request.rows.sortedBy { it.activityId }.forEach { row ->
                add(row.activityId.toString())
                add(row.rowVersion.toString())
                for (time in listOf(row.actualDeparture, row.actualArrival)) {
                    add(time.localDateTime)
                    add(time.timeZoneId)
                    add(time.utcOffset)
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun confirmSelected(
        userId: UUID,
        batchId: UUID,
        selections: List<ImportedFlightSelectedRow>,
    ): ConfirmedChangeDto {
        val rows = loadRows(userId, batchId, selections.map { it.activityId })
        val selectionById = selections.associateBy { it.activityId }
        val missing = selections.map { it.activityId } - rows.map { it.activityId }.toSet()
        if (missing.isNotEmpty()) {
            throw ConflictException("Selected flights must all belong to this import batch")
        }

        rows.forEach { row ->
            val selection = selectionById.getValue(row.activityId)
            if (row.csvRowVersion != selection.rowVersion) {
                throw ConflictException("Import row ${row.rowNumber} changed on another device. Refresh it before confirming.")
            }
            validateSelectedRow(row)
        }
        return applyRows(
            userId = userId,
            batchId = batchId,
            rows = rows,
            commands = rows.associate { row ->
                val selection = selectionById.getValue(row.activityId)
                row.activityId to FlightCorrectionCommand(
                    expectedVersion = row.current.version,
                    status = FlightStatus.COMPLETED,
                    actualDeparture = selection.actualDeparture,
                    actualArrival = selection.actualArrival,
                )
            },
            departureLocals = rows.associate { row ->
                row.activityId to LocalDateTime.parse(selectionById.getValue(row.activityId).actualDeparture.localDateTime)
            },
            arrivalLocals = rows.associate { row ->
                row.activityId to LocalDateTime.parse(selectionById.getValue(row.activityId).actualArrival.localDateTime)
            },
            changeSource = MANUAL_USER,
            confirmedRowVersions = rows.associate { row -> row.activityId to selectionById.getValue(row.activityId).rowVersion },
            pendingCount = 0,
        )
    }

    private fun confirmAllPast(userId: UUID, batchId: UUID, expectedCount: Int, now: Instant): ConfirmedChangeDto {
        val rows = loadRows(userId, batchId, null)
        val unconfirmed = rows.filter { it.current.status == FlightStatus.UNCONFIRMED && !it.deleted && !it.softDeleted }
        val incomplete = unconfirmed.filter { !it.complete }
        if (incomplete.isNotEmpty()) {
            throw ConflictException("Import row ${incomplete.first().rowNumber} is incomplete. Review it before confirming file times.")
        }
        val eligible = unconfirmed.filter { it.arrivalInstant!!.isBefore(now) }
        val pending = unconfirmed.filter { !it.arrivalInstant!!.isBefore(now) }
        if (eligible.size != expectedCount) {
            throw ConflictException("The number of past flights awaiting confirmation changed. Refresh the import and try again.")
        }
        if (eligible.isEmpty()) return ConfirmedChangeDto()

        val result = applyRows(
            userId = userId,
            batchId = batchId,
            rows = eligible,
            commands = eligible.associate { row ->
                row.activityId to FlightCorrectionCommand(
                    expectedVersion = row.current.version,
                    status = FlightStatus.COMPLETED,
                    actualDeparture = FlightMomentInput(row.departureLocal!!.toString(), row.departureZone!!, row.departureOffset!!),
                    actualArrival = FlightMomentInput(row.arrivalLocal!!.toString(), row.arrivalZone!!, row.arrivalOffset!!),
                )
            },
            departureLocals = eligible.associate { row -> row.activityId to row.departureLocal!! },
            arrivalLocals = eligible.associate { row -> row.activityId to row.arrivalLocal!! },
            changeSource = USER_AFFIRMED_FILE_TIMES,
            confirmedRowVersions = eligible.associate { row -> row.activityId to row.csvRowVersion },
            pendingCount = pending.size,
        )
        jdbc.update(
            """UPDATE csv_import_batch
               SET file_times_confirmed_at = now(),
                   file_times_confirmed_count = ?
             WHERE id = ? AND user_id = ?""".trimIndent(),
            eligible.size, batchId, userId
        )
        return result
    }

    private fun applyRows(
        userId: UUID,
        batchId: UUID,
        rows: List<ImportedFlightRow>,
        commands: Map<UUID, FlightCorrectionCommand>,
        departureLocals: Map<UUID, LocalDateTime>,
        arrivalLocals: Map<UUID, LocalDateTime>,
        changeSource: String,
        confirmedRowVersions: Map<UUID, Long>,
        pendingCount: Int,
    ): ConfirmedChangeDto {
        val baseline = confirmedChangeCapture.loadBaseline(userId)
        val activeIntervals = flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        val relations = flightRepository.findRelationsForUser(userId)
        val addedFlights = mutableListOf<FlightSegmentFact>()
        val targetIds = rows.mapTo(mutableSetOf()) { it.activityId.toString() }
        activeIntervals.removeAll { it.id.value in targetIds }
        rows.forEach { row ->
            val applied = corrections.applyLocked(
                userId = userId,
                flightId = row.activityId,
                command = commands.getValue(row.activityId),
                current = row.current,
                existing = activeIntervals,
                relations = relations,
                changeSource = changeSource,
                timeSource = changeSource,
            )
            val interval = requireNotNull(applied.interval)
            activeIntervals += interval
            jdbc.update(
                """UPDATE csv_import_row
                   SET row_version = row_version + 1,
                       flown_confirmed_at = now(),
                       flown_confirmed_row_version = ?
                 WHERE batch_id = ? AND row_number = ? AND row_version = ?""".trimIndent(),
                confirmedRowVersions.getValue(row.activityId), batchId, row.rowNumber, row.csvRowVersion
            ).also { if (it != 1) throw ConflictException("Import row ${row.rowNumber} changed. Refresh it before confirming.") }
            addedFlights += flightFact(row, departureLocals.getValue(row.activityId), arrivalLocals.getValue(row.activityId), applied)
        }

        return confirmedChangeCapture.capture(
            userId = userId,
            baseline = baseline,
            delta = ConfirmedChangeDelta(addedFlights = addedFlights),
            counts = ConfirmedChangeCounts(accepted = rows.size, pending = pendingCount),
        )
    }

    private fun validateSelectedRow(row: ImportedFlightRow) {
        if (row.deleted || row.softDeleted) throw ConflictException("Import row ${row.rowNumber} is no longer available")
        if (!row.complete) throw ConflictException("Import row ${row.rowNumber} is incomplete")
        when (row.current.status) {
            FlightStatus.UNCONFIRMED -> Unit
            FlightStatus.CANCELLED, FlightStatus.DIVERTED -> throw ConflictException(
                "Import row ${row.rowNumber} is ${row.current.status.name.lowercase().replaceFirstChar { it.uppercase() }} and cannot be confirmed as flown"
            )
            else -> throw ConflictException("Import row ${row.rowNumber} is not awaiting confirmation")
        }
    }

    private fun flightFact(
        row: ImportedFlightRow,
        departureLocal: LocalDateTime,
        arrivalLocal: LocalDateTime,
        applied: AppliedFlightCorrection,
    ): FlightSegmentFact {
        val interval = requireNotNull(applied.interval)
        return FlightSegmentFact(
            id = row.activityId.toString(),
            departureAirportId = row.originAirportId.toString(),
            arrivalAirportId = row.destinationAirportId.toString(),
            precision = FlightPrecision.TIMED,
            departLocalDate = kotlinx.datetime.LocalDate(
                departureLocal.year, departureLocal.monthValue, departureLocal.dayOfMonth
            ),
            arriveLocalDate = kotlinx.datetime.LocalDate(
                arrivalLocal.year, arrivalLocal.monthValue, arrivalLocal.dayOfMonth
            ),
            departUtcMs = interval.range.startEpochMillis,
            arriveUtcMs = interval.range.endEpochMillis,
        )
    }

    private fun lockBatch(userId: UUID, batchId: UUID): UUID =
        jdbc.queryForList(
            "SELECT id FROM csv_import_batch WHERE id = ? AND user_id = ? FOR UPDATE",
            UUID::class.java, batchId, userId,
        ).singleOrNull() ?: throw NotFoundException("Import batch was not found")

    private fun loadRows(
        userId: UUID,
        batchId: UUID,
        activityIds: Collection<UUID>?,
    ): List<ImportedFlightRow> {
        val placeholders = activityIds?.joinToString { "?" }
        val activityClause = if (placeholders == null) "" else "AND r.committed_activity_id IN ($placeholders)"
        val arguments = mutableListOf(batchId)
        if (activityIds != null) arguments += activityIds
        return jdbc.query(
            """SELECT r.row_number, r.row_version, r.committed_activity_id,
                      r.departure_local, r.departure_zone, r.departure_offset, r.arrival_local,
                      r.arrival_zone, r.arrival_offset,
                      f.origin_airport_id, f.destination_airport_id,
                      f.flight_status, f.actual_departure_at, f.actual_arrival_at,
                      f.actual_aircraft_registration, f.actual_destination_airport_id,
                      destination.current_iata_code AS scheduled_destination_iata,
                      a.row_version AS activity_version, a.deleted_at, a.status AS activity_status,
                      f.scheduled_departure_at, f.scheduled_arrival_at
                 FROM csv_import_row r
                 JOIN activity a ON a.id = r.committed_activity_id AND a.user_id = ?
                 JOIN flight_activity f ON f.activity_id = r.committed_activity_id AND f.user_id = ?
                 JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
                WHERE r.batch_id = ? AND r.committed_activity_id IS NOT NULL
                  AND r.time_precision = 'EXACT_INSTANT' $activityClause
                ORDER BY r.row_number
                FOR UPDATE OF r, a, f""".trimIndent(),
            { rs, _ ->
                val departureInstant = rs.getTimestamp("scheduled_departure_at")?.toInstant()
                val arrivalInstant = rs.getTimestamp("scheduled_arrival_at")?.toInstant()
                ImportedFlightRow(
                    rowNumber = rs.getInt("row_number"),
                    csvRowVersion = rs.getLong("row_version"),
                    activityId = rs.getObject("committed_activity_id", UUID::class.java),
                    departureLocal = rs.getObject("departure_local", LocalDateTime::class.java),
                    departureZone = rs.getString("departure_zone"),
                    departureOffset = rs.getString("departure_offset"),
                    arrivalLocal = rs.getObject("arrival_local", LocalDateTime::class.java),
                    arrivalZone = rs.getString("arrival_zone"),
                    arrivalOffset = rs.getString("arrival_offset"),
                    originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
                    destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
                    deleted = rs.getTimestamp("deleted_at") != null,
                    softDeleted = rs.getString("activity_status") == "SOFT_DELETED",
                    arrivalInstant = arrivalInstant,
                    current = CurrentFlight(
                        status = FlightStatus.valueOf(rs.getString("flight_status")),
                        actualDeparture = rs.getTimestamp("actual_departure_at")?.toInstant(),
                        actualArrival = rs.getTimestamp("actual_arrival_at")?.toInstant(),
                        registration = rs.getString("actual_aircraft_registration"),
                        actualDestinationAirportId = rs.getObject("actual_destination_airport_id", UUID::class.java),
                        scheduledDestinationIata = rs.getString("scheduled_destination_iata")?.trim(),
                        version = rs.getLong("activity_version"),
                        scheduledDeparture = departureInstant ?: throw ConflictException("Import row ${rs.getInt("row_number")} is incomplete"),
                        scheduledArrival = arrivalInstant ?: throw ConflictException("Import row ${rs.getInt("row_number")} is incomplete"),
                    ),
                )
            },
            userId, userId, *arguments.toTypedArray()
        )
    }

    private data class ImportedFlightRow(
        val rowNumber: Int,
        val csvRowVersion: Long,
        val activityId: UUID,
        val departureLocal: LocalDateTime?,
        val departureZone: String?,
        val departureOffset: String?,
        val arrivalLocal: LocalDateTime?,
        val arrivalZone: String?,
        val arrivalOffset: String?,
        val originAirportId: UUID,
        val destinationAirportId: UUID,
        val deleted: Boolean,
        val softDeleted: Boolean,
        val arrivalInstant: Instant?,
        val current: CurrentFlight,
    ) {
        val complete: Boolean
            get() = departureLocal != null && departureZone != null && departureOffset != null &&
                arrivalLocal != null && arrivalZone != null && arrivalOffset != null
    }

    private companion object {
        const val MAX_SELECTED_ROWS = 100
        const val MANUAL_USER = "MANUAL_USER"
        const val USER_AFFIRMED_FILE_TIMES = "USER_AFFIRMED_FILE_TIMES"
    }
}

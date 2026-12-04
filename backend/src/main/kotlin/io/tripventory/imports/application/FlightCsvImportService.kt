package io.tripventory.imports.application

import tools.jackson.databind.ObjectMapper
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

 data class CsvImportIssue(val code: String, val message: String)
 data class CsvImportRowPreview(val rowNumber: Int, val originalRow: String, val state: String, val issues: List<CsvImportIssue>, val flightNumber: String?)
 data class CsvImportPreview(val batchId: UUID, val status: String, val rows: List<CsvImportRowPreview>)
 data class CsvReviewDecision(val rowNumber: Int, val keep: Boolean)

@Service
class FlightCsvImportService(
    private val jdbc: JdbcTemplate,
    private val airports: AirportCatalogService,
    private val flightRepository: FlightActivityRepository,
    private val objectMapper: ObjectMapper
) {
    private val requiredHeaders = listOf(
        "flight_number", "origin_iata", "destination_iata",
        "scheduled_departure_local", "scheduled_departure_zone", "scheduled_departure_offset",
        "scheduled_arrival_local", "scheduled_arrival_zone", "scheduled_arrival_offset"
    )

    @Transactional
    fun preview(userId: UUID, csvText: String): CsvImportPreview {
        require(csvText.isNotBlank()) { "CSV content is empty" }
        require(csvText.length <= 5_000_000) { "CSV content exceeds the 5 MB limit" }
        // Serialize digest lookup and staging per account; this prevents concurrent uploads of the
        // same file from creating two batches before the digest check completes.
        flightRepository.lockUserTimeline(userId)
        val digest = MessageDigest.getInstance("SHA-256").digest(csvText.toByteArray()).joinToString("") { "%02x".format(it) }
        val existingBatch = jdbc.query(
            "SELECT id, status FROM csv_import_batch WHERE user_id = ? AND content_sha256 = ? ORDER BY created_at DESC LIMIT 1",
            { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("status") }, userId, digest
        ).firstOrNull()
        if (existingBatch != null) return readPreview(userId, existingBatch.first)

        val records = Rfc4180Parser.parse(csvText)
        require(records.size >= 2) { "CSV must contain a header and at least one data row" }
        require(records.size - 1 <= 1000) { "CSV contains more than 1,000 data rows; split the file into smaller imports" }
        val headers = records.first().values.mapIndexed { index, value ->
            (if (index == 0) value.removePrefix("\uFEFF") else value).trim().lowercase()
        }
        val missing = requiredHeaders - headers.toSet()
        require(missing.isEmpty()) { "CSV is missing required columns: ${missing.joinToString(", ")}" }
        require(headers.distinct().size == headers.size) { "CSV contains duplicate column names" }
        val positions = headers.withIndex().associate { it.value to it.index }
        val batchId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status) VALUES (?, ?, ?, ?, 'PREVIEWED')",
            batchId, userId, csvText, digest
        )

        val priorFingerprints = mutableMapOf<String, Int>()
        val stagedIntervals = mutableListOf<ActivityInterval>()
        val existingIntervals = flightRepository.findActiveTimelineIntervals(userId)
        val relations = flightRepository.findRelationsForUser(userId)
        records.drop(1).forEach { record ->
            val parsed = validateRow(record, positions)
            var state = parsed.state
            val issues = parsed.issues.toMutableList()
            var duplicateOf: Int? = null
            if (parsed.departure != null && parsed.arrival != null && parsed.flightNumber != null && parsed.origin != null && parsed.destination != null) {
                val fingerprint = listOf(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.instant).joinToString("|")
                val sameBatch = priorFingerprints[fingerprint]
                if (sameBatch != null) {
                    state = "DUPLICATE"
                    duplicateOf = sameBatch
                    issues += CsvImportIssue("DUPLICATE_IN_FILE", "Exact duplicate of CSV row $sameBatch")
                } else {
                    val existingExact = jdbc.queryForObject(
                        """SELECT EXISTS(SELECT 1 FROM flight_activity WHERE user_id = ? AND flight_number = ?
                             AND origin_airport_id = (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?)
                             AND destination_airport_id = (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?)
                             AND scheduled_departure_at = ?)""".trimIndent(),
                        Boolean::class.java, userId, parsed.flightNumber, parsed.origin, parsed.destination, java.sql.Timestamp.from(parsed.departure.instant)
                    ) ?: false
                    val sameDayDifferentTime = jdbc.queryForObject(
                        """SELECT EXISTS(SELECT 1 FROM flight_activity f WHERE f.user_id = ? AND f.flight_number = ?
                             AND f.origin_airport_id = (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?)
                             AND f.destination_airport_id = (SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?)
                             AND f.scheduled_departure_local::date = ?)""".trimIndent(),
                        Boolean::class.java, userId, parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.localDateTime.toLocalDate()
                    ) ?: false
                    if (existingExact) {
                        state = "DUPLICATE"
                        issues += CsvImportIssue("ALREADY_IMPORTED", "An exact matching flight already exists in this travel log")
                    } else if (sameDayDifferentTime) {
                        state = "REQUIRES_REVIEW"
                        issues += CsvImportIssue("AMBIGUOUS_EXISTING_FLIGHT", "A flight with this number and route already exists on this local date")
                    } else if (state == "READY") {
                        priorFingerprints[fingerprint] = record.rowNumber
                        val interval = ActivityInterval(
                            ActivityId("csv-${batchId}-${record.rowNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                            ActivityStatus.PLANNED, TemporalRange(parsed.departure.instant.toEpochMilli(), parsed.arrival.instant.toEpochMilli())
                        )
                        val overlap = TimelineValidator.findUnexplainedOverlaps(interval, existingIntervals + stagedIntervals, relations)
                        if (overlap.isNotEmpty()) {
                            state = "REQUIRES_REVIEW"
                            issues += CsvImportIssue("TIMELINE_OVERLAP", "This flight overlaps an existing or earlier imported activity")
                        } else stagedIntervals += interval
                    }
                }
            }
            jdbc.update(
                """INSERT INTO csv_import_row(batch_id, row_number, original_row, flight_number, origin_iata, destination_iata,
                    departure_local, departure_zone, departure_offset, departure_at, arrival_local, arrival_zone, arrival_offset,
                    arrival_at, row_state, issues, duplicate_of_row)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""".trimIndent(),
                batchId, record.rowNumber, record.original, parsed.flightNumber, parsed.origin, parsed.destination,
                parsed.departure?.localDateTime, parsed.departure?.zoneId?.id, parsed.departure?.offset?.id, parsed.departure?.instant?.let(java.sql.Timestamp::from),
                parsed.arrival?.localDateTime, parsed.arrival?.zoneId?.id, parsed.arrival?.offset?.id, parsed.arrival?.instant?.let(java.sql.Timestamp::from),
                state, objectMapper.writeValueAsString(issues), duplicateOf
            )
        }
        return readPreview(userId, batchId)
    }

    @Transactional
    fun review(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>): CsvImportPreview {
        require(decisions.size <= 1000) { "Too many review decisions" }
        require(decisions.map { it.rowNumber }.distinct().size == decisions.size) { "Duplicate row decisions are not allowed" }
        requireBatch(userId, batchId)
        decisions.forEach { decision ->
            val nextState = if (decision.keep) "READY" else "SKIPPED"
            val updated = jdbc.update(
                "UPDATE csv_import_row SET row_state = ?, reviewed = TRUE WHERE batch_id = ? AND row_number = ? AND row_state = 'REQUIRES_REVIEW'",
                nextState, batchId, decision.rowNumber
            )
            if (updated != 1) throw ConflictException("CSV row ${decision.rowNumber} is not waiting for review")
        }
        return readPreview(userId, batchId)
    }

    @Transactional
    fun commit(userId: UUID, batchId: UUID): CsvImportPreview {
        requireBatch(userId, batchId)
        flightRepository.lockUserTimeline(userId)
        val rows = jdbc.query(
            "SELECT * FROM csv_import_row WHERE batch_id = ? AND row_state = 'READY' ORDER BY row_number FOR UPDATE",
            { rs, _ -> ImportRow(
                rs.getInt("row_number"), rs.getString("flight_number"), requireNotNull(rs.getString("origin_iata")).trim(), requireNotNull(rs.getString("destination_iata")).trim(),
                rs.getObject("departure_local", LocalDateTime::class.java), rs.getString("departure_zone"), rs.getString("departure_offset"), rs.getTimestamp("departure_at")?.toInstant(),
                rs.getObject("arrival_local", LocalDateTime::class.java), rs.getString("arrival_zone"), rs.getString("arrival_offset"), rs.getTimestamp("arrival_at")?.toInstant()
            ) }, batchId
        )
        val existing = flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        val relations = flightRepository.findRelationsForUser(userId)
        rows.forEach { row ->
            val values = row.toCandidateParts()
            val interval = ActivityInterval(ActivityId("csv-${batchId}-${row.rowNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                ActivityStatus.PLANNED, TemporalRange(values.departure.instant.toEpochMilli(), values.arrival.instant.toEpochMilli()))
            if (TimelineValidator.findUnexplainedOverlaps(interval, existing, relations).isNotEmpty()) {
                throw ConflictException("CSV row ${row.rowNumber} now conflicts with your timeline. Nothing was imported; review the preview again.")
            }
            val candidate = FlightCandidate(
                "CSV_IMPORT", "csv:$batchId:${row.rowNumber}", row.flightNumber, null, null,
                row.originIata, row.destinationIata, values.departure, values.arrival, null, "USER_IMPORTED_UNCONFIRMED"
            )
            val saved = flightRepository.save(FlightActivity(UUID.randomUUID(), userId, candidate, FlightStatus.UNCONFIRMED, java.time.Instant.now()))
            jdbc.update("UPDATE csv_import_row SET row_state = 'COMMITTED', committed_activity_id = ? WHERE batch_id = ? AND row_number = ?", saved.id, batchId, row.rowNumber)
            existing += interval.copy(id = ActivityId(saved.id.toString()))
        }
        jdbc.update(
            """UPDATE csv_import_batch SET status = CASE
                 WHEN EXISTS(SELECT 1 FROM csv_import_row WHERE batch_id = ? AND row_state = 'COMMITTED')
                  AND EXISTS(SELECT 1 FROM csv_import_row WHERE batch_id = ? AND row_state NOT IN ('COMMITTED','DUPLICATE','SKIPPED')) THEN 'PARTIALLY_COMMITTED'
                 WHEN EXISTS(SELECT 1 FROM csv_import_row WHERE batch_id = ? AND row_state = 'COMMITTED') THEN 'COMMITTED'
                 ELSE status END, committed_at = CASE WHEN EXISTS(SELECT 1 FROM csv_import_row WHERE batch_id = ? AND row_state = 'COMMITTED') THEN now() ELSE committed_at END
               WHERE id = ? AND user_id = ?""".trimIndent(),
            batchId, batchId, batchId, batchId, batchId, userId
        )
        return readPreview(userId, batchId)
    }

    @Transactional(readOnly = true)
    fun readPreview(userId: UUID, batchId: UUID): CsvImportPreview {
        val batchStatus = jdbc.query("SELECT status FROM csv_import_batch WHERE id = ? AND user_id = ?", { rs, _ -> rs.getString(1) }, batchId, userId).firstOrNull()
            ?: throw NotFoundException("CSV import batch was not found")
        val rows = jdbc.query("SELECT row_number, original_row, row_state, issues::text AS issues, flight_number FROM csv_import_row WHERE batch_id = ? ORDER BY row_number",
            { rs, _ ->
                val issues: List<CsvImportIssue> = objectMapper.readValue(rs.getString("issues"), objectMapper.typeFactory.constructCollectionType(List::class.java, CsvImportIssue::class.java))
                CsvImportRowPreview(rs.getInt("row_number"), rs.getString("original_row"), rs.getString("row_state"), issues, rs.getString("flight_number"))
            }, batchId)
        return CsvImportPreview(batchId, batchStatus, rows)
    }

    private fun validateRow(record: io.tripventory.imports.domain.CsvRecord, positions: Map<String, Int>): ParsedRow {
        fun value(key: String) = record.values.getOrNull(positions.getValue(key))?.trim().orEmpty()
        val issues = mutableListOf<CsvImportIssue>()
        val number = value("flight_number").takeIf(String::isNotBlank)
        val origin = value("origin_iata").uppercase().takeIf(String::isNotBlank)
        val destination = value("destination_iata").uppercase().takeIf(String::isNotBlank)
        if (number == null) issues += CsvImportIssue("MISSING_FLIGHT_NUMBER", "Flight number is required")
        if (origin == null || !origin.matches(Regex("[A-Z0-9]{3}"))) issues += CsvImportIssue("INVALID_ORIGIN", "Origin must be a three-character IATA code")
        if (destination == null || !destination.matches(Regex("[A-Z0-9]{3}")) || destination == origin) issues += CsvImportIssue("INVALID_DESTINATION", "Destination must be a different three-character IATA code")
        var departure: FlightTime? = null
        var arrival: FlightTime? = null
        try {
            val depLocal = LocalDateTime.parse(value("scheduled_departure_local"))
            val depZone = ZoneId.of(value("scheduled_departure_zone"))
            val depOffset = ZoneOffset.of(value("scheduled_departure_offset"))
            departure = FlightTime.resolve(depLocal, depZone, depOffset)
        } catch (_: Exception) { issues += CsvImportIssue("INVALID_DEPARTURE_TIME", "Departure local time, IANA zone and offset must be valid and consistent") }
        try {
            val arrLocal = LocalDateTime.parse(value("scheduled_arrival_local"))
            val arrZone = ZoneId.of(value("scheduled_arrival_zone"))
            val arrOffset = ZoneOffset.of(value("scheduled_arrival_offset"))
            arrival = FlightTime.resolve(arrLocal, arrZone, arrOffset)
        } catch (_: Exception) { issues += CsvImportIssue("INVALID_ARRIVAL_TIME", "Arrival local time, IANA zone and offset must be valid and consistent") }
        if (origin != null && origin.matches(Regex("[A-Z0-9]{3}"))) runCatching { airports.requireByIataCode(origin) }.onFailure { issues += CsvImportIssue("UNKNOWN_ORIGIN", "Origin airport is not in the catalogue") }
        if (destination != null && destination.matches(Regex("[A-Z0-9]{3}"))) runCatching { airports.requireByIataCode(destination) }.onFailure { issues += CsvImportIssue("UNKNOWN_DESTINATION", "Destination airport is not in the catalogue") }
        if (departure != null && arrival != null && !departure.instant.isBefore(arrival.instant)) issues += CsvImportIssue("INVALID_ROUTE_TIME", "Arrival must be after departure")
        return ParsedRow(if (issues.isEmpty()) "READY" else "INVALID", issues, number, origin, destination, departure, arrival)
    }

    private fun requireBatch(userId: UUID, batchId: UUID) {
        val exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM csv_import_batch WHERE id = ? AND user_id = ? AND status <> 'COMMITTED')", Boolean::class.java, batchId, userId) ?: false
        if (!exists) throw NotFoundException("Open CSV import batch was not found")
    }

    private fun ImportRow.toCandidateParts(): Parts {
        requireNotNull(departureLocal); requireNotNull(departureZone); requireNotNull(departureOffset); requireNotNull(departureInstant)
        requireNotNull(arrivalLocal); requireNotNull(arrivalZone); requireNotNull(arrivalOffset); requireNotNull(arrivalInstant)
        return Parts(FlightTime(departureLocal, ZoneId.of(departureZone), ZoneOffset.of(departureOffset), departureInstant),
            FlightTime(arrivalLocal, ZoneId.of(arrivalZone), ZoneOffset.of(arrivalOffset), arrivalInstant))
    }

    private data class ParsedRow(val state: String, val issues: List<CsvImportIssue>, val flightNumber: String?, val origin: String?, val destination: String?, val departure: FlightTime?, val arrival: FlightTime?)
    private data class Parts(val departure: FlightTime, val arrival: FlightTime)
    private data class ImportRow(val rowNumber: Int, val flightNumber: String, val originIata: String, val destinationIata: String,
        val departureLocal: LocalDateTime?, val departureZone: String?, val departureOffset: String?, val departureInstant: java.time.Instant?,
        val arrivalLocal: LocalDateTime?, val arrivalZone: String?, val arrivalOffset: String?, val arrivalInstant: java.time.Instant?)
}

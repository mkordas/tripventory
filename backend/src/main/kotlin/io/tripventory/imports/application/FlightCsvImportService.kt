package io.tripventory.imports.application

import tools.jackson.databind.ObjectMapper
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.FlightQualityRuleEvaluator
import io.tripventory.shared.domain.GeoCoordinate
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

data class CsvImportIssue(
    val code: String,
    val message: String,
    val sourceRowNumber: Int? = null,
    val relatedRowNumbers: List<Int> = emptyList(),
    val relatedActivityId: String? = null
)

data class CsvImportRowPreview(
    val rowNumber: Int,
    val originalRow: String,
    val state: String,
    val issues: List<CsvImportIssue>,
    val flightNumber: String?,
    val reviewed: Boolean = false,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null,
    /** True when the user removed this (broken) row from the import; it can no longer be kept. */
    val removed: Boolean = false
)

/** [reused] is true when the identical file was already previewed and that unfinished batch is being continued. */
data class CsvImportPreview(val batchId: UUID, val status: String, val rows: List<CsvImportRowPreview>, val reused: Boolean = false)
data class CsvReviewDecision(val rowNumber: Int, val keep: Boolean)

@Service
class FlightCsvImportService(
    private val jdbc: JdbcTemplate,
    private val airports: HistoricalAirportResolver,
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
        // Continue an unfinished review of the identical file; a committed batch starts a fresh preview so rows
        // are re-checked against the travel log (flagged as already imported, or importable again after a delete).
        if (existingBatch != null && existingBatch.second != "COMMITTED") return readPreview(userId, existingBatch.first).copy(reused = true)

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

        val existingExactByKey = mutableMapOf<String, UUID>()
        val existingSameDayByKey = mutableMapOf<String, UUID>()
        jdbc.query(
            """SELECT f.activity_id, f.flight_number, airport_iata_on(o.geo_entity_id, f.scheduled_departure_local::date) AS origin_iata,
                      airport_iata_on(d.geo_entity_id, f.scheduled_arrival_local::date) AS destination_iata, f.scheduled_departure_at,
                      f.scheduled_departure_local::date AS departure_date
               FROM flight_activity f
               JOIN activity a ON a.id = f.activity_id
               JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
               JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id
               WHERE f.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED' AND f.time_precision = 'EXACT_INSTANT'""".trimIndent(),
            { rs ->
                val activityId = rs.getObject("activity_id", UUID::class.java)
                val flightNumber = rs.getString("flight_number")
                val origin = rs.getString("origin_iata")?.trim()?.uppercase() ?: return@query
                val destination = rs.getString("destination_iata")?.trim()?.uppercase() ?: return@query
                val depInstant = rs.getTimestamp("scheduled_departure_at").toInstant()
                val depDate = rs.getObject("departure_date", LocalDate::class.java)
                existingExactByKey.putIfAbsent("$flightNumber|$origin|$destination|$depInstant", activityId)
                existingSameDayByKey.putIfAbsent("$flightNumber|$origin|$destination|$depDate", activityId)
            },
            userId
        )

        val airportExistsCache = mutableMapOf<String, AirportCheck>()
        val priorFingerprints = mutableMapOf<String, Int>()
        val stagedIntervals = mutableListOf<ActivityInterval>()
        val existingIntervals = flightRepository.findActiveTimelineIntervals(userId)
        val relations = flightRepository.findRelationsForUser(userId)
        val csvIntervalPrefix = "csv-$batchId-"
        val stagedRows = ArrayList<StagedRow>(records.size - 1)

        records.drop(1).forEach { record ->
            val parsed = validateRow(record, positions, airportExistsCache)
            var state = parsed.state
            val issues = parsed.issues.toMutableList()
            var duplicateOf: Int? = null
            if (parsed.departure != null && parsed.arrival != null && parsed.flightNumber != null && parsed.origin != null && parsed.destination != null) {
                val fingerprint = listOf(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.instant).joinToString("|")
                val sameDayKey = listOf(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.localDateTime.toLocalDate()).joinToString("|")
                val sameBatch = priorFingerprints[fingerprint]
                if (sameBatch != null) {
                    state = "DUPLICATE"
                    duplicateOf = sameBatch
                    issues += CsvImportIssue(
                        code = "DUPLICATE_IN_FILE",
                        message = "Row ${record.rowNumber} is an exact duplicate of CSV row $sameBatch",
                        sourceRowNumber = record.rowNumber,
                        relatedRowNumbers = listOf(sameBatch)
                    )
                } else {
                    val existingExactId = existingExactByKey[fingerprint]
                    val sameDayId = existingSameDayByKey[sameDayKey]
                    if (existingExactId != null) {
                        state = "DUPLICATE"
                        issues += CsvImportIssue(
                            code = "ALREADY_IMPORTED",
                            message = "Row ${record.rowNumber} matches an existing flight already in this travel log",
                            sourceRowNumber = record.rowNumber,
                            relatedActivityId = existingExactId.toString()
                        )
                    } else {
                        if (sameDayId != null) {
                            state = "REQUIRES_REVIEW"
                            issues += CsvImportIssue(
                                code = "AMBIGUOUS_EXISTING_FLIGHT",
                                message = "Row ${record.rowNumber} matches a flight with the same number and route on this local date",
                                sourceRowNumber = record.rowNumber,
                                relatedActivityId = sameDayId.toString()
                            )
                        }
                        if (state != "INVALID") {
                            priorFingerprints[fingerprint] = record.rowNumber
                            // Rows that would break timeline/plausibility rules are refused here (INVALID, cannot be kept),
                            // so a kept row can never make the commit fail.
                            val origin = runCatching { airports.resolve(parsed.origin, parsed.departure.localDateTime.toLocalDate(), "Origin").airport }.getOrNull()
                            val destination = runCatching { airports.resolve(parsed.destination, parsed.arrival.localDateTime.toLocalDate(), "Destination").airport }.getOrNull()
                            val durationProblem = FlightQualityRuleEvaluator.durationProblem(
                                parsed.departure.instant.toEpochMilli(),
                                parsed.arrival.instant.toEpochMilli(),
                                origin?.takeIf { it.latitude != null && it.longitude != null }?.let { GeoCoordinate(it.latitude!!, it.longitude!!) },
                                destination?.takeIf { it.latitude != null && it.longitude != null }?.let { GeoCoordinate(it.latitude!!, it.longitude!!) }
                            )
                            val interval = ActivityInterval(
                                ActivityId("$csvIntervalPrefix${record.rowNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                                ActivityStatus.PLANNED, TemporalRange(parsed.departure.instant.toEpochMilli(), parsed.arrival.instant.toEpochMilli())
                            )
                            val overlap = if (durationProblem == null) {
                                TimelineValidator.findUnexplainedOverlaps(interval, existingIntervals + stagedIntervals, relations)
                            } else emptyList()
                            if (durationProblem != null) {
                                state = "INVALID"
                                issues += CsvImportIssue(
                                    code = "IMPLAUSIBLE_DURATION",
                                    message = "Row ${record.rowNumber} has an impossible duration or speed ($durationProblem)",
                                    sourceRowNumber = record.rowNumber
                                )
                            } else if (overlap.isNotEmpty()) {
                                state = "INVALID"
                                val conflictingCsvRows = overlap
                                    .mapNotNull { it.conflicting.id.value.takeIf { id -> id.startsWith(csvIntervalPrefix) }?.removePrefix(csvIntervalPrefix)?.toIntOrNull() }
                                    .distinct()
                                    .sorted()
                                val conflictingExistingIds = overlap
                                    .map { it.conflicting.id.value }
                                    .filterNot { it.startsWith(csvIntervalPrefix) }
                                    .distinct()
                                val overlapMessage = when {
                                    conflictingCsvRows.isNotEmpty() && conflictingExistingIds.isNotEmpty() ->
                                        "Row ${record.rowNumber} overlaps CSV row(s) ${conflictingCsvRows.joinToString(", ")} and an existing activity in your timeline"
                                    conflictingCsvRows.isNotEmpty() ->
                                        "Row ${record.rowNumber} overlaps CSV row(s) ${conflictingCsvRows.joinToString(", ")}"
                                    else ->
                                        "Row ${record.rowNumber} overlaps an existing activity in your timeline"
                                }
                                issues += CsvImportIssue(
                                    code = "TIMELINE_OVERLAP",
                                    message = overlapMessage,
                                    sourceRowNumber = record.rowNumber,
                                    relatedRowNumbers = conflictingCsvRows,
                                    relatedActivityId = conflictingExistingIds.firstOrNull()
                                )
                            } else stagedIntervals += interval
                        }
                    }
                }
            }
            stagedRows += StagedRow(
                rowNumber = record.rowNumber,
                originalRow = record.original,
                parsed = parsed,
                state = state,
                issuesJson = objectMapper.writeValueAsString(issues),
                duplicateOf = duplicateOf
            )
        }

        jdbc.batchUpdate(
            """INSERT INTO csv_import_row(batch_id, row_number, original_row, flight_number, origin_iata, destination_iata,
                departure_local, departure_zone, departure_offset, departure_at, arrival_local, arrival_zone, arrival_offset,
                arrival_at, row_state, issues, duplicate_of_row)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)""".trimIndent(),
            stagedRows,
            250
        ) { ps, row ->
            ps.setObject(1, batchId)
            ps.setInt(2, row.rowNumber)
            ps.setString(3, row.originalRow)
            ps.setString(4, row.parsed.flightNumber)
            ps.setString(5, row.parsed.origin)
            ps.setString(6, row.parsed.destination)
            ps.setObject(7, row.parsed.departure?.localDateTime)
            ps.setString(8, row.parsed.departure?.zoneId?.id)
            ps.setString(9, row.parsed.departure?.offset?.id)
            ps.setTimestamp(10, row.parsed.departure?.instant?.let(java.sql.Timestamp::from))
            ps.setObject(11, row.parsed.arrival?.localDateTime)
            ps.setString(12, row.parsed.arrival?.zoneId?.id)
            ps.setString(13, row.parsed.arrival?.offset?.id)
            ps.setTimestamp(14, row.parsed.arrival?.instant?.let(java.sql.Timestamp::from))
            ps.setString(15, row.state)
            ps.setString(16, row.issuesJson)
            if (row.duplicateOf != null) ps.setInt(17, row.duplicateOf) else ps.setNull(17, java.sql.Types.INTEGER)
        }
        return readPreview(userId, batchId)
    }

    @Transactional
    fun review(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>): CsvImportPreview {
        require(decisions.size <= 1000) { "Too many review decisions" }
        require(decisions.map { it.rowNumber }.distinct().size == decisions.size) { "Duplicate row decisions are not allowed" }
        val status = lockBatchStatus(userId, batchId)
        if (status == "COMMITTED") throw ConflictException("CSV import batch is already committed")
        decisions.forEach { decision ->
            if (!decision.keep) {
                // A broken (INVALID) row can only be removed from the import, never kept.
                val removed = jdbc.update(
                    "UPDATE csv_import_row SET row_state = 'SKIPPED', reviewed = TRUE, skipped_invalid = TRUE WHERE batch_id = ? AND row_number = ? AND row_state = 'INVALID'",
                    batchId, decision.rowNumber
                )
                if (removed == 1) return@forEach
            }
            val nextState = if (decision.keep) "READY" else "SKIPPED"
            val updated = jdbc.update(
                """UPDATE csv_import_row
                   SET row_state = ?, reviewed = TRUE
                   WHERE batch_id = ? AND row_number = ?
                     AND skipped_invalid = FALSE
                     AND (row_state = 'REQUIRES_REVIEW' OR (reviewed = TRUE AND row_state IN ('READY', 'SKIPPED')))""".trimIndent(),
                nextState, batchId, decision.rowNumber
            )
            if (updated != 1) throw ConflictException("CSV row ${decision.rowNumber} is not waiting for review")
        }
        return readPreview(userId, batchId)
    }

    @Transactional
    fun resetReview(userId: UUID, batchId: UUID): CsvImportPreview {
        val status = lockBatchStatus(userId, batchId)
        if (status == "COMMITTED") throw ConflictException("CSV import batch is already committed")
        jdbc.update(
            """UPDATE csv_import_row
               SET row_state = 'REQUIRES_REVIEW', reviewed = FALSE
               WHERE batch_id = ? AND reviewed = TRUE AND skipped_invalid = FALSE AND row_state IN ('READY', 'SKIPPED')""".trimIndent(),
            batchId
        )
        return readPreview(userId, batchId)
    }

    @Transactional
    fun commit(userId: UUID, batchId: UUID): CsvImportPreview {
        flightRepository.lockUserTimeline(userId)
        val status = lockBatchStatus(userId, batchId)
        if (status == "COMMITTED") return readPreview(userId, batchId)
        val rows = jdbc.query(
            "SELECT * FROM csv_import_row WHERE batch_id = ? AND row_state = 'READY' ORDER BY row_number FOR UPDATE",
            { rs, _ -> ImportRow(
                rs.getInt("row_number"), rs.getString("flight_number"), requireNotNull(rs.getString("origin_iata")).trim(), requireNotNull(rs.getString("destination_iata")).trim(),
                rs.getObject("departure_local", LocalDateTime::class.java), rs.getString("departure_zone"), rs.getString("departure_offset"), rs.getTimestamp("departure_at")?.toInstant(),
                rs.getObject("arrival_local", LocalDateTime::class.java), rs.getString("arrival_zone"), rs.getString("arrival_offset"), rs.getTimestamp("arrival_at")?.toInstant()
            ) }, batchId
        )
        if (rows.isEmpty()) return readPreview(userId, batchId)
        val existing = flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        val relations = flightRepository.findRelationsForUser(userId)
        val committedRowByActivityId = mutableMapOf<String, Int>()
        rows.forEach { row ->
            val values = row.toCandidateParts()
            val interval = ActivityInterval(ActivityId("csv-${batchId}-${row.rowNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                ActivityStatus.PLANNED, TemporalRange(values.departure.instant.toEpochMilli(), values.arrival.instant.toEpochMilli()))
            val overlaps = TimelineValidator.findUnexplainedOverlaps(interval, existing, relations)
            if (overlaps.isNotEmpty()) {
                val conflictingRows = overlaps.mapNotNull { committedRowByActivityId[it.conflicting.id.value] }.distinct().sorted()
                val conflictDetail = if (conflictingRows.isNotEmpty()) {
                    "CSV row ${row.rowNumber} overlaps CSV row(s) ${conflictingRows.joinToString(", ")}. Nothing was imported; review the preview again."
                } else {
                    "CSV row ${row.rowNumber} now conflicts with your timeline. Nothing was imported; review the preview again."
                }
                throw ConflictException(conflictDetail)
            }
            val candidate = FlightCandidate(
                "CSV_IMPORT", "csv:$batchId:${row.rowNumber}", row.flightNumber, null, null,
                row.originIata, row.destinationIata, values.departure, values.arrival, null, "USER_IMPORTED_UNCONFIRMED"
            )
            // The same date-aware resolution as the preview, so a historical code is stored against the airport that held it that day.
            val route = try {
                airports.resolve(row.originIata, values.departure.localDateTime.toLocalDate(), "Origin").airport.geoEntityId to
                    airports.resolve(row.destinationIata, values.arrival.localDateTime.toLocalDate(), "Destination").airport.geoEntityId
            } catch (error: IllegalArgumentException) {
                throw ConflictException("CSV row ${row.rowNumber}: ${error.message?.trimEnd('.')}. Nothing was imported; review the preview again.")
            }
            val saved = flightRepository.saveWithAirports(
                FlightActivity(UUID.randomUUID(), userId, candidate, FlightStatus.UNCONFIRMED, java.time.Instant.now()), route.first, route.second
            )
            jdbc.update("UPDATE csv_import_row SET row_state = 'COMMITTED', committed_activity_id = ? WHERE batch_id = ? AND row_number = ?", saved.id, batchId, row.rowNumber)
            committedRowByActivityId[saved.id.toString()] = row.rowNumber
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
        val rows = jdbc.query(
            "SELECT row_number, original_row, row_state, issues::text AS issues, flight_number, reviewed, origin_iata, destination_iata, departure_local, arrival_local, skipped_invalid FROM csv_import_row WHERE batch_id = ? ORDER BY row_number",
            { rs, _ ->
                val issues: List<CsvImportIssue> = objectMapper.readValue(rs.getString("issues"), objectMapper.typeFactory.constructCollectionType(List::class.java, CsvImportIssue::class.java))
                CsvImportRowPreview(
                    rowNumber = rs.getInt("row_number"),
                    originalRow = rs.getString("original_row"),
                    state = rs.getString("row_state"),
                    issues = issues,
                    flightNumber = rs.getString("flight_number"),
                    reviewed = rs.getBoolean("reviewed"),
                    originIata = rs.getString("origin_iata")?.trim(),
                    destinationIata = rs.getString("destination_iata")?.trim(),
                    departureLocal = rs.getObject("departure_local", LocalDateTime::class.java)?.toString(),
                    arrivalLocal = rs.getObject("arrival_local", LocalDateTime::class.java)?.toString(),
                    removed = rs.getBoolean("skipped_invalid")
                )
            }, batchId)
        return CsvImportPreview(batchId, batchStatus, rows)
    }

    private fun validateRow(
        record: io.tripventory.imports.domain.CsvRecord,
        positions: Map<String, Int>,
        airportExistsCache: MutableMap<String, AirportCheck>
    ): ParsedRow {
        fun value(key: String) = record.values.getOrNull(positions.getValue(key))?.trim().orEmpty()
        // The airport depends on the flight's local date: reused or retired codes (HKG, IST, DEN...) and closed airports (TV-223).
        fun check(iata: String, date: LocalDate, label: String): AirportCheck = airportExistsCache.getOrPut("$iata|$date") {
            try {
                airports.resolve(iata, date, label); AirportCheck.Valid
            } catch (_: io.tripventory.common.NotFoundException) {
                AirportCheck.Unknown
            } catch (error: IllegalArgumentException) {
                AirportCheck.NotValidOnDate(error.message ?: "$label airport is not valid on $date")
            }
        }
        val issues = mutableListOf<CsvImportIssue>()
        val number = value("flight_number").takeIf(String::isNotBlank)
        val origin = value("origin_iata").uppercase().takeIf(String::isNotBlank)
        val destination = value("destination_iata").uppercase().takeIf(String::isNotBlank)
        if (number == null) issues += CsvImportIssue("MISSING_FLIGHT_NUMBER", "Flight number is required", sourceRowNumber = record.rowNumber)
        if (origin == null || !origin.matches(Regex("[A-Z0-9]{3}"))) issues += CsvImportIssue("INVALID_ORIGIN", "Origin must be a three-character IATA code", sourceRowNumber = record.rowNumber)
        if (destination == null || !destination.matches(Regex("[A-Z0-9]{3}")) || destination == origin) issues += CsvImportIssue("INVALID_DESTINATION", "Destination must be a different three-character IATA code", sourceRowNumber = record.rowNumber)
        var departure: FlightTime? = null
        var arrival: FlightTime? = null
        try {
            val depLocal = LocalDateTime.parse(value("scheduled_departure_local"))
            val depZone = ZoneId.of(value("scheduled_departure_zone"))
            val depOffset = ZoneOffset.of(value("scheduled_departure_offset"))
            departure = FlightTime.resolve(depLocal, depZone, depOffset)
        } catch (_: Exception) { issues += CsvImportIssue("INVALID_DEPARTURE_TIME", "Departure local time, IANA zone and offset must be valid and consistent", sourceRowNumber = record.rowNumber) }
        try {
            val arrLocal = LocalDateTime.parse(value("scheduled_arrival_local"))
            val arrZone = ZoneId.of(value("scheduled_arrival_zone"))
            val arrOffset = ZoneOffset.of(value("scheduled_arrival_offset"))
            arrival = FlightTime.resolve(arrLocal, arrZone, arrOffset)
        } catch (_: Exception) { issues += CsvImportIssue("INVALID_ARRIVAL_TIME", "Arrival local time, IANA zone and offset must be valid and consistent", sourceRowNumber = record.rowNumber) }
        // Without a valid time there is no date to resolve against; the row is already INVALID for that.
        if (origin != null && departure != null && origin.matches(Regex("[A-Z0-9]{3}"))) when (val result = check(origin, departure.localDateTime.toLocalDate(), "Origin")) {
            AirportCheck.Unknown -> issues += CsvImportIssue("UNKNOWN_ORIGIN", "Origin airport is not in the catalogue", sourceRowNumber = record.rowNumber)
            is AirportCheck.NotValidOnDate -> issues += CsvImportIssue("ORIGIN_AIRPORT_NOT_VALID_ON_DATE", "${result.message.trimEnd('.')}. Fix the date, or add this flight manually and type the airport's ICAO code.", sourceRowNumber = record.rowNumber)
            AirportCheck.Valid -> Unit
        }
        if (destination != null && arrival != null && destination.matches(Regex("[A-Z0-9]{3}"))) when (val result = check(destination, arrival.localDateTime.toLocalDate(), "Destination")) {
            AirportCheck.Unknown -> issues += CsvImportIssue("UNKNOWN_DESTINATION", "Destination airport is not in the catalogue", sourceRowNumber = record.rowNumber)
            is AirportCheck.NotValidOnDate -> issues += CsvImportIssue("DESTINATION_AIRPORT_NOT_VALID_ON_DATE", "${result.message.trimEnd('.')}. Fix the date, or add this flight manually and type the airport's ICAO code.", sourceRowNumber = record.rowNumber)
            AirportCheck.Valid -> Unit
        }
        if (departure != null && arrival != null && !departure.instant.isBefore(arrival.instant)) issues += CsvImportIssue("INVALID_ROUTE_TIME", "Arrival must be after departure", sourceRowNumber = record.rowNumber)
        return ParsedRow(if (issues.isEmpty()) "READY" else "INVALID", issues, number, origin, destination, departure, arrival)
    }

    private fun lockBatchStatus(userId: UUID, batchId: UUID): String =
        jdbc.query("SELECT status FROM csv_import_batch WHERE id = ? AND user_id = ? FOR UPDATE", { rs, _ -> rs.getString(1) }, batchId, userId).firstOrNull()
            ?: throw NotFoundException("CSV import batch was not found")

    private fun ImportRow.toCandidateParts(): Parts {
        requireNotNull(departureLocal); requireNotNull(departureZone); requireNotNull(departureOffset); requireNotNull(departureInstant)
        requireNotNull(arrivalLocal); requireNotNull(arrivalZone); requireNotNull(arrivalOffset); requireNotNull(arrivalInstant)
        return Parts(FlightTime(departureLocal, ZoneId.of(departureZone), ZoneOffset.of(departureOffset), departureInstant),
            FlightTime(arrivalLocal, ZoneId.of(arrivalZone), ZoneOffset.of(arrivalOffset), arrivalInstant))
    }

    private data class StagedRow(
        val rowNumber: Int,
        val originalRow: String,
        val parsed: ParsedRow,
        val state: String,
        val issuesJson: String,
        val duplicateOf: Int?
    )

    private data class ParsedRow(val state: String, val issues: List<CsvImportIssue>, val flightNumber: String?, val origin: String?, val destination: String?, val departure: FlightTime?, val arrival: FlightTime?)
    private sealed interface AirportCheck {
        data object Valid : AirportCheck
        data object Unknown : AirportCheck
        data class NotValidOnDate(val message: String) : AirportCheck
    }
    private data class Parts(val departure: FlightTime, val arrival: FlightTime)
    private data class ImportRow(val rowNumber: Int, val flightNumber: String, val originIata: String, val destinationIata: String,
        val departureLocal: LocalDateTime?, val departureZone: String?, val departureOffset: String?, val departureInstant: java.time.Instant?,
        val arrivalLocal: LocalDateTime?, val arrivalZone: String?, val arrivalOffset: String?, val arrivalInstant: java.time.Instant?)
}

package io.tripventory.imports.application

import tools.jackson.databind.ObjectMapper
import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.batchInsert
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.geography.application.ResolvedAirport
import io.tripventory.imports.domain.CsvFlightFields
import io.tripventory.imports.domain.CsvSchema
import io.tripventory.imports.domain.CsvSchemaDetector
import io.tripventory.imports.domain.CsvSourceAdapter
import io.tripventory.imports.domain.Rfc4180Parser
import io.tripventory.shared.offline.airports.AirportIataAliases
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
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import java.time.ZoneOffset
import java.util.UUID

@Service
class FlightCsvImportService(
    private val jdbc: JdbcTemplate,
    private val airports: HistoricalAirportResolver,
    private val flightRepository: FlightActivityRepository,
    private val objectMapper: ObjectMapper,
    private val confirmedChangeCapture: ConfirmedChangeCapture,
) {
    @Transactional
    fun preview(userId: UUID, csvText: String): CsvImportPreview {
        val staged = stagePreview(userId, csvText)
        return readPreview(userId, staged.batchId).copy(reused = staged.reused)
    }

    /** Stages the file without loading its rows; backs the compact view (`TV-326`). */
    @Transactional
    fun stagePreview(userId: UUID, csvText: String): StagedBatch {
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
        if (existingBatch != null && existingBatch.second != "COMMITTED") return StagedBatch(existingBatch.first, reused = true)

        val records = Rfc4180Parser.parseFlightLog(csvText)
        require(records.size >= 2) { "CSV must contain a header and at least one data row" }
        require(records.size - 1 <= MAX_DATA_ROWS) { "CSV contains more than 5,000 data rows; split the file into smaller imports" }
        val headers = CsvSchemaDetector.normalise(records.first().values)
        require(headers.distinct().size == headers.size) { "CSV contains duplicate column names" }
        val schema = CsvSchemaDetector.detect(headers)
            ?: throw IllegalArgumentException(
                "CSV layout is not recognised. Use the Tripventory template (missing: ${(CsvSchemaDetector.nativeHeaders - headers.toSet()).joinToString(", ")}), " +
                    "myFlightradar24, OpenFlights, Flighty, or App in the Air export"
            )
        val adapter = CsvSchemaDetector.adapterFor(schema)
        val positions = headers.withIndex().associate { it.value to it.index }
        val batchId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema) VALUES (?, ?, ?, ?, 'PREVIEWED', ?)",
            batchId, userId, csvText, digest, schema.name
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
                existingExactByKey.putIfAbsent(routeKey(flightNumber, origin, destination, depInstant), activityId)
                existingSameDayByKey.putIfAbsent(routeKey(flightNumber, origin, destination, depDate), activityId)
            },
            userId
        )
        // DATE_ONLY flights already in the log: same number/route/date is the same flight; an exact flight on that day needs review.
        val existingDateOnlyByKey = mutableMapOf<String, UUID>()
        jdbc.query(
            """SELECT f.activity_id, f.flight_number, f.scheduled_departure_date,
                      airport_iata_on(f.origin_airport_id, f.scheduled_departure_date) AS origin_iata,
                      airport_iata_on(f.destination_airport_id, f.scheduled_arrival_date) AS destination_iata
               FROM flight_activity f JOIN activity a ON a.id = f.activity_id
               WHERE f.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED' AND f.time_precision = 'DATE_ONLY'""".trimIndent(),
            { rs ->
                val origin = rs.getString("origin_iata")?.trim()?.uppercase() ?: return@query
                val destination = rs.getString("destination_iata")?.trim()?.uppercase() ?: return@query
                val key = dateOnlyKey(rs.getString("flight_number"), origin, destination, rs.getObject("scheduled_departure_date", LocalDate::class.java))
                existingDateOnlyByKey.putIfAbsent(key, rs.getObject("activity_id", UUID::class.java))
                existingSameDayByKey.putIfAbsent(key, rs.getObject("activity_id", UUID::class.java))
            },
            userId
        )
        val priorDateOnly = mutableMapOf<String, Int>()

        val airportExistsCache = mutableMapOf<String, AirportCheck>()
        val resolveCache = mutableMapOf<String, ResolvedAirport?>()
        val priorFingerprints = mutableMapOf<String, Int>()
        // Only timed overlap checks need the ordered working list. Date-only imports do not copy it.
        val previewIntervals by lazy(LazyThreadSafetyMode.NONE) {
            flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        }
        val relations = flightRepository.findRelationsForUser(userId)
        val csvIntervalPrefix = "csv-$batchId-"
        val stagedRows = ArrayList<StagedRow>(records.size - 1)

        records.drop(1).forEach { record ->
            val parsed = if (adapter == null) validateRow(record, positions, airportExistsCache) else validateAdaptedRow(record, positions, adapter, airportExistsCache, resolveCache)
            var state = parsed.state
            val issues = parsed.issues.toMutableList()
            var duplicateOf: Int? = null
            if (state != "INVALID" && parsed.origin != null && parsed.destination != null) {
                val departureDate = parsed.departure?.localDateTime?.toLocalDate() ?: parsed.departureDate
                val arrivalDate = parsed.arrival?.localDateTime?.toLocalDate() ?: parsed.arrivalDate
                if (departureDate != null && arrivalDate != null) {
                    val originId = resolveCached(resolveCache, parsed.origin, departureDate, "Origin")?.airport?.geoEntityId
                    val destinationId = resolveCached(resolveCache, parsed.destination, arrivalDate, "Destination")?.airport?.geoEntityId
                    if (originId != null && originId == destinationId) {
                        state = "INVALID"
                        issues += CsvImportIssue("INVALID_DESTINATION", "Origin and destination must be different physical airports", sourceRowNumber = record.rowNumber)
                    }
                }
            }
            if (parsed.dateOnly && state != "INVALID" && parsed.origin != null && parsed.destination != null) {
                val key = dateOnlyKey(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departureDate)
                val earlier = priorDateOnly[key]
                val existingId = existingDateOnlyByKey[key]
                val sameDayExact = if (parsed.flightNumber != null) existingSameDayByKey[key] else null
                if (earlier != null) {
                    // Two unnumbered flights on one route and day can be genuine, so only a numbered repeat is called a duplicate.
                    state = if (parsed.flightNumber == null) "REQUIRES_REVIEW" else "DUPLICATE"; duplicateOf = earlier
                    issues += CsvImportIssue("DUPLICATE_IN_FILE", "Row ${record.rowNumber} is an exact duplicate of CSV row $earlier", record.rowNumber, listOf(earlier))
                } else if (existingId != null) {
                    state = "DUPLICATE"
                    issues += CsvImportIssue("ALREADY_IMPORTED", "Row ${record.rowNumber} matches an existing flight already in this travel log", record.rowNumber, relatedActivityId = existingId.toString())
                } else {
                    priorDateOnly[key] = record.rowNumber
                    if (sameDayExact != null) {
                        state = "REQUIRES_REVIEW"
                        issues += CsvImportIssue("AMBIGUOUS_EXISTING_FLIGHT", "Row ${record.rowNumber} matches a flight with the same number and route on this local date", record.rowNumber, relatedActivityId = sameDayExact.toString())
                    }
                }
            }
            if (state != "INVALID" && parsed.departure != null && parsed.arrival != null && parsed.flightNumber != null && parsed.origin != null && parsed.destination != null) {
                val fingerprint = routeKey(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.instant)
                val sameDayKey = routeKey(parsed.flightNumber, parsed.origin, parsed.destination, parsed.departure.localDateTime.toLocalDate())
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
                            val origin = resolveCached(resolveCache, parsed.origin, parsed.departure.localDateTime.toLocalDate(), "Origin")?.airport
                            val destination = resolveCached(resolveCache, parsed.destination, parsed.arrival.localDateTime.toLocalDate(), "Destination")?.airport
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
                                TimelineValidator.findUnexplainedOverlaps(interval, previewIntervals, relations)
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
                            } else previewIntervals += interval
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

        jdbc.batchInsert(
            """INSERT INTO csv_import_row(batch_id, row_number, original_row, flight_number, origin_iata, destination_iata,
                departure_local, departure_zone, departure_offset, departure_at, arrival_local, arrival_zone, arrival_offset,
                arrival_at, row_state, issues, duplicate_of_row, time_precision, departure_date, arrival_date)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)""".trimIndent(),
            stagedRows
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
            ps.setString(18, if (row.parsed.dateOnly) "DATE_ONLY" else "EXACT_INSTANT")
            ps.setObject(19, row.parsed.departureDate.takeIf { row.parsed.dateOnly })
            ps.setObject(20, row.parsed.arrivalDate.takeIf { row.parsed.dateOnly })
        }
        return StagedBatch(batchId)
    }

    @Transactional
    fun review(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>): CsvImportPreview {
        applyReview(userId, batchId, decisions)
        return readPreview(userId, batchId)
    }

    /** Applies review decisions without loading rows; backs the compact view (`TV-326`). */
    @Transactional
    fun applyReview(userId: UUID, batchId: UUID, decisions: List<CsvReviewDecision>) {
        require(decisions.size <= MAX_DATA_ROWS) { "Too many review decisions" }
        require(decisions.map { it.rowNumber }.distinct().size == decisions.size) { "Duplicate row decisions are not allowed" }
        val status = lockBatchStatus(userId, batchId)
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
        val status = lockBatchStatus(userId, batchId)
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
        applyCommit(userId, batchId)
        return readPreview(userId, batchId)
    }

    /** Commits the reviewed batch without loading rows; backs the compact view (`TV-326`). */
    @Transactional
    fun applyCommit(userId: UUID, batchId: UUID) {
        applyCommitInternal(userId, batchId, captureResult = false)
    }

    /** Commits and returns bounded attributable discoveries (`?view=result`, `TV-331`). */
    @Transactional
    fun commitResult(userId: UUID, batchId: UUID): io.tripventory.shared.api.ConfirmedChangeDto =
        applyCommitInternal(userId, batchId, captureResult = true)

    private fun applyCommitInternal(
        userId: UUID,
        batchId: UUID,
        captureResult: Boolean,
    ): io.tripventory.shared.api.ConfirmedChangeDto {
        flightRepository.lockUserTimeline(userId)
        val batch = lockBatchMeta(userId, batchId)
        if (batch.status == "COMMITTED") return io.tripventory.shared.api.ConfirmedChangeDto()
        if (batch.requiresPassengerConfirmation && !batch.passengerConfirmed) {
            throw ConflictException("Passenger identity must be confirmed before committing imported calendar flights")
        }
        val isIcs = batch.sourceSchema == CsvSchema.ICS.name
        val provider = if (isIcs) "ICS_IMPORT" else "CSV_IMPORT"
        val refPrefix = if (isIcs) "ics" else "csv"
        val rows = jdbc.query(
            "SELECT * FROM csv_import_row WHERE batch_id = ? AND row_state = 'READY' ORDER BY row_number FOR UPDATE",
            { rs, _ -> ImportRow(
                rs.getInt("row_number"), rs.getString("flight_number"), requireNotNull(rs.getString("origin_iata")).trim(), requireNotNull(rs.getString("destination_iata")).trim(),
                rs.getObject("departure_local", LocalDateTime::class.java), rs.getString("departure_zone"), rs.getString("departure_offset"), rs.getTimestamp("departure_at")?.toInstant(),
                rs.getObject("arrival_local", LocalDateTime::class.java), rs.getString("arrival_zone"), rs.getString("arrival_offset"), rs.getTimestamp("arrival_at")?.toInstant(),
                rs.getString("time_precision") == "DATE_ONLY", rs.getObject("departure_date", LocalDate::class.java), rs.getObject("arrival_date", LocalDate::class.java)
            ) }, batchId
        )
        if (rows.isEmpty()) return io.tripventory.shared.api.ConfirmedChangeDto()
        val baseline = if (captureResult && rows.any { it.dateOnly }) confirmedChangeCapture.loadBaseline(userId) else null
        val existing = flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        val relations = flightRepository.findRelationsForUser(userId)
        val committedRowByActivityId = mutableMapOf<String, Int>()
        val commitResolveCache = mutableMapOf<String, ResolvedAirport?>()
        val addedFlights = mutableListOf<io.tripventory.shared.domain.footprint.FlightSegmentFact>()
        var accepted = 0
        var pending = 0
        rows.forEach { row ->
            if (row.dateOnly) {
                // No clock time and no occupied window: nothing to compare on the timeline.
                val segment = commitDateOnly(userId, batchId, row, commitResolveCache, provider, refPrefix)
                jdbc.update("UPDATE csv_import_row SET row_state = 'COMMITTED', committed_activity_id = ?, row_version = row_version + 1 WHERE batch_id = ? AND row_number = ?", UUID.fromString(segment.id), batchId, row.rowNumber)
                accepted++
                if (captureResult) addedFlights += segment
                return@forEach
            }
            val values = row.toCandidateParts()
            val interval = ActivityInterval(ActivityId("$refPrefix-${batchId}-${row.rowNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                ActivityStatus.PLANNED, TemporalRange(values.departure.instant.toEpochMilli(), values.arrival.instant.toEpochMilli()))
            val overlaps = TimelineValidator.findUnexplainedOverlaps(interval, existing, relations)
            if (overlaps.isNotEmpty()) {
                val conflictingRows = overlaps.mapNotNull { committedRowByActivityId[it.conflicting.id.value] }.distinct().sorted()
                val conflictDetail = if (conflictingRows.isNotEmpty()) {
                    "Row ${row.rowNumber} overlaps row(s) ${conflictingRows.joinToString(", ")}. Nothing was imported; review the preview again."
                } else {
                    "Row ${row.rowNumber} now conflicts with your timeline. Nothing was imported; review the preview again."
                }
                throw ConflictException(conflictDetail)
            }
            val candidate = FlightCandidate(
                provider, "$refPrefix:$batchId:${row.rowNumber}", requireNotNull(row.flightNumber), null, null,
                row.originIata, row.destinationIata, values.departure, values.arrival, null, "USER_IMPORTED_UNCONFIRMED"
            )
            // The same date-aware resolution as the preview, so a historical code is stored against the airport that held it that day.
            val route = try {
                airports.resolve(row.originIata, values.departure.localDateTime.toLocalDate(), "Origin").airport.geoEntityId to
                    airports.resolve(row.destinationIata, values.arrival.localDateTime.toLocalDate(), "Destination").airport.geoEntityId
            } catch (error: IllegalArgumentException) {
                throw ConflictException("Row ${row.rowNumber}: ${error.message?.trimEnd('.')}. Nothing was imported; review the preview again.")
            }
            if (route.first == route.second) throw ConflictException("Row ${row.rowNumber}: origin and destination must be different physical airports. Nothing was imported; review the preview again.")
            val saved = flightRepository.saveWithAirports(
                FlightActivity(UUID.randomUUID(), userId, candidate, FlightStatus.UNCONFIRMED, java.time.Instant.now()), route.first, route.second
            )
            jdbc.update("UPDATE csv_import_row SET row_state = 'COMMITTED', committed_activity_id = ?, row_version = row_version + 1 WHERE batch_id = ? AND row_number = ?", saved.id, batchId, row.rowNumber)
            committedRowByActivityId[saved.id.toString()] = row.rowNumber
            existing += interval.copy(id = ActivityId(saved.id.toString()))
            pending++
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
        if (!captureResult) return io.tripventory.shared.api.ConfirmedChangeDto()
        return confirmedChangeCapture.capture(
            userId = userId,
            baseline = baseline,
            delta = ConfirmedChangeDelta(addedFlights = addedFlights),
            counts = ConfirmedChangeCounts(accepted = accepted, pending = pending),
        )
    }

    @Transactional(readOnly = true)
    fun readPreview(userId: UUID, batchId: UUID): CsvImportPreview {
        val batch = jdbc.query(
            "SELECT status, source_schema, requires_passenger_confirmation, passenger_confirmed, passenger_confirmed_name FROM csv_import_batch WHERE id = ? AND user_id = ?",
            { rs, _ -> BatchMeta(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getString(5)) },
            batchId, userId
        ).firstOrNull() ?: throw NotFoundException("CSV import batch was not found")
        val rows = jdbc.query(
            "SELECT row_number, original_row, row_state, issues::text AS issues, flight_number, reviewed, origin_iata, destination_iata, departure_local, arrival_local, skipped_invalid, time_precision, departure_date, arrival_date, passenger_hint FROM csv_import_row WHERE batch_id = ? ORDER BY row_number",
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
                    departureLocal = (rs.getObject("departure_local", LocalDateTime::class.java) ?: rs.getObject("departure_date", LocalDate::class.java))?.toString(),
                    arrivalLocal = (rs.getObject("arrival_local", LocalDateTime::class.java) ?: rs.getObject("arrival_date", LocalDate::class.java))?.toString(),
                    removed = rs.getBoolean("skipped_invalid"),
                    timePrecision = rs.getString("time_precision"),
                    passengerHint = rs.getString("passenger_hint")
                )
            }, batchId)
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

    private fun resolveCached(cache: MutableMap<String, ResolvedAirport?>, iata: String, date: LocalDate, label: String): ResolvedAirport? =
        "$iata|$date|$label".let { key ->
            if (cache.containsKey(key)) cache[key] else runCatching { airports.resolve(iata, date, label) }.getOrNull().also { cache[key] = it }
        }

    // Concurrent aliases share a duplicate key. Keep original input in the preview and resolve physical IDs at commit.
    private fun comparisonIata(code: String): String = AirportIataAliases.target(code)?.iata ?: code

    private fun routeKey(number: String?, origin: String, destination: String, time: Any?) =
        listOf(number ?: "-", comparisonIata(origin), comparisonIata(destination), time).joinToString("|")

    private fun dateOnlyKey(number: String?, origin: String, destination: String, date: LocalDate?) =
        routeKey(number, origin, destination, date)

    /** A third-party export row: exact when both clock times and a zone for each airport are known, otherwise `DATE_ONLY`. */
    private fun validateAdaptedRow(
        record: io.tripventory.imports.domain.CsvRecord,
        positions: Map<String, Int>,
        adapter: CsvSourceAdapter,
        airportExistsCache: MutableMap<String, AirportCheck>,
        resolveCache: MutableMap<String, ResolvedAirport?>
    ): ParsedRow {
        val fields = adapter.adapt { key -> positions[key]?.let { record.values.getOrNull(it) }.orEmpty() }
        val issues = fields.problems.map { CsvImportIssue(it.code, it.message, sourceRowNumber = record.rowNumber) }.toMutableList()
        val origin = fields.originIata
        val destination = fields.destinationIata
        val date = fields.departureDate
        if (origin != null && destination == origin) issues += CsvImportIssue("INVALID_DESTINATION", "Destination must be a different airport", sourceRowNumber = record.rowNumber)
        var departure: FlightTime? = null
        var arrival: FlightTime? = null
        if (issues.isEmpty() && origin != null && destination != null && date != null) {
            fun check(iata: String, on: LocalDate, label: String) = airportExistsCache.getOrPut("$iata|$on|$label") {
                try { airports.resolve(iata, on, label); AirportCheck.Valid } catch (_: io.tripventory.common.NotFoundException) { AirportCheck.Unknown }
                catch (error: IllegalArgumentException) { AirportCheck.NotValidOnDate(error.message ?: "$label airport is not valid on $on") }
            }
            val sameDayArrival = fields.arrivalDate
                ?: if (fields.arrivalTime != null && fields.departureTime != null && fields.arrivalTime < fields.departureTime) date.plusDays(1) else date
            for ((iata, on, label, prefix) in listOf(Quad(origin, date, "Origin", "ORIGIN"), Quad(destination, sameDayArrival, "Destination", "DESTINATION"))) when (val result = check(iata, on, label)) {
                AirportCheck.Unknown -> issues += CsvImportIssue("UNKNOWN_$prefix", "$label airport is not in the catalogue", sourceRowNumber = record.rowNumber)
                is AirportCheck.NotValidOnDate -> issues += CsvImportIssue("${prefix}_AIRPORT_NOT_VALID_ON_DATE", "${result.message.trimEnd('.')}. Fix the date, or add this flight manually and type the airport's ICAO code.", sourceRowNumber = record.rowNumber)
                AirportCheck.Valid -> Unit
            }
            if (issues.isEmpty() && fields.flightNumber != null) {
                exactTimes(fields, resolveCached(resolveCache, origin, date, "Origin"), resolveCached(resolveCache, destination, sameDayArrival, "Destination"))?.let { departure = it.first; arrival = it.second }
            }
            if (issues.isEmpty() && departure == null) {
                val arrivalDate = sameDayArrival
                if (arrivalDate.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
                    issues += CsvImportIssue("FUTURE_FLIGHT_WITHOUT_TIME", "A flight with only a date must be in the past; add upcoming flights manually with their times", sourceRowNumber = record.rowNumber)
                } else if (fields.departureTime != null || fields.arrivalTime != null) {
                    issues += CsvImportIssue("TIMES_NOT_USED_DATE_ONLY", "The clock times could not be placed in a time zone (flight number or airport time zone missing), so the flight is kept with its date only", sourceRowNumber = record.rowNumber)
                }
                return ParsedRow(if (issues.any { it.code != "TIMES_NOT_USED_DATE_ONLY" }) "INVALID" else "READY", issues, fields.flightNumber, origin, destination, null, null, true, date, arrivalDate)
            }
        }
        val state = if (issues.isEmpty()) "READY" else "INVALID"
        return ParsedRow(state, issues, fields.flightNumber, origin, destination, departure, arrival, departure == null, date, fields.arrivalDate ?: date)
    }

    private data class Quad(val iata: String, val date: LocalDate, val label: String, val prefix: String)

    /** Local times -> instants using each airport's own zone; explicit [CsvFlightFields.arrivalDate] or [CsvFlightFields.duration] picks the arrival day. */
    private fun exactTimes(fields: CsvFlightFields, origin: ResolvedAirport?, destination: ResolvedAirport?): Pair<FlightTime, FlightTime>? {
        val date = fields.departureDate ?: return null
        val depTime = fields.departureTime ?: return null
        val arrTime = fields.arrivalTime ?: return null
        val originZone = origin?.airport?.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
        val destinationZone = destination?.airport?.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
        val dep = runCatching { FlightTime.resolve(LocalDateTime.of(date, depTime), originZone) }.getOrNull() ?: return null
        fields.arrivalDate?.let { explicitArrDate ->
            val explicit = runCatching { FlightTime.resolve(LocalDateTime.of(explicitArrDate, arrTime), destinationZone) }.getOrNull()
            if (explicit != null && explicit.instant.isAfter(dep.instant)) return dep to explicit
        }
        val candidates = (-1L..2L).mapNotNull { runCatching { FlightTime.resolve(LocalDateTime.of(date.plusDays(it), arrTime), destinationZone) }.getOrNull() }
            .filter { it.instant.isAfter(dep.instant) }
        val arr = fields.duration?.let { expected -> candidates.minByOrNull { kotlin.math.abs(Duration.between(dep.instant, it.instant).minus(expected).seconds) } }
            ?: candidates.minByOrNull { it.instant }
        return arr?.let { dep to it }
    }

    private fun resolveOrThrow(cache: MutableMap<String, ResolvedAirport?>, iata: String, date: LocalDate, label: String): ResolvedAirport =
        cache.getOrPut("$iata|$date|$label") { airports.resolve(iata, date, label) } ?: error("unreachable")

    private fun commitDateOnly(
        userId: UUID,
        batchId: UUID,
        row: ImportRow,
        cache: MutableMap<String, ResolvedAirport?>,
        provider: String,
        refPrefix: String
    ): io.tripventory.shared.domain.footprint.FlightSegmentFact {
        val departureDate = requireNotNull(row.departureDate); val arrivalDate = requireNotNull(row.arrivalDate)
        val route = try {
            resolveOrThrow(cache, row.originIata, departureDate, "Origin") to resolveOrThrow(cache, row.destinationIata, arrivalDate, "Destination")
        } catch (error: IllegalArgumentException) {
            throw ConflictException("Row ${row.rowNumber}: ${error.message?.trimEnd('.')}. Nothing was imported; review the preview again.")
        }
        val originId = route.first.airport.geoEntityId
        val destinationId = route.second.airport.geoEntityId
        if (originId == destinationId) {
            throw ConflictException("Row ${row.rowNumber}: origin and destination must be different physical airports. Nothing was imported; review the preview again.")
        }
        val flight = DateOnlyFlight(UUID.randomUUID(), userId, "$refPrefix:$batchId:${row.rowNumber}", row.flightNumber, null, route.first.iata, route.second.iata, departureDate, arrivalDate, java.time.Instant.now())
        val saved = flightRepository.saveDateOnly(flight, originId, destinationId, provider, "USER_IMPORTED_UNCONFIRMED")
        return io.tripventory.shared.domain.footprint.FlightSegmentFact(
            id = saved.id.toString(),
            departureAirportId = originId.toString(),
            arrivalAirportId = destinationId.toString(),
            precision = io.tripventory.shared.domain.footprint.FlightPrecision.DATE_ONLY,
            departLocalDate = kotlinx.datetime.LocalDate(departureDate.year, departureDate.monthValue, departureDate.dayOfMonth),
            arriveLocalDate = kotlinx.datetime.LocalDate(arrivalDate.year, arrivalDate.monthValue, arrivalDate.dayOfMonth),
        )
    }

    private fun lockBatchStatus(userId: UUID, batchId: UUID): String = lockBatchMeta(userId, batchId).status

    private fun lockBatchMeta(userId: UUID, batchId: UUID): BatchMeta =
        jdbc.query(
            "SELECT status, source_schema, requires_passenger_confirmation, passenger_confirmed, passenger_confirmed_name FROM csv_import_batch WHERE id = ? AND user_id = ? FOR UPDATE",
            { rs, _ -> BatchMeta(rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getString(5)) },
            batchId, userId
        ).firstOrNull() ?: throw NotFoundException("CSV import batch was not found")

    private data class BatchMeta(
        val status: String,
        val sourceSchema: String,
        val requiresPassengerConfirmation: Boolean,
        val passengerConfirmed: Boolean,
        val passengerConfirmedName: String?
    )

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

    private data class ParsedRow(
        val state: String, val issues: List<CsvImportIssue>, val flightNumber: String?, val origin: String?, val destination: String?,
        val departure: FlightTime?, val arrival: FlightTime?, val dateOnly: Boolean = false, val departureDate: LocalDate? = null, val arrivalDate: LocalDate? = null
    )
    private sealed interface AirportCheck {
        data object Valid : AirportCheck
        data object Unknown : AirportCheck
        data class NotValidOnDate(val message: String) : AirportCheck
    }
    private data class Parts(val departure: FlightTime, val arrival: FlightTime)
    private data class ImportRow(val rowNumber: Int, val flightNumber: String?, val originIata: String, val destinationIata: String,
        val departureLocal: LocalDateTime?, val departureZone: String?, val departureOffset: String?, val departureInstant: java.time.Instant?,
        val arrivalLocal: LocalDateTime?, val arrivalZone: String?, val arrivalOffset: String?, val arrivalInstant: java.time.Instant?,
        val dateOnly: Boolean = false, val departureDate: LocalDate? = null, val arrivalDate: LocalDate? = null)

    private companion object { const val MAX_DATA_ROWS = 5_000 }
}

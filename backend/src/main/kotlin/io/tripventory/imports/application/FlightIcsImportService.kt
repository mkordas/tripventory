package io.tripventory.imports.application

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.batchInsert
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.ResolvedAirport
import io.tripventory.imports.domain.CsvSchema
import io.tripventory.imports.domain.IcsExtractedFlight
import io.tripventory.imports.domain.IcsFlightExtractor
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.FlightQualityRuleEvaluator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Staged RFC-5545 `.ics` flight importer (`TV-253`).
 * Every `.ics` batch requires explicit passenger-identity confirmation before commit (Tier C invariant).
 */
@Service
class FlightIcsImportService(
    private val jdbc: JdbcTemplate,
    private val airports: HistoricalAirportResolver,
    private val flightRepository: FlightActivityRepository,
    private val csvImports: FlightCsvImportService,
    private val objectMapper: ObjectMapper
) {
    @Transactional
    fun preview(userId: UUID, icsText: String): CsvImportPreview {
        val staged = stagePreview(userId, icsText)
        return csvImports.readPreview(userId, staged.batchId).copy(reused = staged.reused)
    }

    /** Stages the calendar without loading its rows; backs the compact view (`TV-326`). */
    @Transactional
    fun stagePreview(userId: UUID, icsText: String): StagedBatch {
        require(icsText.isNotBlank()) { "Calendar (.ics) content is empty" }
        require(icsText.length <= 5_000_000) { "Calendar (.ics) content exceeds the 5 MB limit" }
        flightRepository.lockUserTimeline(userId)

        val digest = MessageDigest.getInstance("SHA-256").digest(icsText.toByteArray()).joinToString("") { "%02x".format(it) }
        val existingBatch = jdbc.query(
            "SELECT id, status FROM csv_import_batch WHERE user_id = ? AND content_sha256 = ? AND source_schema = 'ICS' ORDER BY created_at DESC LIMIT 1",
            { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("status") },
            userId, digest
        ).firstOrNull()
        if (existingBatch != null && existingBatch.second != "COMMITTED") {
            return StagedBatch(existingBatch.first, reused = true)
        }

        val extracted = IcsFlightExtractor.extract(icsText)
        require(extracted.isNotEmpty()) { "No flight events were found in the .ics calendar" }
        require(extracted.size <= MAX_EVENTS) { "Calendar contains more than 5,000 flight events; split the file into smaller imports" }

        val batchId = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO csv_import_batch(id, user_id, original_csv, content_sha256, status, source_schema, requires_passenger_confirmation, passenger_confirmed)
               VALUES (?, ?, ?, ?, 'PREVIEWED', ?, TRUE, FALSE)""".trimIndent(),
            batchId, userId, icsText, digest, CsvSchema.ICS.name
        )

        val existingExactByKey = mutableMapOf<String, UUID>()
        val existingSameDayByKey = mutableMapOf<String, UUID>()
        val existingDateOnlyByKey = mutableMapOf<String, UUID>()
        loadExistingFlightKeys(userId, existingExactByKey, existingSameDayByKey, existingDateOnlyByKey)

        val resolveCache = mutableMapOf<String, ResolvedAirport?>()
        val airportCheckCache = mutableMapOf<String, AirportCheck>()
        val priorFingerprints = mutableMapOf<String, Int>()
        val priorDateOnly = mutableMapOf<String, Int>()
        val stagedIntervals = mutableListOf<ActivityInterval>()
        val existingIntervals = flightRepository.findActiveTimelineIntervals(userId)
        val relations = flightRepository.findRelationsForUser(userId)
        val intervalPrefix = "ics-$batchId-"
        val stagedRows = ArrayList<StagedIcsRow>(extracted.size)

        extracted.forEach { event ->
            val validated = validateEvent(event, airportCheckCache, resolveCache)
            var state = validated.state
            val issues = validated.issues.toMutableList()
            var duplicateOf: Int? = null

            if (validated.dateOnly && state != "INVALID" && validated.route != null) {
                val key = routeKey(validated.flightNumber, validated.route, validated.departureDate)
                val earlier = priorDateOnly[key]
                val existingId = existingDateOnlyByKey[key]
                val sameDayExact = if (validated.flightNumber != null) existingSameDayByKey[key] else null
                if (earlier != null) {
                    state = if (validated.flightNumber == null) "REQUIRES_REVIEW" else "DUPLICATE"
                    duplicateOf = earlier
                    issues += CsvImportIssue("DUPLICATE_IN_FILE", "Event ${event.eventNumber} is an exact duplicate of event $earlier", event.eventNumber, listOf(earlier))
                } else if (existingId != null) {
                    state = "DUPLICATE"
                    issues += CsvImportIssue("ALREADY_IMPORTED", "Event ${event.eventNumber} matches an existing flight already in this travel log", event.eventNumber, relatedActivityId = existingId.toString())
                } else {
                    priorDateOnly[key] = event.eventNumber
                    if (sameDayExact != null) {
                        state = "REQUIRES_REVIEW"
                        issues += CsvImportIssue("AMBIGUOUS_EXISTING_FLIGHT", "Event ${event.eventNumber} matches a flight with the same number and route on this local date", event.eventNumber, relatedActivityId = sameDayExact.toString())
                    }
                }
            } else if (state != "INVALID" && validated.departure != null && validated.arrival != null && validated.flightNumber != null && validated.origin != null && validated.destination != null && validated.route != null) {
                val fingerprint = routeKey(validated.flightNumber, validated.route, validated.departure.instant)
                val sameDayKey = routeKey(validated.flightNumber, validated.route, validated.departure.localDateTime.toLocalDate())
                val sameBatch = priorFingerprints[fingerprint]
                if (sameBatch != null) {
                    state = "DUPLICATE"
                    duplicateOf = sameBatch
                    issues += CsvImportIssue("DUPLICATE_IN_FILE", "Event ${event.eventNumber} is an exact duplicate of event $sameBatch", event.eventNumber, listOf(sameBatch))
                } else {
                    val existingExactId = existingExactByKey[fingerprint]
                    val sameDayId = existingSameDayByKey[sameDayKey]
                    if (existingExactId != null) {
                        state = "DUPLICATE"
                        issues += CsvImportIssue("ALREADY_IMPORTED", "Event ${event.eventNumber} matches an existing flight already in this travel log", event.eventNumber, relatedActivityId = existingExactId.toString())
                    } else {
                        if (sameDayId != null) {
                            state = "REQUIRES_REVIEW"
                            issues += CsvImportIssue("AMBIGUOUS_EXISTING_FLIGHT", "Event ${event.eventNumber} matches a flight with the same number and route on this local date", event.eventNumber, relatedActivityId = sameDayId.toString())
                        }
                        if (state != "INVALID") {
                            priorFingerprints[fingerprint] = event.eventNumber
                            val origin = resolveCached(resolveCache, validated.origin, validated.departure.localDateTime.toLocalDate(), "Origin")?.airport
                            val destination = resolveCached(resolveCache, validated.destination, validated.arrival.localDateTime.toLocalDate(), "Destination")?.airport
                            val durationProblem = FlightQualityRuleEvaluator.durationProblem(
                                validated.departure.instant.toEpochMilli(),
                                validated.arrival.instant.toEpochMilli(),
                                origin?.takeIf { it.latitude != null && it.longitude != null }?.let { GeoCoordinate(it.latitude!!, it.longitude!!) },
                                destination?.takeIf { it.latitude != null && it.longitude != null }?.let { GeoCoordinate(it.latitude!!, it.longitude!!) }
                            )
                            val interval = ActivityInterval(
                                ActivityId("$intervalPrefix${event.eventNumber}"), UserId(userId.toString()), ActivityKind.FLIGHT,
                                ActivityStatus.PLANNED, TemporalRange(validated.departure.instant.toEpochMilli(), validated.arrival.instant.toEpochMilli())
                            )
                            val overlap = if (durationProblem == null) {
                                TimelineValidator.findUnexplainedOverlaps(interval, existingIntervals + stagedIntervals, relations)
                            } else emptyList()
                            if (durationProblem != null) {
                                state = "INVALID"
                                issues += CsvImportIssue("IMPLAUSIBLE_DURATION", "Event ${event.eventNumber} has an impossible duration or speed ($durationProblem)", event.eventNumber)
                            } else if (overlap.isNotEmpty()) {
                                state = "INVALID"
                                val conflictingRows = overlap.mapNotNull { it.conflicting.id.value.takeIf { id -> id.startsWith(intervalPrefix) }?.removePrefix(intervalPrefix)?.toIntOrNull() }.distinct().sorted()
                                val conflictingExisting = overlap.map { it.conflicting.id.value }.filterNot { it.startsWith(intervalPrefix) }.distinct()
                                issues += CsvImportIssue(
                                    code = "TIMELINE_OVERLAP",
                                    message = if (conflictingRows.isNotEmpty()) "Event ${event.eventNumber} overlaps event(s) ${conflictingRows.joinToString(", ")}" else "Event ${event.eventNumber} overlaps an existing activity in your timeline",
                                    sourceRowNumber = event.eventNumber,
                                    relatedRowNumbers = conflictingRows,
                                    relatedActivityId = conflictingExisting.firstOrNull()
                                )
                            } else {
                                stagedIntervals += interval
                            }
                        }
                    }
                }
            }

            stagedRows += StagedIcsRow(
                rowNumber = event.eventNumber,
                originalRow = event.originalEvent,
                validated = validated,
                state = state,
                issuesJson = objectMapper.writeValueAsString(issues),
                duplicateOf = duplicateOf,
                passengerHint = event.passengerHint
            )
        }

        jdbc.batchInsert(
            """INSERT INTO csv_import_row(batch_id, row_number, original_row, flight_number, origin_iata, destination_iata,
                departure_local, departure_zone, departure_offset, departure_at, arrival_local, arrival_zone, arrival_offset,
                arrival_at, row_state, issues, duplicate_of_row, time_precision, departure_date, arrival_date, passenger_hint)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)""".trimIndent(),
            stagedRows
        ) { ps, row ->
            ps.setObject(1, batchId)
            ps.setInt(2, row.rowNumber)
            ps.setString(3, row.originalRow)
            ps.setString(4, row.validated.flightNumber)
            ps.setString(5, row.validated.origin)
            ps.setString(6, row.validated.destination)
            ps.setObject(7, row.validated.departure?.localDateTime)
            ps.setString(8, row.validated.departure?.zoneId?.id)
            ps.setString(9, row.validated.departure?.offset?.id)
            ps.setTimestamp(10, row.validated.departure?.instant?.let(java.sql.Timestamp::from))
            ps.setObject(11, row.validated.arrival?.localDateTime)
            ps.setString(12, row.validated.arrival?.zoneId?.id)
            ps.setString(13, row.validated.arrival?.offset?.id)
            ps.setTimestamp(14, row.validated.arrival?.instant?.let(java.sql.Timestamp::from))
            ps.setString(15, row.state)
            ps.setString(16, row.issuesJson)
            if (row.duplicateOf != null) ps.setInt(17, row.duplicateOf) else ps.setNull(17, java.sql.Types.INTEGER)
            ps.setString(18, if (row.validated.dateOnly) "DATE_ONLY" else "EXACT_INSTANT")
            ps.setObject(19, row.validated.departureDate.takeIf { row.validated.dateOnly })
            ps.setObject(20, row.validated.arrivalDate.takeIf { row.validated.dateOnly })
            ps.setString(21, row.passengerHint)
        }
        return StagedBatch(batchId)
    }

    @Transactional
    fun confirmPassenger(userId: UUID, batchId: UUID, confirmed: Boolean, passengerName: String?): CsvImportPreview {
        applyConfirmPassenger(userId, batchId, confirmed, passengerName)
        return csvImports.readPreview(userId, batchId)
    }

    /** Records the passenger decision without loading rows; backs the compact commit view (`TV-326`). */
    @Transactional
    fun applyConfirmPassenger(userId: UUID, batchId: UUID, confirmed: Boolean, passengerName: String?) {
        // Lock timeline before the batch row so confirm-passenger / ICS commit never deadlocks with CSV commit (TV-331).
        flightRepository.lockUserTimeline(userId)
        val status = jdbc.query(
            "SELECT status FROM csv_import_batch WHERE id = ? AND user_id = ? FOR UPDATE",
            { rs, _ -> rs.getString(1) }, batchId, userId
        ).firstOrNull() ?: throw NotFoundException("ICS import batch was not found")
        if (status == "COMMITTED") throw ConflictException("Import batch is already committed")
        val cleanName = normalizePassengerName(passengerName)
        jdbc.update(
            """UPDATE csv_import_batch
               SET passenger_confirmed = ?,
                   passenger_confirmed_at = CASE WHEN ? THEN now() ELSE NULL END,
                   passenger_confirmed_name = CASE WHEN ? THEN ? ELSE NULL END
               WHERE id = ? AND user_id = ?""".trimIndent(),
            confirmed, confirmed, confirmed, cleanName, batchId, userId
        )
    }

    @Transactional
    fun commit(userId: UUID, batchId: UUID, passengerConfirmed: Boolean, passengerName: String?): CsvImportPreview {
        applyCommit(userId, batchId, passengerConfirmed, passengerName)
        return csvImports.readPreview(userId, batchId)
    }

    /** Commits without loading rows. The supplied passenger decision is an assertion, not consent. */
    @Transactional
    fun applyCommit(userId: UUID, batchId: UUID, passengerConfirmed: Boolean, passengerName: String?) {
        verifyCommitPassenger(userId, batchId, passengerConfirmed, passengerName)
        csvImports.applyCommit(userId, batchId)
    }

    /** Commits and returns the bounded confirmed-change discovery result (`?view=result`, `TV-331`). */
    @Transactional
    fun commitResult(
        userId: UUID,
        batchId: UUID,
        passengerConfirmed: Boolean,
        passengerName: String?,
    ): io.tripventory.shared.api.ConfirmedChangeDto {
        verifyCommitPassenger(userId, batchId, passengerConfirmed, passengerName)
        return csvImports.commitResult(userId, batchId)
    }

    private fun verifyCommitPassenger(userId: UUID, batchId: UUID, passengerConfirmed: Boolean, passengerName: String?) {
        // Both views take the timeline lock before the batch, exactly like CSV commit.
        flightRepository.lockUserTimeline(userId)
        if (!passengerConfirmed) return // CSV commit still enforces the persisted passenger gate.
        val (confirmed, confirmedName) = jdbc.query(
            """SELECT passenger_confirmed, passenger_confirmed_name
               FROM csv_import_batch
               WHERE id = ? AND user_id = ? AND source_schema = 'ICS' FOR UPDATE""".trimIndent(),
            { rs, _ -> rs.getBoolean(1) to rs.getString(2) }, batchId, userId
        ).firstOrNull() ?: throw NotFoundException("ICS import batch was not found")
        if (!confirmed || confirmedName != normalizePassengerName(passengerName)) {
            throw ConflictException("Passenger identity must be confirmed again before committing imported calendar flights")
        }
    }

    private fun normalizePassengerName(name: String?): String? =
        name?.trim()?.takeIf(String::isNotEmpty)?.take(120)

    private fun validateEvent(
        event: IcsExtractedFlight,
        airportCheckCache: MutableMap<String, AirportCheck>,
        resolveCache: MutableMap<String, ResolvedAirport?>
    ): ValidatedEvent {
        val issues = event.problems.map { CsvImportIssue(it.code, it.message, sourceRowNumber = event.eventNumber) }.toMutableList()
        val origin = event.originIata
        val destination = event.destinationIata
        val depDate = event.departureDate
        val arrDate = event.arrivalDate ?: depDate

        var departure: FlightTime? = null
        var arrival: FlightTime? = null
        var route: Pair<UUID, UUID>? = null

        if (issues.isEmpty() && origin != null && destination != null && depDate != null && arrDate != null) {
            fun check(iata: String, on: LocalDate, label: String) = airportCheckCache.getOrPut("$iata|$on|$label") {
                try { airports.resolve(iata, on, label); AirportCheck.Valid }
                catch (_: NotFoundException) { AirportCheck.Unknown }
                catch (error: IllegalArgumentException) { AirportCheck.NotValidOnDate(error.message ?: "$label airport is not valid on $on") }
            }
            for ((iata, on, label, prefix) in listOf(Quad(origin, depDate, "Origin", "ORIGIN"), Quad(destination, arrDate, "Destination", "DESTINATION"))) {
                when (val result = check(iata, on, label)) {
                    AirportCheck.Unknown -> issues += CsvImportIssue("UNKNOWN_$prefix", "$label airport is not in the catalogue", sourceRowNumber = event.eventNumber)
                    is AirportCheck.NotValidOnDate -> issues += CsvImportIssue("${prefix}_AIRPORT_NOT_VALID_ON_DATE", "${result.message.trimEnd('.')}. Fix the date, or add this flight manually.", sourceRowNumber = event.eventNumber)
                    AirportCheck.Valid -> Unit
                }
            }
            fun resolveRoute(onDeparture: LocalDate, onArrival: LocalDate): Pair<UUID, UUID>? {
                val from = resolveCached(resolveCache, origin, onDeparture, "Origin")?.airport?.geoEntityId
                val destinationId = resolveCached(resolveCache, destination, onArrival, "Destination")?.airport?.geoEntityId
                if (from == null || destinationId == null) {
                    issues += CsvImportIssue("INVALID_DESTINATION", "Airport identity could not be resolved on the local flight date", sourceRowNumber = event.eventNumber)
                    return null
                }
                if (from == destinationId) {
                    issues += CsvImportIssue("INVALID_DESTINATION", "Origin and destination must be different physical airports", sourceRowNumber = event.eventNumber)
                    return null
                }
                return from to destinationId
            }
            if (issues.isEmpty()) route = resolveRoute(depDate, arrDate)
            if (issues.isEmpty() && !event.dateOnly && event.flightNumber != null) {
                val originResolved = resolveCached(resolveCache, origin, depDate, "Origin")
                val destResolved = resolveCached(resolveCache, destination, arrDate, "Destination")
                val pair = resolveExactTimes(event, originResolved, destResolved)
                if (pair != null) {
                    if (!pair.first.instant.isBefore(pair.second.instant)) {
                        issues += CsvImportIssue("INVALID_ROUTE_TIME", "Arrival must be after departure", sourceRowNumber = event.eventNumber)
                    } else {
                        departure = pair.first
                        arrival = pair.second
                        route = resolveRoute(pair.first.localDateTime.toLocalDate(), pair.second.localDateTime.toLocalDate())
                    }
                }
            }
            if (issues.isEmpty() && departure == null) {
                if (arrDate.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
                    issues += CsvImportIssue("FUTURE_FLIGHT_WITHOUT_TIME", "A flight with only a date must be in the past; add upcoming flights manually with their times", sourceRowNumber = event.eventNumber)
                } else if (!event.dateOnly) {
                    issues += CsvImportIssue("TIMES_NOT_USED_DATE_ONLY", "The clock times could not be placed in a time zone (flight number or airport time zone missing), so the flight is kept with its date only", sourceRowNumber = event.eventNumber)
                }
                return ValidatedEvent(
                    state = if (issues.any { it.code != "TIMES_NOT_USED_DATE_ONLY" }) "INVALID" else "READY",
                    issues = issues,
                    flightNumber = event.flightNumber,
                    origin = origin,
                    destination = destination,
                    departure = null,
                    arrival = null,
                    dateOnly = true,
                    departureDate = depDate,
                    arrivalDate = arrDate,
                    route = route
                )
            }
        }
        val state = if (issues.isEmpty()) "READY" else "INVALID"
        return ValidatedEvent(state, issues, event.flightNumber, origin, destination, departure, arrival, departure == null, depDate, arrDate, route)
    }

    private fun resolveExactTimes(event: IcsExtractedFlight, origin: ResolvedAirport?, destination: ResolvedAirport?): Pair<FlightTime, FlightTime>? {
        val originZone = origin?.airport?.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        val destZone = destination?.airport?.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }

        val depInstant = event.departureInstant
        val arrInstant = event.arrivalInstant
        if (depInstant != null && arrInstant != null) {
            val depZoned = depInstant.atZone(originZone ?: event.departureZoneId ?: ZoneOffset.UTC)
            val arrZoned = arrInstant.atZone(destZone ?: event.arrivalZoneId ?: ZoneOffset.UTC)
            return FlightTime(depZoned.toLocalDateTime(), depZoned.zone, depZoned.offset, depInstant) to
                FlightTime(arrZoned.toLocalDateTime(), arrZoned.zone, arrZoned.offset, arrInstant)
        }

        val depLdt = event.departureLocalDateTime ?: return null
        val arrLdt = event.arrivalLocalDateTime ?: return null
        val resolvedDepZone = event.departureZoneId ?: originZone ?: return null
        val resolvedArrZone = event.arrivalZoneId ?: destZone ?: return null
        val dep = runCatching { FlightTime.resolve(depLdt, resolvedDepZone) }.getOrNull() ?: return null
        val arr = runCatching { FlightTime.resolve(arrLdt, resolvedArrZone) }.getOrNull() ?: return null
        return dep to arr
    }

    private fun loadExistingFlightKeys(
        userId: UUID,
        existingExactByKey: MutableMap<String, UUID>,
        existingSameDayByKey: MutableMap<String, UUID>,
        existingDateOnlyByKey: MutableMap<String, UUID>
    ) {
        jdbc.query(
            """SELECT f.activity_id, f.flight_number, f.origin_airport_id, f.destination_airport_id, f.scheduled_departure_at,
                      f.scheduled_departure_local::date AS departure_date
               FROM flight_activity f
               JOIN activity a ON a.id = f.activity_id
               WHERE f.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED' AND f.time_precision = 'EXACT_INSTANT'""".trimIndent(),
            { rs ->
                val activityId = rs.getObject("activity_id", UUID::class.java)
                val flightNumber = rs.getString("flight_number")
                val route = rs.getObject("origin_airport_id", UUID::class.java) to rs.getObject("destination_airport_id", UUID::class.java)
                val depInstant = rs.getTimestamp("scheduled_departure_at").toInstant()
                val depDate = rs.getObject("departure_date", LocalDate::class.java)
                existingExactByKey.putIfAbsent(routeKey(flightNumber, route, depInstant), activityId)
                existingSameDayByKey.putIfAbsent(routeKey(flightNumber, route, depDate), activityId)
            },
            userId
        )
        jdbc.query(
            """SELECT f.activity_id, f.flight_number, f.scheduled_departure_date,
                      f.origin_airport_id, f.destination_airport_id
               FROM flight_activity f JOIN activity a ON a.id = f.activity_id
               WHERE f.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED' AND f.time_precision = 'DATE_ONLY'""".trimIndent(),
            { rs ->
                val route = rs.getObject("origin_airport_id", UUID::class.java) to rs.getObject("destination_airport_id", UUID::class.java)
                val key = routeKey(rs.getString("flight_number"), route, rs.getObject("scheduled_departure_date", LocalDate::class.java))
                existingDateOnlyByKey.putIfAbsent(key, rs.getObject("activity_id", UUID::class.java))
                existingSameDayByKey.putIfAbsent(key, rs.getObject("activity_id", UUID::class.java))
            },
            userId
        )
    }

    private fun resolveCached(cache: MutableMap<String, ResolvedAirport?>, iata: String, date: LocalDate, label: String): ResolvedAirport? =
        "$iata|$date|$label".let { key ->
            if (cache.containsKey(key)) cache[key] else runCatching { airports.resolve(iata, date, label) }.getOrNull().also { cache[key] = it }
        }

    private fun routeKey(number: String?, route: Pair<UUID, UUID>, time: Any?) =
        listOf(number ?: "-", route.first, route.second, time).joinToString("|")

    private data class Quad(val iata: String, val date: LocalDate, val label: String, val prefix: String)
    private sealed interface AirportCheck {
        data object Valid : AirportCheck
        data object Unknown : AirportCheck
        data class NotValidOnDate(val message: String) : AirportCheck
    }
    private data class ValidatedEvent(
        val state: String,
        val issues: List<CsvImportIssue>,
        val flightNumber: String?,
        val origin: String?,
        val destination: String?,
        val departure: FlightTime?,
        val arrival: FlightTime?,
        val dateOnly: Boolean,
        val departureDate: LocalDate?,
        val arrivalDate: LocalDate?,
        val route: Pair<UUID, UUID>?
    )
    private data class StagedIcsRow(
        val rowNumber: Int,
        val originalRow: String,
        val validated: ValidatedEvent,
        val state: String,
        val issuesJson: String,
        val duplicateOf: Int?,
        val passengerHint: String?
    )

    private companion object { const val MAX_EVENTS = 5_000 }
}

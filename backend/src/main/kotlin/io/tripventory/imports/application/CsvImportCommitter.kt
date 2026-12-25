package io.tripventory.imports.application

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.application.ResolvedAirport
import io.tripventory.imports.domain.CsvSchema
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

@Service
class CsvImportCommitter(
    private val jdbc: JdbcTemplate,
    private val airports: HistoricalAirportResolver,
    private val flightRepository: FlightActivityRepository,
    private val confirmedChangeCapture: ConfirmedChangeCapture,
) {
    internal fun applyCommitInternal(
        userId: UUID,
        batchId: UUID,
        captureResult: Boolean,
    ): ConfirmedChangeDto {
        flightRepository.lockUserTimeline(userId)
        val batch = lockBatchMeta(userId, batchId)
        if (batch.status == "COMMITTED") return ConfirmedChangeDto()
        if (batch.requiresPassengerConfirmation && !batch.passengerConfirmed) {
            throw ConflictException("Passenger identity must be confirmed before committing imported calendar flights")
        }
        val isIcs = batch.sourceSchema == CsvSchema.ICS.name
        val provider = if (isIcs) "ICS_IMPORT" else "CSV_IMPORT"
        val refPrefix = if (isIcs) "ics" else "csv"
        val rows = jdbc.query(
            "SELECT * FROM csv_import_row WHERE batch_id = ? AND row_state = 'READY' ORDER BY row_number FOR UPDATE",
            { rs, _ ->
                val precision = rs.getString("time_precision") ?: "EXACT_INSTANT"
                ImportRow(
                    rs.getInt("row_number"), rs.getString("flight_number"), requireNotNull(rs.getString("origin_iata")).trim(), requireNotNull(rs.getString("destination_iata")).trim(),
                    rs.getObject("departure_local", LocalDateTime::class.java), rs.getString("departure_zone"), rs.getString("departure_offset"), rs.getTimestamp("departure_at")?.toInstant(),
                    rs.getObject("arrival_local", LocalDateTime::class.java), rs.getString("arrival_zone"), rs.getString("arrival_offset"), rs.getTimestamp("arrival_at")?.toInstant(),
                    precision != "EXACT_INSTANT", rs.getObject("departure_date", LocalDate::class.java), rs.getObject("arrival_date", LocalDate::class.java),
                    precision, rs.getObject("departure_span_start", LocalDate::class.java), rs.getObject("departure_span_end", LocalDate::class.java),
                )
            }, batchId
        )
        if (rows.isEmpty()) return ConfirmedChangeDto()
        val baseline = if (captureResult && rows.any { it.dateOnly }) confirmedChangeCapture.loadBaseline(userId) else null
        val existing = flightRepository.findActiveTimelineIntervals(userId).toMutableList()
        val relations = flightRepository.findRelationsForUser(userId)
        val committedRowByActivityId = mutableMapOf<String, Int>()
        val commitResolveCache = mutableMapOf<String, ResolvedAirport?>()
        val addedFlights = mutableListOf<FlightSegmentFact>()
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
        if (!captureResult) return ConfirmedChangeDto(accepted = accepted, pending = pending)
        return confirmedChangeCapture.capture(
            userId = userId,
            baseline = baseline,
            delta = ConfirmedChangeDelta(addedFlights = addedFlights),
            counts = ConfirmedChangeCounts(accepted = accepted, pending = pending),
        )
    }

    internal fun lockBatchStatus(userId: UUID, batchId: UUID): String = lockBatchMeta(userId, batchId).status

    private fun commitDateOnly(
        userId: UUID,
        batchId: UUID,
        row: ImportRow,
        cache: MutableMap<String, ResolvedAirport?>,
        provider: String,
        refPrefix: String
    ): FlightSegmentFact {
        val precision = io.tripventory.aviation.domain.FlightTimePrecision.valueOf(row.timePrecision)
        val resolveDep = if (precision == io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY) requireNotNull(row.departureDate) else requireNotNull(row.departureSpanStart)
        val resolveArr = if (precision == io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY) requireNotNull(row.arrivalDate) else requireNotNull(row.departureSpanEnd)
        val route = try {
            if (precision.isHistoricalCoarse) {
                fun resolveSpan(code: String, label: String): ResolvedAirport =
                    cache.getOrPut("$code|$resolveDep|$resolveArr|$label") {
                        airports.resolveCoarse(code, resolveDep, resolveArr, label)
                    } ?: error("unreachable")
                resolveSpan(row.originIata, "Origin") to resolveSpan(row.destinationIata, "Destination")
            } else {
                resolveOrThrow(cache, row.originIata, resolveDep, "Origin") to resolveOrThrow(cache, row.destinationIata, resolveArr, "Destination")
            }
        } catch (error: IllegalArgumentException) {
            throw ConflictException("Row ${row.rowNumber}: ${error.message?.trimEnd('.')}. Nothing was imported; review the preview again.")
        }
        val originId = route.first.airport.geoEntityId
        val destinationId = route.second.airport.geoEntityId
        if (originId == destinationId) {
            throw ConflictException("Row ${row.rowNumber}: origin and destination must be different physical airports. Nothing was imported; review the preview again.")
        }
        val flight = DateOnlyFlight(
            id = UUID.randomUUID(),
            userId = userId,
            candidateId = "$refPrefix:$batchId:${row.rowNumber}",
            flightNumber = row.flightNumber,
            carrierCode = null,
            originIata = route.first.iata,
            destinationIata = route.second.iata,
            departureDate = row.departureDate.takeIf { precision == io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY },
            arrivalDate = row.arrivalDate.takeIf { precision == io.tripventory.aviation.domain.FlightTimePrecision.DATE_ONLY },
            createdAt = java.time.Instant.now(),
            timePrecision = precision,
            departureSpanStart = row.departureSpanStart.takeIf { precision.isHistoricalCoarse },
            departureSpanEnd = row.departureSpanEnd.takeIf { precision.isHistoricalCoarse },
        )
        val saved = flightRepository.saveDateOnly(flight, originId, destinationId, provider, "USER_IMPORTED_UNCONFIRMED")
        val factPrecision = when (precision) {
            io.tripventory.aviation.domain.FlightTimePrecision.MONTH -> FlightPrecision.MONTH
            io.tripventory.aviation.domain.FlightTimePrecision.YEAR -> FlightPrecision.YEAR
            else -> FlightPrecision.DATE_ONLY
        }
        return FlightSegmentFact(
            id = saved.id.toString(),
            departureAirportId = originId.toString(),
            arrivalAirportId = destinationId.toString(),
            precision = factPrecision,
            departLocalDate = kotlinx.datetime.LocalDate(resolveDep.year, resolveDep.monthValue, resolveDep.dayOfMonth),
            arriveLocalDate = kotlinx.datetime.LocalDate(resolveArr.year, resolveArr.monthValue, resolveArr.dayOfMonth),
        )
    }

    private fun resolveOrThrow(cache: MutableMap<String, ResolvedAirport?>, iata: String, date: LocalDate, label: String): ResolvedAirport =
        cache.getOrPut("$iata|$date|$label") { airports.resolve(iata, date, label) } ?: error("unreachable")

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

    private data class Parts(val departure: FlightTime, val arrival: FlightTime)
    private data class ImportRow(val rowNumber: Int, val flightNumber: String?, val originIata: String, val destinationIata: String,
        val departureLocal: LocalDateTime?, val departureZone: String?, val departureOffset: String?, val departureInstant: java.time.Instant?,
        val arrivalLocal: LocalDateTime?, val arrivalZone: String?, val arrivalOffset: String?, val arrivalInstant: java.time.Instant?,
        val dateOnly: Boolean = false, val departureDate: LocalDate? = null, val arrivalDate: LocalDate? = null,
        val timePrecision: String = if (dateOnly) "DATE_ONLY" else "EXACT_INSTANT",
        val departureSpanStart: LocalDate? = null, val departureSpanEnd: LocalDate? = null)
}

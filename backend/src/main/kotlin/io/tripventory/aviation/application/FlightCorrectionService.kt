package io.tripventory.aviation.application

import tools.jackson.databind.ObjectMapper
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

data class FlightMomentInput(val localDateTime: String, val timeZoneId: String, val utcOffset: String)
data class FlightCorrectionCommand(
    val expectedVersion: Long,
    val status: FlightStatus? = null,
    val actualDeparture: FlightMomentInput? = null,
    val actualArrival: FlightMomentInput? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null,
    val timePrecision: FlightTimePrecision? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val flightNumber: String? = null,
    val carrierCode: String? = null,
)

internal data class CurrentFlight(
    val status: FlightStatus,
    val actualDeparture: Instant?,
    val actualArrival: Instant?,
    val registration: String?,
    val actualDestinationAirportId: UUID?,
    val scheduledDestinationIata: String?,
    val version: Long,
    val scheduledDeparture: Instant,
    val scheduledArrival: Instant,
    val scheduledDepartureLocal: LocalDateTime? = null,
    val scheduledArrivalLocal: LocalDateTime? = null,
    val actualDepartureLocal: LocalDateTime? = null,
    val actualArrivalLocal: LocalDateTime? = null,
    val scheduledArrivalZone: String? = null,
    val actualArrivalSource: String? = null,
    val scheduledArrivalAirportZone: String? = null,
)

data class LiveLandingResult(
    val status: FlightStatus,
    val rowVersion: Long,
    val completed: Boolean,
    val actualArrivalAt: Instant?,
    val actualArrivalSource: String?,
)

internal data class AppliedFlightCorrection(
    val status: FlightStatus,
    val interval: ActivityInterval?,
    val changedFields: Map<String, Any?>
)

@Service
class FlightCorrectionService(
    private val jdbc: JdbcTemplate,
    private val airports: AirportCatalogService,
    private val objectMapper: ObjectMapper,
    private val flightRepository: FlightActivityRepository,
    private val liveMoments: LiveMomentRecorder,
) {
    @Transactional
    fun correct(userId: UUID, flightId: UUID, command: FlightCorrectionCommand): Map<String, Any?> {
        require(command.expectedVersion >= 0) { "Expected version must be non-negative" }
        require(command.actualAircraftRegistration == null || command.actualAircraftRegistration.length <= 24) { "Aircraft registration is too long" }
        require((command.actualDeparture == null) == (command.actualArrival == null)) {
            "Actual departure and arrival must be supplied together"
        }
        // Serialize the correction with all other writes to this user's timeline.
        flightRepository.lockUserTimeline(userId)
        val untimed = loadCurrentUntimed(userId, flightId)
        if (untimed != null) {
            return correctUntimed(userId, flightId, command, untimed)
        }
        require(
            command.timePrecision == null && command.departureDate == null && command.arrivalDate == null &&
                command.departureSpanStart == null && command.departureSpanEnd == null &&
                command.flightNumber == null && command.carrierCode == null
        ) {
            "Historical precision fields can only be edited on untimed historical flights"
        }
        val current = loadCurrent(userId, flightId)
        if (current.version != command.expectedVersion) {
            throw ConflictException("Flight changed on another device. Refresh it before applying this correction.")
        }
        val applied = applyLocked(
            userId,
            flightId,
            command,
            current,
            flightRepository.findActiveTimelineIntervals(userId).filterNot { it.id.value == flightId.toString() },
            flightRepository.findRelationsForUser(userId),
            changeSource = "MANUAL_USER",
            timeSource = "MANUAL_USER",
        )
        return mapOf(
            "id" to flightId,
            "status" to applied.status.name,
            "rowVersion" to current.version + 1,
            "changedFields" to applied.changedFields.keys
        )
    }

    private data class CurrentUntimedFlight(
        val status: FlightStatus,
        val timePrecision: FlightTimePrecision,
        val departureDate: LocalDate?,
        val arrivalDate: LocalDate?,
        val departureSpanStart: LocalDate?,
        val departureSpanEnd: LocalDate?,
        val flightNumber: String?,
        val carrierCode: String?,
        val registration: String?,
        val actualDestinationAirportId: UUID?,
        val scheduledDestinationIata: String?,
        val version: Long,
    )

    private fun loadCurrentUntimed(userId: UUID, flightId: UUID): CurrentUntimedFlight? = jdbc.query(
        """SELECT f.flight_status, f.time_precision, f.scheduled_departure_date, f.scheduled_arrival_date,
                  f.departure_span_start, f.departure_span_end, f.flight_number, f.marketing_carrier_code,
                  f.actual_aircraft_registration, f.actual_destination_airport_id,
                  destination.current_iata_code AS scheduled_destination_iata, a.row_version
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id
             JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
            WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL
              AND f.time_precision IN ('DATE_ONLY', 'MONTH', 'YEAR')
            FOR UPDATE OF a, f""".trimIndent(),
        { rs, _ ->
            CurrentUntimedFlight(
                status = FlightStatus.valueOf(rs.getString("flight_status")),
                timePrecision = FlightTimePrecision.valueOf(rs.getString("time_precision")),
                departureDate = rs.getObject("scheduled_departure_date", LocalDate::class.java),
                arrivalDate = rs.getObject("scheduled_arrival_date", LocalDate::class.java),
                departureSpanStart = rs.getObject("departure_span_start", LocalDate::class.java),
                departureSpanEnd = rs.getObject("departure_span_end", LocalDate::class.java),
                flightNumber = rs.getString("flight_number"),
                carrierCode = rs.getString("marketing_carrier_code"),
                registration = rs.getString("actual_aircraft_registration"),
                actualDestinationAirportId = rs.getObject("actual_destination_airport_id", UUID::class.java),
                scheduledDestinationIata = rs.getString("scheduled_destination_iata")?.trim(),
                version = rs.getLong("row_version"),
            )
        }, flightId, userId
    ).firstOrNull()

    private fun correctUntimed(
        userId: UUID,
        flightId: UUID,
        command: FlightCorrectionCommand,
        current: CurrentUntimedFlight,
    ): Map<String, Any?> {
        if (current.version != command.expectedVersion) {
            throw ConflictException("Flight changed on another device. Refresh it before applying this correction.")
        }
        require(command.actualDeparture == null && command.actualArrival == null) {
            "Clock times cannot be added to an untimed historical flight"
        }
        val targetPrecision = command.timePrecision ?: current.timePrecision
        require(targetPrecision.isUntimed) { "Untimed historical flights only support DATE_ONLY, MONTH or YEAR precision" }
        val requestedStatus = command.status ?: current.status
        require(requestedStatus == FlightStatus.COMPLETED || requestedStatus == FlightStatus.DIVERTED) {
            "Historical untimed flights can only be COMPLETED or DIVERTED"
        }

        val todayPlusSlack = LocalDate.now(ZoneOffset.UTC).plusDays(1)
        var nextDepDate = current.departureDate
        var nextArrDate = current.arrivalDate
        var nextSpanStart = current.departureSpanStart
        var nextSpanEnd = current.departureSpanEnd

        val dateEditRequested = command.timePrecision != null || command.departureDate != null || command.arrivalDate != null ||
            command.departureSpanStart != null || command.departureSpanEnd != null
        if (dateEditRequested) {
            when (targetPrecision) {
                FlightTimePrecision.DATE_ONLY -> {
                    require(command.departureSpanStart == null && command.departureSpanEnd == null) {
                        "DATE_ONLY precision must not carry a coarse span"
                    }
                    val dep = parseIsoDate(command.departureDate ?: current.departureDate?.toString(), "Departure")
                    val arr = parseIsoDate(command.arrivalDate ?: current.arrivalDate?.toString(), "Arrival")
                    require(!arr.isBefore(dep)) { "Arrival date cannot be before the departure date" }
                    require(ChronoUnit.DAYS.between(dep, arr) <= 1) { "A single flight cannot span more than one calendar day; check the dates" }
                    require(!arr.isAfter(todayPlusSlack)) { "A completed flight cannot land in the future" }
                    nextDepDate = dep
                    nextArrDate = arr
                    nextSpanStart = null
                    nextSpanEnd = null
                }
                FlightTimePrecision.MONTH -> {
                    require(command.departureDate == null && command.arrivalDate == null) {
                        "MONTH precision must not carry exact departure or arrival dates"
                    }
                    val start = parseIsoDate(command.departureSpanStart ?: current.departureSpanStart?.toString(), "Departure span start")
                    val end = parseIsoDate(command.departureSpanEnd ?: current.departureSpanEnd?.toString(), "Departure span end")
                    require(start.year in 1900..2200) { "Year must be between 1900 and 2200" }
                    require(start.dayOfMonth == 1 && end == start.withDayOfMonth(start.lengthOfMonth())) {
                        "MONTH precision requires a closed single-month span (first day to last day of the month)"
                    }
                    require(start.year < todayPlusSlack.year || (start.year == todayPlusSlack.year && start.monthValue <= todayPlusSlack.monthValue)) {
                        "A historical month flight cannot be in the future"
                    }
                    nextDepDate = null
                    nextArrDate = null
                    nextSpanStart = start
                    nextSpanEnd = end
                }
                FlightTimePrecision.YEAR -> {
                    require(command.departureDate == null && command.arrivalDate == null) {
                        "YEAR precision must not carry exact departure or arrival dates"
                    }
                    val start = parseIsoDate(command.departureSpanStart ?: current.departureSpanStart?.toString(), "Departure span start")
                    val end = parseIsoDate(command.departureSpanEnd ?: current.departureSpanEnd?.toString(), "Departure span end")
                    require(start.year in 1900..2200) { "Year must be between 1900 and 2200" }
                    require(start.monthValue == 1 && start.dayOfMonth == 1 && end.year == start.year && end.monthValue == 12 && end.dayOfMonth == 31) {
                        "YEAR precision requires a closed single-year span (Jan 1 to Dec 31 of the same year)"
                    }
                    require(start.year <= todayPlusSlack.year) { "A historical year flight cannot be in the future" }
                    nextDepDate = null
                    nextArrDate = null
                    nextSpanStart = start
                    nextSpanEnd = end
                }
                FlightTimePrecision.EXACT_INSTANT -> throw IllegalArgumentException("Untimed historical flights cannot switch to EXACT_INSTANT")
            }
        }

        val nextNumber = if (command.flightNumber != null) {
            val cleaned = command.flightNumber.filterNot(Char::isWhitespace).uppercase()
            if (cleaned.isEmpty()) null else {
                require(FLIGHT_NUMBER_PATTERN.matches(cleaned)) { "Flight number must look like LO123 (airline code and up to four digits)" }
                cleaned
            }
        } else current.flightNumber

        val nextCarrier = if (command.carrierCode != null) {
            val cleaned = command.carrierCode.trim().uppercase()
            if (cleaned.isEmpty()) null else {
                require(CARRIER_CODE_PATTERN.matches(cleaned)) { "Airline code must be 2 or 3 letters or digits" }
                cleaned
            }
        } else current.carrierCode

        val destinationAirport = command.actualDestinationIata?.let { airports.requireByIataCode(it.uppercase()) }
        val resultingDestination = when (requestedStatus) {
            FlightStatus.DIVERTED -> {
                val destId = destinationAirport?.geoEntityId ?: current.actualDestinationAirportId
                require(destId != null) { "A diverted flight needs an actual destination airport" }
                val actualIata = command.actualDestinationIata?.uppercase() ?: actualDestinationIata(current.actualDestinationAirportId)
                require(actualIata != null && actualIata != current.scheduledDestinationIata) {
                    "A diverted flight's actual destination must differ from its scheduled destination"
                }
                destId
            }
            FlightStatus.COMPLETED -> {
                require(command.actualDestinationIata == null) { "An actual destination can only be recorded for a diverted flight" }
                null
            }
            else -> throw IllegalArgumentException("Historical untimed flights can only be COMPLETED or DIVERTED")
        }

        val changed = linkedMapOf<String, Any?>()
        if (requestedStatus != current.status) changed["status"] = requestedStatus.name
        if (targetPrecision != current.timePrecision) changed["timePrecision"] = targetPrecision.name
        if (nextDepDate != current.departureDate) changed["departureDate"] = nextDepDate?.toString()
        if (nextArrDate != current.arrivalDate) changed["arrivalDate"] = nextArrDate?.toString()
        if (nextSpanStart != current.departureSpanStart) changed["departureSpanStart"] = nextSpanStart?.toString()
        if (nextSpanEnd != current.departureSpanEnd) changed["departureSpanEnd"] = nextSpanEnd?.toString()
        if (command.flightNumber != null && nextNumber != current.flightNumber) changed["flightNumber"] = nextNumber
        if (command.carrierCode != null && nextCarrier != current.carrierCode) changed["carrierCode"] = nextCarrier
        if (command.actualAircraftRegistration != null) changed["aircraftRegistration"] = command.actualAircraftRegistration.trim()
        if (resultingDestination != current.actualDestinationAirportId) changed["actualDestinationAirportId"] = resultingDestination?.toString()
        if (changed.isEmpty()) throw IllegalArgumentException("At least one correction must be supplied")

        val previous = mapOf(
            "status" to current.status.name,
            "timePrecision" to current.timePrecision.name,
            "departureDate" to current.departureDate?.toString(),
            "arrivalDate" to current.arrivalDate?.toString(),
            "departureSpanStart" to current.departureSpanStart?.toString(),
            "departureSpanEnd" to current.departureSpanEnd?.toString(),
            "flightNumber" to current.flightNumber,
            "carrierCode" to current.carrierCode,
            "aircraftRegistration" to current.registration,
            "actualDestinationAirportId" to current.actualDestinationAirportId?.toString(),
        )

        jdbc.update(
            """UPDATE activity SET status = 'COMPLETED', occupied_start_at = NULL, occupied_end_at = NULL,
                      row_version = row_version + 1, updated_at = now()
                WHERE id = ? AND user_id = ? AND row_version = ?""".trimIndent(),
            flightId, userId, current.version
        ).also { if (it != 1) throw ConflictException("Flight changed on another device. Refresh it before applying this correction.") }

        jdbc.update(
            """UPDATE flight_activity SET flight_status = ?, time_precision = ?,
                  scheduled_departure_date = ?, scheduled_arrival_date = ?,
                  departure_span_start = ?, departure_span_end = ?,
                  flight_number = ?, marketing_carrier_code = ?,
                  actual_aircraft_registration = COALESCE(?, actual_aircraft_registration),
                  aircraft_source = CASE WHEN ? THEN 'MANUAL_USER' ELSE aircraft_source END,
                  actual_destination_airport_id = ?,
                  actual_destination_source = CASE WHEN ? THEN 'MANUAL_USER' WHEN ? THEN NULL ELSE actual_destination_source END,
                  manual_correction_at = now()
                WHERE activity_id = ? AND user_id = ?""".trimIndent(),
            requestedStatus.name, targetPrecision.name,
            nextDepDate, nextArrDate,
            nextSpanStart, nextSpanEnd,
            nextNumber, nextCarrier,
            command.actualAircraftRegistration?.trim(), command.actualAircraftRegistration != null,
            resultingDestination,
            destinationAirport != null, resultingDestination == null,
            flightId, userId
        )
        jdbc.update(
            """INSERT INTO flight_change_audit(id, user_id, activity_id, change_source, changed_fields, previous_values, new_values)
               VALUES (?, ?, ?, 'MANUAL_USER', ?::jsonb, ?::jsonb, ?::jsonb)""".trimIndent(),
            UUID.randomUUID(), userId, flightId,
            objectMapper.writeValueAsString(changed.keys), objectMapper.writeValueAsString(previous), objectMapper.writeValueAsString(changed)
        )
        val statusRetracted = requestedStatus == FlightStatus.CANCELLED || requestedStatus == FlightStatus.DIVERTED
        val routeChanged = resultingDestination != current.actualDestinationAirportId
        val dateChanged = targetPrecision != current.timePrecision ||
            nextDepDate != current.departureDate ||
            nextArrDate != current.arrivalDate ||
            nextSpanStart != current.departureSpanStart ||
            nextSpanEnd != current.departureSpanEnd
        if (statusRetracted || routeChanged || dateChanged) {
            liveMoments.retract(userId, flightId.toString())
        }
        return mapOf(
            "id" to flightId,
            "status" to requestedStatus.name,
            "timePrecision" to targetPrecision.name,
            "rowVersion" to current.version + 1,
            "changedFields" to changed.keys
        )
    }

    private fun parseIsoDate(raw: String?, label: String): LocalDate = try {
        LocalDate.parse(requireNotNull(raw) { "$label is required" }.trim())
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("$label must use the format YYYY-MM-DD")
    }

    /**
     * Completes a timed `PLANNED` segment once from a live `LANDED` action (`docs/architecture/LIVE_MOMENTS.md`, TV-1060).
     *
     * Runs inside the caller's transaction while the user's timeline lock is held.
     * - When [writeActualArrival] is true and no actual arrival is stored yet, writes `observedAt` rounded to the
     *   nearest minute in the arrival airport's IANA zone with provenance `USER_LIVE_LANDED`.
     * - When a segment already has an actual arrival, or [writeActualArrival] is false (TV-1066 landing question),
     *   keeps the existing arrival untouched.
     * - When the segment is already `COMPLETED`, performs no mutation and returns `completed = false`.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun completeFromLiveLanding(
        userId: UUID,
        flightId: UUID,
        observedAt: Instant,
        writeActualArrival: Boolean,
    ): LiveLandingResult {
        val current = loadCurrent(userId, flightId)
        if (current.status == FlightStatus.COMPLETED) {
            return LiveLandingResult(
                status = FlightStatus.COMPLETED,
                rowVersion = current.version,
                completed = false,
                actualArrivalAt = current.actualArrival,
                actualArrivalSource = current.actualArrivalSource,
            )
        }
        if (current.status != FlightStatus.PLANNED) {
            throw ConflictException("Live state updates apply only to planned or completed flights.")
        }
        val roundedArrival = if (writeActualArrival && current.actualArrival == null) {
            observedAt.plusSeconds(30).truncatedTo(ChronoUnit.MINUTES)
        } else null
        val arrivalInput = roundedArrival?.let { instant ->
            val zone = resolveLiveFlightZone(current.scheduledArrivalZone, current.scheduledArrivalAirportZone)
            val zoned = instant.atZone(zone)
            FlightMomentInput(
                localDateTime = zoned.toLocalDateTime().toString(),
                timeZoneId = zone.id,
                utcOffset = zoned.offset.id,
            )
        }
        val applied = applyLocked(
            userId = userId,
            flightId = flightId,
            command = FlightCorrectionCommand(
                expectedVersion = current.version,
                status = FlightStatus.COMPLETED,
                actualArrival = arrivalInput,
            ),
            current = current,
            existing = flightRepository.findActiveTimelineIntervals(userId).filterNot { it.id.value == flightId.toString() },
            relations = flightRepository.findRelationsForUser(userId),
            changeSource = USER_LIVE_LANDED,
            timeSource = USER_LIVE_LANDED,
            allowLiveLandingActuals = true,
            retractOnDateChange = false,
        )
        return LiveLandingResult(
            status = applied.status,
            rowVersion = current.version + 1,
            completed = true,
            actualArrivalAt = roundedArrival ?: current.actualArrival,
            actualArrivalSource = if (roundedArrival != null) USER_LIVE_LANDED else current.actualArrivalSource,
        )
    }

    internal fun loadCurrent(userId: UUID, flightId: UUID): CurrentFlight = jdbc.query(
        """SELECT f.flight_status, f.actual_departure_at, f.actual_arrival_at,
                  f.actual_aircraft_registration, f.actual_destination_airport_id,
                  destination.current_iata_code AS scheduled_destination_iata,
                  a.row_version, f.scheduled_departure_at, f.scheduled_arrival_at,
                  f.scheduled_departure_local, f.scheduled_arrival_local,
                  f.actual_departure_local, f.actual_arrival_local,
                  f.scheduled_arrival_zone, destination.timezone_id AS scheduled_arrival_airport_zone,
                  f.actual_arrival_source
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id
             JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
            WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL AND f.time_precision = 'EXACT_INSTANT'
            FOR UPDATE OF a, f""".trimIndent(),
        { rs, _ -> CurrentFlight(
            FlightStatus.valueOf(rs.getString("flight_status")),
            rs.getTimestamp("actual_departure_at")?.toInstant(),
            rs.getTimestamp("actual_arrival_at")?.toInstant(),
            rs.getString("actual_aircraft_registration"),
            rs.getObject("actual_destination_airport_id", UUID::class.java),
            rs.getString("scheduled_destination_iata")?.trim(),
            rs.getLong("row_version"),
            rs.getTimestamp("scheduled_departure_at").toInstant(),
            rs.getTimestamp("scheduled_arrival_at").toInstant(),
            rs.getObject("scheduled_departure_local", LocalDateTime::class.java),
            rs.getObject("scheduled_arrival_local", LocalDateTime::class.java),
            rs.getObject("actual_departure_local", LocalDateTime::class.java),
            rs.getObject("actual_arrival_local", LocalDateTime::class.java),
            rs.getString("scheduled_arrival_zone"),
            rs.getString("actual_arrival_source"),
            rs.getString("scheduled_arrival_airport_zone"),
        ) }, flightId, userId
    ).firstOrNull() ?: throw NotFoundException("Flight was not found")

    internal fun applyLocked(
        userId: UUID,
        flightId: UUID,
        command: FlightCorrectionCommand,
        current: CurrentFlight,
        existing: List<ActivityInterval>,
        relations: List<ActivityRelation>,
        changeSource: String,
        timeSource: String,
        allowLiveLandingActuals: Boolean = false,
        retractOnDateChange: Boolean = true,
    ): AppliedFlightCorrection {
        if (current.version != command.expectedVersion) {
            throw ConflictException("Flight changed on another device. Refresh it before applying this correction.")
        }
        val requestedStatus = command.status ?: current.status
        validateTransition(current.status, requestedStatus)
        val destinationAirport = command.actualDestinationIata?.let { airports.requireByIataCode(it.uppercase()) }
        // A diverted flight lands at the actual destination: its catalogue zone, not the scheduled one, labels the arrival.
        val arrivalAirportZone = if (requestedStatus == FlightStatus.DIVERTED) {
            val landedAirport = destinationAirport
                ?: actualDestinationIata(current.actualDestinationAirportId)?.let { airports.requireByIataCode(it) }
            // A catalogue zone the JVM does not know falls back to the zone the client sent instead of failing the correction.
            landedAirport?.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        } else null
        val departure = command.actualDeparture?.toPersisted()
        val arrival = command.actualArrival?.toPersisted(arrivalAirportZone)
        if (departure != null || arrival != null) {
            require(requestedStatus == FlightStatus.COMPLETED || requestedStatus == FlightStatus.DIVERTED) {
                "Actual departure and arrival times can only be recorded for a completed or diverted flight"
            }
        }
        require(departure == null || departure.instant.isBefore(arrival!!.instant)) {
            "Actual departure must be before actual arrival"
        }
        val destination = destinationAirport?.geoEntityId
        val resultingDestination = destination ?: current.actualDestinationAirportId
        if (requestedStatus == FlightStatus.COMPLETED && !allowLiveLandingActuals && current.status != FlightStatus.COMPLETED) {
            require((departure?.instant ?: current.actualDeparture) != null && (arrival?.instant ?: current.actualArrival) != null) {
                "A completed flight needs both actual departure and actual arrival times"
            }
        }
        if (requestedStatus == FlightStatus.DIVERTED) {
            require(resultingDestination != null) { "A diverted flight needs an actual destination airport" }
            val actualIata = command.actualDestinationIata?.uppercase() ?: actualDestinationIata(current.actualDestinationAirportId)
            require(actualIata != null && actualIata != current.scheduledDestinationIata) {
                "A diverted flight's actual destination must differ from its scheduled destination"
            }
        } else if (command.actualDestinationIata != null) {
            throw IllegalArgumentException("An actual destination can only be recorded for a diverted flight")
        }

        val effectiveStart = departure?.instant ?: current.actualDeparture ?: current.scheduledDeparture
        val effectiveEnd = arrival?.instant ?: current.actualArrival ?: current.scheduledArrival
        if (!effectiveStart.isBefore(effectiveEnd)) {
            if (allowLiveLandingActuals) {
                throw ConflictException("Landing time must be after departure.")
            }
            throw IllegalArgumentException("The resulting flight interval is invalid")
        }
        var candidate: ActivityInterval? = null
        if (requestedStatus != FlightStatus.CANCELLED) {
            val candidateInterval = ActivityInterval(
                ActivityId(flightId.toString()), UserId(userId.toString()), ActivityKind.FLIGHT,
                if (requestedStatus == FlightStatus.PLANNED || requestedStatus == FlightStatus.UNCONFIRMED) ActivityStatus.PLANNED else ActivityStatus.COMPLETED,
                TemporalRange(effectiveStart.toEpochMilli(), effectiveEnd.toEpochMilli())
            )
            candidate = candidateInterval
            val conflicts = TimelineValidator.findUnexplainedOverlaps(
                candidateInterval,
                existing,
                relations
            )
            if (conflicts.isNotEmpty()) {
                throw ConflictException("These actual flight times overlap another activity in your timeline. Review the conflict before saving.")
            }
        }

        val previous = mapOf(
            "status" to current.status.name,
            "actualDeparture" to current.actualDeparture?.toString(),
            "actualArrival" to current.actualArrival?.toString(),
            "aircraftRegistration" to current.registration,
            "actualDestinationAirportId" to current.actualDestinationAirportId
        )
        val changed = changedFields(command, current, departure, arrival, destination)
        if (changed.isEmpty()) throw IllegalArgumentException("At least one correction must be supplied")

        val genericStatus = when (requestedStatus) {
            FlightStatus.PLANNED, FlightStatus.UNCONFIRMED -> "PLANNED"
            FlightStatus.COMPLETED, FlightStatus.DIVERTED -> "COMPLETED"
            FlightStatus.CANCELLED -> "CANCELLED"
        }
        jdbc.update(
            """UPDATE activity SET status = ?, occupied_start_at = ?, occupied_end_at = ?,
                      row_version = row_version + 1, updated_at = now()
                WHERE id = ? AND user_id = ? AND row_version = ?""".trimIndent(),
            genericStatus,
            if (requestedStatus == FlightStatus.CANCELLED) null else Timestamp.from(effectiveStart),
            if (requestedStatus == FlightStatus.CANCELLED) null else Timestamp.from(effectiveEnd),
            flightId, userId, current.version
        ).also { if (it != 1) throw ConflictException("Flight changed on another device. Refresh it before applying this correction.") }

        jdbc.update(
            """UPDATE flight_activity SET flight_status = ?,
                 actual_departure_local = COALESCE(?, actual_departure_local),
                 actual_departure_zone = COALESCE(?, actual_departure_zone),
                 actual_departure_offset = COALESCE(?, actual_departure_offset),
                 actual_departure_at = COALESCE(?, actual_departure_at),
                 actual_arrival_local = COALESCE(?, actual_arrival_local),
                 actual_arrival_zone = COALESCE(?, actual_arrival_zone),
                 actual_arrival_offset = COALESCE(?, actual_arrival_offset),
                 actual_arrival_at = COALESCE(?, actual_arrival_at),
                 actual_departure_source = CASE WHEN ? THEN ? ELSE actual_departure_source END,
                 actual_arrival_source = CASE WHEN ? THEN ? ELSE actual_arrival_source END,
                 actual_aircraft_registration = COALESCE(?, actual_aircraft_registration),
                 aircraft_source = CASE WHEN ? THEN 'MANUAL_USER' ELSE aircraft_source END,
                 actual_destination_airport_id = COALESCE(?, actual_destination_airport_id),
                 actual_destination_source = CASE WHEN ? THEN 'MANUAL_USER' ELSE actual_destination_source END,
                 manual_correction_at = now()
               WHERE activity_id = ? AND user_id = ?""".trimIndent(),
            requestedStatus.name,
            departure?.localDateTime, departure?.zoneId?.id, departure?.offset?.id, departure?.instant?.let(Timestamp::from),
            arrival?.localDateTime, arrival?.zoneId?.id, arrival?.offset?.id, arrival?.instant?.let(Timestamp::from),
            departure != null, timeSource, arrival != null, timeSource,
            command.actualAircraftRegistration?.trim(), command.actualAircraftRegistration != null,
            destination, destination != null, flightId, userId
        )
        jdbc.update(
            """INSERT INTO flight_change_audit(id, user_id, activity_id, change_source, changed_fields, previous_values, new_values)
               VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb)""".trimIndent(),
            UUID.randomUUID(), userId, flightId,
            changeSource,
            objectMapper.writeValueAsString(changed.keys), objectMapper.writeValueAsString(previous), objectMapper.writeValueAsString(changed)
        )
        val statusRetracted = requestedStatus == FlightStatus.CANCELLED || requestedStatus == FlightStatus.DIVERTED
        val routeChanged = resultingDestination != current.actualDestinationAirportId
        val previousDepartureDate = (current.actualDepartureLocal ?: current.scheduledDepartureLocal)?.toLocalDate()
            ?: departure?.let { (current.actualDeparture ?: current.scheduledDeparture).atZone(it.zoneId).toLocalDate() }
        val previousArrivalDate = (current.actualArrivalLocal ?: current.scheduledArrivalLocal)?.toLocalDate()
            ?: arrival?.let { (current.actualArrival ?: current.scheduledArrival).atZone(it.zoneId).toLocalDate() }
        val dateChanged = retractOnDateChange && (
            (departure != null && departure.localDateTime.toLocalDate() != previousDepartureDate) ||
                (arrival != null && arrival.localDateTime.toLocalDate() != previousArrivalDate)
            )
        if (statusRetracted || routeChanged || dateChanged) {
            liveMoments.retract(userId, flightId.toString())
        }
        return AppliedFlightCorrection(requestedStatus, candidate, changed)
    }

    private fun changedFields(
        command: FlightCorrectionCommand,
        current: CurrentFlight,
        departure: PersistedMoment? = null,
        arrival: PersistedMoment? = null,
        destination: UUID? = null,
    ): LinkedHashMap<String, Any?> {
        val requestedStatus = command.status ?: current.status
        val changed = linkedMapOf<String, Any?>()
        if (command.status != null) changed["status"] = requestedStatus.name
        if (departure != null) changed["actualDeparture"] = departure.instant.toString()
        if (arrival != null) changed["actualArrival"] = arrival.instant.toString()
        if (command.actualAircraftRegistration != null) changed["aircraftRegistration"] = command.actualAircraftRegistration.trim()
        if (destination != null) changed["actualDestinationAirportId"] = destination.toString()
        return changed
    }

    private fun validateTransition(from: FlightStatus, to: FlightStatus) {
        if (from != to && from in setOf(FlightStatus.COMPLETED, FlightStatus.DIVERTED, FlightStatus.CANCELLED)) {
            throw ConflictException("A flight marked ${from.name} is terminal and cannot be changed to ${to.name}. Correct its actual details without reopening it.")
        }
    }

    private fun actualDestinationIata(id: UUID?): String? = id?.let { airportId ->
        jdbc.query("SELECT current_iata_code FROM airport_detail WHERE geo_entity_id = ?", { rs, _ -> rs.getString(1)?.trim() }, airportId).firstOrNull()
    }

    /** [airportZone], when known, replaces the client-sent zone and the offset must be valid in it at that local time. */
    private fun FlightMomentInput.toPersisted(airportZone: ZoneId? = null): PersistedMoment {
        val local = LocalDateTime.parse(localDateTime)
        val zone = airportZone ?: ZoneId.of(timeZoneId)
        val offset = ZoneOffset.of(utcOffset)
        if (airportZone != null) {
            require(offset in zone.rules.getValidOffsets(local)) {
                "UTC offset $utcOffset is not valid in ${zone.id} at $localDateTime. Enter the local time and offset at the airport where the flight landed."
            }
        }
        val time = io.tripventory.aviation.domain.FlightTime.resolve(local, zone, offset)
        return PersistedMoment(time.instant, time.localDateTime, zone, offset)
    }

    private data class PersistedMoment(val instant: Instant, val localDateTime: LocalDateTime, val zoneId: ZoneId, val offset: ZoneOffset)

    companion object {
        const val USER_LIVE_LANDED = "USER_LIVE_LANDED"
        private val CARRIER_CODE_PATTERN = Regex("[A-Z0-9]{2,3}")
        private val FLIGHT_NUMBER_PATTERN = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    }
}

package io.tripventory.aviation.application

import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightFieldProvenance
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.UUID

/** Published when a new PLANNED manual flight is persisted (never for COMPLETED/DATE_ONLY historical entries). */
data class PlannedFlightCreatedEvent(val userId: UUID, val flightId: UUID, val privateFlight: Boolean = false)

/** Local airport time as the user knows it; [utcOffset] is only required when the local time is ambiguous (clock change). */
data class ManualFlightMoment(val localDateTime: String, val utcOffset: String? = null)

data class ManualFlightCommand(
    val clientMutationId: UUID,
    /** Optional (`RV-02`): blank means unknown, never a placeholder such as "XX000". */
    val flightNumber: String?,
    val originIata: String,
    val destinationIata: String,
    val departure: ManualFlightMoment? = null,
    val arrival: ManualFlightMoment? = null,
    /** PLANNED or COMPLETED only; the client derives it from its clock when the flight is entered and sends it explicitly. */
    val status: FlightStatus,
    /** EXACT_INSTANT (default), DATE_ONLY (`YYYY-MM-DD`), MONTH (`departureSpanStart..End`), or YEAR (`departureSpanStart..End`). */
    val timePrecision: FlightTimePrecision = FlightTimePrecision.EXACT_INSTANT,
    /** Optional airline code, kept when the number is unknown. */
    val carrierCode: String? = null,
    /** Closed inclusive span start (`YYYY-MM-01` for MONTH; `YYYY-01-01` for YEAR). */
    val departureSpanStart: String? = null,
    /** Closed inclusive span end (`YYYY-MM-last` for MONTH; `YYYY-12-31` for YEAR). */
    val departureSpanEnd: String? = null,
    val excludeFromRecurringSharing: Boolean = false,
)

data class ManualFlightResult(val activity: FlightActivity?, val created: Boolean, val dateOnly: DateOnlyFlight? = null) {
    val id: UUID get() = activity?.id ?: dateOnly!!.id
    val status: FlightStatus get() = if (activity != null) activity.status else FlightStatus.COMPLETED
    val flightNumber: String? get() = activity?.candidate?.flightNumber ?: dateOnly?.flightNumber
}

/**
 * Creates a flight the user typed in (typically offline), without a provider. Rules:
 * - airports are resolved from the typed code and the flight's local date (reused or retired IATA codes, closed airports; TV-223);
 *   the airport time zones come from the catalogue, never from the client; times are never shifted automatically;
 * - the request id makes the call idempotent: the same id returns the stored flight, a different payload under it is a conflict;
 * - the shared timeline validator rejects unexplained overlaps under the user's timeline lock (409, user reviews the times);
 * - a COMPLETED flight cannot land in the future (beyond [CLOCK_TOLERANCE]).
 */
@Service
class ManualFlightService(
    private val airports: HistoricalAirportResolver,
    private val repository: FlightActivityRepository,
    private val clock: Clock = Clock.systemUTC(),
    private val eventPublisher: ApplicationEventPublisher? = null,
) {
    @Transactional
    fun create(userId: UUID, command: ManualFlightCommand): ManualFlightResult {
        require(command.status == FlightStatus.PLANNED || command.status == FlightStatus.COMPLETED) {
            "A manually added flight can only be PLANNED or COMPLETED"
        }
        if (command.timePrecision == FlightTimePrecision.DATE_ONLY) return createDateOnly(userId, command)
        if (command.timePrecision.isHistoricalCoarse) return createCoarseHistorical(userId, command)
        require(command.departureSpanStart == null && command.departureSpanEnd == null) {
            "A timed flight must not carry a coarse departure span"
        }
        val depMoment = requireNotNull(command.departure) { "Departure time is required for a timed flight" }
        val arrMoment = requireNotNull(command.arrival) { "Arrival time is required for a timed flight" }
        require(command.carrierCode.isNullOrBlank()) { "An airline code without a flight number is only for flights with just a date" }
        // Blank means unknown: a flight told from memory or planned before booking has no number.
        val flightNumber = command.flightNumber?.takeIf { it.isNotBlank() }?.let(::normalizeFlightNumber).orEmpty()
        // The airport depends on the flight date (a code can be reused or retired), so the local date is read before the zone is known.
        val origin = airports.resolve(command.originIata, localDate(depMoment, "Departure"), "Origin")
        val destination = airports.resolve(command.destinationIata, localDate(arrMoment, "Arrival"), "Destination")
        require(origin.airport.geoEntityId != destination.airport.geoEntityId) { "Origin and destination must be different airports" }
        val departure = resolve(depMoment, origin.airport, "Departure")
        val arrival = resolve(arrMoment, destination.airport, "Arrival")
        require(departure.instant.isBefore(arrival.instant)) { "Departure must be before arrival (compare the local times and their airports' time zones)" }
        require(Duration.between(departure.instant, arrival.instant) <= MAX_FLIGHT_DURATION) {
            "A single flight cannot last more than ${MAX_FLIGHT_DURATION.toHours()} hours; check the dates"
        }
        if (command.status == FlightStatus.COMPLETED) {
            require(!arrival.instant.isAfter(clock.instant().plus(CLOCK_TOLERANCE))) {
                "A completed flight cannot land in the future; add it as planned instead"
            }
        }

        repository.lockUserTimeline(userId)
        val candidateId = command.clientMutationId.toString()
        repository.findByProviderCandidate(userId, PROVIDER_CODE, candidateId)?.let { existing ->
            val same = existing.candidate.flightNumber == flightNumber &&
                repository.scheduledAirportIds(userId, existing.id) == (origin.airport.geoEntityId to destination.airport.geoEntityId) &&
                existing.candidate.scheduledDeparture.instant == departure.instant &&
                existing.candidate.scheduledArrival.instant == arrival.instant
            if (!same) throw ConflictException("This request id was already used for a different flight")
            return ManualFlightResult(existing, created = false)
        }

        if (repository.candidateIdUsed(userId, PROVIDER_CODE, candidateId)) {
            throw ConflictException("This request id was already used for a flight that has since been deleted")
        }
        val activityId = UUID.randomUUID()
        val conflicts = TimelineValidator.findUnexplainedOverlaps(
            candidate = ActivityInterval(
                ActivityId(activityId.toString()), UserId(userId.toString()), ActivityKind.FLIGHT,
                if (command.status == FlightStatus.COMPLETED) ActivityStatus.COMPLETED else ActivityStatus.PLANNED,
                TemporalRange(departure.instant.toEpochMilli(), arrival.instant.toEpochMilli())
            ),
            existing = repository.findActiveTimelineIntervals(userId),
            relations = repository.findRelationsForUser(userId)
        )
        if (conflicts.isNotEmpty()) {
            throw ConflictException("This flight overlaps another activity in your timeline. Review the dates and times before adding it.")
        }
        val candidate = FlightCandidate(
            providerCode = PROVIDER_CODE, candidateId = candidateId, flightNumber = flightNumber,
            marketingCarrierCode = null, operatingCarrierCode = null,
            originIata = origin.iata, destinationIata = destination.iata,
            scheduledDeparture = departure, scheduledArrival = arrival,
            aircraftTypeCode = null, dataQualityLabel = DATA_QUALITY_LABEL
        )
        // A flight entered as completed already happened, so the times typed are its actual times (manual provenance);
        // without them a later correction such as adding the aircraft would be refused as "completed without actual times".
        val completed = command.status == FlightStatus.COMPLETED
        val activity = FlightActivity(
            activityId, userId, candidate, command.status, clock.instant(),
            actualDeparture = departure.takeIf { completed }, actualArrival = arrival.takeIf { completed },
            provenance = if (completed) FlightFieldProvenance(actualDeparture = "MANUAL_USER", actualArrival = "MANUAL_USER") else FlightFieldProvenance()
        )
        val saved = repository.saveWithAirports(activity, origin.airport.geoEntityId, destination.airport.geoEntityId)
        if (command.status == FlightStatus.PLANNED) {
            eventPublisher?.publishEvent(PlannedFlightCreatedEvent(userId, saved.id, command.excludeFromRecurringSharing))
        }
        return ManualFlightResult(saved, created = true)
    }

    /** Historical flight with dates only: COMPLETED, no times, no timeline window. Same-day onward departures are classified by the country rules (RV-02). */
    private fun createDateOnly(userId: UUID, command: ManualFlightCommand): ManualFlightResult {
        require(command.status == FlightStatus.COMPLETED) { "A flight with only a date must be a completed (historical) flight" }
        require(command.departureSpanStart == null && command.departureSpanEnd == null) { "A date-only flight must not carry a coarse departure span" }
        val depMoment = requireNotNull(command.departure) { "Departure date is required" }
        val arrMoment = requireNotNull(command.arrival) { "Arrival date is required" }
        require(depMoment.utcOffset == null && arrMoment.utcOffset == null) { "A flight with only a date has no UTC offset" }
        val departureDate = parseDate(depMoment.localDateTime, "Departure")
        val arrivalDate = parseDate(arrMoment.localDateTime, "Arrival")
        require(!arrivalDate.isBefore(departureDate)) { "Arrival date cannot be before the departure date" }
        require(java.time.temporal.ChronoUnit.DAYS.between(departureDate, arrivalDate) <= 1) { "A single flight cannot span more than one calendar day; check the dates" }
        require(!arrivalDate.isAfter(LocalDate.ofInstant(clock.instant().plus(CLOCK_TOLERANCE), ZoneOffset.UTC))) {
            "A completed flight cannot land in the future; add it as planned instead"
        }
        val number = command.flightNumber?.takeIf { it.isNotBlank() }?.let(::normalizeFlightNumber)
        val carrier = command.carrierCode?.takeIf { it.isNotBlank() }?.trim()?.uppercase()
        require(carrier == null || CARRIER_CODE.matches(carrier)) { "Airline code must be 2 or 3 letters or digits" }
        val origin = airports.resolve(command.originIata, departureDate, "Origin")
        val destination = airports.resolve(command.destinationIata, arrivalDate, "Destination")
        require(origin.airport.geoEntityId != destination.airport.geoEntityId) { "Origin and destination must be different airports" }

        repository.lockUserTimeline(userId)
        val candidateId = command.clientMutationId.toString()
        repository.findDateOnlyByCandidate(userId, PROVIDER_CODE, candidateId)?.let { existing ->
            val same = existing.timePrecision == FlightTimePrecision.DATE_ONLY &&
                existing.flightNumber == number && existing.carrierCode == carrier &&
                repository.scheduledAirportIds(userId, existing.id) == (origin.airport.geoEntityId to destination.airport.geoEntityId) &&
                existing.departureDate == departureDate && existing.arrivalDate == arrivalDate
            if (!same) throw ConflictException("This request id was already used for a different flight")
            return ManualFlightResult(null, created = false, dateOnly = existing)
        }
        if (repository.candidateIdUsed(userId, PROVIDER_CODE, candidateId)) {
            throw ConflictException("This request id was already used for a flight that has since been deleted")
        }
        val flight = DateOnlyFlight(UUID.randomUUID(), userId, candidateId, number, carrier, origin.iata, destination.iata, departureDate, arrivalDate, clock.instant())
        val saved = repository.saveDateOnly(flight, origin.airport.geoEntityId, destination.airport.geoEntityId, PROVIDER_CODE, DATA_QUALITY_LABEL)
        return ManualFlightResult(null, created = true, dateOnly = saved)
    }

    /** Historical flight with MONTH or YEAR precision: COMPLETED only, explicit closed span, no fabricated day or clock time. */
    private fun createCoarseHistorical(userId: UUID, command: ManualFlightCommand): ManualFlightResult {
        require(command.status == FlightStatus.COMPLETED) { "A historical month or year flight must be a completed flight" }
        require(command.departure == null && command.arrival == null) {
            "A ${command.timePrecision.name} flight must not carry exact departure or arrival dates or times"
        }
        val spanStart = parseDate(requireNotNull(command.departureSpanStart) { "Departure span start is required" }, "Departure span start")
        val spanEnd = parseDate(requireNotNull(command.departureSpanEnd) { "Departure span end is required" }, "Departure span end")
        validateCoarseSpan(command.timePrecision, spanStart, spanEnd)
        val todayPlusSlack = LocalDate.ofInstant(clock.instant().plus(CLOCK_TOLERANCE), ZoneOffset.UTC)
        when (command.timePrecision) {
            FlightTimePrecision.MONTH -> require(
                spanStart.year < todayPlusSlack.year ||
                    (spanStart.year == todayPlusSlack.year && spanStart.monthValue <= todayPlusSlack.monthValue)
            ) { "A historical month flight cannot be in the future" }
            FlightTimePrecision.YEAR -> require(spanStart.year <= todayPlusSlack.year) {
                "A historical year flight cannot be in the future"
            }
            else -> Unit
        }
        val number = command.flightNumber?.takeIf { it.isNotBlank() }?.let(::normalizeFlightNumber)
        val carrier = command.carrierCode?.takeIf { it.isNotBlank() }?.trim()?.uppercase()
        require(carrier == null || CARRIER_CODE.matches(carrier)) { "Airline code must be 2 or 3 letters or digits" }
        val origin = airports.resolveCoarse(command.originIata, spanStart, spanEnd, "Origin")
        val destination = airports.resolveCoarse(command.destinationIata, spanStart, spanEnd, "Destination")
        require(origin.airport.geoEntityId != destination.airport.geoEntityId) { "Origin and destination must be different airports" }

        repository.lockUserTimeline(userId)
        val candidateId = command.clientMutationId.toString()
        repository.findDateOnlyByCandidate(userId, PROVIDER_CODE, candidateId)?.let { existing ->
            val same = existing.timePrecision == command.timePrecision &&
                existing.flightNumber == number && existing.carrierCode == carrier &&
                repository.scheduledAirportIds(userId, existing.id) == (origin.airport.geoEntityId to destination.airport.geoEntityId) &&
                existing.departureSpanStart == spanStart && existing.departureSpanEnd == spanEnd
            if (!same) throw ConflictException("This request id was already used for a different flight")
            return ManualFlightResult(null, created = false, dateOnly = existing)
        }
        if (repository.candidateIdUsed(userId, PROVIDER_CODE, candidateId)) {
            throw ConflictException("This request id was already used for a flight that has since been deleted")
        }
        val flight = DateOnlyFlight(
            id = UUID.randomUUID(),
            userId = userId,
            candidateId = candidateId,
            flightNumber = number,
            carrierCode = carrier,
            originIata = origin.iata,
            destinationIata = destination.iata,
            departureDate = null,
            arrivalDate = null,
            createdAt = clock.instant(),
            timePrecision = command.timePrecision,
            departureSpanStart = spanStart,
            departureSpanEnd = spanEnd,
        )
        val saved = repository.saveDateOnly(flight, origin.airport.geoEntityId, destination.airport.geoEntityId, PROVIDER_CODE, DATA_QUALITY_LABEL)
        return ManualFlightResult(null, created = true, dateOnly = saved)
    }

    internal fun validateCoarseSpan(precision: FlightTimePrecision, start: LocalDate, end: LocalDate) {
        require(start.year in 1900..2200) { "Year must be between 1900 and 2200" }
        when (precision) {
            FlightTimePrecision.MONTH -> {
                val expectedEnd = start.withDayOfMonth(start.lengthOfMonth())
                require(start.dayOfMonth == 1 && end == expectedEnd) {
                    "MONTH precision requires a closed single-month span (first day to last day of the month)"
                }
            }
            FlightTimePrecision.YEAR -> {
                require(start.monthValue == 1 && start.dayOfMonth == 1 && end.year == start.year && end.monthValue == 12 && end.dayOfMonth == 31) {
                    "YEAR precision requires a closed single-year span (Jan 1 to Dec 31 of the same year)"
                }
            }
            else -> throw IllegalArgumentException("Expected MONTH or YEAR precision")
        }
    }

    private fun parseDate(text: String, label: String): LocalDate = try {
        LocalDate.parse(text.trim())
    } catch (error: DateTimeParseException) {
        throw IllegalArgumentException("$label date must use the format YYYY-MM-DD")
    }

    private fun normalizeFlightNumber(value: String?): String {
        val normalized = value.orEmpty().filterNot(Char::isWhitespace).uppercase()
        require(FLIGHT_NUMBER.matches(normalized)) { "Flight number must look like LO123 (airline code and up to four digits)" }
        return normalized
    }

    private fun localDate(moment: ManualFlightMoment, label: String): LocalDate = try {
        LocalDateTime.parse(moment.localDateTime).toLocalDate()
    } catch (error: DateTimeParseException) {
        throw IllegalArgumentException("$label time must use the local format YYYY-MM-DDTHH:mm")
    }

    private fun resolve(moment: ManualFlightMoment, airport: Airport, label: String): FlightTime {
        val zone = airport.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: throw IllegalArgumentException("${airport.iataCode} has no time zone in the catalogue yet, so its local time cannot be converted")
        val local = try {
            LocalDateTime.parse(moment.localDateTime)
        } catch (error: DateTimeParseException) {
            throw IllegalArgumentException("$label time must use the local format YYYY-MM-DDTHH:mm")
        }
        val offset = moment.utcOffset?.let {
            try { ZoneOffset.of(it) } catch (error: DateTimeException) { throw IllegalArgumentException("$label UTC offset is not valid") }
        }
        if (offset == null) return FlightTime.resolve(local, zone)
        require(offset in zone.rules.getValidOffsets(local)) {
            "$label UTC offset $offset is not valid in ${zone.id} at $local"
        }
        return FlightTime.resolve(local, zone, offset)
    }

    companion object {
        const val PROVIDER_CODE = "MANUAL"
        const val DATA_QUALITY_LABEL = "MANUAL_ENTRY"
        private val CARRIER_CODE = Regex("[A-Z0-9]{2,3}")
        private val FLIGHT_NUMBER = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
        private val MAX_FLIGHT_DURATION: Duration = Duration.ofHours(30)
        private val CLOCK_TOLERANCE: Duration = Duration.ofHours(24)
    }
}

package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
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

/** Local airport time as the user knows it; [utcOffset] is only required when the local time is ambiguous (clock change). */
data class ManualFlightMoment(val localDateTime: String, val utcOffset: String? = null)

data class ManualFlightCommand(
    val clientMutationId: UUID,
    val flightNumber: String,
    val originIata: String,
    val destinationIata: String,
    val departure: ManualFlightMoment,
    val arrival: ManualFlightMoment,
    /** PLANNED or COMPLETED only; the client derives it from its clock when the flight is entered and sends it explicitly. */
    val status: FlightStatus
)

data class ManualFlightResult(val activity: FlightActivity, val created: Boolean)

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
    private val clock: Clock = Clock.systemUTC()
) {
    @Transactional
    fun create(userId: UUID, command: ManualFlightCommand): ManualFlightResult {
        require(command.status == FlightStatus.PLANNED || command.status == FlightStatus.COMPLETED) {
            "A manually added flight can only be PLANNED or COMPLETED"
        }
        val flightNumber = normalizeFlightNumber(command.flightNumber)
        // The airport depends on the flight date (a code can be reused or retired), so the local date is read before the zone is known.
        val origin = airports.resolve(command.originIata, localDate(command.departure, "Departure"), "Origin")
        val destination = airports.resolve(command.destinationIata, localDate(command.arrival, "Arrival"), "Destination")
        require(origin.airport.geoEntityId != destination.airport.geoEntityId) { "Origin and destination must be different airports" }
        val departure = resolve(command.departure, origin.airport, "Departure")
        val arrival = resolve(command.arrival, destination.airport, "Arrival")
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
                existing.candidate.originIata == origin.iata && existing.candidate.destinationIata == destination.iata &&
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
        return ManualFlightResult(repository.saveWithAirports(activity, origin.airport.geoEntityId, destination.airport.geoEntityId), created = true)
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

    private fun normalizeFlightNumber(value: String): String {
        val normalized = value.filterNot(Char::isWhitespace).uppercase()
        require(FLIGHT_NUMBER.matches(normalized)) { "Flight number must look like LO123 (airline code and up to four digits)" }
        return normalized
    }

    companion object {
        const val PROVIDER_CODE = "MANUAL"
        const val DATA_QUALITY_LABEL = "MANUAL_ENTRY"
        private val FLIGHT_NUMBER = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
        private val MAX_FLIGHT_DURATION: Duration = Duration.ofHours(30)
        private val CLOCK_TOLERANCE: Duration = Duration.ofHours(24)
    }
}

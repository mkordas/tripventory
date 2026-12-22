package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** Evaluated only after the authenticated owner lookup; never grants ownership of a flight. */
fun interface SyntheticFlightClassifier {
    fun isSynthetic(flight: FlightActivity): Boolean
}

/** One immutable, trusted server-side configuration, not a selection supplied in an HTTP request. */
class LivePreviewFlightSelection private constructor(private val flight: DesignatedFlight?) {
    fun designated(): DesignatedFlight? = flight

    fun allowsFactualData(activity: FlightActivity): Boolean = flight?.matches(activity) ?: true

    fun isInPaidWindow(now: Instant): Boolean = flight?.let {
        !now.isBefore(it.departure.toInstant().minus(Duration.ofHours(3))) &&
            !now.isAfter(it.arrival.toInstant().plus(Duration.ofMinutes(90)))
    } ?: true

    companion object {
        fun unrestricted() = LivePreviewFlightSelection(null)
        fun exactly(flight: DesignatedFlight) = LivePreviewFlightSelection(flight)
    }
}

data class DesignatedFlight(
    val ownerId: UUID,
    val number: String,
    val origin: String,
    val destination: String,
    val departure: OffsetDateTime,
    val arrival: OffsetDateTime
) {
    init {
        require(number.matches(Regex("[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?"))) { "Expected a specific flight number" }
        require(origin.matches(Regex("[A-Z]{3}")) && destination.matches(Regex("[A-Z]{3}")) && origin != destination) {
            "Expected two different IATA airports"
        }
        require(departure.isBefore(arrival) && Duration.between(departure, arrival) <= Duration.ofHours(24)) {
            "Expected ordered exact departure and arrival within 24 hours"
        }
    }

    val candidateId: UUID = UUID.nameUUIDFromBytes(
        "LIVE_PREVIEW:ONE_FLIGHT:$ownerId:$number:$origin:$destination:${departure.toInstant()}:${arrival.toInstant()}".toByteArray()
    )

    fun command() = ManualFlightCommand(
        candidateId, number, origin, destination,
        ManualFlightMoment(departure.toLocalDateTime().toString(), departure.offset.id),
        ManualFlightMoment(arrival.toLocalDateTime().toString(), arrival.offset.id),
        // The published schedule is not evidence that the departure/arrival actually happened.
        FlightStatus.PLANNED
    )

    fun matches(activity: FlightActivity): Boolean = activity.userId == ownerId && activity.candidate.let {
        it.providerCode == ManualFlightService.PROVIDER_CODE && it.candidateId == candidateId.toString() &&
            it.flightNumber == number && it.originIata == origin && it.destinationIata == destination &&
            it.scheduledDeparture.instant == departure.toInstant() && it.scheduledArrival.instant == arrival.toInstant()
    }
}

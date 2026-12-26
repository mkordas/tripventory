package io.tripventory.intelligence.application

import io.tripventory.aviation.domain.FlightTime
import io.tripventory.shared.domain.NameMatchVerdict
import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.domain.VisitDatePrecision
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Selected by the application at opt-in, independently of any extracted content. */
enum class ProposalSource { BOOKING, TRAVEL_NOTE, COUNTRY_HISTORY }

enum class ProposalType { FLIGHT_PROPOSAL, TRIP_PROPOSAL, VISIT_PROPOSAL }

/** Only a separate, explicit user answer can supply this value. */
enum class PassengerNameConfirmation { MATCHES, DOES_NOT_MATCH }

sealed interface ProposalDetails

data class FlightProposal(
    val originAirportId: UUID?,
    val destinationAirportId: UUID?,
    val departureDate: LocalDate,
    val arrivalDate: LocalDate,
    val departure: FlightTime? = null,
    val arrival: FlightTime? = null,
    val flightNumber: String? = null,
    /** The text gave a day and month but no year: the dates carry the next such day as a placeholder and the user must pick the year. */
    val yearUnknown: Boolean = false,
    /** Only the month was stated: the dates carry its first day as a placeholder and the user must pick the day. */
    val dayUnknown: Boolean = false,
    /** No date was stated at all (the dates carry today as a placeholder): the user must enter the date. */
    val dateUnknown: Boolean = false,
    /** With [dateUnknown]: the year the text did state (the dates carry its 1 January as a placeholder). */
    val knownYear: Int? = null,
    /** Local clock times (HH:mm) the text stated for a flight whose date is still missing; they prefill the form. */
    val departureClock: String? = null,
    val arrivalClock: String? = null,
    // A country-only endpoint has no airport until the user chooses one.
    val originCountryId: UUID? = null,
    val destinationCountryId: UUID? = null
) : ProposalDetails {
    init {
        require(originAirportId == null || originCountryId == null)
        require(destinationAirportId == null || destinationCountryId == null)
        require(placeIds().isNotEmpty()) { "A flight needs at least one known endpoint" }
    }

    fun placeIds() = listOfNotNull(originAirportId ?: originCountryId, destinationAirportId ?: destinationCountryId)
}

data class TripProposal(
    val cityIds: List<UUID>,
    val travelMode: TravelMode,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val timeZone: ZoneId? = null
) : ProposalDetails

data class VisitProposal(
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null
) : ProposalDetails

data class StagedProposal(
    val id: UUID,
    val source: ProposalSource,
    val confidence: Double?,
    val details: ProposalDetails,
    val createdAt: Instant,
    /** TV-354: in-memory name comparison result only; traveller names are never stored. */
    val passengerNameVerdict: NameMatchVerdict? = null
) {
    private val passengerFlow: Boolean
        get() = source == ProposalSource.BOOKING || details is FlightProposal

    val bookingPassengerNameVerdict: NameMatchVerdict?
        get() = passengerNameVerdict.takeIf { source == ProposalSource.BOOKING && details is FlightProposal }

    /** True when the user must answer before this proposal can be confirmed. */
    val needsPassengerNameConfirmation: Boolean
        get() = passengerFlow && bookingPassengerNameVerdict != NameMatchVerdict.MATCH
}

data class ProposalReview(
    val proposal: StagedProposal,
    val overlappingActivityIds: List<UUID>
)

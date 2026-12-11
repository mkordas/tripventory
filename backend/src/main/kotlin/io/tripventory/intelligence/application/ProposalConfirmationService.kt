package io.tripventory.intelligence.application

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** Optional user edits applied on confirmation; the underlying creators validate them again. */
data class ProposalEdit(
    val departureDate: LocalDate? = null,
    val arrivalDate: LocalDate? = null,
    val flightNumber: String? = null,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null
)

/** Turns one staged proposal into a real activity, only on the user's explicit confirmation (TV-264). */
@Service
class ProposalConfirmationService(
    private val proposals: ProposalVerificationService,
    private val flights: ManualFlightService,
    private val visits: VisitEpisodeService,
    private val catalogue: JdbcStagedProposalRepository
) {
    private val clock: Clock = Clock.systemUTC()

    @Transactional
    fun confirm(userId: UUID, id: UUID, passenger: PassengerNameConfirmation?, edit: ProposalEdit?): UUID {
        val proposal = proposals.takeForConfirmation(userId, id, passenger)
        return when (val details = proposal.details) {
            is FlightProposal -> confirmFlight(userId, id, details, edit)
            is VisitProposal -> confirmVisit(userId, details, edit)
            is TripProposal -> throw IllegalArgumentException("Trip proposals are not supported yet")
        }
    }

    private fun confirmFlight(userId: UUID, id: UUID, flight: FlightProposal, edit: ProposalEdit?): UUID {
        val originCode = catalogue.airportCode(flight.originAirportId) ?: throw IllegalArgumentException("Origin airport has no code")
        val destinationCode = catalogue.airportCode(flight.destinationAirportId) ?: throw IllegalArgumentException("Destination airport has no code")
        val departureDate = edit?.departureDate ?: flight.departureDate
        val arrivalDate = edit?.arrivalDate ?: flight.arrivalDate
        // Edited dates drop the proposed clock times: a time is never carried over to a date it was not read for.
        val dateOnly = flight.departure == null || flight.arrival == null || edit?.departureDate != null || edit?.arrivalDate != null
        val completed = if (dateOnly) !arrivalDate.isAfter(LocalDate.ofInstant(clock.instant(), java.time.ZoneOffset.UTC))
        else !flight.arrival!!.instant.isAfter(clock.instant())
        val command = ManualFlightCommand(
            clientMutationId = id,
            flightNumber = (edit?.flightNumber ?: flight.flightNumber)?.takeIf { it.isNotBlank() },
            originIata = originCode,
            destinationIata = destinationCode,
            departure = ManualFlightMoment(if (dateOnly) departureDate.toString() else flight.departure!!.localDateTime.toString(), flight.departure?.offset?.id.takeIf { !dateOnly }),
            arrival = ManualFlightMoment(if (dateOnly) arrivalDate.toString() else flight.arrival!!.localDateTime.toString(), flight.arrival?.offset?.id.takeIf { !dateOnly }),
            status = if (completed) FlightStatus.COMPLETED else FlightStatus.PLANNED,
            timePrecision = if (dateOnly) FlightTimePrecision.DATE_ONLY else FlightTimePrecision.EXACT_INSTANT
        )
        require(!dateOnly || completed) { "A flight with only dates must already have happened" }
        return flights.create(userId, command).id
    }

    private fun confirmVisit(userId: UUID, visit: VisitProposal, edit: ProposalEdit?): UUID {
        val edited = edit?.startsOn != null
        val precision = if (edited) VisitDatePrecision.EXACT_DAY else visit.precision
        val start = edit?.startsOn ?: visit.startsOn
        val end = if (edited) start else visit.endsOn
        return visits.create(userId, CreateVisitCommand(visit.geoEntityId, precision, start, end)).id
    }
}

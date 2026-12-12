package io.tripventory.intelligence.application

import io.tripventory.aviation.application.FlightSearchService
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.common.NotFoundException
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.util.UUID

/**
 * TV-298: lists the real flights for a staged flight proposal's route and date so the user can pick one. A pure read:
 * nothing is saved or changed on the proposal, and nothing is invented when the schedule source has no flights.
 */
@Service
class ProposalFlightLookupService(
    private val proposals: JdbcStagedProposalRepository,
    private val flights: FlightSearchService
) {
    fun isAvailable(): Boolean = flights.isAvailable()

    /**
     * Flights between [originAirportId] and [destinationAirportId] (default: the proposed airports) on [date] (default:
     * the proposal's date). With [wholeCity] every airport of the two cities is tried, the chosen pair first.
     */
    fun lookup(userId: UUID, proposalId: UUID, originAirportId: UUID?, destinationAirportId: UUID?, date: LocalDate?, wholeCity: Boolean): List<FlightCandidate> {
        val flight = proposals.list(userId).firstOrNull { it.id == proposalId }?.details as? FlightProposal
            ?: throw NotFoundException("Flight proposal was not found")
        val day = date ?: flight.departureDate.takeUnless { flight.yearUnknown || flight.dayUnknown || flight.dateUnknown }
            ?: throw IllegalArgumentException("Pick the date of the flight first")
        val origin = originAirportId ?: flight.originAirportId
        val destination = destinationAirportId ?: flight.destinationAirportId
        // Only the airports the suggestion itself offers (its own and its cities' siblings) may be searched.
        require(proposals.airportOptionsOfSameCity(flight.originAirportId).any { it.id == origin } &&
            proposals.airportOptionsOfSameCity(flight.destinationAirportId).any { it.id == destination }) { "Choose one of the offered airports" }
        val origins = if (wholeCity) proposals.airportOptionsOfSameCity(origin) else proposals.airportOptionsOfSameCity(origin).filter { it.id == origin }
        val destinations = if (wholeCity) proposals.airportOptionsOfSameCity(destination) else proposals.airportOptionsOfSameCity(destination).filter { it.id == destination }
        val pairs = origins.flatMap { o -> destinations.map { d -> o.code to d.code } }.filter { (o, d) -> o != d }.take(MAX_PAIRS)
        if (pairs.isEmpty()) throw IllegalArgumentException("Choose one of the offered airports")

        return flights.searchBatch(pairs.map { (o, d) -> FlightSearchCriteria(o, d, day) })
    }

    private companion object {
        const val MAX_PAIRS = 6
    }
}

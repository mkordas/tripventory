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
        fun options(airport: UUID?, country: UUID?, selected: UUID?): List<JdbcStagedProposalRepository.AirportOption> {
            val id = requireNotNull(selected ?: airport) { "Choose an airport" }
            if (airport == null && country == null) {
                require(proposals.canonicalEntityTypes(setOf(id))[id] == "AIRPORT") { "Choose an airport" }
                return listOf(requireNotNull(proposals.airportOptionsOfSameCity(id).find { it.id == id }))
            }
            val offered = proposals.airportOptions(airport, country).associateBy { it.id }
            val chosen = requireNotNull(offered[id]) { "Choose one of the offered airports" }
            if (!wholeCity) return listOf(chosen)
            return proposals.airportOptionsOfSameCity(id).filter { it.id in offered }
        }
        val origins = options(flight.originAirportId, flight.originCountryId, originAirportId)
        val destinations = options(flight.destinationAirportId, flight.destinationCountryId, destinationAirportId)
        val pairs = origins.flatMap { o -> destinations.map { d -> o.code to d.code } }.filter { (o, d) -> o != d }.take(MAX_PAIRS)
        if (pairs.isEmpty()) throw IllegalArgumentException("Choose one of the offered airports")

        return flights.searchBatch(pairs.map { (o, d) -> FlightSearchCriteria(o, d, day) })
    }

    private companion object {
        const val MAX_PAIRS = 6
    }
}

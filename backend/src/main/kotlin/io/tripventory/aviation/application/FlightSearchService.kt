package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalogService
import org.springframework.stereotype.Service

@Service
class FlightSearchService(
    private val airports: AirportCatalogService,
    private val providers: List<FlightSearchProvider>
) {
    /** True when a flight schedule source is configured (TV-298 hides route lookups otherwise). */
    fun isAvailable(): Boolean = providers.isNotEmpty()

    fun search(criteria: FlightSearchCriteria): List<FlightCandidate> {
        airports.requireByIataCode(criteria.originIata)
        airports.requireByIataCode(criteria.destinationIata)
        if (providers.isEmpty()) throw ServiceUnavailableException("No licensed flight schedule provider is configured")

        return providers.asSequence()
            .flatMap { it.search(criteria).asSequence() }
            .filter { it.originIata == criteria.originIata && it.destinationIata == criteria.destinationIata }
            .filter { it.localDepartureDate() == criteria.departureDate }
            .distinctBy { "${it.providerCode}:${it.candidateId}" }
            .sortedBy { it.scheduledDeparture.instant }
            .toList()
    }

    fun searchBatch(criteria: List<FlightSearchCriteria>): List<FlightCandidate> {
        criteria.forEach {
            airports.requireByIataCode(it.originIata)
            airports.requireByIataCode(it.destinationIata)
        }
        if (providers.isEmpty()) throw ServiceUnavailableException("No licensed flight schedule provider is configured")
        val allowed = criteria.map { Triple(it.originIata, it.destinationIata, it.departureDate) }.toSet()
        return providers.flatMap { it.searchBatch(criteria) }
            .filter { Triple(it.originIata, it.destinationIata, it.localDepartureDate()) in allowed }
            .distinctBy { "${it.providerCode}:${it.candidateId}" }
            .sortedBy { it.scheduledDeparture.instant }
    }

    /** Looks a flight up by its number on a date, from the configured real schedule source. Never invents a flight. */
    fun searchByNumber(flightNumber: String, date: java.time.LocalDate): List<FlightCandidate> {
        val normalized = normalizeFlightNumber(flightNumber)
        require(FLIGHT_NUMBER.matches(normalized)) { "Flight number must be an airline code followed by digits, for example LH1363" }
        if (providers.isEmpty()) throw ServiceUnavailableException("No licensed flight schedule provider is configured")
        return providers.asSequence()
            .flatMap { it.searchByNumber(normalized, date).asSequence() }
            .filter { it.localDepartureDate() == date }
            .distinctBy { "${it.providerCode}:${it.candidateId}" }
            .sortedBy { it.scheduledDeparture.instant }
            .toList()
    }

    fun resolve(providerCode: String, candidateId: String): FlightCandidate =
        providers.firstOrNull { it.providerCode.equals(providerCode, ignoreCase = true) }
            ?.resolve(candidateId)
            ?: throw NotFoundException("Flight search candidate was not found or has expired. Search again.")

    companion object {
        val FLIGHT_NUMBER = Regex("[A-Z0-9]{2}[0-9]{1,4}[A-Z]?")
        fun normalizeFlightNumber(raw: String): String = raw.filterNot(Char::isWhitespace).uppercase()
    }
}

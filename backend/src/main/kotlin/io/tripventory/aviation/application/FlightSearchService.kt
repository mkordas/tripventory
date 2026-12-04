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

    fun resolve(providerCode: String, candidateId: String): FlightCandidate =
        providers.firstOrNull { it.providerCode.equals(providerCode, ignoreCase = true) }
            ?.resolve(candidateId)
            ?: throw NotFoundException("Flight search candidate was not found or has expired. Search again.")
}

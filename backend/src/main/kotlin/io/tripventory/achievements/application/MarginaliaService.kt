package io.tripventory.achievements.application

import io.tripventory.shared.api.MarginFactDto
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.api.MarginaliaCoverageDto
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginaliaCatalogueValues
import io.tripventory.shared.marginalia.MarginaliaEngine
import kotlinx.datetime.LocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneOffset
import java.util.UUID

interface MarginaliaCatalogue {
    fun load(airportIds: Set<String>, aircraftCodes: Set<String>, language: String, today: LocalDate): MarginaliaCatalogueValues
}

@Service
class MarginaliaService(private val journeys: JourneyFactsLoader, private val catalogue: MarginaliaCatalogue) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun summary(userId: UUID, range: WrappedRange?, language: String): MarginaliaSummaryDto {
        val today = LocalDate.parse(java.time.LocalDate.now(ZoneOffset.UTC).toString())
        val period = journeys.loadPeriod(userId, range)
        val flights = period.facts.flights
        val segments = flights.mapTo(hashSetOf()) { it.segmentId }
        val airports = flights.flatMapTo(hashSetOf()) { listOf(it.departure.airport.airportId, it.arrival.airport.airportId) }
        val aircraft = flights.mapNotNullTo(hashSetOf()) { it.aircraft?.icao }
        val values = catalogue.load(airports, aircraft, language, today)
        val coverage = MarginaliaCoverageDto(
            period.eligibleFlights, flights.size,
            flights.count { it.departure.utcMs != null && it.arrival.utcMs != null },
            airports.size, airports.count { it in values.airportCountryIds },
            airports.count { it in values.airportIslandIds },
            airports.count { it in values.airportCityIds && it in values.airportContinentIds },
        )
        // Missing canonical endpoints make aggregate claims unreliable, even if other flights resolved.
        if (flights.size != period.eligibleFlights) {
            return MarginaliaSummaryDto(MarginaliaAvailability.UNAVAILABLE, today.toString(), coverage, emptyList())
        }

        val transitCountries = flights.filter { it.landing == LandingClass.TRANSIT }
            .mapNotNullTo(hashSetOf()) { values.airportCountryIds[it.arrival.airport.airportId] }
        val reviewed = MarginaliaEngine.SPEC.toMap()
        val seen = hashSetOf<String>()
        val facts = MarginaliaEngine.facts(period.facts, values).map { fact ->
            check(reviewed[fact.id] == fact.group && seen.add(fact.id))
            check(fact.evidence.size in 1..3 && fact.evidence.all { link ->
                when (link.kind) {
                    EvidenceKind.FLIGHT -> link.id in segments
                    EvidenceKind.AIRPORT -> link.id in airports
                    EvidenceKind.COUNTRY -> link.id in transitCountries
                }
            })
            MarginFactDto.from(fact)
        }
        val state = if (facts.isEmpty()) MarginaliaAvailability.EMPTY else MarginaliaAvailability.AVAILABLE
        return MarginaliaSummaryDto(state, today.toString(), coverage, facts)
    }
}

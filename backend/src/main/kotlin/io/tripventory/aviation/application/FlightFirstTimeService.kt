package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.RarityTier
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Read-time `★` marks on the flight list (`TV-215`), derived, never stored (`RV-01`).
 *
 * - A country is marked on a flight whose stay landing is a first recorded visit, using the same New rule as a road trip's `★`.
 * - An airport is marked on the earliest flight that touched it (take-off or landing) when that airport is `RARE` or rarer, or `VAULTED`.
 *   Other sources (visits, manual marks) are not compared here, so an airport first reached by a visit is still marked by its first flight.
 */
@Service
class FlightFirstTimeService(
    private val countries: CountryCatalogService,
    private val airports: AirportSnapshotService,
) {
    data class Marks(val firstTimeCountries: List<String> = emptyList(), val firstTimeAirport: Boolean = false)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun marks(userId: UUID, flights: List<FlightActivity>, acceptLanguage: String?): Map<UUID, Marks> {
        if (flights.isEmpty()) return emptyMap()
        val countryByFlight = countries.firstTimeCountriesByFlight(userId, acceptLanguage)
        // Built only when a flown airport needs a rarity check, so a user with no completed flights never reads the snapshot.
        val airportByIata by lazy { airports.snapshot().airports.mapNotNull { airport -> airport.iataCode?.let { it to airport } }.toMap() }
        val rareAirportFlights = firstRareAirportFlights(flights) { iata ->
            airportByIata[iata]?.let(::isRareOrVaulted) == true
        }
        return (countryByFlight.keys + rareAirportFlights).associateWith { id ->
            Marks(countryByFlight[id].orEmpty().map { it.name }, id in rareAirportFlights)
        }
    }

    /** Country-only marks for dated/coarse history; no airport times or rare-airport facts are fabricated. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun dateOnlyCountryMarks(userId: UUID, flightIds: Set<UUID>, acceptLanguage: String?): Map<UUID, List<String>> =
        if (flightIds.isEmpty()) emptyMap()
        else countries.firstTimeCountriesByFlight(userId, acceptLanguage)
            .filterKeys { it in flightIds }.mapValues { (_, marks) -> marks.map { it.name } }

    companion object {
        /** AirportRarity v2 (the same assessment the airport catalogue shows): `RARE` or rarer, or a VAULTED airport. */
        fun isRareOrVaulted(airport: Airport): Boolean {
            val assessment = AirportSnapshotService.assess(airport)
            return assessment.isVaulted || assessment.tier?.let { it.ordinal >= RarityTier.RARE.ordinal } == true
        }

        /**
         * The flight ids that were the earliest flight to touch a rare airport. Only COMPLETED and DIVERTED flights count; a
         * take-off or a landing both touch an airport, and ties on the instant are broken by flight id.
         */
        internal fun firstRareAirportFlights(flights: List<FlightActivity>, isRareOrVaulted: (String) -> Boolean): Set<UUID> {
            val touches = flights.filter { it.status == FlightStatus.COMPLETED || it.status == FlightStatus.DIVERTED }.flatMap { flight ->
                val destination = if (flight.status == FlightStatus.DIVERTED) {
                    flight.actualDestinationIata ?: flight.candidate.destinationIata
                } else flight.candidate.destinationIata
                listOf(
                    AirportTouch(flight.candidate.originIata, (flight.actualDeparture ?: flight.candidate.scheduledDeparture).instant, flight.id),
                    AirportTouch(destination, (flight.actualArrival ?: flight.candidate.scheduledArrival).instant, flight.id),
                )
            }
            return touches.groupBy { it.iata }.values.mapNotNullTo(mutableSetOf()) { list ->
                val first = list.minWith(compareBy<AirportTouch>({ it.at }, { it.flightId }))
                first.flightId.takeIf { isRareOrVaulted(first.iata) }
            }
        }

        private data class AirportTouch(val iata: String, val at: Instant, val flightId: UUID)
    }
}

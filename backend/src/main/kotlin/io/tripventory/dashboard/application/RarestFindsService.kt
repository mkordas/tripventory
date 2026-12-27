package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.api.RarestFindsDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarestFindRanking
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Read only the caller's canonical IDs and bounded catalogue rows, never replay IATA codes or scan global places. */
interface RarestSightRepository {
    fun collectedCandidates(ids: Set<UUID>, language: LanguagePreferences): List<RarestFindDto>
}

@Service
class RarestFindsService(
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService,
    private val airports: AirportCatalog,
    private val sights: RarestSightRepository
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun read(userId: UUID, acceptLanguage: String?): RarestFindsDto {
        // Use the same selected, collected country read as the all-time Overview. The full
        // country catalogue also includes internal territorial entities that are not collectible.
        val (options, flightOverview) = countries.overviewFlights(userId, includeMeasuredStays = false)
        val nonFlightCountryIds = footprint.nonFlightCountryDates(userId, flightOverview.footprintAirportIds)
            .keys.mapTo(hashSetOf(), UUID::fromString)
        val selected = countries.overviewCountries(
            userId, acceptLanguage, options, flightOverview.landings, nonFlightCountryIds, includeStoredVisits = true
        )
        val countryFinds = selected.countries.mapNotNull { item ->
            val tier = CountryRarity.of(item.annualVisitors)?.tier ?: return@mapNotNull null
            RarestFindDto(
                item.geoEntityId.toString(), RarestFindKind.COUNTRY, item.name, tier,
                annualVolume = item.annualVisitors, flagMapKey = item.mapKey,
                flagEmoji = item.flagEmoji, flagAssetKey = item.flagAssetKey
            )
        }
        val ids = footprint.visitedEntityIds(userId)
        val airportFinds = airports.findForRarity(ids, acceptLanguage ?: "en").mapNotNull { airport ->
            val rarity = AirportSnapshotService.assess(airport)
            val tier = rarity.tier ?: return@mapNotNull null
            RarestFindDto(
                airport.geoEntityId.toString(), RarestFindKind.AIRPORT, airport.name, tier,
                vaulted = rarity.isVaulted, annualVolume = airport.annualPassengers,
                volumeYear = airport.passengersYear, airportCode = airport.iataCode ?: airport.icaoCode,
                airportExplanation = rarity.explanationCode.name,
                airportCountryName = airport.countryName
            )
        }
        val sightFinds = sights.collectedCandidates(ids, LanguagePreferences.fromAcceptLanguage(acceptLanguage))
        return RarestFindsDto(RarestFindRanking.top(countryFinds + airportFinds + sightFinds))
    }
}

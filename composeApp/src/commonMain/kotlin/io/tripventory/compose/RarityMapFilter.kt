package io.tripventory.compose

import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.flight.FlightRouteMap

/**
 * Narrows the map to the rarity tiers switched on in the flag legend. With no tier on nothing changes. Countries of other tiers
 * are drawn as not visited (a view only; no visit is changed), so the chosen ones stand out.
 */
internal fun withRarityFilter(countries: List<CountryItemDto>, tiers: Set<CountryRarity>): List<CountryItemDto> =
    if (tiers.isEmpty()) countries
    else countries.map { if (it.visited && CountryRarity.of(it.annualVisitors) !in tiers) it.copy(visited = false) else it }

/** Airports the user landed at in the visited countries of the chosen [tiers]; empty when no tier is chosen. */
internal fun airportsOfTiers(countries: List<OverviewStatsCountryDto>, tiers: Set<CountryRarity>): Set<String> =
    if (tiers.isEmpty()) emptySet()
    else countries.filter { CountryRarity.of(it.annualVisitors) in tiers }.flatMapTo(hashSetOf()) { it.airportIatas.map(String::uppercase) }

/** Keeps the flights that start or end at one of [iatas]; with no tier chosen ([tiers] empty) every flight stays. */
internal fun withRarityFilter(routes: FlightRouteMap?, tiers: Set<CountryRarity>, iatas: Set<String>): FlightRouteMap? {
    if (routes == null || tiers.isEmpty()) return routes
    val kept = routes.routes.filter { it.originIata.uppercase() in iatas || it.destinationIata.uppercase() in iatas }
    val endpoints = kept.flatMap { listOf(it.originIata, it.destinationIata) }.toSet()
    return routes.copy(routes = kept, airports = routes.airports.filterKeys { it in endpoints }, airportLabels = routes.airportLabels.filterKeys { it in endpoints })
}

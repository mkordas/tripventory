package io.tripventory.compose.wrapped

import io.tripventory.compose.achievements.AchievementsLogic
import io.tripventory.compose.achievements.VaultDomain
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedAirport
import io.tripventory.shared.domain.wrapped.WrappedCollectible
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer

internal fun VaultDomain.toWrapped(): WrappedDomain = when (this) {
    VaultDomain.COUNTRIES -> WrappedDomain.COUNTRY
    VaultDomain.AIRPORTS -> WrappedDomain.AIRPORT
    VaultDomain.LANDMARKS -> WrappedDomain.LANDMARK
    VaultDomain.CAPITALS -> WrappedDomain.CAPITAL
    VaultDomain.AIRCRAFT -> WrappedDomain.AIRCRAFT
}

/** Achievement progress as Wrapped sets and Collector Card candidates. Unresolved families are unknown, so they are left out. */
internal fun achievementsToWrapped(dto: AchievementsDto): Triple<List<WrappedSetProgress>, List<WrappedCollectible>, Int> {
    val resolved = dto.families.filter { it.resolved }
    val sets = resolved.mapNotNull { f ->
        val best = f.tiers.filter { it.unlocked }.maxByOrNull { it.tier.ordinal }?.tier ?: return@mapNotNull null
        val total = f.total ?: return@mapNotNull null
        WrappedSetProgress(f.familyId, f.titleKey, f.collected ?: 0, total, best)
    }
    val cards = AchievementsLogic.vault(dto.families).values.flatten().map { e ->
        WrappedCollectible(
            id = e.family.familyId, domain = AchievementsLogic.domainOf(e.family.familyId).toWrapped(),
            // A vaulted family is a mark, not a rarity tier: its card shows the Vaulted stamp only.
            tier = if (e.vaulted) null else e.tier, vaulted = e.vaulted, titleKey = e.family.titleKey
        )
    }
    return Triple(sets, cards, dto.totalTp.total)
}

/** Builds the Wrapped input from the achievements response and the flights and airports already cached on the device. */
internal suspend fun loadWrappedInput(dto: AchievementsDto, readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue?): WrappedInput {
    val (sets, familyCards, tp) = achievementsToWrapped(dto)
    val airports = catalogue?.all().orEmpty()
    val byIata = airports.associateBy { it.iataCode }
    val flown = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
    val flights = flown.mapNotNull { a ->
        val destination = a.actualDestinationIata ?: a.flight.destinationIata
        val year = a.flight.scheduledDeparture.localDateTime.take(4).toIntOrNull() ?: return@mapNotNull null
        val from = byIata[a.flight.originIata]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val to = byIata[destination]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        WrappedFlight(
            year = year, originCode = a.flight.originIata, destinationCode = destination,
            flightNumber = a.flight.flightNumber, registration = a.actualAircraftRegistration, aircraftType = a.flight.aircraftTypeCode,
            distanceKm = if (from != null && to != null) FlightDistanceCalculator.greatCircleKm(from, to) else null
        )
    }
    val flownCodes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
    val wrappedAirports = airports.filter { it.iataCode in flownCodes }.map {
        WrappedAirport(it.iataCode, it.name, if (it.isVaulted) null else it.rarityTier?.let(::tierOf), it.isVaulted)
    }
    val airportCards = wrappedAirports.filter { it.vaulted || (it.tier ?: RarityTier.COMMON) >= WrappedDeckBuilder.CARD_FROM }.map {
        WrappedCollectible("airport:${it.code}", WrappedDomain.AIRPORT, it.tier, it.vaulted, name = it.name)
    }
    return WrappedInput(flights = flights, airports = wrappedAirports, totalTp = tp, sets = sets, collectibles = familyCards + airportCards)
}

private fun tierOf(name: String): RarityTier? = RarityTier.entries.firstOrNull { it.name == name }

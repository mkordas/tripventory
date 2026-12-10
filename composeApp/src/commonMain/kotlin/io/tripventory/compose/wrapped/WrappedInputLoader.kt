package io.tripventory.compose.wrapped

import io.tripventory.compose.AircraftTypeApi
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.AircraftRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedAirport
import io.tripventory.shared.domain.wrapped.WrappedCollectible
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedLineKind
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.domain.wrapped.WrappedValue
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer

/** World sets with an unlocked trophy become Collection slides. Unresolved families are unknown, so they are left out. */
internal fun achievementsToSets(dto: AchievementsDto): List<WrappedSetProgress> = dto.families.filter { it.resolved }.mapNotNull { f ->
    val best = f.tiers.filter { it.unlocked }.maxByOrNull { it.tier.ordinal }?.tier ?: return@mapNotNull null
    val total = f.total ?: return@mapNotNull null
    WrappedSetProgress(f.familyId, f.titleKey, f.collected ?: 0, total, best)
}

private fun fact(key: String, count: Int) = WrappedLine(key, WrappedValue.Count(count.toLong()), WrappedLineKind.FIGURE)

/** Builds the Wrapped input from the achievements response and the flights and airports already cached on the device. */
internal suspend fun loadWrappedInput(
    dto: AchievementsDto, readCache: OfflineReadCache, catalogue: AirportOfflineCatalogue?, aircraftTypeApi: AircraftTypeApi? = null
): WrappedInput {
    val airports = catalogue?.all().orEmpty()
    val byIata = airports.associateBy { it.iataCode }
    val tiers = runCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        .mapNotNull { t -> AircraftRarity.of(t.produced, t.classic)?.tier?.let { t.icao to it } }.toMap()
    val flown = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
    val flights = flown.mapNotNull { a ->
        val destination = a.actualDestinationIata ?: a.flight.destinationIata
        val ym = a.flight.scheduledDeparture.localDateTime.take(7).split("-")
        val year = ym.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val month = ym.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return@mapNotNull null
        val from = byIata[a.flight.originIata]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val to = byIata[destination]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        WrappedFlight(
            year = year, month = month, originCode = a.flight.originIata, destinationCode = destination,
            flightNumber = a.flight.flightNumber, registration = a.actualAircraftRegistration,
            airline = a.flight.marketingCarrierCode ?: a.flight.operatingCarrierCode,
            aircraftType = a.flight.aircraftTypeCode, aircraftTier = a.flight.aircraftTypeCode?.let(tiers::get),
            distanceKm = if (from != null && to != null) FlightDistanceCalculator.greatCircleKm(from, to) else null
        )
    }
    val flownCodes = flights.flatMap { listOf(it.originCode, it.destinationCode) }.toSet()
    val wrappedAirports = airports.filter { it.iataCode in flownCodes }.map {
        WrappedAirport(
            code = it.iataCode, name = it.name, city = it.cityName, country = it.countryName, latitude = it.latitude, longitude = it.longitude,
            tier = if (it.isVaulted) null else it.rarityTier?.let { t -> RarityTier.entries.firstOrNull { e -> e.name == t } }, vaulted = it.isVaulted
        )
    }
    val cards = wrappedAirports.filter { it.vaulted || (it.tier ?: RarityTier.COMMON) >= WrappedDeckBuilder.CARD_FROM }.map { a ->
        WrappedCollectible(
            id = "airport:${a.code}", domain = WrappedDomain.AIRPORT, tier = a.tier, vaulted = a.vaulted, name = a.name, detail = a.place,
            facts = listOf(
                WrappedLine("wrapped.line.code", WrappedValue.Text(a.code), WrappedLineKind.NAME),
                fact("wrapped.line.visits", flights.count { it.originCode == a.code || it.destinationCode == a.code }),
                fact("wrapped.line.departures", flights.count { it.originCode == a.code }),
                fact("wrapped.line.arrivals", flights.count { it.destinationCode == a.code })
            ).filter { it.kind == WrappedLineKind.NAME || (it.value as WrappedValue.Count).value > 0 }
        )
    }
    return WrappedInput(flights = flights, airports = wrappedAirports, sets = achievementsToSets(dto), collectibles = cards)
}

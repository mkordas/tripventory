package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.RarityTier

/**
 * How seldom travellers pass through an airport, from its annual passenger figure alone. It uses the same six tiers and names as
 * [io.tripventory.shared.domain.CountryRarity] (Mythic is the rarest) so countries and airports read as one system, with cut-offs on
 * the same 10 k / 50 k / 250 k scale. [minPassengers] is the inclusive lower bound; the tiers are listed from the rarest to the most common.
 *
 * A pure, derived label: never stored, so it follows the data (domain rule 18) and works offline from the on-device airport copy.
 * Informational only: no points and no effect on what counts as visited; achievements need owner-approved rules (TV-085, TV-057).
 */
enum class AirportRarity(val minPassengers: Long) {
    MYTHIC(0),
    LEGENDARY(10_000),
    EPIC(50_000),
    RARE(250_000),
    UNCOMMON(1_000_000),
    COMMON(5_000_000);

    /** The shared six-tier scale this airport tier sits on; the names match one to one. */
    val tier: RarityTier
        get() = when (this) {
            MYTHIC -> RarityTier.MYTHIC
            LEGENDARY -> RarityTier.LEGENDARY
            EPIC -> RarityTier.EPIC
            RARE -> RarityTier.RARE
            UNCOMMON -> RarityTier.UNCOMMON
            COMMON -> RarityTier.COMMON
        }

    companion object {
        /** A closed airport is historic, not rare: its traffic figure is stale, so it gets no tier. No figure also means no tier, never a guess. */
        fun of(airport: AirportSnapshotEntryDto): AirportRarity? =
            if (airport.lifecycleStatus != "ACTIVE") null else of(airport.annualPassengers)

        fun of(passengers: Long?): AirportRarity? {
            if (passengers == null || passengers <= 0L) return null
            return entries.last { passengers >= it.minPassengers }
        }
    }
}

/** The rarest airports the user has been to, rarest first (highest v2 tier, then fewest passengers); ties by IATA code so the list is stable. */
object RarestVisitedAirports {
    const val DEFAULT_LIMIT = 10

    fun top(airports: List<AirportSnapshotEntryDto>, visitedAirportIds: Set<String>, limit: Int = DEFAULT_LIMIT): List<AirportSnapshotEntryDto> =
        airports.asSequence()
            .filter { it.geoEntityId in visitedAirportIds }
            .mapNotNull { a -> a.displayRarity().tier?.let { a to it } }
            .sortedWith(compareBy<Pair<AirportSnapshotEntryDto, io.tripventory.shared.domain.RarityTier>>({ -it.second.ordinal }, { it.first.annualPassengers ?: Long.MAX_VALUE }, { it.first.iataCode }))
            .map { it.first }
            .take(limit.coerceAtLeast(1))
            .toList()
}

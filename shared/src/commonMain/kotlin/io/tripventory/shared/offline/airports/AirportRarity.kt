package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto

/**
 * How seldom travellers pass through an airport, from its annual passenger figure alone. A pure, derived label: never stored,
 * so it follows the data (domain rule 18) and works offline from the on-device airport copy. It is informational and carries
 * no points; turning it into achievements needs owner-approved rules (TV-085, TV-057).
 *
 * Ordered from the most to the least travelled, so [ordinal] grows with rarity.
 */
enum class AirportRarity { COMMON, UNCOMMON, RARE, ELITE, MYTHIC }

object AirportRarityTiers {
    /** Lower passenger bounds (inclusive) of COMMON, UNCOMMON, RARE and ELITE; anything below the last is MYTHIC. One place to tune. */
    internal val LOWER_BOUNDS: List<Long> = listOf(5_000_000L, 1_000_000L, 200_000L, 20_000L)

    init {
        // `of` maps a bound's index to the enum entry at the same position, so both must stay in step and in descending order.
        require(LOWER_BOUNDS.size == AirportRarity.entries.size - 1 && LOWER_BOUNDS.zipWithNext().all { (a, b) -> a > b }) { "AirportRarity bounds out of step with tiers" }
    }

    /** A closed airport is historic, not rare: its traffic figure is stale, so it gets no tier. No figure also means no tier, never a guess. */
    fun of(airport: AirportSnapshotEntryDto): AirportRarity? {
        if (airport.lifecycleStatus != "ACTIVE") return null
        return of(airport.annualPassengers)
    }

    fun of(passengers: Long?): AirportRarity? {
        if (passengers == null || passengers <= 0L) return null
        val index = LOWER_BOUNDS.indexOfFirst { passengers >= it }
        return if (index >= 0) AirportRarity.entries[index] else AirportRarity.MYTHIC
    }
}

/** The rarest airports the user has been to, rarest first (fewest passengers); ties by IATA code so the list is stable. */
object RarestVisitedAirports {
    const val DEFAULT_LIMIT = 10

    fun top(airports: List<AirportSnapshotEntryDto>, visitedAirportIds: Set<String>, limit: Int = DEFAULT_LIMIT): List<AirportSnapshotEntryDto> =
        airports.asSequence()
            .filter { it.geoEntityId in visitedAirportIds && AirportRarityTiers.of(it) != null }
            .sortedWith(compareBy<AirportSnapshotEntryDto> { it.annualPassengers }.thenBy { it.iataCode })
            .take(limit.coerceAtLeast(1))
            .toList()
}

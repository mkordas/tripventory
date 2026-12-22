package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.RarityTier

/** Orthogonal personal counters of one airport (FP-02); the collector state is derived from them, never stored. */
data class AirportCounters(val flownTakeoffs: Int = 0, val qualifyingStayLandings: Int = 0, val transitLandings: Int = 0, val groundVisits: Int = 0) {
    /** Strongest evidence wins: standing on the ground, then a real stay or take-off, then only passing through. Null when never visited. */
    val state: AirportCollectorState?
        get() = when {
            groundVisits > 0 -> AirportCollectorState.GROUND_VISITED
            qualifyingStayLandings > 0 || flownTakeoffs > 0 -> AirportCollectorState.FLOWN_GATEWAY
            transitLandings > 0 -> AirportCollectorState.FLOWN_TRANSIT
            else -> null
        }
}

enum class AirportCollectorState { FLOWN_GATEWAY, FLOWN_TRANSIT, GROUND_VISITED }

/**
 * Per-airport counters from completed/diverted flights and airport visit episodes (never city/country visits).
 * A landing is a transit when the next completed flight leaves the same airport less than [transitThresholdMinutes] later; a landing
 * with no known onward time counts as a stay (unknown never demotes). `DATE_ONLY` same-day onward handling (RV-02) is not applied yet.
 */
object AirportCollection {
    const val DEFAULT_TRANSIT_THRESHOLD_MINUTES = 360

    fun counters(
        airports: List<AirportSnapshotEntryDto>,
        flights: List<FlightEndpoints>,
        visitedEntityIds: Collection<String>,
        transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES
    ): Map<String, AirportCounters> {
        val byIata = airports.groupBy({ it.iataCode.uppercase() }, { it.geoEntityId })
        fun idsOf(code: String) = byIata[code.trim().uppercase()].orEmpty()
        val flown = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
        val result = HashMap<String, AirportCounters>()
        fun bump(id: String, change: (AirportCounters) -> AirportCounters) { result[id] = change(result[id] ?: AirportCounters()) }
        val departures = flown.mapNotNull { f -> f.departureUtcMillis?.let { idsOf(f.originIata) to it } }
        flown.forEach { f ->
            idsOf(f.originIata).forEach { id -> bump(id) { it.copy(flownTakeoffs = it.flownTakeoffs + 1) } }
            val arrival = f.arrivalUtcMillis
            idsOf(f.actualDestinationIata ?: f.destinationIata).forEach { id ->
                val nextDeparture = if (arrival == null) null else departures.filter { (ids, at) -> id in ids && at >= arrival }.minOfOrNull { it.second }
                val transit = nextDeparture != null && nextDeparture - arrival!! < transitThresholdMinutes * 60_000L
                bump(id) { if (transit) it.copy(transitLandings = it.transitLandings + 1) else it.copy(qualifyingStayLandings = it.qualifyingStayLandings + 1) }
            }
        }
        if (visitedEntityIds.isNotEmpty()) {
            val airportIds = airports.mapTo(HashSet()) { it.geoEntityId }
            visitedEntityIds.forEach { id -> if (id in airportIds) bump(id) { it.copy(groundVisits = it.groundVisits + 1) } }
        }
        return result
    }
}

/** What the UI shows for an airport: the v2 tier when the snapshot carries it (TVAP3), else the passenger-only v1 tier. */
data class AirportDisplayRarity(val tier: RarityTier?, val isVaulted: Boolean, val traits: List<AviationTrait>, val explanation: AirportRarityExplanation?)

fun AirportSnapshotEntryDto.displayRarity(): AirportDisplayRarity {
    val traits = aviationTraits.mapNotNull { name -> AviationTrait.entries.firstOrNull { it.name == name } }
    val explanation = rarityExplanation?.let { name -> AirportRarityExplanation.entries.firstOrNull { it.name == name } }
    // A v2 snapshot answers for itself (even "no tier"); an older one has no explanation and falls back to the v1 passenger tier.
    if (explanation != null) {
        return AirportDisplayRarity(rarityTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }, isVaulted, traits, explanation)
    }
    return AirportDisplayRarity(AirportRarity.of(this)?.tier, false, traits, null)
}

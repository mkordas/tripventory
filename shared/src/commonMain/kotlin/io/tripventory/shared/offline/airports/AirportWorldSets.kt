package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlin.math.abs

/** The curated Airport World Sets (TV-225). Membership is derived from the on-device airport copy, never stored. */
enum class AirportWorldSet {
    MEGA_HUBS,
    EXTREME_APPROACHES_STOL,
    POLAR_RUNWAYS,
    VAULTED_LEGENDS,
    CROWN_JEWELS
}

/** One set with how many of its airports the user has been to; [members] are ordered, [visited] is a subset of them. */
data class AirportSetProgress(
    val set: AirportWorldSet,
    val members: List<AirportSnapshotEntryDto>,
    val visited: List<AirportSnapshotEntryDto>,
    val crownCoverage: CrownJewelCoverage? = null,
    val historyKnown: Boolean = true,
) {
    val total: Int get() = crownCoverage?.editionSize ?: members.size
    val done: Int get() = visited.size
    val crownProgressPartial: Boolean get() = crownCoverage != null && (!historyKnown || crownCoverage.unavailable.isNotEmpty())
}

enum class CrownJewelUnavailable { MISSING, AMBIGUOUS, INACTIVE, INVALID_IDENTITY }

/** Edition membership is fixed; a missing or ambiguous local reference is unknown, not removed.
 * The catalogue identity is resolved only against the verified copy used for the same projection. */
data class CrownJewelCoverage(
    val members: List<AirportSnapshotEntryDto>,
    val unavailable: Map<String, CrownJewelUnavailable>,
) {
    val editionSize: Int get() = members.size + unavailable.size
    fun member(iata: String, geoEntityId: String): AirportSnapshotEntryDto? =
        members.singleOrNull { it.iataCode == iata && it.geoEntityId == geoEntityId }
}

/**
 * Rules, not a hand-kept list, so the sets follow the snapshot:
 *  - Mega-Hubs 30: the 30 open airports with the most annual passengers (unknown figures never rank).
 *  - Extreme Approaches & STOL: open airports with the SPECIAL_APPROACH or SHORT_RUNWAY trait.
 *  - Polar Runways: open airports at or beyond a polar circle (|latitude| >= 66.5).
 *  - Vaulted Legends: permanently closed commercial icons that are VAULTED.
 * A code shared by several entities is resolved by entity id, so a closed airport and a newer one never merge.
 */
object AirportWorldSets {
    const val MEGA_HUB_COUNT = 30
    const val POLAR_LATITUDE = 66.5
    private val extremeTraits = setOf(AviationTrait.SPECIAL_APPROACH.name, AviationTrait.SHORT_RUNWAY.name)
    private val canonicalIata = Regex("[A-Z]{3}")
    private val canonicalAirportId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun members(
        set: AirportWorldSet,
        airports: List<AirportSnapshotEntryDto>,
        crownJewelIatas: Set<String> = emptySet()
    ): List<AirportSnapshotEntryDto> = members(set, airports, crownJewelIatas) { activeAirports(airports) }

    /**
     * The frozen edition records IATA only. Do not silently choose another identity when a code
     * is missing, duplicated (including a historical row), or inactive. A future sole
     * reassignment cannot be identified without a frozen canonical ID supplied by the curation.
     */
    fun resolveCrownJewels(airports: List<AirportSnapshotEntryDto>, editionIatas: Set<String>): CrownJewelCoverage {
        if (editionIatas.isEmpty()) return CrownJewelCoverage(emptyList(), emptyMap())
        // Normalize only for conflict detection. A malformed spelling must not
        // hide a duplicate and must never itself become an admitted identity.
        val byIata = airports.groupBy { it.iataCode.trim().uppercase() }
        val idCounts = airports.groupingBy { it.geoEntityId.trim().lowercase() }.eachCount()
        val resolved = mutableListOf<AirportSnapshotEntryDto>()
        val unavailable = linkedMapOf<String, CrownJewelUnavailable>()
        editionIatas.sorted().forEach { iata ->
            val rows = byIata[iata].orEmpty()
            val row = rows.singleOrNull()
            when {
                rows.isEmpty() -> unavailable[iata] = CrownJewelUnavailable.MISSING
                row == null -> unavailable[iata] = CrownJewelUnavailable.AMBIGUOUS
                row.lifecycleStatus != "ACTIVE" || row.isVaulted -> unavailable[iata] = CrownJewelUnavailable.INACTIVE
                row.iataCode != iata || !canonicalIata.matches(iata) || !canonicalAirportId.matches(row.geoEntityId) ||
                    idCounts[row.geoEntityId] != 1 -> unavailable[iata] = CrownJewelUnavailable.INVALID_IDENTITY
                else -> resolved += row
            }
        }
        return CrownJewelCoverage(resolved, unavailable)
    }

    private fun activeAirports(airports: List<AirportSnapshotEntryDto>): List<AirportSnapshotEntryDto> =
        airports.filter { !it.isVaulted && it.lifecycleStatus == "ACTIVE" }

    private fun vaultedMembers(airports: List<AirportSnapshotEntryDto>): List<AirportSnapshotEntryDto> =
        airports.filter { it.isVaulted }.sortedBy { it.iataCode }

    private fun members(
        set: AirportWorldSet,
        airports: List<AirportSnapshotEntryDto>,
        crownJewelIatas: Set<String>,
        active: () -> List<AirportSnapshotEntryDto>
    ): List<AirportSnapshotEntryDto> =
        when (set) {
            AirportWorldSet.MEGA_HUBS -> active().filter { (it.annualPassengers ?: 0) > 0 }
                .sortedWith(compareByDescending<AirportSnapshotEntryDto> { it.annualPassengers }.thenBy { it.iataCode }).take(MEGA_HUB_COUNT)
            AirportWorldSet.EXTREME_APPROACHES_STOL -> active().filter { a -> a.aviationTraits.any { it in extremeTraits } }.sortedBy { it.iataCode }
            AirportWorldSet.POLAR_RUNWAYS -> active().filter { (it.latitude?.let(::abs) ?: 0.0) >= POLAR_LATITUDE }.sortedBy { it.iataCode }
            AirportWorldSet.VAULTED_LEGENDS -> vaultedMembers(airports)
            AirportWorldSet.CROWN_JEWELS -> resolveCrownJewels(airports, crownJewelIatas).members
        }

    fun progress(
        airports: List<AirportSnapshotEntryDto>,
        visitedIds: Set<String>,
        crownJewelIatas: Set<String> = emptySet(),
        crownHistoryKnown: Boolean = true,
    ): List<AirportSetProgress> {
        val active = activeAirports(airports)
        return AirportWorldSet.entries.map { set ->
            val coverage = if (set == AirportWorldSet.CROWN_JEWELS) resolveCrownJewels(airports, crownJewelIatas) else null
            val all = coverage?.members ?: members(set, airports, crownJewelIatas) { active }
            AirportSetProgress(set, all, all.filter { it.geoEntityId in visitedIds }, coverage,
                historyKnown = coverage == null || crownHistoryKnown)
        }
    }
}

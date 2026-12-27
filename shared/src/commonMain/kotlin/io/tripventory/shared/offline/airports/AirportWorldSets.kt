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
data class AirportSetProgress(val set: AirportWorldSet, val members: List<AirportSnapshotEntryDto>, val visited: List<AirportSnapshotEntryDto>) {
    val total: Int get() = members.size
    val done: Int get() = visited.size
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

    fun members(
        set: AirportWorldSet,
        airports: List<AirportSnapshotEntryDto>,
        crownJewelIatas: Set<String> = emptySet()
    ): List<AirportSnapshotEntryDto> = members(set, airports, crownJewelIatas) { activeAirports(airports) }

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
            AirportWorldSet.CROWN_JEWELS -> airports.filter { it.iataCode in crownJewelIatas }.sortedBy { it.iataCode }
        }

    fun progress(airports: List<AirportSnapshotEntryDto>, visitedIds: Set<String>, crownJewelIatas: Set<String> = emptySet()): List<AirportSetProgress> {
        val active = activeAirports(airports)
        return AirportWorldSet.entries.map { set ->
            val all = members(set, airports, crownJewelIatas) { active }
            AirportSetProgress(set, all, all.filter { it.geoEntityId in visitedIds })
        }
    }
}

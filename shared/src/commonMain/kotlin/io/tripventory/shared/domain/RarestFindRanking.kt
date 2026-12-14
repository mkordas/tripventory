package io.tripventory.shared.domain

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind

/** Presentation ranking only: no trophy/TP changes, no cross-domain traffic comparisons. */
object RarestFindRanking {
    const val LIMIT = 3

    fun top(candidates: Iterable<RarestFindDto>): List<RarestFindDto> {
        val ordered = candidates.filter { it.tier >= RarityTier.EPIC || it.vaulted }
            .sortedWith(
                compareByDescending<RarestFindDto> { it.tier.ordinal }
                    .thenByDescending { it.vaulted }
                    .thenBy { it.kind.ordinal }
                    .thenBy { it.annualVolume ?: Long.MAX_VALUE }
                    .thenBy { it.geoEntityId }
            ).distinctBy { it.geoEntityId }
        val result = mutableListOf<RarestFindDto>()
        for (tier in RarityTier.entries.asReversed()) {
            val sameTier = ordered.filter { it.tier == tier }
            // Historic status breaks equal-tier ties only. Never promote a lower tier.
            result += sameTier.filter { it.vaulted }.take(LIMIT - result.size)
            if (result.size == LIMIT) return result
            val groups = RarestFindKind.entries.map { kind -> sameTier.filter { it.kind == kind && !it.vaulted } }
            // Interleave equally rare domains instead of arbitrarily comparing tourists and passengers.
            for (index in 0 until LIMIT) {
                for (group in groups) {
                    group.getOrNull(index)?.let { result += it }
                    if (result.size == LIMIT) return result
                }
            }
        }
        return result
    }
}

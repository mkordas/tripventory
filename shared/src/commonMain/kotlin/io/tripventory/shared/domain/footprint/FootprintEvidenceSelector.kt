package io.tripventory.shared.domain.footprint

import kotlinx.datetime.LocalDate

/**
 * One deterministic provenance chain explaining why [entityId] is collected in [FootprintResult].
 * [sourceKind] always identifies the originating fact even when the final edge was propagated.
 */
data class SufficientEvidenceChain(
    val entityId: String,
    val sourceKind: EvidenceSourceKind,
    val sourceId: String,
    val path: List<String>,
    val occurredOn: LocalDate? = null,
    val airportRole: AirportEvidenceRole? = null,
) {
    /** Stable identity of the originating source record; airport endpoints include their role. */
    val sourceKey: String
        get() = if (airportRole != null) "${sourceKind.name}:$sourceId:${airportRole.name}"
        else "${sourceKind.name}:$sourceId"
}

/**
 * Deterministic selection of one sufficient reason per collected entity (TV-334).
 * Orders candidate chains by [EvidenceSourceKind] then stable [sourceId] (and [AirportEvidenceRole] / path for ties),
 * deduplicating duplicate chains from the same originating source.
 */
object FootprintEvidenceSelector {
    private val chainOrder = compareBy<SufficientEvidenceChain>(
        { it.sourceKind.ordinal },
        { it.sourceId },
        { it.airportRole?.ordinal ?: -1 },
        { it.path.size },
        { it.path.joinToString("/") },
    )

    fun isCollected(result: FootprintResult, entityId: String): Boolean =
        entityId in result.places ||
            entityId in result.cities ||
            entityId in result.territorialUnits ||
            result.airports[entityId]?.states?.isNotEmpty() == true

    /** All deduplicated originating-source chains for [entityId], ordered deterministically. */
    fun orderedChains(result: FootprintResult, entityId: String): List<SufficientEvidenceChain> {
        val raw = buildList {
            result.places[entityId]?.forEach { add(it.toChain(entityId)) }
            result.cities[entityId]?.forEach { add(it.toChain(entityId)) }
            result.territorialUnits[entityId]?.forEach { add(it.toChain(entityId)) }
            result.airportEvidence[entityId]?.forEach { ev ->
                add(
                    SufficientEvidenceChain(
                        entityId = entityId,
                        sourceKind = ev.sourceKind,
                        sourceId = ev.sourceId,
                        path = listOf(entityId),
                        occurredOn = ev.occurredOn,
                        airportRole = ev.role,
                    )
                )
            }
        }
        if (raw.isEmpty()) return emptyList()
        return raw.sortedWith(chainOrder).distinctBy { it.sourceKey }
    }

    /** Primary sufficient chain plus remaining independent sources in deterministic order. */
    fun select(result: FootprintResult, entityId: String): Pair<SufficientEvidenceChain?, List<SufficientEvidenceChain>> {
        val ordered = orderedChains(result, entityId)
        return ordered.firstOrNull() to ordered.drop(1)
    }

    private fun Because.toChain(entityId: String): SufficientEvidenceChain = SufficientEvidenceChain(
        entityId = entityId,
        sourceKind = sourceKind,
        sourceId = sourceId,
        path = path,
        occurredOn = occurredOn,
    )
}

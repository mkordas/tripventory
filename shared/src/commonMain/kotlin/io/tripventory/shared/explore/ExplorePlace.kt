package io.tripventory.shared.explore

import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.api.PublishedSightScore

/** UNESCO World Heritage property category. */
enum class UnescoKind { CULTURAL, NATURAL, MIXED }

/** Automatic GPS visit qualification mode for a place (`EXPLORE_ARCHITECTURE.md`). */
enum class AutoVisitMode { AUTO, SUGGEST, OFF }

/** Visual and domain collection state of a place in the Living Atlas. */
enum class InkState { GHOST, WANT, INKED, GO_AGAIN }

/**
 * A curated attraction or UNESCO property in the client-side Living Atlas catalogue.
 *
 * Positional fields match the pinned `EXPLORE_ARCHITECTURE.md#catalogue-index` contract.
 * Trailing optional fields carry backend-resolved metadata without duplicating territory
 * tables in clients.
 */
data class ExplorePlace(
    val id: String,
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val categoryCode: String?,
    val unescoKind: UnescoKind?,
    val rarity: RarityTier?,
    /** Lower values are more prominent and drawn first. */
    val prominence: Int,
    val countryIso3: List<String>,
    val setCodes: List<String>,
    val artKey: String?,
    val componentCount: Int,
    val componentPoints: List<GeoPoint>,
    val autoVisit: AutoVisitMode,
    /** Backend-resolved continent codes (e.g. `"EU"`, `"AS"`), never inferred on clients. */
    val continentCodes: List<String> = emptyList(),
    val publishedScore: PublishedSightScore? = null,
    val canRecordVisit: Boolean = true,
    val aliases: List<String> = emptyList(),
    /** Fresh visit facts from the snapshot; null means unknown. */
    val experience: ExperienceSummaryDto? = null,
) {
    /** Valid primary coordinate, or null when missing or out of WGS-84 range. */
    val primaryPoint: GeoPoint?
        get() = if (lat != null && lon != null) {
            GeoPoint(lat, lon).takeIf { it.isValid }
        } else {
            null
        }

    /** True when the place has a valid primary point or at least one valid component point. */
    val isMappable: Boolean
        get() = primaryPoint != null || componentPoints.any { it.isValid }
}

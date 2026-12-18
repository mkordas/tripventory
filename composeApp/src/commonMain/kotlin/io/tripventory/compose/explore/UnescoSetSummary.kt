package io.tripventory.compose.explore

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier

/**
 * Builds the UNESCO World Heritage card (TV-294) from the `/sights/unesco` rows.
 * Pure and read-only: collected state comes from the server, which derives it from the user's own visits and
 * confirmations; nothing here marks or infers a visit.
 */
internal object UnescoSetSummary {
    /** Secondary line: country label plus a transboundary country count and the serial component count when they apply. */
    fun detail(item: SightCatalogItemDto, countries: (Int) -> String, components: (Int) -> String): String? =
        listOfNotNull(
            item.countryName?.takeIf(String::isNotBlank),
            if (item.countryCount > 1) countries(item.countryCount) else null,
            if (item.componentCount > 1) components(item.componentCount) else null
        ).joinToString(" · ").ifBlank { null }

    fun summary(
        items: List<SightCatalogItemDto>,
        title: String,
        subtitle: String,
        countries: (Int) -> String,
        components: (Int) -> String,
        scores: Map<String, io.tripventory.shared.api.SightScore> = emptyMap(),
    ): WorldSetSummary = WorldSetSummary(
        id = "unesco-heritage",
        title = title,
        subtitle = subtitle,
        collected = items.count(SightCatalogItemDto::visited),
        total = items.size,
        category = CollectibleCategory.UNESCO,
        accentTier = RarityTier.LEGENDARY,
        members = items.sortedBy(SightCatalogItemDto::rank).map {
            WorldSetMemberPreview(label = it.name, detail = detail(it, countries, components), visited = it.visited, entityId = it.geoEntityId,
                unescoKind = unescoKind(it.unescoKind), artKey = it.illustrationAssetKey,
                categoryCode = it.categoryCode, worldSetCodes = it.worldSetCodes,
                thumbnailCategoryCode = it.thumbnailCategoryCode, countryName = it.countryName,
                score = scores[it.geoEntityId])
        }
    )
}

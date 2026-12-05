package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.catalog.TopSightsCatalog
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class SightCatalogService(private val repository: SightCatalogRepository) {
    @Transactional(readOnly = true)
    fun topSightsProgress(userId: UUID): TopSightsProgressDto {
        val visitedIds = repository.findVisitedGeoEntityIds(userId, TopSightsCatalog.COLLECTION_CODE)
        return TopSightsProgressDto(
            collectionCode = TopSightsCatalog.COLLECTION_CODE,
            totalCount = TopSightsCatalog.entries.size,
            visitedGeoEntityIds = visitedIds.map(UUID::toString)
        )
    }

    @Transactional(readOnly = true)
    fun top1000(userId: UUID, acceptLanguage: String?): List<SightCatalogItemDto> {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        val visitedIds = repository.findVisitedGeoEntityIds(userId, TopSightsCatalog.COLLECTION_CODE)
            .mapTo(hashSetOf(), UUID::toString)
        return TopSightsCatalog.entries
            .sortedBy { it.rank }
            .map { entry ->
                SightCatalogItemDto(
                    catalogEntryId = entry.catalogEntryId,
                    geoEntityId = entry.geoEntityId,
                    rank = entry.rank,
                    categoryCode = entry.categoryCode,
                    name = TopSightsCatalog.localizedName(entry, language.exactTag),
                    countryName = TopSightsCatalog.localizedCountryLabel(entry, language.exactTag),
                    illustrationAssetKey = entry.illustrationAssetKey,
                    shortDescription = TopSightsCatalog.localizedDescription(entry, language.exactTag),
                    visited = entry.geoEntityId in visitedIds
                )
            }
    }
}

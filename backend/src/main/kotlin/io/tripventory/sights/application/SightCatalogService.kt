package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class SightCatalogService(
    private val loader: CuratedSightCatalogLoader,
    private val repository: SightCatalogRepository
) {
    @Transactional(readOnly = true)
    fun topSightsProgress(userId: UUID): TopSightsProgressDto {
        val catalog = loader.catalog
        val visitedIds = repository.findVisitedGeoEntityIds(userId, catalog.collectionCode)
        return TopSightsProgressDto(
            collectionCode = catalog.collectionCode,
            totalCount = catalog.entries.size,
            visitedGeoEntityIds = visitedIds.map(UUID::toString)
        )
    }

    @Transactional(readOnly = true)
    fun top1000(userId: UUID, acceptLanguage: String?): List<SightCatalogItemDto> {
        val catalog = loader.catalog
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        val visitedIds = repository.findVisitedGeoEntityIds(userId, catalog.collectionCode)
            .mapTo(hashSetOf(), UUID::toString)
        return catalog.entries.map { entry ->
            val entityIdStr = entry.geoEntityId.toString()
            SightCatalogItemDto(
                catalogEntryId = entry.catalogEntryId.toString(),
                geoEntityId = entityIdStr,
                rank = entry.rank,
                categoryCode = entry.categoryCode,
                name = catalog.localizedName(entry, language.exactTag),
                countryName = catalog.localizedCountryLabel(entry, language.exactTag),
                illustrationAssetKey = entry.illustrationAssetKey,
                shortDescription = catalog.localizedDescription(entry, language.exactTag),
                visited = entityIdStr in visitedIds
            )
        }
    }
}

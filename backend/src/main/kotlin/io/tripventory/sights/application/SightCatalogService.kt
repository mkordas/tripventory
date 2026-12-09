package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class SightCatalogService(private val repository: SightCatalogRepository) {
    companion object {
        /** The legacy `/top-1000` endpoints now serve World Icons until the Explore UI (TV-234) reads every set. */
        const val TOP_1000_COLLECTION_CODE = "WORLD_ICONS_250"
    }

    @Transactional(readOnly = true)
    fun topSightsProgress(userId: UUID): TopSightsProgressDto {
        val totalCount = repository.countActiveEntries(TOP_1000_COLLECTION_CODE)
        val visitedIds = repository.findVisitedGeoEntityIds(userId, TOP_1000_COLLECTION_CODE)
        return TopSightsProgressDto(
            collectionCode = TOP_1000_COLLECTION_CODE,
            totalCount = totalCount,
            visitedGeoEntityIds = visitedIds.map(UUID::toString)
        )
    }

    @Transactional(readOnly = true)
    fun top1000(userId: UUID, acceptLanguage: String?): List<SightCatalogItemDto> {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        return repository.findCatalogItems(userId, TOP_1000_COLLECTION_CODE, language)
    }
}

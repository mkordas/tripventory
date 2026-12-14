package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import org.springframework.stereotype.Service
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.util.UUID

@Service
class SightCatalogService(private val repository: SightCatalogRepository) {
    companion object {
        /** The legacy `/top-1000` endpoints now serve World Icons until the Explore UI (TV-234) reads every set. */
        const val LEGACY_TOP_1000_ENDPOINT_COLLECTION_CODE = "WORLD_ICONS_250"

        /** The UNESCO World Heritage set built by `UnescoWorldSetSync` (TV-294). */
        const val UNESCO_COLLECTION_CODE = "WORLD_UNESCO"
    }

    @Transactional(readOnly = true)
    fun topSightsProgress(userId: UUID): TopSightsProgressDto {
        val totalCount = repository.countActiveEntries(LEGACY_TOP_1000_ENDPOINT_COLLECTION_CODE)
        val visitedIds = repository.findVisitedGeoEntityIds(userId, LEGACY_TOP_1000_ENDPOINT_COLLECTION_CODE)
        return TopSightsProgressDto(
            collectionCode = LEGACY_TOP_1000_ENDPOINT_COLLECTION_CODE,
            totalCount = totalCount,
            visitedGeoEntityIds = visitedIds.map(UUID::toString)
        )
    }

    @Transactional(readOnly = true)
    fun top1000(userId: UUID, acceptLanguage: String?): List<SightCatalogItemDto> {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        return repository.findCatalogItems(userId, LEGACY_TOP_1000_ENDPOINT_COLLECTION_CODE, language)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun unescoSet(userId: UUID, acceptLanguage: String?): List<SightCatalogItemDto> {
        if (!repository.unescoEditionAvailable()) throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "UNESCO edition unavailable")
        return repository.findCatalogItems(userId, UNESCO_COLLECTION_CODE, LanguagePreferences.fromAcceptLanguage(acceptLanguage))
    }
}

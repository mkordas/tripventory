package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import java.util.UUID

interface SightCatalogRepository {
    fun countActiveEntries(collectionCode: String): Int
    fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID>
    fun findCatalogItems(userId: UUID, collectionCode: String, language: LanguagePreferences): List<SightCatalogItemDto>
    fun syncCatalog(collectionId: UUID, collectionCode: String, entries: List<CuratedSightDefinition>)
    fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>)
}

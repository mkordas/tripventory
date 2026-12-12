package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import java.util.UUID

interface SightCatalogRepository {
    fun countActiveEntries(collectionCode: String): Int
    fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID>
    /** For each collection code, which of these places are active entries of it (by ID, `O(touched)`, no user read). */
    fun findCollectionMembers(placeIds: Set<UUID>, collectionCodes: List<String>): Map<String, Set<UUID>>
    fun findCatalogItems(userId: UUID, collectionCode: String, language: LanguagePreferences): List<SightCatalogItemDto>
    fun syncCatalog(catalog: CuratedSightCatalog)
    fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>)
}

package io.tripventory.sights.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.explore.UnescoKind
import java.util.UUID

interface SightCatalogRepository {
    fun countActiveEntries(collectionCode: String): Int
    fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID>
    /** For each collection code, which of these places are active entries of it (by ID, `O(touched)`, no user read). */
    fun findCollectionMembers(placeIds: Set<UUID>, collectionCodes: List<String>): Map<String, Set<UUID>>
    /** True only when the complete pinned UNESCO edition has been published. */
    fun unescoEditionAvailable(): Boolean = false
    /** Canonical active UNESCO members among supplied IDs, classified by official reference. */
    fun findUnescoKinds(placeIds: Set<UUID>): Map<UUID, UnescoKind> = emptyMap()
    /** Null denotes an unavailable edition, empty denotes a verified edition with no collected members. */
    fun resolveUnescoKinds(placeIds: Set<UUID>): Map<UUID, UnescoKind>? =
        if (unescoEditionAvailable()) findUnescoKinds(placeIds) else null
    fun findCatalogItems(userId: UUID, collectionCode: String, language: LanguagePreferences): List<SightCatalogItemDto>
    fun syncCatalog(catalog: CuratedSightCatalog)
    fun syncStandaloneSights(entries: List<CuratedSightDefinition>)
    fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>)
}

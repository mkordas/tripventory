package io.tripventory.sights.application

import java.util.UUID

interface SightCatalogRepository {
    fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID>
    fun syncCatalog(collectionId: UUID, collectionCode: String, entries: List<CuratedSightDefinition>)
    fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>)
}

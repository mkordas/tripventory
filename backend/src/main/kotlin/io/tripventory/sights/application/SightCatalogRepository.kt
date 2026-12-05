package io.tripventory.sights.application

import io.tripventory.shared.catalog.TopSightDefinition
import java.util.UUID

interface SightCatalogRepository {
    fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID>
    fun syncCatalog(collectionId: UUID, collectionCode: String, entries: List<TopSightDefinition>)
    fun reconcileCountryRelationships(entries: List<TopSightDefinition>)
}

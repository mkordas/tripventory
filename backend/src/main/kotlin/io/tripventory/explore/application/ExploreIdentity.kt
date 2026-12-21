package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import java.util.UUID

/** Resolve the authored subject before attaching facts. Editorial links never participate. */
internal object ExploreIdentity {
    fun sightId(slug: String): UUID = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug")

    fun requireExact(key: String, id: UUID) {
        val externalId = key.substringAfter(':')
        val expected = when (key.substringBefore(':')) {
            "curated", "sight" -> sightId(externalId)
            "unesco" -> UnescoCatalogLoader.entityId(externalId)
            else -> throw IllegalArgumentException("Unknown place key: $key")
        }
        require(expected == id) { "Canonical identity mismatch for $key" }
    }

    /** Alias e is the exact geo_entity selected by ID, never a parent or related sight. */
    const val PUBLISHED = "e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE' AND " +
        "NOT EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND NOT st.active)"
}

package io.tripventory.compose.explore

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectionSightScoreTest {
    @Test
    fun `only active published attraction IDs can attach reviewed scores`() {
        val rating = SightScore(971, 972, 973, 974, 975, "Fixture", "catalogue:fixture", SightScoreStatus.REVIEWED)
        val meta = ExploreMetadata(
            prominence = 0,
            publishedScore = PublishedSightScore(rating, 1, 1, 1, "2026-01-01"),
        )
        val canonical = PlaceSnapshotEntryDto("canonical", "ATTRACTION", "Same label", explore = meta)
        val snapshot = listOf(
            canonical,
            canonical.copy(geoEntityId = "active-but-unrated", explore = null),
            canonical.copy(geoEntityId = "inactive", lifecycleStatus = "HISTORICAL"),
            canonical.copy(geoEntityId = "withheld", explore = meta.copy(cataloguePublished = false)),
            canonical.copy(geoEntityId = "city", entityType = "CITY"),
            canonical.copy(geoEntityId = "alias-conflict", explore = meta.copy(aliasConflict = true)),
        )
        assertEquals(mapOf("canonical" to rating), collectionSightScores(snapshot))
    }
}

package io.tripventory.compose.explore

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.offline.places.PlaceSnapshotCodec
import io.tripventory.shared.explore.ExploreCatalogue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EditorialSightDiscoveryTest {
    @Test
    fun onlyCurrentExactScoresSurviveAnOldOfflineEditionAndARefresh() {
        val old = rating(980)
        val current = rating(920)
        val retired = "00000000-0000-0000-0000-000000000001"
        val exact = "00000000-0000-0000-0000-000000000002"
        val snapshot = PlaceSnapshotDto(
            "older-edition",
            listOf(
                PlaceSnapshotEntryDto(retired, "ATTRACTION", "Broad national park",
                    latitude = 44.6, longitude = -110.5, worldSetCodes = listOf("WORLD_UNESCO"),
                    explore = ExploreMetadata(prominence = 1, unescoRef = "28", unescoKind = "NATURAL", publishedScore = old)),
                PlaceSnapshotEntryDto(exact, "ATTRACTION", "Exact structure", latitude = 37.97, longitude = 23.72,
                    explore = ExploreMetadata(prominence = 1, publishedScore = old.copy(officialRank = false))),
            ),
            ExploreEdition(2, mapOf("28" to "NATURAL")),
        )
        val diskEdition = requireNotNull(ExploreCatalogue.from(
            requireNotNull(PlaceSnapshotCodec.decode(PlaceSnapshotCodec.encode(snapshot))), "en",
        ))
        val offline = diskEdition.withEditorialSights(emptyList())
        assertEquals(diskEdition.places.map { it.primaryPoint }, offline.places.map { it.primaryPoint })
        offline.places.forEach { assertNull(it.publishedScore) }

        val row = EditorialSightDto(
            subjectId = "curated:exact-structure", canonicalEntityId = exact, canRecordVisit = true,
            place = CandidatePreviewPlaceDto("exact-structure", "Exact structure", listOf("GRC"), "LANDMARK", 37.97, 23.72),
            publishedScore = current,
        )
        val published = diskEdition.withEditorialSights(listOf(row)).places.associateBy { it.id }
        assertEquals(setOf(retired, exact), published.keys)
        assertNull(published.getValue(retired).publishedScore)
        assertEquals(current, published.getValue(exact).publishedScore)

        // Reopening older cached geometry with the current in-memory editorial snapshot must not reintroduce old scores.
        assertEquals(published, diskEdition.withEditorialSights(listOf(row)).places.associateBy { it.id })
        // A successful empty snapshot withdraws previously displayed official scores as well.
        diskEdition.withEditorialSights(emptyList()).places.forEach { assertNull(it.publishedScore) }
    }

    private fun rating(value: Int) = PublishedSightScore(
        SightScore(value, value, value, value, value, "Five verified criteria", "https://example.test", SightScoreStatus.REVIEWED),
        1, 1, 1, "2026-12-19",
    )
}

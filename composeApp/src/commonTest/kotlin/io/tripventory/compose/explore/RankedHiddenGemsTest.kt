package io.tripventory.compose.explore

import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExplorePlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RankedHiddenGemsTest {
    private fun place(id: String, tier: RarityTier?, rating: Int?): ExplorePlace = ExplorePlace(
        id = id, name = id, lat = 0.0, lon = 0.0, categoryCode = null, unescoKind = null, rarity = tier,
        prominence = 0, countryIso3 = emptyList(), setCodes = emptyList(), artKey = null,
        componentCount = 0, componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
        publishedScore = rating?.let {
            PublishedSightScore(
                SightScore(it, it, it, it, it, "fixture rationale", "catalogue:fixture", SightScoreStatus.REVIEWED),
                rank = 1, ordinal = 1, rankedCount = 1, reviewedOn = "2026-01-01",
            )
        },
    )

    @Test
    fun `only known uncollected rated Rare-plus places qualify and order is exact`() {
        val places = listOf(
            place("common", RarityTier.COMMON, 1000),
            place("unclassified", null, 1000),
            place("visited", RarityTier.MYTHIC, 1000),
            place("unrated", RarityTier.RARE, null),
            place("z", RarityTier.RARE, 994),
            place("b", RarityTier.EPIC, 991),
            place("a", RarityTier.RARE, 991),
            place("d", RarityTier.RARE, 989),
        )
        assertTrue(rankedHiddenGems(places, emptySet(), stateKnown = false).isEmpty())
        assertEquals(listOf("z", "a", "b"), rankedHiddenGems(places, setOf("visited"), stateKnown = true).map { it.id })
    }
}

package io.tripventory.shared.explore

import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class ExploreScoreIndexTest {
    private fun place(id: String, value: Int?, ordinal: Int = 1): ExplorePlace {
        val score = value?.let { SightScore(it, it, it, it, it, "fixture", "fixture", SightScoreStatus.REVIEWED) }
        return ExplorePlace(
            id = id, name = id, lat = 10.0, lon = 20.0, categoryCode = null,
            unescoKind = null, rarity = null, prominence = 1, countryIso3 = listOf("POL"),
            setCodes = emptyList(), artKey = null, componentCount = 0, componentPoints = emptyList(),
            autoVisit = AutoVisitMode.OFF,
            publishedScore = score?.let { PublishedSightScore(it, ordinal, ordinal, 3, "2026-12-18") },
        )
    }

    @Test
    fun exactScoresSortAndFilterConsistentlyOnMapAndList() {
        val index = ExploreIndex(listOf(place("a", 946, 3), place("b", 951, 2), place("c", 954, 1), place("unknown", null)))
        val state = ExploreState()
        val query = ExploreQuery(sort = ExploreSort.SCORE)
        assertEquals(listOf("c", "b", "a", "unknown"), index.query(query, state).ids)
        val filtered = query.copy(filter = ExploreFilter(minimumScoreHundredths = 950, countryIso3 = setOf("POL")))
        val result = index.query(filtered, state)
        assertEquals(listOf("c", "b"), result.ids)
        val covered = index.nodes(filtered, state, 10).flatMap {
            when (it) {
                is MapNode.Place -> listOf(it.id)
                is MapNode.Cluster -> it.memberIds
            }
        }
        assertEquals(result.ids.toSet(), covered.toSet())
        // A Top 10 filter never invents or fills missing scores.
        assertEquals(emptyList(), index.query(query.copy(filter = ExploreFilter(topScoreCount = 10)), state).ids)
    }

    @Test
    fun topPrefixUsesGlobalOrdinalWithoutChangingMembershipOrRank() {
        val places = (1..11).map { ordinal ->
            val p = place("place-$ordinal", 950, 1)
            p.copy(publishedScore = requireNotNull(p.publishedScore).copy(ordinal = ordinal, rankedCount = 11))
        }
        val index = ExploreIndex(places)
        val query = ExploreQuery(sort = ExploreSort.SCORE, filter = ExploreFilter(topScoreCount = 10))
        val result = index.query(query, ExploreState())
        assertEquals((1..10).map { "place-$it" }.toSet(), result.ids.toSet())
    }
}

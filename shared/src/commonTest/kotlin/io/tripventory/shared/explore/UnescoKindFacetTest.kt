package io.tripventory.shared.explore

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals

class UnescoKindFacetTest {
    private fun place(id: String, kind: UnescoKind?, country: String = "PER", lat: Double = -13.0) =
        ExplorePlace(id, id, lat, -72.0, "LANDMARK", kind, RarityTier.RARE, 1, listOf(country),
            listOf("WORLD_UNESCO"), null, 0, emptyList(), AutoVisitMode.OFF)

    @Test
    fun filtersComposeAndMapCountsMatchWithoutCountingMixedTwice() {
        val index = ExploreIndex(listOf(
            place("mixed", UnescoKind.MIXED), place("natural", UnescoKind.NATURAL),
            place("cultural", UnescoKind.CULTURAL), place("unknown", null),
            place("outside", UnescoKind.NATURAL, lat = 30.0), place("otherCountry", UnescoKind.MIXED, country = "BOL")
        ))
        val state = ExploreState(footprintBeenIds = setOf("mixed", "natural", "outside", "otherCountry"))
        val query = ExploreQuery(
            bounds = GeoBounds(south = -15.0, west = -75.0, north = -10.0, east = -70.0),
            filter = ExploreFilter(
                status = ExploreStatusFilter.BEEN, unescoKinds = setOf(UnescoKind.MIXED),
                categories = setOf("LANDMARK"), rarities = setOf(RarityTier.RARE), countryIso3 = setOf("PER")
            )
        )
        assertEquals(mapOf(UnescoKind.CULTURAL to 0, UnescoKind.NATURAL to 1, UnescoKind.MIXED to 1), UnescoKindFacet.counts(index, query, state))
        val selected = UnescoKindFacet.apply(query, setOf(UnescoKind.MIXED, UnescoKind.NATURAL))
        assertEquals(setOf("mixed", "natural"), index.query(selected, state).ids.toSet())
        assertEquals(2, index.nodes(selected, state, 10).sumOf { if (it is MapNode.Cluster) it.total else 1 })
        assertEquals(query.filter.copy(unescoKinds = emptySet()), UnescoKindFacet.apply(query, emptySet()).filter)
    }
}

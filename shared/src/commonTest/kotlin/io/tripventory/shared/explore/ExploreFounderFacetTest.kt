package io.tripventory.shared.explore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** TV-1300. Public founder labels narrow Explore beside the traveller's own filters and never change status. */
class ExploreFounderFacetTest {
    private fun place(id: String, category: String) = ExplorePlace(
        id = id, name = id, lat = 10.0, lon = 20.0, categoryCode = category, unescoKind = null, rarity = null, prominence = 1,
        countryIso3 = listOf("POL"), setCodes = emptyList(), artKey = null, componentCount = 0, componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
    )
    private val index = ExploreIndex(listOf(place("picked-castle", "CASTLE"), place("picked-peak", "PEAK"), place("other-castle", "CASTLE")))
    private val picks = ExploreFilter(founderFacets = setOf(ExploreFounderFacet.PICK), founderIds = setOf("picked-castle", "picked-peak", "not-in-the-catalogue"))
    private fun ids(filter: ExploreFilter, state: ExploreState = ExploreState()) = index.query(ExploreQuery(filter = filter), state).ids.toSet()

    @Test
    fun picksCombineWithCategoryAndTheTravellersOwnProgress() {
        assertEquals(setOf("picked-castle", "picked-peak"), ids(picks))
        assertEquals(setOf("picked-castle"), ids(picks.copy(categories = setOf("CASTLE"))))
        val been = ExploreState(footprintBeenIds = setOf("picked-peak"))
        assertEquals(setOf("picked-castle"), ids(picks.copy(status = ExploreStatusFilter.NOT_BEEN), been))
    }

    @Test
    fun aWithdrawnLabelLeavesAnEmptyResultInsteadOfEveryPlace() = assertTrue(ids(picks.copy(founderIds = emptySet())).isEmpty())

    @Test
    fun aSharedLinkLeavesTheLabelsOut() {
        assertTrue(ExploreLinkCodec.hasPrivateCriteria(picks, ExploreSort.PROMINENCE))
        assertFalse(ExploreLinkCodec.sanitizeFilter(picks).let { it.founderFacets.isNotEmpty() || it.founderIds.isNotEmpty() })
    }
}

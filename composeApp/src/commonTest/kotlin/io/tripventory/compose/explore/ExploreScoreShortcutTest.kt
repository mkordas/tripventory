package io.tripventory.compose.explore

import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreStatusFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreScoreShortcutTest {
    @Test
    fun `score shortcuts reset ranking filters without dropping geography`() {
        val original = ExploreFilter(
            countryIso3 = setOf("FRA"),
            minimumScoreHundredths = 980,
            minimumScoreDimension = SightScoreDimension.WOW,
            topScoreCount = 10,
        )
        val unvisited = ExploreScoreShortcut.UNVISITED.applyTo(original)
        assertEquals(ExploreStatusFilter.NOT_BEEN, unvisited.status)
        assertEquals(900, unvisited.minimumScoreHundredths)
        assertNull(unvisited.minimumScoreDimension)
        assertNull(unvisited.topScoreCount)
        assertEquals(original.countryIso3, unvisited.countryIso3)
        val visited = ExploreScoreShortcut.BEST_VISITED.applyTo(original)
        assertEquals(ExploreStatusFilter.BEEN, visited.status)
        assertNull(visited.minimumScoreHundredths)
        assertNull(visited.minimumScoreDimension)
        assertNull(visited.topScoreCount)
        assertEquals(original.countryIso3, visited.countryIso3)
    }
}

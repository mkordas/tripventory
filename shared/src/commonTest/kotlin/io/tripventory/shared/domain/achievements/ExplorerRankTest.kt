package io.tripventory.shared.domain.achievements

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExplorerRankTest {
    @Test
    fun `no TP means no rank`() {
        assertNull(ExplorerRank.of(0))
        assertNull(ExplorerRank.of(-5))
    }

    @Test
    fun `rank bounds are inclusive and the highest reached rank wins`() {
        assertEquals(ExplorerRank.TRAVELLER, ExplorerRank.of(1))
        assertEquals(ExplorerRank.TRAVELLER, ExplorerRank.of(499))
        assertEquals(ExplorerRank.VOYAGER, ExplorerRank.of(500))
        assertEquals(ExplorerRank.GLOBETROTTER, ExplorerRank.of(74_999))
        assertEquals(ExplorerRank.LEGEND, ExplorerRank.of(75_000))
        assertEquals(ExplorerRank.LEGEND, ExplorerRank.of(Int.MAX_VALUE))
    }

    @Test
    fun `thresholds strictly increase`() {
        ExplorerRank.entries.zipWithNext().forEach { (a, b) -> assertTrue(b.minTp > a.minTp) }
    }
}

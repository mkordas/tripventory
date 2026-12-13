package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LastMemberSetDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LastMemberShelfTest {
    private val strings = UiStrings(UiLanguages.fromCode("en", "en"))

    @Test
    fun `falls back to plain set names`() {
        assertEquals("Alpha", oneAwaySetName(LastMemberSetDto("s1", "Alpha", "unknown.key"), strings))
    }

    @Test
    fun `shows three rows by default and preserves ranking when expanded`() {
        val rows = (1..5).map { LastMemberDto("e$it", "ATTRACTION", "Place $it", 1) }
        assertEquals(rows.take(3), oneAwayVisibleRows(rows, false))
        assertEquals(rows, oneAwayVisibleRows(rows, true))
        assertEquals(emptyList(), oneAwayVisibleRows(emptyList(), false))
    }

    @Test
    fun `shows exact one away progress only when total is known`() {
        assertEquals(6 to 7, oneAwayProgress(LastMemberSetDto("s1", "Alpha", total = 7)))
        assertNull(oneAwayProgress(LastMemberSetDto("s1", "Alpha")))
        assertNull(oneAwayProgress(LastMemberSetDto("s1", "Alpha", total = 1)))
    }
}

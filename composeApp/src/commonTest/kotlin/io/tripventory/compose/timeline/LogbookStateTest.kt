package io.tripventory.compose.timeline

import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogbookStateTest {
    private fun entry(id: String) = LogbookEntryDto(activityId = id, kind = "TRIP", title = id)

    @Test
    fun `appending keeps order, skips duplicates and keeps first page eras`() {
        val eras = listOf(LogbookEraDto(2024, 2, 2))
        val first = LogbookState().withPage(LogbookPageDto(listOf(entry("a"), entry("b")), "c1", eras), append = false)
        assertTrue(first.canLoadMore)
        val second = first.withPage(LogbookPageDto(listOf(entry("b"), entry("c")), null), append = true)
        assertEquals(listOf("a", "b", "c"), second.entries.map { it.activityId })
        assertFalse(second.canLoadMore)
        assertEquals(eras, second.eras)
    }

    @Test
    fun `selecting a year resets paging and selecting it again clears the filter`() {
        val s = LogbookState(entries = listOf(entry("a")), nextCursor = "x", loaded = true).selectYear(2024)
        assertEquals(2024, s.year); assertTrue(s.entries.isEmpty()); assertNull(s.nextCursor); assertFalse(s.loaded)
        assertNull(s.selectYear(2024).year)
    }
}

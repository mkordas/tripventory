package io.tripventory.compose.timeline

import io.tripventory.compose.explore.WhenPick
import io.tripventory.shared.api.PrivateMemoryContentDto
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class LogbookMemoriesTest {
    private val today = LocalDate(2024, 2, 29)

    @Test
    fun preservesPartialDatesAndRangesWhenEditing() {
        listOf(
            PrivateMemoryContentDto("a"),
            PrivateMemoryContentDto("a", "list", "YEAR", "2024"),
            PrivateMemoryContentDto("a", null, "MONTH", "2024-02"),
            PrivateMemoryContentDto("a", null, "EXACT_DAY", "2024-02-29"),
            PrivateMemoryContentDto("a", null, "DATE_RANGE", "2024-02-29", "2024-03-02")
        ).forEach {
            assertEquals(it, it.memoryPick().memoryContent(it.text, it.listName.orEmpty(), today))
        }
    }

    @Test
    fun todayUsesAnExactDayAndBlankListIsANote() {
        assertEquals(PrivateMemoryContentDto("a", null, "EXACT_DAY", "2024-02-29"),
            WhenPick(today = true).memoryContent("a", " ", today))
    }
}

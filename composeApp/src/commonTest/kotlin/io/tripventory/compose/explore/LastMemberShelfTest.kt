package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LastMemberSetDto
import kotlin.test.Test
import kotlin.test.assertEquals

class LastMemberShelfTest {
    private val strings = UiStrings(UiLanguages.fromCode("en", "en"))

    private fun row(count: Int, vararg names: String) =
        LastMemberDto("e1", "ATTRACTION", "Alhambra", count, names.mapIndexed { i, n -> LastMemberSetDto("s$i", n) })

    @Test
    fun `lists contributing sets and falls back to plain names`() {
        assertEquals("Alpha, Beta", lastMemberSetLine(row(2, "Alpha", "Beta"), strings))
    }

    @Test
    fun `collapses sets beyond the three shown into a more count`() {
        assertEquals("A, B, C +2 more", lastMemberSetLine(row(5, "A", "B", "C"), strings))
    }
}

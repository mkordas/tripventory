package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedTimeCue
import io.tripventory.shared.domain.story.BirthContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoryTimeResolutionSupportTest {

    @Test
    fun `degrades invalid LLM ageYears to UNKNOWN and records unresolved mention`() {
        val unresolved = mutableListOf<String>()
        for (badAge in listOf(-5, 131, 999)) {
            val res = StoryTimeResolutionSupport.resolveTime(
                ExtractedTimeCue(ageYears = badAge, rawExpression = "when I was $badAge"),
                BirthContext(birthYear = 1984),
                hemisphereHint = "NORTHERN",
                unresolved = unresolved
            )
            assertEquals("UNKNOWN", res.precision)
            assertEquals("UNSPECIFIED", res.semantics)
        }
        assertEquals(3, unresolved.size)
        assertTrue(unresolved.contains("when I was 131"))
    }

    @Test
    fun `degrades invalid MONTH_ONLY, month range, and FULL_DATE cues to UNKNOWN`() {
        val unresolved = mutableListOf<String>()
        val badMonth = StoryTimeResolutionSupport.resolveTime(
            ExtractedTimeCue(rawDate = "2020-13", rawExpression = "Smarch 2020"),
            birth = null,
            hemisphereHint = null,
            unresolved = unresolved
        )
        val reversedRange = StoryTimeResolutionSupport.resolveTime(
            ExtractedTimeCue(rawDate = "2021-09..2021-05", rawExpression = "Sep-May"),
            birth = null,
            hemisphereHint = null,
            unresolved = unresolved
        )
        val badMonthInRange = StoryTimeResolutionSupport.resolveTime(
            ExtractedTimeCue(rawDate = "2021-00..2021-05", rawExpression = "00-05"),
            birth = null,
            hemisphereHint = null,
            unresolved = unresolved
        )
        val badFullDate = StoryTimeResolutionSupport.resolveTime(
            ExtractedTimeCue(rawDate = "2021-02-30", rawExpression = "Feb 30"),
            birth = null,
            hemisphereHint = null,
            unresolved = unresolved
        )
        for (r in listOf(badMonth, reversedRange, badMonthInRange, badFullDate)) {
            assertEquals("UNKNOWN", r.precision)
        }
        assertEquals(listOf("Smarch 2020", "Sep-May", "00-05", "Feb 30"), unresolved)
    }

    @Test
    fun `resolves valid month range cleanly`() {
        val unresolved = mutableListOf<String>()
        val ok = StoryTimeResolutionSupport.resolveTime(
            ExtractedTimeCue(rawDate = "1994-07..1994-09", semantics = "WINDOW"),
            birth = null,
            hemisphereHint = null,
            unresolved = unresolved
        )
        assertEquals("MONTH_RANGE", ok.precision)
        assertEquals("1994-07-01", ok.startsOn)
        assertEquals("1994-09-30", ok.endsOn)
        assertTrue(unresolved.isEmpty())
    }
}

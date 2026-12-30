package io.tripventory.story.application

import io.tripventory.shared.api.StoryLegDatesDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class StoryLegDatesTest {
    @Test
    fun legacyPointPreservesTheExactDayWithoutInventingAnOpenWindowEnd() {
        val day = StoryLegDatesDto("2020-03-01").toCanonicalTime()
        assertEquals(StoryTimeDto("EXACT_DAY", "POINT", "2020-03-01", "2020-03-01"), day)
        val window = StoryLegDatesDto("2020-03-01", semantics = "WINDOW", approximate = true).toCanonicalTime()
        assertEquals("OPEN_ENDED", window.precision)
        assertEquals("WINDOW", window.semantics)
        assertNull(window.endsOn)
        assertEquals(true, window.approximate)
    }

    @Test
    fun sharedCanonicalTimeRejectsConflictingAndInvalidLegacyInputs() {
        val legacy = StoryLegDatesDto("2020-03-01", "2020-03-03", "WINDOW", true)
        val canonical = legacy.toCanonicalTime()
        assertEquals(canonical, StoryLegDraftDto("leg", dates = legacy).canonicalTime())
        assertEquals(canonical, StoryLegDraftDto("leg", time = canonical, dates = legacy).canonicalTime())
        assertEquals(canonical, StoryLegDraftDto("leg", time = canonical.copy(
            precision = "date_range", semantics = "window"), dates = legacy).canonicalTime())
        assertEquals(canonical.copy(rawExpression = "early March"), StoryLegDraftDto("leg",
            time = canonical.copy(precision = "date_range", semantics = "window", rawExpression = "early March")).canonicalTime())
        assertFailsWith<IllegalArgumentException> {
            StoryLegDraftDto("leg", time = canonical.copy(endsOn = "2020-03-02"), dates = legacy).canonicalTime()
        }
        assertFailsWith<IllegalArgumentException> {
            StoryLegDraftDto("leg", time = canonical.copy(startsOn = "invalid")).canonicalTime()
        }
        assertFailsWith<IllegalArgumentException> {
            StoryLegDraftDto("leg", dates = legacy.copy(semantics = "POINT")).canonicalTime()
        }
    }
}

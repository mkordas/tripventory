package io.tripventory.compose.motion.scenes

import io.tripventory.shared.domain.motion.MotionFactValue
import kotlin.test.Test
import kotlin.test.assertEquals

class StatHeadlineKeyTest {
    @Test
    fun `motion uses the same localized count noun as wrapped cards`() {
        val key = "motion.story.lifetime.recordedFlights"
        for (locale in listOf("en", "de", "fr", "it", "es", "pt", "pl")) {
            assertEquals("wrapped.line.flights.one", statHeadlineKey(key, MotionFactValue.Count(1), locale))
        }
        assertEquals("wrapped.line.flights", statHeadlineKey(key, MotionFactValue.Count(2), "en"))
        assertEquals("wrapped.line.flights.few", statHeadlineKey(key, MotionFactValue.Count(22), "pl-PL"))
        assertEquals("wrapped.line.flights.many", statHeadlineKey(key, MotionFactValue.Count(12), "pl"))
        assertEquals(key, statHeadlineKey(key, MotionFactValue.Unknown, "en"))
        assertEquals(key, statHeadlineKey(key, MotionFactValue.Count(1, 10), "en"))
        assertEquals("motion.story.lifetime.selectedCountryList", statHeadlineKey("motion.story.lifetime.selectedCountryList", MotionFactValue.Count(1), "en"))
    }
}

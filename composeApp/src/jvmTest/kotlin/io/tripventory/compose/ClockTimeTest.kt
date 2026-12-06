package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClockTimeTest {
    @Test
    fun normalisesSingleDigitHours() {
        assertEquals("09:30", normalizeClockTime("9:30"))
        assertEquals("09:30", normalizeClockTime(" 09:30 "))
        assertEquals("18:05", normalizeClockTime("18:05"))
    }

    @Test
    fun validatesStrictTimes() {
        assertTrue(isClockTime("00:00") && isClockTime("23:59"))
        listOf("24:00", "9.30", "0930", "12:60", "", "9:30").forEach { assertFalse(isClockTime(it), it) }
    }
}

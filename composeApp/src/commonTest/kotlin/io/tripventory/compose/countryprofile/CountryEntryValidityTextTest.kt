package io.tripventory.compose.countryprofile

import kotlin.test.Test
import kotlin.test.assertEquals

class CountryEntryValidityTextTest {
    @Test
    fun `one month and multiple months use grammatically correct localized labels`() {
        assertEquals("cp.guide.validity.month.one", entryValidityMonthKey(1))
        assertEquals("cp.guide.validity.month.many", entryValidityMonthKey(6))
    }

    @Test
    fun `validity only names a confirmed reference event`() {
        val expected = mapOf(
            "at entry" to "entry", "from entry" to "entry", "from planned entry" to "planned_entry",
            "from departure" to "departure", "from exit" to "departure",
            "after planned departure" to "planned_departure", "from planned departure" to "planned_departure",
            "after intended stay" to "after_stay", "from e-visa application" to "evisa_application",
            "before visa application" to "before_application", "after expiry of entry permit" to "permit_expiry",
        )
        expected.forEach { (event, suffix) ->
            assertEquals("cp.guide.validity.$suffix", entryValidityTextKey(event))
        }
        for (event in listOf(null, "", "unrecognized event", "valid travel document")) {
            assertEquals("cp.guide.validity", entryValidityTextKey(event))
        }
    }
}

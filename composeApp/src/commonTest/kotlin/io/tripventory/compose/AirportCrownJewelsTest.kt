package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import io.tripventory.shared.resources.Utf8Properties

class AirportCrownJewelsTest {
    @Test
    fun everyEditionMemberHasExactEmbeddedReasonInAllSupportedLocales() {
        val members = loadAirportCrownJewels().map { it.iata }.toSet()
        assertEquals(14, members.size)
        assertEquals(setOf("en", "de", "es", "fr", "it", "pl", "pt"), airportCrownJewelReasonProperties.keys)
        for ((locale, raw) in airportCrownJewelReasonProperties) {
            val parsed = Utf8Properties.parseStrict(raw)
            assertEquals(members.map { "airport_crown_jewels.1.$it" }.toSet(), parsed.keys)
            for (iata in members) {
                assertTrue(assertNotNull(loadAirportCrownJewelReason(iata, locale)).isNotBlank())
                assertEquals(parsed["airport_crown_jewels.1.$iata"], loadAirportCrownJewelReason(iata, locale))
            }
        }
        assertEquals(loadAirportCrownJewelReason("SAB", "en"), loadAirportCrownJewelReason("SAB", "unknown"))
        assertNull(loadAirportCrownJewelReason("ZZZ", "pl"))
    }
}

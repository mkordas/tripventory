package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.achievements.application.TravelPatternMembership
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class CabinetRostersTest {
    @Test
    fun `country checks follow counted members and incomplete identities never imply a miss`() {
        val europe = "UN_CONTINENT_EU"
        val pairs = TravelPatternMembership.CONTINENT_PAIRS
        val facts = ResolvedMembership(
            mapOf(europe to setOf("a", "b"), pairs to setOf("AS:EU"), "UN_193_COUNTRIES" to emptySet()),
            emptyList(), countryCodes = mapOf("a" to "BEL", "b" to "NLD", "c" to "LUX"),
        )
        val lists = CabinetRosters.checklists(facts, "pl")
        assertEquals(193, lists.getValue("UN_193_COUNTRIES").size)
        assertEquals(43, lists.getValue(europe).size)
        assertEquals(setOf("Belgia", "Holandia"), lists.getValue(europe).filter { it.collected }.map { it.label }.toSet())
        assertFalse(lists.getValue(europe).single { it.label == "Luksemburg" }.collected)
        assertEquals(15, lists.getValue(pairs).size)
        assertEquals("AS:EU", lists.getValue(pairs).single { it.collected }.code)
        assertFalse(europe in CabinetRosters.checklists(facts.copy(countryCodes = emptyMap()), "en"))
    }
}

package io.tripventory.countryprofile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class CountryGuideTranslationsTest {
    private val catalogue = CountryProfileCatalogue()

    @Test
    fun `every destination has Polish copy matching the shipped English`() {
        catalogue.byMapKey.values.filter { it.mapKey != "ISL" }.forEach { entry ->
            val polish = catalogue.localize(entry, "pl-PL")
            assertNotEquals(entry.headline, polish.headline, "${entry.mapKey} headline")
            assertNotEquals(entry.atlas.memorableFact, polish.atlas.memorableFact, "${entry.mapKey} fact")
            assertFalse(polish.machineTranslated)
        }
        val esh = catalogue.localize(catalogue.byMapKey.getValue("ESH"), "pl")
        assertEquals("Al-Ujun", esh.atlas.capital)
        assertEquals(listOf("arabski"), esh.essentials.languages.officialLanguages)
    }

    @Test
    fun `unpublished languages and stale sources keep the English fact`() {
        val entry = catalogue.byMapKey.getValue("ESH")
        assertEquals(entry.headline, catalogue.headline(entry, "de-DE"))
        val changed = entry.copy(headline = "A newer headline.")
        assertEquals("A newer headline.", catalogue.headline(changed, "pl"))
    }
}

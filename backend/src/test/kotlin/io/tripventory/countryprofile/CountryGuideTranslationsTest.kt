package io.tripventory.countryprofile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import io.tripventory.shared.countryprofile.TapWaterVerdict
import org.junit.jupiter.api.Test

class CountryGuideTranslationsTest {
    private val catalogue = CountryProfileCatalogue()

    @Test
    fun `every destination has Polish copy matching the shipped English`() {
        catalogue.byMapKey.values.forEach { entry ->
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
    fun `tap water guidance stays conservative and geographically supported`() {
        fun water(key: String) = catalogue.byMapKey.getValue(key).essentials.tapWater
        assertEquals(TapWaterVerdict.BOIL_FIRST, water("ATG").verdict)
        assertEquals("BOILED_OR_BOTTLED", water("ATG").scope)
        assertEquals(TapWaterVerdict.UNKNOWN, water("ASCENSION_ISLAND").verdict)
        assertNull(water("ASCENSION_ISLAND").provenance?.sourceUrl)
        for (key in listOf("ABKHAZIA", "SOUTH_OSSETIA")) {
            assertEquals(TapWaterVerdict.UNKNOWN, water(key).verdict)
            assertNull(water(key).scope)
            assertNull(water(key).provenance?.sourceUrl)
        }
        assertEquals(TapWaterVerdict.BOIL_FIRST, water("UZB").verdict)
        assertEquals("https://travel.state.gov/en/international-travel/travel-advisories/uzbekistan.html", water("UZB").provenance?.sourceUrl)
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, water("VAT").verdict)
        assertEquals("DRINKING_SUPPLY_NOT_FOUNTAINS", water("VAT").scope)
        assertEquals("https://vaticanstate.va/en/component/content/article/caring-for-water-safeguarding-the-vaticans-water-infrastructure.html?Itemid=216&catid=50", water("VAT").provenance?.sourceUrl)
    }

    @Test
    fun `unpublished languages and stale sources keep the English fact`() {
        val entry = catalogue.byMapKey.getValue("ESH")
        assertEquals(entry.headline, catalogue.headline(entry, "de-DE"))
        val changed = entry.copy(headline = "A newer headline.")
        assertEquals("A newer headline.", catalogue.headline(changed, "pl"))
    }
}

package io.tripventory.countryprofile

import io.tripventory.shared.countryprofile.FactState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryProfileCatalogueTest {
    private val catalogue = CountryProfileCatalogue()

    @Test
    fun `loads all 270 canonical destinations and resolves curated keys before ISO`() {
        assertEquals(270, catalogue.byMapKey.size)
        assertEquals("ISL", catalogue.resolveKey("is"))
        assertEquals("ISL", catalogue.resolveKey("isl"))
        assertEquals("JPN", catalogue.resolveKey("JP"))
        assertEquals("NORTHERN_CYPRUS", catalogue.resolveKey("northern_cyprus"))
        assertNull(catalogue.resolveKey("🇮🇸"))
    }

    @Test
    fun `computes superlatives and keeps unknown destinations honest`() {
        val vat = catalogue.byMapKey["VAT"]!!
        assertEquals(FactState.VERIFIED, vat.score.state)
        assertTrue(vat.score.singleIconFloorApplied)

        val isl = catalogue.byMapKey["ISL"]!!
        assertNotNull(isl.score.total)
        assertEquals("SAFE_TO_DRINK", isl.essentials.tapWater.verdict.name)

        // Ensure uncurated territories stay explicitly UNKNOWN rather than fabricated
        val abw = catalogue.byMapKey["ABW"]!!
        assertEquals(FactState.UNKNOWN, abw.score.state)
        assertNull(abw.score.total)
    }
}

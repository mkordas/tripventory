package io.tripventory.countryprofile

import io.tripventory.shared.countryprofile.DrivingSide
import io.tripventory.shared.countryprofile.EntryOutcome
import io.tripventory.shared.countryprofile.FactState
import io.tripventory.shared.countryprofile.TapWaterVerdict
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryProfileCatalogueTest {
    private val catalogue = CountryProfileCatalogue()

    @Test
    fun `loads all 270 canonical destinations with IANA time zones, currencies, and areas`() {
        assertEquals(270, catalogue.byMapKey.size)
        for ((key, entry) in catalogue.byMapKey) {
            assertTrue(!entry.essentials.primaryTimeZoneId.isNullOrBlank(), "Missing primaryTimeZoneId for $key")
            assertTrue(entry.essentials.currencies.isNotEmpty(), "Missing currency for $key")
            assertNotNull(entry.atlas.areaTotalKm2, "Missing areaTotalKm2 for $key")
        }
        assertEquals("ISL", catalogue.resolveKey("is"))
        assertEquals("ISL", catalogue.resolveKey("isl"))
        assertEquals("JPN", catalogue.resolveKey("JP"))
        assertEquals("NORTHERN_CYPRUS", catalogue.resolveKey("northern_cyprus"))
        assertNull(catalogue.resolveKey("🇮🇸"))
    }

    @Test
    fun `computes accurate global competition rankings across all 270 entries`() {
        val rusArea = catalogue.byMapKey["RUS"]!!.atlas.indicators.first { it.metricKey == "area_total_km2" }
        assertEquals(1, rusArea.worldRank)

        val vatArea = catalogue.byMapKey["VAT"]!!.atlas.indicators.first { it.metricKey == "area_total_km2" }
        assertEquals(1, vatArea.worldReverseRank)

        // China and Nepal tie at 8,848 m (Everest) -> both rank #1
        val chnHigh = catalogue.byMapKey["CHN"]!!.atlas.indicators.first { it.metricKey == "highest_point_m" }
        val nplHigh = catalogue.byMapKey["NPL"]!!.atlas.indicators.first { it.metricKey == "highest_point_m" }
        assertEquals(1, chnHigh.worldRank)
        assertEquals(1, nplHigh.worldRank)
    }

    @Test
    fun `keeps uninhabited territories and unresearched scores epistemically honest`() {
        val vat = catalogue.byMapKey["VAT"]!!
        assertEquals(FactState.VERIFIED, vat.score.state)
        assertTrue(vat.score.singleIconFloorApplied)

        val isl = catalogue.byMapKey["ISL"]!!
        assertNotNull(isl.score.total)
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, isl.essentials.tapWater.verdict)

        // Reference-populated territory (ABW) has verified essentials/tz/currency but UNKNOWN score
        val abw = catalogue.byMapKey["ABW"]!!
        assertEquals("AWG", abw.essentials.currencies.first().code)
        assertEquals(DrivingSide.RIGHT, abw.essentials.driving.side)
        assertEquals(FactState.UNKNOWN, abw.score.state)
        assertNull(abw.score.total)

        // Uninhabited territories never claim SAFE_TO_DRINK and stay restricted
        for (key in listOf("BVT", "HMD", "ATA", "ATF", "SGS", "IOT", "UMI")) {
            val e = catalogue.byMapKey[key]!!
            assertNotEquals(TapWaterVerdict.SAFE_TO_DRINK, e.essentials.tapWater.verdict, "$key must not claim SAFE_TO_DRINK")
            assertEquals(EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT, e.essentials.entryRules.first().outcome, "$key entry rule")
        }

        // Disputed territories keep PL entry honestly UNKNOWN
        for (key in listOf("ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA", "SOMALILAND", "NORTHERN_CYPRUS", "ESH")) {
            val e = catalogue.byMapKey[key]!!
            assertEquals(EntryOutcome.UNKNOWN, e.essentials.entryRules.first().outcome, "$key disputed entry must be UNKNOWN")
        }
    }
}

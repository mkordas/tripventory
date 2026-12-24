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

        // Uninhabited territories never claim SAFE_TO_DRINK; unverified legal rules stay unknown
        for (key in listOf("BVT", "HMD", "ATA", "ATF", "SGS", "IOT", "UMI")) {
            val e = catalogue.byMapKey[key]!!
            assertNotEquals(TapWaterVerdict.SAFE_TO_DRINK, e.essentials.tapWater.verdict, "$key must not claim SAFE_TO_DRINK")
            assertEquals(EntryOutcome.UNKNOWN, e.essentials.entryRules.first().outcome, "$key entry rule needs direct authority evidence")
        }

        // EU citizens do not have a Schengen third-country 90/180 visa limit.
        val france = catalogue.byMapKey["FRA"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.ID_ONLY_OR_PASSPORT, france.outcome)
        assertNull(france.rollingWindowDays)
        assertNull(france.stayLimitDays)
        assertTrue(france.officialPortalUrl!!.contains("europa.eu"))
        val japan = catalogue.byMapKey["JPN"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, japan.outcome)
        assertEquals(90, japan.stayLimitDays)

        val uk = catalogue.byMapKey["GBR"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_ETA, uk.outcome)
        assertEquals(6, uk.stayLimitMonths)
        assertNull(uk.stayLimitDays)
        val montenegro = catalogue.byMapKey["MNE"]!!.essentials.entryRules.first()
        assertEquals(30, montenegro.nationalIdStayLimitDays)
        assertEquals(90, montenegro.stayLimitDays)
        assertEquals("MONTENEGRO_ID", montenegro.caveatKey)
        val canada = catalogue.byMapKey["CAN"]!!.essentials.entryRules.first()
        assertEquals("CANADA_TRANSPORT", canada.caveatKey)
        assertEquals("2027-01-23", canada.reviewDue)
        val bangladesh = catalogue.byMapKey["BGD"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.VISA_ON_ARRIVAL, bangladesh.outcome)
        assertEquals("BANGLADESH_DAC", bangladesh.caveatKey)
        assertEquals(30, bangladesh.stayLimitDays)
        assertEquals(6, bangladesh.minValidityMonths)
        assertTrue(bangladesh.onwardProofRequired == true)
        assertTrue(bangladesh.mfaUrl!!.contains("paris.mofa.gov.bd"))
        val japanPower = catalogue.byMapKey["JPN"]!!.essentials.power
        assertEquals(50, japanPower.frequencyHz)
        assertEquals(60, japanPower.additionalFrequencyHz)
        assertEquals(FactState.VERIFIED, japanPower.provenance!!.state)
        assertEquals(FactState.ESTIMATED, abw.essentials.power.provenance!!.state)
        // Disputed territories keep PL entry honestly UNKNOWN
        for (key in listOf("ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA", "SOMALILAND", "NORTHERN_CYPRUS", "ESH")) {
            val e = catalogue.byMapKey[key]!!
            assertEquals(EntryOutcome.UNKNOWN, e.essentials.entryRules.first().outcome, "$key disputed entry must be UNKNOWN")
        }
    }
}

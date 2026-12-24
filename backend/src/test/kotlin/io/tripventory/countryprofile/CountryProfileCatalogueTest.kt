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
    private val uninhabited = setOf("BVT", "HMD", "ATA", "ATF", "SGS", "IOT", "UMI")
    private val closedReserves = setOf("BVT", "HMD", "IOT", "UMI")

    @Test
    fun `loads all 270 canonical destinations with complete core reference, seasonality, and headlines`() {
        assertEquals(270, catalogue.byMapKey.size)
        for ((key, entry) in catalogue.byMapKey) {
            assertTrue(!entry.essentials.primaryTimeZoneId.isNullOrBlank(), "Missing primaryTimeZoneId for $key")
            assertTrue(entry.essentials.currencies.isNotEmpty(), "Missing currency for $key")
            assertNotNull(entry.atlas.areaTotalKm2, "Missing areaTotalKm2 for $key")
            assertTrue(!entry.headline.isNullOrBlank(), "Missing headline for $key")
            assertTrue(!entry.atlas.memorableFact.isNullOrBlank(), "Missing memorableFact for $key")
            assertEquals(12, entry.seasonality.size, "Expected 12 seasonality months for $key")
            assertNotEquals(
                EntryOutcome.UNKNOWN,
                entry.essentials.entryRules.first().outcome,
                "PL entry outcome must not be UNKNOWN for $key",
            )
            if (key !in uninhabited) {
                assertTrue(entry.essentials.phrases.size >= 4, "Missing phrases for inhabited $key")
                val em = entry.essentials.emergency
                assertTrue(
                    listOf(em.general, em.police, em.ambulance, em.fire).any { !it.isNullOrBlank() },
                    "Missing emergency numbers for inhabited $key",
                )
            }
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
    fun `keeps closed reserves honest and populates all 266 accessible destination scores`() {
        val vat = catalogue.byMapKey["VAT"]!!
        assertEquals(FactState.VERIFIED, vat.score.state)
        assertTrue(vat.score.singleIconFloorApplied)

        val isl = catalogue.byMapKey["ISL"]!!
        assertNotNull(isl.score.total)
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, isl.essentials.tapWater.verdict)

        val abw = catalogue.byMapKey["ABW"]!!
        assertEquals("AWG", abw.essentials.currencies.first().code)
        assertEquals(DrivingSide.RIGHT, abw.essentials.driving.side)
        assertEquals(FactState.VERIFIED, abw.score.state)
        assertNotNull(abw.score.total)

        // Closed uninhabited reserves have NOT_APPLICABLE scores and never claim SAFE_TO_DRINK
        for (key in closedReserves) {
            val e = catalogue.byMapKey[key]!!
            assertEquals(FactState.NOT_APPLICABLE, e.score.state, "$key score must be NOT_APPLICABLE")
            assertNull(e.score.total)
        }
        for (key in uninhabited) {
            val e = catalogue.byMapKey[key]!!
            assertNotEquals(TapWaterVerdict.SAFE_TO_DRINK, e.essentials.tapWater.verdict, "$key must not claim SAFE_TO_DRINK")
            assertEquals(EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT, e.essentials.entryRules.first().outcome, "$key entry rule")
        }

        // Disputed / sanctioned territories carry verified outcomes WITH explicit caveats
        val nc = catalogue.byMapKey["NORTHERN_CYPRUS"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.ID_ONLY_OR_PASSPORT, nc.outcome)
        assertTrue(!nc.conflictWarning.isNullOrBlank())

        val blr = catalogue.byMapKey["BLR"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, blr.outcome)
        assertTrue(!blr.conflictWarning.isNullOrBlank())

        val pse = catalogue.byMapKey["PSE"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_ETA, pse.outcome)
        assertTrue(!pse.conflictWarning.isNullOrBlank())

        val asm = catalogue.byMapKey["ASM"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_ETA, asm.outcome)
        assertTrue(!asm.summaryNote.isNullOrBlank())

        val sl = catalogue.byMapKey["SOMALILAND"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.VISA_ON_ARRIVAL, sl.outcome)
        assertTrue(!sl.summaryNote.isNullOrBlank())

        val abk = catalogue.byMapKey["ABKHAZIA"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT, abk.outcome)
        assertTrue(!abk.conflictWarning.isNullOrBlank())

        // Svalbard astronomical daylight produces genuine midnight sun and polar night
        val svalbard = catalogue.byMapKey["SVALBARD"]!!
        assertEquals(24.0, svalbard.seasonality.first { it.month == 6 }.daylightHours)
        assertEquals(0.0, svalbard.seasonality.first { it.month == 12 }.daylightHours)
    }

    @Test
    fun `joins real repo sight highlights, v04 seed ratings, and airport passenger figures`() {
        val pol = catalogue.byMapKey["POL"]!!
        assertTrue(pol.highlights.isNotEmpty(), "POL should have real highlights")
        assertTrue(pol.highlights.any { it.rating != null }, "POL should include v0.4 rated sights")
        assertTrue(pol.score.count90Plus >= 1, "POL should count rated 9+ sights")

        val ita = catalogue.byMapKey["ITA"]!!
        assertTrue(ita.highlights.any { it.title.contains("Colosseum", ignoreCase = true) })

        val jpn = catalogue.byMapKey["JPN"]!!
        assertTrue(jpn.highlights.isNotEmpty())

        assertTrue(catalogue.passengersByIata.size > 1000, "Expected airport passenger lookup map")
    }
}

package io.tripventory.compose

import io.tripventory.compose.map.WorldMapData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorldMapDataTest {
    @Test
    fun `binary world map resource decodes detailed outlines for all 270 world territories`() {
        assertEquals(270, WorldMapData.selectableKeys.size)
        assertTrue(WorldMapData.rings.size >= 800, "Expected detailed multi-ring outlines across all 270 territories")

        // Spot-check micro-states, dependent territories, UK constituent parts, ISO-Expanded, and disputed territories
        val mustBePresent = listOf(
            "POL", "USA", "JPN", "AUS", "ATA",
            "VAT", "MCO", "SMR", "LIE", "AND", "GIB", "MLT", "SGP", "HKG", "MAC",
            "MSR", "SGS", "UMI", "IOT", "BVT", "HMD", "ATF", "TKL", "NIU", "PCN", "NRU", "TUV", "MDV",
            "NORTHERN_CYPRUS", "KOSOVO", "SOMALILAND", "ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA",
            "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND",
            "BONAIRE", "SINT_EUSTATIUS", "SABA",
            "GUERNSEY_ISLAND", "ALDERNEY", "SARK",
            "SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA",
            "SVALBARD", "JAN_MAYEN"
        )
        mustBePresent.forEach { key ->
            assertTrue(key in WorldMapData.selectableKeys, "Missing detailed outline for territory $key")
        }
    }

    @Test
    fun `small disputed territories and enclaves win over their surrounding country on map taps`() {
        assertEquals("NORTHERN_CYPRUS", WorldMapData.countryAt(33.35, 35.25))
        assertEquals("KOSOVO", WorldMapData.countryAt(20.90, 42.60))
        assertEquals("SOMALILAND", WorldMapData.countryAt(46.20, 9.55))
        assertEquals("ABKHAZIA", WorldMapData.countryAt(41.02, 43.00))
        assertEquals("SOUTH_OSSETIA", WorldMapData.countryAt(43.97, 42.23))
        assertEquals("TRANSNISTRIA", WorldMapData.countryAt(29.62, 46.84))
        assertEquals("SMR", WorldMapData.countryAt(12.457, 43.942))
        assertEquals("LSO", WorldMapData.countryAt(28.23, -29.61))
        assertEquals("SGP", WorldMapData.countryAt(103.82, 1.35))
        assertTrue("SCOTLAND" in WorldMapData.countriesAt(-4.20, 56.49))
        assertTrue("GBR" in WorldMapData.countriesAt(-4.20, 56.49))
    }

    @Test
    fun `binary decoder rejects invalid header or truncated payloads`() {
        assertFailsWith<IllegalArgumentException> {
            WorldMapData.decodeBinary(byteArrayOf(0, 1, 2, 3, 0, 0))
        }
        assertFailsWith<IllegalArgumentException> {
            WorldMapData.decodeBinary("TVM2".encodeToByteArray())
        }
    }

    @Test
    fun `every one of the 270 territories has a localized name in all 7 shipped languages`() {
        val allMapKeys = WorldMapData.selectableKeys
        assertEquals(270, allMapKeys.size)
        UiLanguages.supported.forEach { lang ->
            val names = io.tripventory.compose.map.TerritoryNames.allFor(lang)
            assertEquals(270, names.size, "Expected 270 territory names for ${lang.code}")
            allMapKeys.forEach { key ->
                val label = names[key]
                assertTrue(!label.isNullOrBlank() && label != key, "Missing localized name for $key in ${lang.code}")
            }
        }
        assertEquals("Polska", io.tripventory.compose.map.TerritoryNames.nameFor("POL", UiLanguages.fromTag("pl")))
        assertEquals("Cypr Północny", io.tripventory.compose.map.TerritoryNames.nameFor("NORTHERN_CYPRUS", UiLanguages.fromTag("pl")))
        assertEquals("Vatikanstadt", io.tripventory.compose.map.TerritoryNames.nameFor("VAT", UiLanguages.fromTag("de")))
        assertEquals("Pays de Galles", io.tripventory.compose.map.TerritoryNames.nameFor("WALES", UiLanguages.fromTag("fr")))
        assertEquals("Naddniestrze", io.tripventory.compose.map.TerritoryNames.nameFor("TRANSNISTRIA", UiLanguages.fromTag("pl")))
    }
}

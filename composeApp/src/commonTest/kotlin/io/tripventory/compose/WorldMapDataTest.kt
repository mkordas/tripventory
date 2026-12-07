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
    }

    @Test
    fun `UK switch draws GB as a single country when off and draws constituent countries separately when on`() {
        val defaultVisibleKeys = WorldMapData.visibleRings(includeUkConstituents = false).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("GBR" in defaultVisibleKeys)
        assertTrue("WALES" !in defaultVisibleKeys)
        assertTrue("SCOTLAND" !in defaultVisibleKeys)
        assertTrue("ENGLAND" !in defaultVisibleKeys)
        assertTrue("NORTHERN_IRELAND" !in defaultVisibleKeys)
        assertEquals("GBR", WorldMapData.countryAt(-3.78, 52.13, includeUkConstituents = false))
        assertEquals("GBR", WorldMapData.countryAt(-4.20, 56.49, includeUkConstituents = false))

        val splitVisibleKeys = WorldMapData.visibleRings(includeUkConstituents = true).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("GBR" !in splitVisibleKeys)
        assertTrue("WALES" in splitVisibleKeys)
        assertTrue("SCOTLAND" in splitVisibleKeys)
        assertTrue("ENGLAND" in splitVisibleKeys)
        assertTrue("NORTHERN_IRELAND" in splitVisibleKeys)
        assertEquals("WALES", WorldMapData.countryAt(-3.78, 52.13, includeUkConstituents = true))
        assertEquals("SCOTLAND", WorldMapData.countryAt(-4.20, 56.49, includeUkConstituents = true))
        assertEquals("ENGLAND", WorldMapData.countryAt(-1.50, 52.50, includeUkConstituents = true))
        assertEquals("NORTHERN_IRELAND", WorldMapData.countryAt(-6.50, 54.60, includeUkConstituents = true))
    }

    @Test
    fun `ISO Expanded switch draws composite entities when off and expanded islands separately when on`() {
        val defaultVisibleKeys = WorldMapData.visibleRings(includeIsoExpanded = false).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("BES" in defaultVisibleKeys && "SJM" in defaultVisibleKeys)
        assertTrue("BONAIRE" !in defaultVisibleKeys && "SVALBARD" !in defaultVisibleKeys)
        assertEquals("SJM", WorldMapData.countryAt(15.60, 78.20, includeIsoExpanded = false))

        val expandedVisibleKeys = WorldMapData.visibleRings(includeIsoExpanded = true).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("BES" !in expandedVisibleKeys && "SJM" !in expandedVisibleKeys)
        assertTrue("BONAIRE" in expandedVisibleKeys && "SVALBARD" in expandedVisibleKeys && "JAN_MAYEN" in expandedVisibleKeys)
        assertEquals("SVALBARD", WorldMapData.countryAt(15.60, 78.20, includeIsoExpanded = true))
    }

    @Test
    fun `ISO Expanded groups split only the chosen composite entities`() {
        val keys = WorldMapData.visibleRings(expandedGroups = setOf("SJ")).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("SJM" !in keys && "SVALBARD" in keys && "JAN_MAYEN" in keys)
        assertTrue("BES" in keys && "BONAIRE" !in keys && "GGY" in keys && "SHN" in keys)
        assertEquals("SVALBARD", WorldMapData.countryAt(15.60, 78.20, expandedGroups = setOf("SJ")))
        assertEquals(setOf("BQ", "SH"), WorldMapData.isoExpandedGroups(setOf("ISO_EXPANDED_BQ", "ISO_EXPANDED_SH", "UN_MEMBER_STATE")))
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

    @Test
    fun `Robinson projection round-trips coordinates accurately and rejects points outside globe`() {
        val samples = listOf(
            21.0122 to 52.2297,   // Warsaw
            -3.78 to 52.13,       // Wales
            -74.006 to 40.7128,   // New York
            139.6917 to 35.6895,  // Tokyo
            151.2093 to -33.8688, // Sydney
            0.0 to 0.0,           // Null Island
            15.60 to 78.20        // Svalbard
        )
        samples.forEach { (lon, lat) ->
            val (nx, ny) = io.tripventory.compose.map.WorldMapProjection.project(lon, lat)
            val inverted = io.tripventory.compose.map.WorldMapProjection.unproject(nx, ny)
            assertTrue(inverted != null, "Expected ($lon, $lat) to unproject inside globe")
            assertTrue(kotlin.math.abs(inverted.first - lon) < 0.01, "Longitude mismatch for ($lon, $lat): ${inverted.first}")
            assertTrue(kotlin.math.abs(inverted.second - lat) < 0.01, "Latitude mismatch for ($lon, $lat): ${inverted.second}")
        }
        // Top-left corner outside the curved Robinson globe must return null
        assertEquals(null, io.tripventory.compose.map.WorldMapProjection.unproject(0.02f, 0.03f))
    }

    @Test
    fun `optional visit date parser supports unknown, year, month, and exact day`() {
        val unknown = io.tripventory.compose.map.OptionalVisitDateParser.parse("", "", "")
        assertEquals(io.tripventory.compose.map.ParsedOptionalVisitDate("UNKNOWN", null, null), unknown)

        val yearOnly = io.tripventory.compose.map.OptionalVisitDateParser.parse("2019", "", "")
        assertEquals(io.tripventory.compose.map.ParsedOptionalVisitDate("YEAR", "2019-01-01", "2019-12-31"), yearOnly)

        val leapMonth = io.tripventory.compose.map.OptionalVisitDateParser.parse("2024", "2", "")
        assertEquals(io.tripventory.compose.map.ParsedOptionalVisitDate("MONTH", "2024-02-01", "2024-02-29"), leapMonth)

        val nonLeapMonth = io.tripventory.compose.map.OptionalVisitDateParser.parse("2023", "2", "")
        assertEquals(io.tripventory.compose.map.ParsedOptionalVisitDate("MONTH", "2023-02-01", "2023-02-28"), nonLeapMonth)

        val exactDay = io.tripventory.compose.map.OptionalVisitDateParser.parse("2024", "7", "5")
        assertEquals(io.tripventory.compose.map.ParsedOptionalVisitDate("EXACT_DAY", "2024-07-05", "2024-07-05"), exactDay)

        // Invalid combinations must return null
        assertEquals(null, io.tripventory.compose.map.OptionalVisitDateParser.parse("", "5", ""))
        assertEquals(null, io.tripventory.compose.map.OptionalVisitDateParser.parse("2024", "", "5"))
        assertEquals(null, io.tripventory.compose.map.OptionalVisitDateParser.parse("2023", "2", "29"))
        assertEquals(null, io.tripventory.compose.map.OptionalVisitDateParser.parse("2024", "13", ""))
        assertEquals(null, io.tripventory.compose.map.OptionalVisitDateParser.parse("202", "", ""))
    }

    @Test
    fun `disputed overlays are hidden when disputed and de facto categories are off, while Kosovo stays selectable`() {
        val hiddenKeys = WorldMapData.visibleRings(includeDisputedOverlays = false).mapTo(hashSetOf()) { it.countryKey }
        assertTrue("NORTHERN_CYPRUS" !in hiddenKeys)
        assertTrue("TRANSNISTRIA" !in hiddenKeys)
        assertTrue("ABKHAZIA" !in hiddenKeys)
        assertTrue("SOUTH_OSSETIA" !in hiddenKeys)
        assertTrue("SOMALILAND" !in hiddenKeys)
        assertTrue("ESH" !in hiddenKeys)
        // Kosovo and separate territories like St Barthélemy remain selectable to record visits
        assertTrue("KOSOVO" in hiddenKeys && "BLM" in hiddenKeys && "MAF" in hiddenKeys)
        assertEquals("KOSOVO", WorldMapData.countryAt(20.90, 42.60, includeDisputedOverlays = false))

        // With disputed overlays OFF, taps inside overlapping regions resolve to the surrounding state
        assertEquals("MDA", WorldMapData.countryAt(29.62, 46.84, includeDisputedOverlays = false))
        assertEquals("GEO", WorldMapData.countryAt(41.02, 43.00, includeDisputedOverlays = false))
        assertEquals("GEO", WorldMapData.countryAt(43.97, 42.23, includeDisputedOverlays = false))
    }
}

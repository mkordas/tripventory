package io.tripventory.compose

import androidx.compose.ui.geometry.Offset
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.nearbyIsland
import io.tripventory.compose.map.WorldMapData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WorldMapDataTest {
    @Test
    fun `Antarctica reaches the bottom and taps invert across the polar cap`() {
        val bottom = WorldMapData.rings.filter { it.countryKey == "ATA" }.minOf { it.minLat }
        assertEquals(1f, WorldMapProjection.project(0.0, bottom.toDouble()).second)
        for (lat in listOf(-60.0, -72.0, -85.0, -90.0)) {
            val (x, y) = WorldMapProjection.project(30.0, lat)
            val (lon, latitude) = checkNotNull(WorldMapProjection.unproject(x, y))
            assertEquals(lat, latitude, 0.0001)
            assertEquals(30.0, lon, 0.0001)
        }
    }

    @Test
    fun `a phone tap just off the Falklands selects the islands but distant water stays empty`() {
        val (x, y) = WorldMapProjection.project(-59.0, -51.7)
        val tap = Offset(x * 360f + 4f, y * 183f)
        assertEquals("FLK", nearbyIsland(WorldMapData.rings, tap, 360f, 183f, 9f))
        val (oceanX, oceanY) = WorldMapProjection.project(-130.0, 0.0)
        assertEquals(null, nearbyIsland(WorldMapData.rings, Offset(oceanX * 360f, oceanY * 183f), 360f, 183f, 9f))
    }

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
    fun `map hits keep overlay priority and the underlying country after bounding checks`() {
        assertEquals(listOf("SMR", "ITA"), WorldMapData.countriesAt(12.457, 43.942))
        assertEquals(listOf("NORTHERN_CYPRUS"), WorldMapData.countriesAt(33.35, 35.25))
        assertTrue(WorldMapData.countriesAt(33.35, 35.25, includeDisputedOverlays = false).isEmpty())
        assertTrue(WorldMapData.countriesAt(-135.0, -20.0).isEmpty())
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
    fun `offline place picker uses bundled country labels in every locale without losing uncertain places`() {
        val expected = mapOf("en" to "Vatican City", "pl" to "Watykan", "de" to "Vatikanstadt",
            "es" to "Ciudad del Vaticano", "fr" to "État de la Cité du Vatican", "it" to "Città del Vaticano", "pt" to "Cidade do Vaticano")
        val city = io.tripventory.shared.api.PlaceSnapshotEntryDto("fixture-city", "CITY", "Vatican City", "Vatican City", "VAT", localizedNames = mapOf("pl" to "Watykan"))
        UiLanguages.supported.forEach { locale ->
            val names = io.tripventory.compose.map.TerritoryNames.allFor(locale)
            val result = city.toLocalizedPlaceDto(locale.code, names)
            assertEquals(expected.getValue(locale.code), result.countryName)
            assertEquals(if (locale.code == "pl") "Watykan" else "Vatican City", result.name)
        }
        val multi = city.copy(entityType = "ATTRACTION", countryIso3 = null, countryName = "Brazil, Argentina",
            explore = io.tripventory.shared.api.ExploreMetadata(prominence = 1, countryIso3s = listOf("BRA", "ARG")))
        val names = io.tripventory.compose.map.TerritoryNames.allFor(UiLanguages.fromTag("pl"))
        assertEquals("Brazylia, Argentyna", multi.toLocalizedPlaceDto("pl", names).countryName)
        assertEquals("Brazil, Argentina", multi.toLocalizedPlaceDto("pl", mapOf("BRA" to "Brazylia")).countryName)
        assertEquals("Vatican City", city.copy(countryIso3 = "ZZZ").toLocalizedPlaceDto("pl", names).countryName)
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

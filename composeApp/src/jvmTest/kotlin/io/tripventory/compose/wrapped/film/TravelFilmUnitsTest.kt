package io.tripventory.compose.wrapped.film

import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TravelFilmUnitsTest {
    private val units = runBlocking { TerritoryNames.ensureLoaded("en"); TravelFilmUnits(WorldMapData.ensureLoaded()) }
    private fun at(key: String?, lat: Double?, lon: Double?) = units.name(TravelFilmPoint("Place", "Country", key, "flag", null, lat, lon))

    @Test
    fun everyPlaceBelongsToTheSmallestKnownTerritory() {
        val expected = listOf(
            Triple("BES", 12.131 to -68.269, "BONAIRE"), Triple("BES", 17.645 to -63.220, "SABA"), Triple("BES", 17.496 to -62.979, "SINT_EUSTATIUS"),
            Triple("GBR", 51.470 to -0.454, "ENGLAND"), Triple("GBR", 55.872 to -4.433, "SCOTLAND"), Triple("GBR", 51.397 to -3.343, "WALES"),
            Triple("GBR", 54.658 to -6.216, "NORTHERN_IRELAND"), Triple("GBR", 60.430 to -1.296, "SCOTLAND"),
            Triple("GGY", 49.435 to -2.602, "GUERNSEY_ISLAND"), Triple("GGY", 49.706 to -2.215, "ALDERNEY"),
            Triple("SHN", -15.957 to -5.645, "SAINT_HELENA_ISLAND"), Triple("SHN", -7.970 to -14.394, "ASCENSION_ISLAND"),
            Triple("SJM", 78.246 to 15.466, "SVALBARD"), Triple("SJM", 70.961 to -8.576, "JAN_MAYEN"),
            Triple("CYP", 35.155 to 33.496, "NORTHERN_CYPRUS"), Triple("SOM", 9.518 to 44.089, "SOMALILAND"), Triple("SRB", 42.573 to 21.036, "KOSOVO"),
            Triple("GEO", 42.858 to 41.128, "ABKHAZIA"), Triple("GEO", 42.226 to 43.970, "SOUTH_OSSETIA"), Triple("MDA", 46.840 to 29.630, "TRANSNISTRIA"),
        )
        for ((parent, place, key) in expected) {
            val named = at(parent, place.first, place.second)
            assertEquals(key, named.countryKey)
            assertEquals(TerritoryNames.nameFor(key, io.tripventory.compose.UiLanguages.fromTag("en")), named.country)
            assertNotNull(assertNotNull(named.flag(), key).artwork, "$key has a flag of its own")
        }
    }

    @Test
    fun otherPlacesStayAsTheyAre() {
        for ((key, lat, lon) in listOf(Triple("CYP", 34.875, 33.625), Triple("GEO", 41.669, 44.955), Triple("MDA", 46.928, 28.931), Triple("SOM", 2.014, 45.305), Triple("NLD", 52.31, 4.76)))
            assertEquals(key, at(key, lat, lon).countryKey)
        assertEquals("GBR", at("GBR", null, null).countryKey)
        assertNull(at(null, 51.47, -0.454).countryKey)
        assertEquals("GBR", TravelFilmUnits(emptyList()).name(TravelFilmPoint(countryKey = "GBR", latitude = 51.47, longitude = -0.454)).countryKey)
    }
}

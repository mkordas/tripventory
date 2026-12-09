package io.tripventory.countries.application

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TravelSafetyRatingsTest {
    @Test
    fun everyKeyNamesAKnownCountry() {
        val unknown = TravelSafetyRatings.keys() - TouristArrivals.keys()
        assertTrue(unknown.isEmpty(), "Safety rating without a country: $unknown")
    }

    @Test
    fun tiersSpanTheWholeScaleAndFallBackToTheDefault() {
        assertEquals(1, TravelSafetyRatings.of("IS", null))
        assertEquals(7, TravelSafetyRatings.of("AF", null))
        assertEquals(2, TravelSafetyRatings.of("ZZ", null))
        assertEquals((1..7).toSet(), (TravelSafetyRatings.keys().map { TravelSafetyRatings.of(it, null) } + 2).toSet())
    }
}

class TerritorySovereignsTest {
    @Test
    fun everyDependentTerritoryHasACountryItDependsOn() {
        val dependent = Regex("""(?m)^dependent\.iso2=(.*)$""")
            .find(String(TerritorySovereignsTest::class.java.classLoader.getResourceAsStream("catalogue/country-classifications.properties")!!.readBytes()))!!
            .groupValues[1].split(',').map(String::trim).filter(String::isNotEmpty).toSet()
        val missing = dependent - TerritorySovereigns.all().keys
        assertTrue(missing.isEmpty(), "Dependent territories without a country: $missing")
        assertEquals("FR", TerritorySovereigns.of("PF"))
        assertEquals("US", TerritorySovereigns.of("as"))
    }
}

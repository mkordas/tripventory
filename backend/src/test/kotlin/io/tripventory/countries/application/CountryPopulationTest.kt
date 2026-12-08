package io.tripventory.countries.application

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryPopulationTest {
    @Test
    fun everyCountryWithATouristEstimateHasAPopulation() {
        assertEquals(TouristArrivals.keys(), CountryPopulation.keys())
    }

    @Test
    fun figuresAreSane() {
        assertTrue(CountryPopulation.of("CN", null)!! > 1_000_000_000)
        assertTrue(CountryPopulation.of("IN", null)!! > 1_000_000_000)
        assertTrue(CountryPopulation.of("VA", null)!! < 2_000)
        assertEquals(0L, CountryPopulation.of("BV", null))
        assertNull(CountryPopulation.of(null, "ATLANTIS"))
        assertTrue(CountryPopulation.of(null, "ALDERNEY")!! < CountryPopulation.of(null, "GUERNSEY_ISLAND")!!)
    }
}

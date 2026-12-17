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
    @Test
    fun populationExcludesTemporaryResearchAndMilitaryStaff() {
        listOf("AQ", "GS", "IO", "TF", "UM").forEach {
            assertEquals(0L, CountryPopulation.of(it, null), it)
        }
    }

    @Test
    fun caribbeanNetherlandsPopulationMatchesTheThreeIslandCounts() {
        val total = listOf("BONAIRE", "SINT_EUSTATIUS", "SABA").sumOf {
            checkNotNull(CountryPopulation.of("BQ", it))
        }
        assertEquals(33_229L, total)
        assertEquals(total, CountryPopulation.of("BQ", null))
        assertEquals(37_333_000L, CountryPopulation.of("PL", null))
    }
    @Test
    fun currentWorldBankPopulationSnapshotUsesMatchedIsoCodes() {
        assertEquals(1_463_865_525L, CountryPopulation.of("IN", null))
        assertEquals(1_406_585_000L, CountryPopulation.of("CN", null))
        assertEquals(341_784_857L, CountryPopulation.of("US", null))
        assertEquals(17_663L, CountryPopulation.of("PW", null))
        assertEquals(12_025L, CountryPopulation.of("NR", null))
    }
    @Test
    fun ukPopulationMatchesConstituentCountriesInSameRelease() {
        val total = listOf("ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND").sumOf {
            checkNotNull(CountryPopulation.of("GB", it))
        }
        assertEquals(69_483_900L, total)
        assertEquals(total, CountryPopulation.of("GB", null))
        assertEquals(323_153L, CountryPopulation.of("YT", null))
        assertEquals(23_299_132L, CountryPopulation.of("TW", null))
    }
    @Test
    fun svalbardJanMayenAggregateExcludesRotatingJanMayenStaff() {
        assertEquals(2_933L, CountryPopulation.of("SJ", "SVALBARD"))
        assertEquals(0L, CountryPopulation.of("SJ", "JAN_MAYEN"))
        assertEquals(2_933L, CountryPopulation.of("SJ", null))
        assertEquals(882L, CountryPopulation.of("VA", null))
    }
}

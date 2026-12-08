package io.tripventory.countries.application

import io.tripventory.shared.domain.CountryRarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TouristArrivalsTest {
    private val isoCodes: List<String> =
        Regex("\"isoAlpha2\"\\s*:\\s*\"([A-Z]{2})\"").findAll(
            String(checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/iso-territories.json")).readBytes(), Charsets.UTF_8)
        ).map { it.groupValues[1] }.toList()

    @Test
    fun theCatalogueListsAllIsoTerritories() = assertEquals(249, isoCodes.size)

    @Test
    fun everyIsoTerritoryHasAnEstimate() {
        val missing = isoCodes.filter { TouristArrivals.of(it, null) == null }
        assertTrue(missing.isEmpty(), "No tourist-arrivals estimate for $missing")
    }

    @Test
    fun curatedTerritoriesAreFoundByMapKeyAndUnknownKeysAreNull() {
        assertNotNull(TouristArrivals.of(null, "KOSOVO"))
        assertNotNull(TouristArrivals.of(null, "TRANSNISTRIA"))
        assertEquals(TouristArrivals.of("FR", "FRA"), TouristArrivals.of("fr", null))
        assertNull(TouristArrivals.of(null, "ATLANTIS"))
    }

    @Test
    fun theRarestAndMostCommonCountriesLandInTheExpectedTiers() {
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(TouristArrivals.of("TV", null)))
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(TouristArrivals.of(null, "SOUTH_OSSETIA")))
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(TouristArrivals.of("KP", null)))
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(TouristArrivals.of("FM", null)))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(TouristArrivals.of("MP", null)))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(TouristArrivals.of("PW", null)))
        assertEquals(CountryRarity.COMMON, CountryRarity.of(TouristArrivals.of("FR", null)))
    }

    @Test
    fun everyRarityTierIsUsed() {
        val tiers = (isoCodes.mapNotNull { TouristArrivals.of(it, null) }).mapNotNull { CountryRarity.of(it) }.toSet()
        assertEquals(CountryRarity.entries.toSet(), tiers)
    }
}

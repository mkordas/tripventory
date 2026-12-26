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
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(TouristArrivals.of("KP", null)))
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(TouristArrivals.of("FM", null)))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(TouristArrivals.of("MP", null)))
        assertEquals(CountryRarity.COMMON, CountryRarity.of(TouristArrivals.of("FR", null)))
    }

    @Test
    fun countriesVisitedMostlyForFamilyWorkOrPilgrimageAreNotCommonTouristDestinations() {
        // Iran and Kyrgyzstan have millions of arrivals, but mostly pilgrims, relatives, traders and shoppers.
        listOf("IR", "KG").forEach { assertEquals(CountryRarity.RARE, CountryRarity.of(TouristArrivals.of(it, null)), it) }
        assertTrue(TouristArrivals.of("IR", null)!! < 1_000_000)
    }

    @Test
    fun everyLeisureShareLineNamesAKnownCountry() {
        val unknown = TouristArrivals.shareKeys() - TouristArrivals.keys()
        assertTrue(unknown.isEmpty(), "Leisure share without arrivals: $unknown")
    }

    @Test
    fun everyRarityTierIsUsed() {
        val tiers = (isoCodes.mapNotNull { TouristArrivals.of(it, null) }).mapNotNull { CountryRarity.of(it) }.toSet()
        assertEquals(CountryRarity.entries.toSet(), tiers)
    }
    @Test
    fun reviewedRawArrivalsStillUseTheExistingLeisureSharePolicy() {
        assertEquals(96_770_515L * 85 / 100, TouristArrivals.of("ES", null))
        assertEquals(21_400_000L * 40 / 100, TouristArrivals.of("PL", null))
    }

    @Test
    fun furtherReviewed2025RawArrivalsRetainEditorialLeisureShares() {
        assertEquals(209_376L * 90 / 100, TouristArrivals.of("BT", null))
        assertEquals(4_534_073L * 65 / 100, TouristArrivals.of("CY", null))
        assertEquals(5_569_752L * 85 / 100, TouristArrivals.of("KH", null))
        assertEquals(1_162_365L * 65 / 100, TouristArrivals.of("NP", null))
        assertEquals(398_841L * 90 / 100, TouristArrivals.of("SC", null))
        assertEquals(2_294_495L * 90 / 100, TouristArrivals.of("TZ", null))
        assertEquals(1_642_215L * 40 / 100, TouristArrivals.of("UG", null))
    }

    @Test
    fun correctedEuropeanOvernightEstimatesDoNotOutrankRemoteIslandDestinations() {
        assertEquals(286_226L * 35 / 100, TouristArrivals.of("MD", null))
        assertEquals(116_466L * 65 / 100, TouristArrivals.of("LI", null))
        assertEquals(123_087L * 65 / 100, TouristArrivals.of("SM", null))
        assertEquals(463_092L * 15 / 100, TouristArrivals.of(null, "KOSOVO"))
        val palau = assertNotNull(TouristArrivals.of("PW", null))
        listOf("MD", "LI", "SM").forEach { assertTrue(assertNotNull(TouristArrivals.of(it, null)) > palau, it) }
        assertTrue(assertNotNull(TouristArrivals.of(null, "KOSOVO")) > palau)
    }
}

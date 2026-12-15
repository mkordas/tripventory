package io.tripventory.compose

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverviewRarestFindsTest {
    @Test
    fun historicAirportDoesNotShowOldTrafficAsCurrent() {
        val find = RarestFindDto("historic", RarestFindKind.AIRPORT, "Historic airport", RarityTier.MYTHIC,
            vaulted = true, annualVolume = 100000L, airportExplanation = "VAULTED_HISTORIC")
        listOf("en", "pl").forEach { locale ->
            val strings = UiStrings(UiLanguages.fromTag(locale))
            val evidence = rarityEvidence(find, strings)
            assertEquals(1, evidence.size)
            assertEquals(strings.text("airport.rarity.explain.VAULTED_HISTORIC"), evidence.single())
            assertTrue(!evidence.single().any { it.isDigit() }, "Historic traffic must not appear as current: $locale")
        }
    }

    @Test
    fun accessibilityIncludesCountryEvidence() {
        val find = RarestFindDto("sight", RarestFindKind.SIGHT, "Site", RarityTier.EPIC,
            countryRarity = RarityTier.LEGENDARY, hubDistanceKm = 500)
        val evidence = rarityEvidence(find, UiStrings(UiLanguages.fromTag("en")))
        assertEquals(2, evidence.size)
        assertTrue(evidence.first().contains("Legendary", ignoreCase = true))
    }

    @Test
    fun sightEvidenceUsesLocalizedFactsInsteadOfRawEnglishReasons() {
        val find = RarestFindDto("sight", RarestFindKind.SIGHT, "Site", RarityTier.EPIC,
            hubDistanceKm = 500, elevationMeters = 3600, roadlessIsland = true)
        val evidence = rarityEvidence(find, UiStrings(UiLanguages.fromTag("pl")))
        assertEquals(3, evidence.size)
        assertTrue(evidence[0].contains("lotniska"))
        assertTrue(evidence[1].contains("m n.p.m."))
        assertTrue(evidence[2].contains("Wyspa"))
    }
}

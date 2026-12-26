package io.tripventory.compose

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverviewRarestFindsTest {
    @Test
    fun airportShowsOnlyCountryAlongsideBadgeEvenWithTrafficAndExplanation() {
        val find = RarestFindDto("airport", RarestFindKind.AIRPORT, "Test airport", RarityTier.EPIC,
            annualVolume = 32000L, volumeYear = 2025, airportCountryName = "Niderlandy",
            airportExplanation = "HUB_CAPPED_EXTREMITY_PROMOTED")
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        assertEquals("Niderlandy", airportCountryLabel(find))
        assertTrue(rarityEvidence(find, strings).isEmpty())
        val historic = find.copy(vaulted = true, airportExplanation = "VAULTED_HISTORIC")
        assertEquals("Niderlandy", airportCountryLabel(historic))
        assertTrue(rarityEvidence(historic, strings).isEmpty())
        assertEquals(null, airportCountryLabel(find.copy(airportCountryName = null)))
        assertEquals(null, airportCountryLabel(find.copy(airportCountryName = "  ")))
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

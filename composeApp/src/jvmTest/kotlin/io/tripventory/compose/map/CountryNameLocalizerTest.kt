package io.tripventory.compose.map

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.OfflineMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountryNameLocalizerTest {
    @Test
    fun catalogueNamesAreTranslatedInEveryLanguage() = runTest {
        UiLanguages.supported.forEach { language ->
            val localize = countryNameLocalizer(language)
            assertEquals(TerritoryNames.nameFor("BES", language), localize("Bonaire, Saint Eustatius and Saba"), language.code)
            assertEquals(TerritoryNames.nameFor("POL", language), localize("Poland"), language.code)
            assertEquals("Test country", localize("Test country"))
        }
        val polish = countryNameLocalizer(UiLanguages.fromTag("pl"))
        assertEquals("Argentyna · Holandia", polish("Argentina · The Netherlands"))
    }

    @Test
    fun everyAliasPointsAtANamedTerritory() = runTest {
        TerritoryNames.ensureLoaded("en")
        val keys = TerritoryNames.allFor(UiLanguages.fromTag("en")).keys
        assertTrue(CountryNameAliases.load().values.all { it in keys })
    }

    @Test
    fun cachedSightLabelsAreLocalizedAcrossLocaleChangesWithoutGuessing() = runTest {
        val english = countryNameLocalizer(UiLanguages.fromTag("en"), cachedSourceMayBeLocalized = true)
        assertEquals("Germany", english("Niemcy"))
        assertEquals("Caribbean Netherlands", english("Niderlandy Karaibskie"))
        assertEquals("Wyspa Świętej Heleny", english("Wyspa Świętej Heleny"))
        assertEquals("Germany · Poland", english("Niemcy · Polska"))
        val german = countryNameLocalizer(UiLanguages.fromTag("de"), cachedSourceMayBeLocalized = true)
        assertEquals(TerritoryNames.nameFor("BES", UiLanguages.fromTag("de")), german("Niderlandy Karaibskie"))
    }

    @Test
    fun previouslyLoadedPacksRemainUsableWhenDisconnected() = runTest {
        val prior = OfflineMode.disconnected.value
        try {
            OfflineMode.disconnected.value = false
            countryNameLocalizer(UiLanguages.fromTag("en"), cachedSourceMayBeLocalized = true)
            OfflineMode.disconnected.value = true
            val localize = countryNameLocalizer(UiLanguages.fromTag("en"), cachedSourceMayBeLocalized = true)
            assertEquals("Germany", localize("Niemcy"))
            assertEquals("Wyspa Świętej Heleny", localize("Wyspa Świętej Heleny"))
            assertEquals("Unknown synthetic territory", localize("Unknown synthetic territory"))
        } finally {
            OfflineMode.disconnected.value = prior
        }
    }

    @Test
    fun ambiguousNamesKeepNoIdentityRatherThanLastWins() {
        assertEquals(mapOf("unique" to "A"), unambiguousCountryKeys(listOf("Unique" to "A", "UNIQUE" to "A", "Same" to "A", "same" to "B")))
    }

}

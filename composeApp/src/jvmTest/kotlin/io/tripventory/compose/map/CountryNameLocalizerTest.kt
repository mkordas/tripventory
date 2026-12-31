package io.tripventory.compose.map

import io.tripventory.compose.UiLanguages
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
}

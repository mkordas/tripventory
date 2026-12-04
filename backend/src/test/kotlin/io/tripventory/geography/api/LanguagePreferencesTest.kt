package io.tripventory.geography.api

import kotlin.test.Test
import kotlin.test.assertEquals

class LanguagePreferencesTest {
    @Test
    fun `uses the highest quality language preference`() {
        assertEquals(
            LanguagePreferences("pl-pl", "pl"),
            LanguagePreferences.fromAcceptLanguage("en-US;q=0.8, pl-PL;q=1.0, de;q=0.7")
        )
    }

    @Test
    fun `normalizes underscores and falls back to English`() {
        assertEquals(LanguagePreferences("pt-br", "pt"), LanguagePreferences.fromAcceptLanguage("pt_BR"))
        assertEquals(LanguagePreferences("en", "en"), LanguagePreferences.fromAcceptLanguage("*;q=1, invalid_tag"))
    }

    @Test
    fun `does not let an invalid quality value outrank valid entries`() {
        assertEquals(
            LanguagePreferences("fr", "fr"),
            LanguagePreferences.fromAcceptLanguage("fr;q=0.8, es;q=2.0, de;q=NaN")
        )
    }
}

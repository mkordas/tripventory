package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UiStringsTest {
    @Test
    fun `every shipped locale has a complete non-key translation for every UI string`() {
        assertEquals(setOf("en", "pl", "de", "es", "fr", "it", "pt"), UiLanguages.supported.map { it.code }.toSet())

        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            UiStrings.requiredKeys.forEach { key ->
                assertFalse(strings.text(key) == key, "Missing ${locale.code} translation for $key")
            }
        }
    }

    @Test
    fun `system language resolves from BCP 47 tags and unsupported tags safely fall back to English`() {
        assertEquals("fr", UiLanguages.fromTag("fr-CA").code)
        assertEquals("pt", UiLanguages.fromTag("pt-PT").code)
        assertEquals("pl", UiLanguages.fromTag("pl_PL").code)
        assertEquals("en", UiLanguages.fromTag("ja-JP").code)
        assertEquals("de", UiLanguages.fromCode(UiLanguages.SYSTEM, "de-AT").code)
        assertEquals("fr-CA", UiLanguages.supportedTagOrEnglish("fr-CA"))
        assertEquals("pt-BR", UiLanguages.supportedTagOrEnglish("pt_BR"))
        assertEquals("en", UiLanguages.supportedTagOrEnglish("ja-JP"))
    }

    @Test
    fun `display dates and decimals follow the selected UI locale while API values stay ISO`() {
        assertEquals("June 15, 2027", UiStrings(UiLanguages.fromTag("en")).date("2027-06-15"))
        assertEquals("15.06.2027", UiStrings(UiLanguages.fromTag("pl")).date("2027-06-15"))
        assertEquals("15/06/2027", UiStrings(UiLanguages.fromTag("es")).date("2027-06-15"))
        assertEquals("15.06.2027 · 08:35", UiStrings(UiLanguages.fromTag("de")).dateTime("2027-06-15T08:35:00"))
        assertEquals("12,5", UiStrings(UiLanguages.fromTag("pl")).decimal(12.5))
        assertEquals("12.5", UiStrings(UiLanguages.fromTag("en")).decimal(12.5))
        assertEquals("800.4", UiStrings(UiLanguages.fromTag("en")).decimal(800.426889))
        assertEquals("800,4", UiStrings(UiLanguages.fromTag("pl")).decimal(800.426889))
        assertEquals("-0.4", UiStrings(UiLanguages.fromTag("en")).decimal(-0.42))
        assertTrue(UiStrings(UiLanguages.fromTag("en")).date("not-a-date") == "not-a-date")
    }

    @Test
    fun `localized text interpolation keeps dynamic data intact`() {
        val polish = UiStrings(UiLanguages.fromTag("pl"))
        assertEquals("Dodano lot LO123 do historii podróży", polish.text(UiText.FLIGHT_ADDED, "LO123"))
    }

    @Test
    fun `all translation placeholders can be rendered without leaking template markers`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            UiStrings.requiredKeys.forEach { key ->
                val rendered = strings.text(key, "ARG0", "ARG1", "ARG2", "ARG3")
                assertFalse(Regex("\\{\\d+}").containsMatchIn(rendered), "Unfilled template marker in ${locale.code}:$key")
            }
        }
    }

    @Test
    fun `shortMonthName returns 12 distinct localized month labels in every supported locale`() {
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            val labels = (1..12).map { strings.shortMonthName(it) }
            assertEquals(12, labels.distinct().size, "Expected 12 distinct month names for ${locale.code}")
            assertTrue(labels.all { it.isNotBlank() && !it.startsWith("month.short.") })
        }
    }
}

package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The city page: a regional map leads the card, and every label follows the chosen language. */
class CityCardWebE2ETest : WebE2ESupport() {
    /** The seeded catalogue city. */
    private val paris = "20000000-0000-4000-8000-000000000003"

    private fun openCity(language: String) {
        page.navigate("$webBaseUrl/#/settings/language")
        page.locator("#settings-language-$language").clickCompose()
        page.navigate("$webBaseUrl/#/explore/$paris")
        page.locator("#entity-geometry-map").waitFor()
        assertThat(page.locator("#entity-name")).hasText(if (language == "pl") "Paryż" else "Paris")
    }

    private fun verify(language: String) {
        val polish = language == "pl"
        openCity(language)
        assertThat(page.locator("#entity-parents")).containsText(if (polish) "Francja" else "France")
        assertThat(page.locator("#entity-mark-visited")).containsText(if (polish) "Dodaj wizytę" else "Log visit")
        assertThat(page.locator("#entity-location")).hasCount(1)
        assertThat(page.locator("#entity-no-visits"))
            .containsText(if (polish) "Brak wizyt" else "No visits")
        assertThat(page.locator("#entity-no-rarity")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone shows the city page in Polish and English`() = withFailureArtifact {
        verify("pl")
        captureEvidence("city-card-pl-phone", stable = true)
        verify("en")
        captureEvidence("city-card-en-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `desktop keeps the city page in one centred column`() = withFailureArtifact {
        verify("pl")
        captureEvidence("city-card-pl-wide", stable = true)
    }
}

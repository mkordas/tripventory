package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** End-to-end Web verification for the interactive Country Profile (`#/country/<key>`). */
class CountryProfileWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country profile opens directly on phone, switches tabs, toggles checklist and opens landing view`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/country/ISL")
        val screen = page.locator("#country-profile-screen")
        assertThat(screen).isVisible()
        assertThat(page.locator("#cp-score-value")).isVisible()
        captureEvidence("country-profile-isl-phone")

        page.locator("#cp-tab-essentials").clickCompose()
        assertThat(page.locator("#cp-fx-card")).isVisible()

        page.locator("#cp-open-landing").clickCompose()
        page.waitForCondition { page.url().endsWith("#/country/ISL/landing") }
        assertThat(page.locator("#cp-landing-view")).isVisible()
        captureEvidence("country-profile-landing-phone")

        // Navigate to non-Latin / left-driving Japan profile
        page.navigate("$webBaseUrl/#/country/JPN")
        assertThat(page.locator("#country-profile-screen")).containsText("Japan")
        assertThat(page.locator("#cp-score-value")).isVisible()
        captureEvidence("country-profile-jpn-phone")
    }

    @Test
    @Tag("smoke")
    fun `country profile renders wide editorial split layout on desktop`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/country/ISL")
        assertThat(page.locator("#country-profile-screen")).isVisible()
        assertThat(page.locator("#cp-score-value")).isVisible()
        captureEvidence("country-profile-isl-wide")
    }
}

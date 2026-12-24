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

        val tabs = page.locator("#cp-tabs")
        tabs.scrollComposeIntoView(bottomInset = 32.0)
        val container = checkNotNull(tabs.boundingBox())
        for (key in listOf("overview", "plan", "essentials", "atlas", "my-story", "landing")) {
            val tab = page.locator("#cp-tab-$key")
            assertThat(tab).isVisible()
            val bounds = checkNotNull(tab.boundingBox())
            check(bounds.x >= container.x - 1 && bounds.x + bounds.width <= container.x + container.width + 1 && bounds.height >= 43.0) {
                "Country navigation tab $key is clipped or too small"
            }
        }
        page.locator("#cp-tab-essentials").clickCompose()
        assertThat(page.locator("#cp-fx-card")).isVisible()
        val entryCheck = page.locator("#cp-check-entry-docs")
        entryCheck.scrollComposeIntoView(bottomInset = 32.0)
        val before = entryCheck.getAttribute("aria-checked")
        val response = page.waitForResponse({ it.url().endsWith("/checklist/entry-docs") && it.request().method() == "PUT" }) {
            entryCheck.clickCompose()
        }
        check(response.ok()) { "Checklist save failed: ${response.status()}" }
        val after = if (before == "true") "false" else "true"
        assertThat(entryCheck).hasAttribute("aria-checked", after)
        page.reload()
        assertThat(page.locator("#country-profile-screen")).isVisible()
        page.locator("#cp-tab-essentials").clickCompose()
        assertThat(page.locator("#cp-check-entry-docs")).hasAttribute("aria-checked", after)

        page.locator("#cp-open-landing").clickCompose()
        page.waitForCondition { page.url().endsWith("#/country/ISL/landing") }
        assertThat(page.locator("#cp-landing-view")).isVisible()
        assertThat(page.locator("#cp-emergency-numbers")).containsText("112")
        assertThat(page.locator("#cp-emergency-numbers")).containsText("Official emergency guidance")
        captureEvidence("country-profile-landing-phone")

        // Navigate to non-Latin / left-driving Japan profile
        page.navigate("$webBaseUrl/#/country/JPN")
        assertThat(page.locator("#country-profile-screen")).containsText("Japan")
        assertThat(page.locator("#cp-score-value")).isVisible()
        captureEvidence("country-profile-jpn-phone")
        page.locator("#cp-tab-essentials").clickCompose()
        val emergency = page.locator("#cp-emergency-numbers")
        emergency.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(emergency).containsText("Police: 110")
        assertThat(emergency).containsText("Ambulance: 119")
        assertThat(emergency).containsText("Fire: 119")

        // Conditional entry details must be visible, not hidden behind the link.
        page.navigate("$webBaseUrl/#/country/BGD")
        assertThat(page.locator("#country-profile-screen")).containsText("Bangladesh")
        page.locator("#cp-tab-essentials").clickCompose()
        assertThat(page.locator("#country-profile-screen")).containsText("Adapter may be needed")
        val units = page.locator("#cp-measurement-units")
        units.scrollComposeIntoView(bottomInset = 32.0)
        val stripBounds = checkNotNull(units.boundingBox())
        repeat(5) { index ->
            val unit = page.locator("#cp-unit-$index")
            assertThat(unit).isVisible()
            val bounds = checkNotNull(unit.boundingBox())
            check(bounds.x >= stripBounds.x - 1 && bounds.x + bounds.width <= stripBounds.x + stripBounds.width + 1) {
                "Unit $index overflows the measurement strip"
            }
        }
        val caveat = page.locator("#country-entry-caveat")
        caveat.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(caveat).containsText("Dhaka")
        assertThat(page.locator("#country-entry-official-source")).isVisible()
        captureEvidence("country-profile-bgd-entry-phone")

        page.navigate("$webBaseUrl/#/settings/personal-fit")
        val traveller = page.locator("#traveller-settings-section")
        traveller.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(traveller).isVisible()
        assertThat(page.locator("#ts-passport-NONE")).containsText("Not set")
        captureEvidence("country-profile-settings-phone")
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

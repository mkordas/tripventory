package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The Achievements root, captured at phone and wide sizes for the screenshot registry. */
class AchievementsRootWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `achievements root shows its page on a phone`() = withFailureArtifact {
        openLoadedAchievements()
        captureEvidence("achievements-phone")
        verifyAirlineCabinet()
    }

    @Test
    @Tag("smoke")
    fun `achievements root shows its page on a wide screen`() = withFailureArtifact {
        openLoadedAchievements()
        captureEvidence("achievements-wide")
        verifyAirlineCabinet()
    }

    private fun verifyAirlineCabinet() {
        val cabinet = page.locator("#trophy-cabinet")
        val airlineDomain = cabinet.locator("#cabinet-domain-airlines")
        airlineDomain.clickComposeInMainList()
        assertThat(airlineDomain).hasAttribute("aria-selected", "true")
        val passport = cabinet.locator("#trophy-airline_passport-common")
        passport.scrollComposeInMainList()
        assertThat(passport).isVisible()
        assertThat(cabinet.locator("#trophy-flight_timeline-common")).hasCount(0)
    }

    private fun openLoadedAchievements() {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/achievements") },
            { page.navigate("$webBaseUrl/#/achievements") }
        )
        check(response.ok()) { "Achievements API returned HTTP ${response.status()}" }
        val root = page.locator("#achievements-page")
        root.locator("#achievements-tp").waitFor()
        val wrapped = root.locator("#achievements-banner #wrapped-open")
        assertThat(wrapped).isVisible()
        assertThat(wrapped).containsText("Create Travel Wrapped")
        assertThat(root).containsText("Trophy Points")
    }
}

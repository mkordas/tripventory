package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import java.util.regex.Pattern
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AirportLocalTimeWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `airport profile shows the airport local clock on desktop`() = withFailureArtifact {
        openAirportAndCheckClock()
        captureEvidence("airport-local-time-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport profile shows the airport local clock on phone`() = withFailureArtifact {
        openAirportAndCheckClock()
        captureEvidence("airport-local-time-phone")
    }

    private fun openAirportAndCheckClock() {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickComposeInMainList()
        page.locator("#flight-history-header").waitFor()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()

        val clock = page.locator("#airport-local-time")
        clock.scrollComposeInMainList()
        assertThat(clock).hasText(Pattern.compile("Local time: (?:[01][0-9]|2[0-3]):[0-5][0-9] · UTC[+]0[12]:00"))
        assertThat(page.locator("#airport-profile-identity")).containsText("Europe/Warsaw")
    }
}

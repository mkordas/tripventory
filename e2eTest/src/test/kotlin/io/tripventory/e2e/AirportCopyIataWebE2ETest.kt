package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class AirportCopyIataWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `copy puts the public IATA code on the clipboard, not the ICAO code`() {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            page.navigate("$webBaseUrl/#/flights")
            page.locator("#flight-airport-tools").clickComposeInMainList()
            page.locator("#flight-history-header").waitFor()
            page.locator("#airport-search").scrollComposeInMainList()
            page.fillCompose("Search airports", "EPKK")
            page.locator("#airport-result-KRK").clickComposeInMainList()

            val copy = page.locator("#airport-copy-iata")
            assertThat(copy).hasText("Copy IATA code")
            copy.clickComposeInMainList()
            assertThat(copy).hasText("IATA code copied")
            assertEquals("KRK", page.evaluate("() => navigator.clipboard.readText()"))
            captureEvidence("airport-copy-iata-wide")
        }
    }
}

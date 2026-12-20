package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.AriaRole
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
            val profile = page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
                { page.locator("#airport-result-KRK").clickComposeInMainList() },
            )
            kotlin.test.assertTrue(profile.ok(), "Airport profile must load successfully for the IATA result")
            assertThat(page.locator("#airport-passport-header")).containsText("Kraków")

            val copy = page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("Copy IATA code").setExact(true))
            assertThat(copy).isVisible()
            page.evaluate("() => navigator.clipboard.writeText('unchanged')")
            page.evaluate("""
                () => Object.defineProperty(navigator.clipboard, 'writeText', {
                    configurable: true,
                    value: () => Promise.reject(new DOMException('Denied', 'NotAllowedError'))
                })
            """.trimIndent())
            copy.clickComposeInMainList()
            val retry = page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("Couldn’t copy IATA code").setExact(true))
            assertThat(retry).isVisible()
            assertEquals("unchanged", page.evaluate("() => navigator.clipboard.readText()"))
            page.evaluate("() => { delete navigator.clipboard.writeText; }")
            retry.clickComposeInMainList()
            assertThat(page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("IATA code copied").setExact(true))).isVisible()
            assertEquals("KRK", page.evaluate("() => navigator.clipboard.readText()"))
            captureEvidence("airport-copy-iata-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `copy control stays readable in the airport passport on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickComposeInMainList()
        page.locator("#flight-history-header").waitFor()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        val copy = page.locator("#airport-copy-iata")
        copy.scrollComposeInMainList()
        assertThat(copy).hasText("Copy IATA code")
        captureEvidence("airport-copy-iata-phone")
    }
}

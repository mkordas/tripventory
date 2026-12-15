package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.regex.Pattern

class LogbookWebE2ETest : WebE2ESupport() {
    private fun seedHistory() {
        val today = LocalDate.now(ZoneId.of("Europe/Warsaw"))
        val anniversary = today.minusYears(4)
        seedManualFlight("LH1363", "KRK", "FRA", "${anniversary}T08:00", "${anniversary}T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "${anniversary.plusDays(2)}T12:00", "${anniversary.plusDays(2)}T13:40")
    }

    @Test
    @Tag("smoke")
    fun `real history and anniversary endpoints render on the logbook`() = withFailureArtifact {
        seedHistory()
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val rows = page.locator("[id='logbook-entry']")
        assertThat(rows).hasCount(2)
        val row = rows.first()
        assertThat(row).containsText("LH1364")
        page.locator("#logbook-on-this-day-entry").first().waitFor()
        assertEquals(2, page.locator("[id='logbook-entry']").count())
        captureResponsiveEvidence("logbook-wide-dark", "logbook-phone-dark", page.locator("#logbook-back"))
        page.locator("#logbook-wrap-toggle").clickCompose()
        page.locator("#logbook-wrap-range").waitFor()
        page.locator("#logbook-wrap-toggle").clickCompose()
        page.locator("#logbook-wrap-range").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        row.clickCompose()
        assertThat(page.locator("#flight-detail-number")).hasText("LH1364")
    }

    @Test
    @Tag("smoke")
    fun `one retry recovers both history regions after a shared failure`() = withFailureArtifact {
        seedHistory()
        val endpoints = Pattern.compile(".*/api/v1/logbook(?:/on-this-day)?(?:\\?.*)?$")
        page.route(endpoints) { route ->
            route.fulfill(Route.FulfillOptions().setStatus(503).setContentType("application/json").setBody("{}"))
        }
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val retry = page.locator("#error-banner-retry")
        retry.waitFor()
        page.waitForCondition({ serverErrorResponses.any { it.contains("/logbook/on-this-day") } })
        assertThat(page.locator("#logbook-on-this-day-retry")).hasCount(0)
        if (evidenceRequested("logbook-error-phone-dark")) {
            page.setViewportSize(390, 844)
            retry.scrollComposeIntoView()
            captureEvidence("logbook-error-phone-dark")
        }
        page.unroute(endpoints)
        // The only deliberately injected failures are the logbook requests above.
        serverErrorResponses.removeAll { it.contains("/api/v1/logbook") && it.startsWith("503 ") }
        consoleErrors.removeAll { it.contains("503") }
        retry.clickCompose()
        page.locator("[id='logbook-entry']").first().waitFor()
        page.locator("#logbook-on-this-day-entry").first().waitFor()
        assertThat(page.locator("#error-banner-retry")).hasCount(0)
    }
}

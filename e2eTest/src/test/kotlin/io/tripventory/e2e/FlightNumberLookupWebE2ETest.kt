package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FlightNumberLookupWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `one-digit flight number opens number lookup on desktop`() = withFailureArtifact {
        val result = checkOneDigitNumber(" BA 1 ", "BA1")
        if (evidenceRequested("flight-number-one-digit-wide")) {
            result.scrollComposeInMainList()
            captureEvidence("flight-number-one-digit-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `one-digit flight number opens number lookup on phone`() = withFailureArtifact {
        val result = checkOneDigitNumber("u2 7", "U27")
        if (evidenceRequested("flight-number-one-digit-phone")) {
            result.scrollComposeInMainList()
            captureEvidence("flight-number-one-digit-phone")
        }
    }

    private fun checkOneDigitNumber(input: String, expected: String): Locator {
        // Exercise the real UI and request without consulting a schedule provider or saving a flight.
        page.route("**/api/v1/flights/search-by-number") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("[]"))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        val destination = page.locator("#destination-airport-field")
        page.fillCompose("Origin airport", "KRK")
        assertThat(destination).isVisible()
        page.fillCompose("Origin airport", "123")
        assertThat(destination).isVisible()
        page.fillCompose("Origin airport", input)
        page.getByText("No destination needed", Page.GetByTextOptions().setExact(false)).waitFor()
        assertThat(destination).hasCount(0)

        val request = page.waitForRequest({ it.url().endsWith("/api/v1/flights/search-by-number") }) {
            page.selectDate("departure-date-field", "2027-06-15")
        }
        assertEquals("POST", request.method())
        val wire = requireNotNull(request.postData())
        assertTrue(Regex("\"flightNumber\"\\s*:\\s*\"$expected\"").containsMatchIn(wire))
        assertTrue(Regex("\"departureDate\"\\s*:\\s*\"2027-06-15\"").containsMatchIn(wire))
        val noMatches = page.getByText("No matching flights found. Try another date or route.")
        assertThat(noMatches).isVisible()
        return noMatches
    }
}

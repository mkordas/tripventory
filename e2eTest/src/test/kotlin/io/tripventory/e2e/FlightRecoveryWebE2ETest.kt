package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Screenshots and interaction checks for recovery states, not just loaded lists. */
class FlightRecoveryWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `partial phone history keeps saved flights readable and recovers after retry`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        allowExpectedConflictConsoleError = true
        var unavailable = true
        page.route("**/api/v1/flights/date-only") { route ->
            if (unavailable) route.problem("The date-only history could not be loaded.") else route.resume()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("History may be incomplete").waitFor()
        page.locator("[id^='flight-item-']").first().waitFor()
        assertEquals("—", page.locator("#flight-history-total").textContent()?.trim())
        captureEvidence("flight-history-partial-phone")

        unavailable = false
        page.locator("#flight-history-retry").clickCompose()
        page.locator("#flight-history-availability").waitFor(hidden())
        assertEquals("1", page.locator("#flight-history-total").textContent()?.trim())
        page.locator("[id^='flight-item-']").first().waitFor()
    }

    @Test
    @Tag("smoke")
    fun `unavailable wide history is not shown as an empty history`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        var unavailable = true
        for (endpoint in listOf("flights", "flights/date-only")) {
            page.route("**/api/v1/$endpoint") { route ->
                if (unavailable && route.request().method() == "GET") {
                    route.problem("The flight history could not be loaded.")
                } else route.resume()
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("Flight history unavailable").waitFor()
        assertEquals("—", page.locator("#flight-history-total").textContent()?.trim())
        assertEquals(0, page.locator("#flight-history-empty").count())
        captureEvidence("flight-history-unavailable-wide")

        unavailable = false
        page.locator("#flight-history-retry").clickCompose()
        page.locator("#flight-history-empty").waitFor()
        assertEquals("0", page.locator("#flight-history-total").textContent()?.trim())
    }

    @Test
    @Tag("smoke")
    fun `wide CSV preview retry keeps the original input and support code`() = withFailureArtifact {
        val requests = openFailedImport("csv", "date,flight_number,origin,destination")
        captureEvidence("flight-csv-retry-wide")
        retryImport("csv", requests)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone ICS preview retry shows the support code and keeps the original input`() = withFailureArtifact {
        val requests = openFailedImport("ics", "BEGIN:VCALENDAR")
        captureEvidence("flight-ics-retry-phone")
        retryImport("ics", requests)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone flight country stay exposes a support code and recovers after retry`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        var unavailable = true
        page.route("**/api/v1/flights/*/country-stay") { route ->
            if (unavailable) route.problem("The country visit could not be loaded.") else route.resume()
        }
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("[id^='flight-item-']").first().clickComposeInMainList()
        page.locator("#flight-detail-number").waitFor()
        val support = page.locator("#error-banner-support-code")
        val viewport = requireNotNull(page.viewportSize())
        // Detail panels are lazy; reveal the support code before anchoring the capture.
        page.mouse().move(viewport.width - 10.0, viewport.height / 2.0)
        for (step in 1..12) {
            if (support.count() > 0) break
            page.mouse().wheel(0.0, viewport.height * 0.35)
            try {
                support.waitFor(Locator.WaitForOptions().setTimeout(600.0))
                break
            } catch (_: TimeoutError) {
                // Scroll until the lazy country panel participates in the viewport.
            }
        }
        page.locator("#screen-state-retry").scrollComposeIntoView(bottomInset = 90.0)
        assertTrue(support.textContent().orEmpty().contains("TEST-RECOVERY"))
        captureEvidence("flight-stay-retry-phone")

        unavailable = false
        page.locator("#screen-state-retry-action").clickComposeInMainList()
        page.locator("#flight-detail-stay-counted").waitFor()
    }

    private fun openFailedImport(kind: String, input: String): List<String> {
        allowExpectedConflictConsoleError = true
        val requests = mutableListOf<String>()
        page.route("**/api/v1/imports/flights/$kind/preview") { route ->
            requests += requireNotNull(route.request().postData())
            if (requests.size == 1) {
                route.problem("The flight import preview could not be loaded.")
            } else {
                route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                    .setBody("""{"batchId":"preview-recovery-test","status":"PREVIEWED","rows":[]}"""))
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-import").clickComposeInMainList()
        page.locator("#flight-import-tab-$kind").clickComposeInMainList()
        page.fillCompose("Flight import", input, testTagOverride = "flight-$kind-input")
        page.locator("#flight-$kind-preview").clickComposeInMainList()
        val support = page.locator("#error-banner-support-code")
        support.waitFor()
        page.locator("#screen-state-retry").scrollComposeIntoView(bottomInset = 90.0)
        assertTrue(support.textContent().orEmpty().contains("TEST-RECOVERY"))
        return requests
    }

    private fun retryImport(kind: String, requests: List<String>) {
        page.locator("#flight-$kind-retry").clickComposeInMainList()
        page.locator("#flight-$kind-new").waitFor()
        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1], "Retry must reuse the exact preview request")
        page.locator("#flight-$kind-retry").waitFor(hidden())
    }

    private fun Route.problem(detail: String) {
        fulfill(Route.FulfillOptions().setStatus(409).setContentType("application/problem+json")
            .setBody("""{"title":"Data conflict","status":409,"detail":"$detail","requestId":"TEST-RECOVERY"}"""))
    }

    private fun hidden() = Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
}

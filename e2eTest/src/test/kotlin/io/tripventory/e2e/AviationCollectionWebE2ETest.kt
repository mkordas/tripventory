package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AviationCollectionWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `browse the full catalogue and inspect a Dreamliner`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        page.locator("#aircraft-filter-all").clickComposeInMainList()
        // The inline clear button (×) renders inside the collection-search testTag,
        // so textContent() is "B78×" rather than exactly "B78".
        val search = page.locator("#collection-search")
        for (attempt in 1..3) {
            if (search.textContent().orEmpty().contains("B78")) break
            search.clickComposeInMainList()
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            page.keyboard().insertText("B78")
            val synced = runCatching {
                assertThat(search).containsText(
                    "B78",
                    com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(3000.0)
                )
            }.isSuccess
            if (synced) break
        }
        assertThat(search).containsText("B78")
        val item = page.locator("#aircraft-card-B788")
        item.waitFor()
        captureResponsiveEvidence("aviation-fleet-wide", "aviation-fleet-phone", item, phoneBottomInset = 100.0)
        item.clickComposeInMainList()
        val hero = page.locator("#aircraft-passport-hero")
        hero.waitFor()
        assertThat(page.locator("#aircraft-passport-screen")).isVisible()
        captureResponsiveEvidence("aviation-passport-wide", "aviation-passport-phone", hero, phoneBottomInset = 100.0)
        page.locator("#aircraft-passport-back").clickComposeInMainList()
        assertThat(item).isVisible()
    }
    @Test
    @Tag("smoke")
    fun `a historical refusal hides previously earned aircraft collection and passport`() = withFailureArtifact {
        seedManualFlight("LO3901", "KRK", "CDG", "2025-06-14T08:15", "2025-06-14T10:45")
        // Only enrich the real seeded response, as the manual endpoint does
        // not accept aircraft metadata. Confirm actual earned aircraft before refusal.
        page.route("**/api/v1/flights") { route ->
            if (route.request().method() != "GET") route.resume() else {
                val response = route.fetch()
                check(response.ok())
                val history = com.google.gson.JsonParser.parseString(response.text()).asJsonArray
                val row = history.map { it.asJsonObject }.single { it.getAsJsonObject("flight").get("flightNumber").asString == "LO3901" }
                row.getAsJsonObject("flight").addProperty("aircraftTypeCode", "B788")
                row.addProperty("actualAircraftRegistration", "SYNTH-TAIL")
                route.fulfill(Route.FulfillOptions().setResponse(response).setBody(history.toString()))
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        val earned = page.locator("#aircraft-card-B788")
        assertThat(earned).containsText("Flights: 1")
        assertThat(page.locator("#flights-collection-empty")).hasCount(0)
        earned.clickComposeInMainList(minimumStableMillis = 350L)
        val earnedHero = page.locator("#aircraft-passport-hero")
        assertThat(earnedHero).containsText("Collected")
        assertThat(page.locator("#aircraft-passport-personal")).containsText("SYNTH-TAIL")
        page.locator("#aircraft-passport-back").clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().substringAfter('#').startsWith("/flights/collection") }
        assertThat(earned).containsText("Flights: 1")
        var refused = 0
        page.route("**/api/v1/flights/date-only") { route ->
            if (route.request().method() != "GET") route.resume() else {
                refused++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        page.reload()
        page.waitForCondition { refused > 0 }
        val collection = page.locator("#flights-collection-screen")
        assertThat(collection.locator("#aviation-history-unavailable")).hasText("History unavailable")
        assertThat(collection.locator("#collection-tab-aircraft")).hasCount(0)
        assertThat(collection.locator("#collection-summary-hero")).hasCount(0)
        assertThat(page.locator("#flights-collection-empty")).hasCount(0)
        page.navigate("$webBaseUrl/#/flights/aircraft/B788")
        val passport = page.locator("#aircraft-passport-screen")
        assertThat(passport.locator("#aviation-history-unavailable")).hasText("History unavailable")
        assertThat(passport.locator("#aircraft-passport-hero")).hasCount(0)
        assertThat(passport.locator("#aircraft-passport-personal")).hasCount(0)
        assertThat(page.getByText("SYNTH-TAIL")).hasCount(0)
    }
}

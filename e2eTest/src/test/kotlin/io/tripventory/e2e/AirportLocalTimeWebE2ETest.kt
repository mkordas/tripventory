package io.tripventory.e2e

import com.microsoft.playwright.Route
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

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport profile without a clock or weather omits the empty strip`() = withFailureArtifact {
        var weatherRequested = false
        hideKrakowTimeZone()
        page.route("https://api.open-meteo.com/v1/forecast?**") { route ->
            weatherRequested = true
            route.fulfill(Route.FulfillOptions().setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*")).setBody("""{"current":{}}"""))
        }
        openKrakowAirportPassport()
        assertThat(page.locator("#airport-passport-header")).isVisible()
        page.waitForCondition { weatherRequested }
        val header = page.locator("#airport-passport-header")
        val details = page.locator("#airport-passport-details-toggle")
        assertThat(details).isVisible()
        details.scrollComposeInMainList()
        // The absence assertion alone could capture the search field while the
        // actual Passport is below the phone's input and navigation dock.
        val viewport = checkNotNull(page.viewportSize())
        page.waitForCondition {
            val top = header.boundingBox()
            val bottom = details.boundingBox()
            top != null && bottom != null && top.y >= 0.0 &&
                bottom.y + bottom.height <= viewport.height - 80.0
        }
        assertThat(page.locator("#airport-passport-strip")).hasCount(0)
        captureEvidence("airport-passport-no-weather-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport profile without a clock shows verified weather on its own`() = withFailureArtifact {
        hideKrakowTimeZone()
        page.route("https://api.open-meteo.com/v1/forecast?**") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        openKrakowAirportPassport()
        val weather = page.locator("#airport-passport-weather")
        assertThat(weather).containsText("12")
        assertThat(page.locator("#airport-passport-strip")).isVisible()
        assertThat(page.locator("#airport-local-time")).hasCount(0)
    }

    private fun hideKrakowTimeZone() {
        page.route("**/api/v1/airports/KRK") { route ->
            // Preserve the real response's canonical ID, coordinates and follow-on API calls.
            // Change only the time-zone field this edge case needs to exercise.
            val response = route.fetch()
            check(response.ok()) { "The real airport fixture must load before removing its time zone" }
            val profile = response.text()
            val krakowZone = Regex("(\"timeZoneId\"\\s*:\\s*)\"Europe/Warsaw\"")
            check(krakowZone.findAll(profile).count() == 1) { "Expected exactly one Kraków time zone" }
            val noZone = krakowZone.replace(profile) { match -> match.groupValues[1] + "null" }
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(noZone))
        }
    }

    private fun openKrakowAirportPassport() {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickComposeInMainList()
        page.locator("#flight-history-header").waitFor()
        val search = page.waitForResponse(
            { it.request().method() == "GET" && it.url().contains("/api/v1/airports/directory?") &&
                it.url().substringAfter('?').split('&').contains("query=EPKK") },
            { page.fillCompose("Search airports", "EPKK", inMainList = true) },
        )
        check(search.ok()) { "Airport directory search must succeed for EPKK" }
        val result = page.locator("#airport-result-KRK")
        assertThat(result).isVisible()
        // Wait for the settled row and real profile request, not just a transient accessibility node.
        val profile = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
            { result.clickComposeInMainList(minimumStableMillis = 350L) },
        )
        check(profile.ok()) { "Kraków passport must load successfully" }
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
    }

    private fun openAirportAndCheckClock() {
        openKrakowAirportPassport()

        val clock = page.locator("#airport-local-time")
        clock.scrollComposeInMainList()
        assertThat(clock).containsText("Local time")
        val timePattern = "(?:[01][0-9]|2[0-3]):[0-5][0-9]"
        assertThat(clock.locator("#airport-local-time-value")).hasText(Pattern.compile("^" + timePattern + "$"))
        val detailsToggle = page.locator("#airport-passport-details-toggle")
        detailsToggle.scrollComposeInMainList()
        detailsToggle.clickComposeInMainList()
        val details = page.locator("#airport-passport-details")
        assertThat(details).containsText("Europe/Warsaw")
        assertThat(details.locator("#airport-local-time-details"))
            .hasText(Pattern.compile("^UTC[+]0[12]:00$"))
    }
}

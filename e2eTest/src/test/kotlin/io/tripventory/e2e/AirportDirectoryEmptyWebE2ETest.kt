package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Request
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AirportDirectoryEmptyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("mobile")
    fun `offline directory opens an unseen airport and refreshes it on reconnect`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        // This form is only composed once the verified snapshot is available.
        page.locator("#offline-capture").scrollComposeInMainList()
        page.locator("#manual-flight-form").waitFor()
        page.locator("#airport-search").scrollComposeInMainList()
        page.context().setOffline(true)
        try {
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            page.fillCompose("Search airports", "EPKK")
            page.locator("#airport-result-KRK").clickComposeInMainList()
            val header = page.locator("#airport-passport-header")
            assertThat(header).containsText("Kraków John Paul II International Airport")
            assertThat(page.locator("#airport-board-toggle")).hasCount(0)
            val profile = page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
                { page.context().setOffline(false) },
            )
            assertTrue(profile.ok())
            assertThat(page.locator("#offline-mode")).hasCount(0)
            assertThat(header).containsText("Kraków John Paul II International Airport")
        } finally {
            page.context().setOffline(false)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `public airport response cannot restore denied private airport history`() = withFailureArtifact {
        seedManualFlight("LO9998", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        fun openKrakow(): com.microsoft.playwright.Response {
            page.evaluate("location.hash='#/flights'")
            if (page.locator("#airport-search").count() == 0) page.openAirportTools()
            if (page.locator("#airport-passport-header").count() > 0) {
                page.locator("#airport-search-clear").clickComposeInMainList()
            }
            page.locator("#airport-search").scrollComposeInMainList()
            page.fillCompose("Search airports", "EPKK")
            return page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
                { page.locator("#airport-result-KRK").clickComposeInMainList() },
            )
        }
        page.navigate("$webBaseUrl/#/flights")
        val initial = openKrakow()
        assertTrue(initial.ok())
        val airportId = JsonParser.parseString(initial.text()).asJsonObject.getAsJsonObject("airport").get("geoEntityId").asString
        assertThat(page.locator("#airport-passport-visit-takeoff")).isVisible()
        val path = "/api/v1/entities/$airportId"
        page.route("**$path") { route ->
            if (route.request().method() == "GET") {
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/json").setBody("{}"))
            } else route.resume()
        }
        val denied = page.waitForResponse({ it.url().substringBefore('?').endsWith(path) && it.status() == 403 }) {
            page.evaluate("location.hash='#/explore/$airportId'")
        }
        assertFalse(denied.ok())
        assertThat(page.locator("#entity-page")).isVisible()
        assertThat(page.locator("#airport-passport-visits")).hasCount(0)

        // Same physical airport, different endpoint: public success must not clear the private entity denial.
        val publicProfile = openKrakow()
        assertTrue(publicProfile.ok())
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
        assertThat(page.locator("#airport-passport-visits")).hasCount(0)
        assertThat(page.locator("#airport-connections")).hasCount(0)

        page.unroute("**$path")
        val restored = page.waitForResponse({ it.url().substringBefore('?').endsWith(path) && it.status() == 200 }) {
            page.evaluate("location.hash='#/explore/$airportId'")
        }
        assertTrue(restored.ok())
        assertThat(page.locator("#entity-page")).isVisible()
        assertTrue(openKrakow().ok())
        assertThat(page.locator("#airport-passport-visit-takeoff")).isVisible()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `empty airport search gives guidance and another query can find Krakow`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        page.locator("#airport-search").scrollComposeInMainList()
        val empty = page.locator("#airport-search-empty")
        assertThat(empty).hasCount(0)
        page.fillCompose("Search airports", "ZZZNOTANAIRPORT2167")
        assertThat(empty).hasText("No airports found. Try an airport code or city name.")
        if (evidenceRequested("airport-directory-empty-phone")) {
            empty.scrollComposeInMainList()
            captureEvidence("airport-directory-empty-phone")
        }
        page.locator("#airport-search-clear").clickComposeInMainList()
        assertThat(empty).hasCount(0)
        assertThat(page.locator("#airport-search-clear")).hasCount(0)
        page.keyboard().insertText("EPKK")
        assertThat(page.locator("#airport-result-KRK")).isVisible()
        assertThat(empty).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `clearing during the airport profile request leaves no stale error`() = withFailureArtifact {
        var heldProfileRequest: Request? = null
        var profileCancelled = false
        // Keep the real browser request pending; don't force a failure from the test.
        val profilePath = "/api/v1/airports/KRK"
        page.onRequestFailed { request ->
            if (request === heldProfileRequest) {
                profileCancelled = request.failure() in setOf("net::ERR_ABORTED", "Load request cancelled", "NS_BINDING_ABORTED")
            }
        }
        page.route("**$profilePath") { route ->
            if (route.request().method() == "GET" && heldProfileRequest == null) heldProfileRequest = route.request()
            else route.resume()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()

        val loading = page.getByText("Loading airport information…")
        assertThat(loading).isVisible()
        page.waitForCondition { heldProfileRequest != null }
        assertFalse(profileCancelled, "The selected profile request must still be held before Clear")
        page.locator("#airport-search-clear").clickComposeInMainList()

        page.waitForCondition { profileCancelled }
        assertThat(loading).hasCount(0)
        assertThat(page.getByText("Could not load airport information.")).hasCount(0)
        assertThat(page.locator("#airport-search-clear")).hasCount(0)
    }
}

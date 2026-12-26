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
    @Tag("smoke")
    @Tag("mobile")
    fun `offline directory opens an unseen airport and refreshes it on reconnect`() = withFailureArtifact {
        try {
            val audit = openUnseenAirportOffline()
            captureEvidence("airport-offline-phone", stable = true)
            refreshAirportOnReconnect(audit)
            captureEvidence("airport-reconnected-phone", stable = true)
        } finally { page.context().setOffline(false) }
    }

    @Test
    @Tag("smoke")
    fun `desktop airport opens offline and refreshes on reconnect`() = withFailureArtifact {
        try {
            val audit = openUnseenAirportOffline()
            captureEvidence("airport-offline-wide", stable = true)
            refreshAirportOnReconnect(audit)
            captureEvidence("airport-reconnected-wide", stable = true)
        } finally { page.context().setOffline(false) }
    }

    private fun frameAirportHeader() {
        val header = page.locator("#airport-passport-header")
        val navigation = page.locator("#main-bottom-navigation")
        header.scrollComposeInMainList(browserBottomInset = if (navigation.isVisible) 96.0 else 10.0)
        val frame = requireNotNull(header.boundingBox())
        val bottom = if (navigation.isVisible) requireNotNull(navigation.boundingBox()).y else requireNotNull(page.viewportSize()).height.toDouble()
        assertTrue(frame.y >= 0 && frame.y + frame.height <= bottom, "Airport identity must fit above navigation")
    }

    private fun openUnseenAirportOffline(): OfflineReadAudit {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        // This form is only composed once the verified snapshot is available (card can exceed phone height).
        page.locator("#offline-capture").scrollComposeIntoView(bottomInset = 96.0)
        page.locator("#manual-flight-form").waitFor()
        page.locator("#airport-search").scrollComposeInMainList()
        val audit = OfflineReadAudit()
        page.onRequest { request ->
            if (audit.active && request.method() == "GET" && request.url().substringBefore('?').let {
                    it.endsWith("/api/v1/airports/KRK") || it.endsWith("/api/v1/airports/KRK/knowledge")
                }) audit.reads++
        }
        page.context().setOffline(true)
        assertThat(page.locator("#offline-mode")).containsText("You're offline")
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków John Paul II International Airport")
        assertThat(page.locator("#airport-board-toggle,#airport-passport-weather")).hasCount(0)
        assertThat(page.getByText("Could not load airport information.")).hasCount(0)
        assertTrue(audit.reads == 0, "An unseen offline airport must not attempt a live profile or knowledge request")
        frameAirportHeader()
        return audit
    }

    private fun refreshAirportOnReconnect(audit: OfflineReadAudit) {
        assertTrue(audit.reads == 0, "Offline profile must remain local until reconnect")
        audit.active = false
        // Knowledge is requested only after the actual matching online profile has been accepted.
        lateinit var profile: com.microsoft.playwright.Response
        val knowledge = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK/knowledge") }) {
            profile = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") }) {
                page.context().setOffline(false)
            }
        }
        assertTrue(profile.ok())
        assertTrue(knowledge.ok())
        assertThat(page.locator("#offline-mode")).hasCount(0)
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków John Paul II International Airport")
        frameAirportHeader()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `public airport response cannot restore denied private airport history`() = withFailureArtifact {
        try {
            val airportId = beginPrivateHistoryDenial()
            captureEvidence("airport-history-denied-phone", stable = true)
            val audit = openDeniedAirportOffline(airportId)
            captureEvidence("airport-history-offline-denied-phone", stable = true)
            reconnectStillDenied(airportId, audit)
            restorePrivateHistory(airportId)
            captureEvidence("airport-history-restored-phone", stable = true)
        } finally { page.context().setOffline(false) }
    }

    @Test
    @Tag("smoke")
    fun `desktop public airport cannot restore denied private history`() = withFailureArtifact {
        try {
            val airportId = beginPrivateHistoryDenial()
            captureEvidence("airport-history-denied-wide", stable = true)
            val audit = openDeniedAirportOffline(airportId)
            captureEvidence("airport-history-offline-denied-wide", stable = true)
            reconnectStillDenied(airportId, audit)
            restorePrivateHistory(airportId)
            captureEvidence("airport-history-restored-wide", stable = true)
        } finally { page.context().setOffline(false) }
    }

    private fun openKrakow(): com.microsoft.playwright.Response {
        page.evaluate("location.hash='#/flights'")
        page.waitForReadyFlightHistory()
        val tools = page.locator("#flight-airport-tools")
        if (tools.innerText().contains("Airport tools")) page.openAirportTools()
        val clear = page.locator("#airport-search-clear")
        if (clear.isVisible) clear.clickComposeInMainList()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        lateinit var response: com.microsoft.playwright.Response
        val knowledge = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK/knowledge") }) {
            response = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") }) {
                page.locator("#airport-result-KRK").clickComposeInMainList()
            }
        }
        assertTrue(knowledge.ok())
        return response
    }

    private fun beginPrivateHistoryDenial(): String {
        seedManualFlight("LO9998", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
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
        assertThat(page.locator("#entity-page #screen-state-retry")).isVisible()
        assertThat(page.locator("#airport-passport-visits")).hasCount(0)

        // Same physical airport, different endpoint: public success must not clear the private entity denial.
        val publicProfile = openKrakow()
        assertTrue(publicProfile.ok())
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
        assertThat(page.locator("#airport-passport-visits,#airport-connections")).hasCount(0)
        frameAirportHeader()
        return airportId
    }

    private class OfflineReadAudit(var reads: Int = 0, var active: Boolean = true)

    private fun openDeniedAirportOffline(airportId: String): OfflineReadAudit {
        val path = "/api/v1/entities/$airportId"
        val audit = OfflineReadAudit()
        page.onRequest { request ->
            if (audit.active && request.method() == "GET" && request.url().substringBefore('?').let {
                    it.endsWith(path) || it.endsWith("/api/v1/airports/KRK") || it.endsWith("/api/v1/airports/KRK/knowledge") ||
                        it.endsWith("/api/v1/explore/state")
                }) audit.reads++
        }
        page.context().setOffline(true)
        assertThat(page.locator("#offline-mode")).containsText("You're offline")
        page.locator("#airport-search-clear").clickComposeInMainList()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
        assertThat(page.locator("#airport-passport-visits,#airport-connections,#airport-board-toggle")).hasCount(0)
        frameAirportHeader()
        return audit
    }

    private fun reconnectStillDenied(airportId: String, audit: OfflineReadAudit) {
        val path = "/api/v1/entities/$airportId"
        page.evaluate("location.hash='#/explore/$airportId'")
        val shell = page.locator("#entity-page")
        assertThat(shell).containsText(java.util.regex.Pattern.compile("Kraków|Connect to the internet to load these details[.]"))
        assertThat(shell.locator("#screen-state-retry")).hasCount(0)
        assertThat(shell.locator("#entity-name,#airport-passport-visits")).hasCount(0)
        assertTrue(audit.reads == 0, "Denied private history must not be fetched while offline")
        audit.active = false
        val stillDenied = page.waitForResponse({ it.url().substringBefore('?').endsWith(path) && it.status() == 403 }) {
            page.context().setOffline(false)
        }
        assertFalse(stillDenied.ok())
        assertThat(page.locator("#offline-mode")).hasCount(0)
        assertThat(page.locator("#entity-page #screen-state-retry")).isVisible()
        assertThat(page.locator("#airport-passport-visits")).hasCount(0)
    }

    private fun restorePrivateHistory(airportId: String) {
        val path = "/api/v1/entities/$airportId"
        assertTrue(openKrakow().ok())
        assertThat(page.locator("#airport-passport-visits,#airport-connections")).hasCount(0)
        page.unroute("**$path")
        val restored = page.waitForResponse({ it.url().substringBefore('?').endsWith(path) && it.status() == 200 }) {
            page.evaluate("location.hash='#/explore/$airportId'")
        }
        assertTrue(restored.ok())
        assertThat(page.locator("#entity-name")).containsText("Kraków")
        assertTrue(openKrakow().ok())
        assertThat(page.locator("#airport-passport-visit-takeoff")).isVisible()
        frameAirportHeader()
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

package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.options.Cookie
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI

/**
 * TV-1053 Live Odyssey page (`#/live/<token>`): no sign-in, the token only in the `Tripventory-Live-Link` header,
 * no request to a third-party origin, and the expired-link state. Responses are synthetic fixtures served at the
 * API path, so the test proves the page contract without creating circles or live moments.
 */
class LiveOdysseyWebE2ETest : WebE2ESupport() {
    private val token = "SYNTH-live-link_TEST-0123456789abcdefghij"
    private val pageJson = """{"linkId":"l1","expiresAt":"2099-12-30T10:00:00Z","cursor":"c","notification":"n","generic":"g","moments":[
        {"id":"m3","kind":"AT_ATTRACTION","templateKey":"live.AT_ATTRACTION","placeName":"Matterhorn","localTime":"14:05","artKey":"sight-matterhorn"},
        {"id":"m2","kind":"ARRIVED_CITY","templateKey":"live.ARRIVED_CITY","placeName":"Zermatt","localTime":"11:40"},
        {"id":"m1","kind":"LANDED","templateKey":"live.LANDED","placeName":"Zurich Airport (ZRH)","localTime":"09:10"}]}"""

    private val requestedUrls = mutableListOf<String>()
    private val liveHeaders = mutableListOf<String?>()
    private val liveCredentials = mutableListOf<String>()

    private fun serveLive(status: Int, body: String) {
        page.onRequest { requestedUrls += it.url() }
        page.route("**/api/v1/public/live") { route ->
            val cors = mapOf(
                "Access-Control-Allow-Origin" to "*",
                "Access-Control-Allow-Headers" to "Tripventory-Live-Link",
                "Cache-Control" to "no-store",
            )
            if (route.request().method() == "OPTIONS") {
                route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(cors))
            } else {
                liveHeaders += route.request().headerValue("Tripventory-Live-Link")
                // Record presence only; do not log even synthetic credential values.
                for (name in listOf("Authorization", "Cookie", "Referer")) {
                    if (!route.request().headerValue(name).isNullOrBlank()) liveCredentials += name
                }
                if (status == 404) expectedNotFoundResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(status).setContentType("application/json").setHeaders(cors).setBody(body))
            }
        }
    }

    private fun assertNoThirdPartyOrigin() {
        fun origin(raw: String): String = URI(raw).let { "${it.scheme}://${it.authority}" }
        val own = setOf(origin(webBaseUrl), origin(backendBaseUrl))
        val foreign = requestedUrls.filter {
            val uri = URI(it)
            uri.scheme in setOf("http", "https") && origin(it) !in own
        }
        assertTrue(foreign.isEmpty(), "Live Odyssey must not contact a third-party origin")
        assertTrue(requestedUrls.none { it.contains(token) }, "The token must never appear in a request URL")
        assertTrue(liveHeaders.isNotEmpty() && liveHeaders.all { it == token }, "Only the public link header authorizes the read")
        assertTrue(liveCredentials.isEmpty(), "Live Odyssey must not send account credentials or referrer: $liveCredentials")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `link holder sees the latest moment first, an empty map slot, the trail and the notices on a phone`() = withFailureArtifact {
        serveLive(200, pageJson)
        // A cookie exists for the API origin, but the live request must explicitly omit it.
        page.context().addCookies(listOf(Cookie("tripventory_live_privacy_probe", "synthetic").setUrl(backendBaseUrl)))
        assertTrue(page.context().cookies().any { it.name == "tripventory_live_privacy_probe" })
        page.navigate("$webBaseUrl/#/live/$token")
        page.locator("#live-odyssey-latest").waitFor()
        assertThat(page.locator("#live-odyssey-latest-text")).containsText("Matterhorn")
        assertThat(page.locator("#live-odyssey-trail-item")).hasCount(2)
        assertThat(page.locator("#live-odyssey-updated")).isVisible()
        assertThat(page.locator("#live-odyssey-expires")).isVisible()
        // The contract order: latest, then the (empty) map slot, then the trail, then the notices.
        val order = listOf("live-odyssey-latest", "live-odyssey-map-slot", "live-odyssey-trail", "live-odyssey-updated")
            .map { checkNotNull(page.locator("#$it").boundingBox()) { it }.y }
        assertEquals(order.sorted(), order, "section order")
        assertEquals(token, liveHeaders.first(), "the token travels in the header")
        assertTrue(page.url().endsWith("#/live/$token"))
        assertNoThirdPartyOrigin()
        captureEvidence("live-odyssey-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `an expired or revoked link shows one unavailable state and leaks nothing`() = withFailureArtifact {
        serveLive(404, "{}")
        page.navigate("$webBaseUrl/#/live/$token")
        page.locator("#live-odyssey-expired").waitFor()
        assertThat(page.locator("#live-odyssey-latest")).hasCount(0)
        assertThat(page.locator("#live-odyssey-trail")).hasCount(0)
        assertNoThirdPartyOrigin()
        captureEvidence("live-odyssey-expired-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `desktop shows the same single column centred`() = withFailureArtifact {
        serveLive(200, pageJson)
        page.navigate("$webBaseUrl/#/live/$token")
        page.locator("#live-odyssey-latest").waitFor()
        val box = checkNotNull(page.locator("#live-odyssey-latest").boundingBox())
        assertTrue(box.width <= 560.0, "one column, at most 560 dp wide")
        assertTrue(box.x > 300.0, "centred on a wide window")
        assertNoThirdPartyOrigin()
        captureEvidence("live-odyssey-wide", stable = true)
    }
}

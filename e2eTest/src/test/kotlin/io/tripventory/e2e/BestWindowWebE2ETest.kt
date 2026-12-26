package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class BestWindowWebE2ETest : WebE2ESupport() {
    // Two equal-weight peaks 12 and 60 km from an isolated synthetic eastbound route.
    // Moving the track 10 km south hides the closer peak under the aircraft.
    private fun installTestRoute() {
        for (kind in listOf("airports", "places")) {
            context.route("**/api/v1/$kind/snapshot*") { route ->
                val response = route.fetch()
                val snapshot = JsonParser.parseString(response.text()).asJsonObject
                val rows = snapshot.getAsJsonArray(kind).map { it.asJsonObject }
                if (kind == "airports") {
                    for ((code, longitude) in mapOf("KRK" to -25.0, "CDG" to -15.0)) {
                        val row = rows.first { it.get("iataCode")?.asString == code }
                        row.addProperty("latitude", 0.0)
                        row.addProperty("longitude", longitude)
                    }
                } else {
                    val peaks = rows.filter {
                        it.get("categoryCode")?.takeUnless { code -> code.isJsonNull }?.asString == "PEAK" &&
                            it.get("lifecycleStatus")?.asString == "ACTIVE" && it.has("explore") &&
                            it.getAsJsonObject("explore").get("cataloguePublished")?.asBoolean != false
                    }
                    for ((index, latitude) in listOf(0.54, -0.11).withIndex()) {
                        val peak = peaks[index]
                        peak.addProperty("latitude", latitude)
                        peak.addProperty("longitude", -20.0)
                        peak.getAsJsonObject("explore").addProperty("prominence", 100)
                    }
                }
                val headers = response.headers().filterKeys {
                    it.lowercase() !in setOf("etag", "content-length", "content-encoding")
                }
                route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
            }
        }
    }

    private fun openFlight(depends: Boolean) {
        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "de");""")
        if (depends) installTestRoute()
        val body = if (depends) {
            seedManualFlight("LO3004", "KRK", "CDG", "2032-06-18T13:00", "2032-06-18T15:00", status = "PLANNED")
        } else {
            seedManualFlight("LX560", "ZRH", "NCE", "2032-06-17T12:00", "2032-06-17T13:20", status = "PLANNED")
        }
        val id = JsonParser.parseString(body).asJsonObject.get("id").asString
        page.navigate("$webBaseUrl/#/flights/$id")
        val verdict = page.locator("#flight-best-window-verdict")
        verdict.waitFor()
        if (depends) page.getByText("Hängt von der geflogenen Route ab").waitFor()
        page.locator("[id^='flight-best-window-sight-']").first().waitFor()
        frameCard()
    }

    private fun frameCard() {
        val card = page.locator("#flight-best-window")
        card.scrollComposeInMainList()
        val bounds = checkNotNull(card.boundingBox())
        val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(bounds.y >= list.y - 1 && bounds.y + bounds.height <= list.y + list.height + 1,
            "The whole card must be above the navigation")
    }

    @Test
    @Tag("smoke")
    fun wideAdviceOpensPlace() = withFailureArtifact {
        openFlight(false)
        captureEvidence("flight-best-window-zrh-wide")
        page.locator("[id^='flight-best-window-sight-']").first().clickCompose()
        page.locator("#entity-card").waitFor()
    }

    @Test
    @Tag("smoke")
    fun wideRouteUncertainty() = withFailureArtifact {
        openFlight(true)
        captureEvidence("flight-best-window-depends-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneAdvice() = withFailureArtifact {
        openFlight(false)
        captureEvidence("flight-best-window-zrh-phone")
        page.setViewportSize(360, 800)
        frameCard()
        captureEvidence("flight-best-window-zrh-360")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneRouteUncertainty() = withFailureArtifact {
        page.setViewportSize(360, 800)
        openFlight(true)
        captureEvidence("flight-best-window-depends-360")
        page.setViewportSize(390, 844)
        frameCard()
        captureEvidence("flight-best-window-depends-phone")
    }
}

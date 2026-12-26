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

    // The small E2E reference seed lacks ZRH and NCE. Supply the Flight preview
    // fixture through the ordinary history and airport reads, keeping the real place catalogue.
    private fun installAlpineRoute(id: String) {
        page.route("**/api/v1/airports/snapshot*") { route ->
            val snapshot = """{"version":"TEST-alps","airports":[
                {"geoEntityId":"30000000-0000-4000-8000-000000001261","iataCode":"ZRH","icaoCode":"LSZH",
                 "name":"Zurich Airport","cityName":"Zürich","latitude":47.4647,"longitude":8.5492,
                 "timeZoneId":"Europe/Zurich","lifecycleStatus":"ACTIVE"},
                {"geoEntityId":"30000000-0000-4000-8000-000000001262","iataCode":"NCE","icaoCode":"LFMN",
                 "name":"Nice Côte d’Azur Airport","cityName":"Nizza","latitude":43.6584,"longitude":7.2159,
                 "timeZoneId":"Europe/Paris","lifecycleStatus":"ACTIVE"}
            ]}"""
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(snapshot))
        }
        page.route("**/api/v1/flights") { route ->
            val response = route.fetch()
            val history = JsonParser.parseString(response.text()).asJsonArray
            val row = history.map { it.asJsonObject }.single { it.get("id").asString == id }
            val segment = row.getAsJsonObject("flight")
            segment.addProperty("originIata", "ZRH")
            segment.addProperty("destinationIata", "NCE")
            segment.getAsJsonObject("scheduledDeparture").addProperty("timeZoneId", "Europe/Zurich")
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(history.toString()))
        }
    }

    private fun openFlight(depends: Boolean) {
        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "de");""")
        if (depends) installTestRoute()
        val body = if (depends) {
            seedManualFlight("LO3004", "KRK", "CDG", "2032-06-18T13:00", "2032-06-18T15:00", status = "PLANNED")
        } else {
            seedManualFlight("LX560", "KRK", "CDG", "2032-06-17T12:00", "2032-06-17T13:20", status = "PLANNED")
        }
        val id = JsonParser.parseString(body).asJsonObject.get("id").asString
        if (!depends) installAlpineRoute(id)
        page.route("**/api/v1/flights/$id/potential") { route ->
            val response = route.fetch()
            val potential = JsonParser.parseString(response.text()).asJsonObject
            val distance = if (depends) 1111.95 else 435.76
            val briefing = potential.getAsJsonObject("briefing")
            briefing.getAsJsonObject("distanceKilometers").addProperty("value", distance)
            briefing.getAsJsonObject("distanceEarthSharePercent").addProperty("value", distance / 400.3)
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(potential.toString()))
        }
        page.navigate("$webBaseUrl/#/flights/$id")
        val verdict = page.locator("#flight-best-window-verdict")
        verdict.waitFor()
        val card = page.locator("#flight-best-window")
        if (depends) {
            card.getByText("Abhängig von der Flugroute").waitFor()
        } else {
            card.getByText("Geschätzte Route: rechts").waitFor()
            card.getByText("Ortszeit in ZRH (Europe/Zurich)").waitFor()
            page.getByText("NCE").first().waitFor()
        }
        card.getByText(java.util.regex.Pattern.compile("gegen [0-9]{2}:[0-9]{2}[  ]Uhr")).first().waitFor()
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

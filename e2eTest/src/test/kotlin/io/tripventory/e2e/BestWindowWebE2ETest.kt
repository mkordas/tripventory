package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class BestWindowWebE2ETest : WebE2ESupport() {
    // Two equal-weight peaks 12 and 60 km from an isolated synthetic eastbound route.
    // Moving the track 10 km south hides the closer peak under the aircraft.
    private fun installTestRoute() {
        for (kind in listOf("airports", "places")) {
            context.route("**/api/v1/$kind/snapshot*") { route ->
                if (route.request().method() != "GET") {
                    route.resume()
                    return@route
                }
                // The same app reopens Explore with a cached snapshot. Fetch the complete real
                // seed unconditionally before editing fixture geometry; a 304 has no JSON body.
                val requestHeaders = route.request().allHeaders().filterKeys {
                    it.lowercase() !in setOf("if-none-match", "if-modified-since")
                }
                val response = route.fetch(Route.FetchOptions().setHeaders(requestHeaders))
                assertTrue(response.status() == 200, "Expected complete $kind fixture snapshot, HTTP ${response.status()}")
                val parsed = JsonParser.parseString(response.text())
                assertTrue(parsed.isJsonObject, "Expected complete $kind fixture snapshot object")
                val snapshot = parsed.asJsonObject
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
                    it.lowercase() !in setOf("etag", "last-modified", "content-length", "content-encoding")
                }
                route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
            }
        }
    }

    // The small E2E reference seed lacks ZRH and NCE. Supply the Flight preview
    // fixture through the ordinary history and airport reads, keeping the real place catalogue.
    private fun installAlpineRoute(id: String, otherId: String? = null) {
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
            if (route.request().method() != "GET") {
                route.resume()
                return@route
            }
            val response = route.fetch()
            assertTrue(response.status() == 200, "Expected real flight history, HTTP ${response.status()}")
            val history = JsonParser.parseString(response.text()).asJsonArray
            val rows = history.map { it.asJsonObject }
            val selected = rows.single { it.get("id").asString == id }.getAsJsonObject("flight")
            selected.addProperty("originIata", "ZRH")
            selected.addProperty("destinationIata", "NCE")
            selected.getAsJsonObject("scheduledDeparture").addProperty("timeZoneId", "Europe/Zurich")
            if (otherId != null) {
                val other = rows.single { it.get("id").asString == otherId }.getAsJsonObject("flight")
                assertTrue(selected.get("flightNumber").asString == "LX560" && other.get("flightNumber").asString == "LX562")
                for (field in listOf("originIata", "destinationIata", "scheduledDeparture", "scheduledArrival")) {
                    other.add(field, selected.get(field).deepCopy())
                }
            }
            val headers = response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "last-modified", "content-length", "content-encoding")
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(history.toString()))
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

    private fun frameCard(tag: String = "flight-best-window") {
        val card = page.locator("#$tag")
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

    private fun installCityLightsRoute(mixed: Boolean) {
        for (kind in listOf("airports", "places")) {
            context.route("**/api/v1/$kind/snapshot*") { route ->
                if (route.request().method() != "GET") {
                    route.resume()
                    return@route
                }
                val requestHeaders = route.request().allHeaders().filterKeys {
                    it.lowercase() !in setOf("if-none-match", "if-modified-since")
                }
                val response = route.fetch(Route.FetchOptions().setHeaders(requestHeaders))
                assertTrue(response.status() == 200, "Expected complete $kind fixture snapshot, HTTP ${response.status()}")
                val parsed = JsonParser.parseString(response.text())
                assertTrue(parsed.isJsonObject, "Expected complete $kind fixture snapshot object")
                val snapshot = parsed.asJsonObject
                val rows = snapshot.getAsJsonArray(kind).map { it.asJsonObject }
                if (kind == "airports") {
                    val airports = if (mixed) {
                        // Match the proven JVM dusk fixture: at longitude 0, the 17–19 UTC window crosses sunset.
                        mapOf("KRK" to Pair(-5.0, 0.0), "CDG" to Pair(5.0, 0.0))
                    } else {
                        mapOf("KRK" to Pair(0.0, -25.0), "CDG" to Pair(0.0, -15.0))
                    }
                    for ((code, point) in airports) {
                        val row = rows.first { it.get("iataCode")?.asString == code }
                        row.addProperty("latitude", point.first)
                        row.addProperty("longitude", point.second)
                        row.addProperty("timeZoneId", "UTC")
                    }
                } else {
                    val city = com.google.gson.JsonObject()
                    city.addProperty("geoEntityId", "30000000-0000-4000-8000-000000001266")
                    city.addProperty("entityType", "CITY")
                    city.addProperty("name", "TEST-night-city")
                    city.addProperty("lifecycleStatus", "ACTIVE")
                    city.addProperty("latitude", if (mixed) 2.0 else -0.25)
                    city.addProperty("longitude", if (mixed) 0.3 else -20.0)
                    val sets = com.google.gson.JsonArray()
                    sets.add("WORLD_TOP_CITIES_250")
                    city.add("worldSetCodes", sets)
                    snapshot.getAsJsonArray("places").add(city)
                    if (mixed) {
                        val beforeSunset = city.deepCopy()
                        beforeSunset.addProperty("geoEntityId", "30000000-0000-4000-8000-000000001267")
                        beforeSunset.addProperty("name", "TEST-before-sunset-city")
                        beforeSunset.addProperty("latitude", -2.0)
                        beforeSunset.add("worldSetCodes", com.google.gson.JsonArray().apply { add("NATIONAL_CAPITALS") })
                        snapshot.getAsJsonArray("places").add(beforeSunset)
                    }
                }
                val headers = response.headers().filterKeys {
                    it.lowercase() !in setOf("etag", "last-modified", "content-length", "content-encoding")
                }
                route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
            }
        }
    }

    private fun openCityLightsFlight(kind: String) {
        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "de");""")
        if (kind != "noclock") installCityLightsRoute(mixed = kind == "mixed")
        val body = when (kind) {
            "night" -> seedManualFlight("LO3004", "KRK", "CDG", "2032-12-21T23:30", "2032-12-22T01:30", status = "PLANNED")
            // The real backend interprets these in the actual airport zones (CET in March before DST).
            "mixed" -> seedManualFlight("LO3004", "KRK", "CDG", "2032-03-20T18:00", "2032-03-20T20:00", status = "PLANNED")
            // The real API accepts a date-only record only as completed history.
            "noclock" -> seedManualFlight("LO3004", "KRK", "CDG", "2020-12-21", "2020-12-21",
                timePrecision = "DATE_ONLY", status = "COMPLETED")
            else -> error("Unknown city lights scenario: $kind")
        }
        val seeded = JsonParser.parseString(body).asJsonObject
        if (kind == "mixed") {
            val flight = seeded.getAsJsonObject("flight")
            assertEquals(java.time.Instant.parse("2032-03-20T17:00:00Z"), java.time.Instant.parse(
                flight.getAsJsonObject("scheduledDeparture").get("instantUtc").asString,
            ))
            assertEquals(java.time.Instant.parse("2032-03-20T19:00:00Z"), java.time.Instant.parse(
                flight.getAsJsonObject("scheduledArrival").get("instantUtc").asString,
            ))
        }
        val id = seeded.get("id").asString
        page.navigate("$webBaseUrl/#/flights/$id")
        if (kind == "noclock") {
            // Capture an actual historical record without claiming the future-only Best Window card.
            // BestWindowCardJvmTest separately exercises the defensive unknown-time WindowPanel.
            val note = page.locator("#flight-detail-date-only-note")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(note).containsText(
                "Nur Datum: Die Zeiten dieses Flugs sind nicht bekannt und werden weder angezeigt noch erfunden.",
            )
            frameCard("flight-detail-date-only-note")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-best-window")).hasCount(0)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-best-window-city-lights")).hasCount(0)
        } else {
            page.locator("#flight-best-window-verdict").waitFor()
            page.locator("#flight-best-window-city-lights").waitFor()
            page.locator("#flight-best-window-city-30000000-0000-4000-8000-000000001266").waitFor()
            val verdict = page.locator("#flight-best-window-verdict")
            val lights = page.locator("#flight-best-window-city-lights")
            if (kind == "night") {
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(verdict)
                    .containsText("Keine Empfehlung für Sehenswürdigkeiten bei Tageslicht")
            }
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(lights)
                .containsText("Sichtbare Lichter sind nicht garantiert.")
            if (kind == "mixed") {
                page.locator("#flight-best-window-sun").waitFor()
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
                    page.locator("#flight-best-window-city-30000000-0000-4000-8000-000000001267"),
                ).hasCount(0)
            }
            frameCard()
        }
    }

    @Test
    @Tag("smoke")
    fun wideNightCityLights() = withFailureArtifact {
        openCityLightsFlight("night")
        captureEvidence("flight-best-window-night-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneNightCityLights() = withFailureArtifact {
        openCityLightsFlight("night")
        captureEvidence("flight-best-window-night-phone")
    }

    @Test
    @Tag("smoke")
    fun wideMixedCityLights() = withFailureArtifact {
        openCityLightsFlight("mixed")
        captureEvidence("flight-best-window-mixed-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneMixedCityLights() = withFailureArtifact {
        openCityLightsFlight("mixed")
        captureEvidence("flight-best-window-mixed-phone")
    }

    @Test
    @Tag("smoke")
    fun wideNoClockHidesCityLights() = withFailureArtifact {
        openCityLightsFlight("noclock")
        captureEvidence("flight-best-window-noclock-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneNoClockHidesCityLights() = withFailureArtifact {
        openCityLightsFlight("noclock")
        captureEvidence("flight-best-window-noclock-phone")
    }

    @Test
    @Tag("smoke")
    fun wideNightCityOpensRealCityCard() = withFailureArtifact {
        openRealCityFromNightCard()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneNightCityOpensRealCityCard() = withFailureArtifact {
        openRealCityFromNightCard()
    }

    private fun openRealCityFromNightCard() {
        var airportSnapshotReady = false
        var placeSnapshotReady = false
        val cityId = "20000000-0000-4000-8000-000000000003" // Real local reference Paris.
        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "en");""")
        // Test a deterministic night encounter around the real city. Only the
        // route endpoints and the fixture's catalogue membership are scoped to
        // this browser; the city retains its real ID, name and coordinates.
        context.route("**/api/v1/airports/snapshot*") { route ->
            if (route.request().method() != "GET") { route.resume(); return@route }
            val headers = route.request().allHeaders().filterKeys {
                it.lowercase() !in setOf("if-none-match", "if-modified-since")
            }
            val response = route.fetch(Route.FetchOptions().setHeaders(headers))
            assertEquals(200, response.status())
            val snapshot = JsonParser.parseString(response.text()).asJsonObject
            val rows = snapshot.getAsJsonArray("airports").map { it.asJsonObject }
            for ((code, longitude) in mapOf("KRK" to 0.3522, "CDG" to 4.3522)) {
                val row = rows.first { it.get("iataCode")?.asString == code }
                row.addProperty("latitude", 49.1066)
                row.addProperty("longitude", longitude)
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "last-modified", "content-length", "content-encoding")
            }).setBody(snapshot.toString()))
            airportSnapshotReady = true
        }
        context.route("**/api/v1/places/snapshot*") { route ->
            if (route.request().method() != "GET") { route.resume(); return@route }
            val headers = route.request().allHeaders().filterKeys {
                it.lowercase() !in setOf("if-none-match", "if-modified-since")
            }
            val response = route.fetch(Route.FetchOptions().setHeaders(headers))
            assertEquals(200, response.status())
            val snapshot = JsonParser.parseString(response.text()).asJsonObject
            val city = snapshot.getAsJsonArray("places").map { it.asJsonObject }
                .single { it.get("geoEntityId")?.asString == cityId }
            assertEquals("CITY", city.get("entityType").asString)
            assertEquals("Paris", city.get("name").asString)
            assertEquals(48.8566, city.get("latitude").asDouble, 0.0001)
            assertEquals(2.3522, city.get("longitude").asDouble, 0.0001)
            city.add("worldSetCodes", com.google.gson.JsonArray().apply { add("NATIONAL_CAPITALS") })
            route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "last-modified", "content-length", "content-encoding")
            }).setBody(snapshot.toString()))
            placeSnapshotReady = true
        }
        val body = seedManualFlight("LO3004", "KRK", "CDG", "2032-12-21T23:30", "2032-12-22T01:30", status = "PLANNED")
        val id = JsonParser.parseString(body).asJsonObject.get("id").asString
        page.navigate("$webBaseUrl/#/flights/$id")
        // The real snapshot refresh is asynchronous on a cold browser. Match the
        // established night-card readiness gate, then keep the exact city assertion.
        page.waitForCondition { airportSnapshotReady && placeSnapshotReady }
        page.locator("#flight-best-window-verdict").waitFor()
        page.locator("#flight-best-window-city-lights").waitFor()
        val city = page.locator("#flight-best-window-city-$cityId")
        city.waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(city).containsText("Paris")
        val detail = page.waitForResponse({
            it.request().method() == "GET" && it.url().endsWith("/api/v1/entities/$cityId")
        }) {
            city.clickComposeInMainList(minimumStableMillis = 350L)
        }
        assertEquals(200, detail.status(), "The real city detail must be served by the backend")
        page.waitForCondition { page.url().endsWith("#/explore/$cityId") }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-name")).hasText("Paris")
    }

    /** Ordinary history reads, real Alpine geography and explicit browser location fixture. */
    private fun openHandoffMap(overlap: Boolean, offRoute: Boolean): String {
        // Use the real Alpine catalogue for evidence.
        page.clock().setFixedTime("2032-06-18T10:00:00Z")
        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "en");""")
        page.addInitScript("""window.handoffGpsRequests = 0; Object.defineProperty(navigator.geolocation, 'getCurrentPosition', {configurable: true,
            value: (success, failure) => queueMicrotask(() => {
              window.handoffGpsRequests++;
              if ($offRoute) success({timestamp: Date.now(), coords: {latitude: 45.47, longitude: 8.6205,
                accuracy: 10, speed: 220, heading: 194, altitude: 10000}});
              else failure({code: 1});
            })});""")
        val selectedFlight = seedManualFlight("LX560", "KRK", "CDG", "2032-06-18T13:00", "2032-06-18T15:00", status = "PLANNED")
        val flightId = JsonParser.parseString(selectedFlight).asJsonObject.get("id").asString
        if (overlap) {
            // Manual creation correctly rejects overlapping activities. Seed a second ordinary,
            // non-overlapping plan, then simulate ambiguous imported history in this browser only.
            // Both real IDs and flight numbers survive. On the Alpine route the second schedule is
            // replaced with the first complete local/zone/UTC tuple. Never bypass backend overlap.
            val second = seedManualFlight("LX562", "KRK", "CDG", "2032-06-19T13:15", "2032-06-19T15:15", status = "PLANNED")
            val otherId = JsonParser.parseString(second).asJsonObject.get("id").asString
            installAlpineRoute(flightId, otherId)
        } else installAlpineRoute(flightId)
        // Open the actual pre-flight card while it is still before scheduled departure.
        // Capture the real stable place identity, not a guessed name or generic nearby card.
        // The ordinary Flight Detail page also requests provider times. Keep that
        // unrelated endpoint inert in this fixture; the Best Window calculation
        // must use the actual locally loaded itinerary and catalogue, not a provider.
        page.route("**/api/v1/flights/*/detail-times") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("{}"))
        }
        // Fail closed on any unexpected journey transport before it can hit a provider.
        page.route("**/api/v1/flights/*/journey**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("{}"))
        }
        page.route("**/api/v1/flights/$flightId/potential") { route ->
            val response = route.fetch()
            val potential = JsonParser.parseString(response.text()).asJsonObject
            val briefing = potential.getAsJsonObject("briefing")
            briefing.getAsJsonObject("distanceKilometers").addProperty("value", 435.76)
            briefing.getAsJsonObject("distanceEarthSharePercent").addProperty("value", 435.76 / 400.3)
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(potential.toString()))
        }
        var freshHistoryReady = false
        page.onConsoleMessage { if (it.text() == "TV_HISTORY_STAGE SETTLED_READY") freshHistoryReady = true }
        page.navigate("$webBaseUrl/#/flights/$flightId")
        val preview = page.locator("[id^='flight-best-window-sight-']").first()
        if (overlap) {
            // The phone's real route map fills the first viewport. Compose may not
            // expose the sight row until it enters the painted main list. Wait for
            // the actual fresh history receipt, then use only physical gutter
            // scrolling to reveal it; a missing card must still fail.
            val list = page.locator("#main-scroll-list")
            val deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos()
            page.waitForCondition({ freshHistoryReady },
                Page.WaitForConditionOptions().setTimeout(30_000.0))
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000.0
            check(remainingMs > 0) { "No time remained to reveal the actual preflight sight" }
            list.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setTimeout(remainingMs))
            for (direction in listOf(1.0, -1.0, 1.0)) {
                for (step in 1..8) {
                    if (preview.isVisible || System.nanoTime() >= deadline) break
                    val bounds = checkNotNull(list.boundingBox())
                    // Stay outside the interactive flight map, not on its canvas.
                    page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
                    page.mouse().wheel(0.0, direction * bounds.height * 0.4)
                    val remainingMs = (deadline - System.nanoTime()) / 1_000_000.0
                    if (remainingMs <= 0) break
                    try {
                        page.waitForCondition({ preview.isVisible },
                            Page.WaitForConditionOptions().setTimeout(minOf(650.0, remainingMs)))
                    } catch (_: TimeoutError) {
                        // A bounded physical reveal step, not a retry of a press.
                    }
                }
            }
            assertTrue(preview.isVisible, "The exact preflight sight never appeared in the real phone list")
        } else {
            preview.waitFor()
        }
        val sightId = checkNotNull(preview.getAttribute("id")).removePrefix("flight-best-window-sight-")
        assertTrue(sightId.isNotBlank())
        if (overlap) preview.tapComposeInMainList(minimumStableMillis = 350L)
        else preview.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/$sightId") }
        page.locator("#entity-card").waitFor()
        // The real app route moves to Explore as the simulated flight begins.
        page.clock().setFixedTime("2032-06-18T12:00:00Z")
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-flight-mode").clickCompose()
        val offers = page.locator("#flight-window-planned-offer")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers).hasCount(if (overlap) 2 else 1)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers.first()).containsText("ZRH")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers.first()).containsText("NCE")
        return sightId
    }

    private fun auditHandoffTraffic(): MutableList<String> = mutableListOf<String>().also { observed ->
        page.onRequest { request ->
            val path = java.net.URI(request.url()).path
            if ((path.startsWith("/api/v1/visits") && request.method() != "GET") || path.contains("/journey")) {
                observed.add(path)
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun phonePlannedHandoffAsksWhichFlightAndDoesNotPersistConsent() = withFailureArtifact {
        page.setViewportSize(390, 844)
        assertTrue((page.evaluate("() => navigator.maxTouchPoints") as Number).toInt() > 0,
            "This phone scenario must use a real touch-enabled context")
        val writes = auditHandoffTraffic()
        val sightId = openHandoffMap(overlap = true, offRoute = false)
        val offers = page.locator("#flight-window-planned-offer")
        val selected = offers.filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("LX560"))
        selected.scrollComposeInMainList(minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.getByText("Which flight?")).isVisible()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-window-planned")).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers).hasCount(2)
        val nav = page.locator("#main-bottom-navigation")
        page.waitForCondition {
            val bottom = nav.boundingBox()?.y ?: return@waitForCondition false
            (0..1).all { index ->
                val box = offers.nth(index).boundingBox() ?: return@all false
                box.y >= 0 && box.y + box.height <= bottom
            }
        }
        captureEvidence("flight-handoff-offer-phone")
        assertTrue(writes.isEmpty(), "Offering a route must not write visits or call the journey provider")
        // Recreate Flight Mode while genuinely offline, not merely choose an already computed offer.
        page.locator("#flight-window-close").tapComposeInMainList(minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers).hasCount(0)
        context.setOffline(true)
        try {
            page.locator("#explore-flight-mode").tapComposeInMainList(minimumStableMillis = 350L)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offers).hasCount(2)
            page.locator("#flight-window-retry").waitFor()
            val gpsBefore = (page.evaluate("() => window.handoffGpsRequests") as Number).toInt()
            assertTrue(gpsBefore > 0, "Flight Mode requested location and the explicit fixture denied it")
            selected.tapComposeInMainList(minimumStableMillis = 350L)
            val coming = page.locator("#flight-window-planned")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(coming).containsText("Along the planned route")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(coming).containsText("Approximate times from the schedule")
            val sameSight = page.locator("[id='flight-window-planned-sight-$sightId']")
            sameSight.waitFor()
            assertTrue(sameSight.isVisible, "The exact previewed sight must appear in Coming up")
            sameSight.scrollComposeInMainList(minimumStableMillis = 350L)
            page.waitForCondition {
                val box = sameSight.boundingBox() ?: return@waitForCondition false
                val bottom = nav.boundingBox()?.y ?: return@waitForCondition false
                box.y >= 0 && box.y + box.height <= bottom
            }
            captureEvidence("flight-handoff-coming-phone", stable = true)
            assertTrue(writes.isEmpty(), "Handoff must not write visits or call the journey provider")
            org.junit.jupiter.api.Assertions.assertEquals(gpsBefore, (page.evaluate("() => window.handoffGpsRequests") as Number).toInt(),
                "Choosing a plan must not request GPS")
        } finally {
            context.setOffline(false)
        }
        page.reload()
        page.locator("#explore-sight-map").waitFor()
        // Reopen with the same real touch gesture used by the successful offline leg.
        // On reload, a semantic button can appear before its map controls finish settling.
        page.locator("#explore-flight-mode").tapComposeInMainList(minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-window-planned-offer")).hasCount(2)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-window-planned")).hasCount(0)
        assertTrue(writes.isEmpty(), "Restart must not write visits or call the journey provider")
    }

    @Test
    @Tag("smoke")
    fun widePlannedHandoffCarriesTheExactPreviewedSight() = withFailureArtifact {
        val writes = auditHandoffTraffic()
        val sightId = openHandoffMap(overlap = false, offRoute = false)
        page.locator("#flight-window-planned-offer").clickComposeInMainList(minimumStableMillis = 350L)
        val coming = page.locator("#flight-window-planned")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(coming).containsText("Along the planned route")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(coming).containsText("Approximate times from the schedule")
        val sameSight = page.locator("[id='flight-window-planned-sight-$sightId']")
        sameSight.waitFor()
        sameSight.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("flight-handoff-coming-wide", stable = true)
        sameSight.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/$sightId") }
        page.locator("#entity-card").waitFor()
        assertTrue(writes.isEmpty(), "Preview and handoff must not write visits or call the journey provider")
    }

    @Test
    @Tag("smoke")
    fun widePlannedHandoffHidesSightsWhenLiveFixIsSixtyKmOffRoute() = withFailureArtifact {
        val writes = auditHandoffTraffic()
        openHandoffMap(overlap = false, offRoute = true)
        assertTrue(writes.isEmpty(), "Offering a route must not call the journey provider")
        page.locator("#flight-window-planned-offer").clickComposeInMainList(minimumStableMillis = 350L)
        val offRoute = page.locator("#flight-window-planned-off-route")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offRoute).hasText("Your flight is on a different route")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("[id^='flight-window-planned-sight-']")).hasCount(0)
        page.locator("#flight-window-planned").scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("flight-handoff-off-route-wide")
        assertTrue(writes.isEmpty(), "Off-route handoff must not write visits or call the journey provider")
    }

    @Test
    @Tag("smoke")
    fun wideHandoffDoesNotExposePreviouslyAuthorizedSightAfterHistoryDenial() = withFailureArtifact {
        val writes = auditHandoffTraffic()
        val sightId = openHandoffMap(overlap = false, offRoute = false)
        val offer = page.locator("#flight-window-planned-offer")
        offer.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("[id='flight-window-planned-sight-$sightId']").waitFor()
        page.locator("#flight-window-close").clickComposeInMainList(minimumStableMillis = 350L)
        val history = "**/api/v1/flights"
        var denied = 0
        page.route(history) { route ->
            if (route.request().method() != "GET") route.resume()
            else {
                denied++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        // Reload the actual history route to force a definitive denied read, then
        // retain the mounted account/controller when returning via the Explore URL.
        page.navigate("$webBaseUrl/#/flights")
        page.reload()
        page.locator("#flight-history-retry").waitFor()
        assertTrue(denied > 0, "A genuine HTTP 403 must precede the absence of private offers")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.getByText("LX560")).hasCount(0)
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-flight-mode").clickCompose()
        page.locator("#flight-window-retry").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(offer).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-window-planned")).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("[id^='flight-window-planned-sight-']")).hasCount(0)
        captureEvidence("flight-handoff-denied-wide", stable = true)
        assertTrue(writes.isEmpty(), "Definitive history denial must not trigger visits or journey provider calls")
    }
}

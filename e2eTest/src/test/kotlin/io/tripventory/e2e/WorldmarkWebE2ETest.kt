package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.Request
import com.microsoft.playwright.assertions.LocatorAssertions
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.regex.Pattern

class WorldmarkWebE2ETest : WebE2ESupport() {
    private fun member(id: String, expected: String): Locator {
        val row = page.locator("#worldmark-member-$id")
        row.waitFor()
        val label = row.getAttribute("aria-label").orEmpty() + " " + row.textContent().orEmpty()
        assertTrue(label.contains(expected), "Expected $expected in $label")
        return row
    }

    private fun assertSelectedAirports(count: Int, pendingAudit: (() -> Unit)? = null) {
        // The selected title is one rendered, live accessibility label. Match
        // the exact count and a real denominator instead of unscoped text.
        val selected = page.locator("#worldmark-selected")
        try {
            assertThat(selected).hasAttribute("aria-label",
            Pattern.compile("^Airports:[\\s\\u00a0\\u202f]*$count[\\s\\u00a0\\u202f]*/[\\s\\u00a0\\u202f]*[1-9][0-9]*$"),
                LocatorAssertions.HasAttributeOptions().setTimeout(30_000.0))
        } catch (failure: AssertionError) {
            pendingAudit?.invoke()
            throw failure
        }
        assertThat(selected).isVisible()
    }

    private fun seedSights(count: Int): List<com.google.gson.JsonElement> {
        val sights = httpClient.send(backendRequest("/api/v1/sights/top-1000").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, sights.statusCode())
        val examples = JsonParser.parseString(sights.body()).asJsonArray.take(count)
        assertEquals(count, examples.size)
        examples.forEach { sight ->
            val id = sight.asJsonObject["geoEntityId"].asString
            val visit = httpClient.send(
                backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$id","precision":"UNKNOWN"}""")).build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(201, visit.statusCode(), visit.body())
        }
        return examples
    }

    @Test
    @Tag("smoke")
    fun `browser Back restores both scroll offsets in a long sights list`() = withFailureArtifact {
        val sights = seedSights(12).map { it.asJsonObject }.sortedBy { it["name"].asString.lowercase() }
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        assertThat(page.locator("#overview-stats")).isVisible()
        assertThat(page.getByText("Offline copy not updated. Retry to save a fresh copy.")).hasCount(0)
        page.locator("#overview-worldmark").clickPaintedControl("main-scroll-list")
        val header = page.locator("#worldmark-ring-PLACES")
        header.clickCompose()
        val third = member("PLACES-2", sights[2]["name"].asString)
        page.waitForCondition {
            val box = third.boundingBox() ?: return@waitForCondition false
            box.y > 0 && box.y + box.height <= 770
        }
        val initial = checkNotNull(third.boundingBox())
        page.mouse().move(initial.x + 30, initial.y + initial.height / 2)
        page.mouse().wheel(0.0, 211.0)
        val row = member("PLACES-6", sights[6]["name"].asString)
        // LazyColumn can keep offscreen semantics. Measure the actual row relative to the header.
        fun y(target: Locator) = checkNotNull(target.boundingBox()).y
        var rowY = y(row)
        var headerY = y(header)
        var stableSince = System.nanoTime()
        page.waitForCondition {
            val current = y(row)
            val top = y(header)
            if (current != rowY || top != headerY || current - top !in 180.0..320.0) {
                stableSince = System.nanoTime()
                rowY = current
                headerY = top
            }
            System.nanoTime() - stableSince > Duration.ofMillis(350).toNanos()
        }
        row.clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#entity-name")).containsText(sights[6]["name"].asString)
        page.goBack()
        row.waitFor()
        page.waitForCondition {
            kotlin.math.abs(y(row) - rowY) <= 1 &&
                kotlin.math.abs(y(header) - headerY) <= 1
        }
        captureEvidence("worldmark-return-phone-dark", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `worldmark turns and zooms with touch and opens the full airport page`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        // The Worldmark airport count requires real timed + historical + ground
        // evidence and catalogue. Observe these bounded local lanes before opening
        // the card; HTTP success alone never substitutes for the exact UI count.
        val sources = mapOf("/api/v1/flights" to "timed", "/api/v1/flights/date-only" to "date-only",
            "/api/v1/visits/timeline" to "timeline", "/api/v1/visits" to "visits",
            "/api/v1/airports/snapshot" to "airports")
        data class Read(val source: String, var status: Int = 0, var terminal: String = "PENDING")
        val reads = linkedMapOf<Request, Read>()
        page.onRequest { request ->
            val uri = runCatching { URI.create(request.url()) }.getOrNull()
            if (request.method() == "GET" && uri != null && uri.host in setOf("127.0.0.1", "localhost") && reads.size < 30) {
                sources[uri.path]?.let { reads[request] = Read(it) }
            }
        }
        page.onResponse { response -> reads[response.request()]?.status = response.status() }
        page.onRequestFinished { request -> reads[request]?.terminal = "FINISHED" }
        page.onRequestFailed { request -> reads[request]?.terminal = "FAILED" }
        page.navigate("$webBaseUrl/#/overview")
        page.getByText("Your travel in numbers").waitFor()
        val origin = page.url()
        val target = requireSeededAirportEmblem()
        page.touchscreen().tap(target.x + target.width / 2, target.y + target.height / 2)
        val globe = page.locator("#worldmark-globe")
        globe.waitFor()
        page.getByText("Pinch to zoom").waitFor()
        val box = checkNotNull(globe.boundingBox())
        val x = box.x + box.width / 2
        val y = box.y + box.height / 2
        val devtools = page.context().newCDPSession(page)
        fun gesture(start: List<Double>, end: List<Double>) {
            fun send(type: String, progress: Double?) {
                devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                    addProperty("type", type)
                    add("touchPoints", JsonArray().apply {
                        if (progress != null) start.forEachIndexed { index, dx ->
                            add(JsonObject().apply {
                                addProperty("id", index)
                                addProperty("x", x + dx + (end[index] - dx) * progress)
                                addProperty("y", y)
                            })
                        }
                    })
                })
            }
            send("touchStart", 0.0)
            for (step in 1..10) send("touchMove", step / 10.0)
            send("touchEnd", null)
        }
        try {
            page.touchscreen().tap(x + box.width * 0.366, y - box.width * 0.091)
            page.getByText("Every airport you visit counts").waitFor()
            assertSelectedAirports(2) {
                println("TRIPVENTORY_WORLDMARK_READ_DIAG tracked=${reads.size}")
                reads.values.forEach { println("TRIPVENTORY_WORLDMARK_READ_DIAG source=${it.source} status=${it.status} terminal=${it.terminal}") }
            }
            val initial = globe.screenshot()
            gesture(listOf(0.0), listOf(68.0))
            page.waitForCondition { !globe.screenshot().contentEquals(initial) }
            val turned = globe.screenshot()
            gesture(listOf(-18.0, 18.0), listOf(-80.0, 80.0))
            page.waitForCondition { !globe.screenshot().contentEquals(turned) }
            val zoomed = globe.screenshot()
            assertTrue(!zoomed.contentEquals(turned))
            gesture(listOf(-80.0, 80.0), listOf(-15.0, 15.0))
            page.waitForCondition { !globe.screenshot().contentEquals(zoomed) }
            assertTrue(!globe.screenshot().contentEquals(zoomed))
            page.locator("#worldmark-ring-AIRPORTS").tapCompose(bottomInset = 0.0)
            val krk = member("AIRPORTS-1", "KRK")
            member("AIRPORTS-0", "FRA")
            krk.tapCompose(bottomInset = 0.0)
            assertThat(page.locator("#entity-name")).containsText("Kraków John Paul II")
            page.waitForCondition { globe.count() == 0 }
            page.goBack()
            page.waitForCondition { page.url() == origin }
            member("AIRPORTS-1", "KRK")
        } finally {
            devtools.detach()
        }
    }

    @Test
    @Tag("smoke")
    fun `worldmark opens full place profiles from the four rings`() = withFailureArtifact {
        val examples = seedSights(3)
        // The manual form has no aircraft field. Keep the two real records and supply only their synthetic type codes.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1030", "FRA", "CDG", "2020-05-02T10:00", "2020-05-02T11:30")
        page.route("**/api/v1/flights") { route ->
            if (route.request().method() != "GET") return@route route.resume()
            val response = route.fetch()
            assertEquals(200, response.status())
            val flights = JsonParser.parseString(response.text()).asJsonArray
            val types = mapOf("LH1363" to "A320", "LH1030" to "E195")
            assertEquals(types.keys, flights.map { it.asJsonObject["flight"].asJsonObject["flightNumber"].asString }.toSet())
            flights.forEach { row ->
                val candidate = row.asJsonObject["flight"].asJsonObject
                candidate.addProperty("aircraftTypeCode", types.getValue(candidate["flightNumber"].asString))
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(flights.toString()))
        }
        page.navigate("$webBaseUrl/#/overview")
        page.getByText("Your travel in numbers").waitFor()
        val worldmark = page.locator("#overview-worldmark")
        worldmark.waitFor()
        val wideWidth = checkNotNull(worldmark.boundingBox()).width
        page.setViewportSize(390, 844)
        page.waitForCondition { (worldmark.boundingBox()?.width ?: wideWidth) < wideWidth - 1.0 }
        val overviewUrl = page.url()
        val card = page.locator("#worldmark-card")
        val closeCard = page.locator("#worldmark-close")
        worldmark.clickCompose(requireWholeBounds = true)
        card.waitFor()
        page.getByText("Each new country on your map").waitFor()
        assertEquals(4, page.locator("[id^='worldmark-ring-']").count())
        assertEquals(0, page.locator("#worldmark-ring-SETS").count())
        assertEquals(0, page.locator("#worldmark-motion, #worldmark-plus, #worldmark-minus").count())
        val globe = page.locator("#worldmark-globe")
        globe.waitFor()
        val bounds = checkNotNull(globe.boundingBox())
        val x = bounds.x + bounds.width / 2
        val y = bounds.y + bounds.height / 2
        fun frame() = globe.screenshot()
        val legend = page.getByText("Tap a ring to select it")
        legend.waitFor()
        page.getByText("Use the mouse wheel to zoom").waitFor()
        val playback = page.locator("#worldmark-playback")
        playback.getByText("Resume").waitFor()
        val still = frame()
        page.mouse().click(x, y)
        page.waitForCondition { !frame().contentEquals(still) }
        playback.getByText("Pause").waitFor()
        playback.clickCompose(requireWholeBounds = true)
        playback.getByText("Resume").waitFor()
        val beforeDrag = frame()
        page.mouse().move(x, y)
        page.mouse().down()
        page.mouse().move(x + 54, y - 16, com.microsoft.playwright.Mouse.MoveOptions().setSteps(8))
        page.mouse().up()
        page.waitForCondition { !frame().contentEquals(beforeDrag) }
        val rotated = frame()
        page.mouse().move(x, y)
        page.mouse().wheel(0.0, -120.0)
        page.waitForCondition { !frame().contentEquals(rotated) }
        page.mouse().wheel(0.0, 120.0)
        page.waitForCondition { frame().contentEquals(rotated) }
        page.mouse().click(x + bounds.width * 0.366, y - bounds.width * 0.091)
        val airportStory = page.getByText("Every airport you visit counts")
        airportStory.waitFor()
        val storyBounds = checkNotNull(airportStory.boundingBox())
        assertTrue(storyBounds.y >= 0 && storyBounds.y + storyBounds.height <= 844)
        assertEquals(overviewUrl, page.url())
        assertSelectedAirports(3)
        assertThat(card.locator("[aria-label^='2 / ']").first()).isVisible()
        captureEvidence("worldmark-card-phone-dark", stable = true)
        fun toggle(domain: String) = page.locator("#worldmark-ring-$domain").clickCompose(requireWholeBounds = true)
        toggle("AIRPORTS")
        member("AIRPORTS-0", "FRA")
        member("AIRPORTS-1", "KRK")
        val lastAirport = member("AIRPORTS-2", "CDG")
        page.waitForCondition {
            val box = lastAirport.boundingBox() ?: return@waitForCondition false
            box.y > 0 && box.y + box.height <= 770
        }
        captureEvidence("worldmark-airports-phone-dark", stable = true)
        fun returnToWorldmark(back: String?) {
            assertEquals(0, card.count())
            assertEquals(0, page.locator("#discovery-airport-card, #discovery-sight-card, #overview-country-panel").count())
            if (back == null) page.goBack() else page.locator("#$back").clickCompose(requireWholeBounds = true)
            page.waitForCondition { page.url() == overviewUrl }
            card.waitFor()
        }
        member("AIRPORTS-0", "FRA").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#entity-name")).containsText("Frankfurt Airport")
        assertThat(page.locator("#entity-no-visits")).containsText("No visits logged manually.")
        assertTrue(page.url().contains("?overviewRoot="))
        captureEvidence("worldmark-airport-detail-phone-dark", stable = true)
        returnToWorldmark("entity-back")
        member("AIRPORTS-0", "FRA")
        toggle("COUNTRIES")
        member("COUNTRIES-1", "Germany").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#country-profile-screen")).containsText("Germany")
        page.locator("#cp-tabs").waitFor()
        assertTrue(page.url().contains("#/country/"))
        captureEvidence("worldmark-country-detail-phone-dark", stable = true)
        returnToWorldmark("cp-back-button")
        member("COUNTRIES-1", "Germany")
        toggle("PLACES")
        page.waitForCondition { page.locator("#worldmark-member-COUNTRIES-1").count() == 0 }
        val sorted = examples.map { it.asJsonObject }.sortedBy { it["name"].asString.lowercase() }
        sorted.forEachIndexed { index, sight -> member("PLACES-$index", sight["name"].asString) }
        page.locator("#worldmark-member-PLACES-0").clickCompose(requireWholeBounds = true)
        val id = sorted.first()["geoEntityId"].asString
        assertThat(page.locator("#entity-name")).containsText(sorted.first()["name"].asString)
        assertTrue(page.url().endsWith("#/explore/$id?overviewRoot=$id"))
        captureEvidence("worldmark-sight-detail-phone-dark", stable = true)
        returnToWorldmark(null)
        member("PLACES-0", sorted.first()["name"].asString)
        toggle("PLACES")
        page.waitForCondition { page.locator("#worldmark-member-PLACES-0").count() == 0 }
        toggle("PLACES")
        member("PLACES-0", sorted.first()["name"].asString)
        val info = page.locator("#worldmark-info")
        info.clickCompose(requireWholeBounds = true)
        page.waitForCondition { legend.count() == 0 }
        info.clickCompose(requireWholeBounds = true)
        legend.waitFor()
        page.waitForCondition {
            val tips = legend.boundingBox() ?: return@waitForCondition false
            val close = closeCard.boundingBox() ?: return@waitForCondition false
            tips.y >= close.y + close.height && tips.y + tips.height <= 770
        }
        member("PLACES-0", sorted.first()["name"].asString)
        closeCard.clickCompose(requireWholeBounds = true)
        page.waitForCondition { card.count() == 0 }
        page.setViewportSize(1440, 1000)
        // The semantic node survives resizing. Wait for its wide layout rather than clicking stale mobile coordinates.
        page.waitForCondition {
            val box = worldmark.boundingBox()
            box != null && kotlin.math.abs(box.width - wideWidth) <= 2.0 &&
                box.x >= 0.0 && box.x + box.width <= 1440.0 && box.y >= 0.0 && box.y + box.height <= 1000.0
        }
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        val worldmarkBounds = checkNotNull(worldmark.boundingBox())
        page.mouse().click(worldmarkBounds.x + worldmarkBounds.width / 2.0, worldmarkBounds.y + worldmarkBounds.height / 2.0)
        card.waitFor()
        page.locator("#worldmark-ring-AIRCRAFT").clickCompose(requireWholeBounds = true)
        page.getByText("Each aircraft type in the ICAO catalogue").waitFor()
        card.getByText("A320").first().waitFor()
        card.getByText("E195").first().waitFor()
        assertEquals(overviewUrl, page.url())
        captureEvidence("worldmark-card-wide-dark", stable = true)
        closeCard.clickCompose(requireWholeBounds = true)
        page.waitForCondition { card.count() == 0 }
        assertEquals(overviewUrl, page.url())
        page.getByText("Your travel in numbers").waitFor()
    }
}

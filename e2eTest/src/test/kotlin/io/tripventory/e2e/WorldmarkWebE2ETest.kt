package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

class WorldmarkWebE2ETest : WebE2ESupport() {
    private fun member(id: String, expected: String): Locator {
        val row = page.locator("#worldmark-member-$id")
        row.waitFor()
        val label = row.getAttribute("aria-label").orEmpty() + " " + row.textContent().orEmpty()
        assertTrue(label.contains(expected), "Expected $expected in $label")
        return row
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `worldmark turns and zooms with touch and keeps the current page`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        val origin = page.url()
        page.locator("#overview-worldmark").tapCompose(bottomInset = 0.0)
        val globe = page.locator("#worldmark-globe")
        globe.waitFor()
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
            page.touchscreen().tap(x + box.width * 0.33, y - box.width * 0.076)
            page.getByText("Every airport you visit counts").waitFor()
            assertThat(page.locator("#worldmark-card [aria-label*='2 (total unknown)']").first()).isVisible()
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
            page.locator("#discovery-airport-card").getByText("Kraków John Paul II").first().waitFor()
            page.locator("#discovery-card-close").tapCompose(bottomInset = 0.0)
            page.waitForCondition { page.locator("#discovery-airport-card").count() == 0 }
            page.locator("#worldmark-close").tapCompose(bottomInset = 0.0)
            page.waitForCondition { globe.count() == 0 }
            assertEquals(origin, page.url())
        } finally {
            devtools.detach()
        }
    }

    @Test
    @Tag("smoke")
    fun `worldmark explains the four rings and preserves the page on phone and desktop`() = withFailureArtifact {
        val sights = httpClient.send(backendRequest("/api/v1/sights/top-1000").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, sights.statusCode())
        val examples = JsonParser.parseString(sights.body()).asJsonArray.take(3)
        assertEquals(3, examples.size)
        examples.forEach { sight ->
            val id = sight.asJsonObject["geoEntityId"].asString
            val visit = httpClient.send(
                backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$id","precision":"UNKNOWN"}""")).build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(201, visit.statusCode(), visit.body())
        }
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
        page.navigate(webBaseUrl)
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
        val still = frame()
        page.mouse().click(x, y)
        page.waitForCondition { !frame().contentEquals(still) }
        page.mouse().click(x, y)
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
        page.mouse().click(x + bounds.width * 0.33, y - bounds.width * 0.076)
        val airportStory = page.getByText("Every airport you visit counts")
        airportStory.waitFor()
        val storyBounds = checkNotNull(airportStory.boundingBox())
        assertTrue(storyBounds.y >= 0 && storyBounds.y + storyBounds.height <= 844)
        assertEquals(overviewUrl, page.url())
        assertThat(card.locator("[aria-label*='3 (total unknown)']").first()).isVisible()
        assertThat(card.locator("[aria-label*='2 (total unknown)']").first()).isVisible()
        captureEvidence("worldmark-card-phone-dark", stable = true)
        fun toggle(domain: String) = page.locator("#worldmark-ring-$domain").clickCompose(requireWholeBounds = true)
        toggle("AIRPORTS")
        member("AIRPORTS-0", "FRA")
        member("AIRPORTS-1", "KRK")
        val lastAirport = checkNotNull(member("AIRPORTS-2", "CDG").boundingBox())
        assertTrue(lastAirport.y + lastAirport.height <= 770)
        captureEvidence("worldmark-airports-phone-dark", stable = true)
        fun checkPlace(rowId: String, panelId: String, name: String, closeId: String, capture: () -> Unit) {
            val row = page.locator("#worldmark-member-$rowId")
            row.clickCompose(requireWholeBounds = true)
            val panel = page.locator("#$panelId")
            panel.getByText(name).first().waitFor()
            capture()
            page.locator("#$closeId").clickCompose(requireWholeBounds = true)
            page.waitForCondition { panel.count() == 0 }
            row.waitFor()
            assertEquals(overviewUrl, page.url())
        }
        checkPlace("AIRPORTS-0", "discovery-airport-card", "Frankfurt Airport", "discovery-card-close") {
            captureEvidence("worldmark-airport-detail-phone-dark", stable = true)
        }
        toggle("AIRPORTS")
        page.waitForCondition { page.locator("#worldmark-member-AIRPORTS-1").count() == 0 }
        toggle("COUNTRIES")
        member("COUNTRIES-1", "Germany")
        checkPlace("COUNTRIES-1", "overview-country-panel", "Germany", "overview-country-close") {
            captureEvidence("worldmark-country-detail-phone-dark", stable = true)
        }
        toggle("PLACES")
        page.waitForCondition { page.locator("#worldmark-member-COUNTRIES-1").count() == 0 }
        val names = examples.map { it.asJsonObject["name"].asString }.sortedBy { it.lowercase() }
        names.forEachIndexed { index, name -> member("PLACES-$index", name) }
        page.locator("#worldmark-member-PLACES-0").clickCompose(requireWholeBounds = true)
        page.locator("#discovery-sight-open-full").waitFor()
        val firstSight = names.first()
        page.locator("#discovery-sight-card").getByText(firstSight).first().waitFor()
        captureEvidence("worldmark-sight-detail-phone-dark", stable = true)
        page.locator("#discovery-card-close").clickCompose(requireWholeBounds = true)
        page.waitForCondition { page.locator("#discovery-sight-card").count() == 0 }
        toggle("PLACES")
        val info = page.locator("#worldmark-info")
        info.clickCompose(requireWholeBounds = true)
        val legend = page.getByText("Your rarest find gives each ring")
        legend.waitFor()
        info.clickCompose(requireWholeBounds = true)
        page.waitForCondition { legend.count() == 0 }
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
        page.getByText("Every new aircraft type in your flight history").waitFor()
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

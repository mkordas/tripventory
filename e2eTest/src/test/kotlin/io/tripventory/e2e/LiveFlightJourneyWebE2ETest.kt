package io.tripventory.e2e

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class LiveFlightJourneyWebE2ETest : WebE2ESupport() {
    private val localFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    private fun seedFlightId(
        number: String, origin: String, destination: String, departure: String, arrival: String, status: String = "COMPLETED"
    ): String = JsonParser.parseString(
        seedManualFlight(number, origin, destination, departure, arrival, status = status)
    ).asJsonObject.get("id").asString

    @Test
    @Tag("smoke")
    fun `desktop opens Live Flight Journey from flight detail with replay controls`() = withFailureArtifact {
        val flightId = seedFlightId("LO3004", "KRK", "CDG", "2025-06-15T08:00", "2025-06-15T10:30")
        page.navigate("$webBaseUrl/#/flights/$flightId")
        val openBtn = page.locator("#flight-detail-open-journey")
        openBtn.waitFor()
        val loadedJourney = page.waitForResponse({
            it.status() == 200 && it.request().method() == "GET" &&
                it.url().endsWith("/api/v1/flights/$flightId/journey")
        }) { openBtn.clickCompose() }
        val journeyJson = JsonParser.parseString(loadedJourney.text()).asJsonObject
        assertTrue((journeyJson.getAsJsonArray("flownTrack")?.size() ?: 0) < 2,
            "The synthetic historical flight must not have a recorded track.")
        page.waitForCondition { page.url().contains("/journey") }

        page.locator("#flight-journey-map").waitFor()
        page.locator("#flight-journey-top-bar").waitFor()
        page.locator("#flight-journey-panel").waitFor()
        page.locator("#flight-journey-replay-controls").waitFor()
        // Wait for Compose layout geometry to settle instead of fixed sleep.
        page.waitForCondition {
            val mapBox = page.locator("#flight-journey-map").boundingBox()
            val topBox = page.locator("#flight-journey-top-bar").boundingBox()
            mapBox != null && mapBox.width > 100 && topBox != null && topBox.width > 100
        }
        val arrival = page.locator("#flight-journey-arrival-value")
        arrival.waitFor()
        assertTrue(arrival.getAttribute("aria-label")?.let { label -> label.startsWith("Actual ") && Regex("\\d{2}:\\d{2}").containsMatchIn(label) } == true,
            "The complete actual arrival clock must remain accessible.")
        val itinerary = page.locator("#flight-journey-details-card")
        val planOrigin = page.locator("#flight-journey-plan-origin")
        val planDestination = page.locator("#flight-journey-plan-destination")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(itinerary).containsText("Flight plan")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(planOrigin).containsText("KRK")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(planDestination).containsText("CDG")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(planOrigin).containsText("Scheduled")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(planDestination).containsText("Scheduled")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-journey-plan-distance")).containsText("Direct distance")
        page.waitForCondition {
            val first = planOrigin.boundingBox()
            val last = planDestination.boundingBox()
            first != null && last != null && first.y + first.height <= last.y
        }
        captureEvidence("flight-journey-wide-dark")

        // Before replay, the day/night control still toggles the current map.
        val dayNight = page.locator("#journey-control-day-night")
        dayNight.waitFor()
        val initialDayNight = dayNight.getAttribute("aria-selected")
        dayNight.clickCompose()
        page.waitForCondition { dayNight.getAttribute("aria-selected") != initialDayNight }
        dayNight.clickCompose()
        page.waitForCondition { dayNight.getAttribute("aria-selected") == initialDayNight }

        // Exercise replay speed cycle and play/pause and verify real UI state transitions.
        val speedBtn = page.locator("#journey-replay-speed")
        val initialSpeed = speedBtn.textContent().orEmpty()
        speedBtn.clickCompose()
        page.waitForCondition { speedBtn.textContent().orEmpty() != initialSpeed }
        val playPause = page.locator("#journey-replay-play-pause")
        val slider = page.locator("#journey-replay-slider")
        val beforeValue = slider.getAttribute("aria-valuenow")?.toDoubleOrNull() ?: 1.0
        playPause.clickCompose()
        page.waitForCondition {
            val current = slider.getAttribute("aria-valuenow")?.toDoubleOrNull() ?: beforeValue
            current < beforeValue || current > 0.05
        }
        playPause.clickCompose()
        captureEvidence("flight-journey-replay-wide-dark")

        // An estimated historical route has no trustworthy instant per replay frame.
        // Never paint today's day/night shading over that route or leave a dead control.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(dayNight).hasCount(0)
        val fitRoute = page.locator("#journey-control-fit-route")
        fitRoute.clickCompose()
        assertTrue(fitRoute.getAttribute("aria-selected") == "true", "Fit route must report selected state")

        // Back returns cleanly to Flight Detail.
        page.locator("#flight-journey-back").clickCompose()
        page.waitForCondition { page.url().contains("#/flights/$flightId") && !page.url().contains("/journey") }
    }

    @Test
    @Tag("smoke")
    fun `personal archive rejects synthetic points without claiming a successful save`() = withFailureArtifact {
        val id = seedFlightId("LO3004", "KRK", "CDG", "2025-06-15T08:00", "2025-06-15T10:30")
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        page.locator("#flight-journey-map").waitFor()
        val response = page.waitForResponse({ it.request().method() == "POST" &&
            it.url().endsWith("/api/v1/flights/$id/journey/archive") }) {
            page.locator("#journey-download").clickCompose()
        }
        assertTrue(response.status() == 200)
        assertTrue(JsonParser.parseString(response.text()).asJsonObject.get("archiveState").asString == "RESTRICTED")
        page.locator("#journey-message-archive_restricted").waitFor()
        captureEvidence("flight-journey-archive-unavailable-wide")
        // Desktop mouse must also dismiss the inline notice card.
        page.locator("#journey-message-close").clickComposeAndDismiss()
        assertTrue(page.locator("#flight-journey-map").isVisible)
    }

    // The test uses a real touch context. Compose renders inline overlay semantics over
    // the canvas, so deliver a real tap at the settled bounds and require dismissal.
    private fun tapAndDismissJourneyAction(selector: String) {
        val action = page.locator(selector)
        assertTrue(action.isEnabled, "Journey overlay action must be enabled: $selector")
        action.tapCompose(bottomInset = 10.0)
        action.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `prepared route survives reload offline and disappears after authoritative flight deletion`() = withFailureArtifact {
        val now = Instant.now()
        val dep = now.minusSeconds(1800).atZone(ZoneId.of("Europe/Warsaw")).format(localFmt)
        val arr = now.plusSeconds(5400).atZone(ZoneId.of("Europe/Paris")).format(localFmt)
        val id = seedFlightId("LO3004", "KRK", "CDG", dep, arr, status = "PLANNED")
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        page.locator("#flight-journey-map").waitFor()
        page.locator("#journey-download").tapCompose(bottomInset = 10.0)
        // The confirmation appears only after the account-scoped offline storage has persisted the itinerary.
        page.locator("#journey-message-pack_ready, #journey-message-route_only").waitFor()
        tapAndDismissJourneyAction("#journey-message-close")
        // A stored itinerary exposes management; remove it only on an explicit second action.
        page.locator("#journey-manage-pack").tapCompose(bottomInset = 10.0)
        tapAndDismissJourneyAction("#journey-remove-pack")
        page.locator("#journey-message-removed").waitFor()
        tapAndDismissJourneyAction("#journey-message-close")
        page.locator("#journey-download").tapCompose(bottomInset = 10.0)
        page.locator("#journey-message-pack_ready, #journey-message-route_only").waitFor()
        tapAndDismissJourneyAction("#journey-message-close")

        val endpoint = "**/api/v1/flights/$id/journey"
        var outages = 0
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.route(endpoint) { route ->
            outages++
            route.abort("internetdisconnected")
        }
        page.reload()
        // The browser engine must actually report the aborted exact journey GET,
        // not an unrelated UI error or a mocked successful response.
        page.waitForCondition {
            failedApiRequests.any { it.startsWith("GET ") &&
                it.endsWith("/api/v1/flights/$id/journey: net::ERR_INTERNET_DISCONNECTED") }
        }
        page.locator("#flight-journey-map").waitFor()
        page.locator("#flight-journey-retry").waitFor()
        page.locator("#journey-manage-pack").waitFor()
        assertTrue(outages > 0, "Journey API must really be unavailable after reload")
        captureEvidence("flight-journey-offline-phone-dark")
        page.unroute(endpoint)
        failedApiRequests.removeAll { it.endsWith("/api/v1/flights/$id/journey: net::ERR_INTERNET_DISCONNECTED") }

        val deletion = httpClient.send(backendRequest("/api/v1/flights/$id").DELETE().build(),
            java.net.http.HttpResponse.BodyHandlers.discarding())
        assertTrue(deletion.statusCode() == 204)
        val deletedJourneyUrl = backendRequest("/api/v1/flights/$id/journey").build().uri().toString()
        expectedNotFoundResourceUrls += deletedJourneyUrl
        val missing = page.waitForResponse(
            { response -> response.request().method() == "GET" && response.url() == deletedJourneyUrl },
            { page.reload() },
        )
        assertTrue(missing.status() == 404, "The removed flight must return an authoritative 404")
        page.locator("#flight-journey-not-found").waitFor()
        assertTrue(!page.locator("#flight-journey-map").isVisible, "A removed flight cannot remain visible from a saved plan")
    }

    /** The actual 18dp airplane glyph has a central fuselage and two wings in
     * the 48dp target. Contrast is relative to the surrounding button surface,
     * so light/dark themes work and map pixels alone do not admit an input. */
    private fun flightControlInk(image: java.awt.image.BufferedImage): Boolean {
        fun luminance(x: Double, y: Double): Double {
            val rgb = image.getRGB((x * (image.width - 1)).toInt(), (y * (image.height - 1)).toInt())
            return (((rgb ushr 16) and 255) + ((rgb ushr 8) and 255) + (rgb and 255)) / 3.0
        }
        val surroundings = listOf(luminance(0.5, 0.22), luminance(0.22, 0.5), luminance(0.78, 0.5), luminance(0.5, 0.78)).sorted()
        val background = (surroundings[1] + surroundings[2]) / 2
        fun ink(x: Double, y: Double) = kotlin.math.abs(luminance(x, y) - background) >= 65
        val fuselage = listOf(0.32, 0.37, 0.42, 0.47, 0.52, 0.57, 0.62, 0.67).count { y ->
            listOf(0.47, 0.50, 0.53).any { ink(it, y) }
        }
        val wings = listOf(0.42, 0.44, 0.46, 0.48, 0.50, 0.52, 0.54, 0.56).any { y ->
            listOf(0.35, 0.38, 0.41, 0.44).any { ink(it, y) } && listOf(0.56, 0.59, 0.62, 0.65).any { ink(it, y) }
        }
        return fuselage >= 5 && wings
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Flight Mode opens from the map and returns to the compact Explore toolbar`() = withFailureArtifact {
        val chromium = sessionBrowser.browserType().name() == "chromium"
        if (chromium) {
            // Fixed near the Taj Mahal, independent of the test runner's location.
            context.setGeolocation(com.microsoft.playwright.options.Geolocation(27.2251, 78.0421))
            context.grantPermissions(listOf("geolocation"))
        }
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-sight-map").waitFor()
        val entry = page.locator("#explore-flight-mode")
        // The clickable map controls move when the phone dock settles; a
        // semantic-only rectangle previously hit 32 px above the painted icon.
        val button = entry.requireStablePaintedBounds(
            verticalInset = 0.0, containerId = "explore-sight-map",
            minimumTargetHeight = 47.5, paintReady = ::flightControlInk
        )
        assertTrue(entry.isEnabled)
        page.mouse().click(button.x + button.width / 2.0, button.y + button.height / 2.0)
        val panel = page.locator("#flight-window-panel")
        panel.waitFor()
        val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        val bounds = checkNotNull(panel.boundingBox())
        assertTrue(bounds.y >= list.y - 1 && bounds.y + bounds.height <= list.y + list.height + 1,
            "Flight mode panel must fit above navigation")
        val closeBtn = panel.locator("#flight-window-close")
        closeBtn.waitFor()
        if (chromium) {
            panel.locator("#flight-window-sight").waitFor()
            panel.locator("#explore-solar-events").waitFor()
            val settledBounds = checkNotNull(panel.boundingBox())
            assertTrue(settledBounds.y >= list.y - 1 && settledBounds.y + settledBounds.height <= list.y + list.height + 1,
                "Flight mode controls, nearby sight and solar times must fit above navigation")
            for (id in listOf("flight-window-close", "flight-window-follow", "flight-window-side-both",
                "flight-window-side-left", "flight-window-side-right")) {
                val control = checkNotNull(panel.locator("#$id").boundingBox())
                assertTrue(control.x >= settledBounds.x - 1 && control.x + control.width <= settledBounds.x + settledBounds.width + 1,
                    "$id must be fully visible inside the window controls")
            }
            val follow = panel.locator("#flight-window-follow")
            follow.clickComposeInMainList()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(follow).containsText("Follow me")
            follow.clickComposeInMainList()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(follow).containsText("Explore freely")
            page.locator("#flight-window-regional-map").waitFor()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-window-regional-map")).isVisible()
            captureEvidence("flight-journey-window-phone-dark")
        }
        closeBtn.clickCompose()
        panel.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#explore-omni-search").waitFor()
        entry.waitFor()
    }

    @Test
    @Tag("smoke")
    fun `active journey retains its map and resumes polling after connectivity returns`() = withFailureArtifact {
        val now = Instant.now()
        val dep = now.minusSeconds(3600).atZone(ZoneId.of("Europe/Warsaw")).format(localFmt)
        val arr = now.plusSeconds(4500).atZone(ZoneId.of("Europe/Paris")).format(localFmt)
        val id = seedFlightId("LO3004", "KRK", "CDG", dep, arr, status = "PLANNED")
        var requests = 0
        var offline = false
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.clock().install()
        page.route("**/api/v1/flights/$id/journey") { route ->
            requests++
            if (offline) {
                route.abort("internetdisconnected")
            } else {
                val response = route.fetch()
                val body = JsonParser.parseString(response.text()).asJsonObject
                body.addProperty("pollAfterSeconds", 30)
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setResponse(response).setBody(body.toString()))
            }
        }
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        val map = page.locator("#flight-journey-map")
        map.waitFor()
        offline = true
        page.clock().fastForward(31_000)
        val retry = page.locator("#flight-journey-retry")
        retry.waitFor()
        assertTrue(map.isVisible)
        offline = false
        val injected = failedApiRequests.filter { it.startsWith("GET ") &&
            it.endsWith("/api/v1/flights/$id/journey: net::ERR_INTERNET_DISCONNECTED") }
        assertTrue(injected.isNotEmpty(), "The deliberate journey outage must reach the client")
        failedApiRequests.removeAll(injected.toSet())
        page.clock().fastForward(65_000)
        page.waitForCondition { requests >= 3 && !retry.isVisible }
        assertTrue(map.isVisible)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone displays map-first Live Flight Journey without bottom bar clipping`() = withFailureArtifact {
        val now = Instant.now()
        val dep = now.minusSeconds(3600).atZone(ZoneId.of("Europe/Warsaw")).format(localFmt)
        val arr = now.plusSeconds(4500).atZone(ZoneId.of("Europe/Paris")).format(localFmt)
        val flightId = seedFlightId("LO3004", "KRK", "CDG", dep, arr, status = "PLANNED")

        page.navigate("$webBaseUrl/#/flights/$flightId/journey")
        page.locator("#flight-journey-map").waitFor()
        page.locator("#flight-journey-top-bar").waitFor()
        page.locator("#flight-journey-panel").waitFor()
        page.locator("#journey-control-day-night").waitFor()
        val viewport = requireNotNull(page.viewportSize())
        page.waitForCondition {
            val box = page.locator("#flight-journey-panel").boundingBox()
            box != null && box.y + box.height <= viewport.height + 2.0
        }
        assertTrue(page.locator("#navigation-flights").count() == 0, "Bottom navigation must stay hidden on journey route")

        val panelBox = page.locator("#flight-journey-panel").boundingBox()
        assertTrue(panelBox != null && panelBox.y + panelBox.height <= viewport.height + 2.0, "Panel must fit inside phone viewport: box=$panelBox vp=$viewport")
        captureEvidence("flight-journey-phone-dark")

        // Verify narrow 360px layout as well without fixed sleeps.
        page.setViewportSize(360, 800)
        page.waitForCondition {
            val box = page.locator("#flight-journey-panel").boundingBox()
            val arrivalBox = page.locator("#flight-journey-arrival-value").boundingBox()
            box != null && box.width <= 361.0 && box.y + box.height <= 802.0 &&
                arrivalBox != null && arrivalBox.x >= 0.0 && arrivalBox.x + arrivalBox.width <= 360.0
        }
        val narrowBox = page.locator("#flight-journey-panel").boundingBox()
        assertTrue(narrowBox != null && narrowBox.y + narrowBox.height <= 802.0, "Panel must fit inside 360x800 viewport: box=$narrowBox")
        val arrival = page.locator("#flight-journey-arrival-value")
        val arrivalBox = checkNotNull(arrival.boundingBox())
        assertTrue(arrivalBox.x >= 0.0 && arrivalBox.x + arrivalBox.width <= 360.0 &&
            arrivalBox.y + arrivalBox.height <= 800.0, "Arrival value must remain inside the narrow viewport.")
        val header = checkNotNull(page.locator("#flight-journey-top-bar").boundingBox())
        val download = checkNotNull(page.locator("#journey-download").boundingBox())
        val controls = checkNotNull(page.locator("#journey-control-follow").boundingBox())
        assertTrue(download.width >= 48 && download.x + download.width <= 360.0,
            "The download action must be fully usable on a compact phone")
        assertTrue(header.y + header.height <= controls.y, "Follow must not overlap the header")
        captureEvidence("flight-journey-phone-360-dark")
    }

    /** Synthetic recorded crossing: real contract, invented telemetry, no provider call. */
    private fun fulfilRecordedAtlantic(id: String) = page.route("**/api/v1/flights/$id/journey") { route ->
        fun point(progress: Double): Pair<Double, Double> {
            val (a, b) = listOf(51.47 to -0.4543, 40.6413 to -73.7781).map { (lat, lon) ->
                val y = Math.toRadians(lat); val x = Math.toRadians(lon)
                doubleArrayOf(cos(y) * cos(x), cos(y) * sin(x), sin(y))
            }
            val angle = acos(a.indices.sumOf { a[it] * b[it] })
            val p = DoubleArray(3) { (sin((1 - progress) * angle) * a[it] + sin(progress * angle) * b[it]) / sin(angle) }
            return Math.toDegrees(asin(p[2])) to Math.toDegrees(atan2(p[1], p[0]))
        }
        val departure = Instant.parse("2025-10-15T16:20:00Z")
        val track = (0..120).joinToString(",") { i ->
            val (lat, lon) = point(i / 120.0)
            """{"recordedAtUtc":"${departure.plusSeconds(i * 230L)}","latitude":$lat,"longitude":$lon,"altitudeMeters":11300,"groundSpeedKmh":880}"""
        }
        route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setContentType("application/json").setBody("""{
            "flightId":"$id","flightNumber":"TV117","status":"COMPLETED","positionSource":"RECORDED_TRAJECTORY","phase":"LANDED",
            "origin":{"iataCode":"LHR","name":"London Heathrow","cityName":"London","latitude":51.47,"longitude":-0.4543},
            "destination":{"iataCode":"JFK","name":"New York JFK","cityName":"New York","latitude":40.6413,"longitude":-73.7781},
            "currentPosition":{"latitude":40.6413,"longitude":-73.7781},"flownTrack":[$track],
            "actualDepartureUtc":"$departure","actualArrivalUtc":"${departure.plusSeconds(27600)}",
            "progress":{"distanceTraveledKm":5540,"distanceRemainingKm":0,"totalDistanceKm":5540,"progressFraction":1,"distanceBasis":"RECORDED_TRACK"},
            "replayAvailable":true,"aircraftTypeCode":"B789","evaluatedAtUtc":"2025-10-16T08:00:00Z","archiveState":"SAVED"}"""))
    }

    private fun seekReplay(fraction: Double) {
        val slider = checkNotNull(page.locator("#journey-replay-slider").boundingBox())
        page.mouse().click(slider.x + slider.width * fraction, slider.y + slider.height / 2)
    }

    /** Software rendering in CI is slow, so wait for the picture itself to stop changing instead of a fixed time. */
    private fun waitForStillGlobe() {
        val box = checkNotNull(page.locator("#flight-journey-map").boundingBox())
        val shot = com.microsoft.playwright.Page.ScreenshotOptions().setClip(box.x, box.y, box.width, box.height)
        var previous = page.screenshot(shot)
        var stable = 0
        page.waitForCondition {
            val next = page.screenshot(shot)
            stable = if (next.contentEquals(previous)) stable + 1 else 0
            previous = next
            stable >= 2
        }
    }

    /** Compose popup semantics can precede its animated canvas content. Wait for
     * the real item pixels as well as geometry, then send exactly one pointer action. */
    private fun awaitPaintedMenuItem(item: com.microsoft.playwright.Locator) {
        item.waitFor()
        var previous: ByteArray? = null
        var stable = 0
        var stableSince = 0L
        page.waitForCondition {
            val box = item.boundingBox()
            if (box == null || box.width <= 0 || box.height <= 0) {
                previous = null
                stable = 0
                stableSince = 0L
                false
            } else {
                val frame = page.screenshot(com.microsoft.playwright.Page.ScreenshotOptions()
                    .setClip(box.x, box.y, box.width, box.height))
                if (previous?.contentEquals(frame) == true) stable++ else {
                    stable = 0
                    stableSince = System.nanoTime()
                }
                previous = frame
                stable >= 2 && System.nanoTime() - stableSince >= 200_000_000L
            }
        }
    }

    private fun selectGlobeCamera(mode: String, mobile: Boolean = false) {
        val button = page.locator("#journey-control-camera")
        if (mobile) button.tapCompose(bottomInset = 10.0) else button.clickCompose()
        val item = page.locator("#journey-control-$mode")
        awaitPaintedMenuItem(item)
        if (mobile) item.tapCompose(bottomInset = 10.0) else item.clickCompose()
        item.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
    }

    private fun selectGlobeStyle(mode: String, mobile: Boolean = false) {
        val button = page.locator("#journey-control-style")
        if (mobile) button.tapCompose(bottomInset = 10.0) else button.clickCompose()
        val item = page.locator("#journey-style-$mode")
        awaitPaintedMenuItem(item)
        if (mobile) item.tapCompose(bottomInset = 10.0) else item.clickCompose()
        item.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone turns the journey into a globe and flies behind the aircraft`() = withFailureArtifact {
        val id = seedFlightId("LO3004", "KRK", "CDG", "2025-06-15T08:00", "2025-06-15T10:30")
        fulfilRecordedAtlantic(id)
        // The flight is synthetic, so its airports are too; their countries give the flags.
        page.route("**/api/v1/airports/snapshot*") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setContentType("application/json").setBody("""{"version":"journey-flags","airports":[
                {"geoEntityId":"30000000-0000-4000-8000-000000001271","lifecycleStatus":"ACTIVE","iataCode":"LHR","name":"London Heathrow","cityName":"London","countryName":"United Kingdom","latitude":51.47,"longitude":-0.4543},
                {"geoEntityId":"30000000-0000-4000-8000-000000001272","lifecycleStatus":"ACTIVE","iataCode":"JFK","name":"New York JFK","cityName":"New York","countryName":"United States","latitude":40.6413,"longitude":-73.7781}]}"""))
        }
        // The harness asks for reduced motion when it records evidence; this test needs every control, the film included.
        page.emulateMedia(com.microsoft.playwright.Page.EmulateMediaOptions().setReducedMotion(com.microsoft.playwright.options.ReducedMotion.NO_PREFERENCE))
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        page.locator("#flight-journey-map").waitFor()
        page.locator("#journey-view-globe").tapCompose(bottomInset = 10.0)
        page.locator("#journey-control-flags").tapCompose(bottomInset = 10.0)
        val cameraButton = page.locator("#journey-control-camera")
        cameraButton.waitFor()
        waitForStillGlobe()
        page.locator("#flight-journey-phase").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-journey-phase")).not().containsText("Replay")
        seekReplay(0.45)
        waitForStillGlobe()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-journey-phase")).containsText("Replay")
        captureEvidence("flight-journey-globe-phone-dark")

        selectGlobeCamera("chase", mobile = true)
        waitForStillGlobe()
        captureEvidence("flight-journey-globe-chase-phone-dark")

        page.setViewportSize(360, 800)
        // The browser viewport changes synchronously, but the Compose canvas and
        // its anchored controls re-layout asynchronously. Wait for the new layout
        // and actual pixels before sending the single touch to open the menu.
        page.waitForCondition {
            val map = page.locator("#flight-journey-map").boundingBox()
            val button = cameraButton.boundingBox()
            map != null && button != null && map.x >= 0.0 &&
                map.x + map.width <= 361.0 && map.width >= 350.0 &&
                kotlin.math.abs(map.x + map.width - button.x - button.width - 12.0) <= 2.0
        }
        waitForStillGlobe()
        awaitPaintedMenuItem(cameraButton)
        selectGlobeCamera("fit-route", mobile = true)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(cameraButton)
            .hasAttribute("aria-label", "Fit route")
        waitForStillGlobe()
        val header = checkNotNull(page.locator("#flight-journey-top-bar").boundingBox())
        val options = checkNotNull(page.locator("#journey-view").boundingBox())
        val telemetry = checkNotNull(page.locator("#flight-journey-telemetry-pill").boundingBox())
        val speed = page.locator("#flight-journey-telemetry-speed")
        val altitude = page.locator("#flight-journey-telemetry-altitude")
        assertTrue(speed.getAttribute("aria-label").orEmpty().endsWith("km/h"), "Speed unit must remain available")
        assertTrue(altitude.getAttribute("aria-label").orEmpty().endsWith(" m"), "Altitude unit must remain available")
        for (metric in listOf(speed, altitude)) {
            val bounds = checkNotNull(metric.boundingBox())
            assertTrue(bounds.x >= telemetry.x - 1 && bounds.x + bounds.width <= telemetry.x + telemetry.width + 1 &&
                bounds.y >= telemetry.y - 1 && bounds.y + bounds.height <= telemetry.y + telemetry.height + 1,
                "Telemetry units must fit inside the pill")
        }
        val controls = listOf("camera", "style", "day-night", "flags", "cinematic")
            .map { checkNotNull(page.locator("#journey-control-$it").boundingBox()) } + options
        assertTrue(header.y + header.height <= options.y, "View options must not overlap the header")
        assertTrue(controls.all { it.width >= 48 && it.height >= 48 && it.x >= 0 && it.x + it.width <= 360 }, "Every globe control must be a full touch target")
        for ((i, a) in (controls + telemetry).withIndex()) for (b in (controls + telemetry).drop(i + 1)) {
            assertTrue(a.x + a.width <= b.x + 1 || b.x + b.width <= a.x + 1 || a.y + a.height <= b.y + 1 || b.y + b.height <= a.y + 1,
                "Globe overlays must not overlap: ${a.x},${a.y} and ${b.x},${b.y}")
        }
        captureEvidence("flight-journey-globe-phone-360-dark")

        // The flat map keeps its own controls and the same moment of the flight.
        page.locator("#journey-view-map").tapCompose(bottomInset = 10.0)
        cameraButton.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#journey-control-day-night").waitFor()
    }

    @Test
    @Tag("mobile")
    @Tag("touch")
    fun `reduced motion offers no film and offline keeps the atlas`() = withFailureArtifact {
        val id = seedFlightId("LO3004", "KRK", "CDG", "2025-06-15T08:00", "2025-06-15T10:30")
        fulfilRecordedAtlantic(id)
        page.emulateMedia(com.microsoft.playwright.Page.EmulateMediaOptions().setReducedMotion(com.microsoft.playwright.options.ReducedMotion.REDUCE))
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        page.locator("#flight-journey-map").waitFor()
        page.locator("#journey-view-globe").tapCompose(bottomInset = 10.0)
        page.locator("#journey-control-camera").waitFor()
        waitForStillGlobe()
        assertEquals(0, page.locator("#journey-control-cinematic").count(), "A self-moving camera must not be offered")

        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.context().setOffline(true)
        try {
            selectGlobeStyle("satellite", mobile = true)
            // The pictures were never loaded, so the control goes back to what is really shown.
            waitForStillGlobe()
            page.getByLabel("Globe style: Atlas").first().waitFor()
            page.locator("#journey-control-camera").waitFor()
        } finally {
            page.context().setOffline(false)
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop globe answers keyboard wheel and drag and stays still when left alone`() = withFailureArtifact {
        val id = seedFlightId("LO3004", "KRK", "CDG", "2025-06-15T08:00", "2025-06-15T10:30")
        fulfilRecordedAtlantic(id)
        page.navigate("$webBaseUrl/#/flights/$id/journey")
        page.locator("#flight-journey-map").waitFor()
        page.locator("#journey-view-globe").clickCompose()
        page.locator("#journey-control-camera").waitFor()
        waitForStillGlobe()
        page.locator("#flight-journey-phase").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-journey-phase")).not().containsText("Replay")
        seekReplay(0.6)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-journey-phase")).containsText("Replay")
        selectGlobeCamera("overview")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#journey-control-camera"))
            .hasAttribute("aria-label", "Whole Earth")
        waitForStillGlobe()
        captureEvidence("flight-journey-globe-wide-dark")

        // Pictures load only now; the journey and the camera stay where they were.
        selectGlobeStyle("satellite")
        page.getByLabel("Globe style: Satellite").first().waitFor()
        waitForStillGlobe()
        captureEvidence("flight-journey-globe-satellite-wide-dark")
        selectGlobeStyle("night")
        page.getByLabel("Globe style: City lights").first().waitFor()
        assertEquals(0, page.locator("#journey-control-day-night").count(), "Staged light has no hour to switch")
        selectGlobeStyle("sunset")
        page.getByLabel("Globe style: Sunset").first().waitFor()
        waitForStillGlobe()
        captureEvidence("flight-journey-globe-sunset-wide-dark")
        selectGlobeStyle("atlas")
        page.getByLabel("Globe style: Atlas").first().waitFor()
        waitForStillGlobe()

        val box = checkNotNull(page.locator("#flight-journey-map").boundingBox())
        val shot = com.microsoft.playwright.Page.ScreenshotOptions().setClip(box.x, box.y, box.width, box.height)
        val x = box.x + box.width / 2; val y = box.y + box.height * 0.7
        fun changes(what: String, act: () -> Unit) {
            val before = page.screenshot(shot)
            act()
            waitForStillGlobe()
            assertTrue(!page.screenshot(shot).contentEquals(before), "$what must move the globe")
        }
        changes("Dragging") { page.mouse().move(x, y); page.mouse().down(); page.mouse().move(x + 60, y); page.mouse().move(x + 140, y + 20); page.mouse().up() }
        changes("The wheel") { page.mouse().wheel(0.0, -240.0) }
        changes("The keyboard") { page.keyboard().press("ArrowLeft") }
        changes("Fitting the route") { selectGlobeCamera("fit-route") }
    }
}

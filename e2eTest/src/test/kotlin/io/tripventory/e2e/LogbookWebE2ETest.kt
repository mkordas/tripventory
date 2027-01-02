package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.Route
import com.microsoft.playwright.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.regex.Pattern

class LogbookWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `private list entries can be edited and explicitly erased`() = withFailureArtifact {
        val path = "/api/v1/account/memories"
        fun request(method: String, button: String) {
            val response = page.waitForResponse({ response ->
                response.request().method() == method && response.url().contains(path)
            }) { page.locator("#$button").clickComposeInMainList() }
            assertEquals(if (method == "DELETE") 204 else 200, response.status())
        }
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        request("GET", "memory-toggle")
        val note = page.locator("#memory-text")
        page.locator("#memory-new").clickComposeInMainList()
        page.fillCompose("Private note", "Sunrise by the river", "memory-note", inMainList = true)
        page.fillCompose("List name (optional)", "Quiet mornings", "memory-list", inMainList = true)
        val wrap = page.locator("#logbook-wrap-toggle")
        assertThat(wrap).isDisabled()
        assertThat(page.locator("#memory-toggle")).isDisabled()
        assertThat(page.locator("#logbook-wrap-range")).hasCount(0)
        captureResponsiveEvidence("logbook-memory-wide", "logbook-memory-phone", page.locator("#memory-toggle"))
        request("PUT", "memory-save")
        assertThat(note).hasText("Sunrise by the river")
        assertThat(wrap).isEnabled()
        wrap.clickComposeInMainList()
        val range = page.locator("#logbook-wrap-range")
        assertThat(range).isVisible()
        assertThat(range).not().containsText("Sunrise by the river")
        assertThat(range).not().containsText("Quiet mornings")
        assertThat(note).hasCount(0)
        wrap.clickComposeInMainList()
        request("GET", "memory-toggle")
        page.locator("#memory-edit").clickComposeInMainList()
        page.fillCompose("Private note", "Sunrise by the lake", "memory-note", inMainList = true)
        request("PUT", "memory-save")
        assertThat(note).hasText("Sunrise by the lake")
        page.locator("#memory-delete").clickComposeInMainList()
        assertThat(note).hasCount(1)
        request("DELETE", "memory-confirm")
        assertThat(page.locator("#memory-new")).isVisible()
        assertThat(note).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `a future capsule uses the browser time zone and stays sealed on the server`() = withFailureArtifact {
        val path = "/api/v1/account/memories"
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val zone = page.evaluate("Intl.DateTimeFormat().resolvedOptions().timeZone") as String
        val day = LocalDate.now(ZoneId.of(zone)).plusDays(2)
        page.waitForResponse({ it.request().method() == "GET" && it.url().endsWith(path) }) {
            page.locator("#memory-toggle").clickComposeInMainList()
        }
        page.locator("#memory-new").clickComposeInMainList()
        page.fillCompose("Private note", "Sealed synthetic note", "memory-note", inMainList = true)
        val hint = page.getByText("Choose a future day. The note opens at the start of that day in the ${zone.replace('_', ' ')} time zone. No notification will be sent.")
        hint.scrollComposeInMainList()
        assertThat(hint).isVisible()
        page.selectDate("memory-unlock", day.toString(), openFromMainList = true)
        // The inline calendar collapses after selecting the day. The Save button
        // moves by the height of that grid; do not click its old physical position.
        val hidden = Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        page.locator("#memory-unlock-day-${day.dayOfMonth}").waitFor(hidden)
        page.locator("#memory-unlock-step-year").waitFor(hidden)
        val selectedDay = day.format(java.time.format.DateTimeFormatter.ofPattern("MMMM d, uuuu", java.util.Locale.ENGLISH))
        assertThat(page.locator("#memory-unlock")).containsText(selectedDay)
        val response = page.waitForResponse({ it.request().method() == "PUT" && it.url().contains("$path/") }) {
            page.locator("#memory-save").clickComposeInMainList(minimumStableMillis = 350L)
        }
        assertEquals(200, response.status())
        val sent = JsonParser.parseString(response.request().postData()).asJsonObject
        assertEquals(zone, sent.get("unlockZone").asString)
        assertEquals(day.toString(), sent.get("unlockOn").asString)
        val saved = JsonParser.parseString(response.text()).asJsonObject
        assertTrue(saved.get("locked").asBoolean)
        assertEquals(zone, saved.get("unlockZone").asString)
        assertEquals(day.toString(), saved.get("unlockOn").asString)
        assertEquals(day.atStartOfDay(ZoneId.of(zone)).toInstant(), java.time.Instant.parse(saved.get("unlockAt").asString))
        assertTrue(!saved.has("content") || saved.get("content").isJsonNull, "Sealed response must not expose its text")
        val id = saved.get("id").asString
        assertThat(page.locator("#memory-note")).hasCount(0)
        assertThat(page.locator("#memory-text")).hasCount(0)
        val reread = page.waitForResponse({ it.request().method() == "GET" && it.url().endsWith(path) }) {
            page.locator("#memory-refresh").clickComposeInMainList()
        }
        assertEquals(200, reread.status())
        val current = JsonParser.parseString(reread.text()).asJsonObject.getAsJsonArray("entries")
            .map { it.asJsonObject }.single { it.get("id").asString == id }
        assertTrue(current.get("locked").asBoolean)
        assertEquals(zone, current.get("unlockZone").asString)
        assertTrue(!current.has("content") || current.get("content").isJsonNull)
        assertThat(page.locator("#memory-text")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `failed save requires a fresh read and retains the same draft without duplicate writes`() = withFailureArtifact {
        val path = Pattern.compile(".*/api/v1/account/memories/[^/?]+$")
        val attempts = mutableListOf<Pair<String, String>>()
        var realWrites = 0
        val expectedErrors = mutableListOf<String>()
        val observedErrors = mutableListOf<String>()
        val expectedMessages = setOf(
            "Failed to load resource: the server responded with a status of 503 (Service Unavailable)",
            "Failed to load resource: the server responded with a status of 503 ()"
        )
        page.onConsoleMessage { message ->
            val url = expectedErrors.firstOrNull {
                it !in observedErrors || expectedErrors.count { expected -> expected == it } > observedErrors.count { observed -> observed == it }
            }
            if (url != null && message.type() == "error" && message.text() in expectedMessages &&
                (message.location() == url || message.location().startsWith("$url:")) &&
                consoleErrors.lastOrNull() == message.text()) {
                consoleErrors.removeAt(consoleErrors.lastIndex)
                observedErrors += url
            }
        }
        page.route(path) { route ->
            if (route.request().method() != "PUT") route.resume()
            else {
                val url = route.request().url()
                attempts += url to checkNotNull(route.request().postData())
                if (attempts.size == 2) {
                    // The actual backend commits; the browser receives a failed response.
                    val response = route.fetch()
                    assertEquals(200, response.status())
                    realWrites++
                }
                expectedErrors += url
                route.fulfill(Route.FulfillOptions().setStatus(503).setContentType("application/problem+json")
                    .setBody("""{"status":503,"detail":"Temporary failure"}"""))
            }
        }
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        page.locator("#memory-toggle").clickComposeInMainList()
        page.locator("#memory-new").clickComposeInMainList()
        page.fillCompose("Private note", "Recovered private draft", "memory-note", inMainList = true)
        val save = page.locator("#memory-save")
        // Deliver the actual browser connectivity event while keeping transport
        // reachable: a wrongly sent PUT would be counted by the interceptor.
        page.evaluate("window.dispatchEvent(new Event('offline'))")
        try {
            assertThat(page.locator("#offline-mode")).isVisible()
            save.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(page.locator("#memory-panel")).containsText("Unable to sync.")
            assertThat(page.locator("#memory-note")).isVisible()
            assertThat(save).isEnabled()
            assertEquals(0, attempts.size)
        } finally {
            page.evaluate("window.dispatchEvent(new Event('online'))")
        }
        // Both the inline failure and removal of the offline banner move Save.
        // Wait for the new layout before the single real click that sends the PUT.
        assertThat(page.locator("#offline-mode")).hasCount(0)
        save.clickComposeInMainList(minimumStableMillis = 350L)
        val retry = page.locator("#memory-refresh")
        assertThat(retry).hasText("Try again")
        assertThat(page.locator("#memory-note")).hasCount(0)
        assertEquals(1, attempts.size)
        assertEquals(0, realWrites)
        assertThat(page.locator("#logbook-wrap-toggle")).isDisabled()
        assertThat(page.locator("#memory-toggle")).isDisabled()
        retry.clickComposeInMainList()
        assertThat(save).isEnabled()
        assertEquals(1, attempts.size)
        // Do not refill the editor: its retained draft must produce the exact same request.
        save.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(retry).hasText("Try again")
        assertEquals(2, attempts.size)
        assertEquals(attempts[0], attempts[1])
        assertEquals(1, realWrites)
        retry.clickComposeInMainList()
        assertThat(page.locator("#memory-text")).hasText("Recovered private draft")
        assertThat(page.locator("#memory-note")).hasCount(0)
        assertEquals(2, attempts.size)
        page.waitForCondition { observedErrors.size >= 2 }
        assertEquals(expectedErrors.sorted(), observedErrors.sorted())
        expectedErrors.forEach { url -> assertTrue(serverErrorResponses.remove("503 PUT $url")) }
    }

    private fun seedHistory() {
        val today = LocalDate.now(ZoneId.of("Europe/Warsaw"))
        val anniversary = today.minusYears(4)
        seedManualFlight("LH1363", "KRK", "FRA", "${anniversary}T08:00", "${anniversary}T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "${anniversary.plusDays(2)}T12:00", "${anniversary.plusDays(2)}T13:40")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("polish")
    @Tag("touch")
    fun `touch selection opens a journey preview from Trips`() = withFailureArtifact {
        seedHistory()
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").tapCompose(bottomInset = 0.0)
        // The temporary offline notice shifts the Trips toolbar during initial sync.
        assertThat(page.getByText("Kopia offline nie została zaktualizowana. Spróbuj ponownie, aby zapisać aktualną kopię.")).hasCount(0)
        val openLogbook = page.locator("#open-logbook")
        openLogbook.scrollComposeInMainList(browserBottomInset = 156.0, minimumStableMillis = 700L)
        assertThat(openLogbook).isEnabled()
        val logbookTarget = openLogbook.requireStablePaintedBounds(browserBottomInset = 156.0,
            minimumTargetHeight = 47.0, minimumStableMillis = 700L)
        page.touchscreen().tap(logbookTarget.x + logbookTarget.width / 2.0, logbookTarget.y + logbookTarget.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/trips?view=logbook") }
        assertThat(page.locator("#logbook-title")).isVisible()
        val rows = page.locator("[id='logbook-entry']")
        assertThat(rows).hasCount(2)
        page.locator("#logbook-wrap-toggle").tapComposeInMainList()
        val create = page.locator("#logbook-wrap-go")
        val range = page.locator("#logbook-wrap-range")
        // Opening selection removes anniversaries. The first date then inserts a range
        // above the timeline, so wait for each layout and its actual selection count.
        assertThat(create).isDisabled()
        rows.first().tapComposeInMainList(minimumStableMillis = 350L)
        assertThat(range).containsText("Wybrano: 1")
        assertThat(create).isDisabled()
        rows.nth(1).tapComposeInMainList(minimumStableMillis = 350L)
        assertThat(range).containsText("Wybrano: 2")
        assertThat(create).isEnabled()
        create.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("logbook-selection-pl-phone", stable = true)
        create.tapComposeInMainList()
        assertThat(page.locator("#wrapped-counter")).isVisible()
        // The collector preview is present before its complete-history projection settles.
        // Keep the exact Polish screenshot tied to the settled state, not a loading banner.
        assertThat(page.getByText("Wczytywanie pełnej historii…", Page.GetByTextOptions().setExact(true))).hasCount(0)
        assertThat(page.getByText("Karty atlasu wymagają pełnej historii wizyt i marzeń.", Page.GetByTextOptions().setExact(true))).hasCount(0)
        assertThat(page.locator("#wrapped-atlas-retry")).hasCount(0)
        page.locator("#wrapped-preview").scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("logbook-journey-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `real history and anniversary endpoints render on the logbook`() = withFailureArtifact {
        seedHistory()
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val rows = page.locator("[id='logbook-entry']")
        assertThat(rows).hasCount(2)
        val row = rows.first()
        assertThat(row).containsText("LH1364")
        page.locator("#logbook-on-this-day-entry").first().waitFor()
        assertEquals(2, page.locator("[id='logbook-entry']").count())
        assertThat(page.locator("#logbook-timeline")).isVisible()
        // Clickable Compose cards merge child semantics on Wasm. Assert the visible
        // route on each card rather than requiring internal decorative DOM nodes.
        assertThat(row).containsText(Pattern.compile("FRA.*KRK", Pattern.DOTALL))
        assertThat(rows.nth(1)).containsText(Pattern.compile("KRK.*FRA", Pattern.DOTALL))
        assertThat(page.locator("#logbook-on-this-day-entry").first())
            .containsText(Pattern.compile("KRK.*FRA", Pattern.DOTALL))
        if (evidenceRequested("logbook-selection-wide")) {
            val toggle = page.locator("#logbook-wrap-toggle")
            toggle.clickComposeInMainList()
            rows.first().clickComposeInMainList()
            rows.nth(1).clickComposeInMainList()
            assertThat(page.locator("#logbook-wrap-go")).isEnabled()
            captureEvidence("logbook-selection-wide", stable = true)
            toggle.clickComposeInMainList()
            page.locator("#logbook-on-this-day-entry").first().waitFor()
        }
        val header = page.locator("#logbook-header")
        val capture = page.locator("#global-quick-capture")
        assertThat(page.locator("#logbook-title")).hasText("Travel log")
        assertThat(capture).hasCount(1)
        // The desktop reading column is deliberately narrower than the normal app canvas.
        assertTrue(checkNotNull(row.boundingBox()).width <= 760.0)
        val viewport = requireNotNull(page.viewportSize())
        page.setViewportSize(390, 844)
        page.waitForCondition {
            val top = header.boundingBox() ?: return@waitForCondition false
            val add = capture.boundingBox() ?: return@waitForCondition false
            val entry = row.boundingBox() ?: return@waitForCondition false
            top.y + top.height <= entry.y && add.y >= top.y &&
                add.y + add.height <= top.y + top.height && add.x + add.width <= 390.0
        }
        page.setViewportSize(viewport.width, viewport.height)
        captureResponsiveEvidence("logbook-wide-dark", "logbook-phone-dark", page.locator("#logbook-back"))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `wrap up and quick capture remain usable on the phone`() = withFailureArtifact {
        seedHistory()
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val rows = page.locator("[id='logbook-entry']")
        assertThat(rows).hasCount(2)
        val row = rows.first()
        assertThat(row).containsText("LH1364")
        page.locator("#logbook-on-this-day-entry").first().waitFor()
        val toggle = page.locator("#logbook-wrap-toggle")
        val range = page.locator("#logbook-wrap-range")
        toggle.clickCompose()
        range.waitFor()
        val create = page.locator("#logbook-wrap-go")
        assertThat(create).isDisabled()
        rows.first().clickComposeInMainList()
        assertThat(range).containsText("Selected: 1")
        assertThat(create).isDisabled()
        rows.nth(1).clickComposeInMainList()
        assertThat(create).isEnabled()
        assertThat(range).containsText("Selected: 2")
        if (evidenceRequested("logbook-selection-phone")) {
            create.scrollComposeIntoView(bottomInset = 156.0)
            captureEvidence("logbook-selection-phone", stable = true)
        }
        // The range insertion remeasures the lazy list. Wait for the target to
        // settle before the second pointer action instead of clicking stale bounds.
        var previous = toggle.boundingBox()
        var stable = 0
        page.waitForCondition {
            val current = toggle.boundingBox()
            stable = if (current != null && previous != null &&
                kotlin.math.abs(current.y - previous!!.y) < 1.0 &&
                kotlin.math.abs(current.height - previous!!.height) < 1.0) stable + 1 else 0
            previous = current
            stable >= 3
        }
        toggle.clickCompose()
        range.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        row.clickCompose()
        assertThat(page.locator("#flight-detail-number")).hasText("LH1364")
        page.locator("#flight-detail-back").clickCompose()
        page.locator("#logbook-title").waitFor()
        page.locator("#global-quick-capture").clickCompose()
        page.locator("#quick-capture-add-flight").waitFor()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("no-service-worker")
    fun `quick capture still opens after returning from a flight with no basemap`() = withFailureArtifact {
        seedHistory()
        val basemap = Pattern.compile(".*/composeResources/[^/]+/files/map/world_territories\\.bin(?:\\?.*)?$")
        var missingBasemapResponses = 0
        val otherMissingResources = mutableListOf<String>()
        page.onResponse { response ->
            if (response.status() == 404) {
                if (basemap.matcher(response.url()).matches()) missingBasemapResponses++
                else otherMissingResources += response.url()
            }
        }
        // The browser logs HTTP 404 itself. All other 404s and uncaught page errors still fail.
        allowedConsoleErrorFragments += "the server responded with a status of 404"
        // The offline shell now prefetches world geometry. Install the route
        // before any navigation, in this one worker-blocked context, to exercise
        // the intended missing-resource fallback instead of a cached basemap.
        page.route(basemap) { route ->
            route.fulfill(Route.FulfillOptions().setStatus(404).setBody(""))
        }
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val flight = page.locator("[id='logbook-entry']")
            .filter(Locator.FilterOptions().setHasText("LH1364"))
        assertThat(flight).hasCount(1)
        // The anniversary section loads independently and can shift the timeline.
        assertThat(page.locator("#logbook-on-this-day-entry").first()).containsText("LH1363")

        flight.clickComposeInMainList(horizontalFraction = 0.25)
        assertThat(page.locator("#flight-detail-number")).hasText("LH1364")
        page.waitForCondition { missingBasemapResponses > 0 }
        assertThat(page.locator("#flight-map-label-FRA").first()).isVisible()
        assertThat(page.locator("#flight-map-label-KRK").first()).isVisible()
        page.locator("#flight-detail-back").clickCompose()
        assertThat(page.locator("#flight-detail-number")).hasCount(0)
        val header = page.locator("#logbook-header")
        assertThat(header.locator("#logbook-title")).hasText("Travel log")
        assertThat(page.locator("#quick-capture-sheet")).hasCount(0)
        header.locator("#global-quick-capture").clickCompose()
        assertThat(page.locator("#quick-capture-sheet")).isVisible()
        assertThat(page.locator("#quick-capture-add-flight")).isVisible()
        assertTrue(otherMissingResources.isEmpty(), "Unexpected missing resources: $otherMissingResources")
    }

    @Test
    @Tag("smoke")
    fun `one retry recovers both history regions after a shared failure`() = withFailureArtifact {
        seedHistory()
        val endpoints = Pattern.compile(".*/api/v1/logbook(?:/on-this-day)?(?:\\?.*)?$")
        page.route(endpoints) { route ->
            route.fulfill(Route.FulfillOptions().setStatus(503).setContentType("application/json").setBody("{}"))
        }
        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val retry = page.locator("#error-banner-retry")
        retry.waitFor()
        assertThat(page.locator("#error-banner-title")).hasText("We couldn't load your travel history")
        assertThat(retry).hasText("Reload timeline")
        page.waitForCondition({ serverErrorResponses.any { it.contains("/logbook/on-this-day") } })
        assertThat(page.locator("#logbook-on-this-day-retry")).hasCount(0)
        if (evidenceRequested("logbook-error-phone-dark")) {
            page.setViewportSize(390, 844)
            retry.scrollComposeIntoView()
            captureEvidence("logbook-error-phone-dark")
        }
        page.unroute(endpoints)
        // The only deliberately injected failures are the logbook requests above.
        serverErrorResponses.removeAll { it.contains("/api/v1/logbook") && it.startsWith("503 ") }
        consoleErrors.removeAll { it.contains("503") }
        retry.clickCompose()
        page.locator("[id='logbook-entry']").first().waitFor()
        page.locator("#logbook-on-this-day-entry").first().waitFor()
        assertThat(page.locator("#error-banner-retry")).hasCount(0)
    }
    @Test
    @Tag("smoke")
    fun `a pending older page does not block pagination after an era switch`() = withFailureArtifact {
        val pages = Pattern.compile(".*/api/v1/logbook(?:\\?.*)?$")
        var pendingOldPage: Request? = null
        var oldPageCancelled = false
        page.onRequestFailed { request ->
            if (request === pendingOldPage) {
                oldPageCancelled = request.failure() in setOf("net::ERR_ABORTED", "Load request cancelled", "NS_BINDING_ABORTED")
            }
        }
        fun reply(route: Route, json: String) {
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(json))
        }
        page.route(pages) { route ->
            val url = route.request().url()
            when {
                "cursor=all-next" in url -> {
                    check(pendingOldPage == null) { "Unexpected duplicate request for the old page" }
                    pendingOldPage = route.request()
                }
                "cursor=era-next" in url -> reply(route, """{"entries":[{"activityId":"era-second","kind":"FLIGHT","title":"Era second page"}]}""")
                "year=2020" in url -> reply(route, """{"entries":[{"activityId":"era-first","kind":"FLIGHT","title":"Era first page"}],"nextCursor":"era-next"}""")
                else -> reply(route, """{"entries":[{"activityId":"all-first","kind":"FLIGHT","title":"All years page"}],"eras":[{"year":2020,"items":2,"cumulativeItems":2}],"nextCursor":"all-next"}""")
            }
        }

        page.navigate("$webBaseUrl/#/trips?view=logbook")
        val older = page.locator("#logbook-load-more")
        assertThat(page.getByText("All years page")).isVisible()
        older.clickComposeInMainList()
        page.waitForCondition { pendingOldPage != null }
        assertThat(older).isDisabled()
        assertTrue(!oldPageCancelled, "The old request must still be pending before the era switch")
        page.locator("#logbook-eras").getByText("2020 · 2").clickCompose()
        page.waitForCondition { oldPageCancelled }
        assertThat(page.getByText("Era first page")).isVisible()
        assertThat(older).isEnabled()
        older.clickComposeInMainList()
        assertThat(page.getByText("Era second page")).isVisible()
        assertThat(page.getByText("All years page")).hasCount(0)
    }

}

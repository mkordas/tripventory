package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Locator
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.Request
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI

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

    private fun openAirportSearch() {
        page.waitForReadyFlightHistory()
        val tools = page.locator("#flight-airport-tools")
        assertThat(tools).hasText(java.util.regex.Pattern.compile("^(Search airports|Close)$"))
        if (tools.innerText().trim() == "Search airports") {
            tools.clickComposeInMainList(minimumStableMillis = 350L)
        }
        assertThat(tools).hasText("Close")
        page.locator("#airport-search").scrollComposeInMainList(minimumStableMillis = 350L)
    }

    /** Bounded physical lazy-list reveal, with no accumulated wheel during real geometry movement. */
    private fun revealMainItem(target: Locator, direction: Double, forbidden: Locator? = null) {
        val main = page.locator("#main-scroll-list")
        main.waitFor()
        val deadline = System.nanoTime() + 30_000_000_000L
        fun remainingMs() = (deadline - System.nanoTime()).coerceAtLeast(0L) / 1_000_000.0
        fun geometry() = page.locator("#main-scroll-list, #global-header, #flight-history-header, #offline-capture, #manual-flight-form, " +
            "#overview-stats, #personal-records, #personal-fleet, #fleet-tails-B738, " +
            "#overview-rarity-predecessors-settled, #unvisited-history-retry").evaluateAll("""nodes =>
            nodes.map(node => {
                const r = node.getBoundingClientRect();
                return [node.id, Math.round(r.x), Math.round(r.y), Math.round(r.width), Math.round(r.height)].join(':');
            }).sort().join('|')""").toString()
        fun assertAbsent() {
            if (forbidden != null) assertTrue(forbidden.count() == 0, "Denied private shelf must not reappear while traversing Overview")
        }
        fun bounds(locator: Locator): com.microsoft.playwright.options.BoundingBox? {
            val remaining = remainingMs()
            if (remaining <= 0.0 || locator.count() != 1) return null
            return try {
                locator.boundingBox(Locator.BoundingBoxOptions().setTimeout(minOf(500.0, remaining)))
            } catch (_: TimeoutError) { null }
        }
        fun ready(): Boolean {
            assertAbsent()
            if (target.count() != 1) return false
            if (forbidden == null) return true
            val viewport = bounds(main) ?: return false
            val box = bounds(target) ?: return false
            return box.width > 0.0 && box.height > 0.0 &&
                box.x >= viewport.x && box.x + box.width <= viewport.x + viewport.width &&
                box.y >= viewport.y + 8.0 && box.y + box.height <= viewport.y + viewport.height - 8.0
        }
        while (remainingMs() > 0.0 && !ready()) {
            val viewport = bounds(main)
            if (viewport == null) {
                val wait = remainingMs()
                if (wait <= 0.0) break
                try {
                    page.waitForCondition({ main.count() == 1 },
                        Page.WaitForConditionOptions().setTimeout(minOf(500.0, wait)))
                } catch (_: TimeoutError) { /* Lazy container can detach briefly. */ }
                continue
            }
            val before = geometry()
            if (remainingMs() <= 0.0) break
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            if (remainingMs() <= 0.0) break
            val step = viewport.height * 0.55
            val targetBox = if (forbidden != null) bounds(target) else null
            val delta = if (targetBox == null) direction * step else
                (targetBox.y + targetBox.height / 2.0 - (viewport.y + viewport.height / 2.0)).coerceIn(-step, step)
            if (remainingMs() <= 0.0) break
            page.mouse().wheel(0.0, delta)
            val began = System.nanoTime()
            var last = before
            var changedAt = began
            var moved = false
            val wait = remainingMs()
            if (wait <= 0.0) break
            page.waitForCondition({
                assertAbsent()
                val current = geometry()
                val now = System.nanoTime()
                if (current != last) {
                    last = current
                    changedAt = now
                    moved = true
                }
                if (moved) now - changedAt >= 350_000_000L && now - began >= 350_000_000L
                else now - began >= 700_000_000L
            }, Page.WaitForConditionOptions().setTimeout(wait))
        }
        assertAbsent()
        assertTrue(ready(), "The actual lazy-list target did not mount or fit: $target")
        if (forbidden != null) {
            // Do not hand off to a generic scroll helper: it could cross the
            // private shelf without sampling. Prove a stable fully framed Retry.
            var last: String? = null
            var stableSince = System.nanoTime()
            var stableFrames = 0
            val wait = remainingMs()
            check(wait > 0.0) { "No time remained to prove denied viewport geometry" }
            page.waitForCondition({
                val now = System.nanoTime()
                if (!ready()) {
                    last = null
                    stableFrames = 0
                    false
                } else {
                    val current = geometry()
                    if (current != last) {
                        last = current
                        stableSince = now
                        stableFrames = 0
                    } else stableFrames++
                    stableFrames >= 3 && now - stableSince >= 350_000_000L
                }
            }, Page.WaitForConditionOptions().setTimeout(wait))
            assertTrue(ready(), "Denied history Retry must remain wholly framed")
        }
    }

    private fun openUnseenAirportOffline(): OfflineReadAudit {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        // The redesigned Flights screen separates the editor (verified local
        // snapshot) from public airport search. Warm the same real snapshot first.
        page.locator("#open-flight-editor").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#close-flight-editor").waitFor()
        revealMainItem(page.locator("#offline-capture"), 1.0)
        page.locator("#manual-flight-form").waitFor()
        val close = page.locator("#close-flight-editor")
        revealMainItem(close, -1.0)
        close.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#open-flight-editor").waitFor()
        assertThat(page.locator("#manual-flight-form")).hasCount(0)
        openAirportSearch()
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
            val disconnect = DisconnectAudit(page)
            val airportId = beginPrivateHistoryDenial()
            captureEvidence("airport-history-denied-phone", stable = true)
            val audit = openDeniedAirportOffline(airportId, disconnect)
            captureEvidence("airport-history-offline-denied-phone", stable = true)
            reconnectStillDenied(airportId, audit, disconnect)
            restorePrivateHistory(airportId)
            captureEvidence("airport-history-restored-phone", stable = true)
        } finally { page.context().setOffline(false) }
    }

    @Test
    @Tag("smoke")
    fun `desktop public airport cannot restore denied private history`() = withFailureArtifact {
        try {
            val disconnect = DisconnectAudit(page)
            val airportId = beginPrivateHistoryDenial()
            captureEvidence("airport-history-denied-wide", stable = true)
            val audit = openDeniedAirportOffline(airportId, disconnect)
            captureEvidence("airport-history-offline-denied-wide", stable = true)
            reconnectStillDenied(airportId, audit, disconnect)
            restorePrivateHistory(airportId)
            captureEvidence("airport-history-restored-wide", stable = true)
        } finally { page.context().setOffline(false) }
    }

    @Test
    @Tag("smoke")
    fun `mounted private fleet disappears on flight history denial and returns only with a fresh grant`() = withFailureArtifact {
        seedManualFlight("LO9911", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LO9912", "FRA", "KRK", "2020-05-02T08:00", "2020-05-02T09:40")
        val path = "/api/v1/flights"
        val pattern = "**$path"
        var deny = false
        var holdGrant = false
        var tail = "SP-OLD"
        val held = mutableListOf<Route>()
        fun reply(route: Route) {
            // Real account flight rows; only aircraft metadata is a synthetic fixture.
            val actual = route.fetch()
            assertTrue(actual.ok())
            val rows = JsonParser.parseString(actual.text()).asJsonArray
            assertTrue(rows.size() == 2, "Fixture must have exactly the two real seeded flights")
            rows.forEach { raw ->
                val row = raw.asJsonObject
                row.getAsJsonObject("flight").addProperty("aircraftTypeCode", "B738")
                row.addProperty("actualAircraftRegistration", tail)
            }
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(rows.toString()))
        }
        page.route(pattern) { route ->
            if (route.request().method() != "GET") route.resume()
            else if (deny) {
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/json").setBody("{}"))
            } else if (holdGrant) held += route
            else reply(route)
        }
        val fleetTail = page.locator("#fleet-tails-B738")
        val records = page.locator("#personal-records")
        val privateShelf = page.locator("#personal-fleet,#airport-world-sets,#fleet-tails-B738,[id^='overview-world-set-']")
        fun showFleet() {
            // Fleet and lifetime records now live on Overview, not Airport tools.
            val header = page.locator("#global-header")
            revealMainItem(header, -1.0)
            header.scrollComposeInMainList(minimumStableMillis = 350L)
            revealMainItem(records, 1.0)
            page.locator("#personal-records-data-settled").waitFor(
                Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
            revealMainItem(fleetTail, 1.0)
            fleetTail.scrollComposeInMainList(minimumStableMillis = 350L)
            assertThat(fleetTail).isVisible()
        }
        fun verifyDeniedShelfBoundary() {
            // A zero count on an off-screen lazy shelf alone is insufficient.
            // Traverse from the real public header past its former placement to
            // the downstream history-unavailable action, without retrying.
            val header = page.locator("#global-header")
            revealMainItem(header, -1.0)
            header.scrollComposeInMainList(minimumStableMillis = 350L)
            val retry = page.locator("#unvisited-history-retry")
            revealMainItem(retry, 1.0, privateShelf)
            assertThat(retry).isVisible()
            assertThat(privateShelf).hasCount(0)
            assertTrue(page.url().endsWith("#/overview"))
        }
        try {
            val summary = page.waitForResponse({ response ->
                response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
            }) { page.navigate("$webBaseUrl/#/overview") }
            assertTrue(summary.ok())
            assertTrue(JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt == 2)
            showFleet()
            assertThat(fleetTail).containsText("SP-OLD")
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            deny = true
            var recordsReconnect = false
            val expectedReconnectReads = setOf("/api/v1/road-trips", "/api/v1/flights/date-only")
            val completedReconnectReads = mutableSetOf<String>()
            val reconnectReads = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Request, Boolean>())
            page.onRequest { request ->
                if (recordsReconnect && request.method() == "GET" &&
                    URI.create(request.url()).path in expectedReconnectReads) reconnectReads += request
            }
            page.onRequestFinished { request ->
                if (reconnectReads.remove(request) && request.response()?.ok() == true)
                    completedReconnectReads += URI.create(request.url()).path
            }
            val rejected = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith(path) && it.status() == 403 }) {
                recordsReconnect = true
                page.context().setOffline(false)
            }
            assertFalse(rejected.ok())
            // The same Overview remains mounted; its private flight projections must retire.
            assertThat(privateShelf).hasCount(0)
            assertTrue(page.url().endsWith("#/overview"), "Denial must not leave the open Overview route")
            assertThat(page.locator("#offline-mode")).hasCount(0)
            // Finish the actual account reconnect and records reads before a second cut.
            revealMainItem(records, -1.0)
            page.waitForCondition { completedReconnectReads == expectedReconnectReads && reconnectReads.isEmpty() }
            page.locator("#personal-records-data-settled").waitFor(
                Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
            verifyDeniedShelfBoundary()
            recordsReconnect = false
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            deny = false
            holdGrant = true
            tail = "SP-NEW"
            page.context().setOffline(false)
            page.waitForCondition { held.isNotEmpty() }
            assertThat(privateShelf).hasCount(0)
            assertTrue(page.url().endsWith("#/overview"))
            holdGrant = false
            val granted = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith(path) && it.ok() }) {
                val waiting = held.toList()
                held.clear()
                waiting.forEach(::reply)
            }
            assertTrue(granted.ok())
            showFleet()
            assertThat(fleetTail).containsText("SP-NEW")
            assertThat(fleetTail).not().containsText("SP-OLD")
            // Real route re-entry must keep the fresh projection, never the retired tail.
            page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
            page.waitForReadyFlightHistory()
            assertThat(page.locator("#personal-fleet")).hasCount(0)
            page.locator("#navigation-overview").clickCompose(minimumStableMillis = 350L)
            page.waitForCondition { page.url().endsWith("#/overview") }
            showFleet()
            assertThat(fleetTail).containsText("SP-NEW")
            assertThat(fleetTail).not().containsText("SP-OLD")
        } finally {
            holdGrant = false
            deny = false
            val waiting = held.toList()
            held.clear()
            waiting.forEach { it.resume() }
            page.context().setOffline(false)
            page.unroute(pattern)
        }
    }

    private fun frameAirportSearch() {
        val search = page.locator("#airport-search")
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        // The tall Records & Marginalia section can retire lazy airport-search
        // semantics after it settles. Materialize the actual control using only
        // real wheel input; the ordinary geometry helper then frames it.
        for (direction in listOf(1.0, -1.0)) {
            for (step in 1..30) {
                if (search.count() == 1) break
                val bounds = checkNotNull(list.boundingBox())
                page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
                page.mouse().wheel(0.0, direction * bounds.height * 0.65)
                try {
                    page.waitForCondition({ search.count() == 1 },
                        Page.WaitForConditionOptions().setTimeout(500.0))
                } catch (_: com.microsoft.playwright.TimeoutError) {
                    // The next bounded physical scroll may reach the lazy row.
                }
            }
        }
        assertTrue(search.count() == 1, "Airport search must be mounted after physical scrolling")
        search.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(search).isVisible()
    }

    private fun openKrakow(awaitRecords: Boolean = false): com.microsoft.playwright.Response {
        if (awaitRecords) {
            // Records moved to Overview. Load that actual private projection before
            // opening the airport, rather than waiting for its old Flights tag.
            page.evaluate("location.hash='#/overview'")
            val records = page.locator("#personal-records")
            revealMainItem(records, 1.0)
            page.locator("#personal-records-data-settled").waitFor(
                Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED)
            )
        }
        page.evaluate("location.hash='#/flights'")
        openAirportSearch()
        val clear = page.locator("#airport-search-clear")
        if (clear.isVisible) clear.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#airport-search").scrollComposeInMainList(minimumStableMillis = 350L)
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
        val initial = openKrakow(awaitRecords = true)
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

    /** Real page request lifecycle; log exact redacted resource/phase without forgiving any error. */
    private class DisconnectAudit(private val page: Page) {
        private val pending = mutableMapOf<Request, String>()
        private var phase = "online-setup"

        init {
            page.onRequest { request ->
                if (request.url().startsWith("http://") || request.url().startsWith("https://")) {
                    pending[request] = phase
                }
            }
            page.onRequestFinished { request -> settled(request) }
            page.onRequestFailed { request ->
                val started = pending[request] ?: "untracked"
                settled(request)
                if (request.failure() == "net::ERR_INTERNET_DISCONNECTED") {
                    println("AIRPORT_OFFLINE_FAILED_RESOURCE phase=$phase started=$started " +
                        "${request.method()} ${request.resourceType()} ${safeResource(request.url())}")
                }
            }
            page.onConsoleMessage { message ->
                if (message.type() == "error" && message.text().contains("net::ERR_INTERNET_DISCONNECTED")) {
                    println("AIRPORT_OFFLINE_CONSOLE_RESOURCE phase=$phase " +
                        safeResource(message.location().replace(Regex(":\\d+:\\d+$"), "")))
                }
            }
        }

        private fun settled(request: Request) {
            pending.remove(request)
        }

        fun enterOffline() { phase = "offline" }
        fun enterReconnect() { phase = "reconnecting" }

        private fun safeResource(raw: String): String = runCatching {
            val uri = URI(raw)
            (uri.host.orEmpty() + uri.rawPath.orEmpty()).take(200).ifBlank { "unknown-resource" }
        }.getOrDefault("unknown-resource")
    }

    private fun openDeniedAirportOffline(airportId: String, disconnect: DisconnectAudit): OfflineReadAudit {
        val path = "/api/v1/entities/$airportId"
        val audit = OfflineReadAudit()
        page.onRequest { request ->
            if (audit.active && request.method() == "GET" && request.url().substringBefore('?').let {
                    it.endsWith(path) || it.endsWith("/api/v1/airports/KRK") || it.endsWith("/api/v1/airports/KRK/knowledge") ||
                        it.endsWith("/api/v1/explore/state") || it.endsWith("/api/v1/aircraft-types") ||
                        (it.contains("/api/v1/places/") && it.endsWith("/experience"))
                }) audit.reads++
        }
        disconnect.enterOffline()
        page.context().setOffline(true)
        assertThat(page.locator("#offline-mode")).containsText("You're offline")
        page.locator("#airport-search-clear").clickComposeInMainList()
        // Clearing the selected profile can relocate the lazy search below Records & Marginalia.
        frameAirportSearch()
        assertThat(page.locator("#airport-search-clear")).hasCount(0)
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
        assertThat(page.locator("#airport-passport-visits,#airport-connections,#airport-board-toggle")).hasCount(0)
        frameAirportHeader()
        return audit
    }

    private fun reconnectStillDenied(airportId: String, audit: OfflineReadAudit, disconnect: DisconnectAudit) {
        val path = "/api/v1/entities/$airportId"
        page.evaluate("location.hash='#/explore/$airportId'")
        val shell = page.locator("#entity-page")
        assertThat(shell).containsText(java.util.regex.Pattern.compile("Kraków|Connect to the internet to load these details[.]"))
        assertThat(shell.locator("#screen-state-retry")).hasCount(0)
        assertThat(shell.locator("#entity-name,#airport-passport-visits")).hasCount(0)
        assertTrue(audit.reads == 0, "Denied history, airport and fleet/experience resources must not be fetched while offline")
        audit.active = false
        val stillDenied = page.waitForResponse({ it.url().substringBefore('?').endsWith(path) && it.status() == 403 }) {
            disconnect.enterReconnect()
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
        val result = page.locator("#airport-result-KRK")
        assertThat(result).isVisible()
        assertThat(result).containsText("KRK")
        assertThat(result).containsText("Kraków")
        assertThat(result).containsText("EPKK")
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

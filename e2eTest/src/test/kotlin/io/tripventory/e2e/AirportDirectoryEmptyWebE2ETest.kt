package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Locator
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
        fun showFleet() {
            val main = page.locator("#main-scroll-list")
            // After denial the surrounding list shrinks; the restored shelf may
            // be above or below the retained scroll position.
            for (direction in listOf(-1.0, 1.0)) {
                for (step in 1..30) {
                    if (fleetTail.count() == 1) break
                    val bounds = checkNotNull(main.boundingBox())
                    page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
                    page.mouse().wheel(0.0, direction * bounds.height * 0.65)
                    runCatching { page.waitForCondition({ fleetTail.count() == 1 },
                        com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(500.0)) }
                }
            }
            fleetTail.scrollComposeInMainList()
            assertThat(fleetTail).isVisible()
        }
        try {
            page.navigate("$webBaseUrl/#/flights")
            page.waitForReadyFlightHistory()
            page.openAirportTools()
            showFleet()
            assertThat(fleetTail).containsText("SP-OLD")
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            deny = true
            var recordsReconnect = false
            var roadTripsSettled = false
            val reconnectReads = mutableSetOf<Request>()
            page.onRequest { request ->
                if (recordsReconnect && request.method() == "GET" &&
                    request.url().substringBefore('?').endsWith("/api/v1/road-trips")) reconnectReads += request
            }
            page.onRequestFinished { request ->
                if (reconnectReads.remove(request)) roadTripsSettled = true
            }
            page.onRequestFailed { request -> reconnectReads.remove(request) }
            val rejected = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith(path) && it.status() == 403 }) {
                recordsReconnect = true
                page.context().setOffline(false)
            }
            assertFalse(rejected.ok())
            // The tools route remains mounted; private projections, not the public airport search, disappear.
            assertThat(page.locator("#personal-fleet,#airport-world-sets,#fleet-tails-B738")).hasCount(0)
            assertTrue(page.url().endsWith("#/flights"), "Denial must not leave the open Flight tools route")
            // The first reconnect also starts the already-mounted records shelf's
            // independent reads. Finish those online before the next controlled disconnect.
            assertThat(page.locator("#offline-mode")).hasCount(0)
            val records = page.locator("#personal-records")
            val main = page.locator("#main-scroll-list")
            for (step in 1..30) {
                if (records.count() == 1) break
                val bounds = checkNotNull(main.boundingBox())
                page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
                page.mouse().wheel(0.0, -bounds.height * 0.65)
                runCatching { page.waitForCondition({ records.count() == 1 },
                    com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(500.0)) }
            }
            records.waitFor()
            page.waitForCondition { roadTripsSettled && reconnectReads.isEmpty() }
            page.locator("#personal-records-data-settled").waitFor()
            recordsReconnect = false
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            deny = false
            holdGrant = true
            tail = "SP-NEW"
            page.context().setOffline(false)
            page.waitForCondition { held.isNotEmpty() }
            assertThat(page.locator("#personal-fleet,#fleet-tails-B738")).hasCount(0)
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

    private fun frameAirportSearch(requireRecordsSettled: Boolean = false) {
        data class Bounds(val x: Double, val y: Double, val width: Double, val height: Double)
        data class Frame(val pane: Bounds?, val target: Bounds?, val onFlights: Boolean, val recordsSettled: Boolean)
        fun sample(): Frame? {
            // A lazy row can disappear between count() and boundingBox(). Read
            // the actual painted search and usable list in one shadow-tree sample.
            val value = page.evaluate("""
                () => {
                    const app = document.getElementById('tripventory-app');
                    const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
                    const roots = [...new Set([app, ...hosts.map(h =>
                        h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                    const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
                    const box = id => {
                        const nodes = find(id);
                        if (nodes.length !== 1 || !nodes[0].isConnected || !nodes[0].getClientRects().length) return null;
                        for (let p = nodes[0]; p; p = p.parentElement ?? p.getRootNode().host ?? null) {
                            const style = getComputedStyle(p);
                            if (p.matches('[inert],[hidden],[aria-hidden="true"]') ||
                                style.display === 'none' || style.visibility !== 'visible') return null;
                        }
                        const r = nodes[0].getBoundingClientRect();
                        return r.width > 0 && r.height > 0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)
                            ? [r.x,r.y,r.width,r.height] : null;
                    };
                    const list = box('main-scroll-list');
                    const nav = box('main-bottom-navigation');
                    let pane = null;
                    if (list) {
                        const left = Math.max(0, list[0]), top = Math.max(0, list[1]);
                        const right = Math.min(innerWidth, list[0] + list[2]);
                        let bottom = Math.min(innerHeight, list[1] + list[3]);
                        if (nav && nav[1] > top && nav[0] < right && nav[0] + nav[2] > left)
                            bottom = Math.min(bottom, nav[1]);
                        if (right > left && bottom > top) pane = [left,top,right-left,bottom-top];
                    }
                    return {pane, target: box('airport-search'),
                        onFlights: location.hash === '#/flights',
                        recordsSettled: find('personal-records-data-settled').length === 1};
                }
            """.trimIndent()) as? Map<*, *> ?: return null
            fun bounds(key: String) = (value[key] as? List<*>)?.takeIf { it.size == 4 }
                ?.map { (it as Number).toDouble() }?.let { Bounds(it[0], it[1], it[2], it[3]) }
            return Frame(bounds("pane"), bounds("target"), value["onFlights"] == true, value["recordsSettled"] == true)
        }
        fun same(a: Bounds?, b: Bounds) = a != null &&
            kotlin.math.abs(a.x - b.x) < 1 && kotlin.math.abs(a.y - b.y) < 1 &&
            kotlin.math.abs(a.width - b.width) < 1 && kotlin.math.abs(a.height - b.height) < 1
        val deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos()
        var anchor: Bounds? = null
        var priorPane: Bounds? = null
        var stableSince = 0L
        var samples = 0
        var lastWheel = 0L
        var steps = 0
        var recordsSeen = !requireRecordsSettled
        page.waitForCondition({
            val now = System.nanoTime()
            if (now >= deadline) return@waitForCondition false
            val frame = sample() ?: return@waitForCondition false
            if (!frame.onFlights) return@waitForCondition false
            recordsSeen = recordsSeen || frame.recordsSettled
            if (!recordsSeen) return@waitForCondition false
            val pane = frame.pane ?: return@waitForCondition false
            val target = frame.target
            if (target != null && target.x >= pane.x && target.x + target.width <= pane.x + pane.width &&
                target.y >= pane.y + 8.0 && target.y + target.height <= pane.y + pane.height - 8.0) {
                if (!same(anchor, target) || !same(priorPane, pane)) {
                    anchor = target
                    priorPane = pane
                    stableSince = now
                    samples = 0
                } else samples++
                return@waitForCondition samples >= 3 && now - stableSince >= 700_000_000L
            }
            anchor = null
            priorPane = null
            samples = 0
            if (steps < 40 && now - lastWheel >= 650_000_000L) {
                val direction = if (steps < 20) 1.0 else -1.0
                val delta = target?.let { it.y + it.height / 2.0 - pane.y - pane.height / 2.0 }
                    ?.coerceIn(-pane.height * 0.65, pane.height * 0.65) ?: direction * pane.height * 0.65
                val x = if (steps % 2 == 0) pane.x + 8.0 else pane.x + pane.width - 8.0
                page.mouse().move(x, pane.y + pane.height / 2.0)
                page.mouse().wheel(0.0, delta)
                lastWheel = now
                steps++
            }
            false
        }, Page.WaitForConditionOptions().setTimeout(30_000.0))
    }

    private fun openKrakow(awaitRecords: Boolean = false): com.microsoft.playwright.Response {
        page.evaluate("location.hash='#/flights'")
        page.waitForReadyFlightHistory()
        val tools = page.locator("#flight-airport-tools")
        if (tools.innerText().contains("Airport tools")) page.openAirportTools()
        frameAirportSearch(requireRecordsSettled = awaitRecords)
        val clear = page.locator("#airport-search-clear")
        if (clear.isVisible) {
            clear.clickComposeInMainList(minimumStableMillis = 700L)
            // Records were already observed on this route before clearing the query.
            frameAirportSearch()
        }
        page.fillCompose("Search airports", "EPKK", inMainList = true)
        lateinit var response: com.microsoft.playwright.Response
        val knowledge = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK/knowledge") }) {
            response = page.waitForResponse({ it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") }) {
                page.locator("#airport-result-KRK").clickComposeInMainList(minimumStableMillis = 700L)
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
        val publicProfile = openKrakow(awaitRecords = true)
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
        var offlineSnapshotReads = 0
            private set
        var offlineArtworkReads = 0
            private set

        init {
            page.onRequest { request ->
                if (request.url().startsWith("http://") || request.url().startsWith("https://")) {
                    pending[request] = phase
                    if (phase == "offline" && request.method() == "GET" &&
                        URI.create(request.url()).path == "/api/v1/places/snapshot") offlineSnapshotReads++
                    if (phase == "offline" && request.method() == "GET" &&
                        Regex("/files/catalogue/airline-(vectors|marks|hd)/").containsMatchIn(URI.create(request.url()).path)) offlineArtworkReads++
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

        fun enterDisconnect() { phase = "disconnecting" }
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
        // Browser transport can be interrupted before Compose observes the offline event.
        // Label that exact read in diagnostics without suppressing any failures.
        disconnect.enterDisconnect()
        disconnectSnapshotUrl = backendRequest("/api/v1/places/snapshot").build().uri().toString()
        try {
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
        } finally {
            disconnectSnapshotUrl = null
        }
        disconnect.enterOffline()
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
        assertTrue(disconnect.offlineSnapshotReads == 0, "Do not start catalogue snapshot reads after offline acknowledgement")
        assertTrue(disconnect.offlineArtworkReads == 0, "Do not fetch uncached airline art after offline acknowledgement")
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

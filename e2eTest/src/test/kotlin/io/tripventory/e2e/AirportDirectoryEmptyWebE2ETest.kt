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
    private fun revealMainItem(target: Locator, direction: Double, forbidden: Locator? = null, seekBothWays: Boolean = false) {
        val main = page.locator("#main-scroll-list")
        main.waitFor()
        val deadline = System.nanoTime() + 30_000_000_000L
        require(!seekBothWays || forbidden == null) { "Denied-shelf traversal must remain monotonic" }
        var searchDirection = direction
        var reversed = false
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
        fun paintedPane(viewport: com.microsoft.playwright.options.BoundingBox): IntArray? {
            val remaining = remainingMs()
            if (!seekBothWays || remaining <= 0.0) return null
            return try {
                val image = javax.imageio.ImageIO.read(page.screenshot(Page.ScreenshotOptions()
                    .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS)
                    .setTimeout(minOf(2000.0, remaining))).inputStream()) ?: return null
                val crop = completeCssViewportCrop(image, viewport.x, viewport.y, viewport.width, viewport.height) ?: return null
                crop.getRGB(0, 0, crop.width, crop.height, null, 0, crop.width)
            } catch (_: TimeoutError) { null }
        }
        fun ready(): Boolean {
            assertAbsent()
            if (forbidden == null) return target.count() == 1
            if (remainingMs() <= 0.0) return false
            // In the denied-shelf traversal, observe the exact retry, pane and
            // forbidden shelves in one DOM frame. Independent bounding-box RPCs
            // can combine different mirror frames even after stable scrolling.
            // Raw multiplicity is strict: a hidden duplicate or a private shelf
            // must never be accepted as a valid fully framed denial witness.
            val sample = target.or(main).or(forbidden).evaluateAll("""nodes => {
                const pane = nodes.filter(n => n.id === 'main-scroll-list');
                const retry = nodes.filter(n => n.id === 'unvisited-history-retry');
                const privateCount = nodes.filter(n => n.id !== 'main-scroll-list' &&
                    n.id !== 'unvisited-history-retry').length;
                if (pane.length !== 1 || retry.length !== 1)
                    return JSON.stringify({privateCount, framed:false});
                const p = pane[0].getBoundingClientRect();
                const r = retry[0].getBoundingClientRect();
                const finite = box => [box.x, box.y, box.width, box.height].every(Number.isFinite) &&
                    box.width > 0 && box.height > 0;
                const shown = node => {
                    for (let n = node; n; n = n.parentElement ?? n.getRootNode().host ?? null) {
                        const style = getComputedStyle(n);
                        if (n.hasAttribute('hidden') || style.display === 'none' ||
                            style.visibility === 'hidden' || style.visibility === 'collapse') return false;
                    }
                    return true;
                };
                const framed = shown(pane[0]) && shown(retry[0]) && finite(p) && finite(r) &&
                    r.x >= p.x && r.right <= p.right &&
                    r.y >= p.y + 8 && r.bottom <= p.bottom - 8 && r.x >= 0 &&
                    r.right <= innerWidth && r.y >= 0 && r.bottom <= innerHeight;
                return JSON.stringify({privateCount, framed});
            }""").toString()
            val frame = JsonParser.parseString(sample).asJsonObject
            assertTrue(frame.get("privateCount").asInt == 0,
                "Denied private shelf must not reappear while traversing Overview")
            assertAbsent()
            return remainingMs() > 0.0 && frame.get("framed").asBoolean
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
            val beforePaint = paintedPane(viewport)
            if (remainingMs() <= 0.0) break
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            if (remainingMs() <= 0.0) break
            val step = viewport.height * if (seekBothWays) 0.35 else 0.55
            val targetBox = if (forbidden != null) bounds(target) else null
            val delta = if (targetBox == null) searchDirection * step else
                (targetBox.y + targetBox.height / 2.0 - (viewport.y + viewport.height / 2.0)).coerceIn(-step, step)
            if (remainingMs() <= 0.0) break
            page.mouse().wheel(0.0, delta)
            val began = System.nanoTime()
            var last = before
            var changedAt = began
            var moved = false
            val wait = remainingMs()
            if (wait <= 0.0) break
            try { page.waitForCondition({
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
            }, Page.WaitForConditionOptions().setTimeout(wait)) } catch (timeout: TimeoutError) {
                if (!seekBothWays) throw timeout
                break
            }
            if (seekBothWays && !moved && beforePaint != null) {
                val afterPaint = paintedPane(viewport)
                // Lazy semantics may omit every intervening row. A physically unchanged
                // pane, not missing DOM alone, witnesses an edge. Reverse once; both
                // edges without the real target must fail, never consume the full timeout.
                if (afterPaint != null && beforePaint.contentEquals(afterPaint) && !ready()) {
                    if (reversed) break
                    reversed = true
                    searchDirection = -searchDirection
                }
            }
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
        val authorizedShelves = page.locator("#overview-private-flight-shelves-ready")
        val records = page.locator("#personal-records")
        val privateShelf = page.locator("#personal-fleet,#airport-world-sets,#fleet-tails-B738,[id^='overview-world-set-']")
        fun showFleet() {
            // A cached records marker can be settled while the fresh pair is still
            // denied. Wait for the current authorized/computed shelves BEFORE moving.
            authorizedShelves.waitFor(Locator.WaitForOptions().setState(
                com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
            // Fleet and lifetime records now live on Overview, not Airport tools.
            val header = page.locator("#global-header")
            revealMainItem(header, -1.0)
            header.scrollComposeInMainList(minimumStableMillis = 350L)
            revealMainItem(records, 1.0)
            page.locator("#personal-records-data-settled").waitFor(
                Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
            revealMainItem(fleetTail, 1.0, seekBothWays = true)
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
            if (evidenceRequested("overview-fleet-prior-wide")) {
                val card = page.locator("#fleet-card-B738")
                card.scrollComposeInMainList(minimumStableMillis = 350L)
                assertThat(card).containsText("Flights: 2")
                captureEvidence("overview-fleet-prior-wide", stable = true)
            }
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
            assertThat(authorizedShelves).hasCount(0)
            assertTrue(page.url().endsWith("#/overview"), "Denial must not leave the open Overview route")
            assertThat(page.locator("#offline-mode")).hasCount(0)
            // Finish the actual account reconnect and records reads before a second cut.
            revealMainItem(records, -1.0)
            page.waitForCondition { completedReconnectReads == expectedReconnectReads && reconnectReads.isEmpty() }
            page.locator("#personal-records-data-settled").waitFor(
                Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
            verifyDeniedShelfBoundary()
            captureEvidence("overview-fleet-denied-wide", stable = true)
            assertThat(privateShelf).hasCount(0)
            recordsReconnect = false
            page.context().setOffline(true)
            assertThat(page.locator("#offline-mode")).containsText("You're offline")
            deny = false
            holdGrant = true
            tail = "SP-NEW"
            page.context().setOffline(false)
            page.waitForCondition { held.isNotEmpty() }
            assertThat(privateShelf).hasCount(0)
            assertThat(authorizedShelves).hasCount(0)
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
            val card = page.locator("#fleet-card-B738")
            assertThat(card).containsText("Flights: 2")
            captureResponsiveEvidence("overview-fleet-restored-wide", "overview-fleet-restored-phone",
                card, phoneBottomInset = 90.0, phoneFrame = fleetTail)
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
        page.waitForReadyFlightHistory()
        val tools = page.locator("#flight-airport-tools")
        // The shared tools button now says "Search airports" when closed.
        // Confirm its current state before the single real toggle, including the
        // second visit after a private denial. Do not scroll a closed explorer.
        when (tools.innerText().trim()) {
            "Search airports" -> page.openAirportTools()
            "Close" -> Unit
            else -> error("Unexpected airport search disclosure: ${tools.innerText()}")
        }
        assertThat(tools).hasText("Close")
        // Records were checked on Overview above; they no longer mount in Flights.
        frameAirportSearch()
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

        init {
            page.onRequest { request ->
                if (request.url().startsWith("http://") || request.url().startsWith("https://")) {
                    pending[request] = phase
                    if (phase == "offline" && request.method() == "GET" &&
                        URI.create(request.url()).path == "/api/v1/places/snapshot") offlineSnapshotReads++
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

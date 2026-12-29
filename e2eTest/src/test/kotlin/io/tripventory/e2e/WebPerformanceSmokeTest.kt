package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Request
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.WaitUntilState
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import java.net.URI
import java.nio.file.Files
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil

/**
 * Advisory real-browser measurements on the local PostGIS + Wasm stack.
 * The journey must work; timing is evidence, not an absolute CI threshold.
 */
@Tag("performance")
@Isolated
class WebPerformanceSmokeTest : WebE2ESupport() {
    override val recordBrowserEvidence = false

    @Test
    fun `measure fresh overview and repeat navigation`() = withFailureArtifact {
        val audit = FlightHistoryReadAudit(page)
        try {
            measureNavigation(audit)
        } catch (failure: Throwable) {
            // Failure-only UI diagnostics; the original strict journey failure stays authoritative.
            runCatching { audit.report() }.onFailure { println("TRIPVENTORY_FLIGHT_READ_DIAG unavailable") }
            throw failure
        }
    }

    private fun measureNavigation(audit: FlightHistoryReadAudit) {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        // Keep only the two exact local history lanes: no URLs, IDs, response bodies
        // or headers in a performance failure. Trace recording stays disabled.
        val history = historyRequests()
        val rows = mutableListOf<String>()
        audit.phase = "fresh"
        val coldMs = elapsedMs {
            page.navigate(webBaseUrl, Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED))
            overviewReady()
        }
        rows += metric("overview.fresh_context.ready", coldMs, "ms", 1)
        val transfer = page.evaluate("""
            () => performance.getEntriesByType('resource')
                .filter(e => new URL(e.name).origin === location.origin && new URL(e.name).pathname.endsWith('.wasm'))
                .reduce((sum, e) => sum + e.transferSize, 0)
        """.trimIndent()) as Number
        rows += metric("startup.wasm.transfer", transfer.toDouble(), "bytes", 1)
        val stages = page.evaluate("""
            () => {
                const nav = performance.getEntriesByType('navigation')[0];
                const mark = name => performance.getEntriesByName(name)[0]?.startTime ?? -1;
                return {
                    'startup.html.ttfb': nav.responseStart,
                    'startup.html.ready': mark('tv:html-ready'),
                    'startup.wasm.main': mark('tv:wasm-main'),
                    'startup.storage.ready': mark('tv:storage-ready'),
                    'startup.ui_strings.ready': mark('tv:ui-strings-ready'),
                    'startup.territories.ready': mark('tv:territories-ready'),
                    'startup.compose.first_frame': mark('tv:first-compose-frame')
                };
            }
        """.trimIndent()) as Map<*, *>
        stages.forEach { (name, value) -> rows += metric(name as String, (value as Number).toDouble(), "ms", 1) }
        audit.phase = "reload"
        val warmMs = elapsedMs {
            page.reload(Page.ReloadOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED))
            overviewReady()
        }
        rows += metric("overview.reload.ready", warmMs, "ms", 1)
        val warmTransfer = page.evaluate("""
            () => performance.getEntriesByType('resource')
                .filter(e => new URL(e.name).origin === location.origin && new URL(e.name).pathname.endsWith('.wasm'))
                .reduce((sum, e) => sum + e.transferSize, 0)
        """.trimIndent()) as Number
        rows += metric("startup.wasm.reload_transfer", warmTransfer.toDouble(), "bytes", 1)
        val toFlights = mutableListOf<Double>()
        val toOverview = mutableListOf<Double>()
        repeat(5) { iteration ->
            audit.phase = "flights-${iteration + 1}"
            toFlights += elapsedMs {
                page.locator("#navigation-flights").clickCompose()
                page.waitForCondition { page.url().endsWith("#/flights") }
                page.locator("#flight-history-header").waitFor()
                nextFrame()
            }
            // The flight list is lazily composed. Verify
            // the actual card separately, without charging scrolling to navigation.
            awaitFlightHistory("1 flight", history)
            revealFlightCard()
            audit.phase = "overview-${iteration + 1}"
            toOverview += elapsedMs {
                page.locator("#navigation-overview").clickCompose()
                overviewReady()
            }
        }
        rows += distribution("navigation.flights.ready", toFlights)
        rows += distribution("navigation.overview.ready", toOverview)
        writeMetrics("navigation", rows)
    }

    @Test
    fun `measure map wheel interaction frame gaps`() = withFailureArtifact {
        // Explore places the same CountryMapPicker after a long, dynamic collections list.
        // Measure the primary Overview atlas instead: the rendering and wheel handler are shared,
        // without charging unrelated Explore scrolling to map interaction.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/overview")
        overviewReady()
        val map = page.locator("#country-map-canvas")
        map.waitFor()
        // The initial offline notice can move the canvas while the map is already visible.
        assertThat(page.getByText("Offline copy not updated. Retry to save a fresh copy.")).hasCount(0)
        map.scrollComposeIntoView(bottomInset = 20.0, minimumStableMillis = 350L)
        map.requireStablePaintedBounds(browserBottomInset = 20.0, verticalInset = 0.0,
            minimumTargetHeight = 120.0, minimumColors = 24)
        data class Geometry(val x: Double, val y: Double, val w: Double, val h: Double,
                            val listX: Double, val listY: Double, val listW: Double, val listH: Double,
                            val vw: Double, val vh: Double, val reset: Double)
        fun geometry(): Geometry? {
            // Read the map and its actual scroll viewport in a single painted frame.
            val raw = page.evaluate("""
                () => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => {
                    // Compose Web accessibility nodes live under its open shadow
                    // root. A document-only lookup never sees the painted map.
                    const app = document.getElementById('tripventory-app');
                    const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
                    const roots = [...new Set([app, ...hosts.map(h =>
                        h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                    const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
                    const maps = find('country-map-canvas'), lists = find('main-scroll-list');
                    if (maps.length !== 1 || lists.length !== 1) { resolve(null); return; }
                    const [m] = maps, [l] = lists;
                    if (!m.isConnected || !l.isConnected || !m.getClientRects().length || !l.getClientRects().length ||
                        getComputedStyle(m).visibility !== 'visible' ||
                        getComputedStyle(l).visibility !== 'visible') { resolve(null); return; }
                    const a = m.getBoundingClientRect(), b = l.getBoundingClientRect();
                    const reset = find('atlas-reset').filter(n => n.isConnected && n.getClientRects().length);
                    resolve([a.x,a.y,a.width,a.height,b.x,b.y,b.width,b.height,innerWidth,innerHeight,reset.length]);
                })))
            """.trimIndent()) as? List<*> ?: return null
            val v = raw.map { (it as? Number)?.toDouble()?.takeIf(Double::isFinite) ?: return null }
            if (v.size != 11 || v[2] <= 0 || v[3] <= 0 || v[6] <= 0 || v[7] <= 0) return null
            return Geometry(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],v[9],v[10])
        }
        fun same(a: Geometry, b: Geometry) =
            kotlin.math.abs(a.x-b.x) <= 1.0 && kotlin.math.abs(a.y-b.y) <= 1.0 &&
                kotlin.math.abs(a.w-b.w) <= 1.0 && kotlin.math.abs(a.h-b.h) <= 1.0 &&
                kotlin.math.abs(a.listX-b.listX) <= 1.0 && kotlin.math.abs(a.listY-b.listY) <= 1.0 &&
                kotlin.math.abs(a.listW-b.listW) <= 1.0 && kotlin.math.abs(a.listH-b.listH) <= 1.0 &&
                a.vw == b.vw && a.vh == b.vh && a.reset == b.reset
        data class Crop(val offsetX: Double, val offsetY: Double, val width: Double, val height: Double)
        data class Painted(val geometry: Geometry, val crop: Crop, val pixels: ByteArray)
        fun crop(g: Geometry): Crop? {
            val left = maxOf(0.0, g.x, g.listX)
            val top = maxOf(0.0, g.y, g.listY)
            val width = minOf(g.vw, g.x + g.w, g.listX + g.listW) - left
            val height = minOf(g.vh, g.y + g.h, g.listY + g.listH) - top
            if (width < 160.0 || height < 120.0) return null
            val ix = minOf(width * 0.1, (width - 160.0) / 2.0)
            val iy = minOf(height * 0.15, (height - 120.0) / 2.0)
            return Crop(left - g.x + ix, top - g.y + iy, width - 2 * ix, height - 2 * iy)
        }
        fun visible(g: Geometry, c: Crop): Boolean {
            val left = g.x + c.offsetX
            val top = g.y + c.offsetY
            return left >= maxOf(0.0, g.listX) && top >= maxOf(0.0, g.listY) &&
                left + c.width <= minOf(g.vw, g.listX + g.listW) &&
                top + c.height <= minOf(g.vh, g.listY + g.listH)
        }
        // A receipt/header reflow can occur between an otherwise settled semantic
        // frame and screenshot. Before either measurement, reacquire the exact
        // painted map in a bounded window, without sending any wheel retries.
        fun settlePainted(expectedReset: Double, fixedCrop: Crop? = null): Painted {
            val deadline = System.nanoTime() + 30_000_000_000L
            var anchor: Geometry? = null
            var stableSince = 0L
            var samples = 0
            var result: Painted? = null
            page.waitForCondition({
                if (System.nanoTime() >= deadline) return@waitForCondition false
                val current = geometry()
                val c = current?.let { fixedCrop ?: crop(it) }
                if (current == null || c == null || current.reset != expectedReset || !visible(current, c)) {
                    anchor = null; samples = 0
                    return@waitForCondition false
                }
                if (anchor?.let { same(it, current) } != true) {
                    anchor = current; stableSince = System.nanoTime(); samples = 0
                    return@waitForCondition false
                }
                samples++
                if (samples < 2 || System.nanoTime() - stableSince < 700_000_000L)
                    return@waitForCondition false
                page.mouse().move(current.x + c.offsetX + c.width / 2.0, current.y + c.offsetY + c.height / 2.0)
                val beforeCapture = geometry()
                if (beforeCapture == null || !same(current, beforeCapture) || !visible(beforeCapture, c)) {
                    anchor = null; samples = 0
                    return@waitForCondition false
                }
                val remaining = ((deadline - System.nanoTime()) / 1e6).coerceAtMost(2500.0)
                if (remaining <= 0.0) return@waitForCondition false
                val pixels = try {
                    page.screenshot(Page.ScreenshotOptions().setTimeout(remaining)
                        .setClip(beforeCapture.x + c.offsetX, beforeCapture.y + c.offsetY, c.width, c.height))
                } catch (_: com.microsoft.playwright.TimeoutError) {
                    anchor = null; samples = 0
                    return@waitForCondition false
                }
                val afterCapture = geometry()
                if (afterCapture == null || !same(beforeCapture, afterCapture) ||
                    !same(current, afterCapture) || !visible(afterCapture, c) || System.nanoTime() >= deadline) {
                    anchor = null; samples = 0
                    return@waitForCondition false
                }
                result = Painted(afterCapture, c, pixels)
                true
            }, Page.WaitForConditionOptions().setTimeout(30_000.0))
            return checkNotNull(result) { "A stable painted map crop was never captured for reset=$expectedReset" }
        }
        val baseline = settlePainted(expectedReset = 0.0)
        val bounds = baseline.geometry
        val before = baseline.pixels
        startFrames()
        repeat(8) {
            page.mouse().wheel(0.0, -120.0)
            nextFrame()
        }
        val zoomed = stopFrames()
        // The real reset button exists only after zoom > 1, an independent witness.
        page.waitForCondition { geometry()?.reset == 1.0 }
        val zoomFrame = settlePainted(expectedReset = 1.0, fixedCrop = baseline.crop)
        val afterBounds = zoomFrame.geometry
        assertTrue(kotlin.math.abs(afterBounds.y - bounds.y) <= 2.0 && kotlin.math.abs(afterBounds.x - bounds.x) <= 2.0,
            "Wheel interaction must zoom the map rather than scroll the page")
        assertTrue(kotlin.math.abs((afterBounds.y-afterBounds.listY) - (bounds.y-bounds.listY)) <= 2.0 &&
            kotlin.math.abs((afterBounds.x-afterBounds.listX) - (bounds.x-bounds.listX)) <= 2.0 &&
            kotlin.math.abs(afterBounds.w-bounds.w) <= 2.0 && kotlin.math.abs(afterBounds.h-bounds.h) <= 2.0,
            "Wheel interaction must zoom the map rather than scroll its viewport")
        assertTrue(!before.contentEquals(zoomFrame.pixels), "Zoom interaction must visibly change the rendered map")
        page.mouse().move(afterBounds.x+baseline.crop.offsetX+baseline.crop.width/2.0,
            afterBounds.y+baseline.crop.offsetY+baseline.crop.height/2.0)
        startFrames()
        repeat(8) {
            page.mouse().wheel(0.0, 120.0)
            nextFrame()
        }
        val reset = stopFrames()
        writeMetrics("map", frameMetrics("map.zoom_in", zoomed) + frameMetrics("map.zoom_out", reset))
    }

    @Test
    fun `measure scrolling seeded flight cards`() = withFailureArtifact {
        repeat(40) { index ->
            val day = LocalDate.of(2020, 1, 1).plusDays(index.toLong())
            seedManualFlight("LH${1300 + index}", "KRK", "FRA", "${day}T08:00", "${day}T09:40")
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        val cards = page.locator("[id^='flight-item-']")
        val first = revealFlightCard()
        val id = checkNotNull(first.getAttribute("id"))
        val anchor = page.locator("#$id")
        val initial = checkNotNull(anchor.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        val x = (initial.x + initial.width / 2.0).coerceIn(1.0, viewport.width - 1.0)
        val y = (initial.y + initial.height / 2.0).coerceIn(1.0, viewport.height - 1.0)
        page.mouse().move(x, y)
        nextFrame()
        startFrames()
        repeat(12) {
            page.mouse().wheel(0.0, 300.0)
            nextFrame()
        }
        val gaps = stopFrames()
        page.waitForCondition {
            // evaluateAll is an atomic snapshot, including the valid empty case.
            // boundingBox() would wait 30s for an evicted lazy row to reappear.
            val currentY = anchor.evaluateAll("nodes => nodes.length ? nodes[0].getBoundingClientRect().y : null") as? Number
            currentY == null || kotlin.math.abs(currentY.toDouble() - initial.y) > 10.0
        }
        cards.first().waitFor()
        assertTrue(cards.count() > 0, "Scrolled history must still contain flight cards")
        writeMetrics("scroll", frameMetrics("flights.scroll_40", gaps))
    }

    private data class HistoryRequests(var started: Int = 0, var completed: Int = 0, var failed: Int = 0, var ok: Int = 0)

    private fun historyRequests(): Map<String, HistoryRequests> {
        val lanes = mapOf("timed" to HistoryRequests(), "date-only" to HistoryRequests())
        fun lane(url: String): HistoryRequests? = when (runCatching { java.net.URI(url).path }.getOrNull()) {
            "/api/v1/flights" -> lanes["timed"]
            "/api/v1/flights/date-only" -> lanes["date-only"]
            else -> null
        }
        page.onRequest { request -> if (request.method() == "GET") lane(request.url())?.let { it.started++ } }
        page.onResponse { response ->
            if (response.request().method() == "GET" && response.ok()) lane(response.url())?.let { it.ok++ }
        }
        page.onRequestFinished { request -> if (request.method() == "GET") lane(request.url())?.let { it.completed++ } }
        page.onRequestFailed { request -> if (request.method() == "GET") lane(request.url())?.let { it.failed++ } }
        return lanes
    }

    private fun awaitFlightHistory(expected: String, history: Map<String, HistoryRequests>) {
        // Do not scroll an empty loading viewport. The header was measured above;
        // real history readiness remains a mandatory separate assertion.
        try {
            assertThat(page.locator("#flight-history-total")).hasText(expected,
                com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(30000.0))
        } catch (failure: AssertionError) {
            println("PERF-HISTORY navigation did not become ready: $history")
            throw failure
        }
    }

    private fun revealFlightCard(): Locator {
        // Match the canonical card tag used by FlightsWebE2ETest. Its clickable
        // semantics merge descendants, so the flight number is not a text locator.
        val card = page.locator("[id^='flight-item-']").first()
        val viewport = checkNotNull(page.viewportSize())
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
        repeat(24) {
            if (card.isVisible) {
                card.scrollComposeIntoView()
                return card
            }
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                card.waitFor(Locator.WaitForOptions().setTimeout(750.0))
                card.scrollComposeIntoView()
                return card
            } catch (_: TimeoutError) {
                // More of the lazy list is composed on the next wheel step.
            }
        }
        card.waitFor()
        card.scrollComposeIntoView()
        return card
    }

    /**
     * Tiny, bounded event audit for the two exact private-history GET paths only. No bodies,
     * raw URLs, identifiers, headers, raw failure messages or account data are copied or emitted.
     * Successful runs keep the same measurements; the geometry snapshot is taken only on failure.
     */
    private class FlightHistoryReadAudit(private val page: Page) {
        private data class Read(
            val source: String,
            val phase: String,
            val startedMs: Long,
            var status: Int? = null,
            var finishedMs: Long? = null,
            var terminal: String = "PENDING",
        )

        private val started = System.nanoTime()
        private val reads = linkedMapOf<Request, Read>()
        private var omitted = 0
        var phase = "setup"

        private fun nowMs(): Long = (System.nanoTime() - started) / 1_000_000

        init {
            page.onRequest { request ->
                if (request.method() != "GET") return@onRequest
                val url = request.url()
                val withoutQuery = url.substringBefore('?')
                if (!withoutQuery.endsWith("/api/v1/flights") && !withoutQuery.endsWith("/api/v1/flights/date-only")) return@onRequest
                val source = when (runCatching { URI.create(url).rawPath }.getOrNull()) {
                    "/api/v1/flights" -> "timed"
                    "/api/v1/flights/date-only" -> "date-only"
                    else -> return@onRequest
                }
                if (reads.size >= 64) {
                    omitted++
                    return@onRequest
                }
                reads[request] = Read(source, phase, nowMs())
            }
            page.onResponse { response ->
                reads[response.request()]?.status = response.status()
            }
            page.onRequestFinished { request ->
                reads[request]?.let { read ->
                    read.terminal = "FINISHED"
                    read.finishedMs = nowMs()
                }
            }
            page.onRequestFailed { request ->
                reads[request]?.let { read ->
                    read.terminal = when (request.failure()) {
                        "net::ERR_ABORTED", "Load request cancelled", "NS_BINDING_ABORTED" -> "ABORTED"
                        "net::ERR_INTERNET_DISCONNECTED" -> "DISCONNECTED"
                        "net::ERR_TIMED_OUT" -> "TIMED_OUT"
                        else -> "FAILED"
                    }
                    read.finishedMs = nowMs()
                }
            }
        }

        fun report() {
            // Atomic locator snapshots also handle the legitimate absent/merged semantics case.
            // If the browser is already gone, still emit the network evidence.
            val semantics = runCatching {
                val availability = page.locator("#flight-history-availability")
                val availabilityCount = availability.count()
                val loadingLabel = availability.evaluateAll("""
                    nodes => nodes.some(n => (n.textContent || '').includes('Loading') ||
                        (n.getAttribute('aria-label') || '').includes('Loading'))
                """.trimIndent()) as Boolean
                val progressCount = availability.locator("[role='progressbar']").count()
                val unknownTotal = page.locator("#flight-history-total").evaluateAll("""
                    nodes => nodes.some(n => (n.textContent || '').trim() === '—' ||
                        (n.getAttribute('aria-label') || '').trim() === '—')
                """.trimIndent()) as Boolean
                val retryCount = page.locator("#flight-history-retry").count()
                val cardCount = page.locator("[id^='flight-item-']").count()
                "availability=$availabilityCount loadingLabel=$loadingLabel progress=$progressCount " +
                    "unknownTotal=$unknownTotal retry=$retryCount cards=$cardCount"
            }.getOrDefault("semantics=unavailable")
            println("TRIPVENTORY_FLIGHT_READ_DIAG phase=$phase ageMs=${nowMs()} $semantics omitted=$omitted")
            reads.values.forEachIndexed { index, read ->
                println("TRIPVENTORY_FLIGHT_READ_DIAG request=${index + 1} source=${read.source} " +
                    "phase=${read.phase} startedMs=${read.startedMs} status=${read.status ?: 0} " +
                    "terminal=${read.terminal} finishedMs=${read.finishedMs ?: -1}")
            }
        }
    }

    private fun overviewReady() {
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.getByText("Your travel in numbers").waitFor()
        page.getByText("Time in the air").waitFor()
        page.locator("#tripventory-startup").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED))
        nextFrame()
    }

    private fun nextFrame() {
        page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
    }

    private fun elapsedMs(block: () -> Unit): Double {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000.0
    }

    private fun startFrames() {
        page.evaluate("""
            () => {
                const state = { active: true, gaps: [], last: null };
                window.__tvPerfFrames = state;
                const tick = t => {
                    if (!state.active) return;
                    if (state.last !== null) state.gaps.push(t - state.last);
                    state.last = t;
                    requestAnimationFrame(tick);
                };
                requestAnimationFrame(tick);
            }
        """.trimIndent())
        nextFrame()
    }

    private fun stopFrames(): List<Double> {
        nextFrame()
        val gaps = page.evaluate("""
            () => {
                const state = window.__tvPerfFrames;
                state.active = false;
                delete window.__tvPerfFrames;
                return state.gaps;
            }
        """.trimIndent()) as List<*>
        val samples = gaps.map { (it as Number).toDouble() }
        assertTrue(samples.size >= 10 && samples.all { it.isFinite() && it > 0 }, "Invalid frame sampling: $samples")
        return samples
    }

    private fun distribution(name: String, samples: List<Double>): List<String> = listOf(
        metric("$name.p50", percentile(samples, 0.50), "ms", samples.size),
        metric("$name.p95", percentile(samples, 0.95), "ms", samples.size)
    )

    private fun frameMetrics(name: String, gaps: List<Double>): List<String> =
        distribution(name, gaps) + metric("$name.gaps_over_25ms", 100.0 * gaps.count { it > 25.0 } / gaps.size, "%", gaps.size)

    private fun percentile(samples: List<Double>, quantile: Double): Double =
        samples.sorted()[ceil(samples.size * quantile).toInt() - 1]

    private fun metric(name: String, value: Double, unit: String, samples: Int): String {
        assertTrue(value.isFinite() && value >= 0, "Invalid metric $name: $value")
        return "$name\t${String.format(Locale.ROOT, "%.3f", value)}\t$unit\t$samples"
    }

    private fun writeMetrics(scenario: String, rows: List<String>) {
        val directory = artifactsDirectory().resolve("performance")
        Files.createDirectories(directory)
        Files.writeString(directory.resolve("$scenario.tsv"), rows.joinToString("\n", postfix = "\n"))
        rows.forEach { println("TRIPVENTORY_WEB_PERF $it") }
    }
}

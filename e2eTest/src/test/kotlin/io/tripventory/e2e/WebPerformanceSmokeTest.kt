package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.WaitUntilState
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil

/**
 * Advisory real-browser measurements on the local PostGIS + Wasm stack.
 * The journey must work; timing is evidence, not an absolute CI threshold.
 */
@Tag("performance")
class WebPerformanceSmokeTest : WebE2ESupport() {
    override val recordBrowserEvidence = false

    @Test
    fun `measure fresh overview and repeat navigation`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val rows = mutableListOf<String>()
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
        repeat(5) {
            toFlights += elapsedMs {
                page.getByText("Flights", Page.GetByTextOptions().setExact(true)).clickCompose()
                page.waitForCondition { page.url().endsWith("#/flights") }
                page.getByLabel("Origin airport").waitFor()
                nextFrame()
            }
            // The flight list is below the search form and lazily composed. Verify
            // the actual card separately, without charging scrolling to navigation.
            revealFlightCard()
            toOverview += elapsedMs {
                page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
                overviewReady()
            }
        }
        rows += distribution("navigation.flights.ready", toFlights)
        rows += distribution("navigation.overview.ready", toOverview)
        writeMetrics("navigation", rows)
    }

    @Test
    fun `measure map wheel interaction frame gaps`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val map = page.getByLabel("Tap a country on the map.", Page.GetByLabelOptions().setExact(false)).first()
        map.waitFor()
        map.scrollComposeIntoView()
        val bounds = checkNotNull(map.boundingBox()) { "World map must be laid out" }
        val viewport = checkNotNull(page.viewportSize())
        val x = bounds.x + bounds.width / 2.0
        val y = bounds.y + bounds.height / 2.0
        assertTrue(x in 0.0..viewport.width.toDouble() && y in 0.0..viewport.height.toDouble())
        page.mouse().move(x, y)
        nextFrame()
        val before = page.screenshot()
        startFrames()
        repeat(8) {
            page.mouse().wheel(0.0, -120.0)
            nextFrame()
        }
        val zoomed = stopFrames()
        val after = page.screenshot()
        assertTrue(!before.contentEquals(after), "Zoom interaction must visibly change the rendered page")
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
        page.getByLabel("Origin airport").waitFor()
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

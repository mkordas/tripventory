package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.options.ReducedMotion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.math.abs
import kotlin.math.roundToInt

class MappaMundiWebE2ETest : WebE2ESupport() {
    private fun seedAtlas() {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        enableManualCountryMarking()
        val catalog = httpClient.send(backendRequest("/api/v1/countries").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, catalog.statusCode())
        val ids = page.evaluate(
            """raw => Object.fromEntries(JSON.parse(raw).countries.map(c => [c.isoAlpha2, c.geoEntityId]))""",
            catalog.body()
        ) as Map<*, *>
        listOf("IT", "BR", "AU", "JP", "ZA", "CA", "IT", "IT", "JP").forEachIndexed { index, code ->
            val id = requireNotNull(ids[code])
            val day = "${2004 + index}-06-01"
            val body = """{"geoEntityId":"$id","stayGroupId":"${java.util.UUID.randomUUID()}","precision":"EXACT_DAY","startsOn":"$day","endsOn":"$day"}"""
            val visit = httpClient.send(backendRequest("/api/v1/visits").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(201, visit.statusCode(), "Seed $code on $day")
        }
    }

    private fun visible(tag: String, inset: Double = 0.0): Locator {
        val target = page.locator("#$tag")
        target.scrollComposeInMainList(browserBottomInset = inset)
        val box = checkNotNull(target.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        assertTrue(box.y >= -0.5 && box.y + box.height <= viewport.height - inset + 0.5 &&
            box.x >= -0.5 && box.x + box.width <= viewport.width + 0.5, "$tag must fit above navigation")
        return target
    }

    private fun ready() {
        page.waitForCondition { page.url().endsWith("#/mappa-mundi") }
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 visits, ']").waitFor()
        page.locator("#mappa-days").waitFor()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone opens the atlas and taps a country in reduced motion`() = withFailureArtifact {
        seedAtlas()
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.REDUCE))
        page.navigate("$webBaseUrl/#/overview")
        val entry = visible("overview-mappa", 96.0)
        captureEvidence("mappa-entry-phone")
        entry.tapComposeInMainList(browserBottomInset = 96.0)
        ready()
        visible("mappa-canvas", 96.0)
        captureEvidence("mappa-visits-phone", stable = true)
        visible("mappa-circle-ITA", 96.0).tapComposeInMainList(browserBottomInset = 96.0)
        val line = visible("mappa-country-measure", 96.0)
        assertTrue(line.innerText().contains("3 visits since 2004"))
        captureEvidence("mappa-country-phone")
        page.locator("#overview-country-close").tapComposeInMainList()
        page.locator("#mappa-days").tapComposeInMainList()
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 days, ']").waitFor()
        visible("mappa-canvas", 96.0)
        captureEvidence("mappa-days-phone", stable = true)
        page.locator("#mappa-back").tapComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/overview") }
    }

    @Test
    @Tag("smoke")
    fun `wide lifetime atlas changes measure hides dots and pans at display cadence`() = withFailureArtifact {
        seedAtlas()
        page.addInitScript("window.__tvMappaMovingDraws = { samples: [], frames: [], moves: [], capturing: false };")
        var reads = 0
        page.onRequest { if (it.url().contains("/api/v1/dashboard/overview-stats")) reads++ }
        page.navigate("$webBaseUrl/#/overview")
        val entry = visible("overview-mappa", 96.0)
        captureEvidence("mappa-entry-wide")
        entry.clickComposeInMainList(browserBottomInset = 96.0)
        ready()
        val map = visible("mappa-canvas")
        captureEvidence("mappa-visits-wide", stable = true)
        val bounds = checkNotNull(map.boundingBox())
        val clip = Page.ScreenshotOptions().setClip(bounds.x, bounds.y, bounds.width, bounds.height)
        val before = page.screenshot(clip)
        page.locator("#mappa-dots").clickCompose()
        frames()
        assertTrue(!before.contentEquals(page.screenshot(clip)), "Hiding the unvisited dots changes the map")
        page.locator("#mappa-discoveries").clickCompose()
        page.locator("#mappa-circle-DEU[aria-label^='Germany, 1 discovery, ']").waitFor()
        page.locator("#mappa-circle-DEU").clickCompose()
        assertTrue(visible("mappa-country-measure").innerText().contains("1 discovery"))
        captureEvidence("mappa-discoveries-wide")
        page.locator("#overview-country-close").clickCompose()
        page.locator("#mappa-visits").clickCompose()
        frames()
        val x = bounds.x + bounds.width / 2
        val y = bounds.y + bounds.height / 2
        page.mouse().move(x, y)
        // A circle becomes actionable after the opening morph. Keep the pointer clear of
        // controls and compare the map interior only, excluding button ripples and tooltips.
        val circle = page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 visits, ']")
        circle.waitFor()
        val initial = checkNotNull(circle.boundingBox())
        val interior = Page.ScreenshotOptions().setClip(bounds.x + 12, bounds.y + 12, bounds.width - 24, bounds.height - 24)
        val start = page.screenshot(interior)
        repeat(2) { page.mouse().wheel(0.0, -120.0); frames() }
        page.waitForCondition {
            val current = circle.boundingBox() ?: return@waitForCondition false
            abs(current.y - initial.y) > 5 || abs(current.x - initial.x) > 5
        }
        val zoomed = checkNotNull(circle.boundingBox())
        val zoomedImage = page.screenshot(interior)
        assertTrue(!start.contentEquals(zoomedImage), "Wheel zoom must move and redraw the circles")

        // A semantic-node bounding box is accessibility evidence, not draw cadence.
        // Capture actual draw completions synchronously, then bucket them using an
        // independent display clock. A deferred callback can alias every other draw.
        frames()
        page.evaluate("""() => {
            const s = window.__tvMappaMovingDraws;
            s.samples.length = 0;
            s.frames.length = 0;
            s.moves.length = 0;
            s.capturing = true;
            s.listener = e => {
                if (s.capturing && e.isTrusted && (e.buttons & 1) && s.moves.length < 512) s.moves.push(performance.now());
            };
            document.addEventListener('pointermove', s.listener, true);
            function tick(t) {
                if (window.__tvMappaMovingDraws !== s || !s.capturing) return;
                if (s.frames.length < 512) s.frames.push(t);
                requestAnimationFrame(tick);
            }
            requestAnimationFrame(tick);
        }""")
        val driverTimes = mutableListOf<Double>()
        val evidence = try {
            // Ensure the display-clock baseline brackets every moving draw.
            frames()
            page.mouse().down()
            try {
                // Real 120 Hz input workload, same distance and duration. It can
                // legitimately coalesce at a 60 Hz display, but not be a 30 Hz test.
                val interval = 1_000_000_000L / 120
                var deadline = System.nanoTime()
                repeat(120) { index ->
                    deadline += interval
                    while (true) {
                        val remaining = deadline - System.nanoTime()
                        if (remaining <= 0L) break
                        java.util.concurrent.locks.LockSupport.parkNanos(remaining)
                    }
                    driverTimes += System.nanoTime() / 1_000_000.0
                    page.mouse().move(x + index + 1.0, y + (index + 1) * 0.5)
                    if (System.nanoTime() - deadline > interval) deadline = System.nanoTime()
                }
            } finally {
                page.mouse().up()
            }
            frames()
            page.evaluate("() => ({ samples: window.__tvMappaMovingDraws.samples.slice(), frames: window.__tvMappaMovingDraws.frames.slice(), moves: window.__tvMappaMovingDraws.moves.slice() })") as Map<*, *>
        } finally {
            page.evaluate("""() => {
                const s = window.__tvMappaMovingDraws;
                if (s) {
                    s.capturing = false;
                    document.removeEventListener('pointermove', s.listener, true);
                    delete window.__tvMappaMovingDraws;
                }
            }""")
        }
        fun numbers(key: String) = (evidence[key] as List<*>).map { (it as Number).toDouble() }
        val raw = numbers("samples")
        val displayFrames = numbers("frames")
        val pointerMoves = numbers("moves")
        fun intervals(times: List<Double>) = times.zipWithNext { a, b -> b - a }.sorted()
        fun describe(times: List<Double>): String {
            val gaps = intervals(times)
            if (gaps.isEmpty()) return "n=${times.size}"
            val median = gaps[gaps.size / 2]
            val p95 = gaps[((gaps.size * 0.95).toInt()).coerceAtMost(gaps.lastIndex)]
            return "n=${times.size}, median=${median}ms, p95=${p95}ms"
        }
        val baseDiagnostic = "draw completions ${describe(raw)}; display ${describe(displayFrames)}; " +
            "trusted input ${describe(pointerMoves)}; driver ${describe(driverTimes)}"
        fun ordered(times: List<Double>, strict: Boolean): Boolean = times.isNotEmpty() &&
            times.all { it.isFinite() } && times.zipWithNext().all { (a, b) -> if (strict) b > a else b >= a }
        assertTrue(ordered(raw, false) && ordered(displayFrames, true) && ordered(pointerMoves, true) &&
            ordered(driverTimes, true), "Invalid timing samples: $baseDiagnostic")
        assertTrue(raw.first() >= displayFrames.first() && raw.last() < displayFrames.last(),
            "Display baseline must bracket every draw: $baseDiagnostic")
        val movingFrames = buildList<Double> {
            var i = 0
            for (time in raw) {
                while (i + 1 < displayFrames.size && displayFrames[i + 1] <= time) i++
                check(i + 1 < displayFrames.size)
                val frame = displayFrames[i]
                if (lastOrNull() != frame) add(frame)
            }
        }
        val diagnostic = "$baseDiagnostic; moving frames ${describe(movingFrames)}"
        println("Mappa movement cadence: $diagnostic")
        fun medianFps(times: List<Double>): Int {
            val gaps = intervals(times)
            if (gaps.isEmpty()) return 0
            return (1000.0 / gaps[gaps.size / 2]).roundToInt()
        }
        assertTrue(displayFrames.size >= 25 && medianFps(displayFrames) >= 60,
            "Host display cadence cannot establish 60 FPS: $diagnostic")
        assertTrue(pointerMoves.size >= 25 && medianFps(pointerMoves) >= 60,
            "Physical input cadence cannot establish 60 FPS: $diagnostic")
        val panned = checkNotNull(circle.boundingBox())
        assertTrue(panned.x - zoomed.x > 40 && panned.y - zoomed.y > 20, "Dragging must move the zoomed map")
        assertTrue(abs(checkNotNull(map.boundingBox()).y - bounds.y) < 2)
        assertTrue(!zoomedImage.contentEquals(page.screenshot(interior)), "Pan must visibly redraw the map")
        val gaps = intervals(movingFrames)
        assertTrue(gaps.all { it.isFinite() && it > 0.0 }, "Moving draw samples must be monotonic display frames: $diagnostic")
        assertTrue(gaps.size >= 24, "Only ${gaps.size} moving draw intervals during the drag: $diagnostic")
        val fps = medianFps(movingFrames)
        assertTrue(fps >= 60, "Median moving Canvas draw cadence was $fps fps: $diagnostic")
        captureEvidence("mappa-zoom-wide", stable = true)
        page.locator("#mappa-fit").clickCompose()
        page.mouse().move(x, y)
        page.waitForCondition {
            val fit = circle.boundingBox() ?: return@waitForCondition false
            abs(fit.x - initial.x) < 1 && abs(fit.y - initial.y) < 1
        }
        // A transient zoom-control tooltip can overlap the map while it dismisses.
        // Wait for the same exact pixels; do not mask differences or relax equality.
        page.waitForCondition { start.contentEquals(page.screenshot(interior)) }
        assertTrue(start.contentEquals(page.screenshot(interior)), "Fit restores the original map")
        assertEquals(1, reads, "The atlas hands off its existing footprint")
    }

    private fun frames() {
        page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `empty deep link has no measure controls`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/mappa-mundi")
        visible("mappa-canvas", 96.0)
        assertEquals(0, page.locator("#mappa-days").count())
        visible("mappa-empty", 96.0)
        captureEvidence("mappa-empty-phone", stable = true)
    }
}

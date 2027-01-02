package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.options.ReducedMotion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.regex.Pattern
import kotlin.math.abs
import kotlin.math.roundToInt

// This class captures actual trusted-pointer and display-frame cadence. Another
// simultaneous browser class makes those physical host measurements ambiguous.
// Keep every 60 FPS and interaction assertion, but isolate this qualification.
@Isolated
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
        target.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
        val box = checkNotNull(target.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        assertTrue(box.y >= -0.5 && box.y + box.height <= viewport.height - inset + 0.5 &&
            box.x >= -0.5 && box.x + box.width <= viewport.width + 0.5, "$tag must fit above navigation")
        return target
    }

    private fun withSettledCopy(capture: () -> Unit) {
        // A healthy seeded account must settle without an offline-copy warning.
        // Never dismiss the banner to make the screenshot pass.
        val notice = page.locator("#offline-copy-notice, #error-banner-message")
        try {
            // The wide handoff deliberately holds a real GET while asynchronous
            // Overview index/payload generations settle. CI trace proved write
            // completions at 11–13s and a newer payload still pending at the
            // old five-second assertion. Wait for actual transaction completion
            // within the existing owner observer budget, not for elapsed time.
            if (page.evaluate("() => Array.isArray(window.__tvMappaReceiptEvents)") == true) {
                page.waitForCondition({
                    val confirmed = page.evaluate("""() => {
                        const e = window.__tvMappaReceiptEvents;
                        const scopes = ['overview-period', 'overview-index'];
                        return scopes.every(s => {
                            const events = e.filter(x => x[0] === s);
                            const issued = events.filter(x => x[1] === 'issued').length;
                            return issued > 0 && issued === events.filter(x => x[1] === 'complete').length &&
                                !events.some(x => x[1] === 'abort');
                        });
                    }""") == true
                    confirmed && notice.count() == 0
                }, Page.WaitForConditionOptions().setTimeout(30_000.0))
            }
            assertThat(notice).hasCount(0)
        } catch (failure: Throwable) {
            // No private keys, values, generation identifiers or record data. These receipts
            // distinguish a slow/absent IndexedDB commit from a stale visible warning.
            val receipts = page.evaluate("() => window.__tvMappaReceiptEvents || []")
            failure.addSuppressed(AssertionError("Atlas receipt transaction phases: $receipts"))
            throw failure
        }
        capture()
        assertTrue(notice.count() == 0, "Offline state changed during atlas capture")
    }

    private fun ready() {
        page.waitForCondition { page.url().endsWith("#/mappa-mundi") }
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 visits, ']").waitFor()
        page.locator("#mappa-days").waitFor()
        // Overview deep links also share this tab, but the atlas must own its route.
        assertThat(page.locator("#overview-mappa, #overview-stats")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone opens the atlas and taps a country in reduced motion`() = withFailureArtifact {
        seedAtlas()
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.REDUCE))
        page.navigate("$webBaseUrl/#/overview")
        // Hydrating the lifetime response can replace the disabled semantic node.
        // On phone, frame the enabled entry. The wide test intentionally holds the response.
        val entry = page.locator("#overview-mappa")
        page.waitForCondition { entry.isEnabled() }
        visible("overview-mappa", 96.0)
        assertThat(entry).isEnabled()
        withSettledCopy { captureEvidence("mappa-entry-phone") }
        entry.tapComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        ready()
        visible("mappa-canvas", 96.0)
        withSettledCopy { captureEvidence("mappa-visits-phone", stable = true) }
        visible("mappa-circle-ITA", 96.0).tapComposeInMainList(browserBottomInset = 96.0)
        val line = visible("mappa-country-measure", 96.0)
        assertTrue(line.innerText().contains("3 visits since 2004"))
        withSettledCopy { captureEvidence("mappa-country-phone") }
        page.locator("#overview-country-close").tapComposeInMainList()
        page.locator("#mappa-days").tapComposeInMainList()
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 days, ']").waitFor()
        visible("mappa-canvas", 96.0)
        withSettledCopy { captureEvidence("mappa-days-phone", stable = true) }
        page.locator("#mappa-mode-bubbles").tapComposeInMainList()
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 days, ']").waitFor()
        visible("mappa-canvas", 96.0)
        withSettledCopy { captureEvidence("mappa-bubbles-phone", stable = true) }
        page.locator("#mappa-mode-globe").tapComposeInMainList()
        // Reduced motion shows the finished globe, turned to the country with the highest total.
        page.locator("#mappa-circle-ITA[aria-label^='Italy, 3 days, ']").waitFor()
        assertEquals(0, page.locator("#mappa-spin").count())
        visible("mappa-canvas", 96.0)
        withSettledCopy { captureEvidence("mappa-globe-phone", stable = true) }
        page.locator("#mappa-back").tapComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/overview") }
    }

    @Test
    @Tag("smoke")
    @Tag("native-cdp-input")
    fun `wide lifetime atlas changes measure hides dots and pans at display cadence`() = withFailureArtifact {
        seedAtlas()
        page.addInitScript("window.__tvMappaMovingDraws = { samples: [], stages: [], frames: [], moves: [], capturing: false };")
        page.addInitScript("""
            (() => {
                window.__tvMappaReceiptEvents = [];
                const put = IDBObjectStore.prototype.put;
                function record(scope, phase) {
                    const events = window.__tvMappaReceiptEvents;
                    if (events.length < 96) events.push([scope, phase, Math.round(performance.now())]);
                }
                IDBObjectStore.prototype.put = function (value, key) {
                    const request = put.apply(this, arguments);
                    if (typeof key !== 'string') return request;
                    const scope = key.includes('overview_period_keys') ? 'overview-index' :
                        key.includes('overview_stats_v3_') ? 'overview-period' :
                        key.includes('flights_date_only') ? 'date-only' : null;
                    if (!scope || (!key.endsWith('.manifest') && !key.startsWith('tripventory.cache.'))) return request;
                    record(scope, 'issued');
                    this.transaction.addEventListener('complete', () => record(scope, 'complete'), { once: true });
                    this.transaction.addEventListener('abort', () => record(scope, 'abort'), { once: true });
                    return request;
                };
            })();
        """.trimIndent())
        fun isAtlasRead(url: String, method: String) =
            method == "GET" && URI.create(url).path == "/api/v1/dashboard/overview-stats"
        val reads = mutableListOf<String>()
        val responses = mutableListOf<Int>()
        var phase = "overview"
        page.onRequest {
            if (isAtlasRead(it.url(), it.method())) reads += "$phase: ${URI.create(it.url()).rawQuery.orEmpty()}"
        }
        page.onResponse { if (isAtlasRead(it.url(), it.request().method())) responses += it.status() }
        // Force actual cold history hydration to finish after the atlas handoff.
        // This is a real GET to the seeded backend, not a substitute response.
        val historyPath = "/api/v1/flights/date-only"
        var heldHistory: Route? = null
        var historyHeldOnce = false
        page.route("**$historyPath") { route ->
            if (!historyHeldOnce && route.request().method() == "GET") {
                historyHeldOnce = true
                heldHistory = route
            } else route.resume()
        }
        // Hold the real lifetime read before it reaches the backend. The entry stays visible
        // but must not trigger a duplicate request while the Overview snapshot is in flight.
        var firstRead: Route? = null
        var heldOnce = false
        page.route(Pattern.compile(".*/api/v1/dashboard/overview-stats(?:\\?.*)?$")) { route ->
            if (!heldOnce && isAtlasRead(route.request().url(), route.request().method())) {
                heldOnce = true
                firstRead = route
            } else route.resume()
        }
        try {
            page.navigate("$webBaseUrl/#/overview")
            val entry = try {
                page.waitForCondition { firstRead != null }
                visible("overview-mappa", 96.0).also {
                    assertTrue(!it.isEnabled(), "The lifetime atlas entry waits visibly for its existing read")
                    assertEquals(1, reads.size, "No duplicate request before the lifetime handoff: $reads")
                }
            } finally {
                firstRead?.resume()
            }
            page.waitForCondition { entry.isEnabled() }
            assertEquals(listOf(200), responses, "A successful real lifetime response is ready before opening the atlas")
            // Do not keep the real date-only request blocked during screenshot
            // receipt settling: its production source timeout is 15 seconds.
            // Capture the settled Overview entry after the handoff assertions.
            assertEquals(1, reads.size, "The existing Overview footprint is still the sole read: $reads")
            phase = "handoff"
            entry.clickComposeInMainList(browserBottomInset = 96.0)
            ready()
            assertEquals(1, reads.size, "Opening the atlas must reuse the existing footprint: $reads")
            page.waitForCondition { heldHistory != null }
            phase = "history hydration after handoff"
            val historyResponse = page.waitForResponse({ response ->
                response.request().method() == "GET" && URI.create(response.url()).path == historyPath
            }) {
                val held = checkNotNull(heldHistory)
                heldHistory = null
                held.resume()
            }
            assertEquals(200, historyResponse.status(), "The real initial flight history must complete")
        } finally {
            heldHistory?.resume()
        }
        val map = visible("mappa-canvas")
        withSettledCopy { captureEvidence("mappa-visits-wide", stable = true) }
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
        withSettledCopy { captureEvidence("mappa-discoveries-wide") }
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
        val driverTimes = mutableListOf<Double>()
        val evidence = NativeChromiumMouse.open(sessionBrowser, context, page).use { nativeMouse ->
            // Start the bounded display baseline only after the external input transport and
            // exact target are ready. Endpoint setup is not part of moving draw cadence.
            page.evaluate("""() => {
                const s = window.__tvMappaMovingDraws;
                s.samples.length = 0;
                s.stages.length = 0;
                s.frames.length = 0;
                s.moves.length = 0;
                s.capturing = true;
                s.listener = e => {
                    if (s.capturing && e.isTrusted && e.pointerType === 'mouse' && (e.buttons & 1) && s.moves.length < 512) s.moves.push(performance.now());
                };
                document.addEventListener('pointermove', s.listener, true);
                function tick(t) {
                    if (window.__tvMappaMovingDraws !== s || !s.capturing) return;
                    if (s.frames.length < 512) s.frames.push(t);
                    requestAnimationFrame(tick);
                }
                requestAnimationFrame(tick);
            }""")
            try {
                frames()
                driverTimes += nativeMouse.drag(x, y, steps = 120, frequencyHz = 120, deltaX = 120.0, deltaY = 60.0)
                frames()
                page.evaluate("() => ({ samples: window.__tvMappaMovingDraws.samples.slice(), stages: window.__tvMappaMovingDraws.stages.slice(), frames: window.__tvMappaMovingDraws.frames.slice(), moves: window.__tvMappaMovingDraws.moves.slice() })") as Map<*, *>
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
        }
        fun numbers(key: String) = (evidence[key] as List<*>).map { (it as Number).toDouble() }
        val raw = numbers("samples")
        // Diagnostic only: this is synchronous CPU submission, not display cadence or GPU completion.
        val stages = (evidence["stages"] as? List<*>)?.mapNotNull { item ->
            (item as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() }?.takeIf { it.size == 5 && it.all { value -> value.isFinite() } }
        }.orEmpty()
        if (stages.size == raw.size && stages.isNotEmpty()) {
            fun durations(index: Int): String {
                val sorted = stages.map { it[index] }.sorted()
                return "median=${sorted[sorted.size / 2]}ms, p95=${sorted[((sorted.size * 0.95).toInt()).coerceAtMost(sorted.lastIndex)]}ms"
            }
            println("Mappa synchronous draw stages: n=${stages.size}, geometry draws=${stages.count { it[4] > 0 }}, " +
                "poses ${durations(0)}, geometry ${durations(1)}, floating labels ${durations(2)}, total CPU ${durations(3)}")
        }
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
        assertTrue(ordered(raw, false) && ordered(displayFrames, true) && ordered(pointerMoves, false) &&
            ordered(driverTimes, true), "Invalid timing samples: $baseDiagnostic")
        assertTrue(raw.first() >= displayFrames.first() && raw.last() < displayFrames.last() &&
            pointerMoves.first() >= displayFrames.first() && pointerMoves.last() < displayFrames.last(),
            "Display baseline must bracket every draw and trusted mouse event: $baseDiagnostic")
        val movingFrames = distinctDisplayFramesForSamples(raw, displayFrames)
        val trustedMoveFrames = distinctDisplayFramesForSamples(pointerMoves, displayFrames)
        val diagnostic = "$baseDiagnostic; moving frames ${describe(movingFrames)}; trusted input frames ${describe(trustedMoveFrames)}"
        println("Mappa movement cadence: $diagnostic")
        fun medianFps(times: List<Double>): Int {
            val gaps = intervals(times)
            if (gaps.isEmpty()) return 0
            return (1000.0 / gaps[gaps.size / 2]).roundToInt()
        }
        assertTrue(displayFrames.size >= 25 && medianFps(displayFrames) >= 60,
            "Host display cadence cannot establish 60 FPS: $diagnostic")
        assertTrue(pointerMoves.size >= 25 && trustedMoveFrames.size >= 25 && medianFps(trustedMoveFrames) >= 60,
            "Physical input cadence cannot establish 60 FPS: $diagnostic")
        // Compose publishes accessibility bounds independently of Canvas drawing. Wait for
        // the actual post-drag node position without adding any input or draw samples.
        page.waitForCondition({
            val current = circle.boundingBox() ?: return@waitForCondition false
            current.x - zoomed.x > 40 && current.y - zoomed.y > 20
        }, Page.WaitForConditionOptions().setTimeout(5000.0))
        val panned = checkNotNull(circle.boundingBox())
        assertTrue(panned.x - zoomed.x > 40 && panned.y - zoomed.y > 20,
            "Dragging must move the zoomed map: zoomed=$zoomed, panned=$panned")
        assertTrue(abs(checkNotNull(map.boundingBox()).y - bounds.y) < 2)
        assertTrue(!zoomedImage.contentEquals(page.screenshot(interior)), "Pan must visibly redraw the map")
        val gaps = intervals(movingFrames)
        assertTrue(gaps.all { it.isFinite() && it > 0.0 }, "Moving draw samples must be monotonic display frames: $diagnostic")
        assertTrue(gaps.size >= 24, "Only ${gaps.size} moving draw intervals during the drag: $diagnostic")
        val fps = medianFps(movingFrames)
        assertTrue(fps >= 60, "Median moving Canvas draw cadence was $fps fps: $diagnostic")
        withSettledCopy { captureEvidence("mappa-zoom-wide", stable = true) }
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
        // Screenshot recording defaults to reduced motion. This desktop case deliberately
        // exercises the animated story; the phone case above retains reduced motion.
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.NO_PREFERENCE))
        assertEquals(false, page.evaluate("() => matchMedia('(prefers-reduced-motion: reduce)').matches"))
        page.locator("#mappa-mode-globe").clickCompose()
        val replay = page.locator("#mappa-replay")
        val spin = page.locator("#mappa-spin")
        val storyYear = page.locator("#mappa-year")
        assertThat(replay).hasAccessibleName("Replay")
        assertThat(spin).hasAccessibleName("Pause")
        storyYear.waitFor()
        // Observe actual completion before testing the physical replay control.
        storyYear.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        replay.clickCompose(requireWholeBounds = true)
        storyYear.waitFor()
        assertTrue(storyYear.innerText().toInt() in 2004..2020, "Replay must show a seeded chronology year")
        storyYear.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(spin).hasAccessibleName("Pause")
        spin.clickCompose(requireWholeBounds = true)
        assertThat(spin).hasAccessibleName("Play")
        page.mouse().move(x, y)
        // The button's tooltip may still be closing; a turning globe would never give two equal frames.
        page.waitForCondition { page.screenshot(interior).also { frames() }.contentEquals(page.screenshot(interior)) }
        withSettledCopy { captureEvidence("mappa-globe-wide") }
        assertEquals(1, reads.size, "The atlas hands off its existing footprint; actual GET queries: $reads")
        assertEquals(listOf(200), responses, "The handoff does not need another backend response")
        page.locator("#mappa-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/overview") }
        visible("overview-mappa", 96.0)
        withSettledCopy { captureEvidence("mappa-entry-wide") }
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
        withSettledCopy { captureEvidence("mappa-empty-phone", stable = true) }
    }
}

/** Both draw completions and real trusted input occupy distinct independent display-clock frames. */
internal fun distinctDisplayFramesForSamples(samples: List<Double>, displayFrames: List<Double>): List<Double> = buildList {
    var i = 0
    for (time in samples) {
        check(displayFrames.isNotEmpty() && time >= displayFrames.first())
        while (i + 1 < displayFrames.size && displayFrames[i + 1] <= time) i++
        check(i + 1 < displayFrames.size)
        val frame = displayFrames[i]
        if (lastOrNull() != frame) add(frame)
    }
}

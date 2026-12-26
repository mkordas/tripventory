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

        // Sample only frames where the map has actually moved, using the same projected
        // circle center as the canvas. A browser repaint of a stationary map is not a sample.
        circle.evaluate("""circle => {
            window.mappaFrames = [];
            // Compose can replace a semantic node while updating its position. Resolve
            // the current one in its shadow root, never the bounds of a detached element.
            const root = circle.getRootNode();
            let previous = circle.getBoundingClientRect().x;
            function frame(t) {
                if (!window.mappaFrames) return;
                const current = root.querySelector('#mappa-circle-ITA')?.getBoundingClientRect();
                if (current && current.width > 0 && current.x !== previous) {
                    window.mappaFrames.push(t);
                    previous = current.x;
                }
                requestAnimationFrame(frame);
            }
            requestAnimationFrame(frame);
        }""")
        page.mouse().down()
        // Protocol mouse steps can be coalesced into a single frame on fast hosts.
        // Drive a continuous one-second drag, with one real move per display frame.
        repeat(60) { index ->
            page.evaluate("() => new Promise(requestAnimationFrame)")
            page.mouse().move(x + 2.0 * (index + 1), y + index + 1)
        }
        page.mouse().up()
        frames()
        val timestamps = (page.evaluate("() => { const f = window.mappaFrames; delete window.mappaFrames; return f; }")
            as List<*>).map { (it as Number).toDouble() }
        val panned = checkNotNull(circle.boundingBox())
        assertTrue(panned.x - zoomed.x > 40 && panned.y - zoomed.y > 20, "Dragging must move the zoomed map")
        assertTrue(abs(checkNotNull(map.boundingBox()).y - bounds.y) < 2)
        assertTrue(!zoomedImage.contentEquals(page.screenshot(interior)), "Pan must visibly redraw the map")
        val gaps = timestamps.zipWithNext { a, b -> b - a }.sorted()
        assertTrue(gaps.size >= 24, "Only ${gaps.size} movement intervals during the drag")
        val fps = (1000.0 / gaps[gaps.size / 2]).roundToInt()
        assertTrue(fps >= 60, "Median pan/zoom cadence was $fps fps")
        captureEvidence("mappa-zoom-wide", stable = true)
        page.locator("#mappa-fit").clickCompose()
        page.mouse().move(x, y)
        page.waitForCondition {
            val fit = circle.boundingBox() ?: return@waitForCondition false
            abs(fit.x - initial.x) < 1 && abs(fit.y - initial.y) < 1
        }
        frames()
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

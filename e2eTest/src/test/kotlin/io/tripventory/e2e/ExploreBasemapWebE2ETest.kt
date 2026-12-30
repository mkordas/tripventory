package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Collections
import javax.imageio.ImageIO

/**
 * TV-802: the qualified CARTO basemap, driven only by synthetic tiles. The runtime key is injected
 * through the runtime contract (`window.TRIPVENTORY_MAP_TILE_KEY`); every tile host request is
 * intercepted, so CI never reaches CARTO. Tiles are solid magenta, a colour the dark `ATLAS` never uses,
 * so a pixel count proves tiles were fetched, decoded and drawn (not merely requested).
 */
class ExploreBasemapWebE2ETest : WebE2ESupport() {
    private val tileHost = "https://*.basemaps.cartocdn.com/**"
    private val requests = Collections.synchronizedList(mutableListOf<com.microsoft.playwright.Request>())

    private val tilePngs by lazy { mapOf(256 to encodeTilePng(256), 512 to encodeTilePng(512)) }

    private fun encodeTilePng(px: Int): ByteArray {
        val image = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.color = Color(255, 0, 255)
        g.fillRect(0, 0, px, px)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun serveSyntheticTiles() {
        context.route(tileHost) { route ->
            requests += route.request()
            val px = if (route.request().url().contains("@2x")) 512 else 256
            route.fulfill(
                Route.FulfillOptions().setStatus(200).setContentType("image/png")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBodyBytes(tilePngs.getValue(px)),
            )
        }
    }

    private fun openExploreWithKey() {
        context.addInitScript("window.TRIPVENTORY_MAP_TILE_KEY = 'synthetic-test-key';")
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.visibleExploreCenter("explore-sight-map")
    }

    private fun zoomUntil(done: () -> Boolean) {
        for (step in 0 until 8) {
            if (done()) return
            page.locator("#explore-map-zoom-in").scrollComposeInMainList(minimumStableMillis = 350L)
            page.locator("#explore-map-zoom-in").clickPaintedControl("main-scroll-list")
            assertThat(page.locator("#flight-window-panel")).hasCount(0)
        }
        check(done()) { "map never reached the condition after 8 zoom steps" }
    }

    private fun magentaFraction(): Double {
        val shot = page.locator("#explore-sight-map").screenshot()
        val image = ImageIO.read(ByteArrayInputStream(shot))
        var hits = 0L
        val row = IntArray(image.width)
        for (y in 0 until image.height) {
            image.getRGB(0, y, image.width, 1, row, 0, image.width)
            for (rgb in row) {
                val red = (rgb ushr 16) and 0xff
                val green = (rgb ushr 8) and 0xff
                val blue = rgb and 0xff
                if (red > 200 && blue > 200 && green < 80) hits++
            }
        }
        return hits.toDouble() / (image.width.toLong() * image.height)
    }

    private fun assertAttributionSeparateFromMapContent() {
        val attribution = page.locator("#explore-map-attribution")
        assertThat(attribution).isVisible()
        assertThat(attribution).containsText("OpenStreetMap contributors")
        assertThat(attribution).containsText("CARTO")
        val box = checkNotNull(attribution.boundingBox())
        val map = checkNotNull(page.locator("#explore-sight-map").boundingBox())
        assertTrue(
            box.x >= map.x - 1 && box.x + box.width <= map.x + map.width + 1,
            "attribution must stay in the map card",
        )
        assertTrue(
            box.y >= map.y + map.height - 1,
            "attribution must not cover the projected viewport or any marker hit target",
        )
        for (id in listOf("explore-map-zoom-in", "explore-map-zoom-out")) {
            val control = page.locator("#$id").boundingBox() ?: continue
            val overlap = box.x < control.x + control.width && control.x < box.x + box.width &&
                box.y < control.y + control.height && control.y < box.y + box.height
            assertFalse(overlap, "attribution must not overlap #$id")
        }
    }

    private fun assertTileRequestsAreMinimal() {
        val tileUrl = Regex("""^https://[a-d]\.basemaps\.cartocdn\.com/dark_all/\d+/\d+/\d+(@2x)?\.png\?key=synthetic-test-key$""")
        assertTrue(requests.isNotEmpty(), "no tile request was made")
        synchronized(requests) {
            for (request in requests) {
                assertTrue(tileUrl.matches(request.url()), "unexpected tile URL ${request.url()}")
                val headers = request.headers().keys.map { it.lowercase() }
                assertFalse("cookie" in headers || "authorization" in headers, "tile request carries credentials: $headers")
                assertFalse(request.headers()["referer"].orEmpty().contains("#"), "referer must be origin-only")
            }
        }
    }

    @Test
    @Tag("smoke")
    fun `ordinary wheel zooms Explore and pan loads fresh tiles`() = withFailureArtifact {
        serveSyntheticTiles()
        openExploreWithKey()
        // Below the fade start the offline atlas is alone: no tile request yet.
        assertEquals(0, requests.size)
        val map = page.locator("#explore-sight-map")
        // Observe the settled real atlas, not the transient startup/storage row.
        // The entire before/after geometry assertion remains unchanged.
        assertThat(page.locator("#explore-counter-complete")).isVisible()
        val before = map.requireStablePaintedBounds(verticalInset = 0.0)
        assertEquals(0, requests.size, "No tiles before a real camera gesture")
        page.mouse().move(before.x + before.width / 2, before.y + before.height / 2)
        // No modifier or button click. A wheel must move the camera far enough for the
        // synthetic basemap to appear, rather than scrolling the surrounding page.
        repeat(8) { page.mouse().wheel(0.0, -120.0) }
        // Locator.screenshot scrolls the target into view. Verify the surrounding
        // geometry using only the actual wheel and its resulting tile requests first.
        page.waitForCondition { requests.isNotEmpty() }
        page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
        val afterWheel = checkNotNull(map.boundingBox())
        assertTrue(kotlin.math.abs(afterWheel.x - before.x) <= 2 && kotlin.math.abs(afterWheel.y - before.y) <= 2,
            "The map must stay in place while the wheel zooms its camera: " +
                "before=(${before.x}, ${before.y}) after=(${afterWheel.x}, ${afterWheel.y})")
        page.waitForCondition { magentaFraction() > 0.2 }
        assertAttributionSeparateFromMapContent()
        assertTileRequestsAreMinimal()
        captureEvidence("explore-basemap-synthetic-wide")

        val seen = synchronized(requests) { requests.map { it.url() }.toSet().size }
        val box = checkNotNull(map.boundingBox())
        val y = box.y + box.height / 2
        page.mouse().move(box.x + box.width * 0.8, y)
        page.mouse().down()
        page.mouse().move(box.x + box.width * 0.2, y, com.microsoft.playwright.Mouse.MoveOptions().setSteps(12))
        page.mouse().up()
        page.waitForCondition { synchronized(requests) { requests.map { it.url() }.toSet().size } > seen }
        page.waitForCondition { magentaFraction() > 0.2 } // cached or fresh tiles cover the moved viewport
        assertTileRequestsAreMinimal()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone shows tiles and attribution without covering the zoom controls`() = withFailureArtifact {
        serveSyntheticTiles()
        openExploreWithKey()
        zoomUntil { magentaFraction() > 0.2 }
        assertAttributionSeparateFromMapContent()
        assertTileRequestsAreMinimal()
        captureEvidence("explore-basemap-synthetic-phone")
    }

    @Test
    @Tag("smoke")
    fun `without a key the atlas stays alone and no tile host is contacted`() = withFailureArtifact {
        serveSyntheticTiles()
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.visibleExploreCenter("explore-sight-map")
        repeat(5) {
            page.locator("#explore-map-zoom-in").scrollComposeInMainList(minimumStableMillis = 350L)
            page.locator("#explore-map-zoom-in").clickPaintedControl("main-scroll-list")
            assertThat(page.locator("#flight-window-panel")).hasCount(0)
        }
        assertThat(page.locator("#explore-sight-map")).isVisible()
        assertEquals(0, requests.size)
        assertThat(page.locator("#explore-map-attribution")).hasCount(0)
        assertEquals(0.0, magentaFraction(), 0.0)
    }

    @Test
    @Tag("smoke")
    fun `an unreachable tile host falls back to the atlas without an error screen`() = withFailureArtifact {
        allowedConsoleErrorFragments += "Failed to load resource" // the intercepted host is deliberately offline
        context.route(tileHost) { route -> requests += route.request(); route.abort("internetdisconnected") }
        openExploreWithKey()
        zoomUntil { requests.isNotEmpty() }
        assertThat(page.locator("#explore-sight-map")).isVisible()
        assertEquals(0.0, magentaFraction(), 0.0)
        assertThat(page.locator("[id^='explore-result-']").first()).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `a rate limited key disables the provider and leaves the atlas`() = withFailureArtifact {
        allowedConsoleErrorFragments += "Failed to load resource" // HTTP 429 is logged by the browser itself
        context.route(tileHost) { route ->
            requests += route.request()
            route.fulfill(
                Route.FulfillOptions().setStatus(429)
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*")).setBody("limit"),
            )
        }
        openExploreWithKey()
        zoomUntil { requests.isNotEmpty() }
        assertThat(page.locator("#explore-map-attribution")).hasCount(0)
        assertEquals(0.0, magentaFraction(), 0.0)
        assertThat(page.locator("#explore-sight-map")).isVisible()
    }
}

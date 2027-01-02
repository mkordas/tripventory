package io.tripventory.e2e

import com.microsoft.playwright.Mouse
import com.microsoft.playwright.Request
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin

/** Actual Explore layer interactions using locally generated pixels only. Never a real imagery provider. */
class EarthLayersWebE2ETest : WebE2ESupport() {
    private val map get() = page.locator("#explore-sight-map")
    private val credit get() = page.locator("#earth-credit")
    private val externalRequests = mutableSetOf<String>()
    private fun origin(uri: URI): Triple<String, String?, Int> =
        Triple(uri.scheme, uri.host, if (uri.port != -1) uri.port else if (uri.scheme == "https") 443 else 80)

    private fun syntheticWeather(uri: URI, method: String): Boolean =
        method == "GET" && origin(uri) == Triple("https", "api.open-meteo.com", 443) &&
            uri.userInfo == null && uri.path == "/v1/forecast"

    private fun generatedJpeg(): String {
        val bitmap = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        // A shaded, intentionally fictional terrain texture; no geographical data or licensed photo.
        for (y in 0 until 256) for (x in 0 until 256) {
            val ridge = sin(x * 0.045 + sin(y * 0.04) * 2.0) * cos(y * 0.029) +
                sin((x + y) * 0.12) * 0.16 + cos((x - y) * 0.19) * 0.08
            val shade = (ridge * 13.0).toInt()
            val color = if (ridge < -0.55) Color(38 + shade, 100 + shade, 125 + shade)
            else Color(69 + shade, 137 + shade, 88 + shade)
            bitmap.setRGB(x, y, color.rgb)
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "jpeg", it) }.toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun openFixture(mode: String = "full") {
        val loopbacks = listOf(URI(webBaseUrl), URI(backendBaseUrl))
        assertTrue(loopbacks.all { it.scheme in setOf("http", "https") && it.userInfo == null &&
            it.host in setOf("localhost", "127.0.0.1", "[::1]", "::1") },
            "The synthetic fixture is intentionally available only on a loopback test origin")
        val allowed = loopbacks.map(::origin).toSet()
        fun permitted(uri: URI) = uri.userInfo == null && origin(uri) in allowed
        fun audit(uri: URI) { externalRequests += "${uri.scheme}://${uri.host}${uri.path}" }
        // Catch every external HTTP(S) destination, not a list of current imagery providers.
        // Match the harness's existing synthetic weather response; never fetch it externally.
        context.onRequest { request ->
            val uri = URI(request.url())
            if (uri.scheme in setOf("http", "https") && !permitted(uri) &&
                !syntheticWeather(uri, request.method())) audit(uri)
        }
        context.route("**/*") { route ->
            val uri = URI(route.request().url())
            when {
                permitted(uri) -> route.resume()
                syntheticWeather(uri, route.request().method()) -> route.fulfill(Route.FulfillOptions()
                    .setStatus(200).setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
                uri.scheme in setOf("http", "https") -> {
                    audit(uri)
                    route.abort()
                }
                else -> route.resume()
            }
        }
        context.addInitScript("window.TRIPVENTORY_SYNTHETIC_EARTH={marker:'TV-1229-SYNTHETIC',jpeg:'${generatedJpeg()}',mode:'$mode'};")
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.visibleExploreCenter("explore-sight-map")
        assertTrue(page.locator("#explore-layer-atlas").count() == 1)
        assertThat(page.locator("#explore-layer-atlas")).hasAttribute("aria-selected", "true")
        repeat(5) {
            page.locator("#explore-map-zoom-in").scrollComposeInMainList(minimumStableMillis = 350L)
            page.locator("#explore-map-zoom-in").clickPaintedControl("main-scroll-list")
            assertThat(page.locator("#flight-window-panel")).hasCount(0)
        }
    }

    private fun terrainFraction(): Double {
        val image = ImageIO.read(ByteArrayInputStream(map.screenshot()))
        var hits = 0L
        val row = IntArray(image.width)
        for (y in 0 until image.height) {
            image.getRGB(0, y, image.width, 1, row, 0, image.width)
            for (rgb in row) {
                val red = (rgb ushr 16) and 255
                val green = (rgb ushr 8) and 255
                val blue = rgb and 255
                if (green > 110 && green - red > 35 && green - blue > 25) hits++
            }
        }
        return hits.toDouble() / (image.width.toLong() * image.height)
    }

    private fun enableHybrid(cancelFirst: Boolean = false) {
        val hybrid = page.locator("#explore-layer-hybrid")
        val confirm = page.locator("#earth-layer-confirm")
        fun disclose() {
            hybrid.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(confirm).isVisible()
            assertThat(confirm).containsText("Hybrid")
            assertThat(confirm).isEnabled()
            assertThat(credit).hasCount(0) // no decoded image credit before explicit consent
            assertThat(page.locator("#earth-synthetic-label")).hasCount(0)
            assertTrue(externalRequests.isEmpty(), "No external request before explicit consent")
        }
        disclose()
        if (cancelFirst) {
            page.locator("#earth-layer-dismiss").clickCompose(
                bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
            assertThat(confirm).hasCount(0)
            assertThat(page.locator("#explore-layer-atlas")).hasAttribute("aria-selected", "true")
            assertThat(credit).hasCount(0)
            assertThat(page.locator("#earth-synthetic-label")).hasCount(0)
            assertTrue(externalRequests.isEmpty(), "Cancel may not start an external request")
            disclose()
        }
        // Deliver exactly one physical click; no activation through the semantics DOM.
        confirm.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(confirm).hasCount(0)
        assertThat(page.locator("#explore-layer-hybrid")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#earth-synthetic-label")).isVisible()
    }

    private fun awaitDrawn(baseline: Double) {
        map.scrollComposeIntoView()
        page.waitForCondition { terrainFraction() > baseline + 0.08 }
        credit.scrollComposeInMainList()
        assertThat(credit).isVisible()
        val bounds = checkNotNull(map.boundingBox())
        val creditBounds = checkNotNull(credit.boundingBox())
        assertTrue(creditBounds.y >= bounds.y + bounds.height - 1.0, "Credit must remain outside the projected map")
        assertTrue(externalRequests.isEmpty(), "Synthetic imagery must never contact an external provider")
    }

    private fun showActualCredit() {
        credit.clickComposeInMainList(minimumStableMillis = 350L)
        assertActualCredit()
    }

    private fun assertActualCredit() {
        val details = page.locator("#earth-credit-details")
        assertThat(details).containsText("Tripventory generated test image")
        assertThat(details).containsText("not satellite data")
        assertThat(details).containsText("no geographic measurements")
        assertThat(details).containsText("Local synthetic fixture (no network)")
    }

    private fun expireWhilePanning(baseline: Double, capture: () -> Unit) {
        map.scrollComposeIntoView()
        val box = map.requireStablePaintedBounds(minimumTargetHeight = 140.0, verticalInset = 0.0)
        // The middle of a real map surface is below the pin filters and above the zoom toolbar.
        assertTrue(box.height >= 140.0, "Layer controls must not consume the interactive map")
        val y = box.y + box.height * 0.5
        val before = map.screenshot()
        page.mouse().move(box.x + box.width * 0.65, y)
        page.mouse().down()
        try {
            page.mouse().move(box.x + box.width * 0.42, y, Mouse.MoveOptions().setSteps(12))
            page.waitForCondition { !map.screenshot().contentEquals(before) && terrainFraction() > baseline + 0.08 }
            // Withdraw permission on the local fixture while the pointer is still down.
            page.evaluate("window.TRIPVENTORY_SYNTHETIC_EARTH.expired=true")
            assertThat(page.locator("#explore-layer-chooser")).hasCount(0)
            assertThat(credit).hasCount(0)
            assertThat(page.locator("#earth-synthetic-label")).hasCount(0)
            page.waitForCondition { terrainFraction() <= baseline + 0.05 }
            assertThat(map).isVisible()
            capture()
        } finally {
            page.mouse().up()
        }
        assertTrue(externalRequests.isEmpty())
    }

    private fun returnAtlas(baseline: Double) {
        page.locator("#explore-layer-atlas").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#explore-layer-atlas")).hasAttribute("aria-selected", "true")
        assertThat(credit).hasCount(0)
        assertThat(page.locator("#earth-synthetic-label")).hasCount(0)
        map.scrollComposeIntoView()
        page.waitForCondition { terrainFraction() <= baseline + 0.05 }
        assertTrue(externalRequests.isEmpty())
    }

    @Test
    @Tag("smoke")
    fun `desktop chooses generated Hybrid then returns to Atlas after a real pan`() = withFailureArtifact {
        openFixture()
        val baseline = terrainFraction()
        enableHybrid(cancelFirst = true)
        awaitDrawn(baseline)
        captureEvidence("earth-hybrid-synthetic-wide")
        showActualCredit()
        // Escape must return keyboard focus to the opener. Reopen without a second pointer action.
        fun reopenFromRestoredFocus() {
            assertThat(page.locator("#earth-credit-details")).hasCount(0)
            // Focus is restored after the dialog's separate composition is
            // removed. Yield actual frames, not a second click or a focus call.
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(resolve))))")
            page.keyboard().press("Enter")
            assertActualCredit()
        }
        page.keyboard().press("Escape")
        reopenFromRestoredFocus()
        captureEvidence("earth-hybrid-credit-wide")
        page.locator("#earth-credit-close").clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        reopenFromRestoredFocus()
        page.keyboard().press("Escape")
        assertThat(page.locator("#earth-credit-details")).hasCount(0)
        map.scrollComposeIntoView()
        val box = checkNotNull(map.boundingBox())
        val y = box.y + box.height * 0.5
        val prePan = map.screenshot()
        page.mouse().move(box.x + box.width * 0.72, y)
        page.mouse().down()
        page.mouse().move(box.x + box.width * 0.30, y, Mouse.MoveOptions().setSteps(12))
        page.mouse().up()
        page.waitForCondition { !map.screenshot().contentEquals(prePan) }
        awaitDrawn(baseline)
        returnAtlas(baseline)
        enableHybrid()
        awaitDrawn(baseline)
        expireWhilePanning(baseline) { captureEvidence("earth-mid-pan-wide") }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Hybrid keeps credit outside map and withdraws on offline and expiry`() = withFailureArtifact {
        // The global catalogue and Explore can each request a snapshot. A finished
        // first response does not imply the later background refresh is settled.
        // Observe exact real request identities through body completion, and require
        // an idle interval before deliberately cutting the browser connection.
        val snapshotUrl = backendRequest("/api/v1/places/snapshot").build().uri().toString()
        fun isSnapshot(request: Request) = request.method() == "GET" && request.url() == snapshotUrl
        val pendingSnapshots = mutableSetOf<Request>()
        val responseStatuses = mutableMapOf<Request, Int>()
        val completedSnapshots = mutableSetOf<Request>()
        var lastSnapshotActivity = System.nanoTime()
        var offlineAcknowledged = false
        var offlineSnapshotReads = 0
        page.onRequest { request ->
            if (isSnapshot(request)) {
                pendingSnapshots += request
                lastSnapshotActivity = System.nanoTime()
                if (offlineAcknowledged) offlineSnapshotReads++
            }
        }
        page.onResponse { response ->
            if (isSnapshot(response.request())) responseStatuses[response.request()] = response.status()
        }
        page.onRequestFinished { request ->
            if (isSnapshot(request)) {
                pendingSnapshots -= request
                completedSnapshots += request
                lastSnapshotActivity = System.nanoTime()
            }
        }
        page.onRequestFailed { request ->
            if (isSnapshot(request)) {
                pendingSnapshots -= request
                lastSnapshotActivity = System.nanoTime()
            }
            // WebE2ESupport still records and fails every genuine transport error.
        }
        openFixture()
        val baseline = terrainFraction()
        enableHybrid(cancelFirst = true)
        awaitDrawn(baseline)
        captureEvidence("earth-hybrid-synthetic-phone")
        showActualCredit()
        captureEvidence("earth-hybrid-credit-phone")
        page.locator("#earth-credit-close").clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#earth-credit-details")).hasCount(0)
        page.waitForCondition {
            completedSnapshots.isNotEmpty() && pendingSnapshots.isEmpty() &&
                System.nanoTime() - lastSnapshotActivity >= 500_000_000L
        }
        assertTrue(completedSnapshots.all { responseStatuses[it]?.let { status -> status in 200..299 || status == 304 } == true },
            "Every completed place snapshot must have a successful response before going offline")
        try {
            context.setOffline(true)
            assertThat(page.locator("#offline-mode")).isVisible()
            offlineAcknowledged = true
            assertThat(credit).hasCount(0)
            map.scrollComposeIntoView()
            page.waitForCondition { terrainFraction() <= baseline + 0.05 }
            assertTrue(offlineSnapshotReads == 0, "Do not start a place snapshot read after offline acknowledgement")
        } finally {
            offlineAcknowledged = false
            context.setOffline(false)
        }
        awaitDrawn(baseline)
        returnAtlas(baseline)
        enableHybrid()
        awaitDrawn(baseline)
        expireWhilePanning(baseline) { captureEvidence("earth-mid-pan-phone") }
    }

    @Test
    @Tag("smoke")
    fun `partial generated coverage is labelled and credit follows drawn pixels`() = withFailureArtifact {
        openFixture("partial")
        val baseline = terrainFraction()
        enableHybrid()
        awaitDrawn(baseline)
        val partial = page.locator("#explore-layer-partial")
        partial.scrollComposeInMainList()
        assertThat(partial).isVisible()
        captureEvidence("earth-hybrid-partial-wide")
        returnAtlas(baseline)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `failed local generated tiles never earn an image credit`() = withFailureArtifact {
        openFixture("failed")
        val baseline = terrainFraction()
        enableHybrid()
        val unavailable = page.locator("#explore-layer-unavailable")
        unavailable.scrollComposeInMainList()
        assertThat(unavailable).isVisible()
        assertThat(credit).hasCount(0)
        assertTrue(terrainFraction() <= baseline + 0.05)
        unavailable.scrollComposeInMainList()
        captureEvidence("earth-hybrid-unavailable-phone")
        returnAtlas(baseline)
    }
}

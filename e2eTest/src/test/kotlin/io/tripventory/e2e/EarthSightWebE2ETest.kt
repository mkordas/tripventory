package io.tripventory.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import javax.imageio.ImageIO

/** The attraction's full-screen map (TV-1232). Imagery is generated locally, never fetched. */
class EarthSightWebE2ETest : WebE2ESupport() {
    private val expand get() = page.locator("#sight-map-expand")
    private val close get() = page.locator("#sight-map-close")

    /** Opens the real detail page of the exact catalogue sight named [name]. */
    private fun openSight(name: String): String {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/sights/top-1000") },
        ) { page.navigate(webBaseUrl) }
        val row = JsonParser.parseString(response.text()).asJsonArray.map { it.asJsonObject }
            .first { it.get("name").asString == name }
        val id = row.get("geoEntityId").asString
        page.navigate("$webBaseUrl/#/explore/$id")
        page.locator("#entity-name").waitFor()
        return id
    }

    private fun openViewer() {
        expand.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(close).isVisible()
        assertThat(page.locator("#sight-map-surface")).isVisible()
    }

    private fun closeViewer() {
        close.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(close).hasCount(0)
    }

    private fun openCaptureAndReturn(name: String, capture: () -> Unit) {
        val id = openSight(name)
        // This button loads late, above the map; measure only once it has pushed the map down.
        page.locator("#entity-setup-live-sharing").waitFor()
        expand.scrollComposeInMainList(minimumStableMillis = 350L)
        val map = page.locator("#entity-geometry-map")
        val before = checkNotNull(map.boundingBox())
        openViewer()
        // Without a reviewed source there is no layer chooser; the Atlas stays.
        assertThat(page.locator("#explore-layer-chooser")).hasCount(0)
        capture()
        closeViewer()
        assertTrue(page.url().endsWith("#/explore/$id"), "Closing keeps the same attraction")
        val after = checkNotNull(map.boundingBox())
        assertEquals(before.y, after.y, 1.0, "Closing returns to the same scroll position")
    }

    @Test
    @Tag("smoke")
    fun `desktop expands a mountain and a city sight and returns in place`() = withFailureArtifact {
        openCaptureAndReturn("Matterhorn") { captureEvidence("sight-map-mountain-wide", stable = true) }
        openCaptureAndReturn("Colosseum") { captureEvidence("sight-map-city-wide", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone expands an island sight and returns in place`() = withFailureArtifact {
        openSight("Mont-Saint-Michel")
        expand.scrollComposeInMainList()
        captureEvidence("sight-map-entry-phone", stable = true)
        openCaptureAndReturn("Mont-Saint-Michel") { captureEvidence("sight-map-island-phone", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone chooses generated imagery only after consent`() = withFailureArtifact {
        val external = mutableSetOf<String>()
        context.onRequest { request ->
            val host = URI(request.url()).host
            // fonts.gstatic.com serves Compose's fallback glyphs on any page; it is not imagery.
            if (host != null && host !in
                setOf("localhost", "127.0.0.1", "[::1]", "api.open-meteo.com", "fonts.gstatic.com")
            ) {
                external += host
            }
        }
        context.addInitScript(
            "window.TRIPVENTORY_SYNTHETIC_EARTH={marker:'TV-1229-SYNTHETIC',jpeg:'${generatedJpeg()}',mode:'full'};",
        )
        openSight("Matterhorn")
        openViewer()
        assertThat(page.locator("#earth-credit")).hasCount(0)
        page.locator("#explore-layer-satellite").clickCompose(
            bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#earth-synthetic-label")).hasCount(0)
        page.locator("#earth-layer-confirm").clickCompose(
            bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#earth-synthetic-label")).isVisible()
        assertThat(page.locator("#earth-credit")).isVisible()
        captureEvidence("sight-map-imagery-phone", stable = true)
        closeViewer()
        assertTrue(external.isEmpty(), "Generated imagery must never contact another host: $external")
    }

    @Test
    @Tag("smoke")
    fun `incomplete imagery on a sight discloses partial coverage`() = withFailureArtifact {
        context.addInitScript(
            "window.TRIPVENTORY_SYNTHETIC_EARTH={marker:'TV-1229-SYNTHETIC',jpeg:'${generatedJpeg()}',mode:'partial'};",
        )
        val id = openSight("Matterhorn")
        openViewer()
        assertThat(page.locator("#sight-map-viewer")).containsText("Matterhorn")
        page.locator("#explore-layer-satellite").clickCompose(
            bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        page.locator("#earth-layer-confirm").clickCompose(
            bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#earth-credit")).isVisible()
        assertThat(page.locator("#explore-layer-partial")).isVisible()
        closeViewer()
        assertTrue(page.url().endsWith("#/explore/$id"))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `location refresh clears previous position on refusal and closing discards it`() = withFailureArtifact {
        // Synthetic browser sensor, but real catalogue, viewer, taps and production location bridge.
        // Never consult the host machine's location or rely on a permission prompt timing.
        context.addInitScript(
            """
            window.sightLocationProbe = { count: 0 };
            Object.defineProperty(navigator.geolocation, 'getCurrentPosition', {
              configurable: true, value: (success, failure) => {
                window.sightLocationProbe.count++;
                window.sightLocationProbe.success = success;
                window.sightLocationProbe.failure = failure;
              }
            });
            """.trimIndent(),
        )
        openSight("Matterhorn")
        openViewer()
        val locate = page.locator("#sight-locate")
        val distance = page.locator("#sight-point-distance")
        val open = page.locator("#sight-point-open")
        fun requests() = (page.evaluate("window.sightLocationProbe.count") as Number).toInt()
        fun requestLocation() = locate.clickCompose(
            bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertEquals(0, requests())
        assertThat(distance).hasCount(0)
        assertThat(open).isVisible()
        requestLocation()
        page.waitForCondition { requests() == 1 }
        page.evaluate("""window.sightLocationProbe.success({
            timestamp: Date.now(), coords: {latitude:45.98,longitude:7.66,accuracy:10,
            altitude:null,speed:null,heading:null}
        })""")
        assertThat(distance).isVisible()
        requestLocation()
        page.waitForCondition { requests() == 2 }
        assertThat(distance).hasCount(0)
        page.evaluate("window.sightLocationProbe.failure({code:1})")
        assertThat(page.locator("#sight-locate-failed")).isVisible()
        assertThat(distance).hasCount(0)
        assertThat(open).isVisible()
        closeViewer()
        openViewer()
        assertEquals(2, requests(), "Reopening must not request or restore a position")
        assertThat(distance).hasCount(0)
        assertThat(page.locator("#sight-locate-failed")).hasCount(0)
        closeViewer()
    }

    @Test
    @Tag("smoke")
    fun `a sight without geometry offers no full-screen map`() = withFailureArtifact {
        context.route("**/api/v1/entities/*") { route ->
            val response = route.fetch()
            val body: JsonObject = JsonParser.parseString(response.text()).asJsonObject
            body.remove("geometry")
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(body.toString()))
        }
        openSight("Matterhorn")
        page.locator("#entity-mark-visited").waitFor()
        assertThat(page.locator("#entity-geometry-map")).hasCount(0)
        assertThat(expand).hasCount(0)
        captureEvidence("sight-map-missing-wide", stable = true)
    }

    /** A flat fictional texture with a grid, so a capture shows imagery under the outline. */
    private fun generatedJpeg(): String {
        val bitmap = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            val line = x % 64 < 3 || y % 64 < 3
            bitmap.setRGB(x, y, (if (line) Color(52, 96, 70) else Color(69, 137, 88)).rgb)
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "jpeg", it) }.toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }
}

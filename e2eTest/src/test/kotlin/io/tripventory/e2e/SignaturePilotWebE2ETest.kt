package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.Route
import io.tripventory.shared.art.PlaceArtAuthoring
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtPackIndex
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Reusable candidate-art preview. Only this browser context receives a temporary pack;
 * the production Wasm distribution and the checked-in approved pack remain untouched.
 */
class SignaturePilotWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `candidate artwork renders on the actual Explore map and detail`() = withFailureArtifact {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "catalogue-art/manifest.json").isFile }
        val pilot = File(root, "catalogue-art/pilot/concept-3")
        val sources = pilot.listFiles().orEmpty().filter { it.extension == "svg" }
        assertTrue(sources.any { it.name == "unesco-996.svg" },
            "The Brugge Signature Pilot smoke requires catalogue-art/pilot/concept-3/unesco-996.svg")
        val approved = File(root, "catalogue-art/places/production").listFiles().orEmpty()
            .filter { it.extension == "svg" }
        // Pilot candidates override the same key only in this temporary preview.
        val drawings = (sources + approved).distinctBy { it.nameWithoutExtension }.map {
            PlaceArtAuthoring.parse(it.nameWithoutExtension, it.readText(Charsets.UTF_8))
        }
        val pack = PlaceArtPack.write(drawings)
        val assets = buildMap {
            put(PlaceArtPackIndex.INDEX_FILE_NAME, pack.indexBytes)
            pack.chunks.forEach { put(it.fileName, it.bytes) }
        }
        page.route("**/files/art/places-*.bin") { route ->
            val name = java.net.URI(route.request().url()).path.substringAfterLast('/')
            val bytes = assets[name]
            if (bytes == null) route.abort()
            else route.fulfill(Route.FulfillOptions().setContentType("application/octet-stream").setBodyBytes(bytes))
        }
        page.setViewportSize(1440, 1000)
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Brugge")
        val marker = page.locator("#explore-map-art-unesco-996, #explore-map-art-unesco-0996").first()
        marker.waitFor()
        page.locator("#explore-sight-map").scrollComposeIntoView()
        captureEvidence("signature-pilot-map-dark")
        // Hold the real request until the loading preview is visible. The server
        // response is not mocked: this reproduces the delayed disclosure race.
        var pendingImpact: Route? = null
        page.route("**/api/v1/achievements/place-impact") { request ->
            if (request.request().method() == "POST" && pendingImpact == null) pendingImpact = request
            else request.resume()
        }
        val detail = page.waitForResponse({ response ->
            response.request().method() == "GET" && Regex("/api/v1/entities/[0-9a-f-]{36}$").containsMatchIn(response.url())
        }) { marker.clickCompose() }
        assertTrue(detail.ok(), "The real entity detail must load before measuring geometry")
        page.waitForCondition { pendingImpact != null }
        val preview = page.locator("[id^='explore-marker-preview-']").filter(Locator.FilterOptions().setHasText("Brugge"))
        preview.waitFor()
        val placeId = checkNotNull(preview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertTrue(detail.url().endsWith("/$placeId"), "Entity detail must match the selected preview")

        val disclosure = preview.locator("[id='explore-preview-impact-$placeId']")
        val chevron = preview.locator("[id='explore-preview-open-$placeId']")
        assertThat(disclosure).isDisabled()
        val request = checkNotNull(pendingImpact)
        assertTrue(request.request().postData().orEmpty().contains(placeId), "Impact request must target the selected real place")
        fun stableChevronBounds(): com.microsoft.playwright.options.BoundingBox {
            var previous: com.microsoft.playwright.options.BoundingBox? = null
            var stableSince = System.nanoTime()
            page.waitForCondition {
                val current = chevron.boundingBox() ?: return@waitForCondition false
                val last = previous
                previous = current
                if (last == null || kotlin.math.abs(last.y - current.y) >= 1.0 ||
                    kotlin.math.abs(last.x - current.x) >= 1.0 ||
                    kotlin.math.abs(last.width - current.width) >= 1.0 ||
                    kotlin.math.abs(last.height - current.height) >= 1.0) {
                    stableSince = System.nanoTime()
                }
                System.nanoTime() - stableSince >= 350_000_000L
            }
            return checkNotNull(previous)
        }
        val before = stableChevronBounds()
        val impact = page.waitForResponse({ response ->
            response.url().endsWith("/api/v1/achievements/place-impact") && response.request().method() == "POST"
        }) { request.resume() }
        assertTrue(impact.ok(), "The real place impact must load before navigating")
        assertThat(disclosure).isEnabled()
        val after = stableChevronBounds()
        assertTrue(kotlin.math.abs(before.y - after.y) < 2.0 && kotlin.math.abs(before.x - after.x) < 2.0,
            "The detail action must not move when the real impact response arrives")
        chevron.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("[id^='explore-preview-impact-dialog-']")).hasCount(0)
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-name").filter(Locator.FilterOptions().setHasText("Brugge")).waitFor()
        page.locator("#entity-place-art-ready-ghost").waitFor()
        page.locator("#entity-mark-visited").clickCompose()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        val inked = page.locator("#entity-place-art-ready-inked")
        inked.waitFor()
        inked.scrollComposeIntoView()
        captureEvidence("signature-pilot-inked-detail-dark")
        assertTrue(inked.count() > 0, "Candidate pack must render the visited attraction")
    }
}

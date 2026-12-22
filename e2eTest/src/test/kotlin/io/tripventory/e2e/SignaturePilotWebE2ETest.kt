package io.tripventory.e2e

import com.microsoft.playwright.Locator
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
        val drawings = (approved + sources).map {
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
        marker.clickCompose()
        page.locator("[id^='explore-preview-open-']").clickCompose()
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

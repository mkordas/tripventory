package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Mouse
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.LoadState
import org.junit.jupiter.api.Assertions.assertEquals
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

/** Saved map areas in a real browser, with generated tiles only. No tile provider is configured or contacted. */
class OfflineRegionsWebE2ETest : WebE2ESupport() {
    private val map get() = page.locator("#explore-sight-map")
    private val openList get() = page.locator("#offline-regions-open")
    private val status get() = page.locator("#offline-region-status")
    private val externalHosts = mutableSetOf<String>()

    /** An invented chart pattern: warm paper with a grid, far from every Atlas colour. */
    private fun generatedPng(): String {
        val bitmap = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 256) for (x in 0 until 256) {
            val grid = x % 64 == 0 || y % 64 == 0
            bitmap.setRGB(x, y, (if (grid) Color(176, 132, 60) else Color(226, 190, 118)).rgb)
        }
        val bytes = ByteArrayOutputStream().also { ImageIO.write(bitmap, "png", it) }.toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }

    private fun openMap(remaining: Int, then: String = "fail") {
        val own = setOf(URI(webBaseUrl).host, URI(backendBaseUrl).host)
        context.onRequest { request ->
            val uri = URI(request.url())
            if (uri.scheme in setOf("http", "https") && uri.host !in own && uri.host != "api.open-meteo.com") externalHosts += uri.host
        }
        context.addInitScript("window.TRIPVENTORY_SYNTHETIC_REGIONS={marker:'TV-834-SYNTHETIC',png:'${generatedPng()}'," +
            "remaining:$remaining,then:'$then'};")
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        map.scrollComposeIntoView()
        repeat(5) { page.locator("#explore-map-zoom-in").clickCompose() }
    }

    private fun supply(remaining: Int, then: String = "fail") {
        page.evaluate("Object.assign(window.TRIPVENTORY_SYNTHETIC_REGIONS,{remaining:$remaining,then:'$then'})")
    }

    private fun Locator.press() = clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)

    private fun openList() {
        openList.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#offline-regions")).isVisible()
    }

    private fun closeList() {
        page.locator("#offline-regions-close").press()
        assertThat(page.locator("#offline-regions")).hasCount(0)
    }

    /** Share of the map painted with the generated tiles. */
    private fun savedMapFraction(): Double {
        val image = ImageIO.read(ByteArrayInputStream(map.screenshot()))
        var hits = 0L
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val color = Color(image.getRGB(x, y))
            if (color.red - color.blue > 60 && color.red > 150 && color.green > 110) hits++
        }
        return hits.toDouble() / (image.width.toLong() * image.height)
    }

    private fun awaitSavedMap() {
        map.scrollComposeIntoView()
        page.waitForCondition { savedMapFraction() > 0.3 }
        val credit = page.locator("#explore-map-attribution")
        credit.scrollComposeInMainList()
        assertThat(credit).containsText("Tripventory test tiles")
    }

    private fun saveView() {
        openList()
        page.locator("#offline-region-save-view").press()
        assertThat(status).containsText("available until", READY)
    }

    /** Runs [action] on the browser store of saved tiles: `(store, keys)` with every key present. */
    private fun onTileStore(action: String): Any? = page.evaluate(
        """() => new Promise((resolve, reject) => {
            const open = indexedDB.open('tripventory-map-regions', 1);
            open.onerror = () => reject(open.error);
            open.onsuccess = () => {
                const tx = open.result.transaction('kv', 'readwrite');
                const store = tx.objectStore('kv');
                const all = store.getAllKeys();
                let result = null;
                all.onsuccess = () => {
                    const keys = all.result.filter(k => /^tripventory\.regions\.\d+\.\d+$/.test(k));
                    result = ((store, keys) => { $action })(store, keys);
                };
                tx.oncomplete = () => { open.result.close(); resolve(result); };
                tx.onerror = () => reject(tx.error);
            };
        })""",
    )

    private fun reloadMap() {
        page.reload()
        page.locator("[id^='explore-result-']").first().waitFor()
        map.scrollComposeIntoView()
        repeat(5) { page.locator("#explore-map-zoom-in").clickCompose() }
    }

    @Test
    @Tag("smoke")
    fun `a saved area draws with its credit while disconnected and leaves nothing when removed`() = withFailureArtifact {
        openMap(remaining = 6, then = "hold")
        val atlas = savedMapFraction()
        assertTrue(atlas < 0.05, "The Atlas must not look like the generated tiles: $atlas")
        assertThat(page.locator("#explore-map-attribution")).hasCount(0)
        openList()
        page.locator("#offline-region-save-view").press()
        assertThat(status).containsText("Downloading")
        assertThat(page.locator("#offline-region-cancel")).isVisible()
        captureEvidence("offline-regions-saving-wide")
        supply(remaining = 1_000)
        assertThat(status).containsText("available until", READY)
        closeList()
        awaitSavedMap()

        // Start again so the tiles come from the device, not from memory, with a source that no longer answers.
        reloadMap()
        supply(remaining = 0)
        awaitSavedMap()
        page.waitForLoadState(LoadState.NETWORKIDLE)
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        context.setOffline(true)
        try {
            assertThat(page.locator("#offline-mode")).isVisible()
            map.scrollComposeIntoView()
            val before = map.screenshot()
            val box = checkNotNull(map.boundingBox())
            page.mouse().move(box.x + box.width * 0.35, box.y + box.height * 0.4)
            page.mouse().down()
            page.mouse().move(box.x + box.width * 0.6, box.y + box.height * 0.6, Mouse.MoveOptions().setSteps(12))
            page.mouse().up()
            page.waitForCondition { !map.screenshot().contentEquals(before) }
            awaitSavedMap()
            map.scrollComposeIntoView()
            captureEvidence("offline-regions-map-offline-wide")
        } finally {
            context.setOffline(false)
        }

        openList()
        page.locator("#offline-region-remove").press()
        assertThat(status).hasCount(0)
        closeList()
        map.scrollComposeIntoView()
        page.waitForCondition { savedMapFraction() < 0.05 }
        assertThat(page.locator("#explore-map-attribution")).hasCount(0)
        page.waitForCondition { (onTileStore("return keys.length;") as Number).toInt() == 0 }
        assertEquals(emptySet<String>(), externalHosts)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `an interrupted download resumes after a reload and a damaged tile is repaired`() = withFailureArtifact {
        openMap(remaining = 6)
        openList()
        page.locator("#offline-region-save-view").press()
        assertThat(page.locator("#offline-region-failure")).containsText("Connection lost", READY)
        assertThat(status).containsText("Paused")
        captureEvidence("offline-regions-interrupted-phone")
        closeList()
        map.scrollComposeIntoView()
        assertTrue(savedMapFraction() < 0.05, "An unfinished area must not be drawn")

        // The init script grants six more tiles, then the test lets the rest through.
        reloadMap()
        supply(remaining = 1_000)
        openList()
        assertThat(status).containsText("Paused")
        page.locator("#offline-region-resume").press()
        assertThat(status).containsText("available until", READY)
        captureEvidence("offline-regions-saved-phone")
        closeList()
        awaitSavedMap()

        val damaged = onTileStore("keys.forEach(k => store.put('damaged', k)); return keys.length;") as Number
        assertTrue(damaged.toInt() > 6)
        reloadMap()
        openList()
        assertThat(page.locator("#offline-region-failure")).containsText("damaged", READY)
        supply(remaining = 1_000)
        page.locator("#offline-region-resume").press()
        assertThat(status).containsText("available until", READY)
        assertThat(page.locator("#offline-region-failure")).hasCount(0)
        closeList()
        awaitSavedMap()
        assertEquals(emptySet<String>(), externalHosts)
    }

    @Test
    @Tag("smoke")
    fun `cancelling removes the area and without a permitted source there is nothing to save`() = withFailureArtifact {
        openMap(remaining = 6, then = "hold")
        openList()
        page.locator("#offline-region-save-view").press()
        page.locator("#offline-region-cancel").press()
        assertThat(status).hasCount(0)
        assertThat(page.locator("#offline-region-save-view")).isEnabled()
        page.waitForCondition { (onTileStore("return keys.length;") as Number).toInt() == 0 }
        closeList()

        context.addInitScript("delete window.TRIPVENTORY_SYNTHETIC_REGIONS;")
        reloadMap()
        assertThat(openList).hasCount(0)
        assertEquals(emptySet<String>(), externalHosts)
    }

    private companion object {
        val READY = com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30_000.0)
    }
}

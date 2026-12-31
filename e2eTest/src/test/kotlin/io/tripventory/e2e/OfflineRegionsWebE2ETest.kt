package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Mouse
import com.microsoft.playwright.assertions.LocatorAssertions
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
import java.time.LocalDate
import java.util.Base64
import javax.imageio.ImageIO

/** Saved country maps in a real browser, with generated tiles only. No tile provider is configured or contacted. */
class OfflineRegionsWebE2ETest : WebE2ESupport() {
    private val map get() = page.locator("#explore-sight-map")
    private val openList get() = page.locator("#offline-regions-open")
    private val status get() = page.locator("#offline-region-status-$HERE")
    private val failure get() = page.locator("#offline-region-failure-$HERE")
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

    /** An action of the country under the map: save, cancel, resume or remove. */
    private fun act(action: String) = page.locator("#offline-region-$action-$HERE").press()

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
    fun `a saved country draws with its credit while disconnected and leaves nothing when removed`() = withFailureArtifact {
        openMap(remaining = 6, then = "hold")
        val atlas = savedMapFraction()
        assertTrue(atlas < 0.05, "The Atlas must not look like the generated tiles: $atlas")
        assertThat(page.locator("#explore-map-attribution")).hasCount(0)
        openList()
        act("save")
        assertThat(status).containsText("Downloading")
        assertThat(page.locator("#offline-region-cancel-$HERE")).isVisible()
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
        act("remove")
        assertThat(page.locator("#offline-region-save-$HERE")).isVisible()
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
        act("save")
        assertThat(failure).containsText("Connection lost", READY)
        assertThat(status).containsText("Paused")
        captureEvidence("offline-regions-interrupted-phone")
        closeList()
        map.scrollComposeIntoView()
        assertTrue(savedMapFraction() < 0.05, "An unfinished country must not be drawn")

        // The init script grants six more requests, then the test lets the rest through.
        reloadMap()
        supply(remaining = 1_000)
        openList()
        assertThat(status).containsText("Paused")
        act("resume")
        assertThat(status).containsText("available until", READY)
        captureEvidence("offline-regions-saved-phone")
        closeList()
        awaitSavedMap()

        val damaged = onTileStore("keys.forEach(k => store.put('damaged', k)); return keys.length;") as Number
        assertTrue(damaged.toInt() > 6)
        reloadMap()
        openList()
        assertThat(failure).containsText("damaged", READY)
        supply(remaining = 1_000)
        act("resume")
        assertThat(status).containsText("available until", READY)
        assertThat(failure).hasCount(0)
        closeList()
        awaitSavedMap()
        assertEquals(emptySet<String>(), externalHosts)
    }

    @Test
    @Tag("smoke")
    fun `cancelling removes the country and without a permitted source there is nothing to save`() = withFailureArtifact {
        openMap(remaining = 6, then = "hold")
        openList()
        act("save")
        act("cancel")
        assertThat(page.locator("#offline-region-save-$HERE")).isVisible()
        page.waitForCondition { (onTileStore("return keys.length;") as Number).toInt() == 0 }
        closeList()

        context.addInitScript("delete window.TRIPVENTORY_SYNTHETIC_REGIONS;")
        reloadMap()
        assertThat(openList).hasCount(0)
        assertEquals(emptySet<String>(), externalHosts)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `an upcoming flight downloads its country once switched on`() = withFailureArtifact {
        val day = LocalDate.now().plusDays(20)
        seedManualFlight("LH1363", "KRK", "FRA", "${day}T08:00", "${day}T09:40", status = "PLANNED")
        seedManualFlight("SQ325", "FRA", "SIN", "${day}T21:00", "${day.plusDays(1)}T16:00", status = "PLANNED")
        openMap(remaining = 1_000)
        openList()
        val trip = page.locator("#offline-trip-status-SGP")
        assertThat(trip).isVisible(LocatorAssertions.IsVisibleOptions().setTimeout(30_000.0))
        // A browser waits to be asked; phones do this by default.
        assertThat(page.locator("#offline-trip-save-DEU")).isVisible()
        page.locator("#offline-trips-automatic").press()
        assertThat(trip).containsText("available until", READY)
        assertThat(page.locator("#offline-trip-status-DEU")).containsText("available until")
        captureEvidence("offline-regions-trips-phone")

        page.fillCompose("Find a country", "norw", testTagOverride = "offline-regions-search")
        assertThat(page.locator("#offline-region-NOR")).isVisible()
        assertThat(page.locator("#offline-region-$HERE")).hasCount(0)
        page.locator("#offline-region-save-NOR").press()
        assertThat(page.locator("#offline-region-status-NOR")).containsText("available until", READY)
        assertEquals(emptySet<String>(), externalHosts)
    }

    private companion object {
        /** The country in the middle of the map when it opens, zoomed in five times. */
        const val HERE = "GHA"
        val READY = LocatorAssertions.ContainsTextOptions().setTimeout(30_000.0)
    }
}

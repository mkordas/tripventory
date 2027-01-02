package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Mouse
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.LocatorAssertions
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.LoadState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.Color
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.time.LocalDate
import javax.imageio.ImageIO

/** Saved country maps in a real browser, with generated tiles only. No tile provider is configured or contacted. */
class OfflineRegionsWebE2ETest : WebE2ESupport() {
    private val map get() = page.locator("#explore-sight-map")
    private val openList get() = page.locator("#offline-regions-open")
    private val status get() = page.locator("#offline-region-status-$HERE")
    private val failure get() = page.locator("#offline-region-failure-$HERE")
    private val externalHosts = mutableSetOf<String>()

    private fun openMap(remaining: Int, then: String = "fail") {
        val own = setOf(URI(webBaseUrl).host, URI(backendBaseUrl).host)
        context.onRequest { request ->
            val uri = URI(request.url())
            if (uri.scheme in setOf("http", "https") && uri.host !in own && uri.host != "api.open-meteo.com") externalHosts += uri.host
        }
        context.addInitScript("window.TRIPVENTORY_SYNTHETIC_REGIONS={marker:'TV-834-SYNTHETIC',image:($GENERATED_WEBP)()," +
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

    private val mapSearchEditor get() = page.locator("input#explore-omni-search")
    private var restoreMapSearchEditor = false

    private fun openList() {
        // Desktop's native HTML editor overlaps the modal header in screen space.
        // Exercise the real mounted editor before opening; it must leave the DOM,
        // not merely be inert in Compose's semantics while still intercepting clicks.
        restoreMapSearchEditor = requireNotNull(page.viewportSize()).width >= 840
        if (restoreMapSearchEditor) assertThat(mapSearchEditor).hasCount(1)
        openList.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#offline-regions")).isVisible()
        assertThat(mapSearchEditor).hasCount(0)
    }

    private fun closeList() {
        assertThat(mapSearchEditor).hasCount(0)
        page.locator("#offline-regions-close").press()
        assertThat(page.locator("#offline-regions")).hasCount(0)
        if (restoreMapSearchEditor) assertThat(mapSearchEditor).hasCount(1)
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

        // Reconnection removes the 32px offline banner asynchronously. In the
        // failed trace the semantic button stayed at its old position while the
        // actual painted action moved up; no deletion dialog was ever opened.
        val offlineBanner = page.locator("#offline-mode")
        assertThat(offlineBanner).hasCount(0)
        assertThat(openList).containsText("Offline maps")
        val target = openList.seatPaintedControl { image ->
            val w = image.width; val h = image.height
            if (w < 100 || h < 40) false else {
                fun primary(x: Int, y: Int): Boolean {
                    val rgb = image.getRGB(x, y)
                    return kotlin.math.abs((rgb shr 16 and 255) - 135) <= 8 &&
                        kotlin.math.abs((rgb shr 8 and 255) - 156) <= 8 &&
                        kotlin.math.abs((rgb and 255) - 243) <= 8
                }
                // The actual download icon is left of the primary label; a
                // blank old rectangle or an incidental icon cannot admit input.
                val icon = (h / 4 until h * 3 / 4).map { y ->
                    (0 until w / 4).count { x -> primary(x, y) }
                }
                val label = (h / 4 until h * 3 / 4).map { y ->
                    (w / 4 until w * 9 / 10).count { x -> primary(x, y) }
                }
                icon.count { it >= 2 } >= 3 && icon.sum() >= 8 &&
                    label.count { it >= 2 } >= 7 && label.sum() >= maxOf(24, w * h / 125)
            }
        }
        check(offlineBanner.count() == 0) { "Offline banner moved after seating the maps action" }
        page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0,
            Mouse.ClickOptions().setDelay(100.0))
        assertThat(page.locator("#offline-regions")).isVisible()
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
    @Tag("mobile")
    fun `a busy map relay preserves downloaded tiles and offers explicit resume`() = withFailureArtifact {
        // Loopback-only generated tiles: this exercises the real browser manager, store and row,
        // not an HTTP relay. The verified reader's 503/Retry-After contract has separate JVM tests.
        openMap(remaining = 6, then = "relay-paused")
        openList()
        act("save")
        assertThat(failure).containsText("Map downloads are temporarily busy. Saved tiles are kept. Resume in a little while.", READY)
        assertThat(status).containsText("Paused")
        assertThat(page.locator("#offline-region-resume-$HERE")).isVisible()
        val partial = (onTileStore("return keys;") as List<*>).toSet()
        assertTrue(partial.isNotEmpty(), "A relay pause must retain the already saved tiles")
        failure.scrollComposeIntoView()
        captureEvidence("offline-regions-relay-paused-phone")

        closeList()
        map.scrollComposeIntoView()
        assertTrue(savedMapFraction() < 0.05, "A partly saved country must not be drawn")
        // Restore service without automatically resuming the existing download.
        supply(remaining = 1_000)
        openList()
        assertThat(status).containsText("Paused")
        assertEquals(partial, (onTileStore("return keys;") as List<*>).toSet())
        act("resume")
        assertThat(status).containsText("available until", READY)
        assertThat(failure).hasCount(0)
        val complete = (onTileStore("return keys;") as List<*>).toSet()
        assertTrue(complete.containsAll(partial) && complete.size > partial.size, "Resume must preserve and complete the region")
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
        // A browser with unknown metering never interprets that as permission to download.
        context.addInitScript("""
            window.__tvTestNetwork = {type:'unknown', saveData:false};
            Object.defineProperty(navigator,'connection',{configurable:true,get:()=>window.__tvTestNetwork});
        """.trimIndent())
        openMap(remaining = 1_000)
        openList()
        val trip = page.locator("#offline-trip-status-SGP")
        assertThat(trip).isVisible(LocatorAssertions.IsVisibleOptions().setTimeout(30_000.0))
        // A browser waits to be asked; phones do this by default.
        assertThat(page.locator("#offline-trip-save-DEU")).isVisible()
        page.locator("#offline-trips-automatic").press()
        assertThat(trip).containsText("Waiting for unmetered Wi-Fi or wired connection", READY)
        // Explicitly modeled unmetered network; no real cellular/wifi claim from this fixture.
        page.locator("#offline-trips-automatic").press()
        page.evaluate("() => { window.__tvTestNetwork = {type:'wifi',saveData:false}; }")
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

    @Test
    @Tag("smoke")
    fun `retired map session shows reload instructions instead of stale actions`() {
        openMap(remaining = 0)
        openList()
        assertTrue(page.evaluate("() => localStorage.getItem('__tv_map_epoch_v1:tripventory-map-regions') !== null") as Boolean)
        // The separate CAS test verifies actual durable rotation. Here a second real browser tab
        // sends the retirement signal to the app's observer, without replacing any user's data.
        val url = "$webBaseUrl/__map-reload-warning-synthetic"
        context.route(url) { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("text/html").setBody("<html>Synthetic session retirement</html>"))
        }
        val second = context.newPage()
        try {
            second.navigate(url)
            second.evaluate("() => localStorage.setItem('__tv_map_epoch_v1:tripventory-map-regions', 'synthetic-retirement-signal')")
            val warning = page.locator("#offline-regions-reload-required")
            assertThat(warning).containsText("Sign in again", READY)
            assertThat(warning).containsText("refresh this page")
            assertThat(page.locator("#offline-regions")).hasCount(0)
            assertThat(openList).hasCount(0)
        } finally {
            second.close()
        }
    }

    @Test
    @Tag("smoke")
    fun `two browser tabs cannot write or erase a retired offline map epoch`() {
        // Execute the actual storage JS, not a reconstruction, in two distinct real
        // browser pages sharing this origin. No app, personal records or provider requests.
        val source = File("../shared/src/wasmJsMain/kotlin/io/tripventory/shared/offline/store/PlatformBlobStorage.wasmJs.kt").readText()
        val signatures = mapOf(
            "idbOpen" to "name,onDone",
            "idbOpenMapEpoch" to "name,onDone",
            "idbMapEpochCurrent" to "name,epoch",
            "idbObserveMapEpoch" to "name,epoch,token,onRetired",
            "idbStopMapEpochObserver" to "token",
            "idbLoadAll" to "name,epoch,onEntry,onDone",
            "idbWrite" to "name,key,value,epoch,onDone",
            "idbRead" to "name,key,epoch,onDone",
            "idbClear" to "name,epoch,onDone",
        )
        val functions = signatures.entries.joinToString("\n") { (name, args) ->
            val start = source.substringAfter("private fun $name(")
            val quote = "\"\"\""
            val body = start.substringAfter("js($quote").substringBefore("$quote)")
            check(body.startsWith("(() => {")) { "Missing real storage helper $name" }
            "window.$name = ($args) => $body;"
        }
        val url = "$webBaseUrl/__map-epoch-synthetic"
        context.route(url) { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("text/html").setBody("<html>Synthetic map epoch</html>"))
        }
        val second = context.newPage()
        try {
            for (tab in listOf(page, second)) {
                tab.navigate(url)
                tab.evaluate("() => { $functions }")
                assertEquals(true, tab.evaluate("() => new Promise(resolve => idbOpen('tv-map-epoch-synthetic',resolve))"))
                tab.evaluate("""() => new Promise(resolve => idbOpenMapEpoch('tv-map-epoch-synthetic',epoch => {
                    window.epoch = epoch; resolve(epoch);
                }))""")
            }
            assertEquals(page.evaluate("() => window.epoch"), second.evaluate("() => window.epoch"))
            assertTrue(page.evaluate("() => window.epoch !== null") as Boolean)
            page.evaluate("""() => { window.retired=false;
                idbObserveMapEpoch('tv-map-epoch-synthetic',window.epoch,'old-page',()=>window.retired=true);
            }""")
            assertEquals(null, page.evaluate("""() => new Promise(resolve =>
                idbWrite('tv-map-epoch-synthetic','old-index','private fixture',window.epoch,resolve))"""))
            assertTrue(second.evaluate("""() => new Promise(resolve =>
                idbClear('tv-map-epoch-synthetic',window.epoch,next => {
                    const rotated=next!==null && next!==window.epoch; window.epoch=next; resolve(rotated);
                }))""") as Boolean)
            page.waitForFunction("() => window.retired === true")
            assertEquals(false, page.evaluate("() => idbMapEpochCurrent('tv-map-epoch-synthetic',window.epoch)"))
            assertEquals(null, second.evaluate("""() => new Promise(resolve =>
                idbWrite('tv-map-epoch-synthetic','new-index','fresh fixture',window.epoch,resolve))"""))
            // An old callback may run after the other tab's erase completed; a
            // stale write AND stale erase must both refuse without touching new data.
            assertEquals("map store epoch retired", page.evaluate("""() => new Promise(resolve =>
                idbWrite('tv-map-epoch-synthetic','old-index','late result',window.epoch,resolve))"""))
            assertEquals(null, page.evaluate("""() => new Promise(resolve =>
                idbClear('tv-map-epoch-synthetic',window.epoch,resolve))"""))
            assertEquals(false, page.evaluate("""() => new Promise(resolve =>
                idbRead('tv-map-epoch-synthetic','new-index',window.epoch,(ok,_)=>resolve(ok)))"""))
            assertEquals(mapOf("new-index" to "fresh fixture"), second.evaluate("""() => new Promise(resolve => {
                const rows={};idbLoadAll('tv-map-epoch-synthetic',window.epoch,(key,value)=>rows[key]=value,ok=>resolve(ok?rows:null));
            })"""))
        } finally {
            page.evaluate("() => { if (typeof idbStopMapEpochObserver === 'function') idbStopMapEpochObserver('old-page'); }")
            second.close()
        }
    }

    private companion object {
        /** The country in the middle of the map when it opens, zoomed in five times. */
        const val HERE = "GHA"

        /** An invented chart pattern as lossy WebP, like our own tiles: warm paper with a grid, far from every Atlas colour. */
        const val GENERATED_WEBP = "() => { const c=document.createElement('canvas'); c.width=c.height=256; " +
            "const g=c.getContext('2d',{alpha:false}); g.fillStyle='rgb(226,190,118)'; g.fillRect(0,0,256,256); " +
            "g.fillStyle='rgb(176,132,60)'; for (let i=0;i<256;i+=64) { g.fillRect(i,0,1,256); g.fillRect(0,i,256,1); } " +
            "const u=c.toDataURL('image/webp',0.5); if (!u.startsWith('data:image/webp;base64,')) return ''; const f=atob(u.slice(23)); " +
            // Chromium adds a colour profile. Our tiles are the plain frame alone, and the app refuses anything else.
            "const size=at => [3,2,1,0].reduce((n,i) => n*256+f.charCodeAt(at+i),0); let at=12; " +
            "while (at<f.length && f.slice(at,at+4)!=='VP8 ') at+=8+size(at+4)+size(at+4)%2; " +
            "const frame=f.slice(at,at+8+size(at+4)+size(at+4)%2), n=frame.length+4; " +
            "return btoa('RIFF'+String.fromCharCode(n&255,n>>8&255,n>>16&255,0)+'WEBP'+frame); }"
        val READY = LocatorAssertions.ContainsTextOptions().setTimeout(30_000.0)
    }
}

package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Locator
import com.microsoft.playwright.options.BoundingBox
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.Locale

/** The Travel Fingerprint in the real app: counted countries of the account, one of them alone and the way back. */
class TravelFingerprintWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `the fingerprint shows the counted countries and opens one of them`() = withFailureArtifact {
        seedFingerprintCountries()
        addInventedCountries()
        page.navigate("$webBaseUrl/#/overview")
        val summary = page.locator("#travel-fingerprint-summary")
        summary.scrollComposeInMainList(verticalInset = 24.0)
        assertThat(summary).hasText("${4 + INVENTED.size} countries · 6 continents")
        captureEvidence("travel-fingerprint-overview-wide")

        page.locator("#travel-fingerprint-open").clickComposeInMainList()
        page.locator("#travel-fingerprint-canvas").waitFor()
        assertTrue(page.url().endsWith("#/overview/fingerprint"), page.url())
        captureEvidence("travel-fingerprint-full-wide", stable = true)
        // The sculpture is the same real rigid outlines from a tilted camera,
        // reached by one physical drag, not a second fabricated image.
        val artwork = page.locator("#travel-fingerprint-canvas")
        val flat = stableArtwork(artwork)
        val bounds = checkNotNull(artwork.boundingBox())
        val x = bounds.x + bounds.width * 0.5
        page.mouse().move(x, bounds.y + bounds.height * 0.78)
        page.mouse().down()
        try {
            page.mouse().move(x, bounds.y + bounds.height * 0.22, com.microsoft.playwright.Mouse.MoveOptions().setSteps(20))
        } finally { page.mouse().up() }
        val sculpture = stableArtwork(artwork)
        assertTrue(differentPixels(flat, sculpture) > 0.02, "The real canvas must show a different side projection")
        captureEvidence("travel-fingerprint-sculpture-wide", stable = true)
        page.locator("#travel-fingerprint-reset").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val returned = stableArtwork(artwork)
        assertTrue(differentPixels(flat, returned) < 0.015, "Reset must restore the original top view, not only the timeline")
        val picker = page.locator("#travel-fingerprint-year-picker")
        picker.clickCompose(requireWholeBounds = true)
        page.locator("#travel-fingerprint-year-2023").clickCompose(requireWholeBounds = true)
        assertThat(picker).hasText("2023")
        assertThat(page.locator("#travel-fingerprint-year-2023")).hasCount(0)
        page.locator("#travel-fingerprint-reset").clickCompose()
        assertThat(picker).hasText("2024")
        page.locator("#travel-fingerprint-row-3").clickCompose()
        assertThat(page.locator("#travel-fingerprint-number")).hasText("Country #3")
        page.setViewportSize(390, 844)
        page.waitForCondition { (page.locator("#travel-fingerprint-canvas").boundingBox()?.width ?: 999.0) <= 390.0 }
        captureEvidence("travel-fingerprint-focus-phone", stable = true)
        // A refresh returns to the same place.
        page.reload()
        page.locator("#travel-fingerprint-canvas").waitFor()
        page.locator("#travel-fingerprint-back").clickCompose()
        page.locator("#travel-fingerprint-summary").waitFor()
        assertEquals("#/overview", page.evaluate("() => location.hash"))

        // A visible fingerprint adds one lazy item before the legacy Overview widgets.
        // Observe the actual destination before any helper can scroll to it.
        page.navigate("$webBaseUrl/#/explore/ledger")
        val ledger = page.locator("#explore-ledger-screen")
        val list = page.locator("#main-scroll-list")
        page.waitForCondition {
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val panel = ledger.boundingBox() ?: return@waitForCondition false
            panel.height > 0 && panel.y >= viewport.y - 1 &&
                panel.y < viewport.y + viewport.height / 2
        }
    }

    @Test
    @Tag("smoke")
    fun `a flight to a new country offers its reveal where it was added`() = withFailureArtifact {
        seedManualFlight("TV200", "KRK", "CDG", "2017-05-06T08:00", "2017-05-06T20:00")
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#travel-fingerprint-summary").scrollComposeInMainList(verticalInset = 24.0)
        assertThat(page.locator("#travel-fingerprint-summary")).hasText("1 country · 1 continent")
        assertThat(page.locator("#travel-fingerprint-bar")).hasCount(0)

        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            page.locator("#$tag-result-$code").clickComposeInMainList(browserBottomInset = 96.0)
            page.locator("#$tag-selected").waitFor()
        }
        for (step in listOf("departure-date-year-2025", "departure-date-month-5", "departure-date-day-12", "arrival-same-day")) {
            page.locator("#manual-$step").clickComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        }
        page.locator("#manual-flight-save").clickComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)

        assertThat(page.locator("#travel-fingerprint-bar-text")).hasText("New country: Germany",
            com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(20_000.0))
        assertTrue(page.url().endsWith("#/flights"), page.url())
        captureEvidence("travel-fingerprint-bar-phone")
        page.locator("#travel-fingerprint-bar-open").clickCompose()
        // The browser of these tests asks for less motion, so the news are a picture before and after.
        val comparison = page.locator("#travel-fingerprint-before-after")
        comparison.waitFor()
        assertThat(comparison).containsText("1 country")
        assertThat(comparison).containsText("2 countries")
        assertTrue(page.url().endsWith("#/overview/fingerprint"), page.url())
        assertThat(page.locator("#travel-fingerprint-bar")).hasCount(0)
        comparison.scrollComposeIntoView(minimumStableMillis = 350L)
        // The before/after pictures render asynchronously; do not capture labels
        // above empty image slots. The actual row must contain ink on both halves.
        stableArtwork(comparison, requireBothHalves = true)
        captureEvidence("travel-fingerprint-before-after-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneFingerprintOverviewAndShare() = withFailureArtifact {
        seedFingerprintCountries()
        addInventedCountries()
        page.navigate("$webBaseUrl/#/overview")
        val band = page.locator("#travel-fingerprint-artwork")
        band.scrollComposeInMainList(verticalInset = 20.0, minimumStableMillis = 350L)
        stableArtwork(band)
        captureEvidence("travel-fingerprint-overview-phone", stable = true)
        val summary = page.locator("#travel-fingerprint-summary")
        assertThat(summary).hasText("40 countries · 6 continents")
        page.locator("#travel-fingerprint-open").clickComposeInMainList(minimumStableMillis = 350L)
        val artwork = page.locator("#travel-fingerprint-canvas")
        artwork.waitFor()
        stableArtwork(artwork)
        assertTrue(page.url().endsWith("#/overview/fingerprint"))
        captureEvidence("travel-fingerprint-full-phone", stable = true)
        page.locator("#travel-fingerprint-share").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val preview = page.locator("#travel-fingerprint-share-preview")
        preview.scrollComposeIntoView(minimumStableMillis = 350L)
        stableArtwork(preview)
        captureEvidence("travel-fingerprint-share-phone", stable = true)
        // A 40-country history must use the full 15-second loop.
        val loopControl = page.locator("#travel-fingerprint-design-loop")
        loopControl.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(loopControl).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#travel-fingerprint-loop-help")).hasText(
            "15 seconds, vertical, without sound. The Tripventory exporter on your computer turns this file into an MP4. The file lists your countries in order, without dates."
        )
        assertThat(page.locator("#travel-fingerprint-save-loop")).isVisible()
        assertThat(page.locator("#travel-fingerprint-send")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun wideFingerprintMaterialsAndRealLocalFiles() = withFailureArtifact {
        seedFingerprintCountries()
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#travel-fingerprint-summary").scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#travel-fingerprint-summary")).hasText("4 countries · 3 continents")
        page.locator("#travel-fingerprint-open").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#travel-fingerprint-canvas").waitFor()
        page.locator("#travel-fingerprint-share").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val preview = page.locator("#travel-fingerprint-share-preview")
        fun material(id: String): BufferedImage {
            val control = page.locator("#travel-fingerprint-material-$id")
            control.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
            assertThat(control).hasAttribute("aria-selected", "true")
            preview.scrollComposeIntoView(minimumStableMillis = 350L)
            return stableArtwork(preview)
        }
        // The default is real champagne gold. Each actual selected material must
        // repaint the preview; capturing a static control label is insufficient.
        assertThat(page.locator("#travel-fingerprint-material-champagne")).hasAttribute("aria-selected", "true")
        val gold = material("champagne")
        captureEvidence("travel-fingerprint-share-gold-wide", stable = true)
        val silver = material("silver")
        assertTrue(differentPixels(gold, silver) > 0.001)
        captureEvidence("travel-fingerprint-share-silver-wide", stable = true)
        val white = material("white")
        assertTrue(differentPixels(silver, white) > 0.001)
        captureEvidence("travel-fingerprint-share-white-wide", stable = true)
        val black = material("black")
        assertTrue(differentPixels(white, black) > 0.1)
        captureEvidence("travel-fingerprint-share-black-wide", stable = true)

        // Exercise the real browser downloads, not simulated save callbacks.
        // All bytes are from the device renderer, using four real seeded flights.
        page.locator("#travel-fingerprint-format-1x1").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val png = page.waitForDownload { page.locator("#travel-fingerprint-save-png").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L) }
        assertEquals("tripventory-fingerprint-outlines-1x1-black.png", png.suggestedFilename())
        val printed = checkNotNull(ImageIO.read(png.path().toFile()))
        assertEquals(1080, printed.width)
        assertEquals(1080, printed.height)
        // The black-line file should contain the dark artwork on the light paper.
        var darkInk = 0
        var lightPaper = 0
        // The caption starts below y=868; only the real artwork area is sampled.
        for (x in 32 until printed.width - 32 step 2) for (y in 54 until 850 step 2) {
            val rgb = printed.getRGB(x, y)
            val channels = listOf(16, 8, 0).map { rgb shr it and 255 }
            if (channels.all { it < 96 }) darkInk++
            if (channels.all { it > 192 }) lightPaper++
        }
        assertTrue(darkInk > 100 && lightPaper > 10_000, "PNG artwork ink=$darkInk, paper=$lightPaper")
        assertThat(page.locator("#travel-fingerprint-share-status")).hasText("Ready.")

        val vector = page.waitForDownload { page.locator("#travel-fingerprint-save-svg").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L) }
        assertEquals("tripventory-fingerprint-black.svg", vector.suggestedFilename())
        val svg = Files.readString(vector.path())
        val parser = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val document = parser.newDocumentBuilder().parse(svg.byteInputStream())
        fun elements(node: Node): List<Element> = (0 until node.childNodes.length).map {
            val child = node.childNodes.item(it)
            assertEquals(Node.ELEMENT_NODE, child.nodeType, "Unexpected XML child in ${node.nodeName}")
            child as Element
        }
        fun attributes(node: Element): Set<String> =
            (0 until node.attributes.length).map { node.attributes.item(it).nodeName }.toSet()
        val root = document.documentElement
        assertEquals(listOf(root), elements(document))
        assertEquals("svg", root.tagName)
        assertEquals(setOf("xmlns", "viewBox"), attributes(root))
        assertEquals("http://www.w3.org/2000/svg", root.getAttribute("xmlns"))
        assertEquals("0 0 2000 2000", root.getAttribute("viewBox"))
        val children = elements(root)
        assertEquals(listOf("title", "g"), children.map { it.tagName })
        val title = children[0]
        assertEquals(emptySet<String>(), attributes(title))
        assertEquals("Travel Fingerprint", title.textContent)
        assertEquals(1, title.childNodes.length)
        assertEquals(Node.TEXT_NODE, title.firstChild.nodeType)
        val group = children[1]
        assertEquals(setOf("fill", "stroke-linejoin", "stroke", "stroke-width"), attributes(group))
        assertEquals("none", group.getAttribute("fill"))
        assertEquals("round", group.getAttribute("stroke-linejoin"))
        assertTrue(Regex("#[0-9a-f]{6}").matches(group.getAttribute("stroke")))
        assertTrue(group.getAttribute("stroke-width").toDouble() in 1.2..6.0)
        val paths = elements(group)
        assertEquals(List(4) { "path" }, paths.map { it.tagName })
        paths.forEachIndexed { index, path ->
            assertEquals(setOf("id", "d"), attributes(path))
            assertEquals("country-${index + 1}", path.getAttribute("id"))
            // Match one complete SVG command at a time. A repeated whole-path regex
            // uses a Java stack frame per segment and overflows on real detailed outlines.
            val data = path.getAttribute("d")
            val command = java.util.regex.Pattern.compile("""[ML]-?\d+(?:\.\d+)? -?\d+(?:\.\d+)?""").matcher(data)
            var offset = 0
            var lineSeen = false
            assertTrue(data.startsWith("M"), "SVG outline must start with M")
            while (offset < data.length) {
                command.region(offset, data.length)
                assertTrue(command.lookingAt(), "Invalid SVG outline command at offset $offset")
                if (data[offset] == 'L') lineSeen = true
                offset = command.end()
            }
            assertTrue(lineSeen, "SVG outline must contain a line command")
            assertEquals(0, path.childNodes.length)
        }


        // The four-country history uses the 12-second loop (not the 15-second large history).
        val loopControl = page.locator("#travel-fingerprint-design-loop")
        loopControl.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(loopControl).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#travel-fingerprint-loop-help")).hasText(
            "12 seconds, vertical, without sound. The Tripventory exporter on your computer turns this file into an MP4. The file lists your countries in order, without dates."
        )
        assertThat(page.locator("#travel-fingerprint-send")).hasCount(0)
        val loop = page.waitForDownload { page.locator("#travel-fingerprint-save-loop").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L) }
        assertEquals("tripventory-fingerprint-loop.json", loop.suggestedFilename())
        val raw = JsonParser.parseString(Files.readString(loop.path())).asJsonObject
        assertEquals(setOf("schema", "locale", "countries", "continents", "material", "fps"), raw.keySet())
        assertEquals("tripventory.travel-fingerprint.v1", raw["schema"].asString)
        assertEquals(listOf("DEU", "FRA", "SGP", "USA"), raw.getAsJsonArray("countries").map { it.asString })
        assertEquals("en", raw["locale"].asString)
        assertEquals(3, raw["continents"].asInt)
        assertEquals("black", raw["material"].asString)
        assertEquals(60, raw["fps"].asInt)
        assertThat(page.locator("#travel-fingerprint-share-status")).hasText("Loop file saved. No video has been made yet.")
        page.locator("#travel-fingerprint-loop-help").scrollComposeIntoView(minimumStableMillis = 350L)
        captureEvidence("travel-fingerprint-share-loop-wide", stable = true)
    }

    private fun seedFingerprintCountries() {
        val trips = listOf("FRA" to "2016-03-04", "CDG" to "2017-05-06", "SIN" to "2018-02-03", "FMN" to "2019-06-07")
        trips.forEachIndexed { index, (airport, day) -> seedManualFlight("TV${100 + index}", "KRK", airport, "${day}T08:00", "${day}T20:00") }
    }

    // Sample the actual painted browser pixels, with fixed geometry and a
    // stable image for 350 ms. No test-only state or invented animation frames.
    private fun stableArtwork(target: Locator, requireBothHalves: Boolean = false): BufferedImage {
        var previous: ByteArray? = null
        data class Frame(val box: BoundingBox, val list: BoundingBox?, val nav: BoundingBox?, val width: Int, val height: Int)
        var previousFrame: Frame? = null
        var result: BufferedImage? = null
        var stableSince = 0L
        fun reset() { previous = null; previousFrame = null; stableSince = 0L }
        fun same(a: BoundingBox?, b: BoundingBox?): Boolean = if (a == null || b == null) a == b else
            kotlin.math.abs(a.x - b.x) < 1 && kotlin.math.abs(a.y - b.y) < 1 &&
                kotlin.math.abs(a.width - b.width) < 1 && kotlin.math.abs(a.height - b.height) < 1
        fun sameFrame(a: Frame?, b: Frame): Boolean = a != null &&
            a.width == b.width && a.height == b.height && same(a.box, b.box) && same(a.list, b.list) && same(a.nav, b.nav)
        fun frame(): Frame? {
            val box = target.boundingBox() ?: return null
            val viewport = checkNotNull(page.viewportSize())
            val listNode = page.locator("#main-scroll-list")
            val navNode = page.locator("#main-bottom-navigation")
            val listCount = listNode.count()
            val navCount = navNode.count()
            if (listCount > 1 || navCount > 1) return null
            val list = if (listCount == 1) listNode.boundingBox() ?: return null else null
            val nav = if (navCount == 1) navNode.boundingBox() ?: return null else null
            val left = maxOf(0.0, list?.x ?: 0.0)
            val top = maxOf(0.0, list?.y ?: 0.0)
            val right = minOf(viewport.width.toDouble(), list?.let { it.x + it.width } ?: viewport.width.toDouble())
            var bottom = minOf(viewport.height.toDouble(), list?.let { it.y + it.height } ?: viewport.height.toDouble())
            if (nav != null && nav.y > top && nav.x < right && nav.x + nav.width > left)
                bottom = minOf(bottom, nav.y)
            if (box.width < 40 || box.height < 40 || box.x < left || box.y < top ||
                box.x + box.width > right || box.y + box.height > bottom) return null
            return Frame(box, list, nav, viewport.width, viewport.height)
        }
        page.waitForCondition {
            val current = frame() ?: run { reset(); return@waitForCondition false }
            val box = current.box
            val pixels = page.screenshot(Page.ScreenshotOptions().setClip(box.x, box.y, box.width, box.height))
            val after = frame()
            if (after == null || !sameFrame(current, after)) { reset(); return@waitForCondition false }
            val image = checkNotNull(ImageIO.read(pixels.inputStream()))
            // Ink witness: the crop cannot merely be the uniform background.
            fun ink(left: Int, right: Int): Int {
                val colours = mutableSetOf<Int>()
                // The comparison has 120dp image slots above its count labels.
                // Exclude the bottom text from both actual ink witnesses.
                val bottom = if (requireBothHalves) image.height * 2 / 3 else image.height * 11 / 12
                for (y in image.height / 12 until bottom step 3)
                    for (x in left until right step 3) colours += image.getRGB(x, y)
                return colours.size
            }
            if (ink(3, image.width - 3) < 12 ||
                (requireBothHalves && (box.height < 120 || ink(3, image.width / 2) < 12 || ink(image.width / 2, image.width - 3) < 12))) {
                reset()
                return@waitForCondition false
            }
            if (!sameFrame(previousFrame, current) || previous?.contentEquals(pixels) != true) {
                previous = pixels; previousFrame = current; stableSince = System.nanoTime()
                return@waitForCondition false
            }
            if (System.nanoTime() - stableSince < 350_000_000L) return@waitForCondition false
            result = image
            true
        }
        return checkNotNull(result)
    }

    private fun differentPixels(a: BufferedImage, b: BufferedImage): Double {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        var changed = 0
        var count = 0
        // Ignore the outer focus ring, and tolerate negligible raster noise.
        for (y in 5 until a.height - 5 step 2) for (x in 5 until a.width - 5 step 2) {
            val xPixel = a.getRGB(x, y); val yPixel = b.getRGB(x, y)
            if (listOf(0, 8, 16).any { shift -> kotlin.math.abs((xPixel shr shift and 255) - (yPixel shr shift and 255)) > 12 }) changed++
            count++
        }
        return changed.toDouble() / count
    }

    /** The seeded account keeps its own four countries; a longer invented history follows them, so the picture is worth looking at. */
    private fun addInventedCountries() = page.route("**/api/v1/dashboard/travel-fingerprint") { route ->
        val response = route.fetch()
        val real = response.text()
        assertEquals(4, Regex("\"geoEntityId\"").findAll(real).count(), real)
        val alpha2 = Locale.getISOCountries().associateBy { Locale.forLanguageTag("und-$it").getISO3Country() }
        val more = INVENTED.entries.withIndex().joinToString(",") { (index, country) ->
            val code = alpha2.getValue(country.key)
            val flag = code.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
            val day = java.time.LocalDate.of(2020, 1, 10).plusDays(index * 45L)
            """{"geoEntityId":"00000000-0000-4000-8000-${index.toString().padStart(12, '0')}","name":"${country.key}","mapKey":"${country.key}","isoAlpha3":"${country.key}","isoAlpha2":"$code","flagEmoji":"$flag","continent":"${country.value}","firstFrom":"$day","firstUntil":"$day","orderCertain":true,"visits":1}"""
        }
        val end = real.indexOf("],", real.indexOf("\"countries\""))
        assertTrue(end > 0, real)
        route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setResponse(response).setBody(real.substring(0, end) + ",$more" + real.substring(end)))
    }

    private companion object {
        val INVENTED = mapOf("CZE" to "EU", "ITA" to "EU", "HRV" to "EU", "GRC" to "EU", "ESP" to "EU", "GBR" to "EU", "EGY" to "AF", "TUR" to "AS", "THA" to "AS",
            "NOR" to "EU", "ISL" to "EU", "JPN" to "AS", "MEX" to "NA", "PER" to "SA", "CHL" to "SA", "MAR" to "AF", "IND" to "AS", "LKA" to "AS", "IDN" to "AS",
            "ZAF" to "AF", "NAM" to "AF", "VNM" to "AS", "AUS" to "OC", "NZL" to "OC", "CUB" to "NA", "BRA" to "SA", "ARG" to "SA", "GEO" to "AS", "JOR" to "AS",
            "KEN" to "AF", "MDG" to "AF", "CAN" to "NA", "KOR" to "AS", "FJI" to "OC", "IRL" to "EU", "PRT" to "EU")
    }
}

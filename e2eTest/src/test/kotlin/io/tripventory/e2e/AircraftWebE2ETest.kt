package io.tripventory.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Response
import com.microsoft.playwright.options.BoundingBox
import com.microsoft.playwright.options.ReducedMotion
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.util.HexFormat
import javax.imageio.ImageIO
import java.util.regex.Pattern

@Tag("smoke")
class AircraftWebE2ETest : WebE2ESupport() {
    /** Real account rows; only the aircraft types, which no provider reports here, are a synthetic fixture. */
    private fun withTypes(types: Map<String, String>) {
        page.route("**/api/v1/flights*") { route ->
            if (route.request().method() != "GET") return@route route.resume()
            val actual = route.fetch()
            val rows = JsonParser.parseString(actual.text())
            if (rows.isJsonArray) rows.asJsonArray.forEach { row ->
                val flight: JsonObject = row.asJsonObject.getAsJsonObject("flight")
                types[flight["flightNumber"].asString]?.let { flight.addProperty("aircraftTypeCode", it) }
            }
            route.fulfill(Route.FulfillOptions().setStatus(actual.status()).setContentType("application/json").setBody(rows.toString()))
        }
    }

    private fun openFlight() {
        val id = JsonParser.parseString(seedManualFlight("LO281", "KRK", "FRA", "2024-05-01T08:00", "2024-05-01T09:40")).asJsonObject["id"].asString
        withTypes(mapOf("LO281" to "B788"))
        page.navigate("$webBaseUrl/#/flights/$id")
        val stage = page.locator("#flight-aircraft-stage")
        stage.scrollComposeInMainList()
        assertThat(stage).isVisible()
        val name = stage.getAttribute("aria-label").orEmpty()
        assertTrue("787-8" in name && "LOT" in name, name)
        assertThat(page.locator("#flight-aircraft-note")).containsText("Simplified airline livery")
    }

    @Test
    fun `wide flight shows its aircraft in the airline livery`() = withFailureArtifact {
        openFlight()
        stableAircraft(page.locator("#flight-aircraft-stage"))
        captureEvidence("aircraft-flight-wide", stable = true)
    }

    @Test
    @Tag("mobile")
    fun `phone flight turns its aircraft and stays usable`() = withFailureArtifact {
        openFlight()
        val artwork = page.locator("#flight-aircraft-stage")
        val flat = stableAircraft(artwork)
        captureEvidence("aircraft-flight-phone", stable = true)
        val box = checkNotNull(artwork.boundingBox())
        val x = box.x + box.width * 0.75; val y = box.y + box.height / 2
        page.mouse().move(x, y)
        page.mouse().down()
        try {
            // Hold the real pointer at the rotated angle. On release the renderer
            // returns immediately for reduced-motion users, so capture before release.
            page.mouse().move(box.x + box.width * 0.25, y,
                com.microsoft.playwright.Mouse.MoveOptions().setSteps(20))
            stableAircraft(artwork) { differentPixels(flat, it) > 0.03 }
            captureEvidence("aircraft-flight-turned-phone", stable = true)
        } finally { page.mouse().up() }
        stableAircraft(artwork) { it.width == flat.width && it.height == flat.height && differentPixels(flat, it) < 0.015 }
        captureEvidence("aircraft-flight-reset-phone", stable = true)
        assertThat(artwork).isVisible()
        page.goBack()
        assertThat(page.locator("#flight-aircraft-stage")).hasCount(0)
    }

    @Test
    @Tag("mobile")
    fun `phone lists own airlines with their aircraft`() = withFailureArtifact {
        collectionEvidence(phone = true) { stage ->
            when (stage) {
                "airlines" -> captureEvidence("aircraft-airlines-phone", stable = true)
                "airline-second" -> captureEvidence("aircraft-airline-second-phone", stable = true)
                "fleet" -> captureEvidence("aircraft-fleet-phone", stable = true)
                "fleet-second" -> captureEvidence("aircraft-fleet-second-phone", stable = true)
            }
        }
    }

    @Test
    fun `wide collection displays real completed airlines and aircraft types`() = withFailureArtifact {
        collectionEvidence(phone = false) { stage ->
            when (stage) {
                "airlines" -> captureEvidence("aircraft-airlines-wide", stable = true)
                "airline-second" -> captureEvidence("aircraft-airline-second-wide", stable = true)
                "fleet" -> captureEvidence("aircraft-fleet-wide", stable = true)
                "fleet-second" -> captureEvidence("aircraft-fleet-second-wide", stable = true)
            }
        }
    }

    private fun collectionEvidence(phone: Boolean, capture: (String) -> Unit) {
        seedManualFlight("FR1902", "KRK", "FRA", "2023-05-01T08:00", "2023-05-01T09:40")
        seedManualFlight("FR1903", "FRA", "KRK", "2023-05-08T08:00", "2023-05-08T09:40")
        seedManualFlight("EK180", "KRK", "FRA", "2024-05-01T08:00", "2024-05-01T09:40")
        withTypes(mapOf("FR1902" to "B738", "FR1903" to "B738", "EK180" to "B77W"))
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.openAirportTools()
        val main = page.locator("#main-scroll-list")
        val inset = if (phone) bottomNavigationInset() else 0.0
        fun revealCard(tag: String): Locator {
            val card = page.locator("#$tag")
            for (step in 1..30) {
                if (card.count() == 1) break
                val bounds = checkNotNull(main.boundingBox())
                page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
                page.mouse().wheel(0.0, bounds.height * 0.5)
                try { card.waitFor(Locator.WaitForOptions().setTimeout(500.0)) }
                catch (_: com.microsoft.playwright.TimeoutError) { /* reveal the next real viewport */ }
            }
            card.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
            val bounds = checkNotNull(card.boundingBox())
            val list = checkNotNull(main.boundingBox())
            val viewport = checkNotNull(page.viewportSize())
            assertTrue(bounds.y >= maxOf(0.0, list.y) &&
                bounds.y + bounds.height <= minOf(list.y + list.height, viewport.height - inset),
                "The full card must fit above navigation: $tag")
            val picture = card.locator("#aircraft-picture")
            assertEquals(1, picture.count())
            stableAircraft(picture)
            return card
        }
        val first = revealCard("airline-card-ryanair")
        assertThat(first).containsText("Ryanair")
        assertThat(first).containsText("Flights: 2")
        assertThat(first).containsText("Boeing 737-800")
        assertThat(page.locator("#airline-card-emirates")).containsText("Emirates")
        capture("airlines")
        val second = revealCard("airline-card-emirates")
        assertThat(second).containsText("Emirates")
        assertThat(second).containsText("Flights: 1")
        capture("airline-second")
        val fleet = revealCard("fleet-card-B738")
        assertThat(fleet).containsText("B738")
        assertThat(fleet).containsText("Flights: 2")
        capture("fleet")
        val other = revealCard("fleet-card-B77W")
        assertThat(other).containsText("B77W")
        assertThat(other).containsText("Flights: 1")
        capture("fleet-second")
    }

    @Test
    fun `known registration selects the special livery and film captures its typed mid-flight actor`() = withFailureArtifact {
        // This is a deliberately synthetic itinerary, with the factual D-ABYT/B748/Lufthansa
        // relationship already held in the local aircraft catalogue. No new data source.
        // Opt into motion only for this actual mid-flight screenshot, as reduced motion
        // intentionally omits the aircraft from travel film frames.
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.NO_PREFERENCE))
        val created = JsonParser.parseString(seedManualFlight("LH1363", "KRK", "FRA",
            "2030-06-15T08:00", "2030-06-15T09:40", status = "PLANNED")).asJsonObject
        val id = created["id"].asString
        val version = created["rowVersion"].asLong
        withTypes(mapOf("LH1363" to "B748"))
        page.navigate("$webBaseUrl/#/flights/$id")
        val stage = page.locator("#flight-aircraft-stage")
        stage.scrollComposeInMainList(minimumStableMillis = 350L)
        assertTrue(stage.getAttribute("aria-label").orEmpty().contains("747"))
        val before = stableAircraft(stage)
        val correction = httpClient.send(backendRequest("/api/v1/flights/$id")
            .header("Content-Type", "application/json")
            .method("PATCH", HttpRequest.BodyPublishers.ofString(
                """{"expectedVersion":$version,"actualAircraftRegistration":"D-ABYT"}"""))
            .build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, correction.statusCode(), "Persisting the catalogue registration fixture must succeed")
        val persisted = JsonParser.parseString(correction.body()).asJsonObject
        assertEquals(version + 1, persisted["rowVersion"].asLong)
        assertTrue(persisted["changedFields"].asJsonArray.any { it.asString == "aircraftRegistration" })
        page.reload()
        val registration = page.locator("#flight-detail-aircraft-registration")
        registration.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(registration).containsText("D-ABYT")
        assertTrue(page.url().endsWith("#/flights/$id"))
        stage.scrollComposeInMainList(minimumStableMillis = 350L)
        assertTrue(checkNotNull(stage.boundingBox()).width >= 260, "Registration decals need actual detail >=2")
        // The registered 747 selects the catalogue's special Lufthansa livery and
        // paints actual registration glyphs. Persisted text alone is not evidence
        // of rendered detail; inspect this exact stage for the special livery and decal.
        stableAircraft(stage) { differentPixels(before, it) > 0.00005 }
        assertTrue(stage.getAttribute("aria-label").orEmpty().let { "747" in it && "Lufthansa" in it })
        assertThat(page.locator("#flight-aircraft-note")).containsText("Simplified drawing of this aircraft’s special livery")
        captureEvidence("aircraft-registration-wide", stable = true)
        val filmWrites = mutableListOf<String>()
        page.onRequest { if (it.method() != "GET" && it.url().startsWith(backendBaseUrl)) filmWrites += it.url() }
        // Register before the real film click: a fast sprite response can arrive before
        // the manifest's body is read by this test. Never issue an independent asset GET.
        val spriteResponses = mutableListOf<Response>()
        val spriteUrlPattern = Regex(Regex.escape("$backendBaseUrl/craft/") + "b747-[a-f0-9]{12}\\.webp")
        page.onResponse { response ->
            if (response.request().method() == "GET" && spriteUrlPattern.matches(response.url())) spriteResponses += response
        }
        val manifest = page.waitForResponse({
            it.request().method() == "GET" && it.url() == "$backendBaseUrl/craft/manifest.json"
        }) { page.locator("#flight-detail-open-film").clickComposeInMainList(minimumStableMillis = 350L) }
        assertTrue(manifest.ok(), "The real film must load the static craft manifest")
        assertEquals(webBaseUrl, manifest.headers()["access-control-allow-origin"], "Exact local browser CORS origin")
        val spriteName = JsonParser.parseString(manifest.text()).asJsonObject
            .getAsJsonObject("sprites").getAsJsonObject("b747")["file"].asString
        assertTrue(spriteName.matches(Regex("b747-[a-f0-9]{12}\\.webp")))
        page.waitForCondition { spriteResponses.isNotEmpty() }
        val sprite = spriteResponses.single()
        assertEquals("$backendBaseUrl/craft/$spriteName", sprite.url(), "The real film requested its manifest's B747")
        assertEquals(200, sprite.status(), "Real browser artwork must be served, not app HTML")
        assertEquals(webBaseUrl, sprite.headers()["access-control-allow-origin"])
        assertTrue(sprite.headers()["content-type"].orEmpty().startsWith("image/webp"))
        val spriteBytes = sprite.body()
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(spriteBytes))
        assertEquals(spriteName.substringAfter('-').substringBefore('.'), hash.take(12))
        // The committed transparent sprites use WebP's extended canvas header.
        // Verify dimensions from the actual browser response, not a local fixture.
        assertTrue(spriteBytes.size >= 30 && spriteBytes.decodeToString(0, 4) == "RIFF" &&
            spriteBytes.decodeToString(8, 16) == "WEBPVP8X")
        fun dimension(offset: Int) = 1 + (0..2).sumOf { i -> (spriteBytes[offset + i].toInt() and 255) shl (8 * i) }
        assertEquals(384, dimension(24))
        assertEquals(384, dimension(27))
        val preview = page.locator("#travel-film-preview")
        preview.waitFor()
        assertThat(page.locator("#travel-film-summary")).containsText("Flights: 1 · Length: 0:")
        assertThat(page.locator("#travel-film-reduced")).hasAttribute("aria-selected", "false")
        // The real Player clock starts only after both optional vehicle asset
        // sources (including the asynchronous aircraft cast) settle. Seeking
        // earlier could freeze an otherwise stable frame with fallback imagery.
        page.waitForCondition {
            page.locator("#travel-film-pause").count() == 1 &&
                page.locator("#travel-film-counter").filter(Locator.FilterOptions()
                    .setHasText(Pattern.compile("0:(0[1-9]|1[0-3]) / 0:1[0-3]"))).count() == 1
        }
        // SINGLE_FLIGHT has a 2.2s lead and at least 4.2s travel. Seek to 3–4s,
        // not a finished route or reduced-motion frame.
        page.locator("#travel-film-scrub").clickComposeInMainList(horizontalFraction = 0.35, minimumStableMillis = 350L)
        page.locator("#travel-film-counter").filter(Locator.FilterOptions()
            .setHasText(Pattern.compile("0:0[34] / 0:1[0-3]"))).waitFor()
        page.locator("#travel-film-play").waitFor()
        preview.scrollComposeIntoView(minimumStableMillis = 350L)
        // This verifies the actual playing timeline and a stable, painted frame;
        // it does not identify a particular aircraft from generic globe pixels.
        // Aircraft-vs-fallback also has a renderer regression (TravelFilmAircraftTest);
        // independently inspect this exact browser frame for the typed Lufthansa
        // aircraft (the film never includes registration or special-tail data) before approving visual quality or claiming actor coverage.
        stableAircraft(preview, containerId = "flight-film")
        captureEvidence("aircraft-film-in-flight-wide", stable = true)
        page.locator("#flight-film-close").clickCompose()
        page.locator("#flight-film").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertTrue(page.url().endsWith("#/flights/$id"))
        assertTrue(filmWrites.isEmpty(), "Flight film must remain on the device: $filmWrites")
    }

    /** Real canvas ink, stable physical layout and pixels. Images cannot be admitted
     * merely because their placeholder semantics are mounted. */
    private fun stableAircraft(target: Locator, containerId: String = "main-scroll-list", accepted: (BufferedImage) -> Boolean = { true }): BufferedImage {
        var previous: ByteArray? = null
        data class Frame(val box: BoundingBox, val list: BoundingBox?, val nav: BoundingBox?, val width: Int, val height: Int)
        var previousFrame: Frame? = null
        var since = 0L
        var result: BufferedImage? = null
        fun reset() { previous = null; previousFrame = null; since = 0L }
        fun same(a: BoundingBox?, b: BoundingBox?): Boolean = if (a == null || b == null) a == b else
            kotlin.math.abs(a.x - b.x) < 1 && kotlin.math.abs(a.y - b.y) < 1 &&
                kotlin.math.abs(a.width - b.width) < 1 && kotlin.math.abs(a.height - b.height) < 1
        fun sameFrame(a: Frame?, b: Frame): Boolean = a != null &&
            a.width == b.width && a.height == b.height && same(a.box, b.box) && same(a.list, b.list) && same(a.nav, b.nav)
        fun frame(): Frame? {
            val box = target.boundingBox() ?: return null
            val viewport = checkNotNull(page.viewportSize())
            val listNode = page.locator("#$containerId")
            val navNode = page.locator("#main-bottom-navigation")
            val listCount = listNode.count()
            val navCount = if (containerId == "flight-film") 0 else navNode.count()
            if (listCount != 1 || navCount > 1) return null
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
            val bytes = page.screenshot(Page.ScreenshotOptions().setClip(box.x, box.y, box.width, box.height))
            val after = frame()
            if (after == null || !sameFrame(current, after)) { reset(); return@waitForCondition false }
            val image = checkNotNull(ImageIO.read(bytes.inputStream()))
            // White aircraft fuselage / actual globe ink, not a dark empty placeholder.
            var bright = 0
            val colours = mutableSetOf<Int>()
            for (y in 5 until image.height - 5 step 2) for (x in 5 until image.width - 5 step 2) {
                val rgb = image.getRGB(x, y)
                colours += rgb
                if (listOf(16, 8, 0).all { (rgb shr it and 255) > 160 }) bright++
            }
            if (bright < 25 || colours.size < 16 || !accepted(image)) { reset(); return@waitForCondition false }
            if (!sameFrame(previousFrame, current) || previous?.contentEquals(bytes) != true) {
                previous = bytes; previousFrame = current; since = System.nanoTime()
                return@waitForCondition false
            }
            if (System.nanoTime() - since < 350_000_000L) return@waitForCondition false
            result = image
            true
        }
        return checkNotNull(result)
    }

    private fun differentPixels(a: BufferedImage, b: BufferedImage): Double {
        // Registration and rotation compare the same actual frame geometry.
        if (a.width != b.width || a.height != b.height) return 0.0
        var changed = 0
        var count = 0
        for (y in 5 until a.height - 5) for (x in 5 until a.width - 5) {
            val first = a.getRGB(x, y); val second = b.getRGB(x, y)
            if (listOf(0, 8, 16).any { shift -> kotlin.math.abs((first shr shift and 255) - (second shr shift and 255)) > 12 }) changed++
            count++
        }
        return changed.toDouble() / count
    }
}

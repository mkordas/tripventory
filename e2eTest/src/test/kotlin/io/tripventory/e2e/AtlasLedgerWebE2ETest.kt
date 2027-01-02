package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.ScreenshotScale
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.regex.Pattern
import javax.imageio.ImageIO

class AtlasLedgerWebE2ETest : WebE2ESupport() {

    private fun seedLedgerFixtures(): String {
        val client = httpClient
        val snapshot = client.send(
            backendRequest("/api/v1/places/snapshot")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, snapshot.statusCode(), "Places snapshot must load for ledger seed")
        @Suppress("UNCHECKED_CAST")
        val ids = page.evaluate(
            """raw => {
                const body = JSON.parse(raw);
                const attractions = (body.places || body.entries || []).filter(e =>
                    e.entityType === 'ATTRACTION' &&
                    e.lifecycleStatus === 'ACTIVE' &&
                    e.latitude != null &&
                    e.longitude != null &&
                    e.rarityTier != null
                );
                return attractions.slice(0, 3).map(e => e.geoEntityId);
            }""",
            snapshot.body(),
        ) as List<String>
        assertEquals(3, ids.size, "Expected at least 3 active attractions with coordinates and rarity")

        fun seedVisit(entityId: String, day: String) {
            val res = client.send(
                backendRequest("/api/v1/visits")
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(
                        HttpRequest.BodyPublishers.ofString(
                            """{"geoEntityId":"$entityId","precision":"EXACT_DAY","startsOn":"$day","endsOn":"$day"}"""
                        )
                    )
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(201, res.statusCode(), "Visit seed failed for $entityId: ${res.body()}")
        }

        seedVisit(ids[0], "2021-06-15")
        seedVisit(ids[1], "2024-09-20")

        // The demo reset can retain version history even when it clears travel data.
        // Use the canonical server revision, exactly as the production Want action does.
        val state = client.send(
            backendRequest("/api/v1/explore/state").timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, state.statusCode(), "Explore state must load before the Want fixture")
        val revision = JsonParser.parseString(state.body()).asJsonObject.getAsJsonArray("places")
            .map { it.asJsonObject }
            .singleOrNull { it.get("geoEntityId").asString == ids[2] }
            ?.get("intentRevision")?.asString ?: "0"
        val wantRes = client.send(
            backendRequest("/api/v1/explore/want/${ids[2]}")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(
                    HttpRequest.BodyPublishers.ofString(
                        """{"operationId":"${UUID.randomUUID()}","expectedIntentRevision":"$revision","action":"SET","clientOccurredAt":"2025-01-10T12:00:00Z"}"""
                    )
                )
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, wantRes.statusCode(), "Want seed failed for ${ids[2]}: ${wantRes.body()}")
        return JsonParser.parseString(snapshot.body()).asJsonObject.get("version").asString.also {
            check(it.isNotBlank()) { "The real places snapshot must carry a catalogue version" }
        }
    }

    private fun hasVisibleAtlasLand(): Boolean {
        val box = page.locator("#explore-sight-map").boundingBox() ?: return false
        val bytes = page.screenshot(Page.ScreenshotOptions().setScale(ScreenshotScale.CSS))
        val image = ImageIO.read(ByteArrayInputStream(bytes))
        val left = kotlin.math.ceil(box.x).toInt().coerceIn(0, image.width)
        val top = kotlin.math.ceil(box.y).toInt().coerceIn(0, image.height)
        val right = kotlin.math.floor(box.x + box.width).toInt().coerceIn(0, image.width)
        val bottom = kotlin.math.floor(box.y + box.height).toInt().coerceIn(0, image.height)
        // A pin has a few grey points too, so land has to cover a real part of the map.
        val needed = ((right - left) / 3) * ((bottom - top) / 3) / 50
        var land = 0
        for (y in top until bottom step 3) {
            for (x in left until right step 3) {
                val rgb = image.getRGB(x, y)
                val (red, green, blue) = Triple(rgb shr 16 and 0xff, rgb shr 8 and 0xff, rgb and 0xff)
                // Painted land is a dark green grey. The sea, the panels and the flat map that stands in are clearly bluer than green.
                if (green in 25..99 && green >= red && blue < 100 && blue - green <= 10) {
                    if (++land > needed) return true
                }
            }
        }
        return false
    }

    /** Witness the actual horizontal track and selected endpoint thumb, not just its semantic rectangle. */
    private fun hasPaintedEraSlider(image: java.awt.image.BufferedImage, clickFraction: Double): Boolean {
        val w = image.width
        val h = image.height
        if (w < 80 || h < 24) return false
        fun luma(rgb: Int) = ((rgb shr 16 and 255) * 299 + (rgb shr 8 and 255) * 587 + (rgb and 255) * 114) / 1000
        fun primary(rgb: Int) = kotlin.math.abs((rgb shr 16 and 255) - 135) <= 12 &&
            kotlin.math.abs((rgb shr 8 and 255) - 156) <= 12 && kotlin.math.abs((rgb and 255) - 243) <= 12
        // Match the theme's expected tone for the previous endpoint, not arbitrary blue ink.
        // Material3 inactive primaryContainer (#293553) is exactly 11 luma above
        // the adjacent surface (#202A3C); requiring 12 rejects the genuine track.
        fun inactive(rgb: Int) = kotlin.math.abs((rgb shr 16 and 255) - 41) <= 6 &&
            kotlin.math.abs((rgb shr 8 and 255) - 53) <= 6 && kotlin.math.abs((rgb and 255) - 83) <= 6
        fun trackColumn(x: Int): Boolean {
            val outside = (luma(image.getRGB(x, h / 8)) + luma(image.getRGB(x, h * 7 / 8))) / 2
            val rows = h * 2 / 5 until h * 3 / 5
            return rows.count { y ->
                val rgb = image.getRGB(x, y)
                val expectedTone = if (clickFraction < 0.5) primary(rgb) else inactive(rgb)
                expectedTone && luma(rgb) - outside >= 11 && (rgb and 255) - (rgb shr 16 and 255) >= 12
            } * 100 >= rows.count() * 70
        }
        val columns = (w / 10 until w * 9 / 10 step maxOf(1, w / 80)).toList()
        if (columns.count(::trackColumn) * 100 < columns.size * 75) return false
        val click = (w * clickFraction).toInt()
        if ((click - 2..click + 2).count(::trackColumn) < 4) return false
        // The tall primary thumb must still be at the previously asserted endpoint
        // opposite the intended track click.
        val thumbColumns = if (clickFraction < 0.5) w * 9 / 10 until w else 0 until w / 10
        return thumbColumns.any { x ->
            (0 until h).count { y -> primary(image.getRGB(x, y)) } * 100 >= h * 65
        }
    }

    private fun verifyLedgerAndTimeMachineFlow(
        captureLedger: () -> Unit,
        captureTimeMachine: () -> Unit,
        useTouch: Boolean = false,
    ) {
        fun activate(id: String, horizontalFraction: Double = 0.5) {
            val control = page.locator("#$id")
            if (useTouch) control.tapComposeInMainList(horizontalFraction)
            else control.clickComposeInMainList(horizontalFraction)
        }

        fun scrub(id: String, horizontalFraction: Double) {
            val control = page.locator("#$id")
            if (useTouch) {
                control.tapComposeInMainList(horizontalFraction)
                return
            }
            control.scrollComposeInMainList(minimumStableMillis = 250L)
            assertThat(control).isEnabled()
            // Seat the pointer only on the actual painted track and verify again.
            fun painted() = control.requireStablePaintedBounds(minimumColors = 3, reframeOnShift = true) { image ->
                hasPaintedEraSlider(image, horizontalFraction)
            }
            val before = painted()
            val x = before.x + before.width * horizontalFraction
            val y = before.y + before.height / 2.0
            page.mouse().move(x, y)
            val after = painted()
            check(kotlin.math.abs(after.x + after.width * horizontalFraction - x) < 1.0 &&
                kotlin.math.abs(after.y + after.height / 2.0 - y) < 1.0) { "Era slider moved after pointer seating" }
            // One ordinary physical press/release, no retry or fallback drag.
            page.mouse().click(x, y, com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
        }

        val catalogueVersion = seedLedgerFixtures()
        seedManualFlight("LO3004", "KRK", "CDG", "2024-03-12T08:00", "2024-03-12T10:30")
        if (useTouch) page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(com.microsoft.playwright.options.ReducedMotion.REDUCE))
        // Each test has a fresh browser context. Hold the real airport catalogue
        // response to prove the cold ledger does not mistake loading for missing flight data.
        var heldAirports: Route? = null
        page.route("**/api/v1/airports/snapshot") { route ->
            if (route.request().method() == "GET" && heldAirports == null) heldAirports = route
            else route.resume()
        }
        page.navigate("$webBaseUrl/#/explore/ledger")
        assertThat(page.locator("#explore-ledger-screen")).isVisible()
        // The dashboard mounts before the catalogue-backed progress widget is ready.
        page.getByText("Travel progress").waitFor()
        val ledgerHeader = page.locator("#explore-ledger-header")
        assertThat(ledgerHeader).isVisible()
        assertThat(page.locator("#explore-ledger-era-slider")).isVisible()
        assertThat(page.locator("#explore-ledger-era-label")).hasText("All time")
        assertThat(page.locator("#explore-ledger-kpi-0")).containsText(Pattern.compile("(?<!\\d)2 /"))
        assertThat(page.locator("#explore-ledger-kpi-2")).containsText(Pattern.compile("(?<!\\d)1(?!\\d)"))
        // Check the actual loaded ledger, not the initial dashboard while its catalogue is pending.
        assertThat(ledgerHeader).containsText("Based on your current visit history and place catalogue")
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        assertThat(ledgerHeader).not().containsText(catalogueVersion)
        assertThat(ledgerHeader).not().containsText(Pattern.compile("Edition\\s+[0-9a-f]{12,}", Pattern.CASE_INSENSITIVE))
        assertThat(page.locator("#explore-ledger-rarest")).isVisible()
        assertThat(page.locator("#explore-ledger-longest-dream")).isVisible()
        assertThat(page.locator("#explore-ledger-rarity")).isVisible()
        assertThat(page.locator("#explore-ledger-continent")).isVisible()
        assertThat(page.locator("#explore-ledger-category")).isVisible()
        assertThat(page.locator("#explore-ledger-sets")).isVisible()
        val flyover = page.locator("#explore-ledger-flyover")
        val count = page.locator("#explore-ledger-flyover-count")
        page.waitForCondition { heldAirports != null }
        assertThat(page.locator("#explore-ledger-flyover-note")).hasText("Loading…")
        assertThat(count).hasCount(0)
        val snapshot = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/airports/snapshot") },
            { requireNotNull(heldAirports).resume() },
        )
        assertEquals(200, snapshot.status(), "Fresh browser must receive the real airport catalogue")
        val airportRows = JsonParser.parseString(snapshot.text()).asJsonObject.getAsJsonArray("airports")
        for (code in listOf("KRK", "CDG")) {
            val endpoint = airportRows.map { it.asJsonObject }.single { it.get("iataCode").asString == code }
            check(!endpoint.get("latitude").isJsonNull && !endpoint.get("longitude").isJsonNull)
        }
        assertThat(count).hasText(Pattern.compile("[1-9][0-9]*"))
        assertThat(page.locator("#explore-ledger-flyover-title")).hasText("Places near your flight paths")
        assertThat(page.locator("#explore-ledger-flyover-note")).hasText("Estimated within 25 km of great-circle routes. No visits or points added.")
        val nav = page.locator("#main-bottom-navigation")
        val height = requireNotNull(page.viewportSize()).height.toDouble()
        val inset = if (useTouch) height - checkNotNull(nav.boundingBox()).y else 0.0
        flyover.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 250L)
        val card = checkNotNull(flyover.boundingBox())
        val bottom = if (useTouch) checkNotNull(nav.boundingBox()).y else height
        check(card.y >= 0 && card.y + card.height <= bottom) { "Flight estimate must clear fixed navigation" }
        captureLedger()

        // Scrub Ledger era slider to first stop (2021) and verify definite count drops from 2 to 1.
        scrub("explore-ledger-era-slider", 0.05)
        assertThat(page.locator("#explore-ledger-era-label")).containsText("2021")
        assertThat(page.locator("#explore-ledger-kpi-0")).containsText(Pattern.compile("(?<!\\d)1 /"))

        assertThat(count).hasText("0")

        // Open on map carries the selected 2021 cutoff straight into Time Machine bar.
        activate("explore-ledger-open-map")
        val bar = page.locator("#explore-time-machine-bar")
        assertThat(bar).isVisible()
        assertThat(page.locator("#explore-time-machine-era-slider")).isVisible()
        assertThat(page.locator("#explore-time-machine-era-label")).containsText("2021")
        assertThat(page.locator("#explore-time-machine-summary")).containsText("1")
        assertThat(page.locator("#explore-bulk-select")).hasCount(0)
        assertThat(page.locator("#explore-bulk-bar")).hasCount(0)
        // The slider can be ready before Atlas has drawn its independently loaded geometry.
        // Sample only the on-screen map; locator.screenshot() would scroll the bar out of frame.
        page.waitForCondition { hasVisibleAtlasLand() }
        captureTimeMachine()

        // Scrub Time Machine slider back to All time and verify count restores to 2.
        scrub("explore-time-machine-era-slider", 0.95)
        assertThat(page.locator("#explore-time-machine-era-label")).hasText("All time")
        assertThat(page.locator("#explore-time-machine-summary")).containsText("2")

        activate("explore-time-machine-close")
        assertThat(bar).hasCount(0)
        if (requireNotNull(page.viewportSize()).width >= 840) {
            assertThat(page.locator("#explore-bulk-select")).isVisible()
        }
    }

    @Test
    @Tag("smoke")
    fun `atlas ledger renders seeded stats and scrubs time machine on desktop`() = withFailureArtifact {
        verifyLedgerAndTimeMachineFlow(
            captureLedger = { captureEvidence("explore-ledger-wide") },
            captureTimeMachine = { captureEvidence("explore-time-machine-wide") },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `atlas ledger and time machine work cleanly on seeded phone viewport`() = withFailureArtifact {
        verifyLedgerAndTimeMachineFlow(
            captureLedger = { captureEvidence("explore-ledger-phone") },
            captureTimeMachine = { captureEvidence("explore-time-machine-phone") },
            useTouch = true,
        )
    }
}

package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.http.HttpResponse
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AviationCollectionWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `browse the full catalogue and inspect a Dreamliner`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        page.locator("#aircraft-filter-all").clickComposeInMainList()
        // The inline clear button (×) renders inside the collection-search testTag,
        // so textContent() is "B78×" rather than exactly "B78".
        val search = page.locator("#collection-search")
        for (attempt in 1..3) {
            if (search.textContent().orEmpty().contains("B78")) break
            search.clickComposeInMainList()
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            page.keyboard().insertText("B78")
            val synced = runCatching {
                assertThat(search).containsText(
                    "B78",
                    com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(3000.0)
                )
            }.isSuccess
            if (synced) break
        }
        assertThat(search).containsText("B78")
        val item = page.locator("#aircraft-card-B788")
        item.waitFor()
        captureResponsiveEvidence("aviation-fleet-wide", "aviation-fleet-phone", item, phoneBottomInset = 100.0)
        item.clickComposeInMainList()
        val hero = page.locator("#aircraft-passport-hero")
        hero.waitFor()
        assertThat(page.locator("#aircraft-passport-screen")).isVisible()
        captureResponsiveEvidence("aviation-passport-wide", "aviation-passport-phone", hero, phoneBottomInset = 100.0)
        page.locator("#aircraft-passport-back").clickComposeInMainList()
        assertThat(item).isVisible()
    }
    @Test
    @Tag("smoke")
    fun `a historical refusal hides previously earned aircraft collection and passport`() = withFailureArtifact {
        seedManualFlight("LO3901", "KRK", "SAB", "2025-06-14T08:15", "2025-06-14T10:45")
        // The real seeded manual endpoint intentionally leaves equipment and carrier
        // metadata null. Enrich only that synthetic fixture response (LO is the
        // declared fixture carrier), not the persisted flight. Verify the earned
        // client projection and subsequent refusal, not upstream provider accuracy.
        page.route("**/api/v1/flights") { route ->
            if (route.request().method() != "GET") route.resume() else {
                val response = route.fetch()
                check(response.ok())
                val history = com.google.gson.JsonParser.parseString(response.text()).asJsonArray
                val row = history.map { it.asJsonObject }.single { it.getAsJsonObject("flight").get("flightNumber").asString == "LO3901" }
                row.getAsJsonObject("flight").addProperty("aircraftTypeCode", "B788")
                row.getAsJsonObject("flight").addProperty("marketingCarrierCode", "LO")
                row.addProperty("actualAircraftRegistration", "SYNTH-TAIL")
                route.fulfill(Route.FulfillOptions().setResponse(response).setBody(history.toString()))
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        val earned = page.locator("#aircraft-card-B788")
        assertThat(earned).containsText("Flights: 1")
        assertThat(page.locator("#flights-collection-empty")).hasCount(0)
        captureCollectionFrame("aviation-earned-fleet", earned,
            { captureEvidence("aviation-earned-fleet-wide", stable = true) },
            { captureEvidence("aviation-earned-fleet-phone", stable = true) })
        earned.clickComposeInMainList(minimumStableMillis = 350L)
        val earnedHero = page.locator("#aircraft-passport-hero")
        assertThat(earnedHero).containsText("Collected")
        val personal = page.locator("#aircraft-passport-personal")
        assertThat(personal).containsText("SYNTH-TAIL")
        captureCollectionFrame("aviation-earned-passport", earnedHero,
            { captureEvidence("aviation-earned-passport-wide", stable = true) },
            { captureEvidence("aviation-earned-passport-phone", stable = true) })
        captureCollectionFrame("aviation-earned-tail", personal.getByText("SYNTH-TAIL",
            Locator.GetByTextOptions().setExact(true)),
            { captureEvidence("aviation-earned-tail-wide", stable = true) },
            { captureEvidence("aviation-earned-tail-phone", stable = true) })
        page.locator("#aircraft-passport-back").clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().substringAfter('#').startsWith("/flights/collection") }
        assertThat(earned).containsText("Flights: 1")
        page.locator("#collection-tab-airports").clickComposeInMainList(minimumStableMillis = 350L)
        val sab = page.locator("#rarest-airport-card-SAB")
        assertThat(sab).containsText("SAB")
        captureCollectionFrame("aviation-earned-airport", sab,
            { captureEvidence("aviation-earned-airport-wide", stable = true) },
            { captureEvidence("aviation-earned-airport-phone", stable = true) })
        page.locator("#collection-tab-airlines").clickComposeInMainList(minimumStableMillis = 350L)
        val carrier = page.locator("#airline-card-LO")
        assertThat(carrier).containsText("Flights: 1")
        captureCollectionFrame("aviation-earned-airline", carrier,
            { captureEvidence("aviation-earned-airline-wide", stable = true) },
            { captureEvidence("aviation-earned-airline-phone", stable = true) })
        carrier.clickComposeInMainList(minimumStableMillis = 350L)
        val carrierPassport = page.locator("#airline-passport")
        assertThat(carrierPassport).containsText("Flights: 1")
        captureCollectionFrame("aviation-earned-airline-passport", carrierPassport,
            { captureEvidence("aviation-earned-airline-passport-wide", stable = true) },
            { captureEvidence("aviation-earned-airline-passport-phone", stable = true) })
        page.getByText("Back to collection", com.microsoft.playwright.Page.GetByTextOptions().setExact(true))
            .clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#collection-tab-aircraft").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(earned).containsText("Flights: 1")
        var refused = 0
        page.route("**/api/v1/flights/date-only") { route ->
            if (route.request().method() != "GET") route.resume() else {
                refused++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        page.reload()
        page.waitForCondition { refused > 0 }
        val collection = page.locator("#flights-collection-screen")
        assertThat(collection.locator("#aviation-history-unavailable")).hasText("History unavailable")
        captureCollectionFrame("aviation-denied-fleet", collection.locator("#aviation-history-unavailable"),
            { captureEvidence("aviation-denied-fleet-wide", stable = true) },
            { captureEvidence("aviation-denied-fleet-phone", stable = true) })
        assertThat(collection.locator("#collection-tab-aircraft")).hasCount(0)
        assertThat(collection.locator("#collection-summary-hero")).hasCount(0)
        assertThat(page.locator("#flights-collection-empty")).hasCount(0)
        page.navigate("$webBaseUrl/#/flights/aircraft/B788")
        val passport = page.locator("#aircraft-passport-screen")
        assertThat(passport.locator("#aviation-history-unavailable")).hasText("History unavailable")
        captureCollectionFrame("aviation-denied-passport", passport.locator("#aviation-history-unavailable"),
            { captureEvidence("aviation-denied-passport-wide", stable = true) },
            { captureEvidence("aviation-denied-passport-phone", stable = true) })
        assertThat(passport.locator("#aircraft-passport-hero")).hasCount(0)
        assertThat(passport.locator("#aircraft-passport-personal")).hasCount(0)
        assertThat(page.getByText("SYNTH-TAIL")).hasCount(0)
    }
    @Test
    @Tag("smoke")
    fun `aviation preview fits phone and opens the canonical aircraft collection`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/collections")
        waitForCollectionsAnchor(page)
        val preview = page.locator("#explore-aviation-collections")
        val open = preview.locator("#explore-aviation-open")
        assertThat(preview).containsText("Aviation collections")
        assertThat(open).hasText("Open collection")
        captureResponsiveEvidence("aviation-explore-preview-wide", "aviation-explore-preview-phone", preview, phoneBottomInset = 92.0)
        // The prior semantic center y=790 was 91px below the actual text
        // button after the late layout shift. Real Open collection has 216
        // primary label pixels; the old rectangle over the shelf had zero.
        open.scrollComposeInMainList(minimumStableMillis = 350L, gutterOnly = true)
        val press = open.prepareSeatedPaintedPress(allowStableNotice = true) { image ->
            val w = image.width
            val h = image.height
            val rows = (h / 4 until h * 3 / 4).map { y ->
                (w / 10 until w * 9 / 10).count { x ->
                    val rgb = image.getRGB(x, y)
                    listOf(0, 8, 16).all { shift ->
                        kotlin.math.abs(((rgb shr shift) and 255) - ((0x879CF3 shr shift) and 255)) <= 8
                    }
                }
            }
            rows.count { it >= 2 } >= 7 && rows.sum() >= maxOf(24, w * h / 125) &&
                rows.none { it > w / 2 }
        }
        assertThat(open).hasText("Open collection")
        press()
        assertThat(page.locator("#flights-collection-screen #collection-tab-aircraft")).isVisible()
        page.waitForCondition { page.url().substringAfter('#').startsWith("/flights/collection") }
    }

    /** Test-only earned-tier presentation fixture derived from the genuine achievements API;
     * it is not a claim that one synthetic flight earned an Epic trophy on the server. */
    @Test
    @Tag("smoke")
    fun `aviation rarity vault opens collected airports regardless of achievement tier`() = withFailureArtifact {
        seedManualFlight("LO3902", "KRK", "SAB", "2025-06-14T08:15", "2025-06-14T10:45")
        page.route("**/api/v1/achievements") { route ->
            if (route.request().method() != "GET") { route.resume(); return@route }
            val response = route.fetch()
            check(response.ok())
            val payload = JsonParser.parseString(response.text()).asJsonObject
            val family = payload.getAsJsonArray("families").map { it.asJsonObject }.single { it.get("familyId").asString == "airport_atlas" }
            val tier = family.getAsJsonArray("tiers").map { it.asJsonObject }.single { it.get("tier").asString == "EPIC" }
            family.addProperty("resolved", true)
            family.addProperty("highest", "EPIC")
            family.addProperty("collected", tier.get("threshold").asInt)
            family.getAsJsonArray("tiers").map { it.asJsonObject }.forEach { level ->
                level.addProperty("unlocked", level.get("threshold").asInt <= tier.get("threshold").asInt)
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(payload.toString()))
        }
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#achievements-page #achievements-tp").waitFor()
        val toggle = page.locator("#achievement-vault-toggle")
        toggle.clickComposeInMainList(minimumStableMillis = 350L)
        val airportVault = page.locator("#rarity-vault #vault-domain-airports #vault-entry-airport_atlas")
        assertThat(airportVault).isVisible()
        assertThat(airportVault).hasAttribute("role", "button")
        captureResponsiveEvidence("aviation-vault-fixture-wide", "aviation-vault-fixture-phone", airportVault, phoneBottomInset = 92.0)
        airportVault.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#airport-collection-section")).isVisible()
        // The Epic achievement denotes 150 airports, not Epic rarity on every visited airport.
        val section = page.locator("#airport-collection-section")
        val directory = section.locator("[id^='airport-directory-row-']")
        val krk = directory.filter(Locator.FilterOptions().setHasText("KRK"))
        val sab = directory.filter(Locator.FilterOptions().setHasText("SAB"))
        krk.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(krk).hasCount(1)
        assertThat(sab).hasCount(1)
        assertThat(krk).containsText("✓")
        assertThat(sab).containsText("✓")
        assertThat(directory.filter(Locator.FilterOptions().setHasText("FRA"))).hasCount(0)
        assertThat(section.getByText("EPIC ×", Locator.GetByTextOptions().setExact(true))).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `world reveal fixture opens the actual airport profile on desktop`() =
        withFailureArtifact { exerciseRevealRoute(aircraft = false, phone = false) {
            captureEvidence("aviation-reveal-fixture-airport-wide", stable = true)
        } }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `world reveal fixture opens the actual airport profile on phone`() =
        withFailureArtifact { exerciseRevealRoute(aircraft = false, phone = true) {
            captureEvidence("aviation-reveal-fixture-airport-phone", stable = true)
        } }

    @Test
    @Tag("smoke")
    fun `world reveal fixture opens the actual aircraft passport on desktop`() =
        withFailureArtifact { exerciseRevealRoute(aircraft = true, phone = false) {
            captureEvidence("aviation-reveal-fixture-fleet-wide", stable = true)
        } }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `world reveal fixture opens the actual aircraft passport on phone`() =
        withFailureArtifact { exerciseRevealRoute(aircraft = true, phone = true) {
            captureEvidence("aviation-reveal-fixture-fleet-phone", stable = true)
        } }

    /**
     * Real saved story and destination catalogue, synthetic reveal presentation fixture.
     * The manual importer cannot attach aircraft metadata. We replace only the response
     * highlight arrays for this UI contract test, not the actual persistence result,
     * and make no claim that the backend generated these new awards.
     */
    private fun exerciseRevealRoute(aircraft: Boolean, phone: Boolean, capture: () -> Unit) {
        if (phone) page.setViewportSize(390, 844) else page.setViewportSize(1440, 1000)
        seedManualFlight("WM401", "KRK", "SAB", "2020-05-01T08:00", "2020-05-01T12:15")
        val response = httpClient.send(
            backendRequest("/api/v1/dashboard/rarest-finds").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(response.statusCode() == 200)
        val sab = JsonParser.parseString(response.body()).asJsonObject.getAsJsonArray("items")
            .map { it.asJsonObject }.single { it.get("airportCode")?.takeUnless { value -> value.isJsonNull }?.asString == "SAB" }
        val airportId = sab.get("geoEntityId").asString
        val airportName = sab.get("name").asString
        var committed = 0
        page.route("**/api/v1/stories/commit") { route ->
            if (route.request().method() != "POST") { route.resume(); return@route }
            val saved = route.fetch()
            check(saved.ok())
            val body = JsonParser.parseString(saved.text()).asJsonObject
            check(body.getAsJsonArray("createdVisitIds").size() == 1)
            check((body.getAsJsonArray("createdFlightIds")?.size() ?: 0) == 0)
            committed++
            val reveal = body.getAsJsonObject("reveal")
            reveal.addProperty("newlyUnlockedAirportsCount", 1)
            reveal.add("rareAirports", JsonArray().apply { add(JsonObject().apply {
                addProperty("geoEntityId", airportId)
                addProperty("iataCode", "SAB")
                addProperty("name", airportName)
                addProperty("countryName", "Netherlands")
                addProperty("rarityTier", "EPIC")
            }) })
            reveal.add("fleetHighlights", JsonArray().apply { add(JsonObject().apply {
                addProperty("typeCode", "B788")
                addProperty("label", "787-8")
                addProperty("rarityTier", "RARE")
                addProperty("flightsCount", 1)
                addProperty("isNewType", true)
            }) })
            route.fulfill(Route.FulfillOptions().setResponse(saved).setBody(body.toString()))
        }
        page.navigate("$webBaseUrl/#/story")
        page.locator("#story-transcript-input").waitFor()
        page.fillCompose("Your travel story", "I visited Siena in 1994 and flew KRK to FRA in 2019, separately.",
            testTagOverride = "story-transcript-input")
        page.locator("#story-reconstruct-btn").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val flight = page.locator("#story-toggle-flight-sf-1")
        val reviewFooter = page.locator("#story-review-footer")
        reviewFooter.waitFor()
        val footerInset = requireNotNull(page.viewportSize()).height -
            requireNotNull(reviewFooter.boundingBox()).y + 4.0
        flight.clickCompose(bottomInset = footerInset, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(flight).containsText("Restore")
        val save = page.locator("#story-save-btn")
        assertThat(save).isEnabled()
        save.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val modal = page.locator("#world-reveal-modal")
        modal.waitFor()
        check(committed == 1)
        val section = modal.locator(if (aircraft) "#world-reveal-fleet" else "#world-reveal-airports")
        val label = if (aircraft) "B788 · 787-8" else "SAB · $airportName"
        // The clickable Compose row merges its child text into the accessible
        // name; an exact descendant-text selector misses the visibly painted card.
        val target = section.locator(if (aircraft) "#world-reveal-aircraft-B788" else "#world-reveal-airport-$airportId")
        assertThat(target).hasCount(1)
        assertThat(target).hasAttribute("role", "button")
        // Pattern.quote emits Java-only \Q...\E; the Playwright browser uses a JS regex.
        // Require the exact accessible name with the literal String overload.
        assertThat(target).hasAccessibleName(label)
        val scroll = modal.locator("#world-reveal-content")
        val done = modal.locator("#world-reveal-close")
        fun framed(): Boolean {
            val t = section.boundingBox() ?: return false
            val c = scroll.boundingBox() ?: return false
            val f = done.boundingBox() ?: return false
            return t.y >= c.y && t.y + t.height <= minOf(c.y + c.height, f.y) - 2.0
        }
        for (step in 1..8) {
            if (framed()) break
            val t = requireNotNull(section.boundingBox())
            val c = requireNotNull(scroll.boundingBox())
            val f = requireNotNull(done.boundingBox())
            val center = (c.y + minOf(c.y + c.height, f.y)) / 2.0
            page.mouse().move(c.x + c.width / 2.0, center)
            page.mouse().wheel(0.0, t.y + t.height / 2.0 - center)
            runCatching { page.waitForCondition({ framed() }, Page.WaitForConditionOptions().setTimeout(1000.0)) }
        }
        check(framed())
        capture()
        check(framed())
        val targetFrame = requireNotNull(target.boundingBox())
        val contentFrame = requireNotNull(scroll.boundingBox())
        val doneFrame = requireNotNull(done.boundingBox())
        check(targetFrame.x >= contentFrame.x && targetFrame.x + targetFrame.width <= contentFrame.x + contentFrame.width &&
            targetFrame.y >= contentFrame.y && targetFrame.y + targetFrame.height <= doneFrame.y - 2.0)
        // The text is inside the real clickable card; send one physical pointer.
        // Do not call a general page scroller after validating the modal frame.
        page.mouse().click(targetFrame.x + targetFrame.width / 2.0, targetFrame.y + targetFrame.height / 2.0)
        val destination = if (aircraft) "#/flights/aircraft/B788" else "#/explore/$airportId"
        page.waitForCondition { page.url().endsWith(destination) }
        assertThat(modal).hasCount(0)
        if (aircraft) {
            assertThat(page.locator("#aircraft-passport-hero")).containsText("787-8")
        } else {
            // EntityCard is the actual online Explore route, not the Flights
            // airport-tool passport. Require the exact real catalogue name, not
            // merely a route/back shell that could be loading or not found.
            assertThat(page.locator("#entity-name")).hasText(airportName)
            assertThat(page.locator("#entity-not-found")).hasCount(0)
            assertThat(page.locator("#entity-back")).isVisible()
        }
        check(committed == 1)
    }

    private fun captureCollectionFrame(name: String, witness: Locator, wide: () -> Unit, phone: () -> Unit) {
        val starting = requireNotNull(page.viewportSize())
        try {
            for ((width, height) in listOf(1440 to 1000, 390 to 844)) {
                val suffix = if (width == 390) "phone" else "wide"
                val checkpoint = "$name-$suffix"
                if (!evidenceRequested(checkpoint)) continue
                page.setViewportSize(width, height)
                val list = page.locator("#main-scroll-list")
                page.waitForCondition {
                    val frame = list.boundingBox() ?: return@waitForCondition false
                    if (width == 390) frame.width <= 391.0 else frame.width > 390.0
                }
                val nav = page.locator("#main-bottom-navigation")
                val bottom = if (width == 390 && nav.count() == 1) {
                    nav.waitFor()
                    height - requireNotNull(nav.boundingBox()).y + 8.0
                } else 8.0
                witness.scrollComposeInMainList(browserBottomInset = bottom, minimumStableMillis = 350L)
                fun assertVisibleFrame() {
                    val frame = requireNotNull(witness.boundingBox())
                    val pane = requireNotNull(list.boundingBox())
                    check(frame.height > 0 && frame.width > 0 && frame.x >= pane.x - 1 &&
                        frame.x + frame.width <= pane.x + pane.width + 1 &&
                        frame.y >= maxOf(0.0, pane.y) &&
                        frame.y + frame.height <= minOf(height - bottom, pane.y + pane.height) + 1)
                }
                assertVisibleFrame()
                if (width == 390) phone() else wide()
                assertVisibleFrame()
            }
        } finally {
            page.setViewportSize(starting.width, starting.height)
            page.waitForCondition {
                val frame = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
                if (starting.width <= 390) frame.width <= 391.0 else frame.width > 390.0
            }
        }
    }
}

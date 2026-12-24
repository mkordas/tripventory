package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.regex.Pattern

// The same curated row gains an art-ready suffix when its miniature resolves.
private const val CURATED_COLOSSEUM_RESULT = ":is([id='explore-result-sight:colosseum'],[id^='explore-result-sight:colosseum-art-ready-'])"
private const val CURATED_MACHU_PICCHU_RESULT = ":is([id='explore-result-sight:machu-picchu'],[id^='explore-result-sight:machu-picchu-art-ready-'])"

@Order(1)
class OverviewWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `quick city check in saves one explicitly reviewed attraction`() = withFailureArtifact {
        verifyReviewedCityCheckIn { banner ->
            banner.scrollComposeInMainList()
            captureEvidence("manual-checkin-equivalent-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone quick city check in saves one explicitly reviewed attraction`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        verifyReviewedCityCheckIn { banner ->
            banner.scrollComposeInMainList(browserBottomInset = 10.0, minimumStableMillis = 300)
            captureEvidence("manual-checkin-equivalent-phone")
        }
    }

    private fun verifyReviewedCityCheckIn(capture: (Locator) -> Unit) {
        val lookup = httpClient.send(backendRequest("/api/v1/places?query=Siena&type=CITY").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, lookup.statusCode())
        val cityId = com.google.gson.JsonParser.parseString(lookup.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("name").asString == "Siena" }.get("geoEntityId").asString
        page.navigate("$webBaseUrl/#/explore/$cityId")
        assertThat(page.locator("#entity-name")).hasText("Siena")
        val writes = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().endsWith("/api/v1/visits")) writes += request.postData().orEmpty()
        }
        val equivalentResponse = page.waitForResponse({ response ->
            response.url().contains("/api/v1/places/city-equivalents") && response.url().contains(cityId)
        }) { page.locator("#entity-mark-visited").clickComposeInMainList() }
        assertTrue(equivalentResponse.ok())
        val equivalent = com.google.gson.JsonParser.parseString(equivalentResponse.text()).asJsonArray.single().asJsonObject
        assertEquals("717", equivalent.get("unescoRef").asString)
        val attractionId = equivalent.get("attractionGeoEntityId").asString
        val sheet = page.locator("#checkin-sheet")
        assertThat(sheet).containsText(equivalent.get("attractionName").asString)
        val toggle = sheet.locator("#city-equivalent-toggle-$cityId")
        toggle.clickComposeInMainList()
        assertThat(toggle).containsText("Show attraction")
        toggle.clickComposeInMainList()
        assertThat(toggle).containsText("Just the town")
        assertTrue(writes.isEmpty(), "Preview and opt-out changes must not save any visit")
        capture(sheet.locator("#city-equivalent-$cityId"))
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/visits") && it.request().method() == "POST" }) {
            sheet.locator("#checkin-confirm").clickComposeInMainList()
        }
        assertTrue(response.ok(), "Visit create failed: ${response.status()} ${response.text()}")
        val body = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
        assertEquals(attractionId, body.get("geoEntityId").asString)
        assertEquals("UNKNOWN", body.get("precision").asString)
        page.getByText("Marked as visited").waitFor()
        assertEquals(1, writes.size, "One exact attraction visit, never a second explicit city visit")
    }

    private fun openSightLinks(id: String, tag: String, label: String, inset: Double) {
        page.navigate("$webBaseUrl/#/explore/$id")
        val links = page.locator("#$tag")
        assertThat(links).containsText(label)
        links.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
    }

    private fun followSightLink(tag: String, label: String, id: String, inset: Double) {
        page.locator("#$tag").getByText(label, Locator.GetByTextOptions().setExact(true))
            .clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        page.waitForCondition { page.url().contains("#/explore/$id") }
        assertThat(page.locator("#entity-name")).hasText(label)
    }

    @Test
    @Tag("smoke")
    fun `sight links open independent visitor cards on wide`() = withFailureArtifact {
        val inset = 32.0
        openSightLinks("22f15065-3bc4-97bd-2b76-040f298ada45", "entity-children", "Upper Antelope Canyon", inset)
        captureEvidence("sight-parts-wide")
        assertThat(page.locator("#entity-hero-score")).hasCount(0)
        page.locator("#entity-mark-visited").clickCompose(bottomInset = inset)
        assertThat(page.locator("#entity-visit-choice")).containsText("Lower Antelope Canyon")
        followSightLink("entity-visit-parts", "Upper Antelope Canyon", "77331bbe-47d2-a72f-362f-925a2e4af3d1", inset)
        assertThat(page.locator("#entity-hero-score")).containsText("9.3")
        val sibling = page.locator("#entity-related-sights")
        assertThat(sibling).containsText("Lower Antelope Canyon")
        sibling.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        captureEvidence("sight-sibling-wide")
        followSightLink("entity-related-sights", "Lower Antelope Canyon", "27efa3fa-b0fb-229e-efaa-4f854e54770b", inset)
        assertThat(page.locator("#entity-hero-score")).hasCount(0)
        assertThat(page.locator("#entity-parents")).containsText("Antelope Canyon")
        openSightLinks("e449ff28-babc-b6e6-c98b-e74fa75afa26", "entity-related-sights", "Jungfrau", inset)
        captureEvidence("sight-summit-wide")
        followSightLink("entity-related-sights", "Jungfrau", "d990a8b4-894d-5b38-4fec-9b49dd6c3c81", inset)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `sight links open independent visitor cards on phone`() = withFailureArtifact {
        val inset = 104.0
        openSightLinks("22f15065-3bc4-97bd-2b76-040f298ada45", "entity-children", "Upper Antelope Canyon", inset)
        captureEvidence("sight-parts-phone")
        followSightLink("entity-children", "Upper Antelope Canyon", "77331bbe-47d2-a72f-362f-925a2e4af3d1", inset)
        val sibling = page.locator("#entity-related-sights")
        assertThat(sibling).containsText("Lower Antelope Canyon")
        sibling.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        captureEvidence("sight-sibling-phone")
        followSightLink("entity-related-sights", "Lower Antelope Canyon", "27efa3fa-b0fb-229e-efaa-4f854e54770b", inset)
        assertThat(page.locator("#entity-parents")).containsText("Antelope Canyon")
        openSightLinks("e449ff28-babc-b6e6-c98b-e74fa75afa26", "entity-related-sights", "Jungfrau", inset)
        captureEvidence("sight-summit-phone")
        followSightLink("entity-related-sights", "Jungfrau", "d990a8b4-894d-5b38-4fec-9b49dd6c3c81", inset)
    }

    @Test
    @Tag("mobile")
    fun `airport collections collapse and restore without a permanent filter panel`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate(webBaseUrl)
        val hide = page.locator("#overview-hide-world-sets")
        hide.waitFor()
        assertEquals(0, page.locator("#overview-toggle-world-sets").count())
        hide.clickComposeInMainList()
        val restore = page.locator("#overview-restore-world-sets")
        restore.waitFor()
        page.locator("#overview-band-world-sets").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        restore.clickComposeInMainList()
        hide.waitFor()
        page.locator("#overview-section-switches").clickComposeInMainList()
        page.locator("#overview-toggle-world-sets").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `unlocked World Icons trophy displays named loaded miniatures after filtering`() = withFailureArtifact {
        page.route(Pattern.compile("""/api/v1/achievements$""")) { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                .setContentType("application/json")
                .setBody("""
                    {"families":[{
                      "familyId":"world_icons","titleKey":"achievement.family.world_icons.title",
                      "setId":"world_icons","resolved":true,"collected":2,"total":3,"highest":"RARE",
                      "tiers":[
                        {"tier":"RARE","threshold":2,"unlocked":true,"evidenceArt":[
                          {"id":"fixture-eiffel","name":"Eiffel Tower","artKey":"sight-eiffel-tower","categoryCode":"LANDMARK"},
                          {"id":"fixture-matterhorn","name":"Matterhorn","artKey":"sight-matterhorn","categoryCode":"MOUNTAIN"}
                        ]},
                        {"tier":"EPIC","threshold":3,"unlocked":false,"evidenceArt":[
                          {"id":"fixture-locked","name":"Eiffel Tower","artKey":"sight-eiffel-tower","categoryCode":"LANDMARK"}
                        ]}
                      ]
                    }]}
                """.trimIndent()))
        }
        page.navigate("$webBaseUrl/#/achievements")
        val trophy = page.locator("#trophy-world_icons-rare")
        val locked = page.locator("#trophy-world_icons-epic")
        val family = page.locator("#trophy-family-world_icons")
        trophy.waitFor()
        assertThat(family.locator("#trophy-world_icons-rare")).hasCount(1)
        assertThat(locked).hasCount(0)
        trophy.locator("#trophy-art-world_icons").waitFor()
        val openTrophy = trophy.locator("#trophy-open-world_icons-rare")
        assertThat(openTrophy).hasAttribute("role", "button")
        openTrophy.clickComposeInMainList(minimumStableMillis = 350L)
        val dialog = page.locator("#trophy-detail-dialog")
        assertThat(dialog).isVisible()
        assertThat(dialog.locator("#trophy-detail-title")).containsText("World icons")
        val milestones = dialog.locator("#trophy-detail-milestones")
        assertThat(milestones).isVisible()
        val earnedMilestone = milestones.locator("#trophy-detail-milestone-rare-earned")
        val lockedMilestone = milestones.locator("#trophy-detail-milestone-epic-locked")
        assertThat(earnedMilestone).containsText("Rare")
        assertThat(earnedMilestone).containsText("2")
        assertThat(lockedMilestone).containsText("Epic")
        assertThat(lockedMilestone).containsText("3")
        dialog.locator("#trophy-detail-close").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertEquals(0, trophy.locator("[id^='trophy-progress-']").count())
        assertEquals(0, page.locator("#cabinet-filter-rare").count(), "Rarity belongs in the secondary disclosure")
        page.locator("#cabinet-filter-in_progress").clickComposeInMainList()
        locked.waitFor()
        locked.locator("#trophy-art-world_icons").waitFor()
        locked.locator("#trophy-progress-world_icons-epic").waitFor()
        assertThat(locked).containsText("2 / 3")
        assertEquals(0, locked.locator("[id^='trophy-member-art-']").count(), "A locked trophy must not show a collected strip")
        trophy.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#cabinet-filter-earned").clickComposeInMainList()
        trophy.waitFor()
        locked.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#cabinet-filter-all").clickComposeInMainList()
        assertThat(locked).hasCount(0)
        page.locator("#cabinet-rarity-toggle").clickComposeInMainList()
        val rare = page.locator("#cabinet-filter-rare")
        rare.clickComposeInMainList()
        locked.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val strip = trophy.locator("#trophy-member-art-world_icons-rare")
        fun assertTrophyArtworkVisible() {
            val art = listOf("eiffel" to "Eiffel Tower", "matterhorn" to "Matterhorn").map { (key, name) ->
                strip.locator("#trophy-evidence-art-fixture-$key-inked").also {
                    it.waitFor()
                    assertEquals("Collected place: $name", it.getAttribute("aria-label"))
                }
            }
            // The redesigned tile displays earned/total tiers, not a textual rarity
            // pill. Verify the actual tier and unlocked fixture via its accessible
            // action, numeric progress, earned milestone and named collected art.
            assertThat(trophy.locator("#trophy-tier-count-world_icons")).hasText("1/2")
            assertThat(trophy.locator("#trophy-open-world_icons-rare"))
                .hasAttribute("aria-label", "World icons · Rare")
            assertThat(trophy.locator("#trophy-progress-world_icons-rare")).hasCount(0)
            val viewport = checkNotNull(page.viewportSize())
            // setViewportSize updates Playwright immediately, but the Compose canvas/semantics
            // grid still has to reflow. Await the actual horizontal bounds before scrolling.
            page.waitForCondition {
                trophy.boundingBox()?.let { box ->
                    box.width > 0 && box.x >= 0 && box.x + box.width <= viewport.width
                } == true
            }
            trophy.scrollComposeIntoView(bottomInset = 110.0)
            page.waitForCondition {
                trophy.boundingBox()?.let { box ->
                    box.x >= 0 && box.y >= 0 && box.x + box.width <= viewport.width &&
                        box.y + box.height <= viewport.height - 110.0
                } == true
            }
            val bounds = checkNotNull(trophy.boundingBox())
            assertTrue(bounds.x >= 0 && bounds.y >= 0 && bounds.x + bounds.width <= viewport.width &&
                bounds.y + bounds.height <= viewport.height - 110.0,
                "The entire trophy must be above the bottom navigation before capture: $bounds, $viewport")
            for (miniature in art) {
                val image = checkNotNull(miniature.boundingBox())
                assertTrue(image.width > 0 && image.height > 0 &&
                    image.x >= bounds.x && image.x + image.width <= bounds.x + bounds.width &&
                    image.y >= bounds.y && image.y + image.height <= bounds.y + bounds.height,
                    "Loaded artwork must fit inside the actual trophy card")
            }
        }
        assertTrophyArtworkVisible()
        captureEvidence("trophy-unlocked-art-wide-dark", stable = true)
        page.setViewportSize(390, 844)
        assertTrophyArtworkVisible()
        captureEvidence("trophy-unlocked-art-phone-dark", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `Polish mobile and desktop collections have readable copy and unobstructed controls`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Twoje podróże w liczbach", Page.GetByTextOptions().setExact(true)).waitFor()
        val dock = page.locator("#global-action-dock")
        val list = page.locator("#main-scroll-list")
        val capture = page.locator("#global-quick-capture")
        dock.waitFor()
        page.waitForCondition {
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val action = capture.boundingBox() ?: return@waitForCondition false
            viewport.y + viewport.height <= action.y - 7.0 &&
                action.width in 48.0..64.0 && action.height in 48.0..64.0
        }
        val eraEnd = page.locator("#overview-era-all-time")
        val eraHint = page.locator("#overview-era-hint")
        eraEnd.waitFor()
        eraHint.waitFor()
        page.waitForCondition {
            val end = eraEnd.boundingBox() ?: return@waitForCondition false
            val hint = eraHint.boundingBox() ?: return@waitForCondition false
            end.height <= 36.0 && end.width >= 80.0 && hint.y >= end.y + end.height - 1.0 && hint.height <= 60.0
        }
        captureEvidence("overview-polish-phone")
        page.locator("#navigation-explore").clickCompose()
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()
        page.getByLabel("Szukaj atrakcji i miejsc UNESCO").waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("explore-polish-phone")
        page.locator("#explore-tab-collections").clickCompose()
        page.getByLabel("Szukaj krajów, miast, atrakcji lub lotnisk").waitFor()
        page.getByText("Kolekcje świata", Page.GetByTextOptions().setExact(true)).waitFor()
        val unesco = page.locator("#world-set-unesco-heritage")
        val description = page.locator("#world-set-description-unesco-heritage")
        description.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        assertTrue(description.innerText().contains("kulturowe, przyrodnicze i mieszane"))
        page.setViewportSize(1440, 1000)
        page.waitForCondition {
            val box = unesco.boundingBox() ?: return@waitForCondition false
            box.width >= 900.0
        }
        val cultural = page.locator("#unesco-filter-cultural")
        val natural = page.locator("#unesco-filter-natural")
        assertEquals(0, cultural.count(), "UNESCO breakdown is collapsed by default")
        page.locator("#world-set-toggle-unesco-heritage").clickComposeInMainList()
        page.waitForCondition {
            val first = cultural.boundingBox() ?: return@waitForCondition false
            val second = natural.boundingBox() ?: return@waitForCondition false
            kotlin.math.abs(first.y - second.y) <= 2.0 && first.x < second.x
        }
        captureEvidence("explore-polish-wide")

        // Seed a real collected country; the suggestions remain read-only until confirmed.
        enableManualCountryMarking()
        val client = httpClient
        val countries = client.send(
            backendRequest("/api/v1/countries")
                .timeout(Duration.ofSeconds(10)).header("Accept-Language", "pl").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, countries.statusCode(), countries.body())
        val italy = page.evaluate("raw => JSON.parse(raw).countries.find(c => c.isoAlpha2 === 'IT').geoEntityId", countries.body()) as String
        val visit = client.send(
            backendRequest("/api/v1/visits")
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$italy","precision":"UNKNOWN"}""")).build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(201, visit.statusCode(), visit.body())
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/explore/$italy")
        val rarityDetails = page.locator("#entity-rarity-details")
        rarityDetails.waitFor()
        val because = page.locator("#entity-because")
        assertEquals(0, because.count(), "Rarity explanation is collapsed by default in Polish too")
        rarityDetails.clickComposeInMainList()
        because.waitFor()
        assertTrue(because.innerText().contains("szacunek katalogowy"))
        assertTrue(!because.innerText().contains("leisure visitors"))
        rarityDetails.clickComposeInMainList()
        because.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#memory-hunt-start").clickComposeInMainList()
        val mark = page.locator("[id^='memory-hunt-mark-']").first()
        mark.waitFor()
        mark.scrollComposeIntoView()
        assertTrue(page.locator("#memory-hunt-category").count() <= page.locator("#memory-hunt-name").count(),
            "Show at most one contextual category per suggestion")
        captureEvidence("memory-hunt-polish-phone")
    }

    @Test
    @Tag("smoke")
    fun `rarest finds use actual lifetime visits and preserve overview history navigation`() = withFailureArtifact {
        // The minimal local profile seeds all ISO countries, but only KRK/FRA/CDG airports.
        // Resolve canonical IDs from the real country catalogue; do not assume optional demo airport imports.
        enableManualCountryMarking()
        val client = httpClient
        val countries = client.send(
            backendRequest("/api/v1/countries")
                .timeout(Duration.ofSeconds(10)).header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, countries.statusCode(), countries.body())
        val countryIds = page.evaluate(
            """raw => JSON.parse(raw).countries.filter(c => ['NR','TV','KI'].includes(c.isoAlpha2))
                .map(c => c.geoEntityId)""", countries.body()
        ) as List<*>
        assertEquals(3, countryIds.size, "The local ISO catalogue must include Nauru, Tuvalu and Kiribati")
        countryIds.forEach { id ->
            val body = """{"geoEntityId":"$id","precision":"UNKNOWN"}"""
            val visit = client.send(
                backendRequest("/api/v1/visits")
                    .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(201, visit.statusCode(), visit.body())
        }
        val shelf = client.send(
            backendRequest("/api/v1/dashboard/rarest-finds")
                .timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, shelf.statusCode(), shelf.body())
        val expectedIds = page.evaluate("raw => JSON.parse(raw).items.map(x => x.geoEntityId)", shelf.body()) as List<*>
        assertEquals(countryIds.toSet(), expectedIds.toSet(), shelf.body())
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        page.locator("#overview-worldmark").waitFor()
        val sightsAction = page.locator("#home-sights-browse-all")
        sightsAction.waitFor()
        assertTrue(checkNotNull(sightsAction.boundingBox()).width <= 401.0, "Sights action must stay compact on desktop")
        val worldmark = page.locator("#overview-worldmark")
        val wideWidth = checkNotNull(worldmark.boundingBox()).width
        captureEvidence("atlas-header-wide-dark")
        page.setViewportSize(390, 844)
        page.waitForCondition {
            val box = worldmark.boundingBox()
            box != null && box.width < wideWidth - 1.0 && box.x >= 0.0 && box.x + box.width <= 390.0
        }
        captureEvidence("atlas-header-phone-dark")
        page.setViewportSize(1440, 1000)
        // The semantic node survives resizing. Wait for its wide layout rather than clicking stale mobile coordinates.
        page.waitForCondition {
            val box = worldmark.boundingBox()
            box != null && kotlin.math.abs(box.width - wideWidth) <= 2.0 &&
                box.x >= 0.0 && box.x + box.width <= 1440.0 && box.y >= 0.0 && box.y + box.height <= 1000.0
        }
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        val worldmarkBounds = checkNotNull(worldmark.boundingBox())
        page.mouse().click(worldmarkBounds.x + worldmarkBounds.width / 2.0, worldmarkBounds.y + worldmarkBounds.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/achievements?wrapped=worldmark") }
        page.goBack()
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.getByText("Your travel in numbers").waitFor()
        val rows = page.locator("[id^='overview-rarest-find-']")
        val first = rows.first()
        val band = page.locator("#overview-band-rarity-vault")
        val list = page.locator("#main-scroll-list")
        fun revealShelf() {
            list.waitFor()
            // The central map consumes wheel events. Scroll the outer list gutter, not the map or the DOM overlay.
            fun shelfInViewport(): Boolean {
                if (band.count() == 0 || first.count() == 0) return false
                val viewport = list.boundingBox() ?: return false
                val section = band.boundingBox() ?: return false
                val row = first.boundingBox() ?: return false
                val bottom = viewport.y + viewport.height
                return row.y >= viewport.y && row.y + row.height <= bottom &&
                    (section.height > viewport.height || (section.y >= viewport.y && section.y + section.height <= bottom))
            }
            fun shelfSettled(): Boolean {
                if (!shelfInViewport()) return false
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                return shelfInViewport()
            }
            for (step in 1..35) {
                val viewport = checkNotNull(list.boundingBox()) { "Overview list is not laid out" }
                page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
                page.mouse().wheel(0.0, 800.0)
                val revealed = runCatching {
                    page.waitForCondition({ shelfInViewport() }, Page.WaitForConditionOptions().setTimeout(1000.0))
                }.isSuccess
                if (revealed && shelfSettled()) return
            }
            assertTrue(shelfSettled(), "Rarest finds must be in the actual Overview viewport before clicking or capturing evidence")
        }
        revealShelf()
        val ids = rows.evaluateAll("nodes => nodes.map(n => n.id.slice('overview-rarest-find-'.length))") as List<*>
        assertEquals(expectedIds, ids, "All three lifetime finds must be rendered in server rank order")
        val id = checkNotNull(first.getAttribute("id")).removePrefix("overview-rarest-find-")
        val wideCards = (0 until rows.count()).map { checkNotNull(rows.nth(it).boundingBox()) }
        assertEquals(3, wideCards.size)
        assertTrue(wideCards.all { kotlin.math.abs(it.y - wideCards.first().y) <= 1.0 }, "Desktop trophies must share a row")
        assertTrue(wideCards.all { kotlin.math.abs(it.height - wideCards.first().height) <= 1.0 }, "Desktop trophies must have equal heights")
        captureEvidence("rarest-finds-wide-dark")
        // Coordinates have been verified in the viewport. A forced locator click would implicitly
        // scroll the accessibility overlay without scrolling the Compose canvas.
        val firstBounds = checkNotNull(first.boundingBox())
        page.mouse().click(firstBounds.x + firstBounds.width / 2.0, firstBounds.y + firstBounds.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        page.locator("#entity-back").waitFor()
        page.goBack()
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.locator("#entity-back").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        revealShelf()
        assertEquals(expectedIds, rows.evaluateAll("nodes => nodes.map(n => n.id.slice('overview-rarest-find-'.length))"))
        page.goForward()
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-back"))
            .hasText("Overview")
        page.locator("#entity-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.locator("#entity-back").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.setViewportSize(390, 844)
        // Do not scroll the desktop list's retained accessibility coordinates during resize.
        // Wait for the actual narrow-layout dock outside the scroll viewport first.
        val capture = page.locator("#global-action-dock #global-quick-capture")
        page.waitForCondition {
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val fab = capture.boundingBox() ?: return@waitForCondition false
            viewport.width in 1.0..390.0 && viewport.y + viewport.height <= fab.y - 7.0
        }
        revealShelf()
        // A partially clipped Compose semantics node can report only its visible rectangle.
        // The artwork is 64 dp with 12 dp padding on each side, so a phone trophy
        // cannot genuinely be fully visible with a height below 88 px in this fixture.
        // Send a real canvas wheel gesture after the responsive layout is confirmed.
        val phoneViewport = checkNotNull(list.boundingBox())
        page.mouse().move(phoneViewport.x + 8.0, phoneViewport.y + phoneViewport.height / 2.0)
        page.mouse().wheel(0.0, phoneViewport.height * 0.6)
        fun lastTrophyEntirelyVisible(): Boolean {
            val viewport = list.boundingBox() ?: return false
            val fab = capture.boundingBox() ?: return false
            val last = rows.last().boundingBox() ?: return false
            return last.height >= 87.0 && last.y >= viewport.y &&
                last.y + last.height <= minOf(viewport.y + viewport.height, fab.y - 8.0)
        }
        val dockInset = requireNotNull(page.viewportSize()).height - checkNotNull(capture.boundingBox()).y + 8.0
        rows.last().scrollComposeInMainList(verticalInset = 12.0, browserBottomInset = dockInset, minimumStableMillis = 350L, minimumTargetHeight = 87.0)
        page.waitForCondition { lastTrophyEntirelyVisible() }
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        assertTrue(lastTrophyEntirelyVisible(), "The whole last trophy must settle above the mobile dock")
        val phoneCards = (0 until rows.count()).map { checkNotNull(rows.nth(it).boundingBox()) }
        assertEquals(3, phoneCards.size)
        assertTrue(phoneCards.all { kotlin.math.abs(it.x - phoneCards.first().x) <= 1.0 && it.width >= 300.0 }, "Phone trophies must occupy a full-width column")
        assertTrue(phoneCards.zipWithNext().all { (above, below) -> below.y >= above.y + above.height - 1.0 }, "Phone trophies must not overlap")
        val fabBounds = checkNotNull(capture.boundingBox())
        val viewportBounds = checkNotNull(list.boundingBox())
        val lastCard = phoneCards.last()
        assertTrue(lastCard.y >= viewportBounds.y && lastCard.y + lastCard.height <= viewportBounds.y + viewportBounds.height,
            "The last trophy must be fully visible after scrolling")
        assertTrue(lastCard.y + lastCard.height <= fabBounds.y - 8.0,
            "The last trophy must clear the floating capture action by at least 8 px")
        captureEvidence("rarest-finds-phone-dark")
    }

    @Test
    @Tag("smoke")
    fun `overview shows partial air time for flights with and without times`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-02", "2020-05-02", timePrecision = "DATE_ONLY")

        page.navigate("$webBaseUrl/#/overview")
        val tile = page.locator("#overview-stats-air-time")
        tile.scrollComposeIntoView()
        assertThat(tile.getByText(Pattern.compile("^At least .+"))).isVisible()
        assertThat(tile.getByText("Flights without times: 1", Locator.GetByTextOptions().setExact(true))).isVisible()
        captureResponsiveEvidence("overview-air-time-partial-wide", "overview-air-time-partial-phone", tile)
    }

    @Test
    @Tag("smoke")
    fun `overview is the default screen and each section keeps its address after a refresh`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        dismissFirstAtlasForEmptyAccount()
        page.getByText("Your travel in numbers").waitFor()
        page.waitForCondition { page.url().endsWith("#/overview") }
        // WebE2ESupport deliberately starts with a light system preference.
        assertDarkCanvas()
        captureEvidence("dark-only-overview-wide")
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        page.setViewportSize(390, 844)
        page.getByText("Your travel in numbers").waitFor()
        assertDarkCanvas()
        page.getByText("Awards", Page.GetByTextOptions().setExact(true)).waitFor()
        captureEvidence("dark-only-overview-phone")
        page.setViewportSize(1440, 1000)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.LIGHT))

        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.waitForCondition { page.url().endsWith("#/trips") }
        page.reload()
        page.locator("#road-trip-city-search").waitFor()

        page.navigate("$webBaseUrl/#/places/visits")
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.waitForCondition { page.url().endsWith("#/explore/visits") }
        page.reload()
        page.locator("#visit-place-search").waitFor()
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertTrue(page.url().endsWith("#/explore/visits"), page.url())
        if (evidenceRequested("visits-wide") || evidenceRequested("visits-phone")) {
            page.locator("#visit-empty-hero").waitFor()
        }
        captureResponsiveEvidence("visits-wide", "visits-phone", page.locator("#visit-place-search"))

        // Screenshot review temporarily changes the responsive layout and may
        // scroll the content. Reacquire the tab inside the actual main list.
        assertTrue(page.url().endsWith("#/explore/visits"), page.url())
        page.locator("#explore-tab-map").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("#explore-place-list").waitFor()
        page.locator("#explore-toggle-map").waitFor()
        page.locator("#explore-omni-search").waitFor()
        page.getByLabel("Search sights and UNESCO places").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()
        captureResponsiveEvidence("explore-wide", "explore-phone", page.locator("#explore-tab-map"))

        // The layout can wrap the tool bar without changing the route. The
        // main-list click helper waits for stable canvas bounds after resize.
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("everywhere")
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-sight-map").waitFor()

        val firstRow = page.locator("[id^=explore-result-]").first()
        firstRow.clickCompose()
        page.waitForCondition { page.locator("[id^=explore-result-][aria-selected=true]").count() >= 1 }
        page.locator("[id^=explore-result-][aria-selected=true]").first().clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("[id^=explore-result-][aria-selected=true]").waitFor()

        page.locator("#explore-tab-collections").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/collections") }
        page.locator("#explore-omni-search").waitFor()
        page.getByText("Filter by rarity", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#explore-world-collections-title").waitFor()
    }

    private fun assertDarkCanvas() {
        val image = javax.imageio.ImageIO.read(page.screenshot().inputStream())
        // The HTML startup background alone is insufficient: require the actual Compose card too.
        val background = 0x101522
        val card = 0x202A3C
        var matching = 0
        var cardMatching = 0
        var sampled = 0
        for (y in 0 until image.height step 4) {
            for (x in 0 until image.width step 4) {
                when (image.getRGB(x, y) and 0xFFFFFF) {
                    background -> matching++
                    card -> cardMatching++
                }
                sampled++
            }
        }
        assertTrue(matching > sampled / 100, "Expected the dark app canvas independently of system preference")
        assertTrue(cardMatching > sampled / 100, "Expected the rendered dark Overview card, not only the HTML background")
    }

    @Test
    fun `overview shows travel figures for all time and narrows them to a chosen year`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        page.getByText("All time", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("Time in the air").waitFor()
        page.getByText("Airlines", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("2020", Page.GetByTextOptions().setExact(true)).first().clickCompose()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
        page.getByText("Flights by month · 2020").waitFor()
    }

    @Test
    fun `overview figures follow completed flights and chart them by month`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-overview").clickCompose()
        page.getByText("Your travel in numbers").waitFor()

        page.locator("#navigation-flights").clickCompose()
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("Flight TV1001 added to your travel log").waitFor()

        // Complete the flight and verify flown distance updates in Overview
        page.locator("#navigation-overview").clickCompose()
        page.locator("#navigation-flights").clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Enter actual flight details")).clickCompose()
        page.fillCompose("Local departure (YYYY-MM-DDTHH:MM:SS)", "2027-06-15T06:35:00")
        page.fillCompose("Actual departure UTC offset", "+02:00")
        page.fillCompose("Local arrival (YYYY-MM-DDTHH:MM:SS)", "2027-06-15T08:10:00")
        page.fillCompose("Actual arrival UTC offset", "+02:00")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save as completed")).clickCompose()
        page.getByText("Flight correction saved").waitFor()
        // The flight detail summary labels the corrected values with their source.
        page.getByText("Source: Your correction").first().waitFor()

        page.locator("#navigation-overview").clickCompose()
        page.getByText("Flights flown", Page.GetByTextOptions().setExact(true)).first().waitFor()


        // The figures, the all-years month chart and the extra tiles live in the one travel card; the old recap is gone.
        page.getByText("Flights by month · all years").waitFor()
        page.getByText("Longest flight", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.getByText("Yearly travel recap", Page.GetByTextOptions().setExact(false)).count())
        assertEquals(0, page.getByText("Optional · Separate from air distance").count())
    }

    @Test
    @Tag("smoke")
    @Tag("cross-browser")
    fun `overview dashboard loads live summary without errors`() = withFailureArtifact {
        var catalogueRequests = 0
        var catalogueResponses = 0
        page.onRequest { request ->
            if (request.method() == "GET" && request.url().endsWith("/api/v1/sights/top-1000")) catalogueRequests++
        }
        page.onResponse { response ->
            if (response.ok() && response.request().method() == "GET" && response.url().endsWith("/api/v1/sights/top-1000")) {
                catalogueResponses++
            }
        }
        page.navigate(webBaseUrl)
        page.locator("#first-atlas-entry").waitFor()
        dismissFirstAtlasForEmptyAccount()
        page.getByText("Your travel in numbers").waitFor()
        page.waitForCondition { catalogueResponses > 0 }
        page.locator("#home-sights-browse-all").waitFor()
        assertEquals(1, catalogueRequests, "Overview should fetch the catalogue once, not once per consumer")
    }

    @Test
    @Tag("smoke")
    fun `full browser storage shows a dismissible warning that clears when the copy saves`() = withFailureArtifact {
        page.addInitScript(
            """
            window.rejectOfflineOverviewSave = true;
            // The offline cache lives in IndexedDB, so a full browser is simulated on IDBObjectStore.put.
            const originalPut = IDBObjectStore.prototype.put;
            IDBObjectStore.prototype.put = function (value, key) {
                if (window.rejectOfflineOverviewSave && String(key).startsWith("tripventory.store.cache.local.overview_stats_")) {
                    throw new DOMException("Test storage quota exceeded", "QuotaExceededError");
                }
                return originalPut.apply(this, arguments);
            };
            """.trimIndent()
        )
        page.navigate(webBaseUrl)
        dismissFirstAtlasForEmptyAccount()
        val warning = page.getByText("Offline copy not updated: device storage is full.")
        val hidden = Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        val exact = Page.GetByTextOptions().setExact(true)

        warning.waitFor()
        page.getByText("Dismiss", exact).clickCompose()
        warning.waitFor(hidden)

        fun reopenOverview() {
            page.locator("#navigation-road_trips").clickCompose()
            page.locator("#road-trip-city-search").waitFor()
            page.locator("#navigation-overview").clickCompose()
        }

        reopenOverview()
        warning.waitFor()
        page.evaluate("window.rejectOfflineOverviewSave = false")
        reopenOverview()
        warning.waitFor(hidden)
    }

    @Test
    @Tag("smoke")
    fun `real dark Atlas cluster displays a partial progress ring after one visit`() = withFailureArtifact {
        resetDemoTravelData()
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore/map")
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        assertThat(page.locator("#explore-place-list $CURATED_COLOSSEUM_RESULT")).isVisible()
        // The precise Amphitheatre point and UNESCO result are distinct; this scenario
        // needs the visit-capable catalogue result and its real detail navigation ID.
        val catalogueRow = page.locator("#explore-place-list [id^='explore-result-']:not($CURATED_COLOSSEUM_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(catalogueRow).hasCount(1)
        assertThat(catalogueRow).containsText("UNESCO")
        // The map and counter had already updated in the regression, while stale
        // unfiltered rows remained on screen. Require exactly the two matching rows.
        assertThat(page.locator("#explore-place-list [id^='explore-result-']")).hasCount(2)
        captureEvidence("explore-colosseum-search-wide")
        val open = catalogueRow.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-"))
        open.clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val visit = page.locator("#entity-mark-visited")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(visit).isEnabled()
        visit.clickCompose()
        page.locator("#checkin-sheet").waitFor()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()

        page.navigate("$webBaseUrl/#/explore/map")
        val results = page.locator("#explore-place-list [id^='explore-result-']")
        results.first().waitFor()
        // The Atlas intentionally preserves the Colosseum query on return from its detail.
        // Reset view only re-frames current filters; clear search explicitly to let places cluster.
        val clearSearch = page.locator("#explore-search-clear")
        if (clearSearch.isVisible) {
            clearSearch.clickComposeInMainList()
            clearSearch.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        }
        page.waitForCondition { results.count() > 1 }
        val filters = page.locator("#explore-filter-toggle")
        filters.clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        page.fillCompose("Find an option", "Italy", testTagOverride = "explore-facet-search")
        page.locator("#explore-filter-country-ITA").clickComposeInMainList()
        page.locator("#explore-facet-done").clickComposeInMainList()
        filters.clickComposeInMainList()
        page.locator("#explore-map-reset").clickComposeInMainList()
        val partial = page.locator("[id^='explore-map-node-c:']").and(
            // Returning from detail can keep the Colosseum cluster selected.
            page.getByLabel(Pattern.compile("^Cluster of (?:[2-9]|[1-9][0-9]+) places(?: including .+)?, 1 visited, [0-9]+ wanted(?:, selected)?$")),
        ).first()
        partial.waitFor()
        page.locator("#explore-sight-map").scrollComposeIntoView()
        val pin = checkNotNull(partial.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        assertTrue(pin.x >= 0 && pin.y >= 0 && pin.x + pin.width <= viewport.width &&
            pin.y + pin.height <= viewport.height, "The partial cluster must be inside the actual captured viewport")
        captureEvidence("atlas-partial-cluster-wide-dark")
    }

    @Test
    @Tag("smoke")
    fun `collected world map category emblem responds outside the old nine dp hit area`() = withFailureArtifact {
        resetDemoTravelData()
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Stonehenge")
        val row = page.locator("#explore-place-list [id^='explore-result-']")
            .filter(Locator.FilterOptions().setHasText("Stonehenge")).first()
        row.waitFor()
        val id = checkNotNull(row.getAttribute("id")).removePrefix("explore-result-").take(36)
        row.locator("#explore-place-open-$id").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val visit = page.locator("#entity-mark-visited")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(visit).isEnabled()
        visit.clickCompose()
        page.locator("#checkin-sheet").waitFor()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        page.locator("#navigation-overview").clickCompose()

        val landmarks = page.getByLabel("Collected landmarks", Page.GetByLabelOptions().setExact(true))
        landmarks.and(page.locator("[aria-selected=true]")).waitFor()
        val canvas = page.locator("#country-map-canvas")
        val popup = page.locator("#collected-landmark-popup")
        canvas.scrollComposeInMainList()
        val map = checkNotNull(canvas.boundingBox())
        val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        // Stonehenge is BRIEFED without bundled art. Its built-in catalogue anchor
        // (51.1789, -1.8262) projects to (0.49577, 0.20000) on the Robinson world view.
        // Click 14 dp east: outside the old 9 dp fallback target but inside 18 dp.
        val x = map.x + map.width * 0.49577 + 14.0
        val y = map.y + map.height * 0.20000
        assertTrue(x in viewport.x..(viewport.x + viewport.width) && y in viewport.y..(viewport.y + viewport.height),
            "Stonehenge must be inside the actual map scroll viewport")
        val overviewUrl = page.url()
        page.mouse().click(x, y)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Stonehenge")
        assertEquals(overviewUrl, page.url(), "Collected landmarks name the place without leaving Overview")
        captureEvidence("overview-collected-emblem-wide-dark")
    }

    @Test
    @Tag("smoke")
    fun `opening a sight from Explore search shows its card and one tap marks it visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        // A transient suggestion and the settled map result share a tag prefix.
        // On desktop, wait until the result is in the pane beside the rendered map.
        // The result semantics can materialize below that pane during search relayout.
        val result = page.catalogueExploreResult("Colosseum")
        val expectedSightId = checkNotNull(result.getAttribute("id")).removePrefix("explore-result-")
        val open = result.exploreOpenButton(expectedSightId)
        val map = page.locator("#explore-sight-map")
        page.waitForCondition {
            val viewport = map.boundingBox() ?: return@waitForCondition false
            val target = open.boundingBox() ?: return@waitForCondition false
            viewport.width > 0 && viewport.height > 0 && target.width > 0 && target.height > 0 &&
                target.x >= viewport.x + viewport.width &&
                target.y >= viewport.y && target.y + target.height <= viewport.y + viewport.height
        }
        open.clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$expectedSightId") }
        page.locator("#entity-name").waitFor()
        page.locator("#entity-no-visits").waitFor()
        // The asynchronous guide sits above the set controls and changes their scroll offset.
        page.locator("#place-experience-card").waitFor()
        page.locator("#entity-set-world_icons_250").clickComposeInMainList()
        page.locator("#entity-set-panel").waitFor()
        // The All and Missing pages reuse the same More button. Wait for the
        // edition counts and the new page before scrolling to its pagination control.
        val missing = page.locator("#entity-set-filter-missing")
        missing.filter(Locator.FilterOptions().setHasText("·")).clickComposeInMainList()
        page.locator("#entity-set-filter-missing[aria-selected=true]").waitFor()
        page.locator("#entity-set-more:not([aria-disabled=true])").clickComposeInMainList()
        page.locator("#entity-set-member-list").waitFor()
        page.locator("#entity-set-member-missing").first().waitFor()
        page.locator("#entity-set-close").clickComposeInMainList()

        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-sheet").waitFor()
        // Date pickers refine step by step (year, then month, then day); with nothing picked it saves "some time in the past".
        page.getByText("Some time in the past").waitFor()
        page.locator("[id^='checkin-year-']").first().clickComposeInMainList()
        page.locator("#checkin-month-1").clickComposeInMainList()
        page.locator("#checkin-day-1").clickComposeInMainList()
        page.getByText(Pattern.compile("^1 Jan \\d{4}$")).waitFor()
        page.locator("#checkin-confirm").clickComposeInMainList()
        page.getByText("Marked as visited").waitFor()
        page.locator("#entity-mark-visited").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-mark-visited")).containsText("Log another visit")
        page.locator("#entity-set-world_icons_250").clickComposeInMainList()
        page.locator("#entity-set-filter-collected").clickComposeInMainList()
        page.locator("#entity-set-member-collected").filter(Locator.FilterOptions().setHasText("Colosseum")).first().waitFor()
        page.locator("#entity-set-close").clickComposeInMainList()

        val sightId = page.url().substringAfterLast("/")
        var detailRequests = 0
        page.onRequest { request ->
            if (request.method() == "GET" && request.url().endsWith("/api/v1/entities/$sightId")) detailRequests++
        }
        page.locator("#navigation-overview").clickCompose()
        val sights = page.locator("#home-sights-browse-all")
        val landmarks = page.getByLabel("Collected landmarks", Page.GetByLabelOptions().setExact(true))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(sights).containsText("1 /")
        landmarks.waitFor()
        val canvas = page.locator("#country-map-canvas")
        val popup = page.locator("#collected-landmark-popup")
        fun waitForLandmarks(visible: Boolean) {
            landmarks.and(page.locator("[aria-selected=$visible]")).waitFor()
        }
        fun tapColosseum() {
            canvas.scrollComposeInMainList()
            val box = checkNotNull(canvas.boundingBox())
            val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            val x = box.x + box.width * 0.531
            val y = box.y + box.height * 0.253
            assertTrue(x >= viewport.x && x <= viewport.x + viewport.width &&
                y >= viewport.y && y <= viewport.y + viewport.height, "Rome must be inside the actual scroll viewport")
            // Rome at zoom 1, normalized Robinson projection; the pin hit target is 9 dp.
            page.mouse().click(x, y)
            // Allow Compose to process the pointer input and publish the resulting semantics,
            // including the negative case when the underlying country is selected instead.
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        }
        waitForLandmarks(true)
        tapColosseum()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Colosseum")
        landmarks.clickComposeInMainList()
        waitForLandmarks(false)
        popup.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        tapColosseum()
        popup.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        landmarks.clickComposeInMainList()
        waitForLandmarks(true)
        tapColosseum()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Colosseum")
        assertEquals(0, detailRequests, "Collected pins must not request individual entity details")

        // Recreate the screen from persisted catalogue data while its network endpoint is unavailable.
        val simulatedFailures = mutableListOf<String>()
        page.route("**/api/v1/sights/top-1000") { route ->
            simulatedFailures += "503 GET ${route.request().url()}"
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
        }
        page.reload()
        page.waitForCondition {
            simulatedFailures.isNotEmpty() && simulatedFailures.all { it in serverErrorResponses }
        }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(sights).containsText("1 /")
        landmarks.waitFor()
        assertEquals(0, detailRequests)
        // The deliberately injected response is not a production error. Remove only matching
        // diagnostics, once per intercepted response; all other errors still fail teardown.
        assertEquals(1, simulatedFailures.size, "One catalogue refresh should be attempted")
        simulatedFailures.forEach { detail ->
            assertTrue(serverErrorResponses.remove(detail), "Expected simulated catalogue response: $detail")
            consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
        }
    }

    private fun openCollectedCountryFixtureSight() {
        // These scenarios need a visit-capable fixture, not a particular map viewport.
        page.locator("#explore-toggle-map").clickCompose()
        val fullList = page.locator("#explore-full-list-mode")
        assertThat(fullList).isVisible()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        val site = fullList.locator("#explore-place-list [id^='explore-result-']:not($CURATED_COLOSSEUM_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(site).hasCount(1)
        assertThat(site).containsText("UNESCO")
        val id = checkNotNull(site.getAttribute("id")).removePrefix("explore-result-").take(36)
        assertTrue(Regex("[0-9a-f-]{36}").matches(id), "Expected a visit-capable catalogue id, got $id")
        // This is setup for two visit/country flows, not a second map-card pointer test.
        // Start from the verified catalogue identity's public detail route.
        page.navigate("$webBaseUrl/#/explore/$id")
        assertThat(page.locator("#entity-name")).containsText("Colosseum")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
    }

    @Test
    @Tag("smoke")
    fun `first recorded attraction shows the ink-in moment at both viewport sizes`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        // Use the canonical curated fixture with a shipped, owner-approved SVG;
        // the Colosseum scenarios below still cover the fallback emblem.
        val matterhornId = "d6347f0c-a9dc-8e1b-dc49-837ce4a3035e"
        page.navigate("$webBaseUrl/#/explore/$matterhornId")
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-mark-visited").clickComposeInMainList()
        // The curated Matterhorn is transboundary. Record the real Swiss side rather
        // than bypassing the required choice merely to produce the art capture.
        val swissSide = page.locator("[id^='checkin-side-']").filter(Locator.FilterOptions().setHasText("Switzerland"))
        assertThat(swissSide).hasCount(1)
        swissSide.clickComposeInMainList()
        val saveVisit = page.locator("#checkin-confirm")
        assertThat(saveVisit).isEnabled()
        saveVisit.clickComposeInMainList()

        val moment = page.locator("#ink-in-moment")
        val continueButton = moment.locator("#ink-in-continue")
        val art = moment.locator("#ink-in-art-tile")
        fun artworkCentered(): Boolean {
            val card = moment.boundingBox() ?: return false
            val tile = art.boundingBox() ?: return false
            return kotlin.math.abs(card.x + card.width / 2.0 - tile.x - tile.width / 2.0) <= 2.0
        }
        assertThat(moment).isVisible()
        assertThat(art).isVisible()
        val actualArtwork = moment.locator("#ink-in-art-$matterhornId-inked")
        assertThat(actualArtwork).isVisible()
        page.waitForCondition { artworkCentered() }
        assertThat(continueButton).isEnabled()
        assertThat(moment.locator("#ink-in-postcard")).hasCount(0)
        val wideCard = checkNotNull(moment.boundingBox())
        val wideViewport = requireNotNull(page.viewportSize())
        assertTrue(wideCard.width < wideViewport.width / 2.0, "Ink-in must not fill the desktop viewport")
        captureEvidence("ink-in-first-visit-wide")

        page.setViewportSize(390, 844)
        val bottomNavigation = page.locator("#main-bottom-navigation")
        assertThat(bottomNavigation).hasCount(0)
        page.waitForCondition {
            val viewport = requireNotNull(page.viewportSize())
            val card = moment.boundingBox()
            val action = continueButton.boundingBox()
            card != null && action != null && card.x >= 0 && card.y >= 0 &&
                card.x + card.width <= viewport.width + 1 &&
                card.y + card.height <= viewport.height + 1 &&
                action.y + action.height <= viewport.height + 1 && continueButton.isEnabled() && artworkCentered()
        }
        assertThat(actualArtwork).isVisible()
        assertThat(moment.locator("#ink-in-postcard")).hasCount(0)
        captureEvidence("ink-in-first-visit-phone")
        continueButton.clickCompose()
        assertThat(moment).hasCount(0)
        val visits = page.locator("#entity-visit")
        assertThat(visits).hasCount(1)

        // A second direct manual visit of the same place is rejected by the current
        // history contract. Exercise that real response after reloading the saved visit.
        page.setViewportSize(1440, 1000)
        page.reload()
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        assertThat(visits).hasCount(1)
        assertThat(moment).hasCount(0)
        page.locator("#entity-mark-visited").clickComposeInMainList()
        assertThat(swissSide).hasCount(1)
        swissSide.clickComposeInMainList()
        page.locator("[id^='checkin-year-']").first().clickComposeInMainList()
        page.locator("#checkin-month-1").clickComposeInMainList()
        page.locator("#checkin-day-1").clickComposeInMainList()
        assertThat(page.locator("#checkin-summary")).containsText(Pattern.compile("^1 Jan \\d{4}$"))
        assertThat(saveVisit).isEnabled()
        val beforeDuplicateConsole = consoleErrors.size
        val repeatedVisit = page.waitForResponse(
            { it.request().method() == "POST" && it.url().endsWith("/api/v1/visits") },
        ) { saveVisit.clickComposeInMainList() }
        assertEquals(409, repeatedVisit.status(), "A repeated direct visit must not change history")
        assertThat(page.locator("#checkin-failed")).isVisible()
        assertThat(moment).hasCount(0)
        page.reload()
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        assertThat(visits).hasCount(1)
        assertThat(moment).hasCount(0)
        // The real 409 was asserted above. Chromium may omit the HTTP reason
        // phrase; consume at most the one matching diagnostic from this action.
        val expectedConflictPrefix = "Failed to load resource: the server responded with a status of 409"
        val expectedConflict = consoleErrors.indices.firstOrNull { index ->
            index >= beforeDuplicateConsole && consoleErrors[index] in setOf(
                "$expectedConflictPrefix ()", "$expectedConflictPrefix (Conflict)",
            )
        }
        expectedConflict?.let { consoleErrors.removeAt(it) }
    }

    @Test
    @Tag("smoke")
    fun `undoing the first ink removes the visit from the same detail page and after reload`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        assertThat(page.locator("#entity-no-visits")).isVisible()
        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-confirm").clickComposeInMainList()

        val moment = page.locator("#ink-in-moment")
        val undo = moment.locator("#ink-in-undo")
        assertThat(page.locator("#entity-visit").first()).isVisible()
        assertThat(undo).isEnabled()

        // Reject the first real delete request; a failed Undo must keep the saved visit and controls.
        var rejectFirstDelete = true
        page.route("**/api/v1/visits/*") { route ->
            if (route.request().method() == "DELETE" && rejectFirstDelete) {
                rejectFirstDelete = false
                route.fulfill(Route.FulfillOptions().setStatus(409).setContentType("application/json").setBody("{}"))
            } else {
                route.resume()
            }
        }
        val denied = page.waitForResponse(
            { it.request().method() == "DELETE" && it.url().contains("/api/v1/visits/") && it.status() == 409 },
        ) { undo.clickCompose() }
        assertEquals(409, denied.status())
        assertThat(moment.locator("#ink-in-undo-error")).isVisible()
        assertThat(page.locator("#entity-visit").first()).isVisible()
        assertThat(undo).isEnabled()
        consoleErrors.remove("Failed to load resource: the server responded with a status of 409 (Conflict)")

        // Hold one real state refresh after the retry. The overlay's coroutine
        // must stay mounted until the refresh reaches the browser.
        val stateRoute = "**/api/v1/explore/state"
        var holdNextRefresh = true
        var heldRefresh: Route? = null
        page.route(stateRoute) { route ->
            if (holdNextRefresh && route.request().method() == "GET") {
                holdNextRefresh = false
                heldRefresh = route
            } else {
                route.resume()
            }
        }
        try {
            undo.clickCompose()
            page.waitForCondition { heldRefresh != null }
            assertThat(moment).isVisible()
            assertThat(undo).isDisabled()
            val refresh = checkNotNull(heldRefresh)
            heldRefresh = null
            page.waitForResponse(
                { it.url() == refresh.request().url() && it.request().method() == "GET" },
            ) { refresh.resume() }
        } finally {
            heldRefresh?.resume()
            page.unroute(stateRoute)
        }

        // Prove the real delete remains reflected both now and after reload.
        assertThat(moment).hasCount(0)
        assertThat(page.locator("#entity-no-visits")).isVisible()
        assertThat(page.locator("#entity-visit")).hasCount(0)

        page.reload()
        assertThat(page.locator("#entity-no-visits")).isVisible()
    }

    private fun continueInkInMoment() {
        val moment = page.locator("#ink-in-moment")
        val button = moment.locator("#ink-in-continue")
        assertThat(button).isEnabled()
        button.clickCompose()
        assertThat(moment).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `memory hunt on a collected country skips for now and saves one place without resetting the list`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        // Nothing is offered before the destination is collected.
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-mark-visited").clickCompose()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        continueInkInMoment()

        // The sight's country is now collected (read-time, nothing written for it): open its card from the parents.
        page.locator("#entity-parents").getByText("Italy", Locator.GetByTextOptions().setExact(true))
            .first().clickComposeInMainList()
        assertThat(page.locator("#entity-name")).hasText("Italy")
        page.locator("#memory-hunt-start").clickComposeInMainList()
        page.locator("#memory-hunt-list").waitFor()
        val rows = page.locator("[id^='memory-hunt-mark-']")
        rows.first().waitFor()
        val before = rows.count()
        assertTrue(before >= 2, "expected several unmarked places in Italy, got $before")
        assertTrue(page.locator("#memory-hunt-category").count() <= before, "Secondary categories belong on the detail page")
        // The place that was just marked is never offered again.
        assertEquals(0, page.locator("#memory-hunt-name").filter(Locator.FilterOptions().setHasText("Colosseum")).count())
        captureEvidence("memory-hunt-wide-dark")

        // Skip is only a hide: one row fewer, nothing saved.
        val skip = page.locator("[id^='memory-hunt-skip-']").first()
        val skippedId = checkNotNull(skip.getAttribute("id")).removePrefix("memory-hunt-skip-")
        val skippedRow = page.locator("#memory-hunt-mark-$skippedId")
        skip.clickCompose()
        assertThat(skippedRow).hasCount(0)
        assertThat(rows).hasCount(before - 1)

        val savedId = checkNotNull(rows.first().getAttribute("id"))
        val savedRow = page.locator("[id='$savedId']")
        fun saveSelectedPlace() {
            savedRow.clickCompose()
            page.locator("#checkin-sheet").waitFor()
            val sides = page.locator("[id^='checkin-side-']")
            if (sides.count() > 0) sides.first().clickCompose()
            val created = page.waitForResponse(
                { it.request().method() == "POST" && it.url().endsWith("/api/v1/visits") },
            ) { page.locator("#checkin-confirm").clickCompose() }
            assertTrue(created.ok(), "Memory Hunt save returned ${created.status()}")
            assertThat(page.locator("#memory-hunt-notice")).isVisible()
            assertThat(page.locator("#ink-in-moment")).isVisible()
            assertThat(savedRow).hasCount(0)
            assertThat(rows).hasCount(before - 2)
        }

        // Real Undo must restore only this place, keep the skip and clear the save notice.
        saveSelectedPlace()
        val moment = page.locator("#ink-in-moment")
        val undo = moment.locator("#ink-in-undo")
        assertThat(undo).isEnabled()
        val deleted = page.waitForResponse(
            { it.request().method() == "DELETE" && it.url().contains("/api/v1/visits/") && it.ok() },
        ) { undo.clickCompose() }
        assertTrue(deleted.ok())
        assertThat(moment).hasCount(0)
        assertThat(savedRow).hasCount(1)
        assertThat(skippedRow).hasCount(0)
        assertThat(rows).hasCount(before - 1)
        assertThat(page.locator("#memory-hunt-notice")).hasCount(0)

        // The same first-visit-only save can succeed after Undo, and stays saved when reopened.
        saveSelectedPlace()
        continueInkInMoment()
        page.locator("#memory-hunt-close").clickCompose()
        page.locator("#memory-hunt-start").clickCompose()
        assertThat(page.locator("#memory-hunt-list")).isVisible()
        assertThat(skippedRow).hasCount(1)
        assertThat(savedRow).hasCount(0)

        // Evidence for the phone layout in the dark theme, taken last so the flow above is unaffected.
        page.setViewportSize(390, 844)
        page.locator("#memory-hunt-list").waitFor()
        rows.first().waitFor()
        captureEvidence("memory-hunt-phone-dark")
    }

    /** Compose accessibility DOM nodes may be replaced during resize or check-in recomposition.
     * Scroll the actual canvas, then re-resolve the locator after layout; never retain an element handle.
     */
    private fun prepareSignatureEvidence(target: Locator) {
        target.waitFor()
        target.scrollComposeIntoView()
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        target.waitFor()
        val viewport = checkNotNull(page.viewportSize())
        if (viewport.width < 840) {
            // Compose processes wheel input asynchronously. Re-read both boxes
            // until the artwork settles inside the current list after a resize/check-in.
            // Unlike pointer targets, art can legitimately touch a scroll boundary.
            target.scrollComposeInMainList(verticalInset = -1.0)
            val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            val box = checkNotNull(target.boundingBox())
            assertTrue(box.y >= list.y - 1.0 && box.y + box.height <= list.y + list.height + 1.0,
                "Signature artwork must fit inside the scroll viewport")
            val capture = page.locator("#global-quick-capture")
            if (capture.count() > 0) capture.boundingBox()?.let { action ->
                assertTrue(box.x + box.width <= action.x + 1.0 || action.x + action.width <= box.x + 1.0 ||
                    box.y + box.height <= action.y + 1.0 || action.y + action.height <= box.y + 1.0,
                    "Signature artwork must not overlap Quick Capture")
            }
        }
        val box = checkNotNull(target.boundingBox())
        assertTrue(box.y >= -1.0 && box.y + box.height <= viewport.height + 1.0,
            "Signature artwork must be in the viewport before capturing evidence")
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `Explore shows the selected marker and serial parent in wide and phone layouts`() = withFailureArtifact {
        resetDemoTravelData()
        var impactWrites = 0
        page.onRequest { request ->
            if (request.method() == "POST" && (request.url().endsWith("/api/v1/sync/mutations") ||
                    request.url().endsWith("/api/v1/visits"))) impactWrites++
        }
        page.setViewportSize(1440, 1000)
        val markerPreview = openMatterhornMarkerPreview()
        assertMatterhornExperiencePills(markerPreview, checkList = true)
        captureEvidence("explore-marker-preview-wide-dark")
        page.locator("[id^='explore-preview-close-']").clickCompose()
        markerPreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        openGaudiComponents()
        val wideMap = page.locator("#explore-sight-map")
        val wideSerialPreview = page.locator("[id^='explore-marker-preview-']")
            .filter(Locator.FilterOptions().setHasText("Sagrada"))
        page.waitForCondition {
            val map = wideMap.boundingBox() ?: return@waitForCondition false
            val card = wideSerialPreview.boundingBox() ?: return@waitForCondition false
            card.y + 1.0 >= map.y + map.height
        }
        captureEvidence("explore-serial-components-wide-dark")

        // Explore intentionally keeps its filters across navigation and viewport changes.
        // Leave the desktop UNESCO-only scope before searching for the Matterhorn on phone.
        // Clicking an already selected kind simply sets that same kind again.
        // Dismiss the serial preview first, then let the main-list controls settle.
        // On this path the Clear node can briefly disappear without clearing the facet.
        wideSerialPreview.locator("[id^='explore-preview-close-']").clickComposeInMainList()
        wideSerialPreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val clearUnesco = page.locator("#unesco-kind-clear")
        clearUnesco.clickComposeInMainList()
        val basilica = page.locator("[id='explore-result-sight:sagrada-familia'], " +
            "[id^='explore-result-sight:sagrada-familia-art-ready-']")
        assertThat(basilica).containsText("Sagrada Família Basilica")
        assertThat(clearUnesco).hasCount(0)
        // The desktop-only facet controls are not part of this phone viewport fixture.
        page.locator("#explore-unesco-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#unesco-kind-cultural")).hasCount(0)
        page.setViewportSize(390, 844)
        val phonePreview = openMatterhornMarkerPreview()
        assertMatterhornExperiencePills(phonePreview, checkList = false)
        val zoom = page.locator("#explore-map-zoom-in")
        page.waitForCondition {
            val card = phonePreview.boundingBox() ?: return@waitForCondition false
            val control = zoom.boundingBox() ?: return@waitForCondition false
            val map = page.locator("#explore-sight-map").boundingBox() ?: return@waitForCondition false
            card.y >= map.y + map.height - 1.0 && card.y >= control.y + control.height - 1.0 &&
                card.width >= map.width - 16.0
        }
        val firstResult = page.locator("#explore-place-list [id^='explore-result-']").first()
        val navigation = page.locator("#navigation-explore")
        page.waitForCondition {
            val row = firstResult.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            val frame = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
            row.height > 0.0 && row.y >= frame.y - 1.0 &&
                row.y + row.height <= minOf(frame.y + frame.height, nav.y) + 1.0
        }
        val placeId = checkNotNull(phonePreview.getAttribute("id")).removePrefix("explore-marker-preview-")
        val disclosure = phonePreview.locator("[id='explore-preview-impact-$placeId']")
        disclosure.waitFor()
        page.waitForCondition {
            val card = phonePreview.boundingBox() ?: return@waitForCondition false
            val button = disclosure.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            button.y >= card.y - 1.0 &&
                button.y + button.height <= minOf(card.y + card.height, nav.y) + 1.0
        }
        captureEvidence("explore-marker-preview-phone-dark")
        val navTop = checkNotNull(navigation.boundingBox()).y
        disclosure.clickCompose(bottomInset = requireNotNull(page.viewportSize()).height - navTop + 1.0, requireWholeBounds = true)
        val impactDialog = page.locator("[id='explore-preview-impact-dialog-$placeId']")
        assertThat(impactDialog).isVisible()
        val sides = impactDialog.locator("[id^='checkin-side-']")
        val italy = sides.filter(Locator.FilterOptions().setHasText("Italy"))
        italy.waitFor()
        assertTrue(sides.count() >= 2, "A transboundary attraction must show individual country sides")
        val sideId = checkNotNull(italy.getAttribute("id")).removePrefix("checkin-side-")
        val prediction = page.waitForResponse({ response ->
            response.ok() && response.request().method() == "POST" &&
                response.url().endsWith("/api/v1/achievements/place-impact") &&
                response.request().postData()?.contains(sideId) == true
        }) { italy.clickCompose(requireWholeBounds = true) }
        val payload = com.google.gson.JsonParser.parseString(prediction.text()).asJsonObject
        val selected = payload.getAsJsonArray("places").single().asJsonObject
        assertEquals(placeId, selected.get("placeId").asString)
        assertEquals(listOf(sideId), selected.getAsJsonArray("selectedCountrySideIds").map { it.asString })
        assertThat(italy).hasAttribute("aria-checked", "true")
        val delta = payload.getAsJsonObject("travelPoints").get("totalDelta")
        if (delta != null && !delta.isJsonNull) {
            assertThat(impactDialog.locator("[id='explore-preview-impact-tp-$placeId']")).hasText("+${delta.asInt} TP")
        } else {
            assertThat(impactDialog).containsText("Some rewards can’t be estimated yet")
            val known = payload.getAsJsonObject("travelPoints").get("entityDelta")
            if (known != null && !known.isJsonNull) {
                assertThat(impactDialog.locator("[id='explore-preview-impact-tp-$placeId']")).hasText("+${known.asInt} TP (without trophies)")
            }
        }
        val trophies = payload.getAsJsonArray("newlyUnlockedTrophyTiers")
        assertTrue(trophies.size() > 0, "The fixture must exercise the unlocked trophy presentation")
        trophies.forEach { entry ->
            val trophy = entry.asJsonObject
            val family = trophy.get("familyId").asString
            val tier = trophy.get("tier").asString
            val row = impactDialog.locator("[id='explore-preview-impact-trophy-$family-$tier']")
            assertThat(row).isVisible()
            assertThat(row.locator("[id='rarity-badge-${tier.lowercase()}']")).hasCount(1)
            assertTrue(!row.innerText().contains(" · "), "Rarity should be represented by its accessible glyph, not a trailing text label")
        }
        captureEvidence("explore-place-impact-phone-dark", stable = true)
        impactDialog.locator("[id='explore-preview-impact-close-$placeId']").clickCompose(requireWholeBounds = true)
        assertThat(impactDialog).hasCount(0)
        assertEquals(0, impactWrites, "Hypothetical impact must never record a visit")
        page.locator("[id^='explore-preview-close-']").clickCompose()
        phonePreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        openGaudiComponents()
        val serialPreview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Sagrada"),
        )
        serialPreview.scrollComposeInMainList()
        val openDetails = serialPreview.locator("[id^='explore-preview-open-']")
        val components = serialPreview.locator("[id^='explore-preview-components-']")
        page.waitForCondition {
            val card = serialPreview.boundingBox() ?: return@waitForCondition false
            val button = openDetails.boundingBox() ?: return@waitForCondition false
            val label = components.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            button.width >= 47.0 && button.height >= 47.0 && button.y >= card.y - 1.0 &&
                button.y + button.height <= card.y + card.height + 1.0 &&
                label.y >= card.y - 1.0 && label.y + label.height <= card.y + card.height + 1.0 &&
                card.y + card.height <= nav.y + 1.0
        }
        captureEvidence("explore-serial-components-phone-dark")

        val parentId = checkNotNull(serialPreview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertEquals("explore-preview-open-$parentId", openDetails.getAttribute("id"))
        // The text itself opens the card. Other flows exercise the dedicated arrow.
        components.tapCompose(bottomInset = 88.0)
        page.waitForCondition { page.url().endsWith("#/explore/$parentId") }
        page.locator("#entity-name").filter(Locator.FilterOptions().setHasText("Sagrada")).waitFor()
        page.locator("#entity-back").tapCompose(bottomInset = 88.0)
        page.waitForCondition { page.url().endsWith("#/explore") }
        serialPreview.waitFor()
        assertEquals("explore-marker-preview-$parentId", serialPreview.getAttribute("id"))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone expanded Explore results expose the first place above navigation and open it`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")

        val list = page.locator("#explore-place-list")
        val row = list.locator("[id^='explore-result-']").first()
        val map = page.locator("#explore-sight-map")
        val expand = page.locator("#explore-sheet-expand")
        val nav = page.locator("#navigation-explore")
        // The real phone starts in HALF, with both a map and the first search result in the list.
        map.waitFor()
        page.locator("#explore-sheet-collapse").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(row).containsText("Matterhorn")
        expand.clickComposeInMainList()
        map.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        expand.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))

        val open = row.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-"))
        val viewport = page.locator("#main-scroll-list")
        val navBounds = checkNotNull(nav.boundingBox())
        // Scroll using the ordinary canvas interaction, not a DOM override. Assert
        // full actual row bounds, not only visibility of the mirrored semantics node.
        val inset = checkNotNull(page.viewportSize()).height - navBounds.y
        row.scrollComposeIntoView(bottomInset = inset)
        val frame = checkNotNull(viewport.boundingBox())
        val bounds = checkNotNull(row.boundingBox())
        val navTop = checkNotNull(nav.boundingBox()).y
        assertTrue(bounds.height > 0 && bounds.y >= frame.y - 1 &&
            bounds.y + bounds.height <= minOf(frame.y + frame.height, navTop) + 1,
            "The complete first result must fit in the scroll viewport above navigation")
        captureEvidence("explore-expanded-results-phone-dark")

        // Tap the existing Open place affordance without another scroll which could
        // hide a clipped or obscured button after the measured layout.
        val button = checkNotNull(open.boundingBox())
        val currentRow = checkNotNull(row.boundingBox())
        assertTrue(button.height >= 47 && button.y >= currentRow.y - 1 &&
            button.y + button.height <= currentRow.y + currentRow.height + 1 &&
            button.y + button.height <= checkNotNull(nav.boundingBox()).y + 1,
            "Open place must be a complete, unobscured touch target")
        page.mouse().click(button.x + button.width / 2, button.y + button.height / 2)
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val destination = page.locator("#entity-name")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(destination).hasText("Matterhorn")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-back")).isVisible()
        page.waitForCondition {
            val title = destination.boundingBox() ?: return@waitForCondition false
            val viewportHeight = requireNotNull(page.viewportSize()).height.toDouble()
            title.height > 0 && title.y >= 0 && title.y + title.height <= viewportHeight + 1
        }
        captureEvidence("explore-expanded-result-detail-phone-dark")
    }

    @Test
    @Tag("smoke")
    fun `Explore retries a failed marker detail without leaving the selected preview`() = withFailureArtifact {
        resetDemoTravelData()
        val detailRoute = "**/api/v1/entities/*"
        var detailRequests = 0
        var injectedFailure: String? = null
        page.route(detailRoute) { route ->
            if (++detailRequests == 1) {
                injectedFailure = "503 GET ${route.request().url()}"
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
            } else {
                route.resume()
            }
        }
        try {
            val preview = openMatterhornMarkerPreview()
            val retry = preview.locator("[id^='explore-preview-retry-']")
            retry.waitFor()
            assertEquals(1, detailRequests)
            val failure = checkNotNull(injectedFailure)
            page.waitForCondition { failure in serverErrorResponses }
            assertTrue(serverErrorResponses.remove(failure))
            consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")

            page.waitForResponse({ response -> response.ok() && "503 GET ${response.url()}" == failure }) {
                retry.clickCompose()
            }
            retry.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            preview.waitFor()
            assertEquals(2, detailRequests)
            assertTrue(page.url().endsWith("#/explore"))
        } finally {
            page.unroute(detailRoute)
        }
    }

    private fun assertMatterhornExperiencePills(preview: Locator, checkList: Boolean) {
        // The real catalogue uses the canonical GeoEntity ID, not the artwork key
        // (e.g. sight:matterhorn). Match the selected preview and list row by identity.
        val id = checkNotNull(preview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertTrue(id.isNotBlank())
        val pills = preview.locator("[id^='explore-preview-experience-$id-pill-']")
        val journey = preview.locator("[id='explore-preview-experience-$id-pill-world_journey']")
        if (!checkList) {
            // The new impact disclosure is intentionally above supplementary
            // pills in the bounded phone marker card. Scroll its actual content,
            // not the map or outer list, then return to the disclosure.
            val card = checkNotNull(preview.boundingBox())
            page.mouse().move(card.x + card.width / 2.0, card.y + card.height * 0.75)
            page.mouse().wheel(0.0, 180.0)
            page.waitForCondition {
                val box = if (journey.count() > 0) journey.boundingBox() else null
                val frame = preview.boundingBox()
                box != null && frame != null && box.y >= frame.y - 1.0 &&
                    box.y + box.height <= frame.y + frame.height + 1.0
            }
        }
        assertThat(journey).isVisible()
        assertTrue(pills.count() in 1..2)
        if (checkList) {
            val row = page.locator("#explore-place-list [id='explore-result-$id'], #explore-place-list [id^='explore-result-$id-art-ready-']")
            assertThat(row).containsText("Matterhorn")
            // The clickable result row merges its descendants into one accessible node.
            // Compare the actual rendered pill vocabulary with the independently tagged marker pills.
            val labels = listOf("Worth a journey", "Major detour", "Book ahead", "Crowded peak", "Best now")
            val markerCopy = listOfNotNull(preview.textContent(), preview.getAttribute("aria-label")).joinToString(" ")
            val rowCopy = listOfNotNull(row.textContent(), row.getAttribute("aria-label")).joinToString(" ")
            val markerLabels = labels.filter { it in markerCopy }
            assertTrue(markerLabels.size in 1..2 && "Worth a journey" in markerLabels)
            assertEquals(markerLabels, labels.filter { it in rowCopy }, "List and marker must expose identical compact experience pills")
        } else {
            val frame = checkNotNull(preview.boundingBox())
            page.mouse().move(frame.x + frame.width / 2.0, frame.y + frame.height * 0.75)
            page.mouse().wheel(0.0, -600.0)
        }
    }

    private fun openMatterhornMarkerPreview(): Locator {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        page.locator("#explore-map-art-sight-matterhorn").clickCompose()
        val preview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Matterhorn"),
        )
        preview.waitFor()
        assertTrue(page.url().endsWith("#/explore"))
        return preview
    }

    private fun openGaudiComponents() {
        // The curated Sagrada Família row owns UNESCO property 320 and its component points.
        // Search the published catalogue label, not a secondary UNESCO source title.
        page.fillCompose("Search countries, cities, sights or airports", "Sagrada")
        val exactBasilica = page.locator("[id^='explore-result-sight:sagrada-familia']")
        assertThat(exactBasilica).containsText("Sagrada Família Basilica")
        // The scored basilica and the seven-part World Heritage property can share a cluster.
        // Narrow by UNESCO before clicking the original serial-property marker on the map.
        val unescoToggle = page.locator("#explore-unesco-filter-toggle")
        val openedPhoneFilters = unescoToggle.count() == 0
        if (openedPhoneFilters) {
            page.locator("#explore-filter-toggle").clickComposeInMainList()
        }
        unescoToggle.clickComposeInMainList()
        if (openedPhoneFilters) {
            page.locator("#explore-filter-toggle").clickComposeInMainList()
        }
        page.locator("#unesco-kind-cultural").clickComposeInMainList()
        assertThat(exactBasilica).hasCount(0)
        val item = page.locator("#explore-map-art-sight-sagrada-familia, #explore-map-art-unesco-0320, " +
            "#explore-map-art-unesco-320, [id^='explore-map-node-'][aria-label^='Sagrada']").first()
        item.clickCompose()
        val preview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Sagrada"),
        )
        preview.waitFor()
        assertThat(preview.locator("[id^='explore-preview-meta-']")).hasCount(0)
        val pins = page.locator("[id^='explore-component-']")
        val zoom = page.locator("#explore-map-zoom-in")
        // A single search result normally arrives at close zoom; cover a wider initial camera too.
        for (step in 0 until 8) {
            if (pins.count() > 0) break
            zoom.clickCompose()
        }
        pins.first().waitFor()
        val map = page.locator("#explore-sight-map")
        map.scrollComposeIntoView()
        val phone = checkNotNull(page.viewportSize()).width < 520
        if (phone) {
            page.waitForCondition {
                val mapBox = map.boundingBox() ?: return@waitForCondition false
                val cardBox = preview.boundingBox() ?: return@waitForCondition false
                // On phones the serial preview may not cover any part of the actual map.
                mapBox.height >= 160.0 && cardBox.y >= mapBox.y + mapBox.height - 1.0
            }
        }

        // A settling camera can dispose a previously visible Compose node. Resolve
        // the exposed pin and its actual pointer coordinates together on each frame.
        data class ExposedPin(val id: String, val x: Double, val y: Double, val label: String?)
        fun exposedPin(): ExposedPin? {
            val card = preview.boundingBox() ?: return null
            val frame = map.boundingBox() ?: return null
            val hit = pins.evaluateAll(
                """(nodes, bounds) => {
                    const [left, top, right, bottom, mapLeft, mapTop, mapRight, mapBottom] = bounds;
                    for (const pin of nodes) {
                        const box = pin.getBoundingClientRect();
                        const x = box.x + box.width / 2, y = box.y + box.height / 2;
                        if (box.width > 0 && box.height > 0 && x > 0 && x < innerWidth &&
                            y > 0 && y < innerHeight &&
                            x > mapLeft && x < mapRight && y > mapTop && y < mapBottom &&
                            (x < left || x > right || y < top || y > bottom)) return [pin.id, x, y, pin.getAttribute('aria-label')];
                    }
                    return null;
                }""".trimIndent(),
                listOf(card.x, card.y, card.x + card.width, card.y + card.height,
                    frame.x, frame.y, frame.x + frame.width, frame.y + frame.height),
            ) as? List<*> ?: return null
            return ExposedPin(hit[0] as String, (hit[1] as Number).toDouble(), (hit[2] as Number).toDouble(), hit[3] as? String)
        }
        if (!phone && exposedPin() == null) {
            // The desktop card remains an overlay; retain the real drag if a point is hidden there.
            val box = checkNotNull(map.boundingBox())
            val x = box.x + box.width * 0.4
            val y = box.y + box.height * 0.18
            page.mouse().move(x, y)
            page.mouse().down()
            page.mouse().move(x, y - 45)
            page.mouse().up()
        }
        val expectedParent = checkNotNull(preview.getAttribute("id"))
        var previous: ExposedPin? = null
        var stableFrames = 0
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
            val current = exposedPin()
            val old = previous
            stableFrames = if (current != null && old != null && current.id == old.id && current.label == old.label &&
                kotlin.math.abs(current.x - old.x) < 1.0 && kotlin.math.abs(current.y - old.y) < 1.0
            ) stableFrames + 1 else 0
            previous = current
            stableFrames >= 3
        }
        val point = checkNotNull(previous)
        // Pins preserve the parent preview. Tapping the card opens the parent detail.
        val parentId = expectedParent.removePrefix("explore-marker-preview-")
        assertTrue(point.id.startsWith("explore-component-$parentId-"))
        val componentNumber = point.id.substringAfterLast('-').toInt() + 1
        val componentLabel = checkNotNull(point.label) { "Sampled component ${point.id} must have an accessible label" }
        assertTrue(
            componentLabel.startsWith("Sagrada") && componentLabel.endsWith("location $componentNumber of 7"),
            "The screen reader must distinguish the selected component: $componentLabel",
        )
        if (phone) {
            page.touchscreen().tap(point.x, point.y)
        } else {
            page.mouse().click(point.x, point.y)
        }
        preview.waitFor()
        assertEquals(expectedParent, preview.getAttribute("id"))
        assertEquals(1, page.locator("[id^='explore-marker-preview-']").count())
        assertTrue(page.url().endsWith("#/explore"))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `tapping a drawn Explore cluster drills down without losing the map artwork on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val map = page.locator("#explore-sight-map")
        prepareSignatureEvidence(map)
        val readyClusters = page.locator("[id^='explore-map-cluster-art-']")
        fun targetCluster(): Locator? {
            val viewport = requireNotNull(page.viewportSize())
            val m = map.boundingBox() ?: return null
            return readyClusters.all().firstOrNull { candidate ->
                val b = candidate.boundingBox() ?: return@firstOrNull false
                val x = b.x + b.width / 2
                val y = b.y + b.height / 2
                // Playwright resolves Compose's shadow-root semantics and returns viewport CSS coordinates.
                // Leave clearance for the map controls and bottom navigation before sending a real touch.
                x > m.x + 18 && x < m.x + m.width - 46 && y > m.y + 16 &&
                    y < m.y + m.height - 16 && y > 0 && y < viewport.height - 100
            }
        }
        page.waitForCondition { targetCluster() != null }
        val clusterId = checkNotNull(checkNotNull(targetCluster()).getAttribute("id"))
        val cluster = page.locator("[id='$clusterId']")
        val key = clusterId.removePrefix("explore-map-cluster-art-")
        val previousZoom = key.substringBefore('/').toInt()
        val topArtwork = key.substringAfter(':')
        assertTrue(cluster.getAttribute("aria-label")?.startsWith("Cluster of ") == true)
        captureEvidence("explore-miniature-cluster-phone-dark", stable = true)

        val target = checkNotNull(cluster.boundingBox())
        page.touchscreen().tap(target.x + target.width / 2, target.y + target.height / 2)
        cluster.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.waitForCondition {
            page.locator("[id='explore-map-art-$topArtwork']").count() != 0 ||
                (page.locator("[id^='explore-map-cluster-art-'], [id^='explore-map-overlap-art-']")
                    .evaluateAll("nodes => nodes.map(n => n.id)") as List<*>).any { value ->
                    val id = value.toString()
                    val child = id.removePrefix("explore-map-cluster-art-").removePrefix("explore-map-overlap-art-")
                    (child.substringBefore('/').toIntOrNull() ?: -1) > previousZoom
                }
        }
        captureEvidence("explore-miniature-cluster-drilldown-phone-dark", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `Explore map draws signature glyphs and opens the actual attraction`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val marker = page.locator("#explore-map-art-sight-matterhorn")
        marker.waitFor()
        page.locator("#explore-sight-map").scrollComposeIntoView()
        captureEvidence("signature-explore-matterhorn-map-wide-dark")
        page.setViewportSize(390, 844)
        marker.waitFor()
        prepareSignatureEvidence(page.locator("#explore-sight-map"))
        captureEvidence("signature-explore-matterhorn-map-phone-dark")
        page.locator("#explore-sheet-expand").clickComposeAndDismiss()
        page.locator("#explore-sight-map").waitFor(
            Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        )
        page.locator("#explore-sheet-collapse").clickCompose()
        page.locator("#explore-sheet-expand").waitFor()
        page.locator("#explore-sight-map").waitFor()
        marker.waitFor()
        marker.clickCompose()
        page.locator("[id^='explore-preview-open-']").clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-place-art-ready-ghost").waitFor()
        page.locator("#entity-name").filter(Locator.FilterOptions().setHasText("Matterhorn")).waitFor()
        // Verify map-to-detail return independently of deep screenshot scrolling.
        page.locator("#entity-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-omni-search").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-omni-search"))
            .hasValue("Matterhorn")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone bulk Want undo keeps place action state and detail consistent`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        // The header can mount and then move as the catalogue inserts the map controls.
        // Establish a real result before targeting the final mobile layout.
        page.locator("[id^='explore-result-']").first().waitFor()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        val fullList = page.locator("#explore-toggle-map")
        fullList.clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        page.fillCompose("Search sights and UNESCO places", "Machu Picchu")
        // The native editor accepts the keyboard input before the projected Compose list moves.
        assertThat(page.locator("#explore-counter-line")).containsText("of 2 everywhere")
        // The curated row may gain an art-ready suffix. Require both actual results
        // and no retained rows from the pre-search list before touching the sanctuary.
        val resultRows = page.locator("#explore-place-list [id^='explore-result-']")
        assertThat(resultRows).hasCount(2)
        assertThat(resultRows.filter(Locator.FilterOptions().setHasText("Machu Picchu"))).hasCount(2)
        assertThat(page.locator("#explore-place-list $CURATED_MACHU_PICCHU_RESULT")).containsText("Machu Picchu Citadel")
        val row = page.locator("#explore-place-list [id^='explore-result-']:not($CURATED_MACHU_PICCHU_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Machu Picchu"))
        assertThat(row).containsText("UNESCO")
        row.waitFor()
        val id = checkNotNull(row.getAttribute("id")).removePrefix("explore-result-").take(36)
        val want = page.locator("#explore-want-$id")
        want.waitFor()
        val before = want.getAttribute("aria-selected") == "true"
        fun captureWanted() {
            want.scrollComposeIntoView(bottomInset = 90.0)
            captureEvidence("explore-want-phone")
        }
        if (before) captureWanted()

        val select = page.locator("#explore-bulk-select")
        select.clickComposeInMainList()
        // The header toggle replaces the action row and inserts the selection toolbar.
        // Wait for that new layout before targeting the now-shorter checkbox row.
        val count = page.locator("#explore-bulk-count")
        count.waitFor()
        want.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(count).containsText("0")
        row.scrollComposeIntoView(bottomInset = 90.0)
        row.clickCompose(bottomInset = 90.0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(count).containsText("1")
        page.waitForCondition {
            row.getAttribute("aria-checked") == "true" || row.getAttribute("aria-selected") == "true"
        }
        assertTrue(want.isHidden(), "Individual actions must not compete with bulk selection")
        captureEvidence("explore-bulk-phone")
        val apply = page.locator(if (before) "#explore-bulk-clear" else "#explore-bulk-want")
        page.waitForCondition { apply.isEnabled() }
        apply.clickCompose(bottomInset = 90.0)
        val undo = page.locator("#explore-bulk-undo")
        undo.waitFor()
        page.waitForCondition { undo.isEnabled() && select.isEnabled() }
        select.clickComposeInMainList()
        count.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        want.waitFor()
        page.waitForCondition { want.isEnabled() && (want.getAttribute("aria-selected") == "true") != before }
        if (!before) captureWanted()
        // The Want marker changes optimistically. Verify the actual undo was accepted
        // before opening the detail and reloading the document to check persistence.
        val undoResponse = page.waitForResponse(
            { response ->
                val request = response.request()
                val body = request.postData().orEmpty()
                request.method() == "POST" && response.url().endsWith("/api/v1/sync/mutations") &&
                    body.contains("WANT_MUTATE") && body.contains(id) && body.contains("UNDO")
            },
            { undo.clickCompose(bottomInset = 90.0) },
        )
        assertTrue(undoResponse.ok(), "The server must accept the Undo request before reload")
        page.waitForCondition { want.isEnabled() && (want.getAttribute("aria-selected") == "true") == before }

        row.clickCompose(bottomInset = 90.0)
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        page.locator("#entity-mark-visited").waitFor()
        want.waitFor()
        page.waitForCondition { (want.getAttribute("aria-selected") == "true") == before }
        // Geographic context must be available even when no single art anchor exists.
        val countryContext = page.locator("#entity-map-country-context")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(countryContext).containsText("Peru")
        // D6: Place detail shows a region line and "Open in maps" instead of raw coordinates.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-region-line")).containsText("Peru")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-location")).containsText("Open in maps")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.getByText("Location:")).hasCount(0)
        want.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("explore-place-phone")
        page.reload()
        want.waitFor()
        page.waitForCondition { (want.getAttribute("aria-selected") == "true") == before }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone repeat Want and conflicting change are clear and recoverable`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val map = page.locator("#explore-sight-map")
        map.waitFor()
        // The global Full list toggle is folded into the phone filter sheet (TV-1022 D3).
        // Measure the real canvas target after the map and its mobile layout are mounted.
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        map.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.fillCompose("Search sights and UNESCO places", "Machu Picchu")
        val row = page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Machu Picchu")).first()
        // The freshly filtered list can relocate while the search keyboard closes.
        // Open the explicit detail action only when its real viewport position settles.
        val open = row.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-")).toString()
        open.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page).hasURL("$webBaseUrl/#/explore/$id")
        val want = page.locator("#explore-want-$id")
        want.waitFor()
        if (want.getAttribute("aria-selected") == "true") {
            want.clickComposeInMainList()
            page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
        }
        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-confirm").clickComposeInMainList()
        page.locator("#checkin-confirm").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.getByText("Marked as visited").waitFor()
        // Check-in replaces the inline form and reloads the detail card. Wait for the
        // persisted visit and the single Go again action before clicking inside the actual main viewport.
        page.locator("#entity-visit").first().waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(want).containsText("Go again")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-actions-$id").getByText("Log another visit")).hasCount(0)
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
        want.clickComposeInMainList()
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") == "true" }
        want.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("explore-go-again-phone")
        // A deterministic server conflict exercises the real queue, blocked action and discard UI.
        val mutationRoute = "**/api/v1/sync/mutations"
        var injected = 0
        page.route(mutationRoute) { route ->
            if (route.request().method() == "POST" && route.request().postData().orEmpty().contains("WANT_MUTATE")) {
                injected++
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                    .setStatus(409).setContentType("application/json")
                    .setBody("""{"detail":"Want intent changed. Refresh Explore state before retrying."}"""))
            } else route.resume()
        }
        want.clickComposeInMainList()
        val conflict = page.locator("#explore-want-conflict-$id")
        conflict.waitFor()
        assertTrue(!want.isEnabled(), "A conflicting edit must block another Want edit")
        conflict.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("explore-conflict-phone")
        page.unroute(mutationRoute)
        val discard = page.locator("[id^='explore-want-discard-']").first()
        page.waitForCondition { discard.isEnabled() }
        discard.clickComposeInMainList()
        page.waitForCondition { conflict.isHidden() && want.isEnabled() && want.getAttribute("aria-selected") == "true" }
        assertEquals(1, injected)
        // The expected 409 is the only browser diagnostic allowed for this deliberate injection.
        consoleErrors.remove("Failed to load resource: the server responded with a status of 409 (Conflict)")
        want.clickComposeInMainList()
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Show map from Full list restores the map and frames a query entered in full list`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()

        // Frame Rome first, expand phone sheet to FULL, then switch to Full list and search Machu Picchu (Peru).
        page.fillCompose("Search sights and UNESCO places", "Colosseum")
        val colosseumPoint = page.locator("$CURATED_COLOSSEUM_RESULT")
        assertThat(colosseumPoint).containsText("Colosseum Amphitheatre")
        val colosseumCatalogue = page.locator("[id^='explore-result-']:not($CURATED_COLOSSEUM_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(colosseumCatalogue).containsText("UNESCO")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("0 of 2 here")

        page.locator("#explore-sheet-expand").clickComposeAndDismiss()
        page.locator("#explore-sight-map").waitFor(
            Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        )
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()

        // Full list shares the Compose text state across modes. Use actual editor input
        // and require the precise visible row, rather than a hidden copy in the old sheet.
        val fullListSearch = page.locator("#explore-omni-search")
        fullListSearch.clickComposeInMainList()
        page.keyboard().press("ControlOrMeta+A")
        page.keyboard().type("Machu Picchu")
        assertThat(fullListSearch).hasValue("Machu Picchu")
        val exactFullListResult = page.locator("#explore-place-list $CURATED_MACHU_PICCHU_RESULT")
        assertThat(exactFullListResult).isVisible()

        // The native editor is removed while a Compose popup may overlap it.
        page.locator("#explore-sort-toggle").clickCompose()
        assertThat(fullListSearch).hasCount(0)
        page.keyboard().press("Escape")
        assertThat(fullListSearch).hasValue("Machu Picchu")

        // A dismissed menu must not intercept this real click and switch the sort mode.
        // Returning via Show map also exits FULL and frames the filtered result.
        page.locator("#explore-toggle-map").clickCompose()
        assertThat(page.locator("#explore-sort-toggle")).containsText("Prominence")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-sheet-expand").waitFor()
        val citadel = page.locator(CURATED_MACHU_PICCHU_RESULT)
        assertThat(citadel).containsText("Machu Picchu Citadel")
        val sanctuary = page.locator("[id^='explore-result-']:not($CURATED_MACHU_PICCHU_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Machu Picchu"))
        assertThat(sanctuary).containsText("UNESCO")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("0 of 2 here")
    }

    @Test
    @Tag("smoke")
    fun `signature art is visible for the three approved sights`() = withFailureArtifact {
        for ((name, key) in listOf("Eiffel Tower" to "eiffel", "Taj Mahal" to "taj-mahal")) {
            // Each artwork scenario starts on the canonical hub at a known viewport.
            page.setViewportSize(1440, 1000)
            page.navigate("$webBaseUrl/#/explore")
            page.waitForCondition { page.url().endsWith("#/explore") }
            page.locator("#explore-omni-search").waitFor()
            val oldRow = page.locator("[id='explore-result-sight:machu-picchu']")
            page.fillCompose("Search countries, cities, sights or airports", "Machu Picchu")
            assertThat(oldRow).isVisible()
            // Change the query in place so the new result must replace an already visible row.
            page.fillCompose("Search countries, cities, sights or airports", name)
            val row = page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText(name)).first()
            row.waitFor()
            assertThat(oldRow).hasCount(0)
            page.locator("[id^='explore-result-'][id$='-art-ready-ghost']")
                .filter(Locator.FilterOptions().setHasText(name)).first().waitFor()
            if (key == "eiffel") captureEvidence("signature-eiffel-search-dark")
            else captureEvidence("signature-taj-mahal-search-dark")
            val mapMarker = page.locator(
                if (key == "eiffel") "#explore-map-art-sight-eiffel-tower"
                else "#explore-map-art-sight-taj-mahal, #explore-map-art-unesco-252, #explore-map-art-unesco-0252"
            ).first()
            mapMarker.waitFor()
            page.locator("#explore-sight-map").scrollComposeIntoView()
            if (key == "eiffel") captureEvidence("signature-explore-eiffel-map-dark")
            else captureEvidence("signature-explore-taj-mahal-map-dark")
            page.setViewportSize(390, 844)
            mapMarker.waitFor()
            prepareSignatureEvidence(page.locator("#explore-sight-map"))
            if (key == "eiffel") captureEvidence("signature-explore-eiffel-map-phone-dark")
            else captureEvidence("signature-explore-taj-mahal-map-phone-dark")
            // Open from the visible phone map before resizing: a desktop row can move
            // under the pointer while the responsive Compose tree is being rebuilt.
            mapMarker.clickCompose()
            page.locator("[id^='explore-preview-open-']").clickCompose()
            page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
            page.setViewportSize(1440, 1000)
            page.locator("#entity-name").filter(Locator.FilterOptions().setHasText(name)).waitFor()
            page.locator("#entity-place-art-ready-ghost").waitFor()
            page.locator("#entity-no-visits").waitFor()
            if (key == "eiffel") captureEvidence("signature-eiffel-ghost-detail-dark")
            else captureEvidence("signature-taj-mahal-ghost-detail-dark")
            page.locator("#entity-mark-visited").clickCompose()
            page.locator("#checkin-confirm").clickCompose()
            page.getByText("Marked as visited").waitFor()
            page.locator("#entity-place-art-ready-inked").waitFor()
            if (key == "eiffel") captureEvidence("signature-eiffel-inked-detail-dark")
            else captureEvidence("signature-taj-mahal-inked-detail-dark")
            prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-map-dark")
            else captureEvidence("signature-taj-mahal-map-dark")
            page.setViewportSize(390, 844)
            prepareSignatureEvidence(page.locator("#entity-place-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-phone-dark")
            else captureEvidence("signature-taj-mahal-phone-dark")
            prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-detail-map-phone-dark")
            else captureEvidence("signature-taj-mahal-detail-map-phone-dark")
        }
    }

    @Test
    @Tag("smoke")
    fun `a border sight can be marked visited in both countries as one visit that can be edited`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Matterhorn")).first().clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-place-art-ready-ghost").waitFor()
        captureEvidence("signature-matterhorn-ghost-detail-dark")
        val context = page.locator("#entity-map-country-context")
        context.waitFor()
        assertTrue(context.innerText().contains("Switzerland") && context.innerText().contains("Italy"))
        // Rarity provenance is still accessible, but must not clutter the default card.
        assertEquals(0, page.locator("#entity-because").count())
        page.locator("#entity-rarity-details").clickCompose()
        page.locator("#entity-because").waitFor()
        page.locator("#entity-rarity-details").clickCompose()
        page.locator("#entity-because").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))

        page.locator("#entity-mark-visited").clickCompose()
        page.locator("#checkin-sheet").waitFor()
        // Both country sides can be ticked; confirming stays disabled until at least one is.
        val sides = page.locator("[id^='checkin-side-']")
        sides.nth(0).clickCompose()
        sides.nth(1).clickCompose()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        page.locator("#entity-place-art-ready-inked").waitFor()
        continueInkInMoment()
        captureEvidence("signature-matterhorn-inked-detail-dark")
        prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
        captureEvidence("signature-matterhorn-map-dark")
        page.setViewportSize(390, 844)
        prepareSignatureEvidence(page.locator("#entity-place-art-ready-inked"))
        captureEvidence("signature-matterhorn-phone-dark")
        prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
        captureEvidence("signature-matterhorn-detail-map-phone-dark")
        page.setViewportSize(1440, 1000)
        // One visit that lists both countries, not one visit per country.
        page.locator("#entity-visit-sides").waitFor()
        assertEquals(1, page.locator("#entity-visit").count())
        org.junit.jupiter.api.Assertions.assertTrue(page.locator("#entity-visit-sides").innerText().contains(" · "))

        // Editing opens inline (a dialog broke Compose Web's focus restore after the reload) and saving leaves no page error.
        page.locator("[id^='entity-visit-edit-']").first().clickCompose()
        page.locator("#visit-edit-sheet").waitFor()
        // The visit and its countries load asynchronously; the pre-ticked country list means everything is ready to save.
        page.getByText("Tick every country this visit counts for.").waitFor()
        // Picking a date and then "Not sure when" removes the chip and the button that hold focus; that must not crash Compose Web.
        page.locator("[id^='visit-edit-year-']").first().clickCompose()
        page.locator("#visit-edit-month-1").clickCompose()
        page.locator("#visit-edit-clear-date").clickCompose()
        page.getByText("No date will be recorded for this visit.").waitFor()
        page.locator("#visit-edit-save").clickCompose()
        page.getByText("Visit updated").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `attraction card shows a separate achievement checklist that survives reload and can be undone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Matterhorn")).first().clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#sightach-checklist").waitFor()
        page.locator("#sightach-art-summit").waitFor()
        page.locator("#sightach-art-riffelsee-reflection").waitFor()
        page.getByText("0 of 8 confirmed").waitFor()
        // Every Matterhorn milestone has an exact point, so each offers a Navigate button.
        page.locator("#sightach-navigate-summit").waitFor()
        page.locator("#sightach-navigate-riffelsee-reflection").waitFor()

        page.locator("#sightach-confirm-summit").clickCompose()
        page.locator("#sightach-confirmed-summit").waitFor()
        page.getByText("1 of 8 confirmed").waitFor()
        // A confirmation is not a visit.
        page.locator("#entity-no-visits").waitFor()

        page.reload()
        page.locator("#sightach-confirmed-summit").waitFor()
        page.getByText("1 of 8 confirmed").waitFor()

        page.locator("#sightach-undo-summit").clickCompose()
        page.locator("#sightach-confirm-summit").waitFor()
        page.getByText("0 of 8 confirmed").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `country card compares the saved definition with every category on and changes nothing`() = withFailureArtifact {
        // A collected country is what the Overview shows flags for: mark one sight in Italy first (as the memory hunt test does).
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        page.locator("#entity-mark-visited").clickCompose()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        assertThat(page.locator("#ink-in-moment")).isVisible()

        // A same-document route change must discard the previous attraction's popup.
        page.navigate("$webBaseUrl/#/overview")
        page.getByText("Your travel in numbers").waitFor()
        assertThat(page.locator("#ink-in-moment")).hasCount(0)
        val flag = page.locator("#overview-flag-IT")
        val evidence = listOf("overview-flag-shelf-filter-wide" to (1440 to 1000), "overview-flag-shelf-filter-phone" to (390 to 844))
        for ((view, viewport) in evidence) {
            if (!evidenceRequested(view)) continue
            val original = checkNotNull(page.viewportSize())
            val phone = viewport.first < 520
            val safeInset = if (phone) 104.0 else 10.0
            page.setViewportSize(viewport.first, viewport.second)
            val shelf = page.locator("#overview-flag-collection")
            val tier = shelf.locator("#overview-flag-tier-common")
            // This is a multi-viewport capture in the same desktop context.
            // Keep real pointer input; changing its size does not enable touchscreen.
            fun selectTier() = tier.clickComposeInMainList()
            fun selected() = tier.getAttribute("aria-selected") == "true" || tier.getAttribute("aria-checked") == "true"
            shelf.scrollComposeIntoView(safeInset)
            selectTier()
            page.waitForCondition { selected() && flag.count() == 1 }
            flag.scrollComposeIntoView(safeInset)
            page.waitForCondition {
                val shelfBox = shelf.boundingBox() ?: return@waitForCondition false
                val flagBox = flag.boundingBox() ?: return@waitForCondition false
                shelfBox.y >= 0.0 && flagBox.y + flagBox.height <= viewport.second - safeInset
            }
            if (phone) captureEvidence("overview-flag-shelf-filter-phone") else captureEvidence("overview-flag-shelf-filter-wide")
            selectTier()
            page.waitForCondition { !selected() && flag.count() == 1 }
            page.setViewportSize(original.width, original.height)
        }
        flag.clickCompose()
        page.locator("#overview-country-definition").waitFor()
        val savedBefore = page.locator("#overview-country-counted").innerText()
        val factsToggle = page.locator("#overview-country-facts-toggle")
        val facts = page.locator("#overview-country-facts-toggle-content")
        assertEquals(0, facts.count(), "Secondary country facts start collapsed")
        val card = page.locator("#overview-country-panel")
        val hover = page.locator("#overview-flag-hover-name")
        assertTrue(hover.count() == 0 || !hover.innerText().contains("Italy"), "Selected flag must not repeat the card identity")
        fun frameCountryCard(bottomInset: Double) {
            factsToggle.scrollComposeIntoView(bottomInset)
            card.scrollComposeIntoView(bottomInset)
            val title = checkNotNull(page.locator("#overview-country-name").boundingBox())
            val bottom = checkNotNull(factsToggle.boundingBox())
            assertTrue(title.y >= 0 && bottom.y + bottom.height <= checkNotNull(page.viewportSize()).height - bottomInset,
                "Country screenshot must include both identity and the final disclosure")
        }
        if (evidenceRequested("country-card-summary-wide")) {
            frameCountryCard(10.0)
            captureEvidence("country-card-summary-wide")
        }
        if (evidenceRequested("country-card-summary-phone")) {
            val wide = checkNotNull(page.viewportSize())
            page.setViewportSize(390, 844)
            frameCountryCard(160.0)
            captureEvidence("country-card-summary-phone")
            page.setViewportSize(wide.width, wide.height)
        }
        factsToggle.clickComposeInMainList()
        facts.waitFor()
        factsToggle.clickComposeInMainList()
        facts.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(0, page.locator("#overview-country-compare-toggle").count(), "Definition tools start collapsed")
        val definitionToggle = page.locator("#overview-country-definition-toggle")
        val definitionContent = page.locator("#overview-country-definition-toggle-content")
        // A DOM .focus() on the semantics overlay does not establish Compose canvas focus.
        // Establish focus via a real pointer activation, then exercise the actual keyboard
        // behavior without moving focus programmatically between keys.
        definitionToggle.clickComposeInMainList()
        definitionContent.waitFor()
        page.keyboard().press("Space")
        definitionContent.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Enter")
        definitionContent.waitFor()
        // Italy has no quick definition switches: Tab must enter the read-only comparison.
        assertEquals(0, definitionContent.locator("[id^='overview-country-definition-']").count(),
            "Keyboard fixture must have only the comparison action")
        page.keyboard().press("Tab")
        page.keyboard().press("Enter")
        val compare = page.locator("#overview-country-compare")
        compare.waitFor()
        page.keyboard().press("Space")
        compare.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Shift+Tab")
        page.keyboard().press("Space")
        definitionContent.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Enter")
        definitionContent.waitFor()
        page.locator("#overview-country-compare-toggle").clickComposeInMainList()
        compare.waitFor()
        assertEquals(0, page.locator("#overview-country-compare-unavailable").count())
        page.locator("#overview-country-compare-saved").waitFor()
        page.locator("#overview-country-compare-other").waitFor()
        // Read only: opening the comparison leaves the saved status exactly as it was.
        assertEquals(savedBefore, page.locator("#overview-country-counted").innerText())
        // Bring the open panel to the top of the view so the evidence shows the panel, not only its toggle. The toggle is
        // scrolled to, not a tile: the tiles are recreated when the layout switches between side by side and stacked.
        if (evidenceRequested("country-compare-wide-dark")) {
            page.locator("#overview-country-compare-toggle").evaluate("el => el.scrollIntoView({ block: 'start' })")
            captureEvidence("country-compare-wide-dark")
        }

        // Phone width in the dark theme, the same open panel; wait for the stacked tiles to attach again before capturing.
        page.setViewportSize(390, 844)
        page.locator("#overview-country-compare-other").waitFor()
        if (evidenceRequested("country-compare-phone-dark")) {
            page.locator("#overview-country-compare-toggle").evaluate("el => el.scrollIntoView({ block: 'start' })")
            captureEvidence("country-compare-phone-dark")
        }
    }
}

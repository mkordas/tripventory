package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Atlas filters on a fresh phone viewport and the canonical collection handoff. */
class ExploreFiltersWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country picker is bounded searchable and clear remains outside it`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        // The initial map shell can shift as the published catalogue replaces its loading state.
        page.locator("[id^='explore-result-']").first().waitFor()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        val picker = page.locator("#explore-facet-picker-country")
        assertThat(picker).isVisible()
        page.fillCompose("Find an option", "Cote", testTagOverride = "explore-facet-search")
        assertThat(page.locator("#explore-filter-country-CIV")).containsText("Côte d’Ivoire")
        captureEvidence("explore-country-accent-match-phone")
        page.fillCompose("Find an option", "France", testTagOverride = "explore-facet-search")
        assertThat(page.locator("#explore-filter-country-FRA")).containsText("France")
        assertThat(page.locator("#explore-filter-country-ITA")).hasCount(0)
        captureEvidence("explore-country-filter-phone")
        page.locator("#explore-filter-country-FRA").clickComposeInMainList()
        // Clear filters joins the compact flow row after the selection. Wait for that layout
        // before targeting Done so the real pointer click cannot land at its old position.
        assertThat(page.locator("#explore-filter-bar #explore-filter-clear")).isVisible()
        page.locator("#explore-facet-done").clickComposeInMainList()
        assertThat(picker).isHidden()
        assertThat(page.locator("#explore-filter-bar")).isHidden()
        val summary = page.locator("#explore-compact-filter-summary")
        assertThat(summary).containsText("France")
        assertThat(page.locator("#explore-filter-toggle")).containsText("1")
        assertThat(page.locator("#explore-sight-map")).isVisible()
        captureEvidence("explore-filter-applied-phone")
        // Dismissed phone panels must hand focus back to the persistent Filters toggle.
        page.keyboard().press("Space")
        assertThat(page.locator("#explore-filter-bar")).isVisible()
        page.keyboard().press("Space")
        assertThat(page.locator("#explore-filter-bar")).isHidden()
        val clear = page.locator("#explore-filter-clear")
        assertThat(clear).isVisible()
        clear.clickCompose()
        assertThat(clear).hasCount(0)
        assertThat(summary).isHidden()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone country search can recover an empty result without clearing filters`() = withFailureArtifact {
        openEmptyCountrySearch()
        captureEvidence("explore-country-search-empty-phone")
        clearEmptyCountrySearch()
    }

    @Test
    @Tag("smoke")
    fun `desktop country search can recover an empty result without clearing filters`() = withFailureArtifact {
        openEmptyCountrySearch()
        captureEvidence("explore-country-search-empty-wide")
        clearEmptyCountrySearch()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `One Away handoff shows the held places and back restores the map`() = withFailureArtifact {
        val heldId = seedOneAwayNationalPark()
        openMissingWorldIconsOnMap()
        // Establish a real non-top map offset before switching via the external hash.
        val toolbar = page.locator("#explore-phone-toolbar")
        // Frame the map toolbar as test setup; the handoff does not promise a
        // particular inherited scroll offset before the external deep link.
        toolbar.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(toolbar).isVisible()
        val mapList = page.locator("#main-scroll-list")
        val mapViewport = checkNotNull(mapList.boundingBox())
        val toolbarAtTop = checkNotNull(toolbar.boundingBox())
        assertTrue(toolbarAtTop.y >= mapViewport.y - 1.0 &&
            toolbarAtTop.y + toolbarAtTop.height <= mapViewport.y + mapViewport.height,
            "The phone toolbar must be fully visible before establishing a non-top map offset")
        page.mouse().move(mapViewport.x + 12.0, mapViewport.y + mapViewport.height / 2.0)
        page.mouse().wheel(0.0, mapViewport.height * 1.5)
        var stableScrolledSince = 0L
        page.waitForCondition {
            val viewport = mapList.boundingBox()
            val toolbarCount = toolbar.count()
            if (viewport == null || toolbarCount > 1) {
                stableScrolledSince = 0L
                return@waitForCondition false
            }
            val bounds = if (toolbarCount == 1) toolbar.boundingBox() else null
            val scrolled = bounds == null || bounds.y + bounds.height <= viewport.y + 1.0 ||
                bounds.height < toolbarAtTop.height * 0.6
            if (!scrolled) {
                stableScrolledSince = 0L
                false
            } else {
                if (stableScrolledSince == 0L) stableScrolledSince = System.nanoTime()
                System.nanoTime() - stableScrolledSince >= 350_000_000L
            }
        }
        // Make the real One Away shelf arrive after the initial collection layout.
        // Its insertion used to move the deep-link heading below the bottom bar.
        var shelf: com.microsoft.playwright.Route? = null
        page.route("**/api/v1/collections/last-members") { route ->
            if (route.request().method() == "GET" && shelf == null) shelf = route else route.resume()
        }
        page.navigate("$webBaseUrl/#/explore/collections")
        page.waitForCondition { shelf != null }
        page.locator("#explore-section-collections").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        page.locator("#explore-world-collections-title").waitFor()
        assertThat(page.locator("#explore-last-members-show-map")).hasCount(0)
        val heldShelf = requireNotNull(shelf)
        val response = page.waitForResponse({ it.request() === heldShelf.request() }) { heldShelf.resume() }
        assertTrue(response.ok(), "Last-member shelf request failed: HTTP ${response.status()}")
        val rows = JsonParser.parseString(response.text()).asJsonArray
        val showOnMap = page.locator("#explore-last-members-show-map")
        val heldIds = rows.map { it.asJsonObject.get("geoEntityId").asString }.toSet()
        assertTrue(heldId in heldIds, "The real last-member response must contain the held Yellowstone visit")
        assertThat(showOnMap).isVisible()
        page.locator("#explore-world-collections-title").waitFor()
        page.locator("#explore-sets-loading").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))

        // Collection rows can change the scroll geometry while the shelf settles.
        // Match the actual viewport continuously before issuing one pointer click.
        val nav = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val bottomInset = requireNotNull(page.viewportSize()).height - nav.y + 8.0
        waitForCollectionsAnchor(nav.y)
        // One Away lives above the legacy anchor. A real user scroll is needed;
        // the bounded helper checks the resulting canvas position before clicking.
        val collectionsViewport = checkNotNull(mapList.boundingBox())
        page.mouse().move(collectionsViewport.x + 12.0, collectionsViewport.y + collectionsViewport.height / 2.0)
        page.mouse().wheel(0.0, -collectionsViewport.height)
        showOnMap.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        captureEvidence("explore-hunt-collections-phone")
        showOnMap.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore") }
        assertTrue(heldIds.none { page.url().contains(it) }, "Private hunt IDs must not enter the route")
        val back = page.locator("#explore-hunt-back")
        assertThat(back).isVisible()
        val results = page.locator("#explore-place-list [id^='explore-result-']")
        page.waitForCondition { results.count() == heldIds.size }
        heldIds.forEach { id ->
            assertThat(page.locator("#explore-place-list [id^='explore-result-$id']")).hasCount(1)
        }
        // Frame the actual return control, not a crop that leaves its label outside the viewport.
        back.scrollComposeInMainList()
        val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        val backBounds = checkNotNull(back.boundingBox())
        assertTrue(backBounds.y >= list.y - 1.0 && backBounds.y + backBounds.height <= list.y + list.height + 1.0,
            "The complete hunt return control must be inside the actual main viewport")
        assertThat(page.locator("#explore-sight-map")).isVisible()
        captureEvidence("explore-hunt-lens-phone")

        back.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertThat(back).hasCount(0)
        val summary = page.locator("#explore-compact-filter-summary")
        assertThat(summary).containsText("World Icons")
        assertThat(summary).containsText("Not been")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country deep link waits for late editable collection members`() = withFailureArtifact {
        exerciseDelayedCountryAnchor(interrupt = false)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a user scroll cancels a pending country deep link anchor`() = withFailureArtifact {
        exerciseDelayedCountryAnchor(interrupt = true)
    }

    private fun exerciseDelayedCountryAnchor(interrupt: Boolean) {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val created = httpClient.send(
            backendRequest("/api/v1/collections")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"name":"Delayed country anchor"}""")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(201, created.statusCode())
        val collectionId = JsonParser.parseString(created.body()).asJsonObject.get("id").asString
        val fixture = httpClient.send(
            backendRequest("/api/v1/collections/d706dc96-765b-55ce-9e37-f07e7747af39/members").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, fixture.statusCode())
        val members = JsonParser.parseString(fixture.body()).asJsonArray.take(4).map { it.asJsonObject.get("geoEntityId").asString }
        assertEquals(4, members.size)
        members.forEach { id ->
            val add = httpClient.send(
                backendRequest("/api/v1/collections/$collectionId/members/$id")
                    .PUT(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(204, add.statusCode())
        }
        var heldPage: com.microsoft.playwright.Route? = null
        page.route("**/api/v1/collections/$collectionId/members*") { route ->
            if (route.request().method() == "GET" && heldPage == null) heldPage = route else route.resume()
        }
        page.navigate("$webBaseUrl/#/explore/countries")
        page.waitForCondition { heldPage != null }
        val country = page.locator("#explore-section-countries")
        country.waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        if (interrupt) {
            val marker = page.locator("#explore-world-collections-title")
            val scroll = requireNotNull(page.locator("#main-scroll-list").boundingBox())
            val before = requireNotNull(marker.boundingBox()).y
            // A real wheel movement while the member response is held, not a
            // programmatic scroll or a synthetic Compose callback.
            page.mouse().move(scroll.x + scroll.width / 2.0, scroll.y + scroll.height / 2.0)
            page.mouse().wheel(0.0, 160.0)
            page.waitForCondition { marker.boundingBox()?.let { kotlin.math.abs(it.y - before) > 10.0 } == true }
        }
        val response = page.waitForResponse({ it.request() === requireNotNull(heldPage).request() }) {
            requireNotNull(heldPage).resume()
        }
        assertTrue(response.ok(), "Real collection page must be loaded")
        val pageBody = JsonParser.parseString(response.text()).asJsonObject
        assertEquals(4, pageBody.getAsJsonArray("items").size())
        var previous: Double? = null
        var since = 0L
        page.waitForCondition {
            val box = country.boundingBox() ?: return@waitForCondition false
            val list = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
            val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            val current = box.y
            val inView = box.height > 0 && current >= maxOf(0.0, list.y) && current + box.height <= nav.y
            if (inView == interrupt) {
                previous = null
                return@waitForCondition false
            }
            if (previous == null || kotlin.math.abs(requireNotNull(previous) - current) >= 1.0) since = System.nanoTime()
            previous = current
            System.nanoTime() - since >= 700_000_000L
        }
    }

    /** Use the published collection and normal visit API, never a fabricated shelf or catalogue. */
    private fun seedOneAwayNationalPark(): String {
        val collectionId = "d706dc96-765b-55ce-9e37-f07e7747af39"
        val response = httpClient.send(
            backendRequest("/api/v1/collections/$collectionId/members")
                .header("Accept-Language", "en")
                .timeout(Duration.ofSeconds(15)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, response.statusCode(), "National Parks fixture list must load")
        val members = JsonParser.parseString(response.body()).asJsonArray.map { it.asJsonObject }
        assertTrue(members.size >= 2 && members.all { it.get("entityType").asString == "ATTRACTION" },
            "Expected a real, nontrivial attraction collection")
        val held = members.single { it.get("name").asString.contains("Yellowstone", ignoreCase = true) }
        val heldId = held.get("geoEntityId").asString
        assertTrue(!held.get("visited").asBoolean, "Fixture reset must leave Yellowstone unvisited")
        members.filter { it.get("geoEntityId").asString != heldId && !it.get("visited").asBoolean }.forEach { member ->
            val id = member.get("geoEntityId").asString
            val visit = httpClient.send(
                backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                        """{"geoEntityId":"$id","precision":"UNKNOWN","firstVisitOnly":true}"""
                    )).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(201, visit.statusCode(), "Could not seed real park visit $id: ${visit.body()}")
        }
        return heldId
    }

    private fun openEmptyCountrySearch() {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        page.fillCompose("Find an option", "France", testTagOverride = "explore-facet-search")
        page.locator("#explore-filter-country-FRA").clickComposeInMainList()
        page.fillCompose("Find an option", "no-matching-country-000", testTagOverride = "explore-facet-search")
        assertThat(page.locator("[id^='explore-filter-country-']")).hasCount(0)
        assertThat(page.locator("#explore-facet-search-reset")).isVisible()
    }

    private fun clearEmptyCountrySearch() {
        val reset = page.locator("#explore-facet-search-reset")
        reset.clickComposeInMainList()
        assertThat(reset).hasCount(0)
        assertThat(page.locator("[id^='explore-filter-country-']").first()).isVisible()
        assertThat(page.locator("#explore-facet-picker-country")).isVisible()
        // Do not refocus via fillCompose: the clear action must return keyboard input itself.
        // Send one real input event so the Compose canvas bridge cannot reorder a synthetic zero-delay key burst.
        page.keyboard().insertText("France")
        assertThat(page.locator("#explore-filter-country-FRA")).isVisible()
        assertThat(page.locator("#explore-filter-country-ITA")).hasCount(0)
        page.locator("#explore-facet-done").clickComposeInMainList()
        assertThat(page.locator("#explore-compact-filter-summary")).containsText("France")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone can undo clearing collection filters and current search`() = withFailureArtifact {
        clearCollectionFiltersForUndo()
        captureEvidence("explore-undo-filters-phone")
        restoreClearedCollectionFilters()
    }

    @Test
    @Tag("smoke")
    fun `desktop can undo clearing collection filters and current search`() = withFailureArtifact {
        clearCollectionFiltersForUndo()
        captureEvidence("explore-undo-filters-wide")
        restoreClearedCollectionFilters()
    }

    private fun clearCollectionFiltersForUndo() {
        openMissingWorldIconsOnMap()
        val summary = page.locator("#explore-compact-filter-summary")
        assertThat(summary).containsText("World Icons")
        assertThat(summary).containsText("Not been")
        // The collection handoff can retain the Compose scroll position on a phone.
        // Frame the visible toolbar first: Playwright cannot scroll the clipped HTML
        // overlay back into the Compose viewport on its own.
        page.locator("#explore-search-placeholder").scrollComposeInMainList()
        val search = page.locator("#explore-omni-search")
        assertThat(search).isVisible()
        page.fillCompose("Search sights and UNESCO places", "Colosseum", testTagOverride = "explore-omni-search")
        assertThat(search).hasValue("Colosseum")
        val searchClear = page.locator("#explore-search-clear")
        assertThat(searchClear).isVisible()
        page.locator("#explore-filter-clear").clickComposeInMainList()
        val undo = page.locator("#explore-undo-filter-clear")
        assertThat(undo).containsText("Restore filters")
        assertThat(undo).isVisible()
        assertThat(summary).isHidden()
        assertThat(searchClear).hasCount(0)
    }

    private fun waitForCollectionsAnchor(mobileNavTop: Double?) {
        val list = page.locator("#main-scroll-list")
        // A direct Collections hash intentionally brings the legacy section heading
        // into view (normal tab entry opens the hub at the top). Wait for that real
        // anchor to settle before any wheel input; otherwise its delayed bringIntoView
        // can undo the user's scroll and move the click onto a different card.
        val anchor = page.locator("#explore-section-collections")
        val header = page.locator("#global-header")
        var priorAnchorY: Double? = null
        var stableAnchorSince = 0L
        page.waitForCondition {
            val viewport = list.boundingBox()
            val bounds = if (anchor.count() == 1) anchor.boundingBox() else null
            val headerBounds = if (header.count() == 1) header.boundingBox() else null
            val bottom = viewport?.let { minOf(it.y + it.height, mobileNavTop ?: Double.POSITIVE_INFINITY) }
            // The legacy section label must actually be on screen, not just mounted
            // in the accessibility tree. On a phone the top header must be out of view.
            if (viewport == null || bounds == null || bottom == null || bounds.height <= 0.0 ||
                bounds.y < viewport.y - 1.0 || bounds.y + bounds.height > bottom + 1.0 ||
                (mobileNavTop != null && headerBounds != null && headerBounds.y + headerBounds.height > viewport.y + 1.0)
            ) {
                priorAnchorY = null
                stableAnchorSince = 0L
                false
            } else {
                if (priorAnchorY == null || kotlin.math.abs(requireNotNull(priorAnchorY) - bounds.y) >= 1.0) {
                    priorAnchorY = bounds.y
                    stableAnchorSince = System.nanoTime()
                }
                System.nanoTime() - stableAnchorSince >= 350_000_000L
            }
        }
    }

    private fun openMissingWorldIconsOnMap() {
        // The user entering Collections through its tab opens the hub at the top.
        // The separate One Away scenario exercises the legacy external-hash anchor.
        page.navigate("$webBaseUrl/#/explore")
        assertThat(page.locator("#explore-map-screen")).isVisible()
        val collectionsTab = page.locator("#explore-tab-collections")
        val members = page.waitForResponse({ it.url().endsWith("/api/v1/collections/last-members") }) {
            collectionsTab.clickComposeInMainList(minimumStableMillis = 350L)
        }
        page.waitForCondition { page.url().endsWith("#/explore/collections") }
        assertTrue(members.ok(), "Last-member shelf request failed: HTTP ${members.status()}")
        val shelf = page.locator("#explore-last-members")
        if (JsonParser.parseString(members.text()).asJsonArray.size() == 0) {
            assertThat(shelf).hasCount(0)
        } else {
            assertThat(shelf).isVisible()
        }
        val icons = page.locator("#world-set-unesco-sights")
        assertThat(icons).containsText("World Icons")
        assertThat(page.locator("#world-set-unesco-heritage")).containsText("UNESCO World Heritage")
        assertThat(page.locator("#explore-unesco-loading")).hasCount(0)
        assertThat(page.locator("#explore-sets-loading")).hasCount(0)

        // The normal tab does not schedule an unrelated deep-link scroll. Frame the exact
        // World Icons button after all the independent loads and its actual shelf state settle.
        val mobileNav = page.locator("#main-bottom-navigation")
        val navTop = if (mobileNav.count() == 1) mobileNav.boundingBox()?.y else null
        val bottomInset = navTop?.let { requireNotNull(page.viewportSize()).height - it + 8.0 } ?: 0.0
        val action = icons.locator("#explore-set-map-unesco-sights")
        val missing = icons.locator("#explore-set-map-unesco-sights-missing")
        assertThat(missing).hasCount(0)
        assertThat(page.locator("#world-set-unesco-heritage #explore-set-map-unesco-heritage-missing")).hasCount(0)
        action.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertThat(missing).isVisible()
        assertThat(page.locator("#world-set-unesco-heritage #explore-set-map-unesco-heritage-missing")).hasCount(0)
        missing.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore") }
    }

    private fun restoreClearedCollectionFilters() {
        val undo = page.locator("#explore-undo-filter-clear")
        val summary = page.locator("#explore-compact-filter-summary")
        val searchClear = page.locator("#explore-search-clear")
        undo.clickComposeInMainList()
        assertThat(undo).hasCount(0)
        assertThat(summary).containsText("World Icons")
        assertThat(summary).containsText("Not been")
        assertThat(searchClear).isVisible()
        assertThat(
            page.locator("#explore-place-list [id^='explore-result-']")
                .filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Colosseum")).first()
        ).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `World Icons missing handoff opens the Atlas with public filters`() = withFailureArtifact {
        openMissingWorldIconsOnMap()
        assertThat(page.locator("#explore-map-screen")).isVisible()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-facet-status")).containsText("Not been")
        val set = page.locator("#explore-facet-set")
        assertThat(set).containsText("1")
        val summary = page.locator("#explore-compact-filter-summary")
        assertThat(summary).containsText("World Icons")
        assertThat(summary).containsText("Not been")
        assertThat(page.locator("#explore-filter-clear")).hasCount(1)
        captureEvidence("explore-set-scope-wide")
        set.clickComposeInMainList()
        page.locator("#explore-facet-done").clickComposeInMainList()
        assertThat(page.locator("#explore-facet-picker-set")).isHidden()
        assertThat(set).containsText("1")
        // The same keyboard action reopens the initiating facet, not the toolbar or search.
        page.keyboard().press("Space")
        assertThat(page.locator("#explore-facet-picker-set")).isVisible()
    }
}

package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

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
        openMissingWorldIconsOnMap()
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/collections/last-members") }) {
            page.navigate("$webBaseUrl/#/explore/collections")
        }
        assertTrue(response.ok(), "Last-member shelf request failed: HTTP ${response.status()}")
        val rows = JsonParser.parseString(response.text()).asJsonArray
        val showOnMap = page.locator("#explore-last-members-show-map")
        if (rows.size() == 0) {
            assertThat(showOnMap).hasCount(0)
            return@withFailureArtifact
        }

        showOnMap.clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore") }
        val heldId = rows.first().asJsonObject.get("geoEntityId").asString
        assertTrue(!page.url().contains(heldId), "Private hunt IDs must not enter the route")
        val back = page.locator("#explore-hunt-back")
        assertThat(back).isVisible()
        val results = page.locator("#explore-place-list [id^='explore-result-']")
        page.waitForCondition { results.count() == rows.size() }
        captureEvidence("explore-hunt-lens-phone")

        back.clickComposeInMainList()
        assertThat(back).hasCount(0)
        val summary = page.locator("#explore-compact-filter-summary")
        assertThat(summary).containsText("World Icons")
        assertThat(summary).containsText("Not been")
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

    private fun openMissingWorldIconsOnMap() {
        // Independent Collections loads can move both map buttons after a locator is attached.
        // Settle the two catalogue cards and the asynchronously inserted shelf before one real click.
        val members = page.waitForResponse({ it.url().endsWith("/api/v1/collections/last-members") }) {
            page.navigate("$webBaseUrl/#/explore/collections")
        }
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

        icons.locator("#explore-set-map-unesco-sights").clickComposeInMainList()
        val missing = icons.locator("#explore-set-map-unesco-sights-missing")
        assertThat(missing).isVisible()
        missing.clickComposeInMainList()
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

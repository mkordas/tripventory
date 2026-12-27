package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Phone Explore first viewport, hidden research tools and empty-filter recovery (TV-1022). */
class ExploreNoMatchWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Explore fits the map and ten discovery results and hides research tools`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val viewport = checkNotNull(page.viewportSize())
        val mapBox = checkNotNull(page.locator("#explore-sight-map").boundingBox())
        val headerBox = checkNotNull(page.locator("#explore-phone-header").boundingBox())
        val toolbarBox = checkNotNull(page.locator("#explore-phone-toolbar").boundingBox())
        val navBox = checkNotNull(page.locator("#navigation-explore").boundingBox())

        // A compact map leaves room for ten full-width destinations before scrolling.
        assertTrue(mapBox.height >= 150 && mapBox.height < viewport.height * 0.4)
        val results = page.locator("[id^='explore-result-']")
        results.nth(9).waitFor()
        val tenth = checkNotNull(results.nth(9).boundingBox())
        assertTrue(tenth.width >= viewport.width * .8, "Each phone result must occupy its own row")
        assertTrue(tenth.y + tenth.height <= navBox.y + 1.0, "Ten places must fit above navigation")
        assertTrue(headerBox.y + headerBox.height <= toolbarBox.y + 1.0, "Header row must sit above toolbar row")
        assertTrue(toolbarBox.y + toolbarBox.height <= mapBox.y + 1.0, "Toolbar row must sit above map")
        assertTrue(mapBox.y + mapBox.height <= navBox.y + 1.0, "Map must fit above mobile navigation")

        // Search, locate, shuffle and the folded filter control share one single toolbar row.
        val searchBox = checkNotNull(page.locator("#explore-omni-search").boundingBox())
        for (id in listOf("explore-lens-around", "explore-lens-surprise", "explore-filter-toggle")) {
            val controlBox = checkNotNull(page.locator("#$id").boundingBox())
            assertTrue(
                controlBox.y <= searchBox.y + searchBox.height && controlBox.y + controlBox.height >= searchBox.y,
                "Control $id must sit on the single phone toolbar row",
            )
        }

        // Folded controls and set chips stay off the root toolbar until the filter sheet opens.
        assertThat(page.locator("#explore-sort-toggle")).hasCount(0)
        assertThat(page.locator("#explore-toggle-map")).hasCount(0)
        assertThat(page.locator("#explore-unesco-filter-toggle")).hasCount(0)
        assertThat(page.locator("#explore-layer-cities")).hasCount(0)
        assertThat(page.locator("#explore-dream-map-toggle")).hasCount(0)

        // D4: Production/flag-off builds never show the research preview chip.
        assertThat(page.locator("#explore-candidate-preview-toggle")).hasCount(0)
        assertThat(page.getByText("World sights preview")).hasCount(0)

        // Opening the folded control reveals Sort, Full list, UNESCO, Cities and Dream Map inside the filter sheet.
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-phone-filter-sheet-controls")).isVisible()
        assertThat(page.locator("#explore-sort-toggle")).isVisible()
        assertThat(page.locator("#explore-toggle-map")).isVisible()
        assertThat(page.locator("#explore-unesco-filter-toggle")).isVisible()
        assertThat(page.locator("#explore-layer-cities")).isVisible()
        assertThat(page.locator("#explore-dream-map-toggle")).isVisible()
        assertThat(page.locator("#explore-candidate-preview-toggle")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Explore has only the map and global destinations remain reachable`() = withFailureArtifact {
        for (width in listOf(390, 360)) {
            page.setViewportSize(width, if (width == 360) 800 else 844)
            page.navigate("$webBaseUrl/#/explore/map")
            page.locator("#explore-phone-header").waitFor()
            page.locator("[id^='explore-result-']").first().waitFor()
            assertThat(page.locator("[id^='explore-tab-']")).hasCount(0)
            for (name in listOf("overview", "flights", "road_trips", "explore", "achievements", "album")) {
                val control = page.locator("#navigation-$name")
                val box = checkNotNull(control.boundingBox())
                assertTrue(box.width >= 47 && box.height >= 47 && box.x >= 0 && box.x + box.width <= width + 1)
            }
            page.openVisits()
            page.openOverviewDetails()
            page.locator("#explore-omni-search").scrollComposeInMainList(browserBottomInset = 96.0)
            if (width == 390) captureEvidence("explore-collections-entry-phone")
            else captureEvidence("explore-collections-entry-360-phone")
            page.locator("#navigation-explore").clickCompose()
            page.locator("#explore-map-screen").waitFor()
        }

        for (segment in listOf("collections", "countries")) {
            page.navigate("$webBaseUrl/#/explore/$segment")
            val anchor = page.locator("#explore-section-$segment")
            val viewport = page.locator("#main-scroll-list")
            page.waitForCondition {
                val box = anchor.boundingBox()
                val list = viewport.boundingBox()
                box != null && list != null && box.y >= list.y - 1.0 &&
                    box.y + box.height <= list.y + list.height + 1.0
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `filter with no matching places offers clear filters`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        page.fillCompose("Find an option", "France", testTagOverride = "explore-facet-search")
        page.locator("#explore-filter-country-FRA").clickComposeInMainList()
        // The clear action moves Done after selection. Confirm the applied scope
        // and the restored map viewport before entering the no-match query.
        assertThat(page.locator("#explore-filter-bar #explore-filter-clear")).isVisible()
        page.locator("#explore-facet-done").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#explore-filter-bar")).isHidden()
        assertThat(page.locator("#explore-compact-filter-summary")).containsText("France")
        page.fillCompose("Search countries, cities, sights or airports", "no match xvzz0")
        // The actual painted status exposes its identical localized copy through
        // one live accessibility node, rather than relying on canvas text mirroring.
        val empty = page.locator("#explore-place-list #screen-state-empty")
        assertThat(empty).isVisible()
        assertThat(empty).hasAttribute("aria-label", "No places match these filters")
        assertThat(page.locator("[id^='explore-result-']")).hasCount(0)
        val clear = page.locator("#explore-empty-clear-filters")
        assertThat(clear).isVisible()
        val everywhere = page.locator("#explore-empty-search-everywhere")
        assertThat(everywhere).isVisible()
        assertThat(clear).containsText("Clear filters")
        assertThat(everywhere).containsText("Search everywhere")
        clear.scrollComposeInMainList(verticalInset = 24.0, minimumStableMillis = 350L)
        val nav = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        for (control in listOf(empty, clear, everywhere)) {
            val frame = checkNotNull(control.boundingBox())
            assertTrue(frame.x >= 0 && frame.y >= 0 && frame.x + frame.width <= viewport.width + 1.0 &&
                frame.y + frame.height <= nav.y + 1.0, "Empty state message and recovery controls must fit above navigation")
        }
        captureEvidence("explore-filter-no-match-phone")
        clear.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(clear).hasCount(0)
        assertThat(everywhere).hasCount(0)
        assertThat(empty).hasCount(0)
        page.locator("[id^='explore-result-']").first().waitFor()
    }
}

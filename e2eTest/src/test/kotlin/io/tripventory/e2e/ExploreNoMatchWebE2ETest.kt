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
    fun `phone Explore tabs fit compact widths and navigate all four destinations`() = withFailureArtifact {
        for (width in listOf(390, 360)) {
            page.setViewportSize(width, if (width == 360) 800 else 844)
            page.navigate("$webBaseUrl/#/explore/map")
            page.locator("#explore-phone-header").waitFor()
            page.locator("[id^='explore-result-']").first().waitFor()
            val capture = checkNotNull(page.locator("#global-quick-capture").boundingBox())
            // The compact chrome is a Map-specific contract. Check all four
            // real targets before switching to another destination, whose full
            // width header intentionally differs from the Map header.
            for (tab in listOf("map", "ledger", "collections", "visits")) {
                val control = page.locator("#explore-tab-$tab")
                page.waitForCondition { control.boundingBox() != null }
                val box = checkNotNull(control.boundingBox())
                assertTrue(box.width >= 47.0 && box.height >= 47.0, "$tab must keep a 48 dp target")
                assertTrue(box.x >= 0.0 && box.x + box.width <= capture.x + 1.0,
                    "$tab must be visible before the action buttons at $width dp")
            }
            for ((tab, route) in listOf("ledger" to "ledger", "collections" to "collections",
                "visits" to "visits", "map" to "")) {
                val control = page.locator("#explore-tab-$tab")
                // Route replacement detaches the old Compose semantics nodes.
                // Wait for the newly mounted real target, then perform one click.
                page.waitForCondition { control.boundingBox() != null }
                control.clickComposeInMainList(minimumStableMillis = 350L)
                page.waitForCondition { page.url().endsWith(if (route.isEmpty()) "#/explore" else "#/explore/$route") }
                page.locator("#explore-tab-$tab[aria-selected=true]").waitFor()
                if (tab == "collections") {
                    page.locator("#explore-hub").waitFor()
                    // A legacy deep-link scroll used to jump below the tabs after 300 ms.
                    // Observe the actual canvas bounds across that interval; a normal tab
                    // opening must leave the next tab reachable without scrolling back.
                    val start = System.nanoTime()
                    val visits = page.locator("#explore-tab-visits")
                    val list = page.locator("#main-scroll-list")
                    page.waitForCondition {
                        val next = visits.boundingBox()
                        val visible = list.boundingBox()
                        assertTrue(next != null && visible != null && next.y >= visible.y &&
                            next.y + next.height <= visible.y + visible.height,
                            "Collections tab auto-scrolled the navigation offscreen at $width dp")
                        System.nanoTime() - start >= 800_000_000L
                    }
                    if (width == 390) captureEvidence("explore-collections-entry-phone")
                    else captureEvidence("explore-collections-entry-360-phone")
                }
            }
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
        page.locator("#explore-facet-done").clickComposeInMainList()
        page.fillCompose("Search countries, cities, sights or airports", "no match xvzz0")
        val empty = page.locator("#screen-state-empty")
        assertThat(empty).hasText("No places match these filters")
        val clear = page.locator("#explore-empty-clear-filters")
        assertThat(clear).isVisible()
        assertThat(page.locator("#explore-empty-search-everywhere")).isVisible()
        assertThat(clear).containsText("Clear filters")
        clear.scrollComposeInMainList(verticalInset = 24.0)
        captureEvidence("explore-filter-no-match-phone")
        clear.clickComposeInMainList()
        assertThat(clear).hasCount(0)
        page.locator("[id^='explore-result-']").first().waitFor()
    }
}

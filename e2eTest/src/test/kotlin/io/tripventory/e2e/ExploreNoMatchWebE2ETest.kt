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
        val layout = awaitStablePhoneLayout()
        val mapBox = layout.getValue("explore-sight-map")
        val toolbarBox = layout.getValue("explore-phone-toolbar")
        val navBox = layout.getValue("navigation-explore")
        val tenth = layout.getValue("tenth-result")

        // Assert on a single settled frame, not bounds from different compositions.
        // A compact map leaves room for ten full-width destinations before scrolling.
        assertTrue(mapBox.height >= 150 && mapBox.height < viewport.height * 0.4, "Map height: $layout")
        assertTrue(tenth.width >= viewport.width * .8, "Each phone result must occupy its own row: $layout")
        assertTrue(tenth.y + tenth.height <= navBox.y + 1.0, "Ten places must fit above navigation: $layout")
        assertTrue(toolbarBox.y + toolbarBox.height <= mapBox.y + 1.0, "Toolbar row must sit above map: $layout")
        assertTrue(mapBox.y + mapBox.height <= navBox.y + 1.0, "Map must fit above mobile navigation: $layout")

        // Search, locate, shuffle, filters, capture and Settings share one single toolbar row.
        val searchBox = layout.getValue("explore-omni-search")
        for (id in listOf("explore-lens-around", "explore-lens-surprise", "explore-filter-toggle",
            "global-quick-capture", "navigation-options")) {
            val controlBox = layout.getValue(id)
            assertTrue(
                controlBox.y <= searchBox.y + searchBox.height && controlBox.y + controlBox.height >= searchBox.y,
                "Control $id must sit on the single phone toolbar row: $layout",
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
        page.clickVisibleExploreTool("explore-filter-toggle")
        assertThat(page.locator("#explore-phone-filter-sheet-controls")).isVisible()
        assertThat(page.locator("#explore-sort-toggle")).isVisible()
        assertThat(page.locator("#explore-toggle-map")).isVisible()
        assertThat(page.locator("#explore-unesco-filter-toggle")).isVisible()
        assertThat(page.locator("#explore-layer-cities")).isVisible()
        assertThat(page.locator("#explore-dream-map-toggle")).isVisible()
        assertThat(page.locator("#explore-candidate-preview-toggle")).hasCount(0)
    }

    private data class PhoneRect(val x: Double, val y: Double, val width: Double, val height: Double)

    private fun awaitStablePhoneLayout(): Map<String, PhoneRect> {
        val fixedIds = listOf(
            "explore-sight-map", "global-quick-capture", "navigation-options", "explore-phone-toolbar", "navigation-explore",
            "explore-omni-search", "explore-lens-around", "explore-lens-surprise", "explore-filter-toggle",
        )
        val geometry = page.locator((fixedIds.map { "#$it" } + "[id^='explore-result-']").joinToString(", "))
        var previous: Map<String, PhoneRect>? = null
        var stableSince = 0L
        var samples = 0
        var lastObserved: Any? = null
        // The Playwright locator resolves across the open Compose shadow DOM, once per
        // sample. All rects are read synchronously; settling is independent of whether
        // the layout assertions below will pass or fail.
        page.waitForCondition({
            val rows = geometry.evaluateAll(
                """(nodes, ids) => {
                    const fixed = ids.map(id => nodes.filter(n => n.id === id));
                    const results = nodes.filter(n => n.id.startsWith('explore-result-'));
                    if (fixed.some(group => group.length !== 1) || results.length < 10) return null;
                    const selected = [...fixed.map(group => group[0]), ...results.slice(0, 10)];
                    if (new Set(selected.map(n => n.id)).size !== selected.length) return null;
                    const rows = selected.map((n, i) => {
                        if (!n.isConnected || !n.getClientRects().length) return null;
                        const r = n.getBoundingClientRect();
                        const style = getComputedStyle(n);
                        if (style.visibility !== 'visible' || style.display === 'none' ||
                            r.width <= 0 || r.height <= 0 ||
                            ![r.x, r.y, r.width, r.height].every(Number.isFinite)) return null;
                        return { key: i === ids.length + 9 ? 'tenth-result' : n.id,
                                 rect: [r.x, r.y, r.width, r.height] };
                    });
                    return rows.some(r => r === null) ? null : rows;
                }""".trimIndent(),
                fixedIds,
            ) as? List<*>
            lastObserved = rows
            val current = rows?.associate { row ->
                val data = row as Map<*, *>
                val coords = (data["rect"] as List<*>).map { (it as Number).toDouble() }
                data["key"] as String to PhoneRect(coords[0], coords[1], coords[2], coords[3])
            }
            val now = System.nanoTime()
            if (current == null || current != previous) {
                previous = current
                stableSince = now
                samples = if (current == null) 0 else 1
                false
            } else {
                samples++
                samples >= 3 && now - stableSince >= 350_000_000L
            }
        }, com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(15_000.0))
        return checkNotNull(previous) { "Phone Explore geometry unavailable: $lastObserved" }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Explore has only the map and global destinations remain reachable`() = withFailureArtifact {
        for (width in listOf(390, 360)) {
            page.setViewportSize(width, if (width == 360) 800 else 844)
            page.navigate("$webBaseUrl/#/explore/map")
            page.locator("#explore-phone-toolbar").waitFor()
            page.locator("[id^='explore-result-']").first().waitFor()
            assertThat(page.locator("[id^='explore-tab-']")).hasCount(0)
            val names = listOf("overview", "flights", "road_trips", "explore", "achievements", "album")
            val navigation = page.locator("#main-bottom-navigation," + names.joinToString(",") { "#navigation-$it" })
            var last: List<*> = emptyList<Any>()
            var previous: List<*>? = null
            var stableSince = 0L
            // Resize and route changes can publish the final narrow canvas before
            // every lazy accessibility rectangle settles. All six must still meet
            // the same real target sizes; sample them together, not six RPCs apart.
            try {
                page.waitForCondition {
                    val raw = navigation.evaluateAll("""(nodes) => nodes.map(n => {
                        const b = n.getBoundingClientRect();
                        return [n.id, b.x, b.y, b.width, b.height];
                    }).sort((a,b) => a[0].localeCompare(b[0]))""") as List<*>
                    last = raw
                    val byId = raw.map { it as List<*> }.associateBy { it[0] as String }
                    val bar = byId["main-bottom-navigation"]
                    val fits = bar != null && kotlin.math.abs((bar[3] as Number).toDouble() - width) <= 1 &&
                        names.all { name ->
                            val b = byId["navigation-$name"] ?: return@all false
                            val x = (b[1] as Number).toDouble()
                            val y = (b[2] as Number).toDouble()
                            val w = (b[3] as Number).toDouble()
                            val h = (b[4] as Number).toDouble()
                            val viewport = requireNotNull(page.viewportSize())
                            w >= 47 && h >= 47 && x >= 0 && x + w <= width + 1 &&
                                y >= 0 && y + h <= viewport.height + 1
                        }
                    if (!fits) { previous = null; return@waitForCondition false }
                    if (raw != previous) { previous = raw; stableSince = System.nanoTime() }
                    System.nanoTime() - stableSince >= 350_000_000L
                }
            } catch (failure: com.microsoft.playwright.TimeoutError) {
                throw AssertionError("Navigation did not fit at width=$width: $last", failure)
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
        // The first result can appear before the real catalogue and toolbar canvas
        // settle. Require the complete catalogue and painted controls, then prove
        // the one physical filter click actually opened the panel.
        assertThat(page.locator("#explore-counter-complete")).isVisible()
        page.locator("#explore-filter-toggle").clickPaintedControl("main-scroll-list")
        assertThat(page.locator("#explore-filter-bar")).isVisible()
        val country = page.locator("#explore-facet-country")
        country.scrollComposeInMainList(minimumStableMillis = 350L)
        country.clickPaintedControl("main-scroll-list")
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

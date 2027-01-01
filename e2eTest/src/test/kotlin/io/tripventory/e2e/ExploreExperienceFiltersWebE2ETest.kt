package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Seasonal & Visit experience filters on phone Explore (TV-1171). */
class ExploreExperienceFiltersWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `seasonal and visit chips filter wrap-around month and clear empty state above nav`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val navBox = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val bottomInset = requireNotNull(page.viewportSize()).height - navBox.y + 8.0

        page.locator("#explore-filter-toggle").clickComposeInMainList(browserBottomInset = bottomInset)
        val strip = page.locator("#explore-experience-filter-strip")
        assertThat(strip).isVisible()
        val bestMonth = page.locator("#explore-experience-best-month")
        val detour = page.locator("#explore-experience-detour")
        val stepFree = page.locator("#explore-experience-step-free")
        val avoidCrowds = page.locator("#explore-experience-avoid-crowds")
        for (chip in listOf(bestMonth, detour, stepFree, avoidCrowds)) {
            assertThat(chip).isVisible()
            val box = checkNotNull(chip.boundingBox())
            assertTrue(box.height >= 47.0, "Chip must keep a 48 dp touch target")
            assertTrue(box.y + box.height <= navBox.y + 1.0, "Experience filter chip must clear mobile navigation")
        }

        strip.scrollComposeInMainList(verticalInset = 24.0, browserBottomInset = bottomInset)
        captureEvidence("explore-experience-filters")

        // Selecting month 1 surfaces wrap-around 11..2 attraction (Dholavira).
        bestMonth.clickComposeInMainList(browserBottomInset = bottomInset)
        val month1 = page.locator("#explore-experience-month-1")
        assertThat(month1).isVisible()
        // Opening a fresh picker activates the current local month. In January,
        // clicking January immediately clears it and closes the picker. First
        // choose another month in that case, then actually select January.
        // FilterChip uses selectable semantics in Compose Web (aria-selected),
        // even though its mirrored DOM role is checkbox. Also accept the native
        // checked representation, as other Compose interaction tests do.
        fun selected(chip: Locator): Boolean = chip.getAttribute("aria-selected") == "true" ||
            chip.getAttribute("aria-checked") == "true"
        if (selected(month1)) {
            val month2 = page.locator("#explore-experience-month-2")
            month2.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
            page.waitForCondition { selected(month2) && !selected(month1) }
        }
        assertTrue(!selected(month1), "January must be unselected before its real click")
        month1.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        page.waitForCondition { selected(month1) }
        page.locator("#explore-experience-month-done").clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertThat(page.locator("#explore-experience-month-picker")).hasCount(0)

        // Filtering retains the phone sheet position. Materialize the actual
        // result pane before seeking a lazy row, rather than waiting above the map.
        val main = page.locator("#main-scroll-list")
        fun remainingMs(deadline: Long) = (deadline - System.nanoTime()).coerceAtLeast(0L) / 1_000_000.0
        fun bounds(target: Locator, deadline: Long): com.microsoft.playwright.options.BoundingBox? {
            val remaining = remainingMs(deadline)
            if (remaining <= 0.0 || target.count() != 1) return null
            return try {
                target.boundingBox(Locator.BoundingBoxOptions().setTimeout(minOf(500.0, remaining)))
            } catch (_: TimeoutError) {
                null // A direction witness can detach during lazy reflow.
            }
        }
        fun geometry(nested: Boolean): String {
            val selector = if (nested) "#explore-place-list, #explore-place-list [id^='explore-result-']"
            else "#explore-filter-toggle, #explore-experience-filter-strip, #explore-experience-step-free, " +
                "#explore-sight-map, #explore-phone-sheet-host, #explore-sheet-expand, #explore-place-list"
            return page.locator(selector).evaluateAll("""nodes => nodes.map(node => {
                const r = node.getBoundingClientRect();
                return [node.id, Math.round(r.x), Math.round(r.y), Math.round(r.width), Math.round(r.height)].join(':');
            }).sort().join('|')""").toString()
        }
        fun wheelAndSettle(viewport: com.microsoft.playwright.options.BoundingBox, delta: Double, nested: Boolean, deadline: Long) {
            val before = geometry(nested)
            if (remainingMs(deadline) <= 0.0) return
            val x = if (nested) viewport.x + viewport.width / 2.0 else viewport.x + 8.0
            val y = viewport.y + viewport.height * if (nested) 0.7 else 0.5
            page.mouse().move(x, y)
            if (remainingMs(deadline) <= 0.0) return
            page.mouse().wheel(0.0, delta)
            val sent = System.nanoTime()
            var last = before
            var lastChange = sent
            var moved = false
            val remaining = remainingMs(deadline)
            if (remaining <= 0.0) return
            // One physical wheel, then observe actual semantic geometry. Do not
            // stack wheel input during scroll animation or a lazy-list reflow.
            page.waitForCondition({
                val now = System.nanoTime()
                val current = geometry(nested)
                if (current != last) {
                    moved = true
                    last = current
                    lastChange = now
                }
                if (moved) now - lastChange >= 350_000_000L && now - sent >= 350_000_000L
                else now - sent >= 700_000_000L
            }, com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(remaining))
        }
        fun awaitMounted(direction: Double, mounted: () -> Boolean) {
            val deadline = System.nanoTime() + 30_000_000_000L
            while (!mounted() && remainingMs(deadline) > 0.0) {
                val viewport = bounds(main, deadline)
                if (viewport != null) {
                    // Outer gutter, not the map or nested results scroll area.
                    wheelAndSettle(viewport, direction * viewport.height / 4.0, false, deadline)
                } else {
                    val remaining = remainingMs(deadline)
                    if (remaining <= 0.0) break
                    try {
                        page.waitForCondition({ mounted() || bounds(main, deadline) != null },
                            com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(minOf(500.0, remaining)))
                    } catch (_: TimeoutError) {
                        // The outer list may detach briefly during reflow.
                    }
                }
            }
            check(mounted()) { "The requested outer Explore control did not mount" }
        }
        val pane = page.locator("#explore-place-list")
        val expand = page.locator("#explore-sheet-expand")
        fun openResultPane() {
            awaitMounted(1.0) { pane.count() == 1 || expand.count() == 1 }
            if (pane.count() == 0) {
                expand.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
            }
            pane.waitFor()
            pane.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        }
        openResultPane()
        val dholaviraId = "explore-result-d565727b-7fc1-3f0d-922b-69663d4af362"
        val dholavira = pane.locator(":is([id='$dholaviraId'],[id^='$dholaviraId-art-ready-'])")
        val rowDeadline = System.nanoTime() + 30_000_000_000L
        fun framed(): Boolean {
            val viewport = bounds(pane, rowDeadline) ?: return false
            val row = bounds(dholavira, rowDeadline) ?: return false
            return row.width > 0.0 && row.height > 0.0 &&
                row.x >= viewport.x && row.x + row.width <= viewport.x + viewport.width &&
                row.y >= viewport.y && row.y + row.height <= minOf(viewport.y + viewport.height, navBox.y)
        }
        while (!framed() && remainingMs(rowDeadline) > 0.0) {
            val viewport = bounds(pane, rowDeadline)
            if (viewport != null) {
                val row = bounds(dholavira, rowDeadline)
                // Scroll the nested real result list; a positive wheel must reach
                // even a newly ranked row beyond the first visible rows.
                wheelAndSettle(viewport,
                    if (row != null && row.y < viewport.y) -viewport.height / 4.0 else viewport.height / 4.0,
                    true, rowDeadline)
            } else {
                val remaining = remainingMs(rowDeadline)
                if (remaining <= 0.0) break
                try {
                    page.waitForCondition({ bounds(pane, rowDeadline) != null },
                        com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(minOf(500.0, remaining)))
                } catch (_: TimeoutError) {
                    // The result pane may detach briefly during reflow.
                }
            }
        }
        check(framed()) { "The exact Dholavira row did not become fully visible in the result pane" }
        assertThat(dholavira).isVisible()

        // Combining with Step-free excludes Dholavira and unknown records, offering a 48 dp reset action.
        awaitMounted(-1.0) { stepFree.count() == 1 }
        stepFree.clickComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        openResultPane()
        val clear = page.locator("#explore-empty-clear-filters")
        assertThat(dholavira).hasCount(0)
        assertThat(clear).isVisible()
        val clearBox = checkNotNull(clear.boundingBox())
        assertTrue(clearBox.height >= 47.0, "Empty state reset button must keep a 48 dp touch target")
        clear.scrollComposeInMainList(verticalInset = 24.0, browserBottomInset = bottomInset)
        clear.clickComposeInMainList(browserBottomInset = bottomInset)
        assertThat(clear).hasCount(0)
    }
}

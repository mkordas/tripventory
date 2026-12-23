package io.tripventory.e2e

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
        month1.clickComposeInMainList(browserBottomInset = bottomInset)
        page.locator("#explore-experience-month-done").clickComposeInMainList(browserBottomInset = bottomInset)
        assertThat(page.locator("#explore-experience-month-picker")).hasCount(0)

        page.locator("#explore-place-list [id^='explore-result-d565727b-7fc1-3f0d-922b-69663d4af362']").waitFor()

        // Combining with Step-free excludes Dholavira and unknown records, offering a 48 dp reset action.
        stepFree.clickComposeInMainList(browserBottomInset = bottomInset)
        val clear = page.locator("#explore-empty-clear-filters")
        assertThat(clear).isVisible()
        val clearBox = checkNotNull(clear.boundingBox())
        assertTrue(clearBox.height >= 47.0, "Empty state reset button must keep a 48 dp touch target")
        clear.scrollComposeInMainList(verticalInset = 24.0, browserBottomInset = bottomInset)
        clear.clickComposeInMainList(browserBottomInset = bottomInset)
        assertThat(clear).hasCount(0)
    }
}

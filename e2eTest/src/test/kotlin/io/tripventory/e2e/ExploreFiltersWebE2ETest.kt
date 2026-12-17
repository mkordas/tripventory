package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Atlas filters on a fresh phone viewport and the canonical collection handoff. */
class ExploreFiltersWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country picker is bounded searchable and clear remains outside it`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-filter-toggle").clickCompose()
        page.locator("#explore-facet-country").clickCompose()
        val picker = page.locator("#explore-facet-picker-country")
        assertThat(picker).isVisible()
        page.fillCompose("Find an option", "France", testTagOverride = "explore-facet-search")
        assertThat(page.locator("#explore-filter-country-FRA")).containsText("France")
        assertThat(page.locator("#explore-filter-country-ITA")).hasCount(0)
        captureEvidence("explore-country-filter-phone")
        page.locator("#explore-filter-country-FRA").clickComposeInMainList()
        page.locator("#explore-facet-done").clickComposeInMainList()
        assertThat(picker).isHidden()
        assertThat(page.locator("#explore-facet-country")).containsText("1")
        captureEvidence("explore-filter-applied-phone")
        val clear = page.locator("#explore-filter-clear")
        assertThat(clear).isVisible()
        clear.clickCompose()
        assertThat(clear).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `World Icons missing handoff opens the Atlas with public filters`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/collections")
        page.locator("#explore-set-map-unesco-sights").clickComposeInMainList()
        page.locator("#explore-set-map-unesco-sights-missing").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore") }
        assertThat(page.locator("#explore-map-screen")).isVisible()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-facet-status")).containsText("Not been")
        assertThat(page.locator("#explore-facet-set")).containsText("1")
        captureEvidence("explore-set-scope-wide")
    }
}

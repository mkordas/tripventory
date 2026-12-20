package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** A filter combination that matches nothing on a phone, with its clear action. */
class ExploreNoMatchWebE2ETest : WebE2ESupport() {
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
        val clear = page.locator("#explore-empty-clear-filters")
        assertThat(clear).isVisible()
        assertThat(page.locator("#explore-empty-search-everywhere")).isVisible()
        assertThat(clear).containsText("Clear filters")
        assertThat(page.locator("#explore-compact-filter-summary")).containsText("France")
        clear.scrollComposeInMainList(verticalInset = 24.0)
        captureEvidence("explore-filter-no-match-phone")
        clear.clickComposeInMainList()
        assertThat(clear).hasCount(0)
    }
}

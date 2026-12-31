package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class DealsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun desktopDeals() = withFailureArtifact {
        openFilters()
        captureEvidence("deals-filters-wide")
        applyFilters()
        captureEvidence("deals-empty-wide")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun phoneDeals() = withFailureArtifact {
        openFilters()
        aboveNavigation("#deals-apply")
        captureEvidence("deals-filters-phone")
        applyFilters()
        aboveNavigation("#deals-empty")
        captureEvidence("deals-empty-phone")
    }

    private fun aboveNavigation(id: String) {
        val action = checkNotNull(page.locator(id).boundingBox())
        val navigation = checkNotNull(page.locator("#navigation-explore").boundingBox())
        check(action.y >= 0 && action.y + action.height <= navigation.y)
    }

    private fun openFilters() {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-deals").clickCompose()
        assertThat(page.locator("#deals-empty")).isVisible()
        page.locator("#deals-wdc").clickCompose()
        page.locator("#deals-filter").clickCompose()
        assertThat(page.locator("#deals-apply")).isVisible()
    }

    private fun applyFilters() {
        page.locator("#deals-apply").clickCompose()
        assertThat(page.locator("#deals-empty")).isVisible()
    }
}

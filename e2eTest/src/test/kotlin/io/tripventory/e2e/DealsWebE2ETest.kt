package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class DealsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun desktopDeals() = withFailureArtifact { exercise("wide") }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun phoneDeals() = withFailureArtifact { exercise("phone") }

    private fun exercise(size: String) {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-deals").clickCompose()
        val empty = page.locator("#deals-empty")
        assertThat(empty).isVisible()
        page.locator("#deals-wdc").clickCompose()
        page.locator("#deals-filter").clickCompose()
        val apply = page.locator("#deals-apply")
        assertThat(apply).isVisible()
        if (size == "phone") {
            val action = checkNotNull(apply.boundingBox())
            val navigation = checkNotNull(page.locator("#navigation-explore").boundingBox())
            check(action.y >= 0 && action.y + action.height <= navigation.y)
        }
        captureEvidence("deals-filters-$size")
        apply.clickCompose()
        assertThat(empty).isVisible()
        captureEvidence("deals-empty-$size")
    }
}

package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

class WrappedAnnualWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone annual wrapped renders period analytics passport and discoveries`() = withFailureArtifact {
        // The plain E2E fixture guarantees KRK/FRA/CDG, not the preview-only WAW row.
        seedManualFlight("LO379", "KRK", "FRA", "2024-05-04T08:00", "2024-05-04T09:50")
        seedManualFlight("LO381", "KRK", "FRA", "2025-03-10T08:00", "2025-03-10T09:50")
        seedManualFlight("LH716", "FRA", "CDG", "2025-06-12", "2025-06-12", timePrecision = "DATE_ONLY")
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-preview").waitFor()

        val analyticsResponse = page.waitForResponse(
            { response ->
                response.request().method() == "GET" &&
                    response.url().contains("/api/v1/dashboard/analytics") &&
                    response.url().contains("year=2025") &&
                    response.url().contains("compare=true")
            },
            { page.locator("#wrapped-period-2025").clickComposeInMainList() },
        )
        assertEquals(200, analyticsResponse.status(), "Annual Wrapped must load server analytics for 2025")
        assertThat(page.locator("#wrapped-period-2025[aria-selected=true]")).isVisible()
        framePreviewAboveNavigation()
        assertThat(page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first()).isVisible()
        captureEvidence("wrapped-year-phone", stable = true)

        page.locator("#wrapped-next").clickComposeInMainList()
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("^2 of "))).waitFor()
        framePreviewAboveNavigation()
        captureEvidence("wrapped-year-discoveries-phone", stable = true)
    }

    private fun framePreviewAboveNavigation() {
        val counter = page.locator("#wrapped-counter")
        counter.scrollComposeInMainList(verticalInset = 220.0)
        page.waitForCondition {
            val counterBounds = counter.boundingBox()
            val previewBounds = page.locator("#wrapped-preview").boundingBox()
            val navBounds = page.locator("#navigation-achievements").boundingBox()
            counterBounds != null && previewBounds != null && navBounds != null &&
                counterBounds.y >= 4.0 &&
                counterBounds.y + counterBounds.height <= previewBounds.y + 4.0 &&
                previewBounds.y + 64.0 <= navBounds.y
        }
        val previewBounds = requireNotNull(page.locator("#wrapped-preview").boundingBox())
        val navBounds = requireNotNull(page.locator("#navigation-achievements").boundingBox())
        assertTrue(previewBounds.y < navBounds.y, "Wrapped preview must sit above bottom navigation")
    }
}

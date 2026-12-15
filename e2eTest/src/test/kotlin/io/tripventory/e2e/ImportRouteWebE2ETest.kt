package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.options.AriaRole
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ImportRouteWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `pasted route dates each leg and review sends the legs to the CSV preview`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Flights", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("Import")).clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights/import") }
        // ASCII hyphens: the arrow separators are accepted by the parser but are not reliably typed through the browser keyboard.
        page.fillCompose("Airport codes", "KRK-WAW-TPE")
        page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("Build legs")).clickCompose()
        page.getByText("Leg 1: KRK → WAW", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Leg 2: WAW → TPE", Page.GetByTextOptions().setExact(true)).waitFor()

        // Past days only: the picker does not offer future days for date-only flights.
        page.selectDate("flight-route-leg-0-date", "2026-03-14")
        page.selectDate("flight-route-leg-1-date", "2026-03-15")

        val review = page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("Review 2 leg(s)"))
        review.scrollComposeIntoView()
        captureEvidence("flight-import-route-wide")
        if (evidenceRequested("flight-import-route-phone")) {
            page.setViewportSize(390, 844)
            review.scrollComposeIntoView()
            captureEvidence("flight-import-route-phone")
        }

        review.clickCompose()
        page.getByText("#1 · Ready", Page.GetByTextOptions().setExact(false)).first().waitFor()
        page.getByText("#2 · Ready", Page.GetByTextOptions().setExact(false)).first().waitFor()
    }
}

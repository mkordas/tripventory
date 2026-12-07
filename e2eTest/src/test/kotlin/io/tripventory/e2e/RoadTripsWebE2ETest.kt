package io.tripventory.e2e

import com.microsoft.playwright.Page
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

class RoadTripsWebE2ETest : WebE2ESupport() {
    @Test
    fun `user adds a historical road trip by choosing cities in the order visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByLabel("Search a city you visited").waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Car ▾")).clickCompose()
        page.getByText("Ferry", Page.GetByTextOptions().setExact(true)).clickComposeAndDismiss()
        page.locator("#road-trip-add-dates").clickCompose()
        page.fillCompose("From (YYYY-MM-DD)", "2026-07-01")
        page.fillCompose("To (YYYY-MM-DD)", "2026-07-04")
        page.fillCompose("Search a city you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.fillCompose("Search a city you visited", "Frankfurt")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Frankfurt · Germany")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.getByText("Ferry · Paris (France) → Frankfurt (Germany)").waitFor()
        page.getByText("Countries: France, Germany").waitFor()
        page.getByText("477.9 km · Straight-line estimate, not road distance").waitFor()
        page.getByText("2 countries · 478 known km").waitFor()
    }

    @Test
    fun `walking is a selectable mode and is retained for a historical trip`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByLabel("Search a city you visited").waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Car ▾")).clickCompose()
        page.getByText("On foot", Page.GetByTextOptions().setExact(true)).clickComposeAndDismiss()
        page.locator("#road-trip-add-dates").clickCompose()
        page.fillCompose("From (YYYY-MM-DD)", "2026-10-10")
        page.fillCompose("To (YYYY-MM-DD)", "2026-10-10")
        page.fillCompose("Search a city you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.getByText("On foot · Paris (France) · October 10, 2026 – October 10, 2026").waitFor()
    }

    @Test
    @Tag("cross-browser")
    fun `road trip web surface is retrospective only and does not offer GPS recording`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("GPS capture is available in the Android and iOS apps. Use the web app to add trips you have already taken.").first().waitFor()
        val recordButton = page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Record GPS track")
        )
        org.junit.jupiter.api.Assertions.assertTrue(recordButton.isDisabled())
        page.getByText("Add a past trip").waitFor()
        page.getByLabel("Search a city you visited").waitFor()
    }
}

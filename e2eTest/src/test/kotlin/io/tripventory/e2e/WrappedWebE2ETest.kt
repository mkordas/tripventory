package io.tripventory.e2e

import com.microsoft.playwright.Page
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class WrappedWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `travel wrapped renders a slide at export size in both formats with redaction switches`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.getByText("Create Travel Wrapped").clickCompose()
        page.getByText("Nothing leaves this device.", Page.GetByTextOptions().setExact(false)).waitFor()
        page.getByText("Hide dates", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Hide flight numbers", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Figures & rarity only", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("2020", Page.GetByTextOptions().setExact(true)).first().clickCompose()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()

        page.getByText("Render image", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Image rendered: 1080 × 1920 px", Page.GetByTextOptions().setExact(true)).waitFor()

        page.getByText("4:5 portrait", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Render image", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Image rendered: 1080 × 1350 px", Page.GetByTextOptions().setExact(true)).waitFor()

        page.getByText("Back to achievements", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Trophy Cabinet").waitFor()
    }
}

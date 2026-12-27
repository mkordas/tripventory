package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration

class WrappedExploreWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `Atlas cards keep the selected year and redact exported stamps`() = withFailureArtifact {
        exerciseWrappedAtlas(phone = false,
            summary = { captureEvidence("wrapped-studio-atlas-wide", stable = true) },
            sheet = { captureEvidence("wrapped-studio-stamps-wide", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Atlas cards and stamps clear the phone navigation bar`() = withFailureArtifact {
        exerciseWrappedAtlas(phone = true,
            summary = { captureEvidence("wrapped-studio-atlas-phone", stable = true) },
            sheet = { captureEvidence("wrapped-studio-stamps-phone", stable = true) },
            figures = { captureEvidence("wrapped-studio-figures-phone", stable = true) },
        )
    }

    private fun exerciseWrappedAtlas(
        phone: Boolean, summary: () -> Unit, sheet: () -> Unit, figures: (() -> Unit)? = null,
    ) {
        fun visit(id: String, date: String) {
            val request = backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    """{"geoEntityId":"$id","precision":"EXACT_DAY","startsOn":"$date","endsOn":"$date"}""",
                )).build()
            assertEquals(201, httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
        }
        visit("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e", "2024-01-01")
        visit("e2a21283-f9b7-26e7-864c-b426d39a2a7e", "2024-12-31")
        visit("405c2e5e-5f5b-6fda-8945-b7ce9916b96f", "2023-12-31")
        // Hydrate the ordinary landmark cards as well. With a cold timeline the atlas
        // can already be selected, which would never exercise the shortcut.
        page.navigate("$webBaseUrl/#/explore/visits")
        val rows = page.locator("[id^='visit-timeline-entry-']")
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Matterhorn"))).hasCount(1)
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Eiffel Tower"))).hasCount(1)
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickCompose()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        val inset = if (phone) 112.0 else 0.0
        val preview = page.locator("#wrapped-preview")
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
        fun frame() {
            preview.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
            if (phone) {
                val card = requireNotNull(preview.boundingBox())
                val navigation = requireNotNull(page.locator("#navigation-achievements").boundingBox())
                assertTrue(card.y >= 0 && card.y + card.height <= navigation.y, "Full card must clear navigation")
            }
        }
        page.locator("#wrapped-atlas").waitFor()
        tap("wrapped-period-2024")
        page.locator("#wrapped-period-2024[aria-selected=true]").waitFor()
        if (!phone) tap("wrapped-format-portrait")
        assertThat(page.locator("#wrapped-atlas")).isEnabled()
        tap("wrapped-atlas")
        assertThat(preview).containsText("MY ATLAS")
        assertThat(preview).containsText("2024")
        assertThat(preview).containsText("New places visited")
        assertThat(preview).containsText("Dreams fulfilled")
        assertThat(preview.getByText("2", Locator.GetByTextOptions().setExact(true))).hasCount(2)
        frame()
        summary()
        tap("wrapped-next")
        assertThat(preview).containsText("STAMP SHEET")
        assertThat(preview).containsText("Matterhorn")
        assertThat(preview).containsText("Eiffel Tower")
        assertThat(preview).not().containsText("Acropolis")
        assertThat(page.locator("#wrapped-share")).isEnabled()
        frame()
        sheet()
        tap("wrapped-hide-dates")
        assertThat(preview).not().containsText("2024")
        assertThat(preview).containsText("Eiffel Tower")
        if (!phone) {
            val png = page.waitForDownload {
                tap("wrapped-share-options")
                assertThat(page.locator("#wrapped-save")).isEnabled()
                tap("wrapped-save")
            }
            assertTrue(png.suggestedFilename().contains("stamp-sheet-private-"))
            assertTrue(Files.size(png.path()) > 5_000)
        }
        tap("wrapped-figures-only")
        assertThat(preview).containsText("MY ATLAS")
        assertThat(preview).containsText("New places visited")
        assertThat(preview).not().containsText("Rarest place visited")
        assertThat(preview).not().containsText("Matterhorn")
        assertThat(preview).not().containsText("Eiffel Tower")
        assertThat(page.locator("#wrapped-next")).isDisabled()
        if (figures != null) {
            frame()
            figures()
        }
    }
}

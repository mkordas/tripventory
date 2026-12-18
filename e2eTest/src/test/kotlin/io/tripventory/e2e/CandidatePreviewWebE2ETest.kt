package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files

class CandidatePreviewWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `candidate map loads searches restores and revalidates the research snapshot`() = withFailureArtifact {
        openPreview()
        assertThat(page.locator("#candidate-preview-count")).containsText("candidate places")
        assertThat(page.locator("#candidate-preview-import-pilot")).hasCount(0)
        captureEvidence("candidate-preview-wide")

        page.fillCompose("Search candidate places", "krakow", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-item-krakow-main-market-square").waitFor()
        page.fillCompose("Search candidate places", "no preview match xvzz0", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-empty").waitFor()
        page.fillCompose("Search candidate places", "", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-map").waitFor()
        page.locator("#candidate-preview-empty").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))

        page.locator("#explore-candidate-preview-toggle").clickCompose()
        page.locator("#explore-map-screen").waitFor()
        val cached = page.waitForResponse({ response -> response.url().endsWith("/api/v1/explore/candidate-preview") }) {
            openPreviewFromMapToolbar()
        }
        assertEquals(304, cached.status())
        page.locator("#candidate-preview-map").waitFor()
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `candidate phone detail does not expose visit actions`() = withFailureArtifact {
        openPreview()
        captureEvidence("candidate-preview-phone")
        page.fillCompose("Search candidate places", "sagrada familia", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-item-sagrada-familia").clickComposeInMainList()
        val details = page.locator("#candidate-preview-detail")
        assertThat(details).containsText("Sagrada Família")
        assertEquals(0, details.getByText("Log visit").count())
        assertEquals(0, details.getByText("Want").count())
        captureEvidence("candidate-preview-detail-phone")
        page.locator("#candidate-preview-detail-close").clickCompose()
        details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(page.locator("#candidate-preview-item-sagrada-familia")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `owner can load and clear a private score file in the research preview`() = withFailureArtifact {
        exerciseSyntheticScorePilot(phone = false) { captureEvidence("candidate-preview-synthetic-score-method") }
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone shows the rounded synthetic score and its expanded method above navigation`() = withFailureArtifact {
        exerciseSyntheticScorePilot(phone = true) { captureEvidence("candidate-preview-synthetic-score-method-phone") }
    }

    @Test
    @Tag("smoke")
    fun `reviewed attraction with original art can explicitly save its score card`() = withFailureArtifact {
        val entityRoute = "**/api/v1/entities/*"
        page.route(entityRoute) { route ->
            if (route.request().method() != "GET") {
                route.resume()
            } else {
                val response = route.fetch()
                val original = response.text().trim()
                val absentScore = Regex("\"publishedScore\"\\s*:\\s*null")
                val synthetic = """{"score":{"wow":991,"uniqueness":970,"significance":980,"atmosphere":930,"experience":940,"rationale":"Synthetic fixture","source":"https://example.invalid/synthetic","status":"REVIEWED"},"rank":1,"ordinal":1,"rankedCount":1,"reviewedOn":"2026-01-01"}"""
                if (response.ok() && original.endsWith("}") && original.contains("Colosseum")) {
                    val updated = if (absentScore.containsMatchIn(original)) {
                        absentScore.replaceFirst(original, "\"publishedScore\":$synthetic")
                    } else if ("\"publishedScore\"" !in original) {
                        original.dropLast(1) + ",\"publishedScore\":$synthetic}"
                    } else {
                        original
                    }
                    route.fulfill(Route.FulfillOptions().setResponse(response).setBody(updated))
                } else {
                    route.fulfill(Route.FulfillOptions().setResponse(response))
                }
            }
        }
        try {
            page.navigate("$webBaseUrl/#/explore")
            page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
            page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Colosseum"))
                .first().clickComposeInMainList()
            assertThat(page.locator("#entity-name")).hasText("Colosseum")
            val save = page.locator("#sight-score-share-card")
            val download = page.waitForDownload { save.clickComposeInMainList() }
            assertEquals("tripventory-score.png", download.suggestedFilename())
            val image = javax.imageio.ImageIO.read(download.path().toFile())
            assertEquals(768, image.width)
            assertEquals(960, image.height)
            val result = page.locator("#sight-score-share-result")
            assertThat(result).hasText("Score card ready.")
            result.scrollComposeInMainList()
            captureEvidence("candidate-reviewed-score-card-saved")
        } finally {
            page.unroute(entityRoute)
        }
    }

    private fun exerciseSyntheticScorePilot(phone: Boolean, capture: () -> Unit) {
        val file = Files.createTempFile("candidate-pilot-synthetic-", ".tsv")
        try {
            Files.writeString(
                file,
                "id\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale\n" +
                    "sagrada-familia\t991\t900\t900\t900\t900\thttps://example.invalid/synthetic\tSynthetic fixture.\n"
            )
            // Only synthetic fixture data is loaded after the simulated owner grant.
            page.route("**/api/v1/explore/candidate-preview/pilot-access") { route ->
                route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("true"))
            }
            openPreview()
            val sort = page.locator("#candidate-preview-score-sort")
            assertThat(sort).hasCount(0)
            val pick = page.locator("#candidate-preview-import-pilot")
            page.waitForFileChooser { pick.clickComposeInMainList() }.setFiles(file)
            assertThat(page.locator("#candidate-preview-pilot-count")).containsText("1")
            assertThat(sort).isVisible()
            page.fillCompose("Search candidate places", "sagrada familia", testTagOverride = "candidate-preview-search")
            page.locator("#candidate-preview-item-sagrada-familia").clickComposeInMainList()

            val details = page.locator("#candidate-preview-detail")
            val profile = details.locator("#sight-score-profile")
            assertThat(profile).isVisible()
            assertThat(profile).containsText("Tripventory Score")
            val roundedTotal = profile.getByText("9.3", Locator.GetByTextOptions().setExact(true))
            assertThat(roundedTotal).hasCount(1) // Exact fixture total 9.273, rounded only for display.
            assertThat(profile.getByText("9.9", Locator.GetByTextOptions().setExact(true))).hasCount(1) // WOW 9.91.
            val explanation = profile.locator("#sight-score-explanation")
            assertThat(profile.getByText("Synthetic fixture.")).hasCount(0)
            explanation.clickComposeInMainList()
            assertThat(profile).containsText("WOW · 30%")
            assertThat(profile).containsText("Unique · 25%")
            assertThat(profile).containsText("Story · 20%")
            assertThat(profile).containsText("Vibe · 15%")
            assertThat(profile).containsText("Adventure · 10%")
            assertThat(profile).containsText("Editorial rationale (English)")
            assertThat(profile).containsText("Synthetic fixture.")
            assertThat(profile).containsText("https://example.invalid/synthetic")
            val rounding = profile.getByText("Scores are rounded for display; ranking and filters use the exact values.")
            assertThat(rounding).isVisible()
            if (phone) {
                val nav = page.locator("#navigation-explore")
                val navY = checkNotNull(nav.boundingBox()).y
                val height = checkNotNull(page.viewportSize()).height
                profile.scrollComposeIntoView(bottomInset = height - navY)
                val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
                val bottom = minOf(viewport.y + viewport.height, checkNotNull(nav.boundingBox()).y)
                for (visible in listOf(roundedTotal, rounding)) {
                    val bounds = checkNotNull(visible.boundingBox())
                    org.junit.jupiter.api.Assertions.assertTrue(
                        bounds.height > 0 && bounds.y >= viewport.y - 1 && bounds.y + bounds.height <= bottom + 1,
                        "Rounded score and expanded explanation must both be in the actual viewport above navigation",
                    )
                }
            } else {
                profile.getByText("Synthetic fixture.").scrollComposeIntoView(bottomInset = 24.0)
            }
            capture()
            details.locator("#candidate-preview-detail-close").clickComposeInMainList()

            page.locator("#candidate-preview-clear-pilot").clickComposeInMainList()
            assertThat(sort).hasCount(0)
            assertThat(page.locator("#candidate-preview-map")).isVisible()
        } finally {
            page.unroute("**/api/v1/explore/candidate-preview/pilot-access")
            Files.deleteIfExists(file)
        }
    }

    private fun openPreview() {
        page.navigate("$webBaseUrl/#/explore")
        openPreviewFromMapToolbar()
        page.locator("#candidate-preview-map").waitFor()
    }

    private fun openPreviewFromMapToolbar() {
        val toolbarAction = page.locator("#explore-map-screen").locator("#explore-candidate-preview-toggle")
        toolbarAction.clickComposeInMainList()
    }
}

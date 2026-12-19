package io.tripventory.e2e

import com.microsoft.playwright.ConsoleMessage
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import java.util.regex.Pattern
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.function.Consumer

class CandidatePreviewWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `canonical Iguazu detail renders its approved offline photo with credit`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Iguazu")
        page.locator("#explore-place-open-73281a41-c847-6d9f-a427-62aa7b2efd28").clickComposeInMainList()
        assertThat(page.locator("#entity-name")).isVisible()
        val photo = page.locator("#approved-place-photo")
        assertThat(photo).isVisible()
        photo.scrollComposeIntoView(bottomInset = 112.0)
        assertThat(page.getByText("Photo: Mariordo (Mario Roberto Durán Ortiz)",
            Page.GetByTextOptions().setExact(false))).isVisible()
        assertThat(page.getByText("Photo source",
            Page.GetByTextOptions().setExact(true))).isVisible()
        captureEvidence("approved-iguazu-photo-detail")
    }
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
    fun `official scores recover independently and candidate search still accepts the keyboard`() = withFailureArtifact {
        val scorePath = "**/api/v1/explore/candidate-preview/approved-scores"
        var initialScores: Route? = null
        var scoreRequests = 0
        var geometryRequests = 0
        var injectedScoreUrl: String? = null
        var handledInjectedDiagnostic = false
        val expectedScoreDiagnostic = Consumer<ConsoleMessage> { message ->
            val url = injectedScoreUrl
            if (url != null && !handledInjectedDiagnostic && message.type() == "error" &&
                (message.location() == url || message.location().startsWith("$url:")) &&
                message.text() == "Failed to load resource: the server responded with a status of 503 (Service Unavailable)"
            ) {
                // WebE2ESupport registers first and synchronously appends this event.
                // Remove only this event, never an earlier identical diagnostic for another endpoint.
                val last = consoleErrors.lastIndex
                if (last >= 0 && consoleErrors[last] == message.text()) {
                    consoleErrors.removeAt(last)
                    handledInjectedDiagnostic = true
                }
            }
        }
        page.onConsoleMessage(expectedScoreDiagnostic)
        page.onRequest { request ->
            if (request.url().endsWith("/api/v1/explore/candidate-preview")) geometryRequests++
        }
        page.route(scorePath) { route ->
            if (++scoreRequests == 1) initialScores = route else route.resume()
        }
        try {
            openPreview()
            page.waitForCondition { initialScores != null }
            val loading = page.locator("#candidate-preview-scores-loading")
            val retry = page.locator("#candidate-preview-scores-retry")
            val sort = page.locator("#candidate-preview-score-sort")
            assertThat(loading).isVisible()
            assertThat(sort).hasCount(0)
            val loadedGeometry = geometryRequests
            val failedRequest = checkNotNull(initialScores)
            val failedUrl = failedRequest.request().url()
            injectedScoreUrl = failedUrl
            val injectedError = "503 GET $failedUrl"
            failedRequest.fulfill(Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
            page.waitForCondition { injectedError in serverErrorResponses }
            serverErrorResponses.remove(injectedError)
            if (page.context().browser()?.browserType()?.name() == "chromium") {
                page.waitForCondition { handledInjectedDiagnostic }
            }

            assertThat(page.locator("#candidate-preview-scores-failed")).isVisible()
            assertThat(page.locator("#candidate-preview-map")).isVisible()
            assertThat(retry).isEnabled()
            retry.scrollComposeInMainList()
            captureEvidence("candidate-approved-scores-retry-wide")
            retry.clickComposeInMainList()
            sort.waitFor()
            assertThat(retry).hasCount(0)
            assertEquals(2, scoreRequests)
            assertEquals(loadedGeometry, geometryRequests, "Score retry must not reload the geometry snapshot")

            val search = page.locator("#candidate-preview-search")
            // This helper clicks the actual Compose field and waits for the backing input to
            // accept keyboard events; a pointer hit is not yet a ready editor on Wasm.
            page.fillCompose("Search candidate places", "no match xvzz0", testTagOverride = "candidate-preview-search")
            assertThat(search).hasText("no match xvzz0")
            assertThat(page.locator("#candidate-preview-empty")).isVisible()
            // Do not call fillCompose again: prove that the same editor retains keyboard focus.
            page.keyboard().press("Control+A")
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            page.keyboard().insertText("Ha Long Bay")
            assertThat(search).hasText("Ha Long Bay")
            val result = page.locator("#candidate-preview-item-ha-long-bay")
            result.waitFor()
            assertThat(page.locator("#candidate-preview-empty")).hasCount(0)
            result.clickComposeInMainList()
            assertThat(page.locator("#candidate-preview-detail #sight-score-profile")).containsText("Tripventory Score")
        } finally {
            page.offConsoleMessage(expectedScoreDiagnostic)
            page.unroute(scorePath)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a regular account sees an approved candidate score without enabling the private pilot`() = withFailureArtifact {
        openPreview()
        assertThat(page.locator("#candidate-preview-import-pilot")).hasCount(0)
        assertThat(page.locator("#candidate-preview-score-sort")).isVisible()
        page.fillCompose("Search candidate places", "Ha Long Bay", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-item-ha-long-bay").clickComposeInMainList()
        val profile = page.locator("#candidate-preview-detail #sight-score-profile")
        assertThat(profile).containsText("Tripventory Score")
        profile.scrollComposeInMainList()
        captureEvidence("candidate-approved-score-phone")
    }

    @Test
    @Tag("smoke")
    fun `approved candidates can be compared and filtered by their exact score`() = withFailureArtifact {
        openPreview()
        assertThat(page.locator("#candidate-preview-import-pilot")).hasCount(0)
        val sort = page.locator("#candidate-preview-score-sort")
        assertThat(sort).isVisible()

        fun search(value: String) = page.fillCompose("Search candidate places", value,
            testTagOverride = "candidate-preview-search")
        val haLong = page.locator("#candidate-preview-item-ha-long-bay")
        val yellowstone = page.locator("#candidate-preview-item-yellowstone")
        search("Ha Long Bay")
        haLong.clickComposeInMainList()
        page.locator("#candidate-preview-compare-select").clickComposeInMainList()
        search("Yellowstone")
        yellowstone.clickComposeInMainList()

        val comparison = page.locator("#candidate-preview-detail #sight-score-comparison")
        assertThat(comparison).containsText("Ha Long Bay")
        assertThat(comparison).containsText("Yellowstone")
        for (criterion in listOf("WOW", "Unique", "Story", "Vibe", "Adventure")) {
            assertThat(comparison).containsText(criterion)
        }
        comparison.scrollComposeInMainList()
        captureEvidence("candidate-approved-score-comparison")

        page.locator("#candidate-preview-detail-close").clickComposeInMainList()
        sort.clickComposeInMainList()
        val threshold = page.locator("#candidate-preview-score-min-980")
        threshold.clickComposeInMainList()
        assertThat(yellowstone).isVisible() // Exact 9.801 qualifies at 9.8.
        search("Ha Long Bay")
        assertThat(page.locator("#candidate-preview-empty")).isVisible()
        assertThat(haLong).hasCount(0) // Exact 9.6245 falls below 9.8.
        page.locator("#candidate-preview-empty").scrollComposeInMainList()
        captureEvidence("candidate-approved-score-filter")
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
        saveReviewedScoreCard()
        captureEvidence("candidate-reviewed-score-card-saved")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone can save the reviewed score card from the canonical attraction`() = withFailureArtifact {
        assertEquals(390, checkNotNull(page.viewportSize()).width)
        saveReviewedScoreCard()
        assertThat(page.locator("#navigation-explore")).isVisible()
        captureEvidence("candidate-reviewed-score-card-saved-phone")
    }

    private fun saveReviewedScoreCard() {
        page.navigate("$webBaseUrl/#/explore/collections")
        page.locator("#world-set-toggle-unesco-sights").clickComposeInMainList()
        // The canonical World Icons Matterhorn has both approved published art and a real reviewed seed.
        // Do not fabricate a score in a response or treat the unrelated Colosseum draft art as published.
        val member = page.locator("[id^='world-set-member-unesco-sights-']")
            .filter(Locator.FilterOptions().setHasText("Matterhorn"))
        assertThat(member).hasCount(1)
        assertThat(member).hasAttribute("id", Pattern.compile("world-set-member-unesco-sights-.*-published"))
        member.clickComposeInMainList()
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        val profile = page.locator("#sight-score-profile")
        assertThat(profile).containsText(Pattern.compile("Rank .+ of .+ rated places"))
        assertThat(profile.getByText("Tripventory Score", Locator.GetByTextOptions().setExact(true))).hasCount(0)

        val save = page.locator("#sight-score-share-card")
        val download = page.waitForDownload { save.clickComposeInMainList() }
        assertEquals("tripventory-score.png", download.suggestedFilename())
        val image = javax.imageio.ImageIO.read(download.path().toFile())
        assertEquals(768, image.width)
        assertEquals(960, image.height)
        val result = page.locator("#sight-score-share-result")
        assertThat(result).hasText("Score card ready.")
        result.scrollComposeInMainList()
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
            page.route("**/api/v1/explore/candidate-preview/approved-scores") { route ->
                route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("{}"))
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
            page.unroute("**/api/v1/explore/candidate-preview/approved-scores")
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

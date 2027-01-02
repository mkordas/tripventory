package io.tripventory.e2e

import com.microsoft.playwright.ConsoleMessage
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import java.util.regex.Pattern
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import io.tripventory.shared.art.PlaceArtPack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.function.Consumer

class CandidatePreviewWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a legacy entity score remains visible without an official rank`() = withFailureArtifact {
        val id = "73281a41-c847-6d9f-a427-62aa7b2efd28"
        val entityPath = "**/api/v1/entities/$id"
        val officialPath = "**/api/v1/explore/editorial-sights"
        page.route(officialPath) { route ->
            if (route.request().method() == "GET") {
                route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("[]"))
            } else route.resume()
        }
        page.route(entityPath) { route ->
            if (route.request().method() != "GET") return@route route.resume()
            val response = route.fetch()
            check(response.ok()) { "Canonical entity fixture returned ${response.status()}" }
            val card = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
            // A mixed-version client can receive a score but no official ranking entry.
            card.add("publishedScore", com.google.gson.JsonParser.parseString("""{
                "score":{"wow":860,"uniqueness":860,"significance":860,"atmosphere":860,"experience":860,
                         "rationale":"Synthetic compatibility fixture","source":"test:legacy-entity-score","status":"REVIEWED"},
                "rank":1,"ordinal":1,"rankedCount":1,"reviewedOn":"2026-01-01","officialRank":false
            }"""))
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(card.toString()))
        }
        try {
            page.navigate("$webBaseUrl/#/explore")
            page.fillCompose("Search countries, cities, sights or airports", "Iguazu")
            page.locator("#explore-place-open-$id").clickComposeInMainList()
            assertThat(page.locator("#entity-name")).isVisible()
            assertThat(page.locator("#entity-place-art-ready-ghost, #entity-place-art-ready-inked")).isVisible()
            assertThat(page.locator("#approved-place-photo")).hasCount(0)
            val score = page.locator("#sight-score-profile")
            assertThat(score).isVisible()
            assertThat(page.getByText("Tripventory Score", Page.GetByTextOptions().setExact(true))).hasCount(1)
            assertThat(page.locator("#sight-score-unranked-total")).containsText("8.6")
            assertThat(score.getByText(Pattern.compile("Rank [0-9]+ of"))).hasCount(0)
            score.scrollComposeInMainList()
            captureEvidence("candidate-legacy-unranked-score-phone")
        } finally {
            page.unroute(entityPath)
            page.unroute(officialPath)
        }
    }

    @Test
    @Tag("smoke")
    fun `canonical Iguazu detail renders its approved offline photo with credit`() = withFailureArtifact {
        // A valid older index without this drawing exercises the photo fallback
        // without injecting network errors or suppressing browser diagnostics.
        val index = PlaceArtPack.write(emptyList()).indexBytes
        page.route("**/files/art/places-index.bin") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/octet-stream").setBodyBytes(index))
        }
        page.navigate("$webBaseUrl/#/explore")
        // The photo contract is independent of the map viewport. Use the public global list
        // instead of trying to scroll a nested desktop result pane via the outer map gutter.
        val fullListToggle = page.locator("#explore-toggle-map")
        fullListToggle.waitFor()
        assertThat(fullListToggle).containsText("Full list")
        // A late offline receipt shifted the real pill down 88px and the old
        // coordinate focused the native search instead. Its stale crop had
        // zero bright label pixels, versus 99 in the actual dark pill.
        val openFullList = fullListToggle.prepareSeatedPaintedPress(allowStableNotice = true, fullCssFrames = true) { image ->
            val w = image.width; val h = image.height
            val xs = w / 5 until w * 4 / 5
            val ys = h / 4 until h * 3 / 4
            val rows = ys.map { y -> xs.count { x ->
                val rgb = image.getRGB(x, y)
                minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145
            } }
            val fill = ys.sumOf { y -> xs.count { x ->
                val rgb = image.getRGB(x, y)
                listOf(0, 8, 16).all { shift ->
                    kotlin.math.abs(((rgb shr shift) and 255) - ((0x202A3C shr shift) and 255)) <= 16
                }
            } }
            val area = xs.count() * ys.count()
            area > 0 && rows.count { it >= 3 } >= 6 && rows.sum() >= 50 &&
                rows.none { it > w / 2 } && fill * 100 >= 55 * area
        }
        openFullList()
        val fullList = page.locator("#explore-full-list-mode")
        assertThat(fullList).isVisible()
        page.fillCompose("Search countries, cities, sights or airports", "Iguazu")
        fullList.locator("#explore-place-open-73281a41-c847-6d9f-a427-62aa7b2efd28").clickComposeInMainList()
        assertThat(page.locator("#entity-name")).containsText(Pattern.compile("Iguaz", Pattern.CASE_INSENSITIVE))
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
        details.locator("#candidate-preview-detail-close").clickComposeInMainList()
        details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(page.locator("#candidate-preview-item-sagrada-familia")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `official scores recover independently and atlas search still accepts the keyboard`() = withFailureArtifact {
        val scorePath = "**/api/v1/explore/editorial-sights"
        var initialScores: Route? = null
        var scoreRequests = 0
        val geometryRequests = mutableListOf<com.microsoft.playwright.Request>()
        val geometryResponses = mutableMapOf<com.microsoft.playwright.Request, Int>()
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
            if (request.method() == "GET" && request.url().substringBefore('?').endsWith("/api/v1/places/snapshot")) geometryRequests += request
        }
        page.onResponse { response ->
            val request = response.request()
            if (request.method() == "GET" && request.url().substringBefore('?').endsWith("/api/v1/places/snapshot")) {
                geometryResponses[request] = response.status()
            }
        }
        page.route(scorePath) { route ->
            if (++scoreRequests == 1) initialScores = route else route.resume()
        }
        try {
            page.navigate("$webBaseUrl/#/explore/map")
            val map = page.locator("#explore-map-screen")
            map.waitFor()
            page.locator("#explore-sight-map").waitFor()
            page.waitForCondition { initialScores != null }
            page.clickVisibleExploreTool("explore-filter-toggle")
            val loading = page.locator("#editorial-sights-loading")
            val retry = page.locator("#editorial-sights-retry")
            assertThat(loading).isVisible()
            page.waitForCondition { geometryResponses.isNotEmpty() && geometryRequests.all { it in geometryResponses } }
            val loadedGeometry = geometryRequests.size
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

            assertThat(retry).isVisible()
            assertThat(page.locator("#explore-sight-map")).isVisible()
            assertThat(retry).isEnabled()
            retry.scrollComposeInMainList()
            captureEvidence("candidate-approved-scores-retry-wide")
            retry.clickComposeInMainList()
            assertThat(retry).hasCount(0)
            assertThat(loading).hasCount(0)
            assertEquals(2, scoreRequests)
            // App startup independently revalidates the public place catalogue after 10 s.
            // A conditional 304 preserves the edition; never accept another full snapshot.
            page.waitForCondition { geometryRequests.drop(loadedGeometry).all { it in geometryResponses } }
            val additional = geometryRequests.drop(loadedGeometry)
            check(additional.size <= 1) { "Unexpected repeated geometry requests while retrying scores" }
            for (request in additional) {
                check(!request.headerValue("if-none-match").isNullOrBlank()) {
                    "Score retry must not request an unconditional geometry snapshot"
                }
                assertEquals(304, geometryResponses[request], "Score retry must not reload the geometry snapshot")
            }

            val search = page.locator("#explore-omni-search")
            // This helper clicks the actual Compose field and waits for the backing input to
            // accept keyboard events; a pointer hit is not yet a ready editor on Wasm.
            page.fillCompose("Search countries, cities, sights or airports", "no match xvzz0")
            assertThat(search).hasValue("no match xvzz0")
            assertThat(page.locator("#explore-empty-search-everywhere")).isVisible()
            // Do not call fillCompose again: prove that the same editor retains keyboard focus.
            page.keyboard().press("Control+A")
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            page.keyboard().insertText("Technik Museum Sinsheim")
            assertThat(search).hasValue("Technik Museum Sinsheim")
            val result = page.locator("[id='explore-result-sight:technik-museum-sinsheim']")
            result.waitFor()
            assertThat(page.locator("#explore-empty-search-everywhere")).hasCount(0)
            result.clickComposeInMainList()
            assertThat(page.locator("#editorial-sight-detail #sight-score-profile")).containsText("rated places")
        } finally {
            page.offConsoleMessage(expectedScoreDiagnostic)
            page.unroute(scorePath)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a regular account sees an exact independently rated site in normal Explore`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        assertThat(page.locator("#explore-candidate-preview-toggle")).hasCount(0)
        page.fillCompose("Search countries, cities, sights or airports", "Technik Museum Sinsheim")
        val item = page.locator("[id='explore-result-sight:technik-museum-sinsheim']")
        assertThat(item).hasCount(1)
        assertThat(item).containsText("Technik Museum Sinsheim")
        assertThat(item.locator("[id^='explore-actions-']")).hasCount(0)
        val marker = page.locator("[id='explore-map-node-p:sight:technik-museum-sinsheim']")
        marker.waitFor()
        marker.clickCompose()
        page.locator("[id='explore-preview-open-sight:technik-museum-sinsheim']").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore/sight:technik-museum-sinsheim") }
        val detail = page.locator("#editorial-sight-detail")
        assertThat(detail.locator("#sight-score-profile")).containsText("rated places")
        assertThat(detail.locator("#entity-mark-visited")).hasCount(0)
        assertThat(detail.locator("#entity-no-visits")).hasCount(0)
        page.reload()
        val profile = page.locator("#editorial-sight-detail #sight-score-profile")
        assertThat(profile).containsText("rated places")
        if (evidenceRequested("candidate-approved-score-phone")) {
            profile.scrollComposeInMainList()
            captureEvidence("candidate-approved-score-phone")
        }
    }

    @Test
    @Tag("smoke")
    fun `official sites can be compared and filtered by exact score in normal Explore`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()
        assertThat(page.locator("#explore-counter-complete")).isVisible()
        page.locator("#explore-filter-toggle").clickPaintedControl("main-scroll-list")
        assertThat(page.locator("#explore-filter-bar")).isVisible()
        page.locator("#editorial-sights-loading").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val tools = page.locator("#canonical-score-tools")
        tools.waitFor()
        tools.locator("#canonical-score-more").clickComposeInMainList()

        val panel = page.locator("#canonical-score-panel")
        panel.waitFor()
        fun comparisonSearch(value: String) {
            // HTML interop renders in the Web layer, not under the Compose semantics panel.
            val search = page.locator("input#canonical-score-compare-search")
            assertThat(panel).isVisible()
            assertThat(search).hasValue("")
            search.click()
            page.keyboard().type(value)
            assertThat(search).hasValue(value)
            // Focus leaves the native HTML editor before measuring the Compose chip.
            // Otherwise that first pointer event can dismiss the editor while the row reflows.
            page.keyboard().press("Tab")
            page.waitForCondition { search.evaluate("(input) => document.activeElement !== input") == true }
            assertThat(panel).isVisible()
            assertThat(search).hasValue(value)
        }
        comparisonSearch("Acropolis")
        val acropolis = panel.locator("[id^='canonical-score-compare-choice-']")
            .filter(Locator.FilterOptions().setHasText("Acropolis")).first()
        assertThat(acropolis).hasText("Acropolis of Athens")
        val acropolisId = checkNotNull(acropolis.getAttribute("id")).removePrefix("canonical-score-compare-choice-")
        acropolis.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(panel.locator("[id='canonical-score-compare-picked-$acropolisId']")).hasText("Acropolis of Athens")
        comparisonSearch("Technik Museum Sinsheim")
        val sinsheim = "sight:technik-museum-sinsheim"
        panel.locator("[id='canonical-score-compare-choice-$sinsheim']").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(panel.locator("[id='canonical-score-compare-picked-$sinsheim']")).hasText("Technik Museum Sinsheim")

        val comparison = panel.locator("#sight-score-comparison")
        assertThat(comparison).containsText("Acropolis")
        assertThat(comparison).containsText("Technik Museum Sinsheim")
        for (criterion in listOf("WOW", "Unique", "Story", "Vibe", "Adventure")) {
            assertThat(comparison).containsText(criterion)
        }
        comparison.scrollComposeInMainList()
        captureEvidence("candidate-approved-score-comparison")
        if (evidenceRequested("official-score-comparison-phone")) {
            val wide = checkNotNull(page.viewportSize())
            page.setViewportSize(390, 844)
            comparison.scrollComposeIntoView(bottomInset = 80.0)
            assertThat(comparison).containsText("Acropolis")
            assertThat(comparison).containsText("Technik Museum Sinsheim")
            for (criterion in listOf("WOW", "Unique", "Story", "Vibe", "Adventure")) {
                assertThat(comparison).containsText(criterion)
            }
            val bounds = checkNotNull(comparison.boundingBox())
            check(bounds.x >= 0 && bounds.x + bounds.width <= 391.0 &&
                bounds.y >= 0 && bounds.y + bounds.height <= 765.0) {
                "The full phone comparison must fit above bottom navigation, with both places and all five axes"
            }
            val leftTotal = checkNotNull(comparison.locator("#sight-score-total-left").boundingBox())
            val rightTotal = checkNotNull(comparison.locator("#sight-score-total-right").boundingBox())
            check(kotlin.math.abs(leftTotal.y - rightTotal.y) <= 1.0) {
                "Comparison totals must align even when only one place name wraps"
            }
            captureEvidence("official-score-comparison-phone")
            page.setViewportSize(wide.width, wide.height)
        }
        panel.locator("#canonical-score-done").clickComposeInMainList()
        panel.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))

        val threshold = tools.locator("#canonical-score-min-950")
        threshold.clickComposeInMainList()
        fun searchWithCanvasInput(query: String) {
            val search = page.locator("#explore-omni-search")
            // The native HTML interop editor can retain stale bounds while it is
            // clipped by the scrolled Compose list. Frame the actual toolbar
            // via its canvas filter control first, then require a visible,
            // actionable native input. Playwright clicks the real browser input
            // rather than clicking a hidden stale rectangle or injecting focus.
            // The split panel pins its toolbar near the top. Require the whole
            // actual control, not an impossible inset below a fixed toolbar.
            page.locator("#explore-filter-toggle").scrollComposeInMainList(verticalInset = 0.0, minimumStableMillis = 350L)
            assertThat(search).isVisible()
            page.waitForCondition {
                val input = search.boundingBox()
                val list = page.locator("#main-scroll-list").boundingBox()
                input != null && list != null && input.y >= list.y &&
                    input.y + input.height <= list.y + list.height
            }
            search.click()
            page.waitForCondition { search.evaluate("element => element.matches(':focus')") == true }
            page.keyboard().press("ControlOrMeta+A")
            page.keyboard().insertText(query)
            assertThat(search).hasValue(query)
        }
        // v0.4: Petra (9.7860) qualifies; Acropolis (9.2150) and Sinsheim (9.1075) do not.
        searchWithCanvasInput("Petra")
        page.locator("#explore-place-list [id^='explore-result-']")
            .filter(Locator.FilterOptions().setHasText("Petra")).first().waitFor()
        searchWithCanvasInput("Technik Museum Sinsheim")
        val empty = page.locator("#explore-place-list #screen-state-empty")
        assertThat(empty).isVisible() // Exact 9.1075 falls below 9.5.
        assertThat(page.locator("[id='explore-result-sight:technik-museum-sinsheim']")).hasCount(0)
        if (evidenceRequested("candidate-approved-score-filter")) {
            empty.scrollComposeInMainList()
            captureEvidence("candidate-approved-score-filter")
        }
    }

    @Test
    @Tag("smoke")
    fun `owner can load and clear a private score file in the research preview`() = withFailureArtifact {
        exerciseSyntheticScorePilot(phone = false) { captureEvidence("candidate-preview-synthetic-score-method") }
    }

    @Test
    @Tag("mobile")
    @Tag("touch")
    @Tag("smoke")
    fun `phone shows the rounded synthetic score and its expanded method above navigation`() = withFailureArtifact {
        exerciseSyntheticScorePilot(phone = true) { captureEvidence("candidate-preview-synthetic-score-method-phone") }
    }

    @Test
    @Tag("smoke")
    fun `reviewed attraction with original art can explicitly save its score card`() = withFailureArtifact {
        saveReviewedScoreCard(frameResult = evidenceRequested("candidate-reviewed-score-card-saved"))
        captureEvidence("candidate-reviewed-score-card-saved")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone can save the reviewed score card from the canonical attraction`() = withFailureArtifact {
        assertEquals(390, checkNotNull(page.viewportSize()).width)
        saveReviewedScoreCard(frameResult = evidenceRequested("candidate-reviewed-score-card-saved-phone"))
        assertThat(page.locator("#entity-back")).isVisible()
        assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        captureEvidence("candidate-reviewed-score-card-saved-phone")
    }

    private fun saveReviewedScoreCard(frameResult: Boolean) {
        page.navigate("$webBaseUrl/#/explore/collections")
        val viewport = checkNotNull(page.viewportSize())
        val mobileNavTop = if (viewport.width < 600) {
            val nav = page.locator("#navigation-explore")
            nav.waitFor()
            checkNotNull(nav.boundingBox()).y
        } else null
        waitForCollectionsAnchor(page, mobileNavTop)
        val worldIconsToggle = page.locator("#world-set-toggle-unesco-sights")
        val bottomInset = if (checkNotNull(page.viewportSize()).width < 600) 112.0 else 0.0
        worldIconsToggle.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertThat(worldIconsToggle).hasAttribute("aria-label", Pattern.compile("Show items|Hide items"))
        if (worldIconsToggle.getAttribute("aria-label") == "Show items") {
            worldIconsToggle.clickPaintedControl("main-scroll-list")
        }
        assertThat(worldIconsToggle).hasAttribute("aria-label", "Hide items")
        // The canonical World Icons Matterhorn has both approved published art and a real reviewed seed.
        // Do not fabricate a score in a response or treat the unrelated Colosseum draft art as published.
        val member = page.locator("[id^='world-set-member-unesco-sights-']")
            .filter(Locator.FilterOptions().setHasText("Matterhorn"))
        assertThat(member).hasCount(1)
        assertThat(member).hasAttribute("id", Pattern.compile("world-set-member-unesco-sights-.*-published"))
        member.clickComposeInMainList()
        // The entity route mounts immediately, but the canonical card is fetched separately.
        val card = page.locator("#entity-card")
        card.waitFor()
        assertThat(card.locator("#entity-name")).hasText("Matterhorn")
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
        if (frameResult) result.scrollComposeInMainList()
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
            openPreview(touch = phone)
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
            val radar = profile.locator("#sight-score-radar")
            assertThat(radar).isVisible()
            if (phone) {
                val viewportHeight = checkNotNull(page.viewportSize()).height
                val nav = page.locator("#navigation-explore")
                val close = details.locator("#candidate-preview-detail-close")
                // Frame the actual close action above navigation. The following
                // assertions separately require the whole method and comparison.
                close.scrollComposeIntoView(
                    bottomInset = viewportHeight - checkNotNull(nav.boundingBox()).y,
                    minimumStableMillis = 350L,
                )
                val method = checkNotNull(explanation.boundingBox())
                val compare = checkNotNull(details.locator("#candidate-preview-compare-select").boundingBox())
                org.junit.jupiter.api.Assertions.assertTrue(
                    method.height > 0 && compare.height > 0 &&
                        method.y + method.height <= compare.y + 1 &&
                        compare.y + compare.height <= checkNotNull(nav.boundingBox()).y,
                    "Score method and Compare must be distinct visible targets above navigation",
                )
                explanation.tapComposeInMainList()
            } else {
                explanation.clickComposeInMainList()
            }
            if (phone) assertThat(radar).hasCount(0)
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
            // The neighboring Compare action closes this detail and removes the starter.
            assertThat(details.locator("#candidate-preview-compare-select")).hasCount(1)
            if (phone) {
                val nav = page.locator("#navigation-explore")
                val navY = checkNotNull(nav.boundingBox()).y
                val height = checkNotNull(page.viewportSize()).height
                // Expanded profile exceeds the phone viewport. Frame the actual
                // header, not its oversized parent, and measure both texts with
                // the pane and navigation in the same settled browser frame.
                roundedTotal.scrollComposeInMainList(browserBottomInset = height - navY, minimumStableMillis = 350L)
                val controls = roundedTotal.or(rounding).or(nav).or(page.locator("#main-scroll-list"))
                val fits = controls.evaluateAll("""nodes => new Promise(resolve => {
                    const end = performance.now() + 15000;
                    let previous, since;
                    function sample(now) {
                        if (now >= end) return resolve(false);
                        const pane = nodes.find(n => n.id === 'main-scroll-list');
                        const nav = nodes.find(n => n.id === 'navigation-explore');
                        const texts = nodes.filter(n => n !== pane && n !== nav);
                        if (nodes.length === 4 && pane && nav && texts.length === 2 &&
                            nodes.every(n => n.isConnected && n.getClientRects().length > 0 &&
                                getComputedStyle(n).visibility === 'visible')) {
                            const rects = nodes.map(n => n.getBoundingClientRect());
                            const frame = pane.getBoundingClientRect();
                            const bottom = Math.min(frame.bottom, nav.getBoundingClientRect().top);
                            if (texts.every(n => {
                                const b = n.getBoundingClientRect();
                                return b.height > 0 && b.width > 0 && b.top >= Math.max(0, frame.top) - 1 &&
                                    b.bottom <= Math.min(innerHeight, bottom) + 1 &&
                                    b.left >= Math.max(0, frame.left) - 1 && b.right <= Math.min(innerWidth, frame.right) + 1;
                            })) {
                                const box = rects.flatMap(b => [b.x,b.y,b.width,b.height]);
                                if (!previous || box.some((v,i) => Math.abs(v - previous[i]) >= 1)) {
                                    previous = box; since = now;
                                } else if (now - since >= 350) return resolve(true);
                            } else previous = null;
                        } else previous = null;
                        requestAnimationFrame(sample);
                    }
                    requestAnimationFrame(sample);
                })""") == true
                org.junit.jupiter.api.Assertions.assertTrue(fits,
                    "Rounded score and expanded explanation must both be in the actual viewport above navigation")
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

    /** Compatibility calibration tests use the explicit owner surface, never the ordinary Explore route. */
    private fun openPreview(touch: Boolean = false) {
        page.route("**/api/v1/explore/candidate-preview/pilot-access") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("true"))
        }
        page.navigate("$webBaseUrl/#/explore")
        openPreviewFromMapToolbar(touch)
        page.locator("#candidate-preview-map").waitFor()
    }

    private fun openPreviewFromMapToolbar(touch: Boolean = false) {
        val map = page.locator("#explore-map-screen")
        map.waitFor()
        if (map.locator("#explore-phone-toolbar").isVisible) {
            val exploreUrl = page.url()
            check(exploreUrl.substringAfter('#') in setOf("/explore", "/explore/map"))
            val controls = map.locator("#explore-phone-filter-sheet-controls")
            if (!controls.isVisible) {
                // The semantics can settle before the phone's painted toolbar reflows.
                // Require the actual button pixels and its enclosing toolbar to agree
                // before sending one real touch; a missed tap previously opened Settings.
                val filter = map.locator("#explore-phone-toolbar").locator("#explore-filter-toggle")
                val box = filter.requireStablePaintedBounds(verticalInset = 0.0, containerId = "explore-phone-toolbar")
                check(page.url() == exploreUrl) { "Explore route changed before the filter action" }
                if (touch) page.touchscreen().tap(box.x + box.width / 2.0, box.y + box.height / 2.0)
                else page.mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
            }
            assertThat(controls).isVisible()
            check(page.url() == exploreUrl) { "Filter action must stay in Explore" }
            val toolbarAction = controls.locator("#explore-candidate-preview-toggle")
            toolbarAction.scrollComposeInMainList(minimumStableMillis = 350L)
            val action = toolbarAction.requireStablePaintedBounds(verticalInset = 0.0)
            check(page.url() == exploreUrl) { "Explore route changed before the preview action" }
            if (touch) page.touchscreen().tap(action.x + action.width / 2.0, action.y + action.height / 2.0)
            else page.mouse().click(action.x + action.width / 2.0, action.y + action.height / 2.0)
        } else {
            // The first loading frame can retain a previous toolbar geometry. The real
            // catalogue counter and painted button must both settle before one physical click.
            assertThat(page.locator("#explore-counter-complete")).isVisible()
            val button = map.locator("#explore-candidate-preview-toggle")
            check(button.isEnabled())
            val action = button.requireStablePaintedBounds(verticalInset = 0.0)
            if (touch) page.touchscreen().tap(action.x + action.width / 2.0, action.y + action.height / 2.0)
            else page.mouse().click(action.x + action.width / 2.0, action.y + action.height / 2.0)
        }
    }
}

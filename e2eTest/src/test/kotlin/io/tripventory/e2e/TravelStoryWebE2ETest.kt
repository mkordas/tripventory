package io.tripventory.e2e

import com.microsoft.playwright.Mouse
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import java.awt.image.BufferedImage
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.URI
import kotlin.test.assertEquals

/**
 * Genuine FULL-STACK Compose Web Playwright E2E for Travel Story (TV-1170, OD-59–OD-64, §14).
 *
 * - ZERO `page.route(...)` mocking of `/api/v1/stories`, `/api/v1/journeys`, `/api/v1/account/travel-context`,
 *   or `/api/v1/places`.
 * - Hits the REAL Spring Boot backend (`@Profile("local")` deterministic `StoryExtractor` / `SpeechTranscriber`),
 *   REAL PostgreSQL/PostGIS persistence (`LocalStoryCitiesFixtureSeeder` + `SignaturePlaceCatalogImporter`),
 *   REAL OD-64 `WITHIN_CITY_BOUNDARY` propagation, REAL atomic commit + footprint/TP reveal, and REAL page reload!
 * - Uses synthetic shifted years (`1984` / `1994` / `2002–2003`), never verbatim prompt dates.
 */
class TravelStoryWebE2ETest : WebE2ESupport() {

    private fun configureStoryStub(aiAvailable: Boolean? = null, failNextCommitOnce: Boolean? = null) {
        val params = buildList {
            if (aiAvailable != null) add("aiAvailable=$aiAvailable")
            if (failNextCommitOnce != null) add("failNextCommitOnce=$failNextCommitOnce")
        }.joinToString("&")
        val url = "$backendBaseUrl/__test/story-stub" + if (params.isNotEmpty()) "?$params" else ""
        val req = HttpRequest.newBuilder(URI.create(url))
            .apply { fixtureOrigin?.let { header("Origin", it) } }
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.discarding())
        check(resp.statusCode() in 200..299) { "Failed to configure local story stub: HTTP ${resp.statusCode()}" }
    }

    private fun reviewBottomInset(): Double {
        val footer = page.locator("#story-review-footer")
        footer.waitFor()
        val bounds = requireNotNull(footer.boundingBox()) { "Story review footer bounds unavailable" }
        val viewportHeight = requireNotNull(page.viewportSize()).height.toDouble()
        return (viewportHeight - bounds.y + 4.0).coerceAtLeast(10.0)
    }

    private fun com.microsoft.playwright.Locator.clickFocusedStoryControl() =
        clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)

    private fun com.microsoft.playwright.Locator.clickStoryReviewControl() =
        clickCompose(bottomInset = reviewBottomInset(), requireWholeBounds = true, minimumStableMillis = 350L)

    // A stable patch of the Overview header is not enough: witness the actual
    // centered plus (four bright arms and dark diagonals) within the target crop.
    private fun quickCapturePlusPainted(image: BufferedImage): Boolean {
        val size = minOf(image.width, image.height)
        if (size < 24) return false
        val cx = image.width / 2
        val cy = image.height / 2
        val arm = (size * 0.105 + 0.5).toInt()
        val radius = maxOf(1, size / 48)
        fun ink(dx: Int, dy: Int): Boolean =
            (cy + dy - radius..cy + dy + radius).any { y ->
                (cx + dx - radius..cx + dx + radius).any { x ->
                    val rgb = image.getRGB(x, y)
                    ((rgb shr 16) and 255) >= 180 && ((rgb shr 8) and 255) >= 180 && (rgb and 255) >= 180
                }
            }
        return ink(0, 0) && ink(-arm, 0) && ink(arm, 0) && ink(0, -arm) && ink(0, arm) &&
            !ink(-arm, -arm) && !ink(-arm, arm) && !ink(arm, -arm) && !ink(arm, arm)
    }

    private fun com.microsoft.playwright.Locator.openPaintedStoryCapture() {
        val initial = requireNotNull(boundingBox()) { "Quick Capture bounds unavailable" }
        val x = initial.x + initial.width / 2
        val y = initial.y + initial.height / 2
        page().mouse().move(x, y)
        // Keep the pointer seated through real, stable, plus-specific paint.
        // If the header shifts under it, fail rather than introduce a second click.
        val ready = requireStablePaintedBounds(verticalInset = 0.0, containerId = "global-header",
            allowStableNotice = true, paintReady = ::quickCapturePlusPainted)
        check(kotlin.math.abs(ready.x + ready.width / 2 - x) < 1.0 &&
            kotlin.math.abs(ready.y + ready.height / 2 - y) < 1.0 && isEnabled()) {
            "Quick Capture moved beneath the seated pointer or became disabled"
        }
        page().mouse().click(x, y, Mouse.ClickOptions().setDelay(100.0))
    }

    private fun assertClearAboveBottomEdge(target: com.microsoft.playwright.Locator, label: String) {
        val box = requireNotNull(target.boundingBox()) { "$label bounds unavailable" }
        val viewportHeight = requireNotNull(page.viewportSize()) { "Viewport size unavailable" }.height.toDouble()
        val bottomEdge = box.y + box.height
        check(bottomEdge <= viewportHeight - 4.0) {
            "$label clipped below viewport: bottom=$bottomEdge, viewportHeight=$viewportHeight"
        }
        val nav = page.locator("#navigation-overview")
        if (nav.count() > 0 && nav.isVisible()) {
            val navBox = nav.boundingBox()
            if (navBox != null && navBox.height > 0.0) {
                check(bottomEdge <= navBox.y - 2.0) {
                    "$label clipped behind bottom nav bar: bottom=$bottomEdge, navTop=${navBox.y}"
                }
            }
        }
    }

    /** Scroll the actual reveal content, never the dimmed story review behind it. */
    private fun frameRevealTarget(target: com.microsoft.playwright.Locator) {
        val content = page.locator("#world-reveal-content")
        val done = page.locator("#world-reveal-close")
        target.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        fun framed(): Boolean {
            val box = target.boundingBox() ?: return false
            val scroll = content.boundingBox() ?: return false
            val footer = done.boundingBox() ?: return false
            return box.y >= scroll.y - 1.0 && box.y + box.height <= minOf(scroll.y + scroll.height, footer.y) - 2.0
        }
        repeat(5) {
            if (framed()) {
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                if (framed()) return
            }
            val box = requireNotNull(target.boundingBox())
            val scroll = requireNotNull(content.boundingBox())
            val footer = requireNotNull(done.boundingBox())
            val centerY = (scroll.y + minOf(scroll.y + scroll.height, footer.y)) / 2.0
            page.mouse().move(scroll.x + scroll.width / 2.0, centerY)
            page.mouse().wheel(0.0, box.y + box.height / 2.0 - centerY)
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            runCatching { page.waitForCondition({ framed() }, com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(1000.0)) }
        }
        check(framed()) {
            "World Reveal target is clipped instead of fully visible above Done: $target, " +
                "targetBox=${target.boundingBox()}, scrollBox=${content.boundingBox()}, doneBox=${done.boundingBox()}"
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `standalone places and flights are visible and individually removable before consent`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/story")
        page.locator("#story-transcript-input").waitFor()
        page.fillCompose("Your travel story", "I visited Siena in 1994 and flew KRK to FRA in 2019, separately.",
            testTagOverride = "story-transcript-input")
        page.locator("#story-reconstruct-btn").clickFocusedStoryControl()
        val standalone = page.locator("#story-standalone-records")
        standalone.waitFor()
        val visit = standalone.locator("#story-visit-row-sv-1")
        val flight = standalone.locator("#story-flight-card-sf-1")
        assertThat(visit).containsText("Siena")
        assertThat(flight).containsText("KRK")
        assertThat(flight).containsText("FRA")
        val town = visit.locator("#story-just-town-sv-1")
        town.clickStoryReviewControl()
        assertThat(town).containsText("Show attraction")
        val toggleVisit = visit.locator("#story-toggle-visit-sv-1")
        toggleVisit.clickStoryReviewControl()
        assertThat(toggleVisit).containsText("Restore")
        val toggleFlight = flight.locator("#story-toggle-flight-sf-1")
        toggleFlight.clickStoryReviewControl()
        assertThat(toggleFlight).containsText("Restore")
        assertThat(page.locator("#story-save-btn")).isDisabled()
        toggleVisit.clickStoryReviewControl()
        assertThat(toggleVisit).containsText("Remove")
        val save = page.locator("#story-save-btn")
        assertThat(save).isEnabled()
        val response = page.waitForResponse({ r ->
            r.request().method() == "POST" && r.url().endsWith("/api/v1/stories/commit")
        }) { save.clickFocusedStoryControl() }
        check(response.ok()) { "Standalone story commit failed: HTTP ${response.status()}" }
        val payload = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
        assertEquals(1, payload.getAsJsonArray("createdVisitIds").size())
        assertEquals(0, payload.getAsJsonArray("createdFlightIds")?.size() ?: 0)
        assertEquals(0, payload.getAsJsonArray("createdJourneyIds")?.size() ?: 0)
        val submitted = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
        val savedVisit = submitted.getAsJsonArray("standaloneVisits").single().asJsonObject
        assertEquals("CITY", savedVisit.get("entityType").asString)
        check(savedVisit.get("mappedFromCityId") == null || savedVisit.get("mappedFromCityId").isJsonNull)
        assertThat(page.locator("#world-reveal-content")).isVisible()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `flights told without numbers are saved once a planned one has times`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/story")
        page.locator("#story-transcript-input").waitFor()
        page.fillCompose("Your travel story", "I flew KRK to FRA yesterday and fly back from FRA to KRK in three days.",
            testTagOverride = "story-transcript-input")
        page.locator("#story-reconstruct-btn").clickFocusedStoryControl()
        val records = page.locator("#story-standalone-records")
        records.waitFor()
        assertThat(records).not().containsText("UNKNOWN")
        assertThat(page.locator("#story-save-btn")).isDisabled()
        captureEvidence("travel-story-told-flights-phone", stable = true)

        page.locator("#story-edit-flight-sf-2").clickStoryReviewControl()
        for ((end, hour) in listOf("departure" to 10, "arrival" to 13)) {
            val tag = "story-flight-sf-2-$end"
            page.locator("#$tag-time").clickStoryReviewControl()
            page.locator("#$tag-hour-$hour").clickStoryReviewControl()
            page.locator("#$tag-tens-0").clickStoryReviewControl()
            page.locator("#$tag-minute-0").clickStoryReviewControl()
        }
        captureEvidence("travel-story-flight-editor-phone", stable = true)
        page.locator("#story-flight-sf-2-apply").clickStoryReviewControl()
        assertThat(page.locator("#story-flight-card-sf-2")).containsText("10:00–13:00")
        val save = page.locator("#story-save-btn")
        assertThat(save).isEnabled()
        val response = page.waitForResponse({ r ->
            r.request().method() == "POST" && r.url().endsWith("/api/v1/stories/commit")
        }) { save.clickFocusedStoryControl() }
        check(response.ok()) { "Told flights commit failed: HTTP ${response.status()} ${response.text()}" }
        val payload = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
        assertEquals(2, payload.getAsJsonArray("createdFlightIds").size())
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a missing departure can be filled from the real catalogue and removed again without saving`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/story")
        page.locator("#story-transcript-input").waitFor()
        page.fillCompose(
            "Your travel story",
            "I visited Siena without specifying a departure.",
            testTagOverride = "story-transcript-input"
        )
        page.locator("#story-reconstruct-btn").clickFocusedStoryControl()
        val question = page.locator("#story-followup-ask-travel-base")
        assertThat(question).isVisible()
        assertThat(page.locator("#story-base-query")).hasCount(0)
        page.locator("#story-followup-open-base").clickStoryReviewControl()
        page.fillCompose("Search city or country", "Mariazell", testTagOverride = "story-base-query")
        val match = page.locator("[id^='story-base-result-']").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Mariazell"))
        assertThat(match).hasCount(1)
        match.clickStoryReviewControl()
        assertThat(question).isHidden()
        val assumption = page.locator("[id^='story-assumption-origin:']")
        assertThat(assumption).containsText("Mariazell")
        page.locator("[id^='story-assumption-remove-origin:']").clickStoryReviewControl()
        assertThat(assumption).isHidden()
        assertThat(question).isHidden()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `full-stack synthetic story parses, edits review, retries real 503, commits to PostGIS, reveals world, and survives reload`() = withFailureArtifact {
        // 1. Navigate to /#/story and enter the synthetic shifted §14 story.
        page.navigate("$webBaseUrl/#/story")
        val input = page.locator("#story-transcript-input")
        input.waitFor()
        assertThat(input).isVisible()
        page.fillCompose(
            "Your travel story",
            "In 1994 I travelled to Italy from Poland (July to September): Siena, Assisi, Florence, Pisa. " +
                "When I was 18 I cycled via Mariacel, Venice, Assisi again and Rome, returning by coach to Poland.",
            testTagOverride = "story-transcript-input"
        )
        val reconstruct = page.locator("#story-reconstruct-btn")
        assertThat(reconstruct).isEnabled()
        val voice = page.locator("#story-start-voice-btn")
        if (voice.count() > 0) {
            page.waitForCondition {
                val primary = reconstruct.boundingBox()
                val secondary = voice.boundingBox()
                primary != null && secondary != null && primary.y + primary.height <= secondary.y
            }
        }
        assertClearAboveBottomEdge(reconstruct, "Reconstruct journeys button")
        captureEvidence("travel-story-transcript-phone", stable = true)
        reconstruct.clickFocusedStoryControl()

        // 2. REAL POST /api/v1/stories/parse -> Story Review with 2 journeys, 8 visits, real OD-64 links.
        val review = page.locator("#story-review-screen")
        review.waitFor()
        assertThat(page.locator("#story-review-summary")).containsText("2")
        assertThat(page.locator("#story-journey-map-unordered")).isVisible()
        val visitRows = review.locator("[id^='story-visit-row-']")
        visitRows.nth(1).waitFor()
        page.waitForCondition {
            val first = visitRows.nth(0).boundingBox()
            val second = visitRows.nth(1).boundingBox()
            first != null && second != null && kotlin.math.abs(first.x - second.x) < 1.0 &&
                kotlin.math.abs(first.width - second.width) < 1.0 && second.y >= first.y + first.height - 1.0
        }
        assertClearAboveBottomEdge(page.locator("#story-save-btn"), "Sticky Save button")
        val italyFlag = review.locator("#story-hero-flags #trip-flag-ITA").first()
        assertThat(italyFlag).isVisible()
        val paintedFlag = javax.imageio.ImageIO.read(italyFlag.screenshot().inputStream())
        val middleY = paintedFlag.height / 2
        fun colorAt(x: Int) = java.awt.Color(paintedFlag.getRGB(x, middleY))
        val green = colorAt(paintedFlag.width / 6)
        val white = colorAt(paintedFlag.width / 2)
        val red = colorAt(paintedFlag.width * 5 / 6)
        check(green.green > green.red + 40 && green.green > green.blue + 30 &&
            white.red > 220 && white.green > 220 && white.blue > 220 &&
            red.red > red.green + 60 && red.red > red.blue + 60) { "Expected the painted Italian tricolour, not an unavailable glyph" }
        val editJourney = review.locator("[id^='story-edit-journey-']").first()
        val toggleJourney = review.locator("[id^='story-toggle-journey-']").first()
        assertThat(editJourney).isVisible()
        assertThat(toggleJourney).isVisible()
        val editBounds = requireNotNull(editJourney.boundingBox())
        val toggleBounds = requireNotNull(toggleJourney.boundingBox())
        check(kotlin.math.abs(editBounds.y - toggleBounds.y) <= 2.0) {
            "Phone journey actions should share a compact row, not stack vertically"
        }
        check(editBounds.height >= 48.0 && toggleBounds.height >= 48.0) {
            "Compact journey actions must retain minimum touch target height"
        }
        captureEvidence("travel-story-review-phone", stable = true)
        val unorderedMap = page.locator("#story-journey-map-unordered")
        unorderedMap.scrollComposeIntoView(bottomInset = reviewBottomInset())
        assertClearAboveBottomEdge(unorderedMap, "Unordered journey map")
        check(requireNotNull(unorderedMap.boundingBox()).let { it.y + it.height } <=
            requireNotNull(page.locator("#story-review-footer").boundingBox()).y - 4.0) {
            "Unordered map must be fully above the sticky review footer"
        }
        captureEvidence("travel-story-review-map-phone", stable = true)

        // 3. Answer birth year 1984 using the tap-only picker -> REAL POST /api/v1/stories/recompute!
        val birthDecade = page.locator("#birth-decade-1980")
        assertThat(birthDecade).hasCount(0)
        page.locator("#story-followup-open-birth").clickStoryReviewControl()
        birthDecade.first().waitFor()
        assertThat(birthDecade.first()).isVisible()
        birthDecade.first().clickCompose()
        val birthYear1984 = page.locator("#birth-year-1984")
        birthYear1984.waitFor()
        birthYear1984.clickCompose()
        // The birth-year response removes the follow-up card and moves the next hit target.
        // Wait for that real server-backed transition before interacting with the next control.
        assertThat(page.locator("#story-followup-ask-birth-year")).isHidden()
        val save = page.locator("#story-save-btn")
        assertThat(save).isEnabled()

        // 4. Open Signature Places sheet and verify §4.6 conflated landmarks are NOT preselected.
        val suggestionsBanner = page.locator("#story-suggestions-banner")
        suggestionsBanner.waitFor()
        assertThat(suggestionsBanner).isVisible()
        assertThat(suggestionsBanner).containsText("0 included in save")
        suggestionsBanner.clickStoryReviewControl()
        val sheet = page.locator("#signature-places-sheet")
        sheet.waitFor()
        assertThat(sheet).isVisible()
        val toggles = sheet.locator("[id^='signature-toggle-']")
        toggles.first().waitFor()
        val conflatedRefs = listOf(":91" to "Colosseum", ":395" to "Leaning Tower of Pisa", ":174" to "Florence Cathedral")
        var checkedConflated = 0
        for ((suffix, _) in conflatedRefs) {
            val toggle = sheet.locator("[id^='signature-toggle-'][id$='$suffix']")
            if (toggle.count() > 0) {
                checkedConflated++
                assertThat(toggle).hasText("Add")
                assertThat(toggle).not().containsText("Remove")
            }
        }
        check(checkedConflated > 0) { "Expected at least one §4.6 conflated landmark (91/395/174) in suggestions sheet" }
        captureEvidence("travel-story-suggestions-phone")
        val doneBtn = page.locator("#signature-done")
        doneBtn.clickCompose()
        assertThat(sheet).isHidden()

        // 5. Toggle OD-64 "Just the town" on Siena (journey-1-v-1) -> REAL recompute!
        val justTown = page.locator("#story-just-town-journey-1-v-1")
        justTown.waitFor()
        assertThat(justTown).isVisible()
        assertThat(justTown).containsText("Just the town")
        justTown.clickStoryReviewControl()
        assertThat(justTown).containsText("Show attraction")
        assertThat(save).isEnabled()
        // Flip back to attraction so real PostGIS save links Siena -> Historic Centre of Siena.
        justTown.clickStoryReviewControl()
        assertThat(justTown).containsText("Just the town")
        assertThat(save).isEnabled()

        // 6. Trigger real backend HTTP 503 on first save -> verify error shown & edits preserved.
        configureStoryStub(failNextCommitOnce = true)
        // The latest server recompute must finish before the user can commit;
        // never force-click an old optimistic review snapshot.
        assertThat(save).isEnabled()
        val beforeCommitConsole = consoleErrors.size
        val failedCommit = page.waitForResponse({ response ->
            response.request().method() == "POST" && response.url().endsWith("/api/v1/stories/commit")
        }) { save.clickFocusedStoryControl() }
        assertThat(save).isEnabled()
        check(failedCommit.status() == 503) { "Expected the real one-shot 503, got ${failedCommit.status()}" }
        val expectedCommitFailure = "503 POST ${failedCommit.url()}"
        page.waitForCondition { expectedCommitFailure in serverErrorResponses }
        check(serverErrorResponses.remove(expectedCommitFailure)) {
            "Expected exact one-shot commit failure '$expectedCommitFailure', got $serverErrorResponses"
        }
        val saveErr = page.locator("#story-save-error")
        saveErr.waitFor()
        assertThat(saveErr).isVisible()
        // Chromium may omit the HTTP reason phrase. Consume at most the single
        // expected console event after the verified one-shot commit response.
        val expectedConsole = consoleErrors.indices.firstOrNull { index ->
            index >= beforeCommitConsole && consoleErrors[index] in setOf(
                "Failed to load resource: the server responded with a status of 503 (Service Unavailable)",
                "Failed to load resource: the server responded with a status of 503 ()",
            )
        }
        expectedConsole?.let { consoleErrors.removeAt(it) }
        saveErr.scrollComposeIntoView(bottomInset = reviewBottomInset())
        assertClearAboveBottomEdge(saveErr, "Save error banner")
        check(requireNotNull(saveErr.boundingBox()).let { it.y + it.height } <=
            requireNotNull(page.locator("#story-review-footer").boundingBox()).y - 4.0) {
            "Save error banner must be fully above the sticky review footer"
        }
        assertClearAboveBottomEdge(save, "Save retry button")
        captureEvidence("travel-story-save-retry-phone")

        // 7. Retry save -> REAL atomic PostGIS commit + REAL World Reveal diff!
        assertThat(save).isEnabled()
        val committed = page.waitForResponse({ response ->
            response.request().method() == "POST" && response.url().endsWith("/api/v1/stories/commit")
        }) { save.clickFocusedStoryControl() }
        check(committed.status() in 200..299) { "Retry must persist the actual commit" }
        val reveal = page.locator("#world-reveal-modal")
        reveal.waitFor()
        assertThat(page.locator("#world-reveal-repeat-note")).isVisible()
        // The entire unlocked trophy (title, progress and bonus) must be above the sticky primary action.
        // Other legitimate newly unlocked achievements can precede UNESCO.
        // Select the actual earned UNESCO card, not the current sort order.
        val trophy = page.locator("#world-reveal-trophy-card")
            .filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("UNESCO"))
        assertThat(trophy).hasCount(1)
        frameRevealTarget(trophy)
        assertThat(trophy).containsText("UNESCO")
        assertThat(trophy).containsText("Collected 3 · Goal 1")
        captureEvidence("travel-story-reveal-phone")
        frameRevealTarget(page.locator("#world-reveal-explore-map"))
        frameRevealTarget(page.locator("#world-reveal-tell-another"))
        // Scroll back proves the highlights remain reachable after the secondary actions.
        frameRevealTarget(trophy)
        page.locator("#world-reveal-close").clickFocusedStoryControl()

        // 8. Lands on saved unordered Journey Detail ("Italy 1994") — verify real reload persistence!
        val detail = page.locator("#journey-detail-screen")
        detail.waitFor()
        assertThat(page.locator("#journey-uncertainty-banner")).isVisible()
        assertThat(page.locator("#story-journey-map-unordered")).isVisible()
        page.reload()
        detail.waitFor()
        assertThat(page.locator("#story-journey-map-unordered")).isVisible()
        captureEvidence("travel-story-journey-unordered-phone")

        // 8b. Post-save edit persisted to PostGIS and survives reload!
        val editBtn = page.locator("#journey-edit-btn")
        editBtn.waitFor()
        editBtn.clickFocusedStoryControl()
        val titleField = page.locator("#story-editor-title")
        titleField.waitFor()
        page.fillCompose("Title", "Tuscany 1994 Edited", testTagOverride = "story-editor-title")
        val updatedResp = page.waitForResponse({ response ->
            response.request().method() == "PUT" && response.url().contains("/api/v1/journeys/")
        }) { page.locator("#story-editor-apply").clickFocusedStoryControl() }
        check(updatedResp.status() in 200..299) { "Journey edit PUT failed: HTTP ${updatedResp.status()}" }
        assertThat(page.locator("#story-inline-journey-editor")).isHidden()
        assertThat(detail).containsText("Tuscany 1994 Edited")
        page.reload()
        detail.waitFor()
        assertThat(detail).containsText("Tuscany 1994 Edited")

        // 9. Navigate to Road Trips / Journeys list and open the second saved journey (multimodal PARTIAL order).
        page.navigate("$webBaseUrl/#/trips")
        val cyclingTile = page.locator("text=Cycling to Italy").first()
        cyclingTile.waitFor()
        cyclingTile.clickComposeInMainList()
        detail.waitFor()
        assertThat(page.locator("#story-partial-order-diagram")).isVisible()
        assertThat(page.locator("#story-journey-map-partial")).isVisible()
        assertThat(detail.locator("#story-hero-flags #trip-flag-ITA").first()).isVisible()
        assertThat(detail.locator("#story-hero-flags #trip-flag-AUT").first()).isVisible()
        captureEvidence("travel-story-journey-multimodal-phone")
    }

    @Test
    @Tag("smoke")
    fun `captures wide desktop two-pane story review`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/story")
        val input = page.locator("#story-transcript-input")
        input.waitFor()
        page.fillCompose(
            "Your travel story",
            "In 1994 I travelled to Italy from Poland (July to September): Siena, Assisi, Florence, Pisa. " +
                "When I was 18 I cycled via Mariacel, Venice, Assisi again and Rome, returning by coach to Poland.",
            testTagOverride = "story-transcript-input"
        )
        page.locator("#story-reconstruct-btn").clickCompose()

        val review = page.locator("#story-review-screen")
        review.waitFor()
        assertThat(page.locator("#story-review-summary")).containsText("2")
        assertThat(page.locator("#story-journey-map-unordered")).isVisible()
        val journeyTiles = review.locator("[id^=story-journey-tile-]")
        assertThat(journeyTiles).hasCount(2)
        // The clickable tile merges descendants into its accessibility node, so
        // nested flag selectors do not exist on Web even when the canvas paints them.
        // Count actual colored stripe components within each tile instead. A duplicate
        // Italy flag adds another green/red stripe; an Austria flag has two red stripes.
        val firstTile = javax.imageio.ImageIO.read(journeyTiles.nth(0).screenshot().inputStream())
        val secondTile = javax.imageio.ImageIO.read(journeyTiles.nth(1).screenshot().inputStream())
        for (tile in listOf(firstTile, secondTile)) {
            assertEquals(1, countFlagStripeComponents(tile, 0x009246), "Exactly one Italian green stripe per tile")
            assertEquals(1, countFlagStripeComponents(tile, 0xCE2B37), "Exactly one Italian red stripe per tile")
        }
        assertEquals(0, countFlagStripeComponents(firstTile, 0xED2939), "No Austrian flag on the Italy-only journey")
        assertEquals(2, countFlagStripeComponents(secondTile, 0xED2939), "Exactly one Austrian red-white-red flag")
        captureEvidence("travel-story-review-wide")
    }

    private fun countFlagStripeComponents(image: java.awt.image.BufferedImage, rgb: Int): Int {
        val width = image.width
        val height = image.height
        val visited = BooleanArray(width * height)
        fun matching(index: Int) = (image.getRGB(index % width, index / width) and 0xFFFFFF) == rgb
        var components = 0
        for (start in visited.indices) {
            if (visited[start] || !matching(start)) continue
            val pending = ArrayDeque<Int>()
            pending.add(start)
            visited[start] = true
            var size = 0
            while (pending.isNotEmpty()) {
                val index = pending.removeFirst()
                size++
                fun add(neighbor: Int) {
                    if (!visited[neighbor] && matching(neighbor)) {
                        visited[neighbor] = true
                        pending.add(neighbor)
                    }
                }
                if (index % width > 0) add(index - 1)
                if (index % width < width - 1) add(index + 1)
                if (index >= width) add(index - width)
                if (index < width * (height - 1)) add(index + width)
            }
            if (size >= 4) components++
        }
        return components
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `real MediaRecorder records synthetic audio pauses resumes and uploads a finalized draft`() = withFailureArtifact {
        // A test-only source; no microphone, credentials or provider quota. The app still uses
        // actual MediaRecorder, AudioContext, dataavailable, upload, local STT and PostGIS.
        check(URI(webBaseUrl).host in setOf("127.0.0.1", "localhost"))
        configureStoryStub(aiAvailable = true)
        page.addInitScript(
            """(() => {
                if (!navigator.mediaDevices) throw new Error('MediaDevices unavailable');
                // Observe the real MediaRecorder started on the synthetic test stream.
                // Keep native start/pause/resume and container encoding unchanged.
                const nativeStart = MediaRecorder.prototype.start;
                MediaRecorder.prototype.start = function(...args) {
                    const result = nativeStart.apply(this, args);
                    if (this.stream === window.__tvSyntheticAudio?.stream) window.__tvSyntheticRecorder = this;
                    return result;
                };
                Object.defineProperty(navigator.mediaDevices, 'getUserMedia', {
                    configurable: true,
                    value: async (constraints) => {
                        if (!constraints.audio) throw new Error('Test permits synthetic audio only');
                        const audio = new AudioContext();
                        const source = audio.createOscillator();
                        const gain = audio.createGain();
                        gain.gain.value = 0.12;
                        source.frequency.value = 440;
                        const destination = audio.createMediaStreamDestination();
                        source.connect(gain); gain.connect(destination);
                        source.start(); await audio.resume();
                        window.__tvSyntheticAudio = {audio, source, stream: destination.stream};
                        return destination.stream;
                    }
                });
            })()"""
        )
        try {
            page.navigate("$webBaseUrl/#/story")
            page.locator("#story-start-voice-btn").clickFocusedStoryControl()
            val pause = page.locator("#story-record-pause")
            assertThat(pause).isVisible()
            assertThat(page.locator("#story-record-error")).hasCount(0)
            val clock = page.locator("#story-record-clock")
            page.waitForCondition {
                val elapsed = clock.textContent()?.trim().orEmpty()
                elapsed.matches(Regex("[0-9]{2,}:[0-5][0-9]")) && elapsed != "00:00"
            }
            page.waitForCondition { page.evaluate("() => window.__tvSyntheticRecorder?.state") == "recording" }
            assertThat(page.locator("#story-record-waveform")).isVisible()
            assertClearAboveBottomEdge(pause, "Recording Pause button")
            assertClearAboveBottomEdge(page.locator("#story-record-finish"), "Recording Finish button")
            assertClearAboveBottomEdge(page.locator("#story-record-discard"), "Recording Discard button")
            val stop = page.locator("#story-record-stop")
            assertClearAboveBottomEdge(stop, "Recording Stop button")
            assertThat(page.locator("#story-record-sync-status, #story-record-transcript")).hasCount(0)
            captureEvidence("travel-story-recording-phone")
            pause.clickFocusedStoryControl()
            assertThat(page.locator("#story-record-resume")).isVisible()
            page.waitForCondition { page.evaluate("() => window.__tvSyntheticRecorder?.state") == "paused" }
            page.locator("#story-record-resume").clickFocusedStoryControl()
            page.waitForCondition { page.evaluate("() => window.__tvSyntheticRecorder?.state") == "recording" }
            val upload = page.waitForResponse(
                { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/chunks") },
                { stop.clickFocusedStoryControl() },
            )
            assertThat(page.locator("#story-record-transcript")).containsText("Siena")
            assertThat(page.locator("#story-record-status-pill")).containsText("Recording stopped")
            assertThat(page.locator("#story-record-pause, #story-record-resume, #story-record-stop")).hasCount(0)
            val finalized = page.waitForResponse(
                { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/finalize") },
                { page.locator("#story-record-finish").clickFocusedStoryControl() },
            )
            check(upload.ok()) { "Synthetic audio upload HTTP ${upload.status()}" }
            val request = com.google.gson.JsonParser.parseString(upload.request().postData()).asJsonObject
            check(java.util.Base64.getDecoder().decode(request.get("audioBase64").asString).isNotEmpty())
            check(request.get("durationSeconds").asInt > 0)
            val receipt = com.google.gson.JsonParser.parseString(upload.text()).asJsonObject
            // UploadStoryAudioChunkResponseDto omits default-valued fields on the wire.
            // Retain explicit negative/failed values; only absence carries the declared default.
            check((receipt.get("status")?.asString ?: "COMPLETED") == "COMPLETED")
            check(receipt.get("audioDeleted")?.asBoolean ?: true)
            check(receipt.get("fullTranscript").asString.contains("Siena"))
            check(finalized.ok()) { "Synthetic audio finalization HTTP ${finalized.status()}" }
            val finalDraft = com.google.gson.JsonParser.parseString(finalized.text()).asJsonObject
            check(finalDraft.get("id").asString == receipt.get("draftId").asString)
            check(finalDraft.get("status").asString == "EDITING")
            check(finalDraft.get("transcript").asString.contains("Siena"))
            check(finalDraft.get("completedChunksCount").asInt > 0)
            check((finalDraft.get("pendingChunksCount")?.asInt ?: 0) == 0)
            check((finalDraft.get("failedChunksCount")?.asInt ?: 0) == 0)
            val editor = page.locator("#story-transcript-input")
            assertThat(editor).isVisible()
            assertThat(editor).containsText("Siena")
            assertThat(page.locator("#story-recording-screen")).isHidden()
        } finally {
            page.evaluate("""() => {
                const f = window.__tvSyntheticAudio;
                if (f) { try { f.source.stop(); } catch (_) {} f.stream.getTracks().forEach(t => t.stop()); f.audio.close(); }
            }""")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `captures empty entry, recording fallback, travel context, and real AI unavailable state on phone`() = withFailureArtifact {
        // 1. Empty account first-atlas Entry screen.
        page.navigate("$webBaseUrl/#/overview")
        waitForFirstAtlasControls()
        assertThat(page.locator("#first-atlas-skip")).isVisible()
        assertThat(page.locator("#global-quick-capture")).hasCount(0)
        assertThat(page.locator("#first-atlas-story-voice")).isVisible()
        assertThat(page.locator("#first-atlas-story-text")).isVisible()
        assertThat(page.locator("#first-atlas-import")).isVisible()
        assertClearAboveBottomEdge(page.locator("#first-atlas-skip"), "Explore the app first action")
        captureEvidence("travel-story-entry-phone")

        // Dismissing first run restores the standard Overview shell and Quick Capture FAB.
        page.locator("#first-atlas-skip").clickFocusedStoryControl()
        val capture = page.locator("#global-header #global-quick-capture")
        capture.waitFor()
        assertThat(capture).isVisible()
        assertThat(page.locator("#overview-stats")).isVisible()
        assertThat(page.locator("#global-quick-capture")).hasCount(1)
        val captureSheet = page.locator("#quick-capture-sheet")
        // The semantic header can settle before its real painted hit area after onboarding.
        capture.openPaintedStoryCapture()
        assertThat(captureSheet).isVisible()
        captureSheet.locator("#quick-capture-travel-story").clickFocusedStoryControl()
        assertThat(page.locator("#travel-story-screen")).isVisible()
        assertThat(captureSheet).hasCount(0)
        page.locator("#story-back-button").clickFocusedStoryControl()
        page.waitForCondition { page.url().endsWith("#/overview") }
        capture.openPaintedStoryCapture()
        assertThat(captureSheet.locator("#quick-capture-travel-story")).isVisible()
        captureSheet.locator("#quick-capture-close").clickFocusedStoryControl()
        assertThat(captureSheet).hasCount(0)

        // 2. Settings -> Travel Context card (real GET /api/v1/account/travel-context).
        page.locator("#navigation-options").clickComposeInMainList(minimumStableMillis = 250L)
        page.waitForCondition { page.url().endsWith("#/settings") }
        page.locator("#settings-group-privacy").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/settings/privacy") }
        val ctxCard = page.locator("#travel-context-card")
        ctxCard.waitFor()
        ctxCard.scrollComposeIntoView(bottomInset = 220.0)
        assertThat(ctxCard).isVisible()
        captureEvidence("travel-story-context-phone")
        page.locator("#settings-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/settings") }
        page.locator("#settings-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/overview") }
        assertThat(ctxCard).isHidden()

        // 3. Real voice recording screen state (headless Chromium has no mic -> shows honest fallback).
        page.navigate("$webBaseUrl/#/story?mode=voice")
        val recScreen = page.locator("#story-recording-screen")
        recScreen.waitFor()
        assertThat(recScreen).isVisible()
        page.locator("#story-record-error").waitFor()
        assertThat(recScreen).containsText("Couldn’t start recording")
        val pasteInstead = page.locator("#story-record-paste-instead")
        assertThat(pasteInstead).isVisible()
        assertThat(page.locator("#story-record-clock, #story-record-resume, #story-record-finish")).hasCount(0)
        val discard = page.locator("#story-record-discard")
        discard.waitFor()
        assertThat(discard).isVisible()
        assertClearAboveBottomEdge(pasteInstead, "Paste text instead button")
        assertClearAboveBottomEdge(discard, "Recording Discard button")
        captureEvidence("travel-story-recording-unavailable-phone")

        // 4. Real server AI-unavailable status (GET /api/v1/stories/status -> available: false).
        configureStoryStub(aiAvailable = false)
        page.navigate("$webBaseUrl/#/story")
        val banner = page.locator("#story-ai-unavailable")
        banner.waitFor()
        assertThat(banner).isVisible()
        assertThat(page.locator("#story-transcript-input")).isVisible()
        assertClearAboveBottomEdge(banner, "AI unavailable banner")
        captureEvidence("travel-story-ai-unavailable-phone")
    }
}

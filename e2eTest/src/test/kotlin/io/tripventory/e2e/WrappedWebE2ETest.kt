package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.regex.Pattern

class WrappedWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `flight recap uses only the requested flight and returns to detail`() = withFailureArtifact {
        flightRecap(phone = false) { captureEvidence("wrapped-flight-recap-wide", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone flight recap keeps playback above navigation`() = withFailureArtifact {
        flightRecap(phone = true) { captureEvidence("wrapped-flight-recap-phone", stable = true) }
    }

    private fun flightRecap(phone: Boolean, capture: () -> Unit) {
        val flight = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        seedManualFlight("LH1034", "FRA", "CDG", "2020-05-02T10:00", "2020-05-02T11:15")
        page.navigate("$webBaseUrl/#/flights/$id")
        val writes = mutableListOf<String>()
        page.onRequest { if (it.method() == "POST" && "/api/v1/motion/" in it.url()) writes += it.url() }
        val response = page.waitForResponse(
            { "/api/v1/motion/export-facts?" in it.url() && "ref=$id" in it.url() },
            { page.locator("#flight-share-video").clickComposeInMainList() },
        )
        assertTrue(response.ok())
        val facts = JsonParser.parseString(response.text()).asJsonObject.getAsJsonObject("snapshot").getAsJsonArray("facts")
        assertEquals(1, facts.size())
        assertEquals("motion.fact.selectedFlights", facts[0].asJsonObject.get("labelKey").asString)
        assertEquals(1, facts[0].asJsonObject.getAsJsonObject("value").get("n").asInt)
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        page.locator("#motion-play").waitFor()
        assertThat(page.locator("#flight-film")).hasCount(0)
        assertThat(page.locator("#travel-film-preview")).hasCount(0)
        val inset = bottomNavigationInset()
        page.locator("#motion-scrub").clickComposeInMainList(horizontalFraction = 0.5, browserBottomInset = inset)
        page.locator("#motion-player").scrollComposeIntoView(bottomInset = inset)
        if (phone) {
            val preview = requireNotNull(page.locator("#motion-preview").boundingBox())
            val scrub = requireNotNull(page.locator("#motion-scrub").boundingBox())
            assertTrue(preview.y >= -1.0 && scrub.y + scrub.height <= requireNotNull(page.viewportSize()).height - inset)
        }
        capture()
        assertTrue(writes.isEmpty(), "Preview must not start a render or create a project")
        page.locator("#wrapped-back").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/flights/$id") }
        page.locator("#flight-detail-number").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `desktop Achievements has one page heading`() = withFailureArtifact {
        verifySingleAchievementsHeading()
        captureEvidence("awards-heading-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Achievements has one page heading`() = withFailureArtifact {
        verifySingleAchievementsHeading()
        captureEvidence("awards-heading-phone")
    }

    private fun verifySingleAchievementsHeading() {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/achievements") },
            { page.navigate("$webBaseUrl/#/achievements") },
        )
        check(response.ok()) { "Achievements API returned HTTP ${response.status()}" }
        page.locator("#achievements-page #achievements-tp").waitFor()
        val main = page.locator("#main-scroll-list")
        assertThat(main.locator("#achievements-page")).isVisible()
        assertThat(main.getByText("Achievements", Locator.GetByTextOptions().setExact(true))).hasCount(1)
    }

    @Test
    @Tag("smoke")
    fun `Cards shows a private catalogue score for the selected year only`() = withFailureArtifact {
        exerciseEditorialScore { captureEvidence("wrapped-studio-editorial-score-wide") }
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone Cards shows the private selected year score above navigation`() = withFailureArtifact {
        exerciseEditorialScore { captureEvidence("wrapped-studio-editorial-score-phone") }
    }

    @Test
    @Tag("smoke")
    fun `closest collections render real mixed heritage titles on wide cards`() = withFailureArtifact {
        exerciseClosestCollections(phone = false) { captureEvidence("wrapped-studio-closest-wide", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `closest collections render real mixed heritage titles on phone cards`() = withFailureArtifact {
        exerciseClosestCollections(phone = true) { captureEvidence("wrapped-studio-closest-phone", stable = true) }
    }

    private fun exerciseClosestCollections(phone: Boolean, capture: () -> Unit) {
        val snapshot = httpClient.send(
            backendRequest("/api/v1/places/snapshot").timeout(Duration.ofSeconds(15)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, snapshot.statusCode())
        // Stable official UNESCO IDs: Ibiza, Mount Athos and Rio Abiseo.
        val expectedRefs = setOf("417", "454", "548")
        val mixed = JsonParser.parseString(snapshot.body()).asJsonObject.getAsJsonArray("places")
            .map { it.asJsonObject }.filter { entry ->
                val explore = entry.get("explore")?.takeIf { it.isJsonObject }?.asJsonObject
                entry.get("entityType")?.asString == "ATTRACTION" &&
                    entry.get("lifecycleStatus")?.asString == "ACTIVE" &&
                    explore?.get("unescoKind")?.takeUnless { it.isJsonNull }?.asString == "MIXED" &&
                    explore?.get("unescoRef")?.takeUnless { it.isJsonNull }?.asString in expectedRefs
            }.sortedBy { it.getAsJsonObject("explore").get("unescoRef").asString }
        assertEquals(expectedRefs, mixed.map { it.getAsJsonObject("explore").get("unescoRef").asString }.toSet())
        assertEquals(3, mixed.size, "Three distinct actual UNESCO mixed properties are required")
        for (place in mixed) {
            val id = place.get("geoEntityId").asString
            val visit = backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    """{"geoEntityId":"$id","precision":"EXACT_DAY","startsOn":"2025-06-15","endsOn":"2025-06-15"}"""
                )).build()
            val saved = httpClient.send(visit, HttpResponse.BodyHandlers.ofString())
            assertTrue(saved.statusCode() in 200..299, "Could not record genuine mixed heritage visit")
        }
        val achievementResponse = httpClient.send(
            backendRequest("/api/v1/achievements").timeout(Duration.ofSeconds(15)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, achievementResponse.statusCode())
        val families = JsonParser.parseString(achievementResponse.body()).asJsonObject.getAsJsonArray("families")
            .map { it.asJsonObject }.associateBy { it.get("familyId").asString }
        for (familyId in listOf("best_of_both_worlds", "where_worlds_meet")) {
            val family = requireNotNull(families[familyId])
            assertEquals("UNESCO_MIXED", family.get("setId").asString)
            assertEquals("achievement.family.$familyId.title", family.get("titleKey").asString)
            assertTrue(family.get("resolved").asBoolean)
            assertEquals(3, family.get("collected").asInt)
            assertEquals(42, family.get("total").asInt)
        }
        page.navigate("$webBaseUrl/#/achievements")
        openLoadedWrappedCards()
        val preview = page.locator("#wrapped-preview")
        val counter = page.locator("#wrapped-counter")
        val next = page.locator("#wrapped-next")
        val closest = preview.getByText("ALMOST THERE", Locator.GetByTextOptions().setExact(true))
        val deckSize = requireNotNull(Regex("""\d+ of (\d+)""").find(counter.textContent().orEmpty())).groupValues[1].toInt()
        for (index in 1 until deckSize) {
            if (closest.isVisible()) break
            next.clickComposeInMainList()
            counter.filter(Locator.FilterOptions().setHasText("${index + 1} of ")).waitFor()
        }
        assertThat(closest).isVisible()
        assertThat(preview).containsText("Best of Both Worlds")
        assertThat(preview).containsText("Where Worlds Meet")
        assertThat(preview).not().containsText("wrapped.set.")
        assertThat(preview).not().containsText("achievement.family.")
        preview.scrollComposeInMainList(browserBottomInset = if (phone) 112.0 else 0.0)
        capture()
    }

    private fun exerciseEditorialScore(capture: () -> Unit) {
        // Seed the two persisted visits via the authoritative catalogue snapshot.
        // Search ranking, localized labels and lazy rows are unrelated to this Wrapped contract.
        val catalogueRequest = backendRequest("/api/v1/places/snapshot").timeout(Duration.ofSeconds(15)).GET().build()
        val catalogue = httpClient.send(catalogueRequest, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, catalogue.statusCode())
        val places = JsonParser.parseString(catalogue.body()).asJsonObject.getAsJsonArray("places")

        fun recordVisit(id: String, expectedTotal: Int, date: String): String {
            val matches = places.map { it.asJsonObject }.filter { it.get("geoEntityId").asString == id }
            assertEquals(1, matches.size, "Expected one canonical catalogue place for $id")
            val place = matches.single()
            val score = place.getAsJsonObject("explore").getAsJsonObject("publishedScore").getAsJsonObject("score")
            assertEquals("REVIEWED", score.get("status").asString)
            assertEquals("0.4", score.get("methodology").asString)
            val actualTotal = listOf("wow" to 30, "uniqueness" to 25, "significance" to 20, "atmosphere" to 15, "experience" to 10)
                .sumOf { (criterion, weight) -> score.get(criterion).asInt * weight }
            assertEquals(expectedTotal, actualTotal, "Exact v0.4 catalogue score for $id")
            val visit = backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    """{"geoEntityId":"$id","precision":"EXACT_DAY","startsOn":"$date","endsOn":"$date"}""",
                )).build()
            val saved = httpClient.send(visit, HttpResponse.BodyHandlers.ofString())
            assertTrue(saved.statusCode() in 200..299, saved.body())
            return place.get("name").asString
        }

        val matterhorn = recordVisit("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e", 91200, "2025-06-15")
        val acropolis = recordVisit("405c2e5e-5f5b-6fda-8945-b7ce9916b96f", 92150, "2020-05-01")
        page.navigate("$webBaseUrl/#/explore/visits")
        val visitRows = page.locator("[id^='visit-timeline-entry-']")
        assertThat(visitRows.filter(Locator.FilterOptions().setHasText(matterhorn))).hasCount(1)
        assertThat(visitRows.filter(Locator.FilterOptions().setHasText(acropolis))).hasCount(1)
        page.navigate("$webBaseUrl/#/achievements")
        openLoadedWrappedCards()
        val summary = page.locator("#wrapped-private-editorial-score")
        assertThat(summary).hasCount(0)

        fun selectYear(year: Int) {
            val yearChip = page.locator("#wrapped-period-$year")
            assertThat(yearChip).isVisible()
            yearChip.clickComposeInMainList()
            assertThat(page.locator("#wrapped-period-$year[aria-selected=true]")).isVisible()
        }

        selectYear(2025)
        assertThat(summary).containsText("Average catalogue Tripventory Score: 9.1/10")
        assertThat(summary).containsText("Rated: 1 of 1 visited")
        summary.scrollComposeIntoView(bottomInset = bottomNavigationInset())
        capture()
        selectYear(2020)
        assertThat(summary).containsText("Average catalogue Tripventory Score: 9.2/10")
        assertThat(summary).containsText("Rated: 1 of 1 visited")
        selectYear(2025)
        assertThat(summary).containsText("Average catalogue Tripventory Score: 9.1/10")
        assertThat(summary).containsText("Rated: 1 of 1 visited")
        page.locator("#wrapped-tab-video").clickComposeInMainList()
        assertThat(page.locator("#wrapped-tab-video[aria-selected=true]")).isVisible()
        assertThat(summary).hasCount(0)
    }
    @Test
    @Tag("smoke")
    fun `wrapped studio copies a share link only after explicit privacy opt in`() {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        setWrappedPrivacy("ONLY_ME")
        page.navigate("$webBaseUrl/#/achievements")
        openLoadedWrappedCards()

        var snapshotRequests = 0
        page.onRequest { request ->
            if (request.url().endsWith("/api/v1/privacy/snapshots/wrapped-studio") && request.method() == "POST") snapshotRequests++
        }
        openWrappedShareLinkPanel()
        assertEquals(0, snapshotRequests, "Opening the consent panel must not create a link")
        val close = page.locator("#wrapped-share-close")
        close.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#wrapped-share-group").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(0, snapshotRequests, "Dismissing the consent panel must not create a link")
        openWrappedShareLinkPanel()
        page.keyboard().press("Escape")
        page.locator("#wrapped-share-group").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(0, snapshotRequests, "Escape must dismiss without creating a link")
        openWrappedShareLinkPanel()
        page.locator("#wrapped-prepare-link").clickComposeInMainList(minimumStableMillis = 350L)
        page.getByText("Wrapped is Only me.", Page.GetByTextOptions().setExact(false)).waitFor()
        assertEquals(0, snapshotRequests, "ONLY_ME must never create a snapshot link")
        page.waitForCondition {
            val card = page.locator("#wrapped-preview").boundingBox()
            val panel = page.locator("#wrapped-share-group").boundingBox()
            card != null && panel != null && panel.x >= card.x + card.width + 12.0
        }
        page.locator("#wrapped-share-message").scrollComposeIntoView()
        captureEvidence("wrapped-studio-share-only-me-wide")

        setWrappedPrivacy("SHARE_LINK_SNAPSHOT")

        try {
            page.evaluate(
                """() => {
                    window.__wrappedCopiedLink = '';
                    window.__wrappedClipboardAllowed = false;
                    Object.defineProperty(navigator, 'clipboard', {
                        configurable: true,
                        value: {
                            writeText: text => {
                                if (!window.__wrappedClipboardAllowed) return Promise.reject(new Error('test denied'));
                                window.__wrappedCopiedLink = text;
                                return Promise.resolve();
                            }
                        }
                    });
                }"""
            )
            val created = page.waitForResponse(
                { response -> response.url().endsWith("/api/v1/privacy/snapshots/wrapped-studio") && response.request().method() == "POST" },
                { page.locator("#wrapped-prepare-link").clickCompose() }
            )
            assertTrue(created.ok(), "Creating a consented Wrapped snapshot must succeed")
            val tokenMatch = Pattern.compile("\"shareToken\"\\s*:\\s*\"([^\"]+)\"").matcher(created.text())
            assertTrue(tokenMatch.find(), "Snapshot response must contain a share token")
            val token = tokenMatch.group(1)
            val snapshotMatch = Pattern.compile(""""id"\s*:\s*"([0-9a-fA-F-]{36})"""").matcher(created.text())
            assertTrue(snapshotMatch.find(), "Snapshot response must contain the snapshot ID")
            val snapshotId = snapshotMatch.group(1)

            page.locator("#wrapped-copy-link").clickCompose()
            page.locator("#wrapped-share-link-fallback").waitFor()
            page.getByText("Could not copy the link.", Page.GetByTextOptions().setExact(true)).waitFor()
            assertEquals("", page.evaluate("() => window.__wrappedCopiedLink"))
            page.evaluate("() => { window.__wrappedClipboardAllowed = true; }")
            page.locator("#wrapped-copy-link").clickCompose()
            page.getByText("Link copied", Page.GetByTextOptions().setExact(true)).waitFor()
            assertEquals(1, snapshotRequests, "Retry after clipboard denial must reuse the active snapshot")
            val copiedLink = page.evaluate("() => window.__wrappedCopiedLink") as? String
            assertTrue(copiedLink == "$webBaseUrl/#/s/$token", "The studio must copy the public TV-376 page link")

            val sharedPage = page.context().newPage()
            try {
                sharedPage.navigate(requireNotNull(copiedLink))
                sharedPage.locator("#shared-snapshot-card").waitFor()
            } finally {
                sharedPage.close()
            }

            val checkLink = page.locator("#wrapped-check-link")
            // The old Copy button can still be visible before Compose handles Check.
            val active = page.waitForResponse({ response ->
                response.request().method() == "GET" && response.url().endsWith("/api/v1/privacy")
            }) { checkLink.clickCompose() }
            assertTrue(active.ok(), "Checking the current snapshot must read privacy settings")
            page.locator("#wrapped-share-message").filter(
                com.microsoft.playwright.Locator.FilterOptions().setHasText("Share link ready, with private details hidden")
            ).waitFor()
            page.locator("#wrapped-copy-link").waitFor()
            assertEquals(1, snapshotRequests, "Checking an active link must reuse it")

            val revoke = backendRequest("/api/v1/privacy/snapshots/$snapshotId")
                .timeout(java.time.Duration.ofSeconds(10))
                .DELETE()
                .build()
            assertEquals(204, httpClient.send(revoke, HttpResponse.BodyHandlers.discarding()).statusCode())
            checkLink.clickCompose()
            page.getByText("This link is no longer active.", Page.GetByTextOptions().setExact(true)).waitFor()
            assertEquals(1, snapshotRequests, "Checking a revoked link must not create another snapshot")
            assertEquals(0, page.locator("#wrapped-copy-link").count(), "Revoked link must not remain copyable")
            assertEquals(0, page.locator("#wrapped-share-link-fallback").count(), "Revoked link must not remain visible")
            page.locator("#wrapped-prepare-link").clickCompose()
            page.locator("#wrapped-copy-link").waitFor()
            assertEquals(2, snapshotRequests, "A new link requires a separate explicit creation action")

            setWrappedPrivacy("ONLY_ME")
            checkLink.clickCompose()
            page.getByText("Wrapped is Only me.", Page.GetByTextOptions().setExact(false)).waitFor()
            assertEquals(0, page.locator("#wrapped-copy-link").count(), "Revoked link must no longer be copyable")
            assertEquals(0, page.locator("#wrapped-share-link-fallback").count(), "Revoked link must not remain visible")
        } finally {
            setWrappedPrivacy("ONLY_ME")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `mobile wrapped uses a fresh clipboard gesture and recovers when the browser denies it`() {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "Use the Chromium screenshot environment")
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        setWrappedPrivacy("SHARE_LINK_SNAPSHOT")
        try {
            page.navigate("$webBaseUrl/#/achievements")
            page.locator("#wrapped-open").clickCompose()
            openWrappedShareLinkPanel()
            page.locator("#wrapped-share-disclosure").waitFor()
            page.getByText("Anyone with the link can view it.", Page.GetByTextOptions().setExact(false)).waitFor()
            // Observe the actual native write without either granting permission or reading back the bearer token.
            page.evaluate(
                """() => {
                    const clipboard = navigator.clipboard;
                    const write = clipboard.writeText.bind(clipboard);
                    window.__wrappedClipboardAttempted = false;
                    window.__wrappedClipboardVerified = false;
                    window.__wrappedClipboardSettled = false;
                    window.__wrappedClipboardGestureValid = false;
                    window.__wrappedClipboardNativeError = '';
                    window.__wrappedClipboardDiagnostic = 'clipboard write was not invoked';
                    clipboard.writeText = async text => {
                        window.__wrappedClipboardAttempted = true;
                        const activated = navigator.userActivation.isActive;
                        const focused = document.hasFocus();
                        const secure = window.isSecureContext;
                        window.__wrappedClipboardGestureValid =
                            activated && focused && secure && text.startsWith(location.origin + '/#/s/tvs_snap_');
                        window.__wrappedClipboardDiagnostic =
                            'gesture=' + activated + ', focus=' + focused + ', secure=' + secure;
                        try {
                            await write(text);
                            window.__wrappedClipboardVerified =
                                activated && text.startsWith(location.origin + '/#/s/tvs_snap_');
                        } catch (error) {
                            const name = ['NotAllowedError', 'SecurityError', 'AbortError'].includes(error?.name)
                                ? error.name : 'other';
                            window.__wrappedClipboardNativeError = name;
                            window.__wrappedClipboardDiagnostic += ', native error=' + name;
                            throw error;
                        } finally {
                            window.__wrappedClipboardSettled = true;
                        }
                    };
                }"""
            )
            page.locator("#wrapped-prepare-link").clickComposeInMainList()
            page.getByText("Share link ready, with private details hidden", Page.GetByTextOptions().setExact(true)).waitFor()
            assertEquals(false, page.evaluate("() => window.__wrappedClipboardAttempted"), "Preparing must not attempt a clipboard write")
            verifyMobileShareFeedback()
            captureEvidence("wrapped-studio-share-prepared-phone")

            // The browser may have switched focus while preparing the snapshot or capturing evidence.
            page.bringToFront()
            page.locator("#wrapped-copy-link").clickComposeInMainList()
            try {
                page.waitForCondition { page.evaluate("() => window.__wrappedClipboardSettled") == true }
            } catch (failure: com.microsoft.playwright.TimeoutError) {
                val diagnostic = page.evaluate("() => window.__wrappedClipboardDiagnostic")
                throw AssertionError("Native clipboard write did not settle: $diagnostic", failure)
            }
            val diagnostic = page.evaluate("() => window.__wrappedClipboardDiagnostic")
            assertEquals(true, page.evaluate("() => window.__wrappedClipboardGestureValid"), "The native attempt must receive the link in a fresh gesture: $diagnostic")
            val copied = page.getByText("Link copied", Page.GetByTextOptions().setExact(true))
            val fallback = page.locator("#wrapped-share-link-fallback")
            if (page.evaluate("() => window.__wrappedClipboardVerified") != true) {
                // A browser may reject a valid native gesture. Verify the true denial path,
                // then exercise the mobile confirmation with a controlled successful retry.
                // Never grant clipboard permissions or capture the bearer URI in a screenshot.
                assertEquals("NotAllowedError", page.evaluate("() => window.__wrappedClipboardNativeError"), "Unexpected native failure: $diagnostic")
                page.getByText("Could not copy the link.", Page.GetByTextOptions().setExact(true)).waitFor()
                fallback.waitFor()
                assertEquals(0, copied.count(), "Browser denial must not be reported as a successful copy")
                page.evaluate(
                    """() => {
                        window.__wrappedClipboardControlledRetry = false;
                        navigator.clipboard.writeText = async text => {
                            window.__wrappedClipboardControlledRetry = navigator.userActivation.isActive &&
                                text.startsWith(location.origin + '/#/s/tvs_snap_');
                        };
                    }"""
                )
                page.locator("#wrapped-copy-link").clickComposeInMainList()
                copied.waitFor()
                assertEquals(true, page.evaluate("() => window.__wrappedClipboardControlledRetry"),
                    "A fresh retry must send the prepared link; no stale request is accepted")
            } else {
                copied.waitFor()
            }
            fallback.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            verifyMobileShareFeedback()
            captureEvidence("wrapped-studio-share-copy-confirmation-phone")
        } finally {
            setWrappedPrivacy("ONLY_ME")
        }
    }

    @Test
    @Tag("smoke")
    fun `returning to a Wrapped period does not revive its stale prepare request`() {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        setWrappedPrivacy("SHARE_LINK_SNAPSHOT")
        val privacyPath = "**/api/v1/privacy"
        try {
            page.navigate("$webBaseUrl/#/achievements")
            openLoadedWrappedCards()
            val year = page.locator("#wrapped-period-2020")
            val lifetime = page.locator("#wrapped-period-lifetime")
            year.clickComposeInMainList()
            page.locator("#wrapped-period-2020[aria-selected=true]").waitFor()

            var pendingPrivacy: Route? = null
            page.route(privacyPath) { pendingPrivacy = it }
            var snapshotRequests = 0
            page.onRequest { request ->
                if (request.method() == "POST" && request.url().endsWith("/api/v1/privacy/snapshots/wrapped-studio")) {
                    snapshotRequests++
                }
            }
            val prepare = page.locator("#wrapped-prepare-link")
            openWrappedShareLinkPanel()
            assertEquals(0, snapshotRequests, "Opening the consent panel is not authorization")
            assertEquals(null, pendingPrivacy, "Opening the panel must not start a privacy request")
            prepare.clickComposeInMainList(minimumStableMillis = 350L)
            page.waitForCondition { pendingPrivacy != null }

            lifetime.clickComposeInMainList()
            page.locator("#wrapped-period-lifetime[aria-selected=true]").waitFor()
            year.clickComposeInMainList()
            page.locator("#wrapped-period-2020[aria-selected=true]").waitFor()
            checkNotNull(pendingPrivacy).resume()
            page.unroute(privacyPath)

            // Switching periods closes the explicit disclosure, even when the
            // user returns to the same year. Reopen it without authorizing a request.
            page.locator("#wrapped-share-group").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            openWrappedShareLinkPanel()
            page.waitForCondition { prepare.count() == 1 && prepare.isEnabled }
            assertEquals(0, snapshotRequests, "An abandoned selection must not create a public link")
            prepare.clickComposeInMainList()
            page.locator("#wrapped-copy-link").waitFor()
            assertEquals(1, snapshotRequests, "A fresh explicit click must still prepare a link")
        } finally {
            page.unroute(privacyPath)
            setWrappedPrivacy("ONLY_ME")
        }
    }

    private fun verifyMobileShareFeedback() {
        // Check the production scroll behavior before capture; don't scroll with test helpers to mask a clipped state.
        page.waitForCondition {
            val list = page.locator("#main-scroll-list").boundingBox()
            val group = page.locator("#wrapped-share-group").boundingBox()
            val copy = page.locator("#wrapped-copy-link").boundingBox()
            val feedback = page.locator("#wrapped-share-message").boundingBox()
            val title = page.locator("#wrapped-share-title").boundingBox()
            val nav = page.locator("#navigation-achievements").boundingBox()
            list != null && group != null && copy != null && feedback != null && title != null && nav != null &&
                title.y >= group.y && title.y + title.height <= copy.y &&
                group.y >= list.y - 1.0 && group.y + group.height <= list.y + list.height + 1.0 &&
                copy.y >= group.y && feedback.y >= copy.y &&
                feedback.y + feedback.height <= minOf(list.y + list.height, nav.y) - 12.0
        }
        // A bearer link is shown only in the manual fallback, never in the published success checkpoints.
        assertEquals(0, page.locator("#wrapped-share-link-fallback").count())
    }

    private fun setWrappedPrivacy(visibility: String) {
        val request = backendRequest("/api/v1/privacy/scopes/WRAPPED_SUMMARY")
            .timeout(java.time.Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("""{"visibility":"$visibility"}"""))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(200, response.statusCode(), "Privacy fixture must change Wrapped visibility")
    }

    @Test
    @Tag("smoke")
    fun `visited country appears in real map and flag scenes only after consent`() = withFailureArtifact {
        enableManualCountryMarking()
        // Persist the same manual, year-precision visit without driving unrelated Explore controls.
        // The real catalogue ID flows into the real visit API, with no mock of Wrapped or its consent.
        val catalogueRequest = backendRequest("/api/v1/countries").timeout(Duration.ofSeconds(10)).GET().build()
        val catalogue = httpClient.send(catalogueRequest, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, catalogue.statusCode(), "Country fixture must resolve the real catalogue identity")
        val france = JsonParser.parseString(catalogue.body()).asJsonObject.getAsJsonArray("countries")
            .map { it.asJsonObject }.single { it.get("isoAlpha3")?.takeUnless { code -> code.isJsonNull }?.asString == "FRA" }
        val countryId = java.util.UUID.fromString(france.get("geoEntityId").asString)
        val visitRequest = backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                """{"geoEntityId":"$countryId","precision":"YEAR","startsOn":"2025-01-01","endsOn":"2025-12-31"}""",
            )).build()
        val visit = httpClient.send(visitRequest, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, visit.statusCode(), "Country visit must be stored: ${visit.body()}")
        // A stored visit does not prove that the browser's offline-first country projection
        // has hydrated. Open the real Overview Countries disclosure before opening the studio.
        page.navigate(webBaseUrl)
        page.openOverviewDetails(countries = true)
        page.fillCompose("Search country or territory", "France", inMainList = true)
        assertThat(page.getByLabel("France, France flag, Visited")).isVisible()
        page.locator("#navigation-achievements").clickCompose()
        page.waitForCondition { page.url().endsWith("#/achievements") }
        page.locator("#wrapped-open").clickComposeInMainList()
        enterVideoFromCards()
        page.locator("#motion-preview").waitFor()
        page.locator("#motion-geography").clickComposeInMainList()
        page.locator("#motion-geography[aria-selected=true]").waitFor()
        page.locator("#motion-preview").waitFor()
        assertEquals(0, page.locator("#motion-scene-details").count())
        page.locator("#motion-expand").clickComposeInMainList()
        page.locator("#motion-details-toggle").clickComposeInMainList()
        page.locator("#motion-scene-details").waitFor()
        fun advanceScene() {
            page.locator("#motion-keyboard").clickComposeInMainList()
            page.evaluate("() => document.querySelector('canvas')?.focus()")
            page.keyboard().press("PageDown")
        }
        // The only recorded travel fact in this fixture is a country; other catalogue progress may follow.
        advanceScene()
        page.locator("#motion-scene-details").filter(Locator.FilterOptions().setHasText("Countries shown on map")).waitFor()
        page.locator("#motion-scene-details").filter(Locator.FilterOptions().setHasText("France")).waitFor()
        // Frame only requested screenshots; the real pointer controls settle themselves.
        val frameMapEvidence = evidenceRequested("wrapped-studio-video-map-wide")
        if (frameMapEvidence) {
            page.locator("#motion-preview").scrollComposeIntoView()
            page.locator("#motion-details-toggle").clickComposeInMainList()
            page.locator("#motion-preview").scrollComposeIntoView()
            captureEvidence("wrapped-studio-video-map-wide")
        }
        // Details are scoped to one story, not one scene. Ordinary smoke runs can
        // read the next scene without closing and reopening the same panel.
        advanceScene()
        if (frameMapEvidence) page.locator("#motion-details-toggle").clickComposeInMainList()
        page.locator("#motion-scene-details").filter(Locator.FilterOptions().setHasText("Selected countries")).waitFor()
        page.locator("#motion-scene-details").filter(Locator.FilterOptions().setHasText("France")).waitFor()
        if (evidenceRequested("wrapped-studio-video-flags-wide")) {
            page.locator("#motion-preview").scrollComposeIntoView()
            page.locator("#motion-details-toggle").clickComposeInMainList()
            page.locator("#motion-preview").scrollComposeIntoView()
            captureEvidence("wrapped-studio-video-flags-wide")
        }
        page.locator("#motion-geography").clickComposeInMainList()
        page.locator("#motion-geography[aria-selected=true]").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#motion-preview").waitFor()
        advanceScene()
        page.locator("#motion-details-toggle").clickComposeInMainList()
        page.locator("#motion-scene-details").waitFor()
        page.locator("#motion-scene-details").filter(Locator.FilterOptions().setHasText("France")).waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `mobile wrapped has unobstructed player and returns to cards`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-preview").waitFor()
        assertThat(page.locator("#wrapped-share")).isVisible()
        assertEquals(0, page.locator("#wrapped-save, #wrapped-save-all, #wrapped-share-group, #wrapped-share-by-link").count())
        assertThat(page.locator("#wrapped-cards-keyboard-tip")).hasCount(0)
        if (evidenceRequested("wrapped-studio-cards-phone")) {
            // The desktop-only hint sits between the slide counter and the preview. Frame both,
            // rather than scrolling the counter and the hint's expected position out of the picture.
            val counter = page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first()
            counter.scrollComposeInMainList(verticalInset = 220.0)
            page.waitForCondition {
                val counterBounds = counter.boundingBox()
                val previewBounds = page.locator("#wrapped-preview").boundingBox()
                val navigationBounds = page.locator("#navigation-achievements").boundingBox()
                counterBounds != null && previewBounds != null && navigationBounds != null &&
                    counterBounds.y >= 4.0 && counterBounds.y + counterBounds.height <= previewBounds.y &&
                    previewBounds.y + 64.0 <= navigationBounds.y
            }
            captureEvidence("wrapped-studio-cards-phone", stable = true)
            // Framing has already brought Cards into view; don't require the header to be at the top again.
            page.locator("#wrapped-tab-video").clickComposeInMainList()
        } else {
            enterVideoFromCards()
        }
        page.locator("#motion-preview").scrollComposeIntoView(bottomInset = 112.0)
        page.locator("#motion-play").waitFor()
        assertEquals(0, page.locator("#motion-keyboard").count(), "desktop keyboard hint must not occupy the phone preview")
        page.locator("#motion-player").scrollComposeIntoView(bottomInset = 112.0)
        val phonePreview = requireNotNull(page.locator("#motion-preview").boundingBox())
        val phoneScrub = requireNotNull(page.locator("#motion-scrub").boundingBox())
        val player = requireNotNull(page.locator("#motion-player").boundingBox())
        assertTrue(phonePreview.width >= player.width * 0.75, "use the available phone width for the film")
        assertEquals(player.x + player.width / 2, phonePreview.x + phonePreview.width / 2, 1.0)
        assertEquals(0, page.locator("#motion-scene-previous, #motion-scene-next").count())
        val bottomNav = requireNotNull(page.locator("#navigation-achievements").boundingBox())
        assertTrue(phonePreview.y >= -1.0, "the whole film must be visible alongside transport")
        assertTrue(phoneScrub.y + phoneScrub.height <= bottomNav.y, "phone scrubber must be above the bottom navigation")
        captureEvidence("wrapped-studio-video-phone")
        page.locator("#motion-play").clickComposeInMainList()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[1-9] / 0:15"))).waitFor()
        // Stop frame updates before scrolling back from the scrubber to the mode selector.
        // Switching away during active playback is covered independently by the desktop keyboard scenario.
        page.locator("#motion-pause").clickComposeInMainList()
        page.locator("#motion-play").waitFor()
        verifyMiniatures(
            phone = true,
            onOpenButton = { captureEvidence("wrapped-studio-miniatures-phone", stable = true) },
            onInk = { captureEvidence("wrapped-studio-ink-phone", stable = true) },
            onAtlas = { captureEvidence("wrapped-studio-timelapse-phone", stable = true) },
        )
        page.locator("#wrapped-tab-cards").clickComposeInMainList(browserBottomInset = 112.0)
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        page.locator("#motion-studio").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        // Use the actual navigation boundary, not a stale 112 dp estimate. The
        // new compact action row is fully visible at the end of the Compose list.
        val options = page.locator("#wrapped-share-options")
        val navTop = requireNotNull(page.locator("#navigation-achievements").boundingBox()).y
        val bottomInset = requireNotNull(page.viewportSize()).height - navTop
        options.scrollComposeIntoView(bottomInset = bottomInset)
        val optionsBounds = requireNotNull(options.boundingBox())
        assertTrue(optionsBounds.width >= 47.0 && optionsBounds.height >= 47.0, "More options needs a 48 dp target")
        assertTrue(optionsBounds.y + optionsBounds.height <= navTop + 1.0, "More options must fit above navigation")
        options.clickComposeInMainList(browserBottomInset = bottomInset)
        page.locator("#wrapped-save").waitFor()
        page.locator("#wrapped-save-all").waitFor()
        page.keyboard().press("Escape")
        page.locator("#wrapped-save").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#wrapped-back").clickComposeInMainList()
        page.getByText("Trophy Cabinet").waitFor()
        page.locator("#global-quick-capture").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `responsive wrapped preserves mode while resizing and returns to cards`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        enterVideoFromCards()
        page.locator("#motion-preview").waitFor()
        page.setViewportSize(390, 844)
        page.locator("#motion-preview").scrollComposeIntoView(bottomInset = 112.0)
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        page.setViewportSize(1440, 1000)
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        // The keyboard target is composed only in the wide layout. Wait for the
        // actual desktop layout before sending pointer input to the canvas.
        page.locator("#motion-keyboard").waitFor()
        page.locator("#wrapped-tab-cards").clickComposeInMainList()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        page.locator("#motion-studio").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#wrapped-share-options").scrollComposeIntoView()
        page.locator("#wrapped-share-options").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `keyboard browses cards after video and playback stops at the last frame`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-next").waitFor()
        assertTrue(page.locator("#wrapped-next").isEnabled(), "fixture must have more than one card")
        enterVideoFromCards()
        page.locator("#motion-keyboard").waitFor()
        // The small Compose keyboard target receives focus on entry. Use the same canvas
        // bridge as the Cards keyboard test, without clicking a transport button first.
        page.evaluate("() => document.querySelector('canvas')?.focus()")
        page.keyboard().press("End")
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:15 / 0:15")).waitFor()
        page.keyboard().press("Home")
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:15")).waitFor()
        repeat(3) { page.keyboard().press("ArrowRight") }
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:01 / 0:15")).waitFor()
        repeat(3) { page.keyboard().press("ArrowLeft") }
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:15")).waitFor()
        // Start a few seconds from the end: this still exercises real playback and
        // automatic stopping without replaying the full 15-second film in smoke.
        page.keyboard().press("End")
        repeat(9) { page.keyboard().press("ArrowLeft") }
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:11 / 0:15")).waitFor()
        page.keyboard().press("Space")
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:15 / 0:15"))
            .waitFor(Locator.WaitForOptions().setTimeout(25000.0))
        page.locator("#motion-play").waitFor()
        page.locator("#motion-replay").clickComposeInMainList()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[0-2] / 0:15"))).waitFor()
        page.locator("#wrapped-tab-cards").clickComposeInMainList()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("1 of ")).waitFor()
        // The semantic DOM mirrors the canvas; DOM focus alone must not replace the Studio's Compose focus.
        page.evaluate("() => document.querySelector('canvas')?.focus()")
        page.keyboard().press("ArrowRight")
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("2 of ")).waitFor()
        page.keyboard().press("ArrowLeft")
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("1 of ")).waitFor()
    }

    private fun openLoadedWrappedCards() {
        page.locator("#wrapped-open").clickCompose()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        val preview = page.locator("#wrapped-preview")
        preview.waitFor()
        page.locator("#global-quick-capture").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN)
        )
        // Studio takes Compose focus on entry, which can still move the parent's virtual list
        // after the tagged controls mount. Wait for the loaded canvas layout before clicking.
        val controls = page.locator("#wrapped-controls")
        var stable = ""
        var since = 0L
        page.waitForCondition {
            val boxes = listOf(controls.boundingBox(), preview.boundingBox())
            val current = if (boxes.any { it == null }) "" else boxes.joinToString { bounds ->
                val box = requireNotNull(bounds)
                listOf(box.x, box.y, box.width, box.height).joinToString(",") { it.toInt().toString() }
            }
            val now = System.nanoTime()
            if (current != stable) {
                stable = current
                since = now
            }
            stable.isNotEmpty() && now - since >= 180_000_000L
        }
    }

    private fun selectWrappedOverflowAction(tag: String) {
        page.locator("#wrapped-share-options").clickComposeInMainList()
        val action = page.locator("#$tag")
        action.waitFor()
        action.clickComposeInMainList()
        action.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
    }

    private fun openWrappedShareLinkPanel() {
        selectWrappedOverflowAction("wrapped-share-by-link")
        page.locator("#wrapped-prepare-link").waitFor()
    }

    private fun verifyMiniatures(
        phone: Boolean,
        onOpenButton: () -> Unit,
        onInk: () -> Unit,
        onAtlas: () -> Unit,
    ) {
        // The last action can reach the list end. Measure the actual navigation bar,
        // as in the Cards flow, so a fully exposed button remains reachable.
        val inset = if (phone) {
            val navTop = requireNotNull(page.locator("#navigation-achievements").boundingBox()).y
            requireNotNull(page.viewportSize()).height - navTop
        } else 10.0
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset)
        // A phone folds the settings under the film; a desktop shows them beside it.
        if (phone) tap("motion-settings-toggle") else assertThat(page.locator("#motion-settings-toggle")).hasCount(0)
        // The desktop test has just exercised reduced motion in the personal film.
        if (!phone) {
            tap("motion-reduced")
            assertThat(page.locator("#motion-reduced[aria-selected=true]")).hasCount(0)
        }
        val open = page.locator("#motion-mini-open")
        open.scrollComposeIntoView(bottomInset = inset)
        if (phone) {
            val button = requireNotNull(open.boundingBox())
            val nav = requireNotNull(page.locator("#navigation-achievements").boundingBox())
            assertTrue(button.y >= 0 && button.y + button.height <= nav.y)
        }
        onOpenButton()
        tap("motion-mini-open")
        assertThat(page.locator("#motion-mini-note")).hasText("Sample visits · Preview only")
        val preview = page.locator("#motion-preview")
        val scrub = page.locator("#motion-scrub")
        fun framePlayer() {
            page.locator("#motion-player").scrollComposeIntoView(bottomInset = inset)
            if (phone) {
                val nav = requireNotNull(page.locator("#navigation-achievements").boundingBox())
                for (target in listOf(preview, scrub, page.locator("#motion-play"))) {
                    val bounds = requireNotNull(target.boundingBox())
                    assertTrue(bounds.y >= -1 && bounds.y + bounds.height <= nav.y, "Sample and controls above navigation")
                }
            }
        }
        assertThat(preview).hasAccessibleName("Eiffel Tower")
        scrub.clickComposeInMainList(horizontalFraction = 0.41, browserBottomInset = inset)
        assertThat(page.locator("#motion-counter")).hasText(Pattern.compile("0:04 / 0:11"))
        framePlayer()
        onInk()
        scrub.clickComposeInMainList(horizontalFraction = 0.80, browserBottomInset = inset)
        assertThat(preview).hasAccessibleName(Pattern.compile("Atlas through the years .*202[34].*Canada.*"))
        framePlayer()
        onAtlas()
        tap("motion-reduced")
        assertThat(preview).hasAccessibleName(Pattern.compile("Atlas through the years .*All visits.*Algeria"))
        if (phone) {
            val close = page.locator("#motion-mini-close")
            close.scrollComposeInMainList(browserBottomInset = inset)
            val bounds = requireNotNull(close.boundingBox())
            val nav = requireNotNull(page.locator("#navigation-achievements").boundingBox())
            assertTrue(bounds.y >= 0 && bounds.y + bounds.height <= nav.y, "Back to my video must clear navigation")
        }
        tap("motion-mini-close")
        assertThat(page.locator("#motion-counter")).hasText("0:00 / 0:15")
    }

    private fun enterVideoFromCards() {
        // The selector can mount before the loaded Cards layout. Establish the starting
        // state before measuring the canvas target, then require a real mode transition.
        page.locator("#wrapped-preview").waitFor()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        // Cards takes focus for its keys on entry, but must not scroll its own title away.
        // Require the whole title row inside the list before measuring Video.
        // Compose semantics live in a shadow root. Resolve them with Playwright locators,
        // then sample both bounds atomically in the same frame.
        val headerNodes = listOf(
            page.locator("#main-scroll-list").elementHandle(),
            page.locator("#wrapped-back").elementHandle()
        )
        try {
            page.waitForFunction(
                """([listNode, backNode]) => {
                    if (!listNode.isConnected || !backNode.isConnected) return false;
                    const list = listNode.getBoundingClientRect();
                    const back = backNode.getBoundingClientRect();
                    return list.height > 0 && back.height > 0 &&
                        back.height > 0 && back.top >= list.top && back.bottom <= list.bottom;
                }""", headerNodes
            ).dispose()
        } finally {
            headerNodes.forEach { it.dispose() }
        }
        val videoTab = page.locator("#wrapped-tab-video")
        videoTab.clickComposeInMainList(minimumStableMillis = 350L)
        try {
            page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        } catch (failure: com.microsoft.playwright.TimeoutError) {
            // Distinguish a failed activation from an activated mode with a missing player
            // in the CI log, preserving the original timeout and trace.
            throw AssertionError("Wrapped Video tab did not become selected after one real pointer click", failure)
        }
    }

    @Test
    @Tag("smoke")
    fun `travel wrapped saves a png in both formats and offers the privacy chips`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickCompose()
        page.getByText("Your travel cards are private by default.", Page.GetByTextOptions().setExact(false)).waitFor()
        page.locator("#global-quick-capture").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.getByText("No dates", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("No flight numbers", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Numbers only", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
        page.getByText("Cards", Page.GetByTextOptions().setExact(true)).waitFor()
        val cardsHint = page.locator("#wrapped-cards-keyboard-tip")
        val cardsPreview = page.locator("#wrapped-preview")
        assertThat(cardsHint).isVisible()
        page.waitForCondition {
            val hintBounds = cardsHint.boundingBox()
            val previewBounds = cardsPreview.boundingBox()
            hintBounds != null && previewBounds != null &&
                hintBounds.y + hintBounds.height <= previewBounds.y
        }
        captureEvidence("wrapped-studio-cards-wide")
        page.locator("#wrapped-tab-video").clickCompose()
        page.locator("#motion-studio").waitFor()
        assertThat(page.locator("#motion-play")).hasAccessibleName("Play")
        assertThat(page.locator("#motion-replay")).hasAccessibleName("Replay")
        assertThat(page.locator("#motion-expand")).hasAccessibleName("Larger preview")
        assertEquals(0, page.locator("#motion-scene-details").count())
        assertEquals(0, page.getByText("Save video", Page.GetByTextOptions().setExact(false)).count())
        page.locator("#motion-play").clickCompose()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[1-9] / 0:15"))).waitFor()
        page.locator("#motion-pause").clickCompose()
        page.locator("#motion-play").waitFor()
        page.locator("#motion-no-export").waitFor()
        page.locator("#motion-replay").clickComposeInMainList()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-pause").clickCompose()
        page.locator("#motion-play").waitFor()
        if (evidenceRequested("wrapped-studio-video-wide")) {
            page.locator("#motion-preview").scrollComposeIntoView()
            captureEvidence("wrapped-studio-video-wide")
        }
        page.locator("#motion-length-30").clickComposeInMainList()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:30")).waitFor()
        page.locator("#motion-reduced").clickComposeInMainList()
        page.locator("#motion-reduced[aria-selected=true]").waitFor()
        page.locator("#motion-geography").clickComposeInMainList()
        page.locator("#motion-geography[aria-selected=true]").waitFor()
        page.locator("#motion-preview").waitFor()
        // This fixture contains a flight, not an explicit country visit.
        // Geography may be unavailable, but the toggle must not hide that information.
        page.locator("#motion-geography-notice").filter(Locator.FilterOptions().setHasText("No recorded country detail")).waitFor()
        page.locator("#motion-geography").clickComposeInMainList()
        page.locator("#motion-geography[aria-selected=true]").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#motion-geography-notice").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#motion-length-15").clickComposeInMainList()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:15")).waitFor()
        // Closing the settings changes the actual Compose clip/scroll viewport.
        // Settle the slider within that viewport before sending the single real pointer action.
        page.locator("#motion-scrub").clickComposeInMainList(horizontalFraction = 0.55)
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[5-9] / 0:15"))).waitFor()
        captureEvidence("wrapped-studio-video-stat-wide")
        verifyMiniatures(
            phone = false,
            onOpenButton = { captureEvidence("wrapped-studio-miniatures-wide", stable = true) },
            onInk = { captureEvidence("wrapped-studio-ink-wide", stable = true) },
            onAtlas = { captureEvidence("wrapped-studio-timelapse-wide", stable = true) },
        )
        // Desktop functional coverage must not depend on a preceding mobile resize.
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        page.locator("#wrapped-tab-cards").clickComposeInMainList()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        page.locator("#motion-studio").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#wrapped-share-options").waitFor()
        // Mobile screenshots and tab navigation have their own fresh browser context below.

        // Card navigation via the buttons is independent from the keyboard regression below.
        val counter = page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().textContent().orEmpty()
        if (!counter.trim().endsWith(" 1")) {
            page.locator("#wrapped-next").clickComposeInMainList()
            page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("2 of ")).waitFor()
            page.locator("#wrapped-prev").clickComposeInMainList()
            page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("1 of ")).waitFor()
        }

        // Browse the all-time deck before switching to the single-flight year.
        page.locator("#wrapped-period-2020").clickCompose()
        page.locator("#wrapped-period-2020[aria-selected=true]").waitFor()
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("1 of ")).waitFor()

        val story = page.waitForDownload { selectWrappedOverflowAction("wrapped-save") }
        assertTrue(story.suggestedFilename().endsWith("1080x1920.png"), story.suggestedFilename())
        assertTrue(Files.size(story.path()) > 5_000, "the png has content")

        page.getByText("Saved tripventory-wrapped", Page.GetByTextOptions().setExact(false)).waitFor()
        page.getByText("Portrait 4:5", Page.GetByTextOptions().setExact(true)).clickCompose()
        // Changing the format clears the "Saved ..." line: proof the chip registered and the layout settled before the next click.
        page.getByText("Saved tripventory-wrapped", Page.GetByTextOptions().setExact(false))
            .waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val portrait = page.waitForDownload { selectWrappedOverflowAction("wrapped-save") }
        assertTrue(portrait.suggestedFilename().endsWith("1080x1350.png"), portrait.suggestedFilename())

        val all = page.waitForDownload { selectWrappedOverflowAction("wrapped-save-all") }
        assertTrue(all.suggestedFilename().endsWith("1080x1350.zip"), all.suggestedFilename())
        assertTrue(Files.size(all.path()) > 5_000, "the zip has content")
        page.getByText("slides", Page.GetByTextOptions().setExact(false)).filter(Locator.FilterOptions().setHasText("Saved")).first().waitFor()

        assertThat(page.locator("#wrapped-back")).hasAccessibleName("Back to achievements")
        page.locator("#wrapped-back").clickComposeInMainList()
        page.getByText("Trophy Cabinet").waitFor()
        page.locator("#global-quick-capture").waitFor()
    }
}

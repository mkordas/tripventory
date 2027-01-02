package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.options.WaitForSelectorState
import java.net.http.HttpResponse
import java.util.regex.Pattern
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/** After-only evidence from the real Compose UI and seeded PostGIS catalogue. No personal account data. */
class UnescoWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `Dream Map distinguishes saved and fulfilled places on desktop and phone`() = withFailureArtifact {
        fun awaitWantWrite(placeId: String, action: String, click: () -> Unit) {
            val response = page.waitForResponse(
                { response ->
                    val request = response.request()
                    val body = request.postData().orEmpty()
                    request.method() == "POST" && response.url().endsWith("/api/v1/sync/mutations") &&
                        body.contains("WANT_MUTATE") && body.contains(placeId) && body.contains(action)
                },
                { click() },
            )
            assertTrue(response.ok(), "Dream Map must save $action before leaving the place")
        }

        // Use the real seeded catalogue for the two inputs. The collection drawer is
        // exercised separately and can reflow during return navigation.
        val catalogue = httpClient.send(
            backendRequest("/api/v1/sights/top-1000").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        check(catalogue.statusCode() == 200) { "Cannot read the seeded real sights catalogue" }
        val sites = JsonParser.parseString(catalogue.body()).asJsonArray.map { it.asJsonObject }

        fun saveWant(name: String): String {
            val matches = sites.filter { row ->
                row.get("name")?.asString == name && row.get("geoEntityId")?.isJsonPrimitive == true
            }
            check(matches.size == 1) { "Expected exactly one canonical $name; found ${matches.size}" }
            val canonicalId = matches.single().get("geoEntityId").asString
            page.navigate("$webBaseUrl/#/explore/$canonicalId")
            assertThat(page.locator("#entity-name")).hasText(name)
            val want = page.locator("#entity-page [id^='explore-want-']").filter(
                Locator.FilterOptions().setHasText(Pattern.compile("^Want$")),
            )
            assertThat(want).hasCount(1)
            val id = checkNotNull(want.getAttribute("id")).removePrefix("explore-want-")
            check(id == canonicalId) { "Want action does not match the canonical fixture" }
            awaitWantWrite(id, "SET") { want.clickComposeInMainList() }
            assertThat(page.locator("#explore-want-$id")).hasAccessibleName(Pattern.compile("Clear Want.*"))
            return id
        }

        saveWant("Matterhorn")
        val fulfilled = saveWant("Taj Mahal")
        val markVisited = page.locator("#entity-mark-visited")
        // Want updates the visible label before its shared mutation session is idle.
        assertThat(markVisited).isEnabled()
        markVisited.clickCompose()
        page.locator("#checkin-sheet").waitFor()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()

        // The default visit has no date. Explicitly reconcile it with the saved dream in the real UI.
        val link = page.locator("#entity-page [id^='explore-want-link-']")
        val unlink = page.locator("#explore-want-unlink-$fulfilled")
        val previouslyWanted = page.locator("#explore-want-$fulfilled")
        page.waitForCondition {
            link.isVisible || (previouslyWanted.isVisible &&
                previouslyWanted.getAttribute("aria-label")?.startsWith("Go again") == true)
        }
        if (link.isVisible) {
            awaitWantWrite(fulfilled, "LINK") { link.clickComposeInMainList() }
            assertThat(unlink).isVisible()
        }

        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-dream-map-toggle").clickComposeInMainList()
        val dreams = page.locator("#explore-dream-map-list")
        // Compose merges each name and state into its clickable row. Use the actual accessible surface.
        fun row(name: Regex) = dreams.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Locator.GetByRoleOptions().setName(Pattern.compile(name.pattern)),
        )
        assertThat(dreams.getByText("Dreams fulfilled")).isVisible()
        val wanted = row(Regex("^Matterhorn .* Want(?: |$)"))
        val visited = row(Regex("^Taj Mahal .* Visited(?: |$)"))
        assertThat(wanted).isVisible()
        assertThat(visited).isVisible()
        assertThat(row(Regex("^Taj Mahal .* Want(?: |$)"))).hasCount(0)
        visited.scrollComposeInMainList()
        captureEvidence("explore-dream-map-populated-wide")

        page.setViewportSize(390, 844)
        assertThat(wanted).isVisible()
        // The map consumes wheel events over its canvas; scroll the real outer list gutter.
        visited.scrollComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        val box = checkNotNull(visited.boundingBox())
        val bottom = checkNotNull(page.locator("#navigation-explore").boundingBox())
        assertTrue(box.y >= 0.0 && box.y + box.height <= bottom.y, "Fulfilled dream must fit above mobile navigation")
        captureEvidence("explore-dream-map-populated-phone")
    }

    // Artwork arrives asynchronously. Pagination must preserve the exact member,
    // and loading its illustration alone must never count as a page change.
    private fun memberIdentity(row: Locator): Pattern {
        val id = requireNotNull(row.getAttribute("id")).removeSuffix("-published")
        // Playwright evaluates the pattern in JavaScript, which lacks Java's quote syntax.
        require(id.matches(Regex("[a-z0-9-]+")))
        return Pattern.compile("^${id}(?:-published)?$")
    }

    private fun openCollectionDeepLink() {
        page.navigate("$webBaseUrl/#/explore/collections")
        waitForCollectionsAnchor(page)
    }

    @Test
    @Tag("smoke")
    fun `curated collection shows bounded read only member rows`() = withFailureArtifact {
        openCollectionDeepLink()
        val toggle = page.locator("#world-set-toggle-unesco-heritage")
        // The direct Collections anchor can settle before the button's painted frame.
        toggle.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(toggle).hasAttribute("aria-label", "Show items")
        toggle.clickPaintedControl("main-scroll-list")
        assertThat(toggle).hasAttribute("aria-label", "Hide items")
        val unescoRows = page.locator("[id^=world-set-member-unesco-heritage-]")
        val iconRows = page.locator("[id^=world-set-member-unesco-sights-]")
        assertThat(unescoRows).hasCount(30)
        if (evidenceRequested("collections-unesco-wide")) {
            unescoRows.nth(2).scrollComposeIntoView()
            captureEvidence("collections-unesco-wide")
        }
        page.setViewportSize(390, 844)
        assertThat(unescoRows).hasCount(30)
        if (evidenceRequested("collections-unesco-phone")) {
            unescoRows.nth(5).scrollComposeIntoView()
            captureEvidence("collections-unesco-phone")
        }
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        val firstUnesco = memberIdentity(unescoRows.first())
        val nextUnesco = page.locator("#world-set-more-unesco-heritage")
        // The DOM viewport resizes before Compose lays out its semantics tree.
        // Wait for the phone-width control before scrolling or sending a pointer click.
        page.waitForCondition({
            val bounds = nextUnesco.boundingBox()
            val viewport = page.viewportSize()
            bounds != null && viewport != null &&
                bounds.width > 0 && bounds.x >= 0 && bounds.x + bounds.width <= viewport.width
        }, com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(10000.0))
        nextUnesco.clickComposeInMainList()
        assertThat(unescoRows).hasCount(30)
        assertThat(unescoRows.first()).not().hasAttribute("id", firstUnesco)
        if (evidenceRequested("collections-pagination-phone")) {
            nextUnesco.scrollComposeInMainList()
            captureEvidence("collections-pagination-phone")
        }
        page.locator("#world-set-previous-unesco-heritage").clickComposeInMainList()
        assertThat(unescoRows.first()).hasAttribute("id", firstUnesco)
        toggle.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(unescoRows).hasCount(0)

        // The three published pilot illustrations are all reachable through canonical World Icons.
        page.setViewportSize(1440, 1000)
        val worldIcons = page.locator("#world-set-toggle-unesco-sights")
        worldIcons.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(iconRows).hasCount(30)
        assertThat(page.locator("[id^=related-unesco-438-world-unesco-sights-]")).containsText("UNESCO")
        assertThat(page.locator("[id^=related-unesco-303-355-world-unesco-sights-]")).containsText("UNESCO · 2")
        for (name in listOf("Taj Mahal", "Matterhorn", "Eiffel Tower")) {
            val row = iconRows.filter(Locator.FilterOptions().setHasText(name))
            assertThat(row).hasCount(1)
            assertThat(row).hasAttribute("id", Pattern.compile("world-set-member-unesco-sights-.*-published"))
        }
        if (evidenceRequested("collections-world-icons-wide")) {
            iconRows.filter(Locator.FilterOptions().setHasText("Eiffel Tower")).first().scrollComposeIntoView()
            captureEvidence("collections-world-icons-wide")
        }
        val personalFitLens = page.locator("#world-set-personal-fit-unesco-sights")
        assertThat(personalFitLens).isVisible()
        val firstIconIdBefore = memberIdentity(iconRows.first())
        val ratedIcon = iconRows.filter(Locator.FilterOptions().setHasText("Taj Mahal"))
        val scorePill = ratedIcon.locator("[id^=world-set-member-personal-fit-]")
        // The curated roster can arrive before its independently verified score snapshot.
        // Wait for this exact ranked member to hydrate; do not infer missing scores.
        ratedIcon.scrollComposeInMainList()
        assertThat(scorePill).containsText(
            Pattern.compile("[0-9]+(?:\\.[0-9]+)?"),
            com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(15000.0),
        )
        // Row shows only the compact emblem + numeric score (no verbose text labels).
        assertThat(ratedIcon).not().containsText("Personal travel fit")
        assertThat(ratedIcon).not().containsText("Tripventory Score")
        personalFitLens.clickComposeInMainList()
        val fitDialog = page.locator("#personal-fit-detail-dialog")
        assertThat(fitDialog).isVisible()
        val spectacleChip = page.locator("#experience-interest-spectacle_first")
        val rareChip = page.locator("#experience-interest-rare_and_unique")
        spectacleChip.clickCompose(requireWholeBounds = true)
        assertThat(spectacleChip).hasAttribute("aria-selected", "true")
        rareChip.clickCompose(requireWholeBounds = true)
        assertThat(rareChip).hasAttribute("aria-selected", "true")
        page.locator("#personal-fit-dialog-done").clickCompose(requireWholeBounds = true)
        assertThat(personalFitLens).containsText("2")
        assertThat(iconRows.first()).hasAttribute("id", firstIconIdBefore)
        captureResponsiveEvidence("collections-personal-fit-lens-wide", "collections-personal-fit-lens-phone", personalFitLens, phoneBottomInset = 112.0)
        captureResponsiveEvidence("collections-personal-fit-rank-wide", "collections-personal-fit-rank-phone", ratedIcon, phoneBottomInset = 112.0)
        // Clicking the compact score emblem opens details with universal score & quick adjustments.
        scorePill.clickComposeInMainList()
        assertThat(fitDialog).isVisible()
        assertThat(page.locator("#personal-fit-universal-score")).containsText("Universal score")
        spectacleChip.clickCompose(requireWholeBounds = true)
        assertThat(spectacleChip).not().hasAttribute("aria-selected", "true")
        rareChip.clickCompose(requireWholeBounds = true)
        assertThat(rareChip).not().hasAttribute("aria-selected", "true")
        page.locator("#personal-fit-dialog-done").clickCompose(requireWholeBounds = true)
        assertThat(personalFitLens).not().containsText("2")
        val heritageTrigger = page.locator("[id^=related-unesco-303-355-world-unesco-sights-]")
        val heritageDetails = page.locator("[id^=related-unesco-details-world-unesco-sights-]")
        val fallsRow = iconRows.filter(Locator.FilterOptions().setHasText("Iguazú Falls"))
        val rowHeight = requireNotNull(fallsRow.boundingBox()).height
        val triggerBounds = requireNotNull(heritageTrigger.boundingBox())
        val memberBounds = requireNotNull(fallsRow.boundingBox())
        assertTrue(triggerBounds.height >= 48.0 && triggerBounds.width >= 48.0, "UNESCO action must have a 48 dp touch target")
        assertTrue(memberBounds.x + memberBounds.width <= triggerBounds.x + 1.0,
            "UNESCO action must be a separate target beside the navigation row")
        heritageTrigger.clickCompose()
        assertThat(heritageDetails).containsText("Related UNESCO properties")
        assertThat(heritageDetails).containsText("UNESCO · Natural")
        assertThat(heritageDetails).containsText("UNESCO #303")
        assertThat(heritageDetails).containsText("Iguazu National Park · Argentina")
        assertThat(heritageDetails).containsText("UNESCO #355")
        assertThat(heritageDetails).containsText("Iguaçu National Park · Brazil")
        assertThat(heritageDetails).containsText("does not automatically count")
        assertTrue(kotlin.math.abs(requireNotNull(fallsRow.boundingBox()).height - rowHeight) <= 1.0,
            "The disclosure must not stretch the adjacent desktop card")
        if (evidenceRequested("collections-related-unesco-wide")) {
            heritageDetails.scrollComposeIntoView()
            captureEvidence("collections-related-unesco-wide")
        }
        heritageDetails.locator("[id^=related-unesco-done-]").clickCompose()
        assertThat(heritageDetails).hasCount(0)
        assertThat(iconRows).hasCount(30)
        // The trigger remains mounted and can also collapse the inline disclosure.
        heritageTrigger.clickCompose()
        assertThat(heritageDetails).hasCount(1)
        heritageTrigger.clickCompose()
        assertThat(heritageDetails).hasCount(0)
        page.setViewportSize(390, 844)
        // The phone layout has one member per row, rather than the desktop two-column grid.
        page.waitForCondition({
            val first = iconRows.nth(0).boundingBox()
            val second = iconRows.nth(1).boundingBox()
            first != null && second != null && kotlin.math.abs(first.x - second.x) < 1.0 && second.y > first.y
        })
        heritageTrigger.clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        assertThat(page).hasURL("$webBaseUrl/#/explore/collections")
        val phoneTrigger = requireNotNull(heritageTrigger.boundingBox())
        assertTrue(phoneTrigger.height >= 48.0 && phoneTrigger.width >= 48.0)
        val phoneMemberBounds = requireNotNull(fallsRow.boundingBox())
        assertTrue(phoneMemberBounds.y + phoneMemberBounds.height <= phoneTrigger.y + 1.0,
            "The narrow UNESCO disclosure must be a separate target beneath its member")
        assertThat(heritageDetails).containsText("Iguaçu National Park · Brazil")
        if (evidenceRequested("collections-related-unesco-phone")) {
            heritageDetails.scrollComposeIntoView(bottomInset = 112.0)
            captureEvidence("collections-related-unesco-phone")
        }
        // Opening the disclosure can still reposition the mobile list after its semantics appear.
        // Settle the real scrolling viewport before sending the single pointer action.
        heritageDetails.locator("[id^=related-unesco-done-]").clickComposeInMainList(
            browserBottomInset = 112.0, minimumStableMillis = 350L,
        )
        assertThat(heritageDetails).hasCount(0)
        assertThat(iconRows).hasCount(30)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        page.setViewportSize(1440, 1000)
        worldIcons.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(iconRows).hasCount(0)
        page.setViewportSize(390, 844)
        // Start the independent collection-selection flow with settled phone layout.
        // Do not carry the scroll offset from the previously expanded desktop world set.
        page.reload()
        page.locator("#world-set-toggle-unesco-heritage").waitFor()
        val capture = page.locator("#global-quick-capture")
        val mainList = page.locator("#main-scroll-list")
        // Playwright CSS locators pierce Compose's open shadow roots; document.querySelectorAll
        // alone cannot observe these controls even while they are visibly rendered. Inspect the
        // union in one synchronous browser turn, without waiting for an absent lazy target.
        fun fullyVisibleInList(selector: String): Boolean =
            page.locator("$selector, #main-scroll-list").evaluateAll(
                """nodes => {
                    const lists = nodes.filter(node => node.id === "main-scroll-list");
                    const targets = nodes.filter(node => node.id !== "main-scroll-list");
                    if (targets.length !== 1 || lists.length !== 1) return false;
                    const bounds = targets[0].getBoundingClientRect();
                    const viewport = lists[0].getBoundingClientRect();
                    return bounds.width > 0 && bounds.height > 0 &&
                        bounds.top >= viewport.top && bounds.bottom <= viewport.bottom &&
                        bounds.left >= viewport.left && bounds.right <= viewport.right;
                }""",
            ) as Boolean
        fun revealInList(selector: String, direction: Double) {
            repeat(35) {
                if (fullyVisibleInList(selector)) return
                val viewport = checkNotNull(mainList.boundingBox())
                page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
                page.mouse().wheel(0.0, direction * viewport.height * 0.55)
                try {
                    page.waitForCondition(
                        { fullyVisibleInList(selector) }, Page.WaitForConditionOptions().setTimeout(1000.0),
                    )
                    return
                } catch (_: com.microsoft.playwright.TimeoutError) {
                    // The target may not be mounted yet. Continue the bounded physical scroll.
                }
            }
            assertTrue(fullyVisibleInList(selector), "Target must be reachable inside the real Overview list")
        }
        revealInList("#global-quick-capture", -1.0)
        capture.scrollComposeInMainList(verticalInset = 0.0, minimumStableMillis = 350L, minimumTargetHeight = 47.0)
        assertThat(capture).hasCount(1)
        assertThat(capture).hasAttribute("aria-label", "Add to your history")
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        val captureBounds = requireNotNull(capture.boundingBox())
        assertTrue(captureBounds.height in 47.0..49.0 && captureBounds.width in 47.0..49.0,
            "The phone Overview header should expose a compact 48dp add action")
        assertThat(page.locator("#first-atlas-entry")).isVisible()
        assertThat(page.getByText("Collect the world.", Page.GetByTextOptions().setExact(true))).hasCount(1)
        assertThat(page.locator("#navigation-options")).isVisible()
        assertThat(page.locator("#unvisited-airports")).hasCount(0)
        if (evidenceRequested("collections-explore-header-phone")) captureEvidence("collections-explore-header-phone")
        val routeBeforeCapture = page.url()
        capture.clickComposeInMainList(minimumStableMillis = 350L)
        val sheet = page.locator("#quick-capture-sheet")
        sheet.waitFor()
        sheet.locator("#quick-capture-close").clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        sheet.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(routeBeforeCapture, page.url())

        val parks = page.locator("#collection-select-WORLD_NATIONAL_PARKS")
        revealInList("#collection-select-WORLD_NATIONAL_PARKS", 1.0)
        assertThat(page.locator("#collection-select-WORLD_UNESCO")).hasCount(0)
        assertThat(page.locator("#collection-select-WORLD_ICONS_250")).hasCount(0)
        assertTrue(!fullyVisibleInList("#collection-select-WORLD_UNESCO"),
            "An absent lazy target must immediately report no visible geometry")
        // The failed phone trace had a stable mirror at y=349, but the real canvas
        // painted Travel progress there. Use the same actual Compose layout witness
        // as the independent exact cursor test, never the stale native mirror.
        parks.clickPaintedControl("main-scroll-list", reframeMainList = true, nationalParksLayoutWitness = true,
            allowStableNotice = true)
        assertThat(page.locator("#collection-picker")).containsText("National Parks")
        val rows = page.locator("[id^=collection-member-row-]")
        assertThat(rows).hasCount(30)
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Białowieża Forest")).first()).containsText("UNESCO · Natural")
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Białowieża Forest")).first()).containsText("Poland")
        assertThat(page.locator("#collection-place-search")).hasCount(0)
        assertThat(page.locator("#collection-edit-members")).hasCount(0)
        assertThat(page.locator("[id^=collection-remove-]")).hasCount(0)
        val forest = rows.filter(Locator.FilterOptions().setHasText("Białowieża Forest")).first()
        forest.scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        val forestBounds = requireNotNull(forest.boundingBox())
        val viewport = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        val navigation = requireNotNull(page.locator("#navigation-explore").boundingBox())
        assertTrue(forestBounds.y >= viewport.y && forestBounds.y + forestBounds.height <= navigation.y)
        assertTrue(forestBounds.x >= viewport.x && forestBounds.x + forestBounds.width <= viewport.x + viewport.width)
        captureEvidence("collections-members-phone")
        // Exercise the pager before resizing. A control can be within the browser viewport
        // but clipped by the Compose main list while the responsive layout is settling.
        val firstPark = memberIdentity(rows.first())
        val nextMembers = page.locator("#collection-more-members")
        val previousMembers = page.locator("#collection-previous-members")
        nextMembers.clickComposeInMainList()
        assertThat(rows).hasCount(2)
        assertThat(rows.first()).not().hasAttribute("id", firstPark)
        assertThat(nextMembers).isDisabled()
        previousMembers.clickComposeInMainList()
        assertThat(rows).hasCount(30)
        assertThat(rows.first()).hasAttribute("id", firstPark)
        assertThat(previousMembers).isDisabled()
        page.setViewportSize(1440, 1000)
        page.locator("#collection-picker").scrollComposeIntoView()
        captureEvidence("collections-members-wide")
        assertThat(page.locator("[id^=collection-remove-]")).hasCount(0)
        page.fillCompose("Search a city, attraction or place", "Yellowstone", testTagOverride = "collection-filter-members")
        assertThat(rows).hasCount(1)
        assertThat(rows.first()).containsText("Yellowstone")
        rows.first().clickCompose()
        page.locator("#entity-page").waitFor()
        assertThat(page.locator("#entity-card")).containsText("Yellowstone")
    }

    /** A tonal pager button must contain the centered, correctly directed chevron.
     * A stale rectangle on the rarity shelf must never admit a click. */
    private fun hasPaintedCollectionChevron(image: java.awt.image.BufferedImage, right: Boolean): Boolean {
        val w = image.width
        val h = image.height
        if (w < 32 || h < 32) return false
        fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
            kotlin.math.abs((rgb shr shift and 255) - (expected shr shift and 255)) <= 12
        }
        val corners = listOf(w / 4, w * 3 / 4).flatMap { x -> listOf(h / 4, h * 3 / 4).map { y -> image.getRGB(x, y) } }
        // Material3 uses an 8% onSecondaryContainer state layer on pointer hover.
        // Both actual tonal fills are valid, but the unrelated rarity shelf is not.
        val normalFill = 0x293553
        val hoveredFill = 0x374360
        if (listOf(normalFill, hoveredFill).none { fill -> corners.count { near(it, fill) } >= 3 }) return false
        val ink = (h / 4 until h * 3 / 4).flatMap { y ->
            (w / 4 until w * 3 / 4).filter { x -> near(image.getRGB(x, y), 0xDCE4FC) }.map { x -> x to y }
        }
        if (ink.size < 16) return false
        val spanX = ink.maxOf { it.first } - ink.minOf { it.first } + 1
        val minY = ink.minOf { it.second }; val maxY = ink.maxOf { it.second }
        val spanY = maxY - minY + 1
        if (spanX !in w / 10..w / 2 || spanY !in h / 5..h / 2) return false
        val upper = ink.filter { it.second < minY + spanY / 3.0 }
        val lower = ink.filter { it.second > maxY - spanY / 3.0 }
        val middle = ink.filter { it.second >= minY + spanY / 3.0 && it.second <= maxY - spanY / 3.0 }
        if (upper.isEmpty() || lower.isEmpty() || middle.isEmpty()) return false
        val a = upper.map { it.first }.average()
        val b = lower.map { it.first }.average()
        val c = middle.map { it.first }.average()
        return if (right) c - a > 1.0 && c - b > 1.0 else a - c > 1.0 && b - c > 1.0
    }

    @Test
    @Tag("smoke")
    fun `rejected collection cursor recovers without trapping pagination`() = withFailureArtifact {
        openCollectionDeepLink()
        val catalogue = httpClient.send(
            backendRequest("/api/v1/collections").GET().build(), HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, catalogue.statusCode())
        val parkCollection = JsonParser.parseString(catalogue.body()).asJsonArray
            .map { it.asJsonObject }
            .single { it.get("systemCode")?.takeIf { value -> value.isJsonPrimitive }?.asString == "WORLD_NATIONAL_PARKS" }
        val collectionId = java.util.UUID.fromString(parkCollection.get("id").asString).toString()
        assertEquals(32, parkCollection.get("memberCount").asInt)
        val membersPath = "/api/v1/collections/$collectionId/members"
        fun parameters(url: String): Map<String, String> {
            val query = java.net.URI.create(url).rawQuery ?: return emptyMap()
            val entries = query.split('&')
            val values = entries.associate { entry ->
                val (key, value) = entry.split('=', limit = 2)
                java.net.URLDecoder.decode(key, Charsets.UTF_8) to java.net.URLDecoder.decode(value, Charsets.UTF_8)
            }
            return values.takeIf { it.size == entries.size } ?: emptyMap()
        }
        fun matches(request: com.microsoft.playwright.Request, cursor: String?): Boolean =
            request.method() == "GET" && java.net.URI.create(request.url()).path == membersPath &&
                parameters(request.url()) == (mapOf("filter" to "ALL", "limit" to "30") +
                    if (cursor == null) emptyMap() else mapOf("cursor" to cursor))

        val parks = page.locator("#collection-select-WORLD_NATIONAL_PARKS")
        parks.scrollComposeInMainList(minimumStableMillis = 350L, gutterOnly = true)
        val initial = page.waitForResponse({ matches(it.request(), null) }) {
            parks.clickPaintedControl("main-scroll-list", reframeMainList = true, nationalParksLayoutWitness = true)
        }
        assertEquals(200, initial.status())
        val initialPage = JsonParser.parseString(initial.text()).asJsonObject
        assertEquals(30, initialPage.getAsJsonArray("items").size())
        val firstCursor = initialPage.get("nextCursor").asString
        assertTrue(firstCursor.isNotBlank())
        parks.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
        val selected = page.locator("#collection-picker")
        assertThat(selected).containsText("National Parks & Nature Reserves")
        val rows = page.locator("[id^=collection-member-row-]")
        assertThat(rows).hasCount(30)
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Białowieża Forest"))).hasCount(1)
        val firstPark = memberIdentity(rows.first())
        val firstParkId = requireNotNull(rows.first().getAttribute("id"))
            .removePrefix("collection-member-row-").removeSuffix("-published")
        assertEquals(initialPage.getAsJsonArray("items")[0].asJsonObject.get("geoEntityId").asString, firstParkId)
        page.waitForCondition { page.evaluate("() => !window.__tripventoryNationalParksChoiceLayout") == true }
        val next = page.locator("#collection-more-members")
        val previous = page.locator("#collection-previous-members")
        assertThat(previous).isDisabled()
        fun clickPager(control: Locator, right: Boolean) {
            val list = page.locator("#main-scroll-list")
            fun matchesFrame(frame: ByteArray, target: com.microsoft.playwright.options.BoundingBox): Boolean {
                val image = javax.imageio.ImageIO.read(frame.inputStream()) ?: return false
                val x = target.x.toInt(); val y = target.y.toInt()
                val w = target.width.toInt(); val h = target.height.toInt()
                if (target.x < 0 || target.y < 0 || w < 32 || h < 32 ||
                    x + w > image.width || y + h > image.height) return false
                return hasPaintedCollectionChevron(image.getSubimage(x, y, w, h), right)
            }
            fun frame() = page.screenshot(Page.ScreenshotOptions()
                .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS).setTimeout(2500.0))
            fun painted(reframe: Boolean = true) = control.requireStablePaintedBounds(verticalInset = 0.0,
                minimumColors = 3, reframeOnShift = reframe) { hasPaintedCollectionChevron(it, right) }
            // Collections follows Rarity. Start toward the real collection, but
            // search both directions because the list can reflow in either direction.
            // Never click the stale rarity card even if its semantic box is stable.
            val directions = List(3) { 1.0 } + List(6) { -1.0 } + List(3) { 1.0 }
            var nextWheel = 0
            fun findPaintedPager(): PaintBounds {
                while (true) {
                    control.scrollComposeInMainList(minimumStableMillis = 350L, gutterOnly = true)
                    val box = requireNotNull(control.boundingBox())
                    val before = frame()
                    if (matchesFrame(before, box)) return painted()
                    check(nextWheel < directions.size) { "No real painted collection pager found in the list" }
                    val pane = requireNotNull(list.boundingBox())
                    page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
                    page.mouse().wheel(0.0, directions[nextWheel++] * pane.height * 0.25)
                    // The list can reach an edge. A lack of movement is not a
                    // click; continue the bounded search in the other direction.
                    try {
                        page.waitForCondition({ !frame().contentEquals(before) },
                            Page.WaitForConditionOptions().setTimeout(1500.0))
                    } catch (_: com.microsoft.playwright.TimeoutError) {
                        // A physical edge does not establish a painted witness.
                    }
                }
            }
            val pane = requireNotNull(list.boundingBox())
            page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
            // A moved pointer is not a click. Re-seat if late layout changed
            // the actual control. Require both the semantic box and the entire
            // CSS viewport's painted arrow immediately before one real action.
            repeat(3) {
                val before = findPaintedPager()
                val x = before.x + before.width / 2.0
                val y = before.y + before.height / 2.0
                page.mouse().move(x, y)
                // After pointer seating a reframe could move the pointer to the
                // gutter even if the final geometry happens to be unchanged.
                val after = try { painted(reframe = false) } catch (_: com.microsoft.playwright.TimeoutError) {
                    return@repeat
                }
                val current = requireNotNull(control.boundingBox())
                if (kotlin.math.abs(after.x + after.width / 2.0 - x) < 1.0 &&
                    kotlin.math.abs(after.y + after.height / 2.0 - y) < 1.0 &&
                    kotlin.math.abs(current.x - after.x) < 1.0 &&
                    kotlin.math.abs(current.y - after.y) < 1.0 &&
                    kotlin.math.abs(current.width - after.width) < 1.0 &&
                    kotlin.math.abs(current.height - after.height) < 1.0) {
                    check(control.isEnabled()) { "Collection pager must be enabled" }
                    val finalFrame = frame()
                    if (!matchesFrame(finalFrame, current)) return@repeat
                    // Do not call mouse.click(), which moves the pointer again.
                    // No browser call between the full-frame witness and down/up.
                    page.mouse().down()
                    page.mouse().up()
                    return
                }
            }
            error("Collection pager kept moving after pointer seating; refusing to click another control")
        }

        var rejectedUrl: String? = null
        val observed = mutableListOf<Pair<String?, Int>>()
        val responses = mutableListOf<com.microsoft.playwright.Response>()
        page.onResponse { response ->
            when {
                matches(response.request(), firstCursor) -> {
                    observed += firstCursor to response.status()
                    responses += response
                }
                matches(response.request(), null) -> {
                    observed += null to response.status()
                    responses += response
                }
            }
        }
        // Canonical UUID only; the Java regex crosses the Playwright JS driver.
        page.route(Pattern.compile(".*/api/v1/collections/$collectionId/members[?].*")) { route ->
            if (rejectedUrl == null && matches(route.request(), firstCursor)) {
                rejectedUrl = route.request().url()
                expectedBadRequestResourceUrls += requireNotNull(rejectedUrl)
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                    .setStatus(400).setContentType("application/problem+json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"status":400,"code":"bad_request","detail":"Bad request","reason":"cursor is stale: the collection changed, restart from the first page"}"""))
            } else {
                route.resume()
            }
        }
        clickPager(next, right = true)
        page.waitForCondition { observed.size >= 2 }
        assertEquals(listOf(firstCursor to 400, null to 200), observed)
        assertTrue(rejectedUrl != null, "A real cursor request must have been rejected")
        assertThat(selected).containsText("National Parks & Nature Reserves")
        assertThat(rows).hasCount(30)
        assertThat(rows.first()).hasAttribute("id", firstPark)
        assertThat(previous).isDisabled()
        assertThat(next).isEnabled()
        assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
        clickPager(next, right = true)
        page.waitForCondition { responses.size >= 3 }
        val second = responses[2]
        assertTrue(matches(second.request(), firstCursor))
        assertEquals(200, second.status())
        assertEquals(2, JsonParser.parseString(second.text()).asJsonObject.getAsJsonArray("items").size())
        assertThat(rows).hasCount(2)
        assertThat(rows.first()).not().hasAttribute("id", firstPark)
        assertThat(next).isDisabled()
        assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
        clickPager(previous, right = false)
        page.waitForCondition { responses.size >= 4 }
        val returned = responses[3]
        assertTrue(matches(returned.request(), null))
        assertEquals(200, returned.status())
        assertEquals(30, JsonParser.parseString(returned.text()).asJsonObject.getAsJsonArray("items").size())
        assertThat(rows).hasCount(30)
        assertThat(rows.first()).hasAttribute("id", firstPark)
        assertThat(previous).isDisabled()
        assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
        assertEquals(listOf(firstCursor to 400, null to 200, firstCursor to 200, null to 200), observed)
        assertTrue(pageErrors.isEmpty(), "Cursor recovery must not produce an uncaught page error")
    }

    private fun hasPaintedDownChevron(image: java.awt.image.BufferedImage): Boolean {
        if (image.width < 24 || image.height < 24) return false
        val ox = image.width / 2 - 12; val oy = image.height / 2 - 12
        fun ink(x: Int, y: Int): Boolean {
            val rgb = image.getRGB(ox + x, oy + y)
            return listOf(0, 8, 16).all { shift -> ((rgb shr shift) and 255) > 115 }
        }
        val arms = (7..13).count { y -> (5..10).any { ink(it,y) } && (13..18).any { ink(it,y) } && (11..12).none { ink(it,y) } }
        val tip = (12..17).count { y -> (10..13).any { ink(it,y) } && (5..8).none { ink(it,y) } && (15..18).none { ink(it,y) } }
        return arms >= 2 && tip >= 2
    }

    private fun clickCollapsedWorldIcons(toggle: Locator) {
        // Observe the actual collapsed chevron, not the progress strip painted at stale semantic coordinates.
        val initial = checkNotNull(toggle.boundingBox())
        val crop = javax.imageio.ImageIO.read(page.screenshot(com.microsoft.playwright.Page.ScreenshotOptions()
            .setClip(initial.x, initial.y, initial.width, initial.height)).inputStream())
        if (crop == null || !hasPaintedDownChevron(crop)) {
            val pane = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2)
            page.mouse().wheel(0.0, 120.0)
        }
        assertThat(toggle).hasAttribute("aria-label", "Show items")
        val box = toggle.requireStablePaintedBounds(verticalInset = 0.0, minimumColors = 3,
            reframeOnShift = true, paintReady = ::hasPaintedDownChevron)
        page.mouse().click(box.x + box.width / 2, box.y + box.height / 2)
    }

    @Test
    @Tag("smoke")
    fun `collected world icon retains published art and contributes to progress`() = withFailureArtifact {
        openCollectionDeepLink()
        val toggle = page.locator("#world-set-toggle-unesco-sights")
        val rows = page.locator("[id^=world-set-member-unesco-sights-]")
        val pager = page.locator("#world-set-more-unesco-sights")
        toggle.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(rows).hasCount(0)
        assertThat(toggle).hasAttribute("aria-label", "Show items")
        clickCollapsedWorldIcons(toggle)
        assertThat(toggle).hasAttribute("aria-label", "Hide items")
        val taj = rows.filter(Locator.FilterOptions().setHasText("Taj Mahal"))
        assertThat(taj).hasCount(1, com.microsoft.playwright.assertions.LocatorAssertions.HasCountOptions().setTimeout(15000.0))
        assertThat(taj).hasAttribute("id", Pattern.compile(".*-published"))
        taj.clickComposeInMainList()
        page.locator("#entity-page").waitFor()
        assertThat(page.locator("#entity-name")).containsText("Taj Mahal")
        page.locator("#entity-mark-visited").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#checkin-sheet").waitFor()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        page.navigate("$webBaseUrl/#/explore/collections")
        val progress = page.locator("#world-set-progress-unesco-sights")
        val progressTimeout = com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(15000.0)
        assertThat(progress).containsText("1 / 250", progressTimeout)
        // The progress is persisted; re-open the collection after a fresh load below.
        // Expansion is local UI state and the remount must not race a conditional toggle.
        page.reload()
        assertThat(progress).containsText("1 / 250", progressTimeout)
        // Reload reapplies the same Collections hash. The persisted progress
        // may mount before the route's delayed anchor scroll has settled.
        waitForCollectionsAnchor(page)
        toggle.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(toggle).hasAttribute("aria-label", "Show items")
        assertThat(pager).hasCount(0)
        assertThat(rows).hasCount(0)
        clickCollapsedWorldIcons(toggle)
        assertThat(toggle).hasAttribute("aria-label", "Hide items")
        assertThat(pager).hasCount(1)
        assertThat(rows).hasCount(30,
            com.microsoft.playwright.assertions.LocatorAssertions.HasCountOptions().setTimeout(15000.0))
        assertThat(taj).hasCount(1)
        assertThat(taj).hasAttribute("id", Pattern.compile(".*-published"))
        taj.scrollComposeIntoView()
        captureEvidence("collections-visited-wide")
        page.setViewportSize(390, 844)
        // Capture the complete visited tile clear of fixed bottom navigation.
        taj.scrollComposeIntoView(bottomInset = 112.0)
        captureEvidence("collections-visited-phone")
    }

    /** The seeded airport sets load asynchronously and move the personal collection form. */
    private fun awaitPersonalCollectionShelf() {
        page.locator("#world-set-countries").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        page.locator("#world-set-airports-crown_jewels").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        assertThat(page.locator("#explore-sets-loading")).hasCount(0)
        assertThat(page.locator("#explore-unesco-loading")).hasCount(0)
    }

    /** The actual Edit pill must be painted at the semantic bounds, not a stale shelf card. */
    private fun hasCollectionEditInk(image: java.awt.image.BufferedImage): Boolean {
        fun matches(rgb: Int, r: Int, g: Int, b: Int) =
            kotlin.math.abs((rgb shr 16 and 255) - r) <= 5 &&
                kotlin.math.abs((rgb shr 8 and 255) - g) <= 5 &&
                kotlin.math.abs((rgb and 255) - b) <= 5
        var fill = 0
        var samples = 0
        var iconInk = 0
        var labelInk = 0
        val iconRows = mutableSetOf<Int>()
        val labelRows = mutableSetOf<Int>()
        // FilledTonalButton uses secondaryContainer #293553 and onSecondaryContainer #DCE4FC.
        // Require the separated pencil and label, not a few light pixels in a shelf card.
        for (y in image.height / 4 until image.height * 3 / 4) {
            for (x in image.width / 8 until image.width * 7 / 8) {
                val rgb = image.getRGB(x, y)
                // Hover state may blend the same ink into the container. Recognize only that bounded blend.
                if ((0..12).any { a -> matches(rgb,
                        41 + (220 - 41) * a / 100, 53 + (228 - 53) * a / 100, 83 + (252 - 83) * a / 100) }) fill++
                if (matches(rgb, 220, 228, 252)) {
                    if (x < image.width * 2 / 5) { iconInk++; iconRows.add(y) }
                    else { labelInk++; labelRows.add(y) }
                }
                samples++
            }
        }
        return samples > 0 && fill * 100 >= samples * 65 &&
            iconInk >= 10 && iconRows.size >= 5 && labelInk >= 10 && labelRows.size >= 5
    }

    private fun clickCollectionEdit(browserBottomInset: Double = 0.0) {
        awaitPersonalCollectionShelf()
        val edit = page.locator("#collection-edit-members")
        fun settle() = edit.scrollComposeInMainList(browserBottomInset = browserBottomInset,
            minimumStableMillis = 350L, minimumTargetHeight = 47.5)
        fun painted() = edit.requireStablePaintedBounds(browserBottomInset = browserBottomInset,
            verticalInset = 0.0, minimumTargetHeight = 47.5, reframeOnShift = true,
            paintReady = ::hasCollectionEditInk)
        settle()
        val initial = requireNotNull(edit.boundingBox())
        val before = javax.imageio.ImageIO.read(page.screenshot(Page.ScreenshotOptions()
            .setClip(initial.x, initial.y, initial.width, initial.height)).inputStream())
        if (!hasCollectionEditInk(before)) {
            edit.advancePaintedList(160.0)
            settle()
        }
        // A physical pointer move can flush a delayed Canvas/semantic reflow. Seat
        // the pointer without clicking and reacquire all painted bounds afterwards.
        // Never retry a click; only repair the pre-click geometry.
        repeat(3) {
            val candidate = painted()
            val x = candidate.x + candidate.width / 2.0
            val y = candidate.y + candidate.height / 2.0
            page.mouse().move(x, y)
            val hovered = painted()
            val hx = hovered.x + hovered.width / 2.0
            val hy = hovered.y + hovered.height / 2.0
            if (kotlin.math.abs(hx - x) < 1.0 && kotlin.math.abs(hy - y) < 1.0) {
                check(edit.isEnabled() && edit.innerText() == "Edit") { "Collection Edit must be both enabled and painted" }
                // A full actual viewport is valuable evidence if geometry still jumps. Recheck
                // the same button in that frame and reread the semantic geometry before input.
                val frame = page.screenshot(Page.ScreenshotOptions()
                    .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS).setTimeout(2500.0))
                val image = javax.imageio.ImageIO.read(frame.inputStream())
                val left = hovered.x.toInt(); val top = hovered.y.toInt()
                val width = hovered.width.toInt(); val height = hovered.height.toInt()
                val evidenceName = if (browserBottomInset > 0) "phone" else "wide"
                java.nio.file.Files.write(artifactsDirectory().resolve(currentTestName)
                    .resolve("collection-edit-before-$evidenceName-$it.png"), frame)
                val latest = edit.boundingBox() ?: return@repeat
                if (left < 0 || top < 0 || left + width > image.width || top + height > image.height ||
                    !hasCollectionEditInk(image.getSubimage(left, top, width, height)) ||
                    kotlin.math.abs(latest.x - hovered.x) >= 1.0 || kotlin.math.abs(latest.y - hovered.y) >= 1.0 ||
                    kotlin.math.abs(latest.width - hovered.width) >= 1.0 || kotlin.math.abs(latest.height - hovered.height) >= 1.0) return@repeat
                // Real physical pointer down/up, without a second implicit move.
                page.mouse().down()
                page.mouse().up()
                return
            }
        }
        error("Collection Edit moved after pointer seating; refusing to click a different painted control")
    }

    /** Confirm exact collection writes using real physical input, not a stale semantic target. */
    private fun createCollectionByClick(): String {
        val response = page.waitForResponse(
            { it.request().method() == "POST" && it.url().endsWith("/api/v1/collections") },
            { page.locator("#collection-create").clickCompose() },
        )
        assertEquals(201, response.status(), "Creating the collection must succeed")
        return JsonParser.parseString(response.text()).asJsonObject.get("id").asString
    }

    private fun addCollectionMember(collectionId: String, name: String, id: String) {
        page.fillCompose("Add a place", name)
        val option = page.locator("#collection-add-$id")
        assertThat(option).containsText(name)
        // The semantic rectangle can stay on the wrong rarity shelf even after
        // it settles. The route-bound real layout identifies the exact option;
        // the full CSS viewport must also prove its painted search field and label.
        val search = page.locator("#collection-place-search")
        val list = page.locator("#main-scroll-list")
        val optionTag = "collection-add-$id"
        fun actualBox(tag: String): PaintBounds? {
            val values = (page.evaluate("""tag => {
                const value = window.__tripventoryCollectionActionLayout?.[tag];
                return location.hash === '#/explore/collections' && value?.route === location.hash ? value.rect : null;
            }""", tag) as? List<*>)?.map { (it as Number).toDouble() } ?: return null
            if (values.size != 4 || values.any { !it.isFinite() } || values[2] <= 0 || values[3] <= 0) return null
            return PaintBounds(values[0], values[1], values[2], values[3])
        }
        fun same(a: PaintBounds, b: PaintBounds): Boolean =
            listOf(a.x - b.x, a.y - b.y, a.width - b.width, a.height - b.height).all { kotlin.math.abs(it) < 1.0 }
        data class PairBounds(val field: PaintBounds, val target: PaintBounds)
        fun measuredPair(): PairBounds? {
            val field = actualBox("collection-place-search") ?: return null
            val target = actualBox(optionTag) ?: return null
            val pane = list.boundingBox() ?: return null
            val viewport = requireNotNull(page.viewportSize())
            fun inside(box: PaintBounds) = box.x >= maxOf(0.0, pane.x) && box.y >= maxOf(0.0, pane.y) &&
                box.x + box.width <= minOf(viewport.width.toDouble(), pane.x + pane.width) &&
                box.y + box.height <= minOf(viewport.height.toDouble() - 8.0, pane.y + pane.height)
            if (!inside(field) || !inside(target)) return null
            // Complete, adjacent field and first option, never a clipped
            // unrelated primary-colour row or a mere text bounding rectangle.
            if (field.width < target.width * 2 || kotlin.math.abs(field.x - target.x) > 24 ||
                target.y < field.y + field.height - 2 || target.y - field.y - field.height > 64) return null
            return PairBounds(field, target)
        }
        fun frame() = page.screenshot(Page.ScreenshotOptions()
            .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS).setTimeout(2500.0))
        fun matchesFrame(frame: ByteArray, pair: PairBounds): Boolean {
            val image = javax.imageio.ImageIO.read(frame.inputStream()) ?: return false
            fun crop(box: PaintBounds) = completeCssViewportCrop(image, box.x, box.y, box.width, box.height)
            val field = crop(pair.field) ?: return false
            val button = crop(pair.target) ?: return false
            return CollectionActionPaintWitness.hasField(field) && CollectionActionPaintWitness.hasOption(button)
        }
        fun clickVerifiedOption() {
            val deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos()
            repeat(8) {
                check(System.nanoTime() < deadline) { "Collection add layout did not settle within the input budget" }
                val candidate = measuredPair()
                if (candidate != null && matchesFrame(frame(), candidate)) {
                    val x = candidate.target.x + candidate.target.width / 2
                    val y = candidate.target.y + candidate.target.height / 2
                    page.mouse().move(x, y)
                    check(search.isEnabled() && option.isEnabled() && option.innerText().contains(name))
                    val hovered = measuredPair()
                    if (hovered != null && same(candidate.target, hovered.target) && same(candidate.field, hovered.field) &&
                        kotlin.math.abs(hovered.target.x + hovered.target.width / 2 - x) < 1.0 &&
                        kotlin.math.abs(hovered.target.y + hovered.target.height / 2 - y) < 1.0) {
                        // The final full-viewport witness is the last browser call
                        // before the one physical action. Do not perform artifact I/O
                        // or another browser RPC between this paint and pointer down.
                        val finalFrame = frame()
                        if (matchesFrame(finalFrame, hovered) && System.nanoTime() < deadline) {
                            try {
                                page.mouse().down()
                                page.mouse().up()
                            } finally {
                                bestEffortCapture {
                                    java.nio.file.Files.write(artifactsDirectory().resolve(currentTestName)
                                        .resolve("collection-add-before-$id.png"), finalFrame)
                                }
                            }
                            return
                        }
                    }
                }
                val pane = requireNotNull(list.boundingBox())
                val before = frame()
                page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2)
                val real = actualBox(optionTag)
                val top = maxOf(0.0, pane.y)
                val bottom = minOf(requireNotNull(page.viewportSize()).height.toDouble(), pane.y + pane.height)
                val delta = real?.let { ((it.y + it.height / 2) - (top + bottom) / 2).coerceIn(-pane.height * 0.5, pane.height * 0.5) }
                    ?: pane.height * 0.3
                page.mouse().wheel(0.0, if (kotlin.math.abs(delta) >= 20.0) delta else 120.0)
                val remainingMs = (deadline - System.nanoTime()) / 1_000_000.0
                check(remainingMs > 0) { "Collection add layout did not settle within the input budget" }
                page.waitForCondition({ !page.screenshot(Page.ScreenshotOptions().setTimeout(minOf(2500.0, remainingMs))).contentEquals(before) },
                    Page.WaitForConditionOptions().setTimeout(remainingMs))
            }
            error("Collection add paints neither the searched field nor its exact adjacent option; refusing input")
        }
        // Subscribe before re-framing; the response timeout starts only after
        // the sole verified real click. It must write the exact catalogue ID.
        fun matchesWrite(request: com.microsoft.playwright.Request): Boolean =
            request.method() == "PUT" && request.url().endsWith("/api/v1/collections/$collectionId/members/$id")
        val requests = mutableListOf<com.microsoft.playwright.Request>()
        val responses = mutableListOf<com.microsoft.playwright.Response>()
        val requestListener = java.util.function.Consumer<com.microsoft.playwright.Request> { request ->
            if (matchesWrite(request)) requests.add(request)
        }
        val responseListener = java.util.function.Consumer<com.microsoft.playwright.Response> { response ->
            if (matchesWrite(response.request())) responses.add(response)
        }
        page.onRequest(requestListener)
        page.onResponse(responseListener)
        try {
            clickVerifiedOption()
            page.waitForCondition { responses.isNotEmpty() }
            val response = checkNotNull(responses.firstOrNull())
            assertEquals(204, response.status(), "Adding the exact catalogue member must succeed")
            option.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            val member = page.locator("[id=collection-member-row-$id], [id=collection-member-row-$id-published]")
            assertThat(member).hasCount(1)
            assertThat(member).containsText(name)
            assertEquals(1, requests.size, "One physical collection action must issue exactly one PUT")
            assertEquals(1, responses.size, "One successful PUT must confirm the exact member")
        } finally {
            page.offRequest(requestListener)
            page.offResponse(responseListener)
        }
    }

    @Test
    @Tag("smoke")
    fun `personal collection only exposes removal in edit mode`() = withFailureArtifact {
        openCollectionDeepLink()
        // Wait for the loaded catalogue and featured set before interacting with the canvas.
        page.locator("#world-set-toggle-unesco-heritage").waitFor()
        page.locator("#collection-select-WORLD_NATIONAL_PARKS").waitFor()
        awaitPersonalCollectionShelf()
        val newCollection = page.locator("#collection-new-toggle")
        newCollection.scrollComposeInMainList(minimumStableMillis = 350L)
        // Catalogue shelves can still grow above the control. Require stable
        // painted bounds and reframe before the single physical click.
        newCollection.clickPaintedControl("main-scroll-list", reframeOnShift = true)
        page.locator("#collection-name").waitFor()
        page.fillCompose("New collection", "Collection UI regression")
        val collectionId = createCollectionByClick()
        assertThat(page.locator("#collection-place-search")).isEnabled()
        addCollectionMember(collectionId, "Tower of London", "f768670e-331c-6173-191a-88ccdba683b6")
        val rows = page.locator("[id^=collection-member-row-]")
        assertThat(rows).hasCount(1)
        val removes = page.locator("[id^=collection-remove-]")
        assertThat(removes).hasCount(0)
        clickCollectionEdit()
        assertThat(removes).hasCount(1)
        assertThat(page.locator("#collection-edit-members")).containsText("Done")
        removes.first().scrollComposeIntoView()
        captureEvidence("collections-personal-edit-wide")
        page.setViewportSize(390, 844)
        // Enter edit mode again from a fresh phone layout. Resizing a deeply scrolled
        // desktop hub can leave the Compose canvas and semantic overlay on different frames.
        page.reload()
        assertThat(page.locator("#collection-picker")).containsText("Collection UI regression")
        assertThat(rows).hasCount(1)
        assertThat(removes).hasCount(0)
        // Browser coordinates alone are insufficient after a resize/reload: the
        // main scroll viewport starts below fixed chrome. Use the actual list bounds.
        clickCollectionEdit(browserBottomInset = 112.0)
        assertThat(removes).hasCount(1)
        assertThat(page.locator("#collection-edit-members")).containsText("Done")
        // Keep both the evidence and pointer target above fixed bottom navigation.
        removes.first().scrollComposeIntoView(bottomInset = 112.0)
        captureEvidence("collections-personal-edit-phone")
        val removed = page.waitForResponse(
            { it.url().contains("/api/v1/collections/") && it.url().contains("/members/") &&
                it.request().method() == "DELETE" },
            { removes.first().clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L) }
        )
        assertTrue(removed.ok(), "Removing the member must succeed on the server")
        assertThat(rows).hasCount(0)
        assertTrue(page.url().endsWith("#/explore/collections"), "Removing a member must not navigate away")
        val membersAfterReload = page.waitForResponse(
            { it.url().contains("/api/v1/collections/") && it.url().contains("/members?") &&
                it.url().contains("filter=ALL") && it.request().method() == "GET" },
            { page.reload() }
        )
        assertTrue(membersAfterReload.ok())
        assertTrue(Regex("\"items\"\\s*:\\s*\\[\\s*]").containsMatchIn(membersAfterReload.text()))
        page.locator("#collection-place-search").waitFor()
        assertThat(rows).hasCount(0)
    }

    /** The semantic mirror can report the old collection row after a shelf expands. The renderer's
     * local-only measured coordinates identify this exact pill; the screenshot proves it is painted. */
    private fun clickTimingPill(target: Locator, bottomInset: Double, requireHorizontalScroll: Boolean = false) {
        val tag = requireNotNull(target.getAttribute("id"))
        val list = page.locator("#main-scroll-list")
        val viewport = requireNotNull(page.viewportSize())
        fun frame(id: String): PaintBounds? {
            val values = (page.evaluate("""id => {
                const value = window.__tripventoryCollectionActionLayout?.[id];
                return location.hash === '#/explore/collections' && value?.route === location.hash ? value.rect : null;
            }""", id) as? List<*>)?.map { (it as Number).toDouble() } ?: return null
            if (values.size != 4 || values.any { !it.isFinite() } || values[2] <= 0 || values[3] <= 0) return null
            return PaintBounds(values[0], values[1], values[2], values[3])
        }
        fun inside(a: PaintBounds, b: PaintBounds) = a.x >= b.x - 1 && a.y >= b.y - 1 &&
            a.x + a.width <= b.x + b.width + 1 && a.y + a.height <= b.y + b.height + 1
        fun same(a: PaintBounds, b: PaintBounds) = listOf(a.x-b.x, a.y-b.y, a.width-b.width, a.height-b.height)
            .all { kotlin.math.abs(it) < 1.0 }
        fun painted(candidate: PaintBounds): Boolean {
            val image = javax.imageio.ImageIO.read(page.screenshot(Page.ScreenshotOptions()
                .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS).setTimeout(2500.0)).inputStream()) ?: return false
            val x = candidate.x.toInt(); val y = candidate.y.toInt(); val w = candidate.width.toInt(); val h = candidate.height.toInt()
            if (x < 0 || y < 0 || w < 46 || h < 46 || x+w > image.width || y+h > image.height) return false
            val selected = target.getAttribute("aria-selected") == "true"
            val fill = if (selected) 0x343F5F else 0x171E2D // source: ChoicePill / TripventoryDarkColors
            fun near(rgb: Int, expected: Int, tolerance: Int) = listOf(0,8,16).all { shift ->
                kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= tolerance
            }
            var background = 0; var ink = 0; var count = 0
            for (yy in h/4 until h*3/4) for (xx in w/8 until w*7/8) {
                val rgb = image.getRGB(x+xx,y+yy)
                if (near(rgb, fill, 24)) background++
                if (near(rgb, if (selected) 0xE8EBF5 else 0xC2C9DA, 32)) ink++
                count++
            }
            return count > 0 && background * 100 >= count * 30 && ink >= 8
        }
        fun admitted(): PaintBounds? {
            val b = frame(tag) ?: return null
            val strip = frame("collection-timing-strip") ?: return null
            val pane = list.boundingBox() ?: return null
            val top = maxOf(0.0, pane.y); val bottom = minOf(viewport.height - bottomInset, pane.y + pane.height)
            if (b.width < 47.0 || b.height < 47.0 || b.y < top || b.y + b.height > bottom || b.x < pane.x || b.x+b.width > minOf(viewport.width.toDouble(), pane.x+pane.width) || !inside(b,strip)) return null
            if (!tag.endsWith("-all") && !inside(b, frame("collection-timing-months") ?: return null)) return null
            if (!target.isEnabled() || !painted(b)) return null
            return frame(tag)?.takeIf { same(b,it) }
        }
        val deadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos()
        var scrolledHorizontally = false
        repeat(10) {
            if (System.nanoTime() >= deadline) error("Seasonal pill $tag did not settle")
            val candidate = admitted()
            if (candidate != null) {
                val x = candidate.x+candidate.width/2; val y = candidate.y+candidate.height/2
                page.mouse().move(x,y)
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val hovered = admitted()
                if (System.nanoTime() < deadline && hovered != null && same(candidate, hovered)) {
                    check(!requireHorizontalScroll || scrolledHorizontally) { "Expected the narrow rail to require horizontal input for $tag" }
                    page.mouse().down(); page.mouse().up()
                    return
                }
            }
            val pane = requireNotNull(list.boundingBox())
            val top = maxOf(0.0,pane.y); val bottom = minOf(viewport.height-bottomInset,pane.y+pane.height)
            val actual = frame(tag)
            val rail = if (tag.endsWith("-all")) null else frame("collection-timing-months")
            val before = page.screenshot(Page.ScreenshotOptions().setTimeout(2500.0))
            val delta = actual?.let { ((it.y+it.height/2)-(top+bottom)/2).coerceIn(-pane.height*0.55,pane.height*0.55) } ?: pane.height*0.3
            val horizontal = if (actual != null && rail != null && actual.y >= top && actual.y+actual.height <= bottom &&
                (actual.x < rail.x || actual.x+actual.width > rail.x+rail.width))
                ((actual.x+actual.width/2)-(rail.x+rail.width/2)).coerceIn(-rail.width,rail.width) else 0.0
            if (kotlin.math.abs(horizontal) >= 1.0 && rail != null) {
                // The rail itself is measured by Compose, including its clipping bounds; no stale DOM wheel target.
                val beforeRelativeX = checkNotNull(actual).x - rail.x
                page.mouse().move(rail.x+rail.width/2,rail.y+rail.height/2)
                page.mouse().wheel(horizontal,0.0)
                val remaining = (deadline-System.nanoTime())/1_000_000.0
                check(remaining>0)
                page.waitForCondition({
                    val shifted = frame(tag) ?: return@waitForCondition false
                    val currentRail = frame("collection-timing-months") ?: return@waitForCondition false
                    val movement = beforeRelativeX - (shifted.x-currentRail.x)
                    kotlin.math.abs(movement) >= 1.0 && movement * horizontal > 0.0
                }, Page.WaitForConditionOptions().setTimeout(remaining))
                // Count a horizontal gesture only after measured relative motion, not any changed image.
                scrolledHorizontally = true
            } else if (kotlin.math.abs(delta) >= 20.0) {
                page.mouse().move(pane.x+12,(top+bottom)/2)
                page.mouse().wheel(0.0,delta)
            } else {
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                return@repeat
            }
            val remaining = (deadline-System.nanoTime())/1_000_000.0
            check(remaining>0)
            page.waitForCondition({ !page.screenshot(Page.ScreenshotOptions().setTimeout(minOf(2500.0,remaining))).contentEquals(before) },
                Page.WaitForConditionOptions().setTimeout(remaining))
        }
        error("Seasonal pill $tag was not proven painted in its measured row; refusing input")
    }

    @Test
    @Tag("smoke")
    fun `collection seasonal timing updates from real selected months and fits phone navigation`() = withFailureArtifact {
        openCollectionDeepLink()
        page.locator("#world-set-toggle-unesco-heritage").waitFor()
        page.locator("#collection-select-WORLD_NATIONAL_PARKS").waitFor()
        awaitPersonalCollectionShelf()
        val newCollection = page.locator("#collection-new-toggle")
        newCollection.scrollComposeInMainList(minimumStableMillis = 350L)
        // Catalogue shelves can still grow above the control. Require stable
        // painted bounds and reframe before the single physical click.
        newCollection.clickPaintedControl("main-scroll-list", reframeOnShift = true)
        page.locator("#collection-name").waitFor()
        page.fillCompose("New collection", "Spring city landmarks")
        fun isInitialMemberPage(response: com.microsoft.playwright.Response): Boolean =
            response.request().method() == "GET" &&
                java.net.URI.create(response.url()).rawQuery?.split('&')?.sorted() == listOf("filter=ALL", "limit=30")
        // Register before Create: the genuine first member read can complete immediately after POST.
        val initialReads = mutableListOf<com.microsoft.playwright.Response>()
        val initialListener = java.util.function.Consumer<com.microsoft.playwright.Response> { response ->
            if (isInitialMemberPage(response) &&
                java.net.URI.create(response.url()).path.matches(Regex("/api/v1/collections/[0-9a-f-]+/members"))) {
                initialReads += response
            }
        }
        page.onResponse(initialListener)
        val created = page.waitForResponse({ response ->
            response.request().method() == "POST" && java.net.URI.create(response.url()).path == "/api/v1/collections"
        }) { page.locator("#collection-create").clickCompose() }
        assertEquals(201, created.status())
        val collectionId = java.util.UUID.fromString(JsonParser.parseString(created.text()).asJsonObject.get("id").asString).toString()
        val membersPath = "/api/v1/collections/$collectionId/members"
        page.waitForCondition { initialReads.any { java.net.URI.create(it.url()).path == membersPath } }
        page.offResponse(initialListener)
        val emptyPage = initialReads.first { java.net.URI.create(it.url()).path == membersPath }
        assertEquals(200, emptyPage.status())
        assertEquals(0, JsonParser.parseString(emptyPage.text()).asJsonObject.getAsJsonArray("items").size())
        assertThat(page.locator("#collection-picker")).containsText("Spring city landmarks")
        val search = page.locator("#collection-place-search")
        assertThat(search).isEnabled()
        val rows = page.locator("[id^=collection-member-row-]")
        val places = listOf(
            "Colosseum" to "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c",
            "Eiffel Tower" to "e2a21283-f9b7-26e7-864c-b426d39a2a7e",
        )
        places.forEachIndexed { index, (name, id) ->
            page.fillCompose("Add a place", name)
            val option = page.locator("#collection-add-$id")
            assertThat(option).containsText(name)
            option.scrollComposeInMainList(minimumStableMillis = 350L, gutterOnly = true)
            // Stable mirror coordinates can point at an entirely different painted row.
            // Reframe the fixed public option using the actual Compose layout witness.
            val memberPage = page.waitForResponse({ response ->
                isInitialMemberPage(response) && java.net.URI.create(response.url()).path == membersPath
            }) {
                val write = page.waitForResponse({ response ->
                    response.request().method() == "PUT" && java.net.URI.create(response.url()).path == "$membersPath/$id"
                }) {
                    option.clickPaintedControl("main-scroll-list", reframeMainList = true, seasonalOptionLayoutWitness = true)
                }
                assertEquals(204, write.status())
            }
            assertEquals(200, memberPage.status())
            val items = JsonParser.parseString(memberPage.text()).asJsonObject.getAsJsonArray("items")
            assertEquals(index + 1, items.size())
            assertEquals(places.take(index + 1).map { it.second }.toSet(),
                items.map { it.asJsonObject.get("geoEntityId").asString }.toSet())
            option.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            assertThat(rows).hasCount(index + 1)
            assertThat(page.locator("#collection-member-row-$id, #collection-member-row-$id-published")).hasCount(1)
            assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
            page.waitForCondition { page.evaluate("(id) => !window.__tripventorySeasonalCollectionOptionLayout?.[id]", id) == true }
        }
        val strip = page.locator("#collection-timing-strip")
        val overlap = page.locator("#collection-timing-overlap")
        val peak = page.locator("#collection-timing-peak")
        val avoid = page.locator("#collection-timing-avoid")
        val all = page.locator("#collection-timing-month-all")
        val april = page.locator("#collection-timing-month-4")
        strip.waitFor()
        assertThat(strip).isVisible()
        assertThat(overlap).containsText("Best overlapping months")
        // The rail was at the very bottom of the canvas during the failed capture.
        // Frame it with clearance before sending a single physical click to each pill.
        // The exact selected-month, result-content and keyboard assertions remain unchanged.
        clickTimingPill(all, 160.0)
        assertThat(all).hasAttribute("aria-selected", "true")
        assertThat(peak).hasCount(0)
        assertThat(avoid).hasCount(0)
        clickTimingPill(april, 160.0)
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(peak).containsText("Colosseum")
        assertThat(peak).containsText("Eiffel Tower")
        assertThat(avoid).hasCount(0)
        // The clipped indication must keep actual canvas keyboard focus after activation.
        // May and June are adjacent to April on the fully visible desktop rail.
        page.keyboard().press("Tab")
        page.keyboard().press("Enter")
        val may = page.locator("#collection-timing-month-5")
        assertThat(may).hasAttribute("aria-selected", "true")
        // The selection recomposes the advice and Compose accessibility tree.
        // Settle the actual selected control before moving keyboard focus again.
        may.scrollComposeInMainList(browserBottomInset = 160.0, minimumStableMillis = 350L)
        page.keyboard().press("Tab")
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        page.keyboard().press("Space")
        assertThat(page.locator("#collection-timing-month-6")).hasAttribute("aria-selected", "true")
        clickTimingPill(april, 16.0)
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(peak).containsText("Colosseum")
        assertThat(peak).containsText("Eiffel Tower")
        strip.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("collection-seasonal-timing-wide", stable = true)

        // A fresh phone layout avoids stale desktop accessibility coordinates.
        page.setViewportSize(390, 844)
        page.reload()
        assertThat(page.locator("#collection-picker")).containsText("Spring city landmarks")
        assertThat(rows).hasCount(2)
        strip.waitFor()
        assertThat(strip).isVisible()
        val nav = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val bottomInset = requireNotNull(page.viewportSize()).height - nav.y + 8.0
        clickTimingPill(all, bottomInset)
        assertThat(all).hasAttribute("aria-selected", "true")
        assertThat(peak).hasCount(0)
        assertThat(avoid).hasCount(0)

        // July lies outside the initial phone-width horizontal month list. Scroll
        // the actual row and tap its real canvas coordinate, not a DOM override.
        val july = page.locator("#collection-timing-month-7")
        // The helper uses actual measured rail and pill rectangles for its horizontal wheel and one click.
        clickTimingPill(july, bottomInset, requireHorizontalScroll = true)
        assertThat(july).hasAttribute("aria-selected", "true")
        assertThat(avoid).containsText("Colosseum")
        assertThat(avoid).not().containsText("Eiffel Tower")
        assertThat(peak).hasCount(0)
        assertThat(overlap).containsText("Best overlapping months")
        strip.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        val warning = checkNotNull(avoid.boundingBox())
        val navigation = checkNotNull(page.locator("#navigation-explore").boundingBox())
        assertTrue(warning.y >= 0.0 && warning.y + warning.height <= navigation.y - 8.0,
            "The confirmed seasonal warning must be entirely above phone navigation")
        captureEvidence("collection-seasonal-timing-phone", stable = true)
        assertThat(rows).hasCount(2)
    }

    @Test
    @Tag("smoke")
    fun `UNESCO category progress opens the matching Explore filter and captures responsive UI`() = withFailureArtifact {
        openCollectionDeepLink()
        val mixed = page.locator("#unesco-filter-mixed")
        val toggle = page.locator("#world-set-toggle-unesco-heritage")
        toggle.waitFor()
        assertThat(mixed).hasCount(0)
        val card = page.locator("#world-set-unesco-heritage")
        fun expandCategory() {
            toggle.scrollComposeInMainList(minimumStableMillis = 350L)
            assertThat(toggle).hasAttribute("aria-label", "Show items")
            // A generic painted rectangle is not a disclosure witness. Require
            // the actual downward chevron, then let pointer entry settle before
            // one physical press. The failing trace used an instantaneous click
            // at the correct final (painted) coordinates without pointer seating.
            val target = toggle.seatPaintedControl { image ->
                val w = image.width
                val h = image.height
                val ink = buildList {
                    for (y in h * 3 / 10 until h * 7 / 10) for (x in w * 3 / 10 until w * 7 / 10) {
                        val rgb = image.getRGB(x, y)
                        if (minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145) {
                            add(x to y)
                        }
                    }
                }
                if (ink.size < maxOf(10, w * h / 150)) false else {
                    val top = ink.minOf { it.second }
                    val bottom = ink.maxOf { it.second }
                    val middle = (top + bottom) / 2
                    fun span(points: List<Pair<Int, Int>>) =
                        if (points.isEmpty()) 0 else points.maxOf { it.first } - points.minOf { it.first } + 1
                    val across = span(ink)
                    across in maxOf(5, w / 8)..w / 2 &&
                        bottom - top + 1 in maxOf(3, h / 12)..h / 3 &&
                        span(ink.filter { it.second <= middle }) >=
                        span(ink.filter { it.second > middle }) + maxOf(2, w / 20)
                }
            }
            assertThat(toggle).hasAttribute("aria-label", "Show items")
            // 100ms is the physical press duration, not an application-state wait.
            page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0,
                com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
            // One explicit click must actually change the disclosure state;
            // never retry the click or infer expansion from a later filter.
            assertThat(toggle).hasAttribute("aria-label", "Hide items")
            mixed.waitFor()
        }
        if (evidenceRequested("unesco-summary-wide")) {
            card.scrollComposeIntoView()
            captureEvidence("unesco-summary-wide")
        }
        if (evidenceRequested("unesco-summary-phone") || evidenceRequested("unesco-expanded-phone")) {
            val wide = checkNotNull(page.viewportSize())
            page.setViewportSize(390, 844)
            card.scrollComposeIntoView(bottomInset = 160.0)
            captureEvidence("unesco-summary-phone")
            expandCategory()
            mixed.scrollComposeIntoView(bottomInset = 160.0)
            captureEvidence("unesco-expanded-phone")
            page.setViewportSize(wide.width, wide.height)
        } else {
            expandCategory()
        }
        mixed.waitFor()
        mixed.scrollComposeIntoView()
        captureEvidence("unesco-collection-desktop")
        mixed.clickComposeInMainList()
        page.locator("#unesco-filter-mixed[aria-selected=true]").waitFor()
        page.locator("#unesco-browse-explore").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore") }
        val mixedChip = page.locator("#unesco-kind-mixed")
        mixedChip.waitFor()
        val mapPane = page.locator("#explore-sight-map")
        val listPane = page.locator("#explore-place-list")
        mapPane.waitFor()
        listPane.waitFor()
        page.waitForCondition {
            val mapBox = mapPane.boundingBox()
            val listBox = listPane.boundingBox()
            mapBox != null && listBox != null && listBox.x > mapBox.x
        }
        val resultRows = page.locator("[id^=explore-result-]")
        page.waitForCondition { resultRows.count() >= 2 }
        val firstResult = resultRows.first()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        mixedChip.scrollComposeIntoView()
        captureEvidence("unesco-filtered-desktop")

        page.setViewportSize(390, 844)
        mixedChip.scrollComposeIntoView()
        page.waitForCondition {
            val mapBox = mapPane.boundingBox()
            val listBox = listPane.boundingBox()
            mapBox != null && listBox != null && listBox.y > mapBox.y
        }
        assertThat(firstResult).containsText("UNESCO · Mixed")
        val searchBox = checkNotNull(page.locator("#explore-omni-search").boundingBox())
        for (lens in listOf("around", "surprise")) {
            val control = page.locator("#explore-lens-$lens")
            assertThat(control).isVisible()
            val bounds = checkNotNull(control.boundingBox())
            assertTrue(
                bounds.width >= 48.0 && bounds.height >= 48.0 &&
                    searchBox.y + searchBox.height / 2 in bounds.y..(bounds.y + bounds.height),
                "Mobile lens $lens must stay on the search row with a 48 px touch target"
            )
        }
        val listBox = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        val firstBox = checkNotNull(firstResult.boundingBox())
        assertTrue(
            firstBox.y >= listBox.y - 1.0 && firstBox.y + firstBox.height <= listBox.y + listBox.height + 1.0,
            "First UNESCO filtered result must fit unclipped above mobile bottom navigation: first=$firstBox, list=$listBox"
        )
        captureEvidence("unesco-filtered-mobile-dark")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)

        page.locator("#unesco-kind-clear").clickCompose()
        page.locator("#unesco-kind-clear").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN)
        )

        page.locator("#explore-filter-toggle").clickComposeInMainList()
        val dreamMap = page.locator("#explore-dream-map-toggle")
        assertThat(dreamMap).hasAccessibleName("Dream Map")
        assertTrue(checkNotNull(dreamMap.boundingBox()).width >= 48.0)
        dreamMap.clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-dream-map-list")).isVisible()
        captureEvidence("explore-dream-map-phone")
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        dreamMap.clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-dream-map-list")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `Surprise Me keeps the country facet and avoids repeating without logging a visit`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-place-list [id^='explore-result-']").first().waitFor()
        val filters = page.locator("#explore-filter-toggle")
        filters.clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        page.fillCompose("Find an option", "France", testTagOverride = "explore-facet-search")
        page.locator("#explore-filter-country-FRA").clickComposeInMainList()
        page.locator("#explore-facet-done").clickComposeInMainList()
        assertThat(page.locator("#explore-compact-filter-summary")).containsText("France")
        filters.clickComposeInMainList()
        assertThat(page.locator("#explore-filter-bar")).isHidden()

        var mutationRequests = 0
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().endsWith("/api/v1/sync/mutations")) mutationRequests++
        }
        val surprise = page.locator("#explore-lens-surprise")
        val preview = page.locator("[id^='explore-marker-preview-']")
        val french = Pattern.compile("(^| · )(France|FRA)( · |$)")
        assertThat(surprise).isEnabled()
        surprise.clickComposeInMainList()
        assertThat(preview).hasCount(1)
        assertThat(preview.getByText(french)).isVisible()
        val firstPreview = checkNotNull(preview.getAttribute("id"))

        surprise.clickComposeInMainList()
        assertThat(page.locator("[id='$firstPreview']")).isHidden()
        assertThat(preview).hasCount(1)
        assertThat(preview.getByText(french)).isVisible()
        val secondId = checkNotNull(preview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertThat(page.locator("#checkin-sheet")).isHidden()
        val detail = preview.locator("#explore-preview-open-$secondId")
        captureEvidence("explore-surprise-country-wide")
        detail.clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore/$secondId") }
        assertThat(page.locator("#entity-no-visits")).isVisible()
        assertTrue(mutationRequests == 0, "Surprise must only select and centre a place, not persist a mutation")
    }

    @Test
    @Tag("smoke")
    fun `Wonder Density and airport context stay separate from attraction counts`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-place-list [id^='explore-result-']").first().waitFor()
        val counter = page.locator("#explore-counter-line")
        // Visited state alone is not authoritative: supplemental editorial places may still arrive.
        // Wait for the actual rendered count with both catalogue sources and personal state ready.
        // The count and ordered IDs below must remain equal across both real layer toggles.
        assertThat(page.locator("#explore-counter-complete")).isVisible()
        assertThat(counter).containsText("Visited ")
        val before = counter.textContent()
        // A virtualized LazyColumn may mount a different number of prefetch rows.
        // Check a fixed visible prefix with the actual Compose accessibility root;
        // document.getElementById cannot find semantics inside its shadow root.
        // The ViewModel test verifies the entire logical result independently.
        fun settledDesktopResultIdentities(): List<String> {
            var snapshot = emptyList<String>()
            var unchangedSince = 0L
            page.waitForCondition {
                val rows = (page.locator("#explore-place-list [id^='explore-result-']")
                    .evaluateAll("""rows => {
                        const first = rows.slice(0, 3);
                        const list = first[0]?.closest('[id="explore-place-list"]');
                        if (!list || first.length !== 3) return [];
                        const clip = list.getBoundingClientRect();
                        const fits = first.every(row => {
                            const b = row.getBoundingClientRect();
                            return b.width > 0 && b.height > 0 &&
                                b.left >= Math.max(0, clip.left) - 1 &&
                                b.right <= Math.min(innerWidth, clip.right) + 1 &&
                                b.top >= Math.max(0, clip.top) - 1 &&
                                b.bottom <= Math.min(innerHeight, clip.bottom) + 1;
                        });
                        return fits ? first.map(row => row.id) : [];
                    }""".trimIndent()) as List<*>).map {
                    (it as String).replace(Regex("-art-ready-(ghost|want|inked|go_again)$"), "")
                }
                if (rows.size != 3 || rows.toSet().size != 3) {
                    snapshot = emptyList()
                    unchangedSince = 0L
                    false
                } else {
                    if (rows != snapshot) {
                        snapshot = rows
                        unchangedSince = System.nanoTime()
                    }
                    System.nanoTime() - unchangedSince >= 350_000_000L
                }
            }
            return snapshot
        }
        val rowsBefore = settledDesktopResultIdentities()
        assertEquals(3, rowsBefore.size)
        assertEquals(rowsBefore.size, rowsBefore.toSet().size)
        val pins = page.locator("[id^='explore-map-node-'], [id^='explore-map-art-'], [id^='explore-map-cluster-art-'], [id^='explore-map-overlap-art-']")
        pins.first().waitFor()
        val density = page.locator("#explore-layer-density")
        density.clickComposeInMainList()
        assertThat(pins).hasCount(0)
        assertThat(page.locator("#explore-density-layer")).isVisible()
        assertThat(page.locator("#explore-density-layer"))
            .hasAccessibleName(Pattern.compile("Wonder density · zoom \\d+", Pattern.CASE_INSENSITIVE))
        assertThat(
            page.locator("#explore-density-layer")
                .getByText(Pattern.compile("\\d+ places · .+/1,000 km²"))
                .first(),
        ).isVisible()

        val airports = page.locator("#explore-layer-airports")
        airports.clickComposeInMainList()
        page.locator("#explore-airport-layer").waitFor()
        page.waitForCondition { Regex("·\\s*[1-9][0-9,]*").containsMatchIn(airports.textContent().orEmpty()) }
        assertThat(page.locator("#explore-airport-layer"))
            .hasAccessibleName(Pattern.compile("Commercial airport context \\([1-9][0-9,]*\\)", Pattern.CASE_INSENSITIVE))
        assertEquals(before, counter.textContent())
        assertEquals(rowsBefore, settledDesktopResultIdentities())
        assertThat(page.locator("#explore-density-show-pins")).isVisible()
        page.locator("#explore-density-show-pins").clickCompose()
        assertThat(page.locator("#explore-density-layer")).isHidden()
        pins.first().waitFor()
        assertEquals(before, counter.textContent())
        assertEquals(rowsBefore, settledDesktopResultIdentities())
        density.clickComposeInMainList()
        assertThat(page.locator("#explore-density-layer")).isVisible()
        captureEvidence("explore-density-airports-wide")

        page.setViewportSize(390, 844)
        val phoneToolbar = page.locator("#explore-phone-toolbar")
        // On resize Compose can briefly expose both accessibility roots. Wait
        // for exactly one real toolbar rather than selecting a duplicate.
        assertThat(phoneToolbar).hasCount(1)
        assertThat(phoneToolbar).isVisible()
        val filterToggle = page.locator("#explore-filter-toggle")
        assertThat(filterToggle).hasCount(1)
        assertThat(filterToggle).hasAccessibleName("Filters · 2")
        // Compact phone chrome intentionally folds the layer chips into the filter
        // controls. Open that real control instead of searching for hidden desktop nodes.
        assertThat(density).isHidden()
        assertThat(airports).isHidden()
        filterToggle.clickComposeInMainList()
        page.locator("#explore-phone-filter-sheet-controls").waitFor()
        fun controlsFramed(): Boolean {
            if (density.count() == 0 || airports.count() == 0) return false
            val densityBox = density.boundingBox() ?: return false
            val airportBox = airports.boundingBox() ?: return false
            return listOf(densityBox, airportBox).all {
                it.x >= 0.0 && it.y >= 0.0 && it.width > 0.0 && it.height > 0.0 &&
                    it.x + it.width <= 390.0 && it.y + it.height <= 780.0
            }
        }
        page.waitForCondition { controlsFramed() }
        assertThat(density).hasAttribute("aria-selected", "true")
        assertThat(airports).hasAttribute("aria-selected", "true")
        // Re-enable both using genuine phone interactions. The filter panel changes
        // map bounds itself, so compare list/count only within a settled panel state.
        fun settledPhoneResults(): Pair<String?, List<String>> {
            val map = page.locator("#explore-sight-map")
            var snapshot: Triple<String?, List<String>, Pair<Double, Double>>? = null
            var unchangedSince = 0L
            page.waitForCondition {
                // Phone controls can cover most of the list. Sample the first mounted
                // canonical identity synchronously; the complete logical result is
                // asserted in ExploreViewModelTest, not by a variable prefetch count.
                val rows = (page.locator("#explore-place-list [id^='explore-result-']")
                    .evaluateAll("rows => rows.slice(0, 1).map(row => row.id)") as List<*>).map {
                    (it as String).replace(Regex("-art-ready-(ghost|want|inked|go_again)$"), "")
                }
                val box = if (map.count() > 0) map.boundingBox() else null
                if (rows.size != 1 || box == null) {
                    snapshot = null
                    unchangedSince = 0L
                    false
                } else {
                    val current = Triple(counter.textContent(), rows, box.width to box.height)
                    if (current != snapshot) {
                        snapshot = current
                        unchangedSince = System.nanoTime()
                    }
                    System.nanoTime() - unchangedSince >= 350_000_000L
                }
            }
            return requireNotNull(snapshot).let { it.first to it.second }
        }
        val phoneResults = settledPhoneResults()
        density.clickComposeInMainList()
        assertThat(density).not().hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-density-layer")).isHidden()
        assertThat(filterToggle).hasAccessibleName("Filters · 1")
        airports.clickComposeInMainList()
        assertThat(airports).not().hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-airport-layer")).isHidden()
        density.clickComposeInMainList()
        assertThat(density).hasAttribute("aria-selected", "true")
        airports.clickComposeInMainList()
        assertThat(airports).hasAttribute("aria-selected", "true")
        assertThat(filterToggle).hasAccessibleName("Filters · 2")
        assertEquals(phoneResults, settledPhoneResults())
        page.waitForCondition { controlsFramed() }
        assertTrue(controlsFramed(), "Both active layers must remain above phone navigation with controls open")
        filterToggle.clickComposeInMainList()
        assertThat(density).isHidden()
        assertThat(airports).isHidden()
        assertThat(page.locator("#explore-density-layer")).isVisible()
        assertThat(page.locator("#explore-airport-layer")).isVisible()
        assertThat(filterToggle).hasAccessibleName("Filters · 2")
        assertThat(page.locator("#explore-density-show-pins")).isVisible()
        captureEvidence("explore-density-airports-phone", stable = true)
        page.locator("#explore-density-show-pins").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#explore-density-layer")).isHidden()
        pins.first().waitFor()
        assertThat(page.locator("#explore-airport-layer")).isVisible()
        assertThat(filterToggle).hasAccessibleName("Filters · 1")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `around me falls back to the map centre when mobile browser policy denies location`() = withFailureArtifact {
        exerciseDeniedAroundMe(
            beforeToggle = {
                assertThat(page.locator("#explore-search-placeholder")).hasText("Find a place")
                captureEvidence("explore-lens-controls-phone")
            },
            afterToggle = {
                captureEvidence("explore-around-fallback-phone")
                val expandRadius = page.locator("#explore-around-next-radius")
                val initialRadius = page.locator("#explore-around-radius-0")
                val expandedRadius = page.locator("#explore-around-radius-1")
                assertThat(expandRadius).hasText("No places here — try 25 km")
                assertThat(initialRadius).hasAttribute("aria-selected", "true")
                expandRadius.tapCompose(bottomInset = 152.0)
                assertThat(expandedRadius).hasAttribute("aria-selected", "true")
                assertThat(initialRadius).hasAttribute("aria-selected", "false")
                assertThat(page.locator("#explore-around-source"))
                    .hasText("Location unavailable — using the map centre")
            },
        )
    }

    @Test
    @Tag("smoke")
    fun `wide Explore with map open shows and operates Around Me radius after location denial`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        val tajLabel = "Taj Mahal"
        val map = page.locator("#explore-sight-map")
        val marker = page.locator(
            "#explore-map-art-sight-taj-mahal, #explore-map-art-unesco-252, #explore-map-art-unesco-0252",
        ).first()
        exerciseDeniedAroundMe(beforeToggle = {
            assertThat(page.locator("#explore-search-placeholder")).hasText("Search sights and UNESCO places")
            // Search itself fits the map to the matching sight; clicking its list result opens detail.
            page.fillCompose("Search countries, cities, sights or airports", tajLabel)
            page.waitForCondition {
                val frame = map.boundingBox() ?: return@waitForCondition false
                val pin = marker.boundingBox() ?: return@waitForCondition false
                kotlin.math.abs(pin.x + pin.width / 2 - frame.x - frame.width / 2) <= 36.0 &&
                    kotlin.math.abs(pin.y + pin.height / 2 - frame.y - frame.height / 2) <= 36.0
            }
        })

        val nearby = page.locator("#explore-around-results [id^='explore-around-place-']")
            .filter(Locator.FilterOptions().setHasText(tajLabel))
        val firstRadius = page.locator("#explore-around-radius-0")
        val secondRadius = page.locator("#explore-around-radius-1")
        assertThat(nearby).isVisible()
        secondRadius.clickCompose()
        assertThat(secondRadius).hasAttribute("aria-selected", "true")
        assertThat(firstRadius).hasAttribute("aria-selected", "false")
        assertThat(nearby).isVisible()

        // At the 25 km chip's zoom, drag the map left by over one third the map width.
        // Confirm the real marker moves; merely clicking a radius around the old origin would keep Taj Mahal.
        map.scrollComposeIntoView()
        marker.waitFor()
        val frame = checkNotNull(map.boundingBox())
        val markerStart = checkNotNull(marker.boundingBox()).x
        val y = frame.y + frame.height * 0.38
        page.mouse().move(frame.x + frame.width * 0.69, y)
        page.mouse().down()
        try {
            page.mouse().move(
                frame.x + frame.width * 0.30, y, com.microsoft.playwright.Mouse.MoveOptions().setSteps(12),
            )
            page.waitForCondition {
                marker.boundingBox()?.let { markerStart - it.x >= frame.width * 0.25 } == true
            }
        } finally {
            page.mouse().up()
        }
        // A pan alone keeps the active radius's original origin; choosing a new one must adopt the new centre.
        assertThat(nearby).isVisible()
        firstRadius.clickCompose()
        assertThat(firstRadius).hasAttribute("aria-selected", "true")
        assertThat(secondRadius).hasAttribute("aria-selected", "false")
        assertThat(nearby).hasCount(0)
        val expandRadius = page.locator("#explore-around-next-radius")
        assertThat(expandRadius).isVisible()
        assertThat(map).isVisible()
        captureEvidence("explore-around-radius-wide")

        // The empty state must be actionable, not just describe the next radius.
        expandRadius.clickCompose()
        assertThat(firstRadius).hasAttribute("aria-selected", "false")
        assertThat(secondRadius).hasAttribute("aria-selected", "true")
    }

    @Test
    @Tag("smoke")
    fun `wide Explore shows a nearby place after a one-shot browser location grant`() = withFailureArtifact {
        org.junit.jupiter.api.Assumptions.assumeTrue(sessionBrowser.browserType().name() == "chromium")
        // The Dream Map scenario can leave the nearby fixture already visited.
        resetDemoTravelData()
        page.setViewportSize(1440, 1000)
        // Public fixture near the Taj Mahal; do not use the test runner's or owner's location.
        context.setGeolocation(com.microsoft.playwright.options.Geolocation(27.1751, 78.0421))
        context.grantPermissions(listOf("geolocation"))
        val stateRoute = "**/api/v1/explore/state"
        val held = mutableListOf<com.microsoft.playwright.Route>()
        var stateReleased = false
        var stateReplies = 0
        var nonEmptyServerReplies = 0
        fun releaseEmptyHistory(route: com.microsoft.playwright.Route) {
            val response = route.fetch()
            assertTrue(response.status() == 200, "The seeded Explore state endpoint must respond successfully")
            val state = JsonParser.parseString(response.text()).asJsonObject
            check(state.get("places").isJsonArray) { "Explore state response must have a places array" }
            // Keep the real catalogue edition, but give this synthetic empty snapshot its own revision.
            // Reusing the backend revision would let matching real history re-populate the fixture.
            if (state.getAsJsonArray("places").size() > 0) nonEmptyServerReplies++
            state.addProperty("revision", "nearby-empty-fixture-v1")
            state.add("places", com.google.gson.JsonArray())
            val headers = response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "content-length", "content-encoding")
            }
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                .setResponse(response).setHeaders(headers).setBody(state.toString()))
            stateReplies++
        }
        page.route(stateRoute) { route ->
            if (stateReleased) releaseEmptyHistory(route) else held += route
        }
        try {
            page.navigate("$webBaseUrl/#/explore")
            assertThat(page.locator("#explore-sight-map")).isVisible()
            page.waitForCondition { held.isNotEmpty() }
            val surprise = page.locator("#explore-lens-surprise")
            assertThat(surprise).isDisabled()
            page.locator("#explore-lens-around").clickComposeInMainList()
            assertThat(page.locator("#explore-around-source")).hasText("Using your current location once")
            val nearbyRows = page.locator("#explore-around-results [id^='explore-around-place-']")
            val nearby = nearbyRows.filter(Locator.FilterOptions().setHasText("Taj Mahal"))
            val badgedRows = nearbyRows.filter(Locator.FilterOptions().setHasText("Closest unvisited place"))
            assertThat(nearby).isVisible()
            assertThat(badgedRows).hasCount(0)
            assertThat(surprise).isDisabled()
            assertTrue("°" !in nearby.textContent().orEmpty(), "Sub-50 m results must not suggest a precise compass bearing")

            stateReleased = true
            val pending = held.toList()
            held.clear()
            pending.forEach(::releaseEmptyHistory)
            assertThat(surprise).isEnabled()
            try {
                assertThat(nearby).containsText("Closest unvisited place")
                assertThat(badgedRows).hasCount(1)
            } catch (failure: AssertionError) {
                val summary = runCatching {
                    val results = page.locator("#explore-around-results")
                    val rows = results.locator("[id^='explore-around-place-']:visible").count()
                    val badges = results.getByText("Closest unvisited place").count()
                    "visibleRows=$rows, targetRows=${nearby.count()}, badges=$badges"
                }.getOrDefault("resultCounts=unavailable")
                failure.addSuppressed(AssertionError(
                    "Nearby fixture: emptyStateReplies=$stateReplies, " +
                        "nonEmptyBeforeOverride=$nonEmptyServerReplies, pending=${held.size}, $summary"
                ))
                throw failure
            }
            captureEvidence("explore-around-granted-wide")
        } finally {
            held.forEach { it.resume() }
            page.unroute(stateRoute)
        }
    }

    private fun exerciseDeniedAroundMe(beforeToggle: () -> Unit = {}, afterToggle: () -> Unit = {}) {
        org.junit.jupiter.api.Assumptions.assumeTrue(sessionBrowser.browserType().name() == "chromium",
            "The explicit denied-permission fixture uses Chromium's DevTools protocol")
        // Deny only geolocation in this Chromium fixture. Fulfilling the top-level
        // document via a route strips its loopback address-space attribution and
        // blocks the real API requests before any map interaction.
        val devtools = context.newCDPSession(page)
        val contextId = devtools.send("Target.getTargetInfo").getAsJsonObject("targetInfo")
            .get("browserContextId").asString
        try {
            devtools.send("Browser.setPermission", com.google.gson.JsonObject().apply {
                add("permission", com.google.gson.JsonObject().apply { addProperty("name", "geolocation") })
                addProperty("setting", "denied")
                addProperty("origin", webBaseUrl.trimEnd('/'))
                addProperty("browserContextId", contextId)
            })
            page.navigate("$webBaseUrl/#/explore")
            assertTrue(page.evaluate("async () => (await navigator.permissions.query({name:'geolocation'})).state") == "denied",
                "Chromium must deny geolocation before Around Me is exercised")
            page.locator("#explore-sight-map").waitFor()
            page.locator("#explore-place-list").waitFor()
            page.locator("[id^='explore-result-']").first().waitFor()
            val around = page.locator("#explore-lens-around")
            val surprise = page.locator("#explore-lens-surprise")
            around.scrollComposeIntoView(bottomInset = 112.0)
            for (control in listOf(around, surprise)) {
                val box = requireNotNull(control.boundingBox())
                assertTrue(box.width >= 48.0 && box.height >= 48.0, "Lens targets must be at least 48 px")
            }
            beforeToggle()

            around.clickComposeInMainList()
            assertThat(around).hasAttribute("aria-selected", "true")
            assertThat(page.locator("#explore-counter-line")).hasText(Pattern.compile("^Around me$", Pattern.CASE_INSENSITIVE))
            val source = page.locator("#explore-around-source")
            source.waitFor()
            assertThat(source).hasText("Location unavailable — using the map centre")
            val defaultRadius = page.locator("#explore-around-radius-0")
            assertThat(defaultRadius).hasAttribute("aria-selected", "true")
            source.scrollComposeIntoView(bottomInset = 112.0)
            afterToggle()
        } finally {
            devtools.detach()
        }
    }
}

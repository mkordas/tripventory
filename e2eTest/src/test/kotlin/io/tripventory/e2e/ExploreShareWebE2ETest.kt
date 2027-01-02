package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Public area link sharing and local Dream Map / Been export menu in Explore (TV-833). */
class ExploreShareWebE2ETest : WebE2ESupport() {

    /** Measure both the real painted toolbar and its current semantic geometry.
     * A stable DOM rectangle alone is not proof that the canvas has settled. */
    private fun clickFramedDesktopToolbar(selector: String) {
        val control = page.locator(selector)
        assertThat(control).isVisible()
        assertThat(control).isEnabled()
        val bounds = control.requireStablePaintedBounds(verticalInset = 8.0, allowVisibleNotice = true)
        check(control.isEnabled()) { "Desktop toolbar target is disabled: $selector" }
        val x = bounds.x + bounds.width / 2.0
        val y = bounds.y + bounds.height / 2.0
        val hit = control.evaluate("""el => {
            const r = el.getBoundingClientRect();
            const x = r.x + r.width / 2, y = r.y + r.height / 2;
            let node = el.ownerDocument.elementFromPoint(x, y);
            while (node?.shadowRoot && typeof node.shadowRoot.elementFromPoint === "function") {
                const next = node.shadowRoot.elementFromPoint(x, y);
                if (!next || next === node) break;
                node = next;
            }
            return {target: [r.x, r.y, r.width, r.height], tag: node?.tagName,
                id: node?.id, role: node?.getAttribute('role')};
        }""") as Map<*, *>
        println("EXPLORE_TOOLBAR_INPUT $selector painted=$bounds hit=$hit")
        val actual = (hit["target"] as List<*>).map { (it as Number).toDouble() }
        val expected = listOf(bounds.x, bounds.y, bounds.width, bounds.height)
        assertTrue(actual.zip(expected).all { (a, b) -> kotlin.math.abs(a - b) < 1.0 },
            "Desktop toolbar moved after its painted proof: $selector painted=$bounds hit=$hit")
        assertFalse(hit["tag"] in listOf("INPUT", "TEXTAREA"),
            "Native editor overlaps the toolbar target: $selector hit=$hit")
        page.mouse().click(x, y)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone share and local export preview opens above nav and cancels cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val navBox = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val bottomInset = requireNotNull(page.viewportSize()).height - navBox.y + 8.0

        val filter = page.locator("#explore-filter-toggle")
        assertThat(filter).hasAccessibleName("Filters")
        // The previous 48px semantic box lagged the real Tune by 88px and
        // clicked the map. Require the icon's three separated horizontal
        // bands and the real dark tool-button surface, never generic map ink.
        val openFilters = filter.prepareSeatedPaintedPress(allowStableNotice = true, browserBottomInset = bottomInset) { image ->
            val w = image.width; val h = image.height
            val xs = w / 5 until w * 4 / 5
            val ys = h / 4 until h * 3 / 4
            val rows = ys.map { y -> (w / 4 until w * 3 / 4).count { x ->
                val rgb = image.getRGB(x, y)
                minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145
            } }
            val groups = mutableListOf<Int>()
            var run = 0
            for (row in rows + 0) {
                if (row >= maxOf(6, w / 6)) run++
                else if (run > 0) { groups += run; run = 0 }
            }
            val fill = ys.sumOf { y -> xs.count { x ->
                val rgb = image.getRGB(x, y)
                listOf(0, 8, 16).all { shift ->
                    kotlin.math.abs(((rgb shr shift) and 255) - ((0x202A3C shr shift) and 255)) <= 16
                }
            } }
            val area = xs.count() * ys.count()
            area > 0 && groups.size == 3 && groups.all { it in 2..maxOf(3, h / 8) } &&
                fill * 100 >= 55 * area
        }
        openFilters()
        val shareToggle = page.locator("#explore-share-toggle")
        assertThat(shareToggle).isVisible()
        val toggleBox = checkNotNull(shareToggle.boundingBox())
        assertTrue(toggleBox.height >= 47.0, "Share button must keep a 48 dp touch target")
        assertTrue(toggleBox.y + toggleBox.height <= navBox.y + 1.0, "Share button must clear mobile navigation")

        shareToggle.clickComposeInMainList(browserBottomInset = bottomInset)
        val dialog = page.locator("#explore-share-dialog")
        assertThat(dialog).isVisible()
        val linkPreview = page.locator("#explore-share-link-preview")
        assertThat(linkPreview).isVisible()
        val linkText = linkPreview.innerText()
        assertTrue(linkText.contains("#/explore?lat="), "Public area link should encode camera coordinates: $linkText")
        assertFalse(linkText.contains("status=", ignoreCase = true), "Public area link must not leak status")

        // The visible semantics tree mirrors the Wasm canvas; Playwright's DOM
        // actionability can stall on this dialog even when the real chip is framed.
        val exportTab = page.locator("#explore-share-tab-export")
        exportTab.clickCompose(requireWholeBounds = true)
        assertThat(exportTab).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-export-preview")).isVisible()
        val geoJson = page.locator("#explore-export-format-geojson")
        geoJson.clickCompose(requireWholeBounds = true)
        assertThat(geoJson).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-export-preview")).isVisible()
        assertThat(page.locator("#explore-export-toggle-dates")).hasAttribute("aria-checked", "false")
        captureEvidence("explore-share-menu-phone")

        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `device derived camera requires confirmation even after Around Me closes`() = withFailureArtifact {
        org.junit.jupiter.api.Assumptions.assumeTrue(sessionBrowser.browserType().name() == "chromium")
        page.setViewportSize(1440, 1000)
        context.setGeolocation(com.microsoft.playwright.options.Geolocation(27.1751, 78.0421))
        context.grantPermissions(listOf("geolocation"))
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        clickFramedDesktopToolbar("#explore-lens-around")
        assertThat(page.locator("#explore-lens-around")).hasAttribute("aria-selected", "true")
        clickFramedDesktopToolbar("#explore-lens-around")
        assertThat(page.locator("#explore-lens-around")).not().hasAttribute("aria-selected", "true")
        clickFramedDesktopToolbar("#explore-share-toggle")
        assertThat(page.locator("#explore-share-dialog")).isVisible()
        val confirm = page.locator("#explore-share-location-confirm")
        val copy = page.locator("#explore-share-copy-link")
        assertThat(confirm).isVisible()
        assertThat(confirm).hasAttribute("aria-checked", "false")
        assertThat(copy).isDisabled()
        assertThat(page.locator("#explore-share-link-preview")).hasCount(0)
        captureEvidence("explore-share-location-consent-wide")
        confirm.clickCompose(requireWholeBounds = true)
        assertThat(confirm).hasAttribute("aria-checked", "true")
        assertThat(copy).isEnabled()
        assertThat(page.locator("#explore-share-link-preview")).isVisible()
        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
    }

    @Test
    @Tag("smoke")
    fun `real Dream Map export downloads redacted approximate GeoJSON locally`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        val catalogue = httpClient.send(
            backendRequest("/api/v1/sights/top-1000").header("Accept-Language", "en").GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString(),
        )
        org.junit.jupiter.api.Assertions.assertEquals(200, catalogue.statusCode())
        val fixture = com.google.gson.JsonParser.parseString(catalogue.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("name").asString == "Matterhorn" }
        val placeId = fixture.get("geoEntityId").asString
        // Prove the local test reset clears real prior Wants for this worker,
        // not just visits. Otherwise discovery shard test order changes exports.
        val priorId = com.google.gson.JsonParser.parseString(catalogue.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("name").asString == "Taj Mahal" }
            .get("geoEntityId").asString
        fun getExploreState(): com.google.gson.JsonArray {
            val state = httpClient.send(backendRequest("/api/v1/explore/state").GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString())
            org.junit.jupiter.api.Assertions.assertEquals(200, state.statusCode())
            return com.google.gson.JsonParser.parseString(state.body()).asJsonObject.getAsJsonArray("places")
        }
        val revision = getExploreState().map { it.asJsonObject }
            .singleOrNull { it.get("geoEntityId").asString == priorId }?.get("intentRevision")?.asString ?: "0"
        val prior = httpClient.send(backendRequest("/api/v1/explore/want/$priorId")
            .header("Content-Type", "application/json")
            .PUT(java.net.http.HttpRequest.BodyPublishers.ofString(
                """{"operationId":"${java.util.UUID.randomUUID()}","expectedIntentRevision":"$revision","action":"SET","clientOccurredAt":"2025-01-10T12:00:00Z"}"""
            )).build(), java.net.http.HttpResponse.BodyHandlers.ofString())
        org.junit.jupiter.api.Assertions.assertEquals(200, prior.statusCode())
        assertTrue(getExploreState().map { it.asJsonObject }.any { it.get("geoEntityId").asString == priorId && it.get("status").asString == "WANT" })
        resetDemoTravelData()
        assertTrue(getExploreState().map { it.asJsonObject }.none { it.get("status").asString in setOf("WANT", "GO_AGAIN") },
            "Local test reset must remove prior Dream Map evidence")
        page.navigate("$webBaseUrl/#/explore/$placeId")
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        val want = page.locator("#explore-want-$placeId")
        want.waitFor()
        val response = page.waitForResponse({ response ->
            val request = response.request()
            val body = request.postData().orEmpty()
            request.method() == "POST" && response.url().endsWith("/api/v1/sync/mutations") &&
                body.contains("WANT_MUTATE") && body.contains(placeId) && body.contains("SET")
        }) { want.clickComposeInMainList() }
        assertTrue(response.ok(), "A real want must be persisted before export")
        assertThat(want).hasAccessibleName(java.util.regex.Pattern.compile("Clear Want.*"))
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-share-toggle").waitFor()
        var exportWrites = 0
        page.onRequest { request ->
            if (request.url().contains("/api/v1/") && request.method() !in setOf("GET", "HEAD", "OPTIONS")) exportWrites++
        }
        page.locator("#explore-share-toggle").clickComposeInMainList()
        page.locator("#explore-share-tab-export").clickCompose(requireWholeBounds = true)
        val geoJson = page.locator("#explore-export-format-geojson")
        geoJson.clickCompose(requireWholeBounds = true)
        assertThat(geoJson).hasAttribute("aria-selected", "true")
        val status = page.locator("#explore-export-toggle-status")
        status.clickCompose(requireWholeBounds = true)
        assertThat(status).hasAttribute("aria-checked", "false")
        assertThat(page.locator("#explore-export-toggle-dates")).hasAttribute("aria-checked", "false")
        val approx = page.locator("#explore-export-toggle-approx")
        approx.clickCompose(requireWholeBounds = true)
        assertThat(approx).hasAttribute("aria-checked", "true")
        val confirm = page.locator("#explore-export-confirm")
        assertThat(confirm).isEnabled()
        assertThat(page.locator("#explore-export-preview-count")).hasText("Places ready to export: 1")
        assertThat(page.locator("#explore-export-preview-places")).hasText("Matterhorn")
        captureEvidence("explore-share-redacted-export-wide")
        val download = page.waitForDownload { confirm.clickCompose(requireWholeBounds = true) }
        org.junit.jupiter.api.Assertions.assertEquals("tripventory-dream-map.geojson", download.suggestedFilename())
        val content = java.nio.file.Files.readString(download.path())
        val root = com.google.gson.JsonParser.parseString(content).asJsonObject
        org.junit.jupiter.api.Assertions.assertEquals("FeatureCollection", root.get("type").asString)
        val feature = root.getAsJsonArray("features").single().asJsonObject
        val properties = feature.getAsJsonObject("properties")
        org.junit.jupiter.api.Assertions.assertEquals("Matterhorn", properties.get("name").asString)
        for (field in listOf("status", "wantedOn", "inkedOn", "id", "geoEntityId")) assertFalse(properties.has(field))
        assertFalse(content.contains(placeId), "Local redacted file must not contain the canonical private selection ID")
        val coordinates = feature.getAsJsonObject("geometry").getAsJsonArray("coordinates")
        val expected = listOf(fixture.get("longitude").asDouble, fixture.get("latitude").asDouble)
        org.junit.jupiter.api.Assertions.assertEquals(2, coordinates.size())
        coordinates.forEachIndexed { index, coordinate ->
            val rounded = kotlin.math.round(expected[index] * 100) / 100
            org.junit.jupiter.api.Assertions.assertEquals(rounded, coordinate.asDouble, 0.000001)
        }
        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
        assertThat(page.locator("#explore-share-dialog")).hasCount(0)
        org.junit.jupiter.api.Assertions.assertEquals(0, exportWrites, "Local export and cancel must never submit a backend write")
    }

    @Test
    @Tag("smoke")
    fun `desktop share area link dialog opens and cancels cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val shareToggle = page.locator("#explore-share-toggle")
        val search = page.locator("input#explore-omni-search")
        search.waitFor()
        assertThat(shareToggle).isVisible()
        clickFramedDesktopToolbar("#explore-share-toggle")

        val dialog = page.locator("#explore-share-dialog")
        assertThat(dialog).isVisible()
        assertThat(page.locator("#explore-share-link-preview")).isVisible()
        val detached = com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED)
        search.waitFor(detached)
        captureEvidence("explore-share-menu-wide")

        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
        // The native editor is mounted only after the actual modal dismisses.
        // Wait for that lifecycle event and for removal of the dialog semantics,
        // then retain the strict count assertion. Never issue a second click.
        search.waitFor()
        dialog.waitFor(detached)
        assertThat(dialog).hasCount(0)
    }
}

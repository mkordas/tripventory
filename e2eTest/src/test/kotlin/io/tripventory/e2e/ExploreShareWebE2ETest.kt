package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Public area link sharing and local Dream Map / Been export menu in Explore (TV-833). */
class ExploreShareWebE2ETest : WebE2ESupport() {

    /** Desktop toolbar is already framed above the map. Sample target and main-list geometry atomically
     * on browser frames instead of sending separate IPC calls while the canvas is rendering tiles. */
    private fun clickFramedDesktopToolbar(selector: String) {
        val control = page.locator(selector)
        assertThat(control).isVisible()
        assertThat(control).isEnabled()
        val measured = control.evaluate("""el => new Promise(resolve => {
            let anchor = null, stable = 0, stableSince = 0, last = null, done = false;
            const finish = result => { if (!done) { done = true; clearTimeout(timer); resolve(result); } };
            const timer = setTimeout(() => finish({ok: false, last}), 15000);
            const rect = node => { const r = node.getBoundingClientRect(); return [r.x, r.y, r.width, r.height]; };
            // Playwright resolved the actual control, including an open shadow root. Walk composed
            // ancestry first; if semantics are siblings, look in the nearest root and its outer roots.
            const resolveList = () => {
                for (let node = el; node; node = node.parentElement || node.getRootNode().host || null) {
                    if (node.id === 'main-scroll-list') return node;
                }
                for (let root = el.getRootNode(); root; root = root.host ? root.host.getRootNode() : null) {
                    const matches = root.querySelectorAll('#main-scroll-list');
                    if (matches.length === 1) return matches[0];
                    if (matches.length > 1) return null;
                }
                const matches = [];
                const visit = root => {
                    matches.push(...root.querySelectorAll('#main-scroll-list'));
                    for (const node of root.querySelectorAll('*')) if (node.shadowRoot) visit(node.shadowRoot);
                };
                visit(el.ownerDocument);
                return matches.length === 1 ? matches[0] : null;
            };
            let list = resolveList();
            const isEnabled = () => {
                for (let node = el; node; node = node.parentElement || node.getRootNode().host || null) {
                    if (node.matches('[aria-disabled="true"], [disabled]')) return false;
                }
                return true;
            };
            const sample = () => {
                if (done) return;
                if (!list || !list.isConnected) list = resolveList();
                if (el.isConnected && list && list.isConnected) {
                    const target = rect(el), viewport = rect(list);
                    // A save notice can hold still for several frames and then
                    // lift the first result under the former share button location.
                    const notice = el.getRootNode().querySelector('#offline-copy-notice');
                    last = {target, viewport, notice: !!notice};
                    const [x,y,w,h] = target, [lx,ly,lw,lh] = viewport;
                    const fits = !notice && isEnabled() && w > 0 && h > 0 && x >= lx && x+w <= lx+lw &&
                        y >= ly+8 && y+h <= ly+lh-8 && x >= 0 && x+w <= innerWidth && y >= 0 && y+h <= innerHeight;
                    const pair = target.concat(viewport);
                    if (!fits) { anchor = null; stable = 0; }
                    else if (anchor && pair.every((v,i) => Math.abs(v-anchor[i]) < 1)) stable++;
                    else { anchor = pair; stable = 0; stableSince = performance.now(); }
                    if (stable >= 3 && performance.now() - stableSince >= 350) {
                        finish({ok: true, x: x+w/2, y: y+h/2, last}); return;
                    }
                } else { anchor = null; stable = 0; }
                requestAnimationFrame(sample);
            };
            requestAnimationFrame(sample);
        })""") as Map<*, *>
        assertTrue(measured["ok"] == true, "Desktop toolbar never settled inside the actual main viewport: $selector $measured")
        page.mouse().click((measured["x"] as Number).toDouble(), (measured["y"] as Number).toDouble())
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

        page.locator("#explore-filter-toggle").clickComposeInMainList(browserBottomInset = bottomInset)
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
        assertThat(page.locator("#explore-around-source")).hasText("Using your current location once")
        clickFramedDesktopToolbar("#explore-lens-around")
        assertThat(page.locator("#explore-around-source")).hasCount(0)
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

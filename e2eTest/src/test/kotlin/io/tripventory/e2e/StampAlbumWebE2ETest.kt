package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.regex.Pattern

class StampAlbumWebE2ETest : WebE2ESupport() {

    private fun seedAlbumFixtures(): Pair<String, String> {
        val client = httpClient
        val snapshot = client.send(
            backendRequest("/api/v1/places/snapshot")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, snapshot.statusCode(), "Places snapshot must load for album seed")
        @Suppress("UNCHECKED_CAST")
        val ids = page.evaluate(
            """raw => {
                const body = JSON.parse(raw);
                const attractions = (body.places || body.entries || []).filter(e =>
                    e.entityType === 'ATTRACTION' &&
                    e.lifecycleStatus === 'ACTIVE' &&
                    Array.isArray(e.worldSetCodes) &&
                    e.worldSetCodes.includes('WORLD_UNESCO')
                );
                return attractions.slice(0, 2).map(e => e.geoEntityId);
            }""",
            snapshot.body(),
        ) as List<String>
        assertEquals(2, ids.size, "Expected at least 2 active UNESCO attractions")

        val visitRes = client.send(
            backendRequest("/api/v1/visits")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        """{"geoEntityId":"${ids[0]}","precision":"EXACT_DAY","startsOn":"2024-06-15","endsOn":"2024-06-15"}"""
                    )
                )
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(201, visitRes.statusCode(), "Visit seed failed for ${ids[0]}: ${visitRes.body()}")

        val state = client.send(
            backendRequest("/api/v1/explore/state").timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, state.statusCode(), "Explore state must load before Want seed")
        val revision = JsonParser.parseString(state.body()).asJsonObject.getAsJsonArray("places")
            .map { it.asJsonObject }
            .singleOrNull { it.get("geoEntityId").asString == ids[1] }
            ?.get("intentRevision")?.asString ?: "0"
        val wantRes = client.send(
            backendRequest("/api/v1/explore/want/${ids[1]}")
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .PUT(
                    HttpRequest.BodyPublishers.ofString(
                        """{"operationId":"${UUID.randomUUID()}","expectedIntentRevision":"$revision","action":"SET","clientOccurredAt":"2025-02-01T12:00:00Z"}"""
                    )
                )
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, wantRes.statusCode(), "Want seed failed for ${ids[1]}: ${wantRes.body()}")
        return ids[0] to ids[1]
    }

    private fun verifyStampAlbumFlow(
        captureHub: () -> Unit,
        capturePage: () -> Unit,
        useTouch: Boolean = false,
        captureCompactPage: () -> Unit = {},
        captureVisited: () -> Unit = {},
    ) {
        fun activate(id: String) {
            val control = page.locator("#$id")
            if (useTouch) control.tapComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
            else control.clickComposeInMainList()
        }

        val (inkedId, _) = seedAlbumFixtures()

        // Open Stamp Album hub
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#navigation-album").clickCompose()
        assertThat(page.locator("#stamp-album-hub")).isVisible()
        val capture = page.locator("#global-quick-capture")
        assertThat(capture).isVisible()
        assertTrue(checkNotNull(capture.boundingBox()).y < checkNotNull(page.locator("#stamp-album-hub").boundingBox()).y)
        assertThat(page.locator("#stamp-album-global-totals")).containsText("Visited 1 of")
        assertThat(page.locator("#stamp-album-global-totals")).containsText("<1%")
        val edition = page.locator("#stamp-album-hub-edition")
        assertThat(edition).hasAccessibleName("Catalogue edition")
        activate("stamp-album-hub-edition")
        assertThat(edition).hasAccessibleName(Pattern.compile("Catalogue edition .+"))
        activate("stamp-album-hub-edition")
        assertThat(edition).hasAccessibleName("Catalogue edition")
        assertThat(page.locator("#stamp-album-card-set-WORLD_UNESCO")).isVisible()
        captureHub()

        // Switch to Continents and verify M49 Europe + Antarctica cards exist
        activate("stamp-album-browse-continent")
        assertThat(page.locator("#stamp-album-card-continent-EU")).isVisible()
        assertThat(page.locator("#stamp-album-card-continent-AN")).isVisible()

        // Switch back to Sets and open the UNESCO Stamp Album page
        activate("stamp-album-browse-set")
        activate("stamp-album-card-set-WORLD_UNESCO")
        assertThat(page.locator("#stamp-album-page")).isVisible()
        assertThat(page.locator("#stamp-album-header")).isVisible()
        assertThat(page.locator("#stamp-album-progress")).containsText("Visited 1 of")
        // A single collected UNESCO site is not visually reported as zero progress.
        assertThat(page.locator("#stamp-album-progress")).containsText("<1%")
        assertThat(page.locator("#stamp-album-edition")).isVisible()
        assertThat(page.locator("#stamp-album-milestones")).isVisible()
        assertThat(page.locator("#stamp-album-grid")).isVisible()

        assertThat(page.locator("#stamp-album-search")).hasCount(0)
        val controls = checkNotNull(page.locator("#stamp-album-controls").boundingBox())
        assertTrue(controls.height <= 52.0, "Default filters must fit on one touch row")
        if (!useTouch) {
            // Capture the real hover treatment, not merely the idle shape.
            val tile = page.locator("[id^='stamp-album-tile-']").first()
            val bounds = checkNotNull(tile.boundingBox())
            page.mouse().move(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
        }
        capturePage()
        if (useTouch) {
            // At 390 px the next row may extend below the content viewport.
            // Prove it is reachable without reducing miniature or touch-target sizes.
            val tiles = page.locator("[id^='stamp-album-tile-']")
            val secondRow = page.locator("#" + checkNotNull(tiles.nth(2).getAttribute("id")))
            val tileFirst = checkNotNull(tiles.first().boundingBox())
            val tileNext = checkNotNull(secondRow.boundingBox())
            assertTrue(tileNext.y > tileFirst.y, "Expected the next miniature row at the 390 px viewport")
            secondRow.scrollComposeInMainList(browserBottomInset = 96.0, minimumTargetHeight = 179.0)
            val bounds = checkNotNull(secondRow.boundingBox())
            val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            assertTrue(bounds.y >= list.y && bounds.y + bounds.height <= list.y + list.height,
                "The next full stamp must be reachable within the real content viewport")
            page.locator("#stamp-album-controls").scrollComposeInMainList(browserBottomInset = 96.0)
            val original = checkNotNull(page.viewportSize())
            page.setViewportSize(360, 800)
            val layoutSwitch = page.locator("#stamp-album-mode-list")
            page.waitForCondition {
                val box = layoutSwitch.boundingBox() ?: return@waitForCondition false
                val nav = page.locator("#navigation-album").boundingBox() ?: return@waitForCondition false
                val search = page.locator("#stamp-album-search-toggle").boundingBox() ?: return@waitForCondition false
                search.width >= 47 && search.height >= 47 &&
                    search.x + search.width <= box.x + 1 &&
                    box.x + box.width <= 360 && box.y + box.height <= nav.y && box.width >= 47 && box.height >= 47
            }
            // All four status tabs must be physically reachable within the strip. A clipped
            // semantic node is not evidence that the touch target is accessible.
            for (filter in listOf("all", "been", "not_been", "want", "all")) {
                val control = page.locator("#stamp-album-filter-$filter")
                val left = filter == "all"
                fun whollyInsideStrip(): Boolean {
                    val box = control.boundingBox() ?: return false
                    val strip = page.locator("#stamp-album-controls").boundingBox() ?: return false
                    val search = page.locator("#stamp-album-search-toggle").boundingBox() ?: return false
                    return box.x >= strip.x - 1 && box.x + box.width <= search.x + 1 && box.width >= 47 && box.height >= 47
                }
                if (!whollyInsideStrip()) {
                    val strip = checkNotNull(page.locator("#stamp-album-controls").boundingBox())
                    val search = checkNotNull(page.locator("#stamp-album-search-toggle").boundingBox())
                    val start = if (left) strip.x + 12 else search.x - 12
                    val end = if (left) search.x - 12 else strip.x + 12
                    val y = strip.y + 24
                    val devtools = context.newCDPSession(page)
                    fun dispatch(type: String, x: Double? = null) {
                        devtools.send("Input.dispatchTouchEvent", com.google.gson.JsonObject().apply {
                            addProperty("type", type)
                            add("touchPoints", com.google.gson.JsonArray().apply {
                                if (x != null) add(com.google.gson.JsonObject().apply {
                                    addProperty("x", x); addProperty("y", y)
                                })
                            })
                        })
                    }
                    try {
                        dispatch("touchStart", start)
                        for (step in 1..8) {
                            dispatch("touchMove", start + (end - start) * step / 8.0)
                            page.evaluate("() => new Promise(requestAnimationFrame)")
                        }
                    } finally {
                        dispatch("touchEnd")
                        devtools.detach()
                    }
                    page.waitForCondition { whollyInsideStrip() }
                }
                activate("stamp-album-filter-$filter")
                assertThat(control).hasAttribute("aria-selected", "true")
            }
            captureCompactPage()
            page.setViewportSize(original.width, original.height)
        }
        activate("stamp-album-edition")
        assertThat(page.locator("#stamp-album-milestone-90")).isVisible()
        activate("stamp-album-edition")
        activate("stamp-album-search-toggle")
        assertThat(page.locator("#stamp-album-search")).isVisible()
        activate("stamp-album-search-toggle")
        assertThat(page.locator("#stamp-album-search")).hasCount(0)
        activate("explore-set-map-album-set-world_unesco")
        assertThat(page.locator("#explore-set-map-album-set-world_unesco-collected")).isVisible()
        activate("explore-set-map-album-set-world_unesco")
        assertThat(page.locator("#explore-set-map-album-set-world_unesco-collected")).hasCount(0)
        assertThat(page.locator("#stamp-album-page")).isVisible()
        // Open the visited stamp directly from the filtered album.
        val visitedFilter = page.locator("#stamp-album-filter-been")
        if (useTouch) {
            visitedFilter.scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
            page.waitForCondition {
                val box = visitedFilter.boundingBox() ?: return@waitForCondition false
                val strip = page.locator("#stamp-album-controls").boundingBox() ?: return@waitForCondition false
                val search = page.locator("#stamp-album-search-toggle").boundingBox() ?: return@waitForCondition false
                box.x >= strip.x - 1 && box.x + box.width <= search.x + 1 &&
                    box.width >= 47 && box.height >= 47
            }
        }
        activate("stamp-album-filter-been")
        assertThat(visitedFilter).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#stamp-album-page")).isVisible()
        assertThat(page.locator("#entity-card")).hasCount(0)
        val inkedTile = page.locator("#stamp-album-tile-$inkedId")
        inkedTile.scrollComposeInMainList(browserBottomInset = if (useTouch) 96.0 else 0.0,
            minimumStableMillis = if (useTouch) 350L else 0L)
        assertThat(inkedTile).isVisible()
        // The clickable tile merges the rendered postmark into its accessible label;
        // the child Text tag is not a separate DOM accessibility node.
        assertThat(inkedTile).hasAccessibleName(Pattern.compile(".*2024-06-15.*", Pattern.DOTALL))
        if (useTouch) captureVisited()
        activate("stamp-album-tile-$inkedId")
        assertThat(page.locator("#entity-card")).isVisible()
        assertThat(page.locator("#explore-marker-preview-$inkedId")).hasCount(0)
        page.waitForCondition { page.url().contains("#/explore/$inkedId?album=set/WORLD_UNESCO") }
        page.locator("#entity-back").clickCompose()
        assertThat(page.locator("#stamp-album-page")).isVisible()
        assertThat(page.locator("#stamp-album-filter-been")).hasAttribute("aria-selected", "true")
        assertThat(inkedTile).isVisible()

        // Switch to List mode and verify Group by country works
        activate("stamp-album-mode-list")
        assertThat(page.locator("#stamp-album-list")).isVisible()
        activate("stamp-album-group-country")
        assertThat(page.locator("[id^='stamp-album-country-group-']").first()).isVisible()

        // Open 9:16 share card export panel and verify fail-closed ONLY_ME privacy notice
        activate("stamp-album-export-toggle")
        assertThat(page.locator("#stamp-album-share-panel")).isVisible()
        assertThat(page.locator("#stamp-album-privacy-notice")).isVisible()
        activate("stamp-album-filter-been")
        activate("stamp-album-row-$inkedId")
        assertThat(page.locator("#entity-card")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `stamp album browses sets continents and opens full place profile on desktop`() = withFailureArtifact {
        verifyStampAlbumFlow(
            captureHub = { captureEvidence("explore-album-hub-wide") },
            capturePage = { captureEvidence("explore-album-page-wide", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `stamp album browses and opens page cleanly on phone viewport`() = withFailureArtifact {
        verifyStampAlbumFlow(
            captureHub = { captureEvidence("explore-album-hub-phone") },
            capturePage = { captureEvidence("explore-album-page-phone") },
            useTouch = true,
            captureCompactPage = { captureEvidence("explore-album-page-360-phone") },
            captureVisited = { captureEvidence("explore-album-visited-phone") },
        )
    }
}

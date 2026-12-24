package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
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
    ) {
        fun activate(id: String) {
            val control = page.locator("#$id")
            if (useTouch) control.tapComposeInMainList()
            else control.clickComposeInMainList()
        }

        val (inkedId, _) = seedAlbumFixtures()

        // Open Stamp Album hub
        page.navigate("$webBaseUrl/#/explore/album")
        assertThat(page.locator("#stamp-album-hub")).isVisible()
        assertThat(page.locator("#stamp-album-global-totals")).containsText("Inked 1 of")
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
        assertThat(page.locator("#stamp-album-progress")).containsText("Inked 1 of")
        // A single collected UNESCO site is not visually reported as zero progress.
        assertThat(page.locator("#stamp-album-progress")).containsText("<1%")
        assertThat(page.locator("#stamp-album-edition")).isVisible()
        assertThat(page.locator("#stamp-album-milestones")).isVisible()
        assertThat(page.locator("#stamp-album-grid")).isVisible()

        // Filter to Collected so our inked stamp with postmark date is immediately visible, then tap it for preview
        activate("stamp-album-filter-been")
        val inkedTile = page.locator("#stamp-album-tile-$inkedId")
        inkedTile.scrollComposeInMainList(browserBottomInset = if (useTouch) 96.0 else 0.0)
        assertThat(inkedTile).isVisible()
        // The clickable tile merges the rendered postmark into its accessible label;
        // the child Text tag is not a separate DOM accessibility node.
        assertThat(inkedTile).hasAccessibleName(Pattern.compile(".*2024-06-15.*", Pattern.DOTALL))
        activate("stamp-album-tile-$inkedId")
        assertThat(page.locator("#explore-marker-preview-$inkedId")).isVisible()
        assertThat(page.locator("#stamp-album-preview-loaded-$inkedId")).isVisible()
        assertThat(page.locator("#explore-preview-retry-$inkedId")).hasCount(0)
        assertThat(page.locator("#explore-preview-impact-$inkedId")).hasCount(0)
        capturePage()

        // Switch to List mode and verify Group by country works
        activate("stamp-album-mode-list")
        assertThat(page.locator("#stamp-album-list")).isVisible()
        activate("stamp-album-group-country")
        assertThat(page.locator("[id^='stamp-album-country-group-']").first()).isVisible()

        // Open 9:16 share card export panel and verify fail-closed ONLY_ME privacy notice
        activate("stamp-album-export-toggle")
        assertThat(page.locator("#stamp-album-share-panel")).isVisible()
        assertThat(page.locator("#stamp-album-privacy-notice")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `stamp album browses sets continents and opens page with preview on desktop`() = withFailureArtifact {
        verifyStampAlbumFlow(
            captureHub = { captureEvidence("explore-album-hub-wide") },
            capturePage = { captureEvidence("explore-album-page-wide") },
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
        )
    }
}

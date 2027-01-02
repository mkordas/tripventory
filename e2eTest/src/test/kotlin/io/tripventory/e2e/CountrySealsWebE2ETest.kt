package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.net.http.HttpResponse
import java.util.UUID
import java.util.regex.Pattern

/** The real catalogue and saved flights, never a fixture response for country seals. */
class CountrySealsWebE2ETest : WebE2ESupport() {
    private fun seedNordicStays() {
        // Independent stay landings, not connecting flights: the departure-only country is not credited.
        listOf("CPH", "OSL", "ARN", "HEL").forEachIndexed { index, airport ->
            val day = "2024-0${index + 2}-10"
            seedManualFlight("SK${1800 + index}", "KRK", airport, "${day}T08:00", "${day}T11:00")
        }
    }

    private fun clickSealFilter(chip: com.microsoft.playwright.Locator, label: String, bottomInset: Double = 0.0) {
        chip.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L, gutterOnly = true)
        assertThat(chip).containsText(label)
        // The rejected desktop click was at y=556, 40px below the real
        // unselected chip. The stale rectangle had no label ink, unlike
        // the real Within reach (150 pixels) or Completed (153 pixels).
        val press = chip.prepareSeatedPaintedPress(allowStableNotice = true, browserBottomInset = bottomInset) { image ->
            val w = image.width
            val h = image.height
            val rows = (h / 4 until h * 3 / 4).map { y ->
                (w / 5 until w * 4 / 5).count { x ->
                    val rgb = image.getRGB(x, y)
                    minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145
                }
            }
            hasOverviewDisclosureOutline(image) && rows.count { it >= 3 } >= 6 &&
                rows.sum() >= 70 && rows.none { it > w / 2 }
        }
        press()
    }

    @Test
    @Tag("smoke")
    fun `country seals show real completed and one away groups on desktop and phone`() = withFailureArtifact {
        seedNordicStays()
        val response = httpClient.send(backendRequest("/api/v1/collections").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        val seals = JsonParser.parseString(response.body()).asJsonArray.map { it.asJsonObject }
            .filter { it.get("systemCode")?.takeUnless { code -> code.isJsonNull }?.asString?.startsWith("COUNTRY_SEAL_") == true }
        assertEquals(81, seals.size)
        fun collected(code: String): Int = seals.single { it.get("systemCode").asString == code }.get("visitedCount").asInt
        assertEquals(3, collected("COUNTRY_SEAL_SCANDINAVIA"))
        assertEquals(4, collected("COUNTRY_SEAL_NORDICS"))
        val nordicsSummary = seals.single { it.get("systemCode").asString == "COUNTRY_SEAL_NORDICS" }
        val nordicsId = nordicsSummary.get("id").asString
        // UUID is the server's canonical collection ID; no regex metacharacters.
        assertEquals(UUID.fromString(nordicsId).toString(), nordicsId)
        val editionToken = nordicsSummary.get("editionToken").asLong

        page.navigate("$webBaseUrl/#/explore/collections")
        waitForCollectionsAnchor(page)
        val withinReach = page.locator("#country-seal-filter-within_reach")
        val completed = page.locator("#country-seal-filter-completed")
        val nordics = page.locator("#country-seal-tile-nordics")
        val scandi = page.locator("#country-seal-tile-scandinavia")
        val progress = page.locator("#country-seals-progress")
        clickSealFilter(withinReach, "Within reach")
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
        assertThat(scandi).hasCount(0)
        nordics.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("country-seals-one-away-wide", stable = true)

        clickSealFilter(completed, "Completed")
        assertThat(scandi).hasAccessibleName(Pattern.compile("Scandi Trio, 3 of 3, Completed"))
        assertThat(nordics).hasCount(0)

        page.setViewportSize(390, 844)
        progress.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertThat(progress).containsText("/ 81")
        scandi.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        captureEvidence("country-seals-completed-phone", stable = true)

        clickSealFilter(withinReach, "Within reach", bottomInset = 88.0)
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
        assertThat(scandi).hasCount(0)
        page.setViewportSize(360, 800)
        nordics.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        val tile = requireNotNull(nordics.boundingBox())
        val dock = requireNotNull(page.locator("#navigation-overview").boundingBox())
        assertTrue(tile.x >= 0 && tile.x + tile.width <= 360 && tile.y + tile.height <= dock.y)
        val swedish = page.locator("#country-seal-tile-swedish_world")
        val swedishBounds = requireNotNull(swedish.boundingBox())
        assertTrue(kotlin.math.abs(tile.y - swedishBounds.y) <= 1.0 &&
            kotlin.math.abs(tile.height - swedishBounds.height) <= 1.0, "One-away tiles must align even when a name wraps")
        val allChip = requireNotNull(page.locator("#country-seal-filter-all").boundingBox())
        val completedChip = requireNotNull(completed.boundingBox())
        val reachChip = requireNotNull(withinReach.boundingBox())
        val regionsChip = requireNotNull(page.locator("#country-seal-filter-regions").boundingBox())
        assertTrue(kotlin.math.abs(allChip.y - completedChip.y) <= 1.0 &&
            kotlin.math.abs(reachChip.y - regionsChip.y) <= 1.0 && reachChip.y > allChip.y &&
            kotlin.math.abs(allChip.width - completedChip.width) <= 1.0 &&
            kotlin.math.abs(reachChip.width - regionsChip.width) <= 1.0, "360dp filter chips should balance two per row")
        captureEvidence("country-seals-one-away-360-phone", stable = true)

        // One deliberate failure must give an honest retry, not an empty seal.
        var memberRequests = 0
        val memberPath = "/api/v1/collections/$nordicsId/members"
        // Playwright forwards Pattern.source to its JavaScript driver. Java's
        // Pattern.quote emits \Q...\E, which ECMAScript does not recognize.
        // Match the canonical UUID path with an optional paged query and
        // still check exact URI path / method before injecting the failure.
        page.route(Pattern.compile("$memberPath(?:\\?.*)?$")) { route ->
            if (route.request().method() != "GET" || URI(route.request().url()).path != memberPath) {
                route.resume()
            } else if (++memberRequests == 1) {
                route.fulfill(Route.FulfillOptions().setStatus(503)
                    .setContentType("application/json").setBody("{}"))
            } else route.resume()
        }
        val observedStatuses = mutableListOf<Int>()
        page.onResponse { response ->
            if (response.request().method() == "GET" && URI(response.url()).path == memberPath) {
                observedStatuses += response.status()
            }
        }
        val failedMembers = page.waitForResponse({ it.request().method() == "GET" && URI(it.url()).path == memberPath }) {
            nordics.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        }
        assertEquals(503, failedMembers.status(), "The first paged GET must actually receive our deliberate failure")
        assertEquals(setOf("filter=ALL", "limit=100"), URI(failedMembers.url()).rawQuery.split('&').toSet())
        assertEquals(1, memberRequests, "Only the deliberate failing request may precede retry")
        assertEquals(listOf(503), observedStatuses)
        assertTrue(pageErrors.isEmpty(), "Opening the seal must not crash the modal layout: $pageErrors")
        val detail = page.locator("#country-seal-detail")
        assertThat(detail).containsText("Nordic Five")
        assertThat(detail.locator("#country-seal-detail-error")).isVisible()
        assertThat(detail.locator("#country-seal-detail-retry")).isVisible()
        val retry = detail.locator("#country-seal-detail-retry")
        val actualMembers = try {
            page.waitForResponse({ it.request().method() == "GET" && URI(it.url()).path == memberPath }) {
                retry.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
                assertTrue(pageErrors.isEmpty(), "A physical retry click must not crash the modal layout: $pageErrors")
            }
        } catch (failure: com.microsoft.playwright.TimeoutError) {
            throw AssertionError("Seal retry response missing: intercepted GETs=$memberRequests, " +
                "subsequent statuses=$observedStatuses, retry visible=${retry.isVisible()}", failure)
        }
        assertEquals(200, actualMembers.status())
        assertEquals(failedMembers.url(), actualMembers.url(), "Retry must repeat the same failed member request")
        assertEquals(listOf(503, 200), observedStatuses)
        assertTrue(pageErrors.isEmpty(), "The real retry must finish without page errors: $pageErrors")
        assertEquals(setOf("filter=ALL", "limit=100"), URI(actualMembers.url()).rawQuery.split('&').toSet())
        val memberPage = JsonParser.parseString(actualMembers.text()).asJsonObject
        assertEquals(editionToken, memberPage.get("editionToken").asLong)
        assertEquals(5, memberPage.getAsJsonArray("items").size())
        assertEquals(4, memberPage.getAsJsonArray("items").count { it.asJsonObject.get("visited").asBoolean })
        assertTrue(memberPage.get("nextCursor") == null || memberPage.get("nextCursor").isJsonNull)
        assertEquals(2, memberRequests)
        assertThat(retry).hasCount(0)
        assertTrue(serverErrorResponses.remove("503 GET ${failedMembers.url()}"))
        consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
        assertThat(detail).containsText("4 / 5 collected")
        assertThat(detail.locator("#country-seal-detail-bonus")).containsText("+50 TP on completion")
        assertThat(detail).containsText("Iceland")
        assertThat(detail).containsText("Missing")
        val close = detail.locator("#country-seal-detail-close")
        val closeBounds = requireNotNull(close.boundingBox())
        assertTrue(closeBounds.width >= 47 && closeBounds.height >= 47)
        captureEvidence("country-seal-detail-360-phone", stable = true)
        val why = detail.locator("#country-seal-why-counts")
        why.scrollComposeIntoView()
        val canonical = page.waitForResponse({ it.url().endsWith("/api/v1/collections/evidence") && it.request().method() == "POST" }) {
            why.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
            assertTrue(pageErrors.isEmpty(), "Opening evidence must not crash the modal: $pageErrors")
        }
        assertEquals(200, canonical.status())
        assertTrue(JsonParser.parseString(canonical.request().postData()).asJsonObject.get("seal").asBoolean)
        assertEquals(4, JsonParser.parseString(canonical.text()).asJsonObject.getAsJsonArray("items").size())
        assertThat(detail.locator("#country-seal-evidence-loading")).hasCount(0)
        close.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(detail).hasCount(0)
        assertTrue(pageErrors.isEmpty(), "Closing the modal must not crash the parent layout: $pageErrors")
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
    }

    @Test
    @Tag("smoke")
    fun `country seal cards remain fully readable at actual browser double text size`() = withFailureArtifact {
        seedNordicStays()
        page.setViewportSize(360, 800)
        // The real Wasm host derives fontScale from the root element before composing UI.
        page.addInitScript("""(() => {
            const apply = () => {
                if (!document.documentElement) return;
                document.documentElement.style.fontSize = '200%';
                observer.disconnect();
            };
            const observer = new MutationObserver(apply);
            observer.observe(document, {subtree:true, childList:true});
            apply();
        })()""")
        page.navigate("$webBaseUrl/#/explore/collections")
        val nav = page.locator("#main-bottom-navigation")
        nav.waitFor()
        val navTop = requireNotNull(nav.boundingBox()).y
        waitForCollectionsAnchor(page, navTop)
        assertEquals(32.0, (page.evaluate("() => parseFloat(getComputedStyle(document.documentElement).fontSize)") as Number).toDouble())
        val inset = 800.0 - navTop + 8.0
        val withinReach = page.locator("#country-seal-filter-within_reach")
        withinReach.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L,
            timeout = java.time.Duration.ofSeconds(30))
        withinReach.clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
        val nordics = page.locator("#country-seal-tile-nordics")
        val swedish = page.locator("#country-seal-tile-swedish_world")
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
        assertThat(swedish).hasAccessibleName(Pattern.compile("Swedish Trio, 2 of 3, In progress"))
        nordics.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
        val a = requireNotNull(nordics.boundingBox())
        val b = requireNotNull(swedish.boundingBox())
        val actualNavTop = requireNotNull(nav.boundingBox()).y
        // At double text size the 320dp inner section uses three, not four columns.
        assertTrue(a.width >= 90.0 && b.width >= 90.0 && a.height >= 96.0)
        assertTrue(kotlin.math.abs(a.y - b.y) <= 1.0 && kotlin.math.abs(a.height - b.height) <= 1.0)
        assertTrue(listOf(a, b).all { it.x >= 0 && it.x + it.width <= 360 && it.y >= 0 && it.y + it.height <= actualNavTop })
        assertEquals("#/explore/collections", page.evaluate("() => location.hash"))
        captureEvidence("country-seals-one-away-200-360-phone", stable = true)
        assertTrue(pageErrors.isEmpty())
    }

}

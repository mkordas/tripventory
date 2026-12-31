package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ExploreMemberEvidenceWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `collected set member explains its source, returns after edit, shows completed receipt and flags incomplete chains`() =
        withFailureArtifact {
            // Seed two synthetic visits for top World Icons sights so both appear on page 1 of World Icons.
            val sightsResponse = httpClient.send(
                backendRequest("/api/v1/sights/top-1000").GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, sightsResponse.statusCode())
            val sights = JsonParser.parseString(sightsResponse.body()).asJsonArray
                .map { it.asJsonObject }
                .sortedBy { it.get("rank")?.asInt ?: Int.MAX_VALUE }
            assertTrue(sights.size >= 2, "Expected at least two seeded World Icons sights")
            val firstSightId = sights[0].get("geoEntityId").asString
            val firstSightName = sights[0].get("name").asString
            val secondSightId = sights[1].get("geoEntityId").asString

            fun seedVisit(entityId: String, day: String): String {
                val payload = """{"geoEntityId":"$entityId","precision":"EXACT_DAY","startsOn":"$day","endsOn":"$day","clientRequestId":"${UUID.randomUUID()}"}"""
                val res = httpClient.send(
                    backendRequest("/api/v1/visits")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
                assertEquals(201, res.statusCode())
                return JsonParser.parseString(res.body()).asJsonObject.get("id").asString
            }

            val firstVisitId = seedVisit(firstSightId, "2025-05-10")
            seedVisit(secondSightId, "2025-05-12")

            // Create a completed personal collection containing both collected sights.
            val createCollectionRes = httpClient.send(
                backendRequest("/api/v1/collections")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"name":"Synthetic Evidence Set","description":"TV-334 synthetic set"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(201, createCollectionRes.statusCode())
            val collectionId = JsonParser.parseString(createCollectionRes.body()).asJsonObject.get("id").asString
            for (memberId in listOf(firstSightId, secondSightId)) {
                val addRes = httpClient.send(
                    backendRequest("/api/v1/collections/$collectionId/members/$memberId")
                        .PUT(HttpRequest.BodyPublishers.noBody())
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
                assertEquals(204, addRes.statusCode())
            }

            var evidenceBatchRequests = 0
            val inFlightEvidence = AtomicInteger(0)
            fun isEvidenceRequest(request: com.microsoft.playwright.Request) =
                request.method() == "POST" && request.url().endsWith("/api/v1/collections/evidence")
            page.onRequest { request ->
                if (isEvidenceRequest(request)) {
                    evidenceBatchRequests++
                    inFlightEvidence.incrementAndGet()
                }
            }
            page.onRequestFinished { request ->
                if (isEvidenceRequest(request)) {
                    inFlightEvidence.updateAndGet { maxOf(0, it - 1) }
                }
            }
            page.onRequestFailed { request ->
                if (isEvidenceRequest(request)) {
                    inFlightEvidence.updateAndGet { maxOf(0, it - 1) }
                }
            }

            // The card mounts before the visited projection and the deep-link scroll settle.
            // Expand only after both seeded visits are visible in the collection count.
            fun openWorldIcons() {
                waitForCollectionsAnchor(page)
                val progress = page.locator("#world-set-progress-unesco-sights")
                assertThat(progress).containsText(
                    "2 / ${sights.size}",
                    com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(15000.0),
                )
                val toggle = page.locator("#world-set-toggle-unesco-sights")
                toggle.scrollComposeInMainList(minimumStableMillis = 350L)
                assertThat(toggle).hasAttribute("aria-label", "Show items")
                val response = page.waitForResponse({ res -> isEvidenceRequest(res.request()) }) {
                    toggle.clickPaintedControl("main-scroll-list")
                    assertThat(toggle).hasAttribute("aria-label", "Hide items")
                }
                assertEquals(200, response.status())
            }

            page.navigate("$webBaseUrl/#/explore/collections")
            openWorldIcons()
            assertEquals(1, evidenceBatchRequests, "Visible collected members must resolve in one batch call, never per member")

            // The accessibility mirror can report the member while the painted
            // World Icons shelf is still on its earlier, transparent video action.
            // Require the actual colored Why it counts pill before one real click.
            fun openMemberEvidence() {
                val trigger = page.locator("#world-set-member-evidence-unesco-sights-$firstSightId")
                assertThat(trigger).hasText("Why it counts")
                val target = trigger.requirePaintedShelfAction(
                    labelColor = 0x879CF3, fillColor = 0x313B5A, scrollTowardShelf = 1.0,
                )
                page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0)
            }
            // Open the owner-scoped evidence sheet from the collected set member.
            openMemberEvidence()
            val sheet = page.locator("#evidence-sheet")
            sheet.waitFor()
            assertThat(sheet).containsText(firstSightName)
            page.locator("#evidence-primary-reason").waitFor()
            page.locator("#evidence-precision").waitFor()
            page.locator("#evidence-path").waitFor()
            val openSource = page.locator("#evidence-open-source")
            openSource.waitFor()
            captureResponsiveEvidence(
                "explore-evidence-sheet-wide",
                "explore-evidence-sheet-phone",
                sheet,
                phoneBottomInset = 112.0,
                phoneFrame = openSource,
            )

            // Open the visit source, save an edit, and verify Back returns to the exact same Explore set & member.
            openSource.clickComposeInMainList()
            page.waitForCondition { page.url().contains("#/explore/$firstSightId") }
            val saveEdit = page.locator("#visit-edit-save")
            saveEdit.waitFor()
            assertThat(saveEdit).isEnabled()
            val updateRes = page.waitForResponse({ res ->
                res.request().method() == "PATCH" && res.url().endsWith("/api/v1/visits/$firstVisitId")
            }) {
                saveEdit.clickComposeInMainList()
            }
            assertEquals(200, updateRes.status())
            page.locator("#entity-back").clickComposeInMainList()
            page.waitForCondition { page.url().endsWith("#/explore/collections") }
            val restoredSheet = page.locator("#evidence-sheet")
            restoredSheet.waitFor()
            val restoredOpenSource = page.locator("#evidence-open-source")
            restoredOpenSource.waitFor()
            assertThat(restoredSheet).containsText(firstSightName)
            // Prove automatic return before the capture helper can scroll the page.
            page.waitForCondition {
                val bounds = restoredOpenSource.boundingBox() ?: return@waitForCondition false
                val list = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
                bounds.y >= list.y && bounds.y + bounds.height <= list.y + list.height + 1.0
            }
            captureResponsiveEvidence(
                "explore-evidence-return-wide",
                "explore-evidence-return-phone",
                restoredSheet,
                phoneBottomInset = 112.0,
                phoneFrame = restoredOpenSource,
            )
            page.locator("#evidence-sheet-close").clickComposeInMainList()

            // Open the completed personal collection's paged receipt grouped by shared source.
            val receiptTrigger = page.locator("#collection-receipt-$collectionId")
            val receiptAction = receiptTrigger.requirePaintedShelfAction(
                labelColor = 0x879CF3, scrollTowardShelf = -1.0,
            )
            val receiptResponse = page.waitForResponse({ res ->
                res.request().method() == "GET" && res.url().contains("/api/v1/collections/$collectionId/receipt")
            }) {
                page.mouse().click(receiptAction.x + receiptAction.width / 2.0, receiptAction.y + receiptAction.height / 2.0)
            }
            assertEquals(200, receiptResponse.status())
            val receiptSheet = page.locator("#receipt-sheet")
            receiptSheet.waitFor()
            val firstReceiptGroup = page.locator("#receipt-group-$firstVisitId")
            firstReceiptGroup.waitFor()
            captureResponsiveEvidence(
                "explore-evidence-receipt-wide",
                "explore-evidence-receipt-phone",
                firstReceiptGroup,
                phoneBottomInset = 112.0,
                phoneFrame = page.locator("#receipt-open-source-$firstVisitId"),
            )
            page.locator("#receipt-sheet-close").clickComposeInMainList()

            // Verify incomplete evidence chains are shown explicitly as unavailable (preserving the real entity ID).
            page.waitForCondition { inFlightEvidence.get() == 0 }
            page.route("**/api/v1/collections/evidence") { route: Route ->
                val body = """{"items":[{"geoEntityId":"$firstSightId","status":"UNAVAILABLE","unavailableReason":"INCOMPLETE_CHAIN","primary":null,"otherSourceCount":0,"otherSources":[]}]}"""
                route.fulfill(
                    Route.FulfillOptions()
                        .setStatus(200)
                        .setContentType("application/json")
                        .setBody(body),
                )
            }
            page.reload()
            openWorldIcons()
            openMemberEvidence()
            val unavailable = page.locator("#evidence-sheet-unavailable")
            unavailable.waitFor()
            assertThat(unavailable).containsText("Evidence unavailable")
            captureResponsiveEvidence(
                "explore-evidence-incomplete-wide",
                "explore-evidence-incomplete-phone",
                page.locator("#evidence-sheet"),
                phoneBottomInset = 112.0,
                phoneFrame = unavailable,
            )
            page.waitForCondition { inFlightEvidence.get() == 0 }
        }
}

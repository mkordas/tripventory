package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class TripDateCopyWebE2ETest : WebE2ESupport() {
    private data class PartialDateCase(val id: String, val title: String, val dateField: String, val expectedLabel: String)

    private val partialDateCases = listOf(
        PartialDateCase("e70f9000-88d5-4db4-b613-6de332ea5f20", "Known start", "startsOn", "From March 14, 2026"),
        PartialDateCase("e70f9000-88d5-4db4-b613-6de332ea5f21", "Known end", "endsOn", "To March 14, 2026"),
    )
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `copy trip dates writes only the shown dates to the clipboard on a phone`() = withFailureArtifact {
        checkCopy()
        captureEvidence("trip-copy-dates-phone")
    }

    @Test
    @Tag("smoke")
    fun `copy trip dates works on desktop and undated trips have no misleading action`() = withFailureArtifact {
        val undatedId = checkCopy()
        captureEvidence("trip-copy-dates-wide")
        val copy = page.locator("#trip-copy-dates")
        val result = page.locator("#trip-copy-dates-result")
        page.evaluate("() => navigator.clipboard.writeText('keep this')")
        page.evaluate("""
            () => Object.defineProperty(navigator.clipboard, 'writeText', {
                configurable: true,
                value: () => new Promise((_, reject) => {
                    window.finishTripDateCopy = () => reject(new DOMException('Denied', 'NotAllowedError'));
                })
            })
        """.trimIndent())
        try {
            copy.clickComposeInMainList()
            assertThat(copy).isDisabled()
            assertThat(result).hasCount(0)
            page.evaluate("() => window.finishTripDateCopy()")
            assertThat(result).hasText("Couldn’t copy trip dates.")
            assertThat(copy).isEnabled()
            org.junit.jupiter.api.Assertions.assertEquals("keep this", page.evaluate("() => navigator.clipboard.readText()"))
        } finally {
            page.evaluate("() => { window.finishTripDateCopy?.(); delete window.finishTripDateCopy; delete navigator.clipboard.writeText; }")
        }
        copy.clickComposeInMainList()
        page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "March 14, 2026 – March 19, 2026" }
        assertThat(result).hasText("Trip dates copied.")
        page.navigate("$webBaseUrl/#/trips/$undatedId")
        assertThat(page.locator("#road-trip-detail-title")).hasText("Undated journey")
        assertThat(page.locator("#trip-copy-dates")).hasCount(0)

        for (case in partialDateCases) {
            page.navigate("$webBaseUrl/#/trips/${case.id}")
            assertThat(page.locator("#road-trip-detail-title")).hasText(case.title)
            assertThat(page.getByText(case.expectedLabel, Page.GetByTextOptions().setExact(true))).isVisible()
            assertThat(result).hasCount(0)
            copy.clickComposeInMainList()
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == case.expectedLabel }
            assertThat(result).hasText("Trip dates copied.")
        }
    }

    private fun checkCopy(): String {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        val datedId = "e70f9000-88d5-4db4-b613-6de332ea5f18"
        val undatedId = "e70f9000-88d5-4db4-b613-6de332ea5f19"
        fun trip(id: String, title: String, dates: String) =
            """{"id":"$id","activityId":"$id","title":"$title","customTitle":true,"captureMode":"HISTORICAL","status":"COMPLETED","rowVersion":1,"createdAt":"2026-03-19T13:00:00Z","notes":"private notes"$dates}"""
        val dates = ", \"startsOn\":\"2026-03-14\", \"endsOn\":\"2026-03-19\""
        val records = (listOf(trip(datedId, "A private journey", dates), trip(undatedId, "Undated journey", "")) +
            partialDateCases.map { case -> trip(case.id, case.title, ", \"${case.dateField}\":\"2026-03-14\"") })
        val json = records.joinToString(prefix = "[", postfix = "]")
        page.route("**/api/v1/road-trips") { route ->
            if (route.request().method() == "GET") {
                route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(json))
            } else {
                route.resume()
            }
        }
        // These completed trips exist only in the list fixture and have no stops.
        // Leave the real contribution endpoint untouched for every other trip.
        for ((id, record) in (listOf(datedId, undatedId) + partialDateCases.map { it.id }).zip(records)) {
            // These are list-only synthetic historical trips; the new Autopilot
            // projection fetches full details and segments independently.
            page.route("**/api/v1/road-trips/$id?includePoints=true&trackDiscontinuities=true") { route ->
                if (route.request().method() == "GET") {
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(record))
                } else route.resume()
            }
            page.route("**/api/v1/road-trips/$id/segments") { route ->
                if (route.request().method() == "GET") {
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody("[]"))
                } else route.resume()
            }
            page.route("**/api/v1/road-trips/$id/unique-contribution") { route ->
                if (route.request().method() == "GET") {
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                        .setBody("""{"tripId":"$id","countries":[],"cities":[]}"""))
                } else {
                    route.resume()
                }
            }
        }
        page.navigate("$webBaseUrl/#/trips/$datedId")
        assertThat(page.locator("#road-trip-detail-title")).hasText("A private journey")
        val copy = page.locator("#trip-copy-dates")
        assertThat(copy).hasText("Copy trip dates")
        copy.clickComposeInMainList()
        page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "March 14, 2026 – March 19, 2026" }
        assertThat(page.locator("#trip-copy-dates-result")).hasText("Trip dates copied.")
        return undatedId
    }
}

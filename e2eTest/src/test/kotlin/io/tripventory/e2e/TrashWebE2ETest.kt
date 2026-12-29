package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.AriaRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class TrashWebE2ETest : WebE2ESupport() {
    private val expired = "00000000-0000-4000-8000-000000000001"
    private val available = "00000000-0000-4000-8000-000000000002"
    private val listPath = "**/api/v1/activities/trash"
    private val restorePaths = listOf(expired, available).map { "**/api/v1/activities/$it/restore" }
    private var listRequests = 0
    private val restoreRequests = mutableListOf<String>()
    private var pendingRestore: Route? = null

    private fun reply(route: Route, status: Int, json: String, contentType: String = "application/json") {
        route.fulfill(Route.FulfillOptions().setStatus(status).setContentType(contentType).setBody(json))
    }

    private fun withTrashFixture(viaSettings: Boolean = false, block: () -> Unit) {
        val now = Instant.now()
        val deleted = now.minus(29, ChronoUnit.DAYS)
        val purge = now.plus(1, ChronoUnit.HOURS)
        page.route(listPath) { route ->
            assertEquals("GET", route.request().method())
            listRequests++
            reply(route, 200, """[
                {"activityId":"$expired","activityType":"FLIGHT","deletedAt":"$deleted","purgeAfter":"$purge"},
                {"activityId":"$available","activityType":"CAR_TRIP","deletedAt":"$deleted","purgeAfter":"$purge"}
            ]""")
        }
        restorePaths.zip(listOf(expired, available)).forEach { (path, id) ->
            page.route(path) { route ->
                assertEquals("POST", route.request().method())
                check(pendingRestore == null) { "Restore requests must not overlap" }
                restoreRequests += id
                pendingRestore = route
            }
        }
        try {
            if (viaSettings) {
                // In the real entry path a pointer interaction activates the Compose keyboard surface.
                page.navigate("$webBaseUrl/#/overview")
                dismissFirstAtlasForEmptyAccount()
                assertThat(page.locator("#overview-stats")).isVisible()
                val inset = if (requireNotNull(page.viewportSize()).width >= 840) 0.0 else bottomNavigationInset()
                page.locator("#navigation-options").clickCompose(
                    bottomInset = inset, requireWholeBounds = true, minimumStableMillis = 350L,
                )
                page.waitForCondition { page.url().endsWith("#/settings") }
                // During Settings layout changes the next row (About) can move under the pointer.
                assertThat(page.getByText("Offline copy not updated. Retry to save a fresh copy.")).hasCount(0)
                page.locator("#settings-group-data").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
                page.locator("#open-trash").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
                page.waitForCondition { page.url().endsWith("#/trash") }
            } else {
                page.navigate("$webBaseUrl/#/trash")
            }
            assertThat(page.locator("#trash-page").locator("#trash-restore")).hasCount(2)
            block()
        } finally {
            pendingRestore?.let { reply(it, 400, """{"message":"Fixture ended"}""") }
            pendingRestore = null
            restorePaths.forEach { page.unroute(it) }
            page.unroute(listPath)
        }
    }

    private fun finishRestore(status: Int, message: String) {
        page.waitForCondition { pendingRestore != null }
        val route = requireNotNull(pendingRestore)
        pendingRestore = null
        // Match the server problem envelope consumed by apiCallException, not a legacy message field.
        reply(route, status, """{"status":$status,"detail":"$message"}""", "application/problem+json")
    }

    private fun clearExpectedError(status: Int, reason: String) {
        consoleErrors.remove("Failed to load resource: the server responded with a status of $status ($reason)")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `expired Trash item disappears without reloading or hiding the remaining item`() = withFailureArtifact {
        withTrashFixture {
            val trash = page.locator("#trash-page")
            val restore = trash.locator("#trash-restore")
            assertThat(trash.getByText("Flight")).isVisible()
            restore.first().clickComposeInMainList()
            page.waitForCondition { pendingRestore != null }
            assertThat(restore.first()).isDisabled()
            assertThat(restore.last()).isDisabled()
            finishRestore(404, "Deleted activity is no longer available")
            val notice = trash.locator("#trash-notice")
            assertThat(notice).containsText("The item you selected can no longer be restored")
            assertThat(trash.getByText("Flight")).hasCount(0)
            assertThat(trash.getByText("Trip")).isVisible()
            assertThat(restore).hasCount(1)
            assertThat(restore).isEnabled()
            assertEquals(listOf(expired), restoreRequests)
            assertEquals(1, listRequests, "A confirmed expired item must disappear without needing another GET")
            clearExpectedError(404, "Not Found")
            if (evidenceRequested("trash-expired-restore-phone")) {
                notice.scrollComposeIntoView(bottomInset = 88.0)
                captureEvidence("trash-expired-restore-phone")
            }

            restore.clickComposeInMainList()
            finishRestore(404, "Deleted activity is no longer available")
            assertThat(trash.locator("#trash-empty")).isVisible()
            assertThat(restore).hasCount(0)
            assertThat(notice).containsText("can no longer be restored")
            assertEquals(listOf(expired, available), restoreRequests)
            assertEquals(1, listRequests)
            clearExpectedError(404, "Not Found")
        }
    }

    @Test
    @Tag("smoke")
    fun `restore conflict and temporary failure remain retryable`() = withFailureArtifact {
        withTrashFixture {
            val trash = page.locator("#trash-page")
            val restore = trash.locator("#trash-restore")
            val notice = trash.locator("#trash-notice")
            restore.first().clickComposeInMainList()
            finishRestore(409, "Restoring this would overlap another activity")
            assertThat(notice).containsText("overlap another activity")
            assertThat(restore).hasCount(2)
            assertThat(restore.first()).isEnabled()
            clearExpectedError(409, "Conflict")

            restore.first().clickComposeInMainList()
            finishRestore(429, "Try again later")
            assertThat(notice).containsText("Could not restore this item")
            assertThat(restore).hasCount(2)
            assertThat(restore.first()).isEnabled()
            clearExpectedError(429, "Too Many Requests")
            assertEquals(listOf(expired, expired), restoreRequests)
            assertEquals(1, listRequests)
        }
    }

    @Test
    @Tag("smoke")
    fun `keyboard restore expiry keeps focus on Back`() = withFailureArtifact {
        withTrashFixture(viaSettings = true) {
            val trash = page.locator("#trash-page")
            val restore = trash.locator("#trash-restore")
            val notice = trash.locator("#trash-notice")
            // The screen owns initial focus after navigation; Tab must enter its action order.
            assertThat(page.locator("#trash-back-focus-ready")).isVisible()
            page.keyboard().press("Tab")
            assertThat(page.locator("#trash-restore-flight-focus-ready")).isVisible()
            page.keyboard().press("Enter")
            page.waitForCondition { pendingRestore != null }
            assertThat(restore.first()).isDisabled()
            val backFocus = page.locator("#trash-back-focus-ready")
            // Busy disables Restore. The keyboard must already have a stable Back target.
            assertThat(backFocus).isVisible()
            finishRestore(404, "Deleted activity is no longer available")
            assertThat(notice).containsText("can no longer be restored")
            assertThat(trash.getByText("Flight")).hasCount(0)
            assertThat(restore).hasCount(1)
            assertThat(restore).isEnabled()
            assertThat(backFocus).isVisible()
            assertEquals(listOf(expired), restoreRequests)
            assertEquals(1, listRequests)
            clearExpectedError(404, "Not Found")
            captureEvidence("trash-expired-restore-wide")
        }
    }
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone can choose the right flight among same-day Trash rows`() = withFailureArtifact {
        withSameDayFlights {
            captureEvidence("trash-same-day-flights-phone")
            restoreOneSameDayFlight()
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop can choose the right flight among same-day Trash rows`() = withFailureArtifact {
        withSameDayFlights {
            captureEvidence("trash-same-day-flights-wide")
            restoreOneSameDayFlight()
        }
    }

    private fun withSameDayFlights(block: () -> Unit) {
        val deleted = Instant.now().minus(1, ChronoUnit.DAYS)
        val purge = deleted.plus(30, ChronoUnit.DAYS)
        var restored = false
        val cdg = """{"activityId":"$available","activityType":"FLIGHT","deletedAt":"$deleted","purgeAfter":"$purge",
            "flightSummary":{"originCode":"KRK","destinationCode":"CDG","departureDay":"2025-05-01","flightNumber":"AF1879"}}"""
        val fra = """{"activityId":"$expired","activityType":"FLIGHT","deletedAt":"$deleted","purgeAfter":"$purge",
            "flightSummary":{"originCode":"KRK","destinationCode":"FRA","departureDay":"2025-05-01","flightNumber":"LH1363"}}"""
        val recurring = """{"activityId":"00000000-0000-4000-8000-000000000003","activityType":"FLIGHT","deletedAt":"$deleted","purgeAfter":"$purge",
            "flightSummary":{"originCode":"KRK","destinationCode":"CDG","departureDay":"2025-05-03","flightNumber":"AF1879"}}"""
        page.route(listPath) { route -> reply(route, 200, if (restored) "[$fra,$recurring]" else "[$fra,$recurring,$cdg]") }
        val restore = "**/api/v1/activities/$available/restore"
        page.route(restore) { route ->
            assertEquals("POST", route.request().method())
            restored = true
            reply(route, 200, cdg)
        }
        try {
            page.navigate("$webBaseUrl/#/trash")
            assertThat(page.locator("#trash-row").filter(Locator.FilterOptions().setHasText("KRK → FRA"))).isVisible()
            assertThat(page.locator("#trash-row").filter(Locator.FilterOptions().setHasText("KRK → CDG"))).hasCount(2)
            val heading = page.locator("#trash-heading")
            val back = page.locator("#trash-back")
            assertThat(heading).hasText("Trash")
            assertThat(page.getByRole(AriaRole.HEADING, Page.GetByRoleOptions().setName("Trash").setExact(true))).isVisible()
            page.waitForCondition {
                val viewport = page.viewportSize() ?: return@waitForCondition false
                val backBounds = back.boundingBox() ?: return@waitForCondition false
                val headingBounds = heading.boundingBox() ?: return@waitForCondition false
                headingBounds.x >= backBounds.x + backBounds.width + 8.0 &&
                    headingBounds.x + headingBounds.width <= viewport.width + 1.0
            }
            block()
            assertEquals(true, restored)
        } finally {
            page.unroute(restore)
            page.unroute(listPath)
        }
    }

    private fun restoreOneSameDayFlight() {
        val rows = page.locator("#trash-row")
        val target = rows.getByLabel("Restore: KRK → CDG · AF1879 · May 1, 2025", Locator.GetByLabelOptions().setExact(true))
        val recurring = rows.getByLabel("Restore: KRK → CDG · AF1879 · May 3, 2025", Locator.GetByLabelOptions().setExact(true))
        val otherRoute = rows.getByLabel("Restore: KRK → FRA · LH1363 · May 1, 2025", Locator.GetByLabelOptions().setExact(true))
        assertThat(otherRoute).isVisible()
        assertThat(recurring).isVisible()
        target.clickComposeInMainList()
        assertThat(rows).hasCount(2)
        assertThat(target).hasCount(0)
        assertThat(recurring).isVisible()
        assertThat(otherRoute).isVisible()
        assertThat(page.locator("#trash-notice")).containsText("Restored")
    }

}

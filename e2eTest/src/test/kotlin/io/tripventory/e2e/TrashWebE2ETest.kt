package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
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
                page.locator("#navigation-options").clickCompose()
                page.locator("#open-trash").clickCompose()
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

    private fun tabTo(target: Locator) {
        if (target.isVisible()) return
        // A real Tab from a fresh page enters the browser/Compose focus order.
        // Do not focus the first canvas: it need not be the keyboard surface.
        repeat(30) {
            if (target.isVisible()) return
            page.keyboard().press("Tab")
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        }
        assertThat(target).isVisible()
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
            assertThat(notice).containsText("can no longer be restored")
            assertThat(trash.getByText("Flight")).hasCount(0)
            assertThat(trash.getByText("Trip")).isVisible()
            assertThat(restore).hasCount(1)
            assertThat(restore).isEnabled()
            assertEquals(listOf(expired), restoreRequests)
            assertEquals(1, listRequests, "A confirmed expired item must disappear without needing another GET")
            clearExpectedError(404, "Not Found")
            notice.scrollComposeIntoView(bottomInset = 88.0)
            captureEvidence("trash-expired-restore-phone")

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
            tabTo(page.locator("#trash-restore-flight-focus-ready"))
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
}

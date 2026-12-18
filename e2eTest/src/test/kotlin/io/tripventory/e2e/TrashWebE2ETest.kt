package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class TrashWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `expired Trash item disappears without reloading or hiding the remaining item`() = withFailureArtifact {
        val expired = "00000000-0000-4000-8000-000000000001"
        val available = "00000000-0000-4000-8000-000000000002"
        val now = Instant.now()
        val deleted = now.minus(29, ChronoUnit.DAYS)
        val purge = now.plus(1, ChronoUnit.HOURS)
        val listPath = "**/api/v1/activities/trash"
        val restorePath = "**/api/v1/activities/$expired/restore"
        var listRequests = 0
        var restoreRequests = 0
        var pendingRestore: Route? = null
        fun reply(route: Route, status: Int, json: String) {
            route.fulfill(Route.FulfillOptions().setStatus(status).setContentType("application/json").setBody(json))
        }
        page.route(listPath) { route ->
            listRequests++
            reply(route, 200, """[
                {"activityId":"$expired","activityType":"FLIGHT","deletedAt":"$deleted","purgeAfter":"$purge"},
                {"activityId":"$available","activityType":"CAR_TRIP","deletedAt":"$deleted","purgeAfter":"$purge"}
            ]""")
        }
        page.route(restorePath) { route ->
            restoreRequests++
            pendingRestore = route
        }
        try {
            page.navigate("$webBaseUrl/#/trash")
            val trash = page.locator("#trash-page")
            val restore = trash.locator("#trash-restore")
            assertThat(restore).hasCount(2)
            assertThat(trash.getByText("Flight")).isVisible()
            restore.first().clickComposeInMainList()
            page.waitForCondition { pendingRestore != null }
            assertThat(restore.first()).isDisabled()
            assertThat(restore.last()).isDisabled()
            reply(requireNotNull(pendingRestore), 404, """{"message":"Deleted activity is no longer available"}""")
            val notice = trash.locator("#trash-notice")
            assertThat(notice).containsText("can no longer be restored")
            assertThat(trash.getByText("Flight")).hasCount(0)
            assertThat(trash.getByText("Trip")).isVisible()
            assertThat(restore).hasCount(1)
            assertThat(restore).isEnabled()
            assertEquals(1, restoreRequests)
            assertEquals(1, listRequests, "A confirmed expired item must disappear without needing another GET")
            consoleErrors.remove("Failed to load resource: the server responded with a status of 404 (Not Found)")
            notice.scrollComposeIntoView(bottomInset = 88.0)
            captureEvidence("trash-expired-restore-phone")
        } finally {
            page.unroute(restorePath)
            page.unroute(listPath)
        }
    }
}

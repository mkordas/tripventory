package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class GmailImportWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneBookingPreview() = withFailureArtifact {
        exercise(
            { captureEvidence("gmail-consent-phone", stable = true) },
            { captureEvidence("gmail-inbox-phone", stable = true) },
            { captureEvidence("gmail-review-phone", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    fun wideBookingPreview() = withFailureArtifact {
        exercise(
            { captureEvidence("gmail-consent-wide", stable = true) },
            { captureEvidence("gmail-inbox-wide", stable = true) },
            { captureEvidence("gmail-review-wide", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneAttachmentPreview() = withFailureArtifact {
        attachments(
            { captureEvidence("gmail-attachments-consent-phone", stable = true) },
            { captureEvidence("gmail-attachments-inbox-phone", stable = true) },
            { captureEvidence("gmail-attachments-review-phone", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    fun wideAttachmentPreview() = withFailureArtifact {
        attachments(
            { captureEvidence("gmail-attachments-consent-wide", stable = true) },
            { captureEvidence("gmail-attachments-inbox-wide", stable = true) },
            { captureEvidence("gmail-attachments-review-wide", stable = true) },
        )
    }

    private fun attachments(consent: () -> Unit, inbox: () -> Unit, review: () -> Unit) {
        page.navigate("$webBaseUrl/#/settings/privacy")
        click("open")
        click("allow")
        click("start")
        assertThat(control("row-attached_outbound")).hasCount(0)
        assertThat(control("active")).containsText("Daily sync")
        assertThat(control("attachments-off")).containsText("Off")
        // The first sync scrolls the panel into view. Let that settle before the next action.
        frame("attachments-open", "attachments-off")
        click("attachments-open")
        assertThat(control("attachments-scope")).containsText("PDF and calendar")
        frame("attachments-deny", "attachments-scope", "attachments-allow")
        consent()
        click("attachments-deny")
        assertThat(control("attachments-off")).isVisible()
        assertThat(control("row-attached_outbound")).hasCount(0)
        frame("attachments-open", "attachments-off")
        click("attachments-open")
        click("attachments-allow")
        assertThat(control("attachments-unread")).containsText("couldn’t be read")
        frame("attachments-stop", "row-attached_outbound", "row-attached_return", "attachments-on")
        // Now that the notice is above the list, place it just below the header.
        val pane = requireNotNull(page.locator("#settings-detail-pane").boundingBox())
        val notice = requireNotNull(control("attachments-unread").boundingBox())
        page.mouse().move(pane.x + pane.width / 2, pane.y + pane.height / 2)
        page.mouse().wheel(0.0, notice.y - pane.y - 12.0)
        frame("row-attached_return", "attachments-unread", "row-attached_outbound")
        page.mouse().move(1.0, 1.0)
        inbox()
        click("row-attached_return")
        assertThat(control("source")).containsText("From an attachment")
        assertThat(control("plan")).isDisabled()
        click("passenger")
        frame("cancel", "selected", "source", "passenger", "plan")
        review()
        click("plan")
        assertThat(control("planned")).containsText("ZZ 312")
        assertThat(control("row-attached_return")).hasCount(0)
        assertThat(control("row-attached_outbound")).isVisible()
        click("attachments-stop")
        assertThat(control("row-attached_outbound")).hasCount(0)
        assertThat(control("attachments-unread")).hasCount(0)
        assertThat(control("active")).isVisible()
        assertThat(control("row-booking")).isVisible()
    }

    private fun control(tag: String) = page.locator("#gmail-$tag")

    private fun click(tag: String) {
        control(tag).clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 200L)
    }

    // Settings replaces the normal bottom navigation. Prove the actions fit within its actual scrolling pane.
    private fun frame(last: String, vararg required: String) {
        control(last).scrollComposeIntoView(bottomInset = 12.0, minimumStableMillis = 350L)
        val pane = page.locator("#settings-detail-pane")
        page.waitForCondition {
            val area = pane.boundingBox() ?: return@waitForCondition false
            val viewport = requireNotNull(page.viewportSize())
            val bottom = minOf(viewport.height - 12.0, area.y + area.height)
            (required.toList() + last).all {
                val box = control(it).boundingBox() ?: return@all false
                box.width > 0 && box.height > 0 && box.y >= maxOf(0.0, area.y) &&
                    box.y + box.height <= bottom && box.x >= 0 && box.x + box.width <= viewport.width
            }
        }
    }

    private fun exercise(consent: () -> Unit, inbox: () -> Unit, review: () -> Unit) {
        var requests = 0
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            val flightRoute = path.contains("/api/v1/flights") || path.contains("/api/v1/imports/flights/")
            if (path.contains("gmail", ignoreCase = true) || path.contains("/mailbox") ||
                path.contains("accounts.google.com") || (flightRoute && request.method() != "GET")
            ) requests++
        }
        page.navigate("$webBaseUrl/#/settings/privacy")
        assertThat(control("demo")).containsText("No Gmail access")
        click("open")
        assertThat(control("scope")).containsText("whole mailbox")
        frame("deny", "scope", "allow")
        consent()
        click("deny")
        assertThat(control("denied")).containsText("File import is still available")
        assertThat(control("start")).hasCount(0)
        click("open")
        click("allow")
        assertThat(control("paused")).containsText("Paused")
        assertThat(control("inbox")).hasCount(0)
        click("start")
        assertThat(control("active")).containsText("Daily sync")
        assertThat(control("last")).containsText("latest check failed")
        frame("row-cancellation", "active", "last", "pause", "row-booking", "row-possible_match")
        inbox()
        click("pause")
        assertThat(control("paused")).isVisible()
        click("row-booking")
        assertThat(control("plan")).isDisabled()
        click("passenger")
        assertThat(control("plan")).isEnabled()
        frame("cancel", "selected", "passenger", "plan")
        review()
        click("cancel")
        click("row-booking")
        assertThat(control("plan")).isDisabled()
        click("passenger")
        click("plan")
        assertThat(control("planned")).containsText("ZZ 105")
        assertThat(control("row-booking")).hasCount(0)
        click("row-possible_match")
        assertThat(control("selected")).containsText("Possible duplicate")
        assertThat(control("plan")).hasCount(0)
        click("dismiss")
        click("row-cancellation")
        assertThat(control("selected")).containsText("Cancellation notice")
        assertThat(control("plan")).hasCount(0)
        click("dismiss")
        assertThat(control("planned")).containsText("planned")
        click("disconnect")
        click("cancel")
        assertThat(control("row-rebooking")).isVisible()
        click("disconnect")
        click("erase")
        assertThat(control("erased")).containsText("All sample data was deleted")
        assertThat(control("planned")).hasCount(0)
        assertThat(control("inbox")).hasCount(0)
        check(requests == 0) { "A preview attempted provider access or a flight write" }
    }
}

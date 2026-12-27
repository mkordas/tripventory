package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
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
    fun phoneOlderSearch() = withFailureArtifact {
        olderSearch(
            { captureEvidence("gmail-history-consent-phone", stable = true) },
            { captureEvidence("gmail-history-progress-phone", stable = true) },
            { captureEvidence("gmail-history-gap-phone", stable = true) },
            { captureEvidence("gmail-history-review-phone", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    fun wideOlderSearch() = withFailureArtifact {
        olderSearch(
            { captureEvidence("gmail-history-consent-wide", stable = true) },
            { captureEvidence("gmail-history-progress-wide", stable = true) },
            { captureEvidence("gmail-history-gap-wide", stable = true) },
            { captureEvidence("gmail-history-review-wide", stable = true) },
        )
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

    // Frame both adjacent controls in the actual Settings pane, then verify their
    // physical order (not a source/DOM order assumption).
    private fun assertBefore(earlier: String, later: String) {
        frame(later, earlier)
        val first = requireNotNull(control(earlier).boundingBox())
        val second = requireNotNull(control(later).boundingBox())
        assertTrue(first.y + first.height <= second.y, "$earlier must appear above $later without overlap")
    }

    private fun olderSearch(
        consent: () -> Unit, progress: () -> Unit, gap: () -> Unit, review: () -> Unit,
    ) = withoutProviderAccess {
        page.navigate("$webBaseUrl/#/settings/privacy")
        click("open")
        click("allow")
        assertThat(control("older")).hasCount(0)
        click("start")
        assertThat(control("row-older_past")).hasCount(0)
        click("older")
        // The period is part of the consent, so nothing is chosen in advance.
        assertThat(control("search")).isDisabled()
        click("cancel")
        assertThat(control("search-status")).hasCount(0)
        click("older")
        click("period-five_years")
        assertThat(control("search")).isEnabled()
        frame("cancel", "period", "period-year", "period-five_years", "period-all", "search")
        consent()
        click("search")
        assertThat(control("search-status")).containsText("Sample search · Past 5 years · Searching")
        assertThat(control("range-waiting")).containsText("March 10, 2022 – September 11, 2026")
        frame("remove-search", "search-status", "range-checked", "range-waiting", "pause-search")
        progress()
        assertBefore("remove-search", "row-booking")
        assertThat(control("remove-search")).containsText("Cancel search")
        click("pause-search")
        assertThat(control("search-status")).containsText("Sample search · Past 5 years · Search paused")
        assertThat(control("active")).containsText("Daily sync")
        click("resume-search")
        click("finish-search")
        assertThat(control("search-status")).containsText("Sample search · Past 5 years · Finished with a gap")
        assertThat(control("range-gap")).containsText("July 14, 2026 – August 12, 2026")
        frame("remove-search", "search-status", "range-gap", "search-note", "resume-search")
        gap()
        assertBefore("remove-search", "row-booking")
        assertBefore("row-older_past", "disconnect")
        assertBefore("disconnect", "close")
        click("resume-search")
        assertThat(control("search-status")).containsText("Sample search · Past 5 years · Search finished")
        assertThat(control("range-gap")).hasCount(0)
        click("row-older_past")
        assertThat(control("past")).containsText("doesn’t show whether you flew")
        assertThat(control("plan")).isDisabled()
        frame("cancel", "selected", "past", "passenger", "plan")
        review()
        click("cancel")
        click("row-older_upcoming")
        click("passenger")
        click("plan")
        assertThat(control("planned-older_upcoming")).containsText("ZZ 318")
        click("remove-search")
        click("delete-search")
        assertThat(control("search-status")).hasCount(0)
        assertThat(control("row-older_past")).hasCount(0)
        assertThat(control("row-booking")).hasCount(1)
        assertThat(control("planned-older_upcoming")).hasCount(1)
        assertThat(control("active")).containsText("Daily sync")
    }

    private fun exercise(consent: () -> Unit, inbox: () -> Unit, review: () -> Unit) = withoutProviderAccess {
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
        assertBefore("row-cancellation", "older")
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
        assertThat(control("planned-booking")).containsText("ZZ 105")
        assertThat(control("row-booking")).hasCount(0)
        click("row-possible_match")
        assertThat(control("selected")).containsText("Possible duplicate")
        assertThat(control("plan")).hasCount(0)
        click("dismiss")
        click("row-cancellation")
        assertThat(control("selected")).containsText("Cancellation notice")
        assertThat(control("plan")).hasCount(0)
        click("dismiss")
        assertThat(control("planned-booking")).containsText("planned")
        click("disconnect")
        click("cancel")
        assertThat(control("row-rebooking")).isVisible()
        click("disconnect")
        click("erase")
        assertThat(control("erased")).containsText("All sample data was deleted")
        assertThat(control("planned-booking")).hasCount(0)
        assertThat(control("inbox")).hasCount(0)
    }

    private fun withoutProviderAccess(scenario: () -> Unit) {
        var requests = 0
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            val flightRoute = path.contains("/api/v1/flights") || path.contains("/api/v1/imports/flights/")
            if (path.contains("gmail", ignoreCase = true) || path.contains("/mailbox") ||
                path.contains("accounts.google.com") || (flightRoute && request.method() != "GET")
            ) requests++
        }
        scenario()
        check(requests == 0) { "A preview attempted provider access or a flight write" }
    }
}

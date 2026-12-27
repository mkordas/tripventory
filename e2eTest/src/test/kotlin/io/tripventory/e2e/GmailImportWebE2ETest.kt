package io.tripventory.e2e

import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.BoundingBox
import com.microsoft.playwright.Page
import kotlin.math.abs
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

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun phoneAttachmentPreview() = withFailureArtifact {
        attachments(
            { captureEvidence("gmail-attachments-consent-phone", stable = true) },
            { captureEvidence("gmail-attachments-controls-phone", stable = true) },
            { captureEvidence("gmail-attachments-inbox-phone", stable = true) },
            { captureEvidence("gmail-attachments-review-phone", stable = true) },
            { captureEvidence("gmail-attachments-revoked-phone", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    fun wideAttachmentPreview() = withFailureArtifact {
        attachments(
            { captureEvidence("gmail-attachments-consent-wide", stable = true) },
            { captureEvidence("gmail-attachments-controls-wide", stable = true) },
            { captureEvidence("gmail-attachments-inbox-wide", stable = true) },
            { captureEvidence("gmail-attachments-review-wide", stable = true) },
            { captureEvidence("gmail-attachments-revoked-wide", stable = true) },
            wide = true,
        )
    }

    private fun attachments(
        consent: () -> Unit, controls: () -> Unit, inbox: () -> Unit, review: () -> Unit, revoked: () -> Unit,
        wide: Boolean = false,
    ) = withoutProviderAccess {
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
        assertThat(control("attachments-on")).containsText("Sample preview")
        assertThat(control("attachments-stop")).containsText("sample suggestions")
        assertThat(control("review-heading")).containsText("sample notice")
        // Frame the active permission and its revoke controls before the notice list, not the last row.
        frame("attachments-stop", "attachments-on")
        val pane = requireNotNull(page.locator("#settings-detail-pane").boundingBox())
        val status = requireNotNull(control("attachments-on").boundingBox())
        page.mouse().move(pane.x + pane.width / 2, pane.y + pane.height / 2)
        // Wide controls evidence starts higher in the panel than the inbox: include the
        // actual accessible attachment heading and keep the last attachment row below
        // the pane so the subsequent inbox framing must reveal more content.
        page.mouse().wheel(0.0, status.y - pane.y - if (wide) 250.0 else 12.0)
        val requiredControls = mutableListOf("attachments-on", "attachments-stop", "disconnect", "close", "attachments-unread", "review-heading")
        if (wide) requiredControls.add(0, "attachments-heading")
        frame("row-booking", *requiredControls.toTypedArray())
        if (wide) {
            val area = requireNotNull(page.locator("#settings-detail-pane").boundingBox())
            val heading = requireNotNull(control("attachments-heading").boundingBox())
            val bottom = minOf(requireNotNull(page.viewportSize()).height - 12.0, area.y + area.height)
            assertTrue(heading.y >= maxOf(0.0, area.y) && heading.y + heading.height <= bottom)
            val lastAttachment = control("row-attached_return").boundingBox()
            assertTrue(lastAttachment == null || lastAttachment.y + lastAttachment.height > bottom,
                "Wide controls evidence must frame permission and leave a distinct inbox reveal")
        }
        val ordered = listOf("attachments-on", "attachments-stop", "disconnect", "close", "attachments-unread", "review-heading", "row-booking")
        ordered.zipWithNext().forEach { (earlier, later) ->
            val a = requireNotNull(control(earlier).boundingBox())
            val b = requireNotNull(control(later).boundingBox())
            assertTrue(a.y + a.height <= b.y, "$earlier must appear above $later without overlap")
        }
        assertTrue(requireNotNull(control("attachments-stop").boundingBox()).height >= 48)
        assertTrue(requireNotNull(control("disconnect").boundingBox()).height >= 48)
        page.mouse().move(1.0, 1.0)
        controls()
        // The unread notice and permission are proven above; these are the two
        // actual legs, separately framed without cropping behind the fixed toolbar.
        val outbound = control("row-attached_outbound")
        val inbound = control("row-attached_return")
        assertThat(outbound).hasCount(1)
        assertThat(inbound).hasCount(1)
        assertThat(outbound).containsText("ZZ 311")
        assertThat(inbound).containsText("ZZ 312")
        assertThat(outbound).containsText("From a sample attachment")
        assertThat(inbound).containsText("From a sample attachment")
        frame("row-attached_return", "row-attached_outbound")
        assertTrue(requireNotNull(outbound.boundingBox()).height >= 48)
        assertTrue(requireNotNull(inbound.boundingBox()).height >= 48)
        page.mouse().move(1.0, 1.0)
        inbox()
        click("row-attached_return")
        assertThat(control("source")).containsText("From a sample attachment")
        assertThat(control("plan")).isDisabled()
        click("passenger")
        frame("cancel", "selected", "source", "passenger", "plan")
        review()
        click("plan")
        assertThat(control("planned-attached_return")).containsText("ZZ 312")
        assertThat(control("row-attached_return")).hasCount(0)
        assertThat(control("row-attached_outbound")).isVisible()
        click("attachments-stop")
        assertThat(control("row-attached_outbound")).hasCount(0)
        assertThat(control("attachments-unread")).hasCount(0)
        assertThat(control("active")).isVisible()
        assertThat(control("row-booking")).isVisible()
        assertThat(control("planned-attached_return")).containsText("ZZ 312")
        // Revocation keeps the explicitly planned sample leg but disposed attachments never replay.
        assertThat(control("attachments-off")).containsText("Off")
        frame("attachments-open", "attachments-off")
        page.mouse().move(1.0, 1.0)
        revoked()
        click("attachments-open")
        click("attachments-allow")
        assertThat(control("row-attached_outbound")).hasCount(0)
        assertThat(control("row-attached_return")).hasCount(0)
        assertThat(control("planned-attached_return")).containsText("ZZ 312")
    }

    @Test
    @Tag("smoke")
    fun `sample attachment revocation and older search deletion never remove each other or approved plans`() = withFailureArtifact {
        withoutProviderAccess {
            page.navigate("$webBaseUrl/#/settings/privacy")
            click("open")
            click("allow")
            click("start")
            assertThat(control("row-attached_outbound")).hasCount(0)
            assertThat(control("row-older_past")).hasCount(0)
            click("attachments-open")
            click("attachments-allow")
            click("older")
            click("period-five_years")
            click("search")
            assertThat(control("search-status")).containsText("Sample search")
            assertThat(control("attachments-on")).containsText("Sample preview")
            assertBefore("remove-search", "row-booking")
            click("row-attached_outbound")
            assertThat(control("source")).containsText("From a sample attachment")
            click("passenger")
            click("plan")
            click("row-older_upcoming")
            click("passenger")
            click("plan")
            assertThat(control("planned-attached_outbound")).containsText("ZZ 311")
            assertThat(control("planned-older_upcoming")).containsText("ZZ 318")
            click("remove-search")
            click("delete-search")
            assertThat(control("search-status")).hasCount(0)
            assertThat(control("row-older_past")).hasCount(0)
            assertThat(control("row-attached_return")).hasCount(1)
            assertThat(control("attachments-on")).containsText("Sample preview")
            assertThat(control("planned-older_upcoming")).hasCount(1)
            click("older")
            click("period-all")
            click("search")
            assertThat(control("row-older_upcoming")).hasCount(0)
            assertThat(control("row-older_past")).hasCount(1)
            click("attachments-stop")
            assertThat(control("row-attached_return")).hasCount(0)
            assertThat(control("attachments-unread")).hasCount(0)
            assertThat(control("search-status")).containsText("Sample search")
            assertThat(control("row-older_past")).hasCount(1)
            assertThat(control("row-booking")).hasCount(1)
            assertThat(control("active")).containsText("Daily sync")
            assertThat(control("planned-attached_outbound")).hasCount(1)
            assertThat(control("planned-older_upcoming")).hasCount(1)
            click("attachments-open")
            click("attachments-allow")
            assertThat(control("row-attached_outbound")).hasCount(0)
            assertThat(control("row-attached_return")).hasCount(0)
            assertThat(control("search-status")).containsText("Sample search")
            click("disconnect")
            assertThat(control("purge")).containsText("No requests were sent to Google.")
            click("erase")
            assertThat(control("planned-attached_outbound")).hasCount(0)
            assertThat(control("planned-older_upcoming")).hasCount(0)
            assertThat(control("search-status")).hasCount(0)
            assertThat(control("attachments-on")).hasCount(0)
        }
    }

    private fun control(tag: String) = if (tag == "attachments-heading") {
        page.getByRole(com.microsoft.playwright.options.AriaRole.HEADING, Page.GetByRoleOptions().setName("Booking attachments").setExact(true))
    } else page.locator("#gmail-$tag")

    private fun click(tag: String) {
        control(tag).clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 200L)
    }

    // Settings replaces the normal bottom navigation. Prove the actions fit within its actual scrolling pane.
    private fun frame(last: String, vararg required: String) {
        control(last).scrollComposeIntoView(bottomInset = 12.0, minimumStableMillis = 350L)
        val pane = page.locator("#settings-detail-pane")
        val tags = (required.toList() + last).distinct()
        val deadline = System.nanoTime() + 15_000_000_000L
        var anchor: List<BoundingBox>? = null
        var stableSince = 0L
        var diagnostic = "controls unavailable"
        fun same(a: BoundingBox, b: BoundingBox) =
            abs(a.x - b.x) < 1 && abs(a.y - b.y) < 1 && abs(a.width - b.width) < 1 && abs(a.height - b.height) < 1
        while (System.nanoTime() < deadline) {
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
            val area = pane.boundingBox() ?: continue
            val viewport = requireNotNull(page.viewportSize())
            val top = maxOf(0.0, area.y)
            val bottom = minOf(viewport.height - 12.0, area.y + area.height)
            val boxes = tags.mapNotNull { control(it).takeIf { target -> target.count() == 1 }?.boundingBox() }
            if (boxes.size != tags.size || boxes.any { it.width <= 0 || it.height <= 0 }) {
                anchor = null
                continue
            }
            val groupTop = boxes.minOf { it.y }
            val groupBottom = boxes.maxOf { it.y + it.height }
            diagnostic = "pane=$top..$bottom, group=$groupTop..$groupBottom, tags=$tags"
            val fits = boxes.all {
                it.y >= top && it.y + it.height <= bottom && it.x >= 0 && it.x + it.width <= viewport.width
            }
            if (fits) {
                val positions = listOf(area) + boxes
                if (anchor?.zip(positions)?.all { (a, b) -> same(a, b) } != true) {
                    anchor = positions
                    stableSince = System.nanoTime()
                }
                if (System.nanoTime() - stableSince >= 350_000_000L) return
                continue
            }
            anchor = null
            check(groupBottom - groupTop <= bottom - top) { "Settings evidence cannot fit without clipping: $diagnostic" }
            // The final control can already be visible while the heading is
            // under the fixed Settings toolbar. Move the entire group, not just
            // that last control, using the real scroll pane and one wheel step.
            val delta = ((groupTop + groupBottom) / 2 - (top + bottom) / 2)
                .coerceIn(-(bottom - top) * 0.6, (bottom - top) * 0.6)
            page.mouse().move(area.x + 12.0, (top + bottom) / 2)
            page.mouse().wheel(0.0, delta)
            val before = boxes.last().y
            try {
                page.waitForCondition({
                    control(last).boundingBox()?.let { abs(it.y - before) >= 1 } == true
                }, Page.WaitForConditionOptions().setTimeout(650.0))
            } catch (_: TimeoutError) {
                // Re-read actual geometry before any next wheel step.
            }
        }
        error("Settings evidence did not settle with all controls visible: $diagnostic")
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
        assertThat(control("purge")).containsText("No requests were sent to Google.")
        assertThat(control("revoke")).containsText("For a future real connection")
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

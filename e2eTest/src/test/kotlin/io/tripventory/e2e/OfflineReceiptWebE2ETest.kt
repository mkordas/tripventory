package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class OfflineReceiptWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `a late committed date history receipt settles without dismissal or another write`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        // Hold only delivery of the real IndexedDB completion. The browser still
        // writes the manifest and chunks, and runs its normal failure handlers.
        page.addInitScript(
            """
            window.dateReceipts = [];
            window.dateManifests = 0;
            const put = IDBObjectStore.prototype.put;
            IDBObjectStore.prototype.put = function (value, key) {
                const request = put.apply(this, arguments);
                if (key === 'tripventory.store.cache.local.flights_date_only.manifest') {
                    window.dateManifests++;
                    this.transaction.addEventListener('complete', function (event) {
                        event.stopImmediatePropagation();
                        const notify = this.oncomplete;
                        window.dateReceipts.push(() => notify.call(this, event));
                    }, { once: true });
                }
                return request;
            };
            """.trimIndent()
        )
        page.navigate("$webBaseUrl/#/overview")
        page.waitForCondition { page.evaluate("window.dateReceipts.length > 0") == true }
        val warning = page.locator("#error-banner-message")
        val message = "Offline copy not confirmed. Retry to save a fresh copy."
        warning.waitFor()
        assertThat(warning).hasText(message)
        page.locator("#overview-stats").waitFor()
        captureEvidence("offline-receipt-wide")
        page.setViewportSize(390, 844)
        page.getByText("Awards").waitFor()
        assertThat(warning).hasText(message)
        captureEvidence("offline-receipt-phone")
        val writes = page.evaluate("window.dateManifests")
        assertTrue((writes as Number).toInt() > 0)
        page.evaluate("() => window.dateReceipts.splice(0).forEach(notify => notify())")
        page.locator("#offline-copy-notice").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        assertThat(warning).hasCount(0)
        assertTrue(writes == page.evaluate("window.dateManifests"), "A receipt must never retry the write")
        requireSeededAirportEmblem()
    }
}

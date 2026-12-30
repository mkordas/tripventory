package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AviationCollectionWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `browse the full catalogue and inspect a Dreamliner`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        page.locator("#aircraft-filter-all").clickComposeInMainList()
        // The inline clear button (×) renders inside the collection-search testTag,
        // so textContent() is "B78×" rather than exactly "B78".
        val search = page.locator("#collection-search")
        for (attempt in 1..3) {
            if (search.textContent().orEmpty().contains("B78")) break
            search.clickComposeInMainList()
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            page.keyboard().insertText("B78")
            val synced = runCatching {
                assertThat(search).containsText(
                    "B78",
                    com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(3000.0)
                )
            }.isSuccess
            if (synced) break
        }
        assertThat(search).containsText("B78")
        val item = page.locator("#aircraft-card-B788")
        item.waitFor()
        captureResponsiveEvidence("aviation-fleet-wide", "aviation-fleet-phone", item, phoneBottomInset = 100.0)
        item.clickComposeInMainList()
        val hero = page.locator("#aircraft-passport-hero")
        hero.waitFor()
        assertThat(page.locator("#aircraft-passport-screen")).isVisible()
        captureResponsiveEvidence("aviation-passport-wide", "aviation-passport-phone", hero, phoneBottomInset = 100.0)
        page.locator("#aircraft-passport-back").clickComposeInMainList()
        assertThat(item).isVisible()
    }
}

package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Offline attributed catalogue translations in Settings -> About (TV-1163):
 * verifies mixed human, automatic Google-translated (with official linked badge), and authored-source
 * fallback copy on phone and wide viewports, locale switching, and zero provider requests.
 */
class CatalogueAttributionWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone shows mixed human automatic and fallback attribution offline and updates on locale switch`() = withFailureArtifact {
        var providerRequests = 0
        context.route("**/*translate.google*") { route ->
            providerRequests++
            route.abort()
        }
        context.route("**/*translate.googleapis.com*") { route ->
            providerRequests++
            route.abort()
        }

        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "de");""")
        page.navigate("$webBaseUrl/#/settings/about")

        assertThat(page.locator("#settings-about-section")).isVisible()
        assertThat(page.locator("#settings-about-cloud-translation-link")).isVisible()
        assertThat(page.locator("#catalogue-attribution-sample")).isVisible()

        // Human German copy: no Google badge.
        assertThat(page.locator("#catalogue-fixture-human-body")).containsText("Alpiner Gratweg")
        assertThat(page.locator("#catalogue-fixture-human-google-badge")).hasCount(0)

        // Automatic German copy: official Google Translate badge adjacent.
        assertThat(page.locator("#catalogue-fixture-automatic-body")).containsText("Steinerner Küstenleuchtturm")
        val badge = page.locator("#catalogue-fixture-automatic-google-badge")
        assertThat(badge).isVisible()

        // Authored-source fallback: English text, no Google badge.
        assertThat(page.locator("#catalogue-fixture-fallback-body")).containsText("Terraced limestone amphitheater")
        assertThat(page.locator("#catalogue-fixture-fallback-locale")).containsText("EN")
        assertThat(page.locator("#catalogue-fixture-fallback-google-badge")).hasCount(0)

        badge.scrollIntoViewIfNeeded()
        captureEvidence("catalogue-attribution-phone")

        // Switch locale to Polish (editorial in fixture policy): automatic badge disappears, copy updates offline.
        page.navigate("$webBaseUrl/#/settings/language")
        page.locator("#settings-language-pl").clickCompose()
        page.navigate("$webBaseUrl/#/settings/about")
        assertThat(page.locator("#catalogue-fixture-automatic-body")).containsText("Kamienna latarnia morska")
        assertThat(page.locator("#catalogue-fixture-automatic-google-badge")).hasCount(0)
        assertThat(page.locator("#catalogue-fixture-human-body")).containsText("Górski szlak graniowy")
        assertThat(page.locator("#catalogue-fixture-fallback-body")).containsText("Terraced limestone amphitheater")
        assertEquals(0, providerRequests, "Offline catalogue attribution must make zero translation provider requests")
    }

    @Test
    @Tag("smoke")
    fun `wide shows disclosure and mixed offline attribution with zero provider requests`() = withFailureArtifact {
        var providerRequests = 0
        context.route("**/*translate.google*") { route ->
            providerRequests++
            route.abort()
        }
        context.route("**/*translate.googleapis.com*") { route ->
            providerRequests++
            route.abort()
        }

        page.addInitScript("""localStorage.setItem("tripventory.ui.language", "de");""")
        page.navigate("$webBaseUrl/#/settings/about")

        assertThat(page.locator("#settings-two-pane")).isVisible()
        assertThat(page.locator("#settings-about-cloud-translation-link")).isVisible()
        assertThat(page.locator("#catalogue-attribution-sample")).isVisible()
        assertThat(page.locator("#catalogue-fixture-human-google-badge")).hasCount(0)
        assertThat(page.locator("#catalogue-fixture-automatic-google-badge")).isVisible()
        assertThat(page.locator("#catalogue-fixture-fallback-google-badge")).hasCount(0)

        captureEvidence("catalogue-attribution-wide")
        assertEquals(0, providerRequests, "Offline catalogue attribution must make zero translation provider requests")
    }
}

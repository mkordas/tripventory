package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.settings.SettingsAboutSection
import io.tripventory.shared.resources.AttributedCatalogueText
import io.tripventory.shared.resources.GoogleTranslateAttribution
import io.tripventory.shared.resources.TranslationMethod
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
@Suppress("DEPRECATION")
class CatalogueAttributedTextJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `public About keeps translation disclosure without a developer fixture`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides strings,
                    LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) = Unit }
                ) {
                    SettingsAboutSection(showAttributionFixture = false)
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val tags = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
            assertTrue("settings-about-cloud-translation-link" in tags)
            assertFalse("catalogue-attribution-sample" in tags)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `google translated text renders adjacent linked badge at 200 percent scale while human and fallback omit badge`() {
        val width = 360
        val height = 700
        val strings = UiStrings(UiLanguages.fromTag("de"))
        val openedUrls = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }
        val human = AttributedCatalogueText(
            text = "Alpiner Gratweg über dem Gletschertal.",
            locale = "de",
            sourceLocale = "en",
            method = TranslationMethod.HUMAN
        )
        val google = AttributedCatalogueText(
            text = "Steinerner Küstenleuchtturm an der Hafeneinfahrt.",
            locale = "de",
            sourceLocale = "en",
            method = TranslationMethod.GOOGLE
        )
        val fallback = AttributedCatalogueText(
            text = "Terraced limestone amphitheater.",
            locale = "en",
            sourceLocale = "en",
            method = TranslationMethod.SOURCE
        )

        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalDensity provides density,
                    LocalUiStrings provides strings,
                    LocalUriHandler provides uriHandler
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        AttributedCatalogueTextView(content = human, tagPrefix = "human-item")
                        AttributedCatalogueTextView(content = google, tagPrefix = "google-item")
                        AttributedCatalogueTextView(content = fallback, tagPrefix = "fallback-item")
                        AttributedCatalogueTextView(
                            content = google,
                            tagPrefix = "unsupported-item",
                            supportsAttribution = false,
                            authoredSourceFallback = "Stone coastal lighthouse."
                        )
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }

            val googleBadge = nodes.singleOrNull {
                it.config.getOrNull(SemanticsProperties.TestTag) == "google-item-google-badge"
            }
            assertNotNull(googleBadge, "Google-translated copy must render the official adjacent badge")
            val badgeDesc = googleBadge.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            assertTrue(badgeDesc.contains("Google Translate"), "Badge requires accessible Google Translate description: $badgeDesc")
            val badgeBounds = googleBadge.boundsInRoot
            assertTrue(badgeBounds.height >= 48f, "Badge touch target must be at least 48dp tall: $badgeBounds")
            assertTrue(
                badgeBounds.left >= 0f && badgeBounds.right <= width.toFloat(),
                "Badge must not overflow horizontally at 200% text scale: $badgeBounds"
            )

            // Human, fallback, and unsupported-surface items must NEVER display a Google badge.
            assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "human-item-google-badge" })
            assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "fallback-item-google-badge" })
            assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "unsupported-item-google-badge" })

            val unsupportedBody = nodes.single {
                it.config.getOrNull(SemanticsProperties.TestTag) == "unsupported-item-body"
            }
            val unsupportedText = unsupportedBody.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
            assertEquals("Stone coastal lighthouse.", unsupportedText)

            // Clicking the Google badge opens the official Google Translate web destination.
            scene.sendPointerEvent(PointerEventType.Press, badgeBounds.center, timeMillis = 100L, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, badgeBounds.center, timeMillis = 180L, type = PointerType.Touch)
            scene.render(64_000_000L).close()
            assertEquals(listOf(GoogleTranslateAttribution.GOOGLE_TRANSLATE_URL), openedUrls)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `bundled offline attribution fixture loads all seven locales with mixed provenance`() = runBlocking {
        val pack = assertNotNull(loadOfflineAttributionFixturePack(), "Bundled offline attribution fixture must load")

        val deHuman = assertNotNull(pack.lookup(FIXTURE_KEY_HUMAN, "de"))
        assertFalse(deHuman.isGoogleTranslated)
        assertEquals("de", deHuman.locale)

        val deAuto = assertNotNull(pack.lookup(FIXTURE_KEY_AUTOMATIC, "de"))
        assertTrue(deAuto.isGoogleTranslated)
        assertEquals("de", deAuto.locale)
        assertEquals("de-x-mtfrom-en", deAuto.htmlLangTag())

        val plAuto = assertNotNull(pack.lookup(FIXTURE_KEY_AUTOMATIC, "pl"))
        assertFalse(plAuto.isGoogleTranslated, "Polish is editorial in the fixture policy and must not be attributed to Google")
        assertEquals("pl", plAuto.locale)

        val deFallback = assertNotNull(pack.lookup(FIXTURE_KEY_FALLBACK, "de"))
        assertFalse(deFallback.isGoogleTranslated)
        assertEquals("en", deFallback.locale)
        assertTrue(deFallback.isFallbackFor("de"))
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

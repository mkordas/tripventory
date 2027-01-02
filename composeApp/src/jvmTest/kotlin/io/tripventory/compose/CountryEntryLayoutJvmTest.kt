package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countryprofile.ClockEntryTiles
import io.tripventory.compose.countryprofile.EntryDocuments
import io.tripventory.compose.countryprofile.HomeChoice
import io.tripventory.compose.countryprofile.PassportPicker
import io.tripventory.compose.countryprofile.TravellerDirectory
import io.tripventory.shared.countryprofile.EntryOutcome
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class CountryEntryLayoutJvmTest {
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @AfterTest
    fun cleanSkiko() { clearSkikoComposeImplementation() }

    @Test
    fun narrowEntryDocumentsDoNotClipAtTwoHundredPercent() {
        for (outcome in listOf(EntryOutcome.UNKNOWN, EntryOutcome.PASSPORT_E_VISA, EntryOutcome.ID_ONLY_OR_PASSPORT)) {
            val density = Density(1f, 2f)
            val scene = ImageComposeScene(width = 140, height = 220, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density) { EntryDocuments(outcome, availableWidth = 140.dp) }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val documents = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "cp-entry-documents" }
                val parts = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cp-entry-document-") == true }
                val expectedTags = when (outcome) {
                    EntryOutcome.UNKNOWN -> setOf("cp-entry-document-id", "cp-entry-document-passport", "cp-entry-document-stamp")
                    EntryOutcome.PASSPORT_E_VISA -> setOf("cp-entry-document-passport", "cp-entry-document-stamp")
                    else -> setOf("cp-entry-document-id", "cp-entry-document-passport")
                }
                assertEquals(expectedTags, parts.map { it.config[SemanticsProperties.TestTag] }.toSet(), outcome.name)
                assertEquals(expectedTags.size, parts.size, outcome.name)
                for (part in parts) {
                    val bounds = part.boundsInRoot
                    val parent = documents.boundsInRoot
                    assertTrue(bounds.width > 0 && bounds.height > 0 &&
                        bounds.left >= parent.left && bounds.right <= 140f && bounds.bottom <= 220f,
                        "$outcome document must remain visible: $bounds")
                    if (part.config[SemanticsProperties.TestTag] == "cp-entry-document-stamp") {
                        val layouts = mutableListOf<TextLayoutResult>()
                        assertTrue(part.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true,
                            "$outcome stamp must expose its rendered text")
                        val layout = layouts.single()
                        val value = layout.layoutInput.text.text
                        assertEquals("VISA", value, outcome.name)
                        assertCompleteVisibleText(part, layout, outcome.name)
                    }
                }
                val allText = nodes.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
                val expectedText = when (outcome) {
                    EntryOutcome.UNKNOWN -> setOf("VISA", "?")
                    EntryOutcome.PASSPORT_E_VISA -> setOf("VISA")
                    else -> setOf("/")
                }
                val actualText = allText.flatMap { node ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true,
                        "$outcome text must expose its layout")
                    layouts.forEach { assertCompleteVisibleText(node, it, outcome.name) }
                    layouts.map { it.layoutInput.text.text }
                }
                assertEquals(expectedText, actualText.toSet(), outcome.name)
            } finally { scene.close() }
        }
    }

    @Test
    fun actualClockAndEntryTilesMeasureEqualHeightWithoutSubcomposeIntrinsics() {
        for ((width, fontScale) in listOf(360 to 2f, 900 to 1f)) {
            val density = Density(1f, fontScale)
            val scene = ImageComposeScene(width = width, height = 480, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density) {
                        ClockEntryTiles("12:45", "2 h", "Dhaka", "Visa required",
                            EntryOutcome.PASSPORT_E_VISA, onClock = {}, onEntry = {})
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                fun node(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                val clock = node("cp-tile-clock").boundsInRoot
                val entry = node("cp-tile-entry").boundsInRoot
                val passport = node("cp-entry-document-passport").boundsInRoot
                val stamp = node("cp-entry-document-stamp").boundsInRoot
                assertTrue(clock.height >= 108f && kotlin.math.abs(clock.height - entry.height) <= 1f)
                assertTrue(clock.right <= entry.left && entry.right <= width)
                for (part in listOf(passport, stamp)) {
                    assertTrue(part.left >= entry.left && part.right <= entry.right &&
                        part.top >= entry.top && part.bottom <= entry.bottom)
                }
                if (fontScale > 1.3f) assertTrue(stamp.top >= passport.bottom)
                else assertTrue(stamp.left >= passport.right - 5f)
            } finally { scene.close() }
        }
    }

    @Test
    fun passportPickerKeepsSearchAndLongOptionUsableAt360AndTwoHundredPercent() {
        val density = Density(1f, 2f)
        val strings = UiStrings(UiLanguages.fromTag("de"))
        val directory = TravellerDirectory(listOf(
            HomeChoice("DEU", "DE", "EUR", "Europe/Berlin", null, null, emptyList(),
                "Deutschland — synthetischer langer Ländernamen", "DE")
        ))
        val scene = ImageComposeScene(width = 360, height = 800, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        PassportPicker(directory, emptyList(), onSave = { error("Initial display must not save") }, onClose = {})
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            for (tag in listOf("cp-passport-search", "cp-passport-DE")) {
                val node = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                val bounds = node.touchBoundsInRoot
                assertTrue(bounds.height >= 48f && bounds.left >= 0f && bounds.right <= 360f && bounds.top >= 0f && bounds.bottom <= 800f,
                    "$tag must keep a full touch target: $bounds")
                val layouts = mutableListOf<TextLayoutResult>()
                if (node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true) {
                    assertTrue(layouts.none { it.hasVisualOverflow }, "Option text must wrap, not clip")
                }
            }
        } finally { scene.close() }
    }

    private fun assertCompleteVisibleText(node: SemanticsNode, layout: TextLayoutResult, context: String) {
        val bounds = node.boundsInRoot
        val value = layout.layoutInput.text.text
        // Skia sometimes reports the paragraph constraint as overflow even
        // when the actual glyph lines fit. Check complete laid-out text against
        // both the raster and visible node dimensions, with one pixel of rounding.
        val width = minOf(bounds.width, layout.size.width.toFloat())
        val height = minOf(bounds.height, layout.size.height.toFloat())
        val complete = layout.lineCount > 0 &&
            layout.getLineEnd(layout.lineCount - 1) == value.length &&
            !layout.multiParagraph.didExceedMaxLines &&
            (0 until layout.lineCount).all { line ->
                !layout.isLineEllipsized(line) && layout.getLineLeft(line) >= -1f &&
                    layout.getLineTop(line) >= -1f && layout.getLineRight(line) <= width + 1f &&
                    layout.getLineBottom(line) <= height + 1f
            }
        assertTrue(complete && bounds.left >= 0f && bounds.top >= 0f &&
            bounds.right <= 140f && bounds.bottom <= 220f &&
            bounds.width >= node.size.width - 1 && bounds.height >= node.size.height - 1,
            "$context clipped '$value': bounds=$bounds, layout=${layout.size}, " +
                "lines=${(0 until layout.lineCount).map { line -> listOf(layout.getLineLeft(line),
                    layout.getLineTop(line), layout.getLineRight(line), layout.getLineBottom(line)) }}")
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

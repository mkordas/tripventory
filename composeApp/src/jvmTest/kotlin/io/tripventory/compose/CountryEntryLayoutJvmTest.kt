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
import io.tripventory.compose.countryprofile.EntryDocuments
import io.tripventory.compose.countryprofile.HomeChoice
import io.tripventory.compose.countryprofile.PassportPicker
import io.tripventory.compose.countryprofile.TravellerDirectory
import io.tripventory.shared.countryprofile.EntryOutcome
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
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
                    CompositionLocalProvider(LocalDensity provides density) { EntryDocuments(outcome) }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val documents = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "cp-entry-documents" }
                val parts = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("cp-entry-document-") == true }
                assertTrue(parts.size >= 2)
                for (part in parts) {
                    val bounds = part.boundsInRoot
                    val parent = documents.boundsInRoot
                    assertTrue(bounds.width > 0 && bounds.height > 0 &&
                        bounds.left >= parent.left && bounds.right <= 140f && bounds.bottom <= 220f,
                        "$outcome document must remain visible: $bounds")
                    val layouts = mutableListOf<TextLayoutResult>()
                    if (part.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true) {
                        assertTrue(layouts.none { it.hasVisualOverflow })
                    }
                }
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

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

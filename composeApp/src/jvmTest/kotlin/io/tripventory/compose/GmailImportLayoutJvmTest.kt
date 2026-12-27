package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.tripventory.compose.imports.gmail.GmailImportPreview
import io.tripventory.compose.imports.gmail.PreviewAction
import io.tripventory.compose.imports.gmail.SampleNotice
import io.tripventory.compose.imports.gmail.SamplePeriod
import io.tripventory.compose.settings.gmail.GmailPreviewCard
import io.tripventory.compose.settings.gmail.GmailText
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class GmailImportLayoutJvmTest {
    @Test
    fun narrowSettingsColumnWrapsAtDoubleTextSize() {
        val consent = GmailImportPreview().act(PreviewAction.OPEN)
        val account = consent.act(PreviewAction.ALLOW).act(PreviewAction.START)
        val choice = account.act(PreviewAction.CHOOSE_PERIOD).choose(SamplePeriod.FIVE_YEARS)
        val search = choice.act(PreviewAction.SEARCH)
        val density = Density(1f, 2f)
        registerSkikoComposeImplementation()
        try {
            for (code in listOf("pl", "de", "fr")) {
                val strings = UiStrings(UiLanguages.fromTag(code))
                for (state in listOf(
                    consent, account, account.review(SampleNotice.BOOKING), account.act(PreviewAction.DISCONNECT),
                    choice, search, search.act(PreviewAction.FINISH_SEARCH), search.act(PreviewAction.REMOVE_SEARCH),
                    search.review(SampleNotice.OLDER_PAST),
                )) {
                    // The surrounding Settings pane scrolls vertically, with 16 dp margins on a 360 dp phone.
                    val scene = ImageComposeScene(width = 328, height = 720, density = density) {
                        TripventoryTheme {
                            CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                                Column(Modifier.verticalScroll(rememberScrollState())) {
                                    GmailPreviewCard(state, {}, {}, {})
                                }
                            }
                        }
                    }
                    try {
                        scene.render(0L).close()
                        scene.render(32_000_000L).close()
                        val layouts = mutableListOf<TextLayoutResult>()
                        fun inspect(node: SemanticsNode) {
                            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                            node.children.forEach(::inspect)
                        }
                        scene.semanticsOwners.forEach { inspect(it.unmergedRootSemanticsNode) }
                        assertTrue(layouts.size >= 5, "Missing content in ${state.step}")
                        if (state === consent) {
                            assertTrue(layouts.any { it.layoutInput.text.text == strings.text(GmailText.DENY) })
                        }
                        layouts.forEach { layout ->
                            assertTrue(!layout.hasVisualOverflow,
                                "Clipped $code text: ${layout.layoutInput.text} at ${layout.size}, " +
                                    "constraints ${layout.layoutInput.constraints}"
                            )
                        }
                    } finally {
                        scene.close()
                    }
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}

package io.tripventory.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlagCollectionFilterJvmTest {
    @Test
    fun `tier filtering follows the filter not the open flag`() {
        registerSkikoComposeImplementation()
        try {
            val countries = listOf(
                OverviewStatsCountryDto(isoAlpha2 = "PL", name = "Poland", geoEntityId = "poland", annualVisitors = 10_000_000),
                OverviewStatsCountryDto(isoAlpha2 = "FR", name = "France", geoEntityId = "france", annualVisitors = 50_000),
            )
            val tiers = mutableStateOf(emptySet<CountryRarity>())
            val selected = mutableStateOf<String?>(null)
            val scene = ImageComposeScene(width = 390, height = 300) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("en"))) {
                        FlagCollection(countries, tiers.value, { tiers.value = it }, selected.value, { selected.value = it })
                    }
                }
            }
            try {
                fun tags(): List<SemanticsNode> = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                fun node(tag: String) = tags().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun click(tag: String) {
                    assertTrue(node(tag).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                }
                fun visibleFlags() = tags().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                    .filter { it == "overview-flag-FR" || it == "overview-flag-PL" }.toSet()

                scene.render(0L).close()
                assertEquals(setOf("overview-flag-FR", "overview-flag-PL"), visibleFlags())
                click("overview-flag-tier-epic")
                scene.render(32_000_000L).close()
                assertEquals(setOf("overview-flag-FR"), visibleFlags())

                click("overview-flag-FR")
                scene.render(64_000_000L).close()
                assertEquals("france", selected.value)
                assertEquals(setOf("overview-flag-FR"), visibleFlags())

                click("overview-flag-tier-epic")
                scene.render(96_000_000L).close()
                assertEquals(setOf("overview-flag-FR", "overview-flag-PL"), visibleFlags())
            } finally {
                scene.close()
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        children.forEach { yieldAll(it.subtree()) }
    }
}

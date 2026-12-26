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
import io.tripventory.compose.achievements.Trophy
import io.tripventory.compose.achievements.TrophyCard
import io.tripventory.compose.explore.CollectionMemberMetadata
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.RarityTier
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class CollectorLayoutJvmTest {
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @AfterTest
    fun cleanupSkiko() { clearSkikoComposeImplementation() }

    @Test
    fun longTitleDistanceAndSharedPropertyWrapAtDoubleTextSize() {
        val tier = AchievementTierDto(RarityTier.COMMON, threshold = 25000)
        val family = AchievementFamilyDto(
            familyId = "flight_distance", titleKey = "Zurückgelegte Flugstrecke",
            setId = "TEST_DISTANCE", resolved = true, collected = 12345, tiers = listOf(tier),
        )
        val countries = listOf(
            CountryItemDto("example-pl", "Polska", mapKey = "POL", flagEmoji = "🇵🇱"),
            CountryItemDto("example-by", "Białoruś", mapKey = "BLR", flagEmoji = "🇧🇾"),
        ).associateBy { it.name }
        val detail = "Białoruś, Polska\nUNESCO · Przyroda"
        val density = Density(1f, fontScale = 2f)
        val scene = ImageComposeScene(width = 360, height = 1400, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides UiStrings(UiLanguages.fromTag("de")),
                    LocalDensity provides density,
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp)) {
                        TrophyCard(trophy = Trophy(family, tier))
                        Column(Modifier.fillMaxWidth().padding(start = 80.dp, end = 16.dp)) {
                            CollectionMemberMetadata(detail, "Białoruś, Polska", countries)
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            val texts = nodes.mapNotNull { node ->
                val text = node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text
                    ?: return@mapNotNull null
                if (text == family.titleKey || text == detail || " / " in text) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    assertTrue(!layouts.single().hasVisualOverflow, "Clipped text at 200%: $text")
                    assertTrue(node.boundsInRoot.width > 0f && node.boundsInRoot.height > 0f)
                }
                text
            }
            assertTrue(family.titleKey in texts && detail in texts && texts.any { " / " in it })
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

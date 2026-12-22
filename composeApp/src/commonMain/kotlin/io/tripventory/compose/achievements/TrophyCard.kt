package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.shared.domain.RarityTier
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.labelKey
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory

/** One tier of one Achievement family: title, tier badge, the threshold and whether it is unlocked. */
@Composable
internal fun TrophyCard(trophy: Trophy, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val tier = trophy.tier
    val accent = tier.tier.accent()
    Card(
        modifier = modifier.fillMaxWidth()
            .testTag("trophy-${trophy.family.familyId}-${tier.tier.name.lowercase()}"),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (tier.unlocked) accent else MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val count = trophy.family.collected
            val showProgress = !tier.unlocked && count != null && tier.threshold > 0
            val progress = when {
                tier.unlocked -> 1f
                showProgress && count != null -> (count.toFloat() / tier.threshold).coerceIn(0f, 1f)
                else -> null
            }
            val meterTag = if (showProgress) {
                Modifier.testTag("trophy-progress-${trophy.family.familyId}-${tier.tier.name.lowercase()}")
            } else Modifier
            Box(Modifier.size(40.dp).then(meterTag), contentAlignment = Alignment.Center) {
                if (progress != null) TrophyMeter(tier.tier, progress)
                else RarityBadge(tier.tier, muted = true)
            }
            Column(Modifier.weight(1f)) {
                val title = strings.text(trophy.family.titleKey)
                Text(
                    if (showProgress) title else strings.text("achievements.trophy_title_threshold", title, tier.threshold),
                    fontWeight = FontWeight.SemiBold
                )
                if (showProgress && count != null) {
                    Text("$count / ${tier.threshold}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (tier.unlocked || count == null) {
                    Text(
                        strings.text(if (tier.unlocked) UiTextAchievements.UNLOCKED else UiTextAchievements.LOCKED),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tier.unlocked && tier.evidenceArt.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 8.dp)
                            .testTag("trophy-member-art-${trophy.family.familyId}-${tier.tier.name.lowercase()}")
                    ) {
                        tier.evidenceArt.forEach { art ->
                            PlaceArt(
                                artKey = art.artKey,
                                category = CollectibleCategory.fromPlaceCode(art.categoryCode),
                                state = InkState.INKED,
                                size = 32.dp,
                                reducedMotion = true,
                                readyTestTag = "trophy-evidence-art-${art.id}",
                                contentDescription = strings.text(
                                    UiTextAchievements.MEMBER_ART,
                                    art.name ?: strings.text(trophy.family.titleKey)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Each cell represents one sixth of the target. An empty cell has no ink. */
@Composable
private fun TrophyMeter(rarity: RarityTier, progress: Float) {
    val label = LocalUiStrings.current.text(rarity.labelKey())
    val accent = rarity.accent()
    Canvas(
        Modifier.size(40.dp, 16.dp).testTag("rarity-badge-${rarity.name.lowercase()}")
            .semantics { contentDescription = label }
            .progressSemantics(progress)
    ) {
        val stroke = 1.dp.toPx()
        val inset = stroke / 2f
        drawRoundRect(
            color = accent, topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(size.height / 2f), style = Stroke(stroke),
        )
        val cells = 6
        val edge = 4.dp.toPx()
        val gap = 1.5.dp.toPx()
        val width = (size.width - 2 * edge - (cells - 1) * gap) / cells
        scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
            repeat(cells) { index ->
                val fraction = (progress * cells - index).coerceIn(0f, 1f)
                if (fraction > 0f) {
                    drawRoundRect(
                        color = accent, topLeft = Offset(edge + index * (width + gap), 3.dp.toPx()),
                        size = Size(width * fraction, size.height - 6.dp.toPx()),
                        cornerRadius = CornerRadius(1.dp.toPx()),
                    )
                }
            }
        }
    }
}

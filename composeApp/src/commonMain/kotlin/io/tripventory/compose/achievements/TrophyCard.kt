package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier

/** One tier of one Achievement family: title, tier badge, the threshold and whether it is unlocked. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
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
            TrophyIllustration(trophy.family.familyId)
            Column(Modifier.weight(1f)) {
                val title = strings.text(trophy.family.titleKey) +
                    (trophy.family.periodYear?.let { " · $it" } ?: "")
                Text(
                    if (showProgress || trophy.family.familyId.startsWith("cabin_under_")) title
                    else strings.text("achievements.trophy_title_threshold", title, tier.threshold),
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (progress != null) {
                        Box(meterTag) { TrophyMeter(tier.tier, progress) }
                    } else {
                        RarityBadge(tier.tier, muted = true)
                    }
                    if (showProgress && count != null) {
                        Text("$count / ${tier.threshold}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(
                            strings.text(if (tier.unlocked) UiTextAchievements.UNLOCKED else UiTextAchievements.LOCKED),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (tier.unlocked && tier.evidenceArt.isNotEmpty()) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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

/** Clip the full capsule at the exact ratio, with no minimum fill or quantisation. */
@Composable
private fun TrophyMeter(rarity: RarityTier, progress: Float) {
    val label = LocalUiStrings.current.text(rarity.labelKey())
    val accent = rarity.accent()
    Canvas(
        Modifier.size(72.dp, 14.dp).testTag("rarity-badge-${rarity.name.lowercase()}")
            .semantics { contentDescription = label }
            .progressSemantics(progress)
    ) {
        val stroke = 1.dp.toPx()
        val inset = stroke / 2f
        val radius = CornerRadius(size.height / 2f)
        drawRoundRect(
            color = accent, topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = radius, style = Stroke(stroke),
        )
        if (progress > 0f) {
            scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
                val inner = Size(size.width - 2 * stroke, size.height - 2 * stroke)
                clipRect(right = stroke + inner.width * progress) {
                    drawRoundRect(color = accent, topLeft = Offset(stroke, stroke), size = inner, cornerRadius = radius)
                }
            }
        }
    }
}

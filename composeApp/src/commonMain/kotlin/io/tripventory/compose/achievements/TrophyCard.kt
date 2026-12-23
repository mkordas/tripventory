package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.labelKey
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.domain.RarityTier

internal const val FLIGHT_DISTANCE_FAMILY_ID = "flight_distance"

internal fun formatTrophyTitle(family: AchievementFamilyDto, strings: UiStrings): String {
    val base = strings.text(family.titleKey)
    val year = family.periodYear ?: return base
    return if (base.contains(year.toString())) base else "$base · $year"
}

internal fun formatTrophyValue(familyId: String, value: Int, strings: UiStrings): String {
    val formatted = strings.integer(value.toLong())
    return if (familyId == FLIGHT_DISTANCE_FAMILY_ID) {
        "$formatted ${strings.text(UiTextAchievements.UNIT_KM)}"
    } else {
        formatted
    }
}

internal fun tabularStyle(base: TextStyle): TextStyle = base.copy(fontFeatureSettings = "tnum")

/**
 * Compact achievement card with a calm, thin gradient progress bar and inline tier pips.
 * Tapping opens [TrophyDetailDialog] with the full "How to earn" guide and milestone ladder.
 */
@Composable
internal fun TrophyCard(
    trophy: Trophy,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val family = trophy.family
    val tier = trophy.tier
    val accent = tier.tier.accent()
    val count = family.collected
    val showProgress = !tier.unlocked && count != null && tier.threshold > 0
    val progress = when {
        tier.unlocked -> 1f
        showProgress && count != null -> (count.toFloat() / tier.threshold).coerceIn(0f, 1f)
        else -> null
    }
    val meterTag = if (showProgress) {
        Modifier.testTag("trophy-progress-${family.familyId}-${tier.tier.name.lowercase()}")
    } else Modifier
    val borderColor = if (tier.unlocked) {
        accent.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val metaText = when {
        showProgress && count != null -> {
            val current = strings.integer(count.toLong())
            val target = formatTrophyValue(family.familyId, tier.threshold, strings)
            "$current / $target"
        }
        tier.unlocked -> {
            "${strings.text(tier.tier.labelKey())} · ${strings.text(UiTextAchievements.UNLOCKED)}"
        }
        else -> strings.text(UiTextAchievements.LOCKED)
    }
    val shape = RoundedCornerShape(16.dp)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .testTag("trophy-${family.familyId}-${tier.tier.name.lowercase()}"),
        shape = shape,
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Box {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrophyIllustration(family.familyId, width = 54.dp, height = 43.dp, cornerRadius = 10.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatTrophyTitle(family, strings),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (onClick != null) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if (progress != null) {
                        Box(modifier = meterTag.fillMaxWidth()) {
                            TrophyMeter(rarity = tier.tier, progress = progress, height = 5.dp)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (tier.unlocked) accent else accent.copy(alpha = 0.45f))
                            )
                            Text(
                                text = metaText,
                                style = tabularStyle(MaterialTheme.typography.labelSmall),
                                color = if (tier.unlocked) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (tier.unlocked && tier.evidenceArt.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.testTag(
                                    "trophy-member-art-${family.familyId}-${tier.tier.name.lowercase()}"
                                ),
                            ) {
                                tier.evidenceArt.take(3).forEach { art ->
                                    PlaceArt(
                                        artKey = art.artKey,
                                        category = CollectibleCategory.fromPlaceCode(art.categoryCode),
                                        state = InkState.INKED,
                                        size = 20.dp,
                                        reducedMotion = true,
                                        readyTestTag = "trophy-evidence-art-${art.id}",
                                        contentDescription = strings.text(
                                            UiTextAchievements.MEMBER_ART,
                                            art.name ?: strings.text(family.titleKey)
                                        ),
                                    )
                                }
                            }
                        } else if (family.tiers.size > 1) {
                            TierPips(tiers = family.tiers, activeTier = tier.tier)
                        }
                    }
                }
            }
            // The action is a sibling, not the ancestor of named artwork and progress semantics.
            // This preserves the actual full-card tap target and independently readable evidence.
            if (onClick != null) {
                Box(
                    Modifier.matchParentSize()
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics {
                            contentDescription = formatTrophyTitle(family, strings)
                            stateDescription = metaText
                        }
                        .testTag("trophy-open-${family.familyId}-${tier.tier.name.lowercase()}")
                )
            }
        }
    }
}

/**
 * Refined, calm progress bar: whisper-quiet rounded track with a soft rarity gradient fill.
 * Zero heavy stroke and exact proportional width (no minimum fill or quantization).
 */
@Composable
internal fun TrophyMeter(
    rarity: RarityTier,
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 5.dp,
) {
    val label = LocalUiStrings.current.text(rarity.labelKey())
    val accent = rarity.accent()
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val clamped = progress.coerceIn(0f, 1f)
    val fillStart = accent.copy(alpha = if (clamped >= 1f) 0.85f else 0.65f)
    val fillEnd = accent

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .testTag("rarity-badge-${rarity.name.lowercase()}")
            .semantics { contentDescription = label }
            .progressSemantics(clamped)
    ) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius,
        )
        if (clamped > 0f) {
            val fillWidth = (size.width * clamped).coerceAtLeast(0f)
            scale(scaleX = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, scaleY = 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(fillStart, fillEnd),
                        startX = 0f,
                        endX = fillWidth.coerceAtLeast(1f),
                    ),
                    topLeft = Offset.Zero,
                    size = Size(fillWidth, size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

/** Ultra-compact inline dots showing earned, active, and remaining tiers on multi-tier cards. */
@Composable
private fun TierPips(tiers: List<AchievementTierDto>, activeTier: RarityTier) {
    val mutedColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tiers.sortedBy { it.threshold }.forEach { t ->
            val dotColor = when {
                t.unlocked -> t.tier.accent()
                t.tier == activeTier -> t.tier.accent().copy(alpha = 0.45f)
                else -> mutedColor
            }
            Box(
                modifier = Modifier
                    .size(if (t.tier == activeTier && !t.unlocked) 6.dp else 4.5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}

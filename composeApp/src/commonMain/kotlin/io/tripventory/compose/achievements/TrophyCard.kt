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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

/** Industry-standard monochrome / muted treatment for unearned trophies. */
internal fun trophyArtFilter(unlocked: Boolean, inProgress: Boolean): Pair<ColorFilter?, Float> = when {
    unlocked -> null to 1f
    inProgress -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.28f) }) to 0.65f
    else -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) to 0.34f
}

/**
 * Industry-standard compact vertical badge tile designed for responsive multi-column grids
 * (3 columns on phones, 4–6 on tablets/desktop). Unearned trophies are greyed out; multi-tier
 * families show a clear numeric `earned/total` pill (e.g. `0/6`, `2/6`) instead of cryptic dots.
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
    val inProgress = !tier.unlocked && (count ?: 0) > 0
    val showProgress = !tier.unlocked && count != null && tier.threshold > 0
    val progress = when {
        tier.unlocked -> 1f
        showProgress && count != null -> (count.toFloat() / tier.threshold).coerceIn(0f, 1f)
        else -> null
    }
    val meterTag = if (showProgress) {
        Modifier.testTag("trophy-progress-${family.familyId}-${tier.tier.name.lowercase()}")
    } else Modifier
    val borderColor = when {
        tier.unlocked -> accent.copy(alpha = 0.55f)
        inProgress -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val (artFilter, artAlpha) = trophyArtFilter(tier.unlocked, inProgress)
    val earnedTiers = family.tiers.count { it.unlocked }
    val totalTiers = family.tiers.size
    val metaText = when {
        showProgress && count != null -> {
            val current = strings.integer(count.toLong())
            val target = formatTrophyValue(family.familyId, tier.threshold, strings)
            "$current / $target"
        }
        tier.unlocked -> strings.text(UiTextAchievements.UNLOCKED)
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
        colors = CardDefaults.cardColors(
            containerColor = if (tier.unlocked) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
            }
        ),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Subtle top radial rarity glow strictly for unlocked badges
            if (tier.unlocked) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(accent.copy(alpha = 0.16f), Color.Transparent)
                            )
                        )
                )
            }

            // Unmistakable numeric tier counter (e.g. "0/6", "2/6") on multi-tier families
            if (totalTiers > 1) {
                val badgeBg = if (earnedTiers > 0) {
                    accent.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                }
                val badgeFg = if (earnedTiers > 0) {
                    accent
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBg)
                        .padding(horizontal = 5.dp, vertical = 1.5.dp)
                        .testTag("trophy-tier-count-${family.familyId}"),
                ) {
                    Text(
                        text = "$earnedTiers/$totalTiers",
                        style = tabularStyle(MaterialTheme.typography.labelSmall),
                        fontWeight = if (earnedTiers > 0) FontWeight.SemiBold else FontWeight.Medium,
                        color = badgeFg,
                        maxLines = 1,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TrophyIllustration(
                    familyId = family.familyId,
                    width = 56.dp,
                    height = 45.dp,
                    cornerRadius = 11.dp,
                    colorFilter = artFilter,
                    alpha = artAlpha,
                )
                Text(
                    text = formatTrophyTitle(family, strings),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (tier.unlocked) FontWeight.SemiBold else FontWeight.Medium,
                    color = when {
                        tier.unlocked -> MaterialTheme.colorScheme.onSurface
                        inProgress -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                    },
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (progress != null) {
                    Box(modifier = meterTag.fillMaxWidth().padding(horizontal = 2.dp)) {
                        TrophyMeter(rarity = tier.tier, progress = progress, height = 4.dp)
                    }
                }
                if (tier.unlocked && tier.evidenceArt.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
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
                                size = 18.dp,
                                reducedMotion = true,
                                readyTestTag = "trophy-evidence-art-${art.id}",
                                contentDescription = strings.text(
                                    UiTextAchievements.MEMBER_ART,
                                    art.name ?: strings.text(family.titleKey)
                                ),
                            )
                        }
                    }
                } else {
                    Text(
                        text = metaText,
                        style = tabularStyle(MaterialTheme.typography.labelSmall),
                        color = when {
                            tier.unlocked -> accent
                            inProgress -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        },
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            // Keep the full-tile action a sibling of artwork and progress semantics.
            // A clickable ancestor merges those descendants on Web and hides named evidence.
            if (onClick != null) {
                Box(
                    Modifier.matchParentSize()
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics {
                            // Rarity is visual on the tile, but its accessible action still
                            // names the tier; state remains distinct from the label.
                            contentDescription = "${formatTrophyTitle(family, strings)} · ${strings.text(tier.tier.labelKey())}"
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
    height: Dp = 4.dp,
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

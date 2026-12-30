package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

@Composable
internal fun TrophyCard(
    trophy: Trophy,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    /** Set by a grid row of equal-height tiles: the status footer then sits on the tile's bottom edge. */
    fillHeight: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val family = trophy.family
    val tier = trophy.tier
    val tierAccent = tier.tier.accent()
    val count = family.collected
    val inProgress = !tier.unlocked && (count ?: 0) > 0
    val showProgress = !tier.unlocked && count != null && tier.threshold > 0
    val nextTier = if (tier.unlocked) family.tiers.firstOrNull { !it.unlocked } else null
    val meterTag = if (showProgress) {
        Modifier.testTag("trophy-progress-${family.familyId}-${tier.tier.name.lowercase()}")
    } else Modifier
    val borderWidth = if (tier.unlocked && tier.tier >= RarityTier.RARE) 1.5.dp else 1.dp
    val borderColor = when {
        tier.unlocked -> tierAccent.copy(alpha = if (tier.tier >= RarityTier.LEGENDARY) 0.72f else 0.50f)
        inProgress -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val metaText = when {
        showProgress -> {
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
        border = BorderStroke(borderWidth, borderColor),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
    ) {
        val stretch = if (fillHeight) Modifier.fillMaxHeight() else Modifier
        // Two title lines at the current text scale, so one- and two-line names share a baseline grid.
        val titleSlot = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.lineHeight.toDp() * 2 }
        Box(modifier = Modifier.fillMaxWidth().then(stretch)) {
            Column(stretch, horizontalAlignment = Alignment.CenterHorizontally) {
                TrophyIllustration(
                    family.familyId,
                    Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 8.dp)
                        .aspectRatio(1.25f).clip(RoundedCornerShape(12.dp)),
                    earned = tier.unlocked,
                )
                Box(
                    Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, end = 12.dp).heightIn(min = titleSlot),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = formatTrophyTitle(family, strings),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
                if (fillHeight) Spacer(Modifier.weight(1f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (tier.unlocked) {
                        Text(
                            text = strings.text(tier.tier.labelKey()),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = tierAccent,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("trophy-current-tier-${family.familyId}"),
                        )
                    }
                    // One fixed-height slot for every state, so tier labels and meters line up across a row.
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(min = TROPHY_STATUS_SLOT),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom),
                    ) {
                        when {
                            tier.unlocked && tier.evidenceArt.isNotEmpty() -> Row(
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
                                        size = 28.dp,
                                        reducedMotion = true,
                                        readyTestTag = "trophy-evidence-art-${art.id}",
                                        contentDescription = strings.text(
                                            UiTextAchievements.MEMBER_ART,
                                            art.name ?: strings.text(family.titleKey)
                                        ),
                                    )
                                }
                            }
                            nextTier != null && count != null && nextTier.threshold > 0 -> TrophyStatus(
                                rarity = nextTier.tier,
                                progress = count.toFloat() / nextTier.threshold,
                                text = "${strings.integer(count.toLong())} / ${formatTrophyValue(family.familyId, nextTier.threshold, strings)}",
                                meterModifier = Modifier.testTag(
                                    "trophy-next-progress-${family.familyId}-${nextTier.tier.name.lowercase()}"
                                ),
                            )
                            // The top tier closes with a full meter and the tally that earned it.
                            tier.unlocked && nextTier == null && count != null && tier.threshold > 0 -> TrophyStatus(
                                rarity = tier.tier,
                                progress = 1f,
                                // Past the threshold only the real count is shown; a "n / n" would understate it.
                                text = formatTrophyValue(family.familyId, count, strings).let { total ->
                                    if (count == tier.threshold) "${strings.integer(count.toLong())} / $total" else total
                                },
                                meterModifier = Modifier.testTag("trophy-complete-${family.familyId}"),
                            )
                            showProgress -> TrophyStatus(
                                rarity = tier.tier,
                                progress = count.toFloat() / tier.threshold,
                                text = metaText,
                                meterModifier = meterTag,
                                emphasized = inProgress,
                            )
                            else -> Text(
                                text = metaText,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            // Tier-colored faceted emblem whose arm count matches the tier (1..6) for every badge.
            TierEmblem(
                tier = tier.tier,
                earned = tier.unlocked,
                size = if (tier.unlocked) 34.dp else 30.dp,
                medallion = true,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .testTag("trophy-tier-emblem-${family.familyId}"),
            )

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

private val TROPHY_STATUS_SLOT = 28.dp

/** The meter and its tally, drawn the same way for every tile state that has a count. */
@Composable
private fun TrophyStatus(
    rarity: RarityTier,
    progress: Float,
    text: String,
    meterModifier: Modifier,
    emphasized: Boolean = false,
) {
    Box(meterModifier.fillMaxWidth()) {
        TrophyMeter(rarity = rarity, progress = progress, height = 6.dp)
    }
    Text(
        text = text,
        style = tabularStyle(MaterialTheme.typography.labelMedium),
        color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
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
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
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

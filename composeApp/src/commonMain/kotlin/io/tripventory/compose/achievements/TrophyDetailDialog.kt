package io.tripventory.compose.achievements

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.labelKey
import io.tripventory.shared.api.AchievementTierDto

/**
 * Focused, atmospheric detail window opened when tapping any trophy card.
 * Shows the artwork, what to do to earn it, calm progress metrics, and the complete milestone ladder.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrophyDetailDialog(
    group: TrophyFamilyGroup,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val family = group.primary.family
    val primaryTier = group.primary.tier
    val accent = primaryTier.tier.accent()
    val sortedTiers = family.tiers.sortedWith(
        compareBy<AchievementTierDto> { it.threshold }.thenBy { it.tier.ordinal }
    )
    val howKey = UiTextAchievements.familyHow(family.familyId)
    val howText = strings.text(howKey).takeIf { it != howKey }
    val count = family.collected
    val showProgress = !primaryTier.unlocked && count != null && primaryTier.threshold > 0
    val progress = when {
        primaryTier.unlocked -> 1f
        showProgress && count != null -> (count.toFloat() / primaryTier.threshold).coerceIn(0f, 1f)
        else -> null
    }
    val surfaceColor = MaterialTheme.colorScheme.surface

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .testTag("trophy-detail-dialog"),
            shape = RoundedCornerShape(24.dp),
            color = surfaceColor,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                // Hero header with whisper-soft ambient rarity glow
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(accent.copy(alpha = 0.16f), Color.Transparent)
                            )
                        )
                        .padding(top = 8.dp, bottom = 16.dp, start = 20.dp, end = 20.dp),
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .testTag("trophy-detail-close"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = strings.text(UiTextAchievements.DETAIL_CLOSE),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val inProgress = !primaryTier.unlocked && (count ?: 0) > 0
                        val (artFilter, artAlpha) = trophyArtFilter(primaryTier.unlocked, inProgress)
                        TrophyIllustration(
                            familyId = family.familyId,
                            width = 96.dp,
                            height = 77.dp,
                            cornerRadius = 16.dp,
                            colorFilter = artFilter,
                            alpha = artAlpha,
                        )
                        Text(
                            text = formatTrophyTitle(family, strings),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("trophy-detail-title"),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RarityBadge(primaryTier.tier, muted = !primaryTier.unlocked)
                            val status = strings.text(
                                if (primaryTier.unlocked) UiTextAchievements.UNLOCKED
                                else UiTextAchievements.LOCKED
                            )
                            Text(
                                text = status,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (primaryTier.unlocked) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    // How to earn section
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = strings.text(UiTextAchievements.DETAIL_HOW_TO_EARN),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = when {
                                !family.resolved && count == null -> strings.text(UiTextAchievements.DETAIL_UNKNOWN)
                                howText != null -> howText
                                else -> strings.text(
                                    UiTextAchievements.THRESHOLD,
                                    formatTrophyValue(family.familyId, primaryTier.threshold, strings)
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("trophy-detail-how"),
                        )
                    }

                    // Calm progress block
                    if (progress != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                Text(
                                    text = if (count != null) {
                                        "${strings.integer(count.toLong())} / ${formatTrophyValue(family.familyId, primaryTier.threshold, strings)}"
                                    } else {
                                        formatTrophyValue(family.familyId, primaryTier.threshold, strings)
                                    },
                                    style = tabularStyle(MaterialTheme.typography.titleMedium),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (showProgress && count != null) {
                                    val remaining = (primaryTier.threshold - count).coerceAtLeast(0)
                                    Text(
                                        text = strings.text(
                                            UiTextAchievements.DETAIL_REMAINING,
                                            formatTrophyValue(family.familyId, remaining, strings)
                                        ),
                                        style = tabularStyle(MaterialTheme.typography.labelSmall),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else if (primaryTier.unlocked) {
                                    Text(
                                        text = strings.text(UiTextAchievements.UNLOCKED),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent,
                                    )
                                }
                            }
                            TrophyMeter(rarity = primaryTier.tier, progress = progress, height = 7.dp)
                        }
                    }

                    // Clean borderless milestone ladder for multi-tier families
                    if (sortedTiers.size > 1) {
                        Column(
                            modifier = Modifier.testTag("trophy-detail-milestones"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = strings.text(UiTextAchievements.DETAIL_MILESTONES),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                            sortedTiers.forEach { t ->
                                val tierAccent = t.tier.accent()
                                val isTarget = !t.unlocked && t.tier == primaryTier.tier
                                val rowBackground = when {
                                    isTarget -> tierAccent.copy(alpha = 0.08f)
                                    t.unlocked -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.03f)
                                    else -> Color.Transparent
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(rowBackground)
                                        .testTag("trophy-detail-milestone-${t.tier.name.lowercase()}-${if (t.unlocked) "earned" else "locked"}")
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    t.unlocked -> tierAccent
                                                    isTarget -> tierAccent.copy(alpha = 0.25f)
                                                    else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                                                }
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (t.unlocked) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = strings.text(t.tier.labelKey()),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (t.unlocked || isTarget) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (t.unlocked || isTarget) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = formatTrophyValue(family.familyId, t.threshold, strings),
                                        style = tabularStyle(MaterialTheme.typography.labelLarge),
                                        color = when {
                                            t.unlocked -> tierAccent
                                            isTarget -> MaterialTheme.colorScheme.onSurface
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // Evidence place artwork showcase when unlocked
                    val evidence = primaryTier.evidenceArt
                    if (primaryTier.unlocked && evidence.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = strings.text(UiTextAchievements.DETAIL_EARNED_PLACES),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                evidence.forEach { art ->
                                    PlaceArt(
                                        artKey = art.artKey,
                                        category = CollectibleCategory.fromPlaceCode(art.categoryCode),
                                        state = InkState.INKED,
                                        size = 38.dp,
                                        reducedMotion = true,
                                        contentDescription = strings.text(
                                            UiTextAchievements.MEMBER_ART,
                                            art.name ?: strings.text(family.titleKey)
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

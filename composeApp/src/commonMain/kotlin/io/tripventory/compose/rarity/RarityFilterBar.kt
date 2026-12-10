package io.tripventory.compose.rarity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.accent
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier

/** Tiers in display order, rarest first, the same order as the flag legend. */
internal val RarityTierOrder: List<RarityTier> = RarityTier.entries.sortedByDescending { it.ordinal }

/** How many entities of one rarity tier the user has collected out of all that exist in that tier. */
internal data class RarityTally(val collected: Int, val total: Int) {
    /** The share collected, always within 0..1; an empty tier (no total) reads as 0 rather than dividing by zero. */
    fun fraction(): Float = if (total <= 0) 0f else (collected.toFloat() / total).coerceIn(0f, 1f)
}

/** [this] with [tier] switched on when it is off, and off when it is on. Several tiers may be on at once; none on means no filter. */
internal fun Set<RarityTier>.toggled(tier: RarityTier): Set<RarityTier> = if (tier in this) this - tier else this + tier

/**
 * A reusable multi-select over the six rarity tiers, with the collected / total strip under each tier.
 * Tiers missing from [tallies] count as empty. The bar only reports taps through [onToggle]; the caller decides what to filter.
 * [testTagPrefix] namespaces the test tags, so several bars can share one screen.
 */
@Composable
internal fun RarityFilterBar(
    tallies: Map<RarityTier, RarityTally>,
    selected: Set<RarityTier>,
    onToggle: (RarityTier) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "rarity-filter"
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag(testTagPrefix),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RarityTierOrder.forEach { tier ->
            val tally = tallies[tier] ?: RarityTally(0, 0)
            val isOn = tier in selected
            val accent = tier.accent()
            val containerColor = if (isOn) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLow
            val borderColor = if (isOn) accent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Column(
                modifier = Modifier
                    .widthIn(min = 104.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(containerColor)
                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                    // The tile is one checkbox: its text (name and count) is read out with the checked state.
                    .selectable(selected = isOn, role = Role.Checkbox, onClick = { onToggle(tier) })
                    .padding(horizontal = 12.dp, vertical = 9.dp)
                    .testTag("$testTagPrefix-${tier.name.lowercase()}"),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Text(
                        text = strings.text(tier.labelKey()),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isOn) accent else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Text(
                    text = "${tally.collected} / ${tally.total}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(accent.copy(alpha = 0.18f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(tally.fraction())
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(accent)
                            .testTag("$testTagPrefix-fill-${tier.name.lowercase()}")
                    )
                }
            }
        }
    }
}

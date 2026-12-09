package io.tripventory.compose.rarity

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.accent
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier

/** Tiers in display order, rarest first, so the filter chips and the strip read from Mythic down to Common. */
internal val RarityTierOrder: List<RarityTier> = RarityTier.entries.sortedByDescending { it.ordinal }

/** The fraction of a tier that is collected, clamped to 0..1. A tier with nothing in it (total 0) reads as empty. */
internal fun collectedFraction(collected: Int, total: Int): Float =
    if (total <= 0) 0f else (collected.coerceIn(0, total).toFloat() / total.toFloat())

/** [active] with [tier] switched on when it is off, and off when it is on. Several tiers may be on at once. */
internal fun Set<RarityTier>.toggled(tier: RarityTier): Set<RarityTier> = if (tier in this) this - tier else this + tier

/**
 * A reusable multi-select filter over the six rarity tiers, plus a collected / total strip per tier.
 *
 * [collected] and [total] are counts per tier; a tier missing from [total] (or with a zero total) gets no segment and no chip.
 * Chips are switched with [onActiveTiersChange]; no chip on means nothing is filtered. [testTagPrefix] namespaces the test tags.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RarityFilterBar(
    collected: Map<RarityTier, Int>,
    total: Map<RarityTier, Int>,
    activeTiers: Set<RarityTier>,
    onActiveTiersChange: (Set<RarityTier>) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "rarity-filter"
) {
    val strings = LocalUiStrings.current
    val tiers = RarityTierOrder.filter { (total[it] ?: 0) > 0 }
    if (tiers.isEmpty()) return

    Column(modifier.fillMaxWidth().testTag(testTagPrefix), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tiers.forEach { tier ->
                val on = tier in activeTiers
                val accent = tier.accent()
                val fill by animateColorAsState(accent.copy(alpha = if (on) 0.9f else 0.14f))
                Text(
                    text = "${strings.text(tier.labelKey())} · ${collected[tier] ?: 0}/${total[tier] ?: 0}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) Color.White else lerp(accent, MaterialTheme.colorScheme.onSurface, 0.35f),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(fill)
                        .semantics { role = Role.Checkbox; selected = on }
                        .clickable { onActiveTiersChange(activeTiers.toggled(tier)) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("$testTagPrefix-tier-${tier.name.lowercase()}")
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().testTag("$testTagPrefix-strip")) {
            tiers.forEach { tier ->
                val totalCount = total[tier] ?: 0
                val fraction = collectedFraction(collected[tier] ?: 0, totalCount)
                Box(
                    Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50))
                        .background(tier.accent().copy(alpha = 0.16f))
                        .testTag("$testTagPrefix-segment-${tier.name.lowercase()}")
                ) {
                    if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(tier.accent()))
                }
            }
        }
    }
}

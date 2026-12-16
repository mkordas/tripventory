package io.tripventory.compose.rarity

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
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
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fitAllSix = maxWidth >= 600.dp
        if (fitAllSix) {
            Row(
                modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RarityTierOrder.forEach { tier ->
                    RarityTierTile(
                        tier = tier,
                        tally = tallies[tier] ?: RarityTally(0, 0),
                        isOn = tier in selected,
                        onToggle = { onToggle(tier) },
                        testTagPrefix = testTagPrefix,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            val scroll = rememberScrollState()
            val viewport = maxWidth
            val viewportPx = with(LocalDensity.current) { viewport.toPx() }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).testTag(testTagPrefix),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RarityTierOrder.forEach { tier ->
                        RarityTierTile(
                            tier = tier,
                            tally = tallies[tier] ?: RarityTally(0, 0),
                            isOn = tier in selected,
                            onToggle = { onToggle(tier) },
                            testTagPrefix = testTagPrefix,
                            modifier = Modifier.width(116.dp)
                        )
                    }
                }
                // A persistent thumb makes the hidden tiers discoverable without adding another button.
                if (scroll.maxValue in 1 until Int.MAX_VALUE && viewportPx > 0f) {
                    val thumb = (viewport * (viewportPx / (viewportPx + scroll.maxValue))).coerceIn(minOf(24.dp, viewport), viewport)
                    val position = scroll.value.toFloat() / scroll.maxValue
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        .testTag("$testTagPrefix-scroll-track")) {
                        Box(Modifier.offset(x = (viewport - thumb) * position.coerceIn(0f, 1f))
                            .width(thumb).height(3.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant))
                    }
                }
            }
        }
    }
}

@Composable
private fun RarityTierTile(
    tier: RarityTier,
    tally: RarityTally,
    isOn: Boolean,
    onToggle: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val accent = tier.accent()
    val shape = RoundedCornerShape(12.dp)
    val containerColor = if (isOn) accent.copy(alpha = 0.16f) else accent.copy(alpha = 0.05f)
    val borderColor = if (isOn) accent else accent.copy(alpha = 0.24f)

    Column(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            // The tile is one checkbox: its text (name and count) is read out with the checked state.
            .selectable(selected = isOn, role = Role.Checkbox, onClick = onToggle)
            .testTag("$testTagPrefix-${tier.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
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
        }
        // Flush bottom edge progress bar eliminates wasted bottom whitespace and frames the tile cleanly.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(accent.copy(alpha = 0.14f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(tally.fraction())
                    .height(3.dp)
                    .background(accent)
                    .testTag("$testTagPrefix-fill-${tier.name.lowercase()}")
            )
        }
    }
}

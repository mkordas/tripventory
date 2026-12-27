package io.tripventory.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity
import kotlinx.coroutines.delay

/** Flags shown before "show all"; the rarest come first, so the collapsed view is the interesting part. */
internal const val COLLAPSED_FLAG_COUNT = 36

/** Countries listed rarest first (unknown estimates last), then by name. */
internal fun rarestFirst(countries: List<OverviewStatsCountryDto>): List<OverviewStatsCountryDto> =
    CountryRarity.rarestFirst(countries, { it.annualVisitors }, { it.name })

/**
 * The visited countries as a collectible flag shelf, rarest first. The rarity legend toggles tiers on and off (several at once) to filter the shelf.
 * Each flag opens the corresponding country profile directly.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlagCollection(
    countries: List<OverviewStatsCountryDto>,
    activeTiers: Set<CountryRarity>,
    onActiveTiersChange: (Set<CountryRarity>) -> Unit,
    onOpenProfile: ((String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    if (countries.isEmpty()) return
    val strings = LocalUiStrings.current
    val reduced = io.tripventory.compose.common.rememberReducedMotion() || platformPrefersReducedMotion()
    val sorted = remember(countries) { rarestFirst(countries).map { it to it.toCountryItem() } }
    var expanded by remember { mutableStateOf(false) }
    // Tiers switched on in the legend (owned by the Overview, which also narrows the map); none switched on shows every flag.
    val filtered = remember(sorted, activeTiers) {
        if (activeTiers.isEmpty()) sorted else sorted.filter { CountryRarity.of(it.first.annualVisitors) in activeTiers }
    }
    val shown = remember(filtered, expanded) {
        if (expanded) filtered else filtered.take(COLLAPSED_FLAG_COUNT)
    }
    val tierCounts = remember(sorted) { sorted.groupingBy { CountryRarity.of(it.first.annualVisitors) }.eachCount() }

    Column(modifier.fillMaxWidth().testTag("overview-flag-collection"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(strings.text(UiTextWorld.OVERVIEW_FLAGS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CountryRarity.entries.forEach { tier ->
                val count = tierCounts[tier] ?: 0
                if (count > 0) {
                    val on = tier in activeTiers
                    val accent = tier.accent()
                    val fill by animateColorAsState(accent.copy(alpha = if (on) 0.9f else 0.14f))
                    Text(
                        text = "${strings.text(tier.labelKey())} · $count",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) Color.White else androidx.compose.ui.graphics.lerp(accent, MaterialTheme.colorScheme.onSurface, 0.35f),
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(fill)
                            .semantics { role = Role.Checkbox; selected = on }
                            .clickable { onActiveTiersChange(if (on) activeTiers - tier else activeTiers + tier) }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("overview-flag-tier-${tier.name.lowercase()}")
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("overview-stats-flags")) {
            shown.forEachIndexed { index, (dto, item) ->
                FlagChip(dto, item, index, reduced, onOpenProfile)
            }
        }
        if (filtered.size > COLLAPSED_FLAG_COUNT) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("overview-flags-toggle")) {
                Text(if (expanded) strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS) else strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_ALL, filtered.size))
            }
        }
    }
}

@Composable
private fun FlagChip(dto: OverviewStatsCountryDto, item: CountryItemDto, index: Int, reduced: Boolean, onOpenProfile: ((String) -> Unit)?) {
    // Flags pop in one after another (capped, so a long shelf does not crawl) and lift when hovered or pressed.
    val entrance = remember(reduced) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) {
        if (reduced) return@LaunchedEffect
        delay((index.coerceAtMost(24) * 28).toLong())
        entrance.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lift by animateFloatAsState(if (reduced) 1f else if (pressed) 0.94f else if (hovered) 1.12f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Box(
        Modifier.size(48.dp)
            .graphicsLayer { scaleX = entrance.value * lift; scaleY = entrance.value * lift; alpha = entrance.value.coerceIn(0f, 1f) }
            .clip(RoundedCornerShape(6.dp))
            .semantics { role = Role.Button; contentDescription = dto.name }
            .clickable(interactionSource = interaction, indication = null, enabled = onOpenProfile != null) {
                focus.clearFocus(force = true)
                onOpenProfile?.invoke(item.mapKey)
            }
            .testTag("overview-flag-${item.isoAlpha2 ?: item.mapKey}"),
        contentAlignment = Alignment.Center
    ) {
        AtlasCountryFlag(item)
    }
}

@Composable
internal fun AtlasCountryFlag(item: CountryItemDto) {
    // Skia/Wasm has no OS fallback for regional indicator pairs.
    val font = org.jetbrains.compose.resources.Font(Res.font.atlas_flags)
    CountryFlag(item, Modifier.size(width = 40.dp, height = 28.dp),
        emojiSize = (23f / androidx.compose.ui.platform.LocalDensity.current.fontScale).sp,
        emojiFamily = remember(font) { FontFamily(font) })
}

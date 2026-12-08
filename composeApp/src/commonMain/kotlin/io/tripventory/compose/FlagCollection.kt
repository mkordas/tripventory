package io.tripventory.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.tripventory.shared.domain.CountryStatus
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity

/** Flags shown before "show all"; the rarest come first, so the collapsed view is the interesting part. */
internal const val COLLAPSED_FLAG_COUNT = 36

/** Countries listed rarest first (unknown estimates last), then by name. */
internal fun rarestFirst(countries: List<OverviewStatsCountryDto>): List<OverviewStatsCountryDto> =
    CountryRarity.rarestFirst(countries, { it.annualVisitors }, { it.name })

/**
 * The visited countries as a collectible flag shelf, rarest first. The rarity legend toggles tiers on and off (several at once) to filter the shelf. On the web,
 * hovering a flag names the country; everywhere, touching it (long-press shows the same name) opens a card with the facts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlagCollection(countries: List<OverviewStatsCountryDto>, modifier: Modifier = Modifier) {
    if (countries.isEmpty()) return
    val strings = LocalUiStrings.current
    val sorted = remember(countries) { rarestFirst(countries).map { it to it.toCountryItem() } }
    var expanded by remember { mutableStateOf(false) }
    var selectedId by remember(countries) { mutableStateOf<String?>(null) }
    // Tiers switched on in the legend; none switched on shows every flag.
    var activeTiers by remember(countries) { mutableStateOf(emptySet<CountryRarity>()) }
    val filtered = if (activeTiers.isEmpty()) sorted else sorted.filter { CountryRarity.of(it.first.annualVisitors) in activeTiers }
    val shown = if (expanded) filtered else filtered.take(COLLAPSED_FLAG_COUNT)
    val tierCounts = remember(sorted) { sorted.groupingBy { CountryRarity.of(it.first.annualVisitors) }.eachCount() }

    Column(modifier.fillMaxWidth().testTag("overview-flag-collection"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(strings.text(UiText.OVERVIEW_FLAGS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                            .clickable { activeTiers = if (on) activeTiers - tier else activeTiers + tier }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("overview-flag-tier-${tier.name.lowercase()}")
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("overview-stats-flags")) {
            shown.forEachIndexed { index, (dto, item) ->
                FlagChip(dto, item, index, open = item.geoEntityId == selectedId, onOpen = { selectedId = item.geoEntityId }, onDismiss = { if (selectedId == item.geoEntityId) selectedId = null })
            }
        }
        if (filtered.size > COLLAPSED_FLAG_COUNT) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("overview-flags-toggle")) {
                Text(if (expanded) strings.text(UiText.OVERVIEW_FLAGS_SHOW_LESS) else strings.text(UiText.OVERVIEW_FLAGS_SHOW_ALL, filtered.size))
            }
        }
        Text(strings.text(UiText.OVERVIEW_FLAGS_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.text(UiText.OVERVIEW_RARITY_NOTE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlagChip(dto: OverviewStatsCountryDto, item: CountryItemDto, index: Int, open: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val strings = LocalUiStrings.current
    val rarity = CountryRarity.of(dto.annualVisitors)
    val tooltip = listOfNotNull(dto.name, rarity?.let { strings.text(it.labelKey()) }, strings.visitorsLine(dto.annualVisitors)).joinToString(" · ")
    // Flags pop in one after another (capped, so a long shelf does not crawl) and lift when hovered or pressed.
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay((index.coerceAtMost(24) * 28).toLong())
        entrance.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val lift by animateFloatAsState(if (pressed) 0.94f else if (hovered || open) 1.12f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
    Box {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(tooltip) } },
            state = rememberTooltipState()
        ) {
            Box(
                Modifier.size(width = 44.dp, height = 34.dp)
                    .graphicsLayer { scaleX = entrance.value * lift; scaleY = entrance.value * lift; alpha = entrance.value.coerceIn(0f, 1f) }
                    .clip(RoundedCornerShape(6.dp))
                    .semantics { role = Role.Button }
                    .clickable(interactionSource = interaction, indication = null, onClick = onOpen)
                    .testTag("overview-flag-${item.isoAlpha2 ?: item.mapKey}"),
                contentAlignment = Alignment.Center
            ) { CountryFlag(item, Modifier.size(width = 40.dp, height = 28.dp)) }
        }
        if (open) CountryPopup(dto, item, rarity, onDismiss)
    }
}

/** The small card that blooms above a flag: name, codes, political status, yearly visitors counting up and the rarity meter. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountryPopup(dto: OverviewStatsCountryDto, item: CountryItemDto, rarity: CountryRarity?, onDismiss: () -> Unit) {
    val strings = LocalUiStrings.current
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val provider = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(gap, (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap))
                val above = anchorBounds.top - popupContentSize.height - gap
                return IntOffset(x, if (above >= gap) above else anchorBounds.bottom + gap)
            }
        }
    }
    val bloom = remember { Animatable(0f) }
    LaunchedEffect(Unit) { bloom.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)) }
    val count = remember { Animatable(0f) }
    LaunchedEffect(dto.annualVisitors) { count.animateTo(1f, tween(900, delayMillis = 120, easing = FastOutSlowInEasing)) }
    val flagBounce = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { flagBounce.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessLow)) }
    val sweep = rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing))).value
    val statuses = remember(dto.categoryCodes) { CountryStatus.of(dto.categoryCodes) }
    val shine = rarity != null && rarity <= CountryRarity.LEGENDARY
    val shape = RoundedCornerShape(22.dp)

    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(
            shape = shape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp,
            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.7f)),
            modifier = Modifier.width(280.dp)
                .graphicsLayer { scaleX = 0.82f + 0.18f * bloom.value; scaleY = scaleX; alpha = bloom.value.coerceIn(0f, 1f); transformOrigin = TransformOrigin(0.5f, 1f) }
                .testTag("overview-flag-popup")
        ) {
            Column(
                Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0f))))
                    .drawWithContent {
                        drawContent()
                        if (shine) {
                            val x = size.width * (sweep * 1.6f - 0.3f)
                            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent), Offset(x - 60f, 0f), Offset(x + 60f, size.height * 0.6f)))
                        }
                    }
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(width = 60.dp, height = 48.dp).graphicsLayer { scaleX = flagBounce.value; scaleY = flagBounce.value }
                            .clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) { CountryFlag(item, Modifier.size(width = 36.dp, height = 24.dp)) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(dto.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("overview-flag-popup-name"))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOfNotNull(dto.isoAlpha2, dto.isoAlpha3).forEach { code ->
                                Text(
                                    code, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)).padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("overview-flag-popup-code")
                                )
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (rarity != null) RarityBadge(rarity)
                    (statuses.ifEmpty { listOf(null) }).forEach { status ->
                        Text(
                            strings.text(status?.labelKey() ?: UiText.OVERVIEW_STATUS_UNKNOWN), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)).padding(horizontal = 10.dp, vertical = 3.dp)
                                .testTag("overview-flag-popup-status")
                        )
                    }
                }
                val visitors = dto.annualVisitors
                Text(
                    "👥  " + if (visitors == null || visitors < 100) strings.visitorsLine(visitors) else strings.text(UiText.OVERVIEW_RARITY_VISITORS, strings.compactVisitors((visitors * count.value).toLong())),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("overview-flag-popup-visitors")
                )
                if (rarity != null) RarityMeter(rarity, accent, bloom.value)
                dto.lastVisitedOn?.let {
                    Text(strings.text(UiText.COUNTRY_ALREADY_VISITED, strings.date(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** Six pips, one per tier from Common to Mythic; the pips up to this country's tier light up in turn. */
@Composable
private fun RarityMeter(rarity: CountryRarity, accent: Color, progress: Float) {
    val tiers = CountryRarity.entries.reversed()
    val lit = tiers.indexOf(rarity) + 1
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().testTag("overview-flag-popup-meter")) {
        tiers.forEachIndexed { i, tier ->
            val on = i < lit && progress > i.toFloat() / tiers.size
            Box(
                Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50))
                    .background(if (on) tier.accent() else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            )
        }
    }
}

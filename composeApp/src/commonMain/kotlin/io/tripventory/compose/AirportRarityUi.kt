package io.tripventory.compose

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportCollectorState
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.displayRarity

/**
 * The same pill the flag cards use; nothing is drawn when the airport has no tier (no figure, or not active). A tier from an
 * estimated passenger figure carries a visible "Estimated" label, so it is never read as a verified count.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportRarityBadge(airport: AirportSnapshotEntryDto?, modifier: Modifier = Modifier, tagSuffix: String = "") {
    val rarity = airport?.displayRarity() ?: return
    val tier = rarity.tier ?: return
    val estimated = rarity.explanation?.name.isEstimatedRarityExplanation()
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RarityBadge(tier, Modifier.testTag("airport-rarity-${tier.name.lowercase()}$tagSuffix"))
        if (estimated) AirportEstimateLabel(Modifier.testTag("airport-rarity-estimated-${airport.iataCode}$tagSuffix"))
        if (rarity.isVaulted) GoldenCrest()
    }
}

/** True when the rarity explanation code (see `AirportRarityExplanation`) rests on an estimated passenger figure. */
internal fun String?.isEstimatedRarityExplanation(): Boolean = this?.startsWith("ESTIMATED_") == true

/** The visible "Estimated" marker that goes next to any tier pill resting on an estimated figure. */
@Composable
internal fun AirportEstimateLabel(modifier: Modifier = Modifier) {
    Text(
        LocalUiStrings.current.text(UiTextAviation.AIRPORT_RARITY_ESTIMATED_BADGE),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

private val CrestGold = Color(0xFFD4A017)

/** The Golden Crest of a vaulted airport: a permanently closed commercial icon that keeps its historic rarity. */
@Composable
internal fun GoldenCrest(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(50), color = CrestGold.copy(alpha = 0.2f), border = BorderStroke(1.dp, CrestGold),
        modifier = modifier.testTag("airport-golden-crest")
    ) {
        Text("\u2605 " + LocalUiStrings.current.text(UiTextAviation.AIRPORT_RARITY_VAULTED), Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Why the airport has its tier (the explanation in the user's language), its trait pills and, when the user has been there,
 * the personal take-off / stay / transit / ground counts with the collector state.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportCollectorDetails(
    airport: AirportSnapshotEntryDto,
    counters: AirportCounters?,
    modifier: Modifier = Modifier,
    showExplanation: Boolean = true,
    visualStats: Boolean = false
) {
    val strings = LocalUiStrings.current
    val rarity = airport.displayRarity()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rarity.explanation?.takeIf { showExplanation }?.let {
            Text(strings.text(UiTextAviation.AIRPORT_RARITY_EXPLAIN_PREFIX + it.name), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("airport-rarity-explanation-${airport.iataCode}"))
        }
        if (rarity.traits.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                rarity.traits.forEach { trait ->
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.testTag("airport-trait-${trait.name.lowercase()}")) {
                        Text(strings.text(UiTextAviation.AIRPORT_TRAIT_PREFIX + trait.name), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        val state = counters?.state
        if (counters != null && state != null) {
            if (visualStats) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
                Text(strings.collectorStateLabel(state), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("airport-collector-state-${airport.iataCode}"))
                AirportCollectorStatGrid(counters, strings)
            } else {
                Text(strings.collectorStateLabel(state), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("airport-collector-state-${airport.iataCode}"))
                Text(
                    strings.text(UiTextAviation.AIRPORT_COLLECTOR_COUNTS, counters.flownTakeoffs, counters.qualifyingStayLandings, counters.transitLandings, counters.groundVisits),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private data class AirportStat(val label: String, val value: String, val icon: ImageVector, val rotation: Float = 0f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportCollectorStatGrid(counters: AirportCounters, strings: UiStrings) {
    val stats = listOf(
        AirportStat(strings.text(UiTextAviation.AIRPORT_STAT_TAKEOFFS), counters.flownTakeoffs.toString(), TripventoryIcons.Flight, 40f),
        AirportStat(strings.text(UiTextAviation.AIRPORT_STAT_STAYS), counters.qualifyingStayLandings.toString(), TripventoryIcons.Public),
        AirportStat(strings.text(UiTextAviation.AIRPORT_STAT_TRANSITS), counters.transitLandings.toString(), TripventoryIcons.Schedule),
        AirportStat(strings.text(UiTextAviation.AIRPORT_STAT_GROUND), counters.groundVisits.toString(), TripventoryIcons.DirectionsWalk)
    )
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-collector-stat-grid")) {
        val columns = if (maxWidth >= 216.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1
        val itemWidth = if (columns == 2) (maxWidth - 9.dp) / 2 else maxWidth
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns) {
            stats.forEach { stat ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(itemWidth)) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(stat.icon, contentDescription = null, modifier = Modifier.size(18.dp).rotate(stat.rotation), tint = MaterialTheme.colorScheme.primary)
                            Text(stat.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                        Text(stat.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

internal fun UiStrings.collectorStateLabel(state: AirportCollectorState): String = text(
    when (state) {
        AirportCollectorState.FLOWN_GATEWAY -> UiTextAviation.AIRPORT_COLLECTOR_GATEWAY
        AirportCollectorState.FLOWN_TRANSIT -> UiTextAviation.AIRPORT_COLLECTOR_TRANSIT
        AirportCollectorState.GROUND_VISITED -> UiTextAviation.AIRPORT_COLLECTOR_GROUND
    }
)

/** "About 2.7M passengers a year (2023)", worded like the country visitors line; no year is shown when the figure has none. */
internal fun UiStrings.passengersLine(passengers: Long, year: Int?): String {
    val line = when {
        passengers == 0L -> text(UiTextAviation.AIRPORT_RARITY_PASSENGERS_ZERO)
        passengers < 100 -> text(UiTextAviation.AIRPORT_RARITY_PASSENGERS_TINY)
        else -> text(UiTextAviation.AIRPORT_RARITY_PASSENGERS, compactVisitors(passengers))
    }
    return if (year != null) "$line ($year)" else line
}

/**
 * A soft outer glow in the tier colour, drawn behind the card (leave about 16 dp of space around it). It is still by default, because
 * a list can hold ten cards; with [breathing] it pulses like the country card, faster and deeper for rarer tiers.
 */
@Composable
internal fun Modifier.rarityGlow(rarity: RarityTier?, breathing: Boolean = false, strengthScale: Float = 1f): Modifier {
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val glow = rarity.glow()
    if (!breathing) return drawBehind { drawGlow(accent, glow.strength * strengthScale, 22.dp.toPx(), 12.dp.toPx()) }
    val breath = rememberInfiniteTransition().animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(glow.breathMillis, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )
    return drawBehind { // read while drawing, so the card is not recomposed on every frame
        val pulse = 1f - glow.depth * (1f - breath.value)
        drawGlow(accent, glow.strength * strengthScale * pulse, 22.dp.toPx(), (10f + 6f * pulse).dp.toPx())
    }
}

/** Vaulted airports use their existing crest colour; otherwise the canonical tier or a neutral outline. */
@Composable
internal fun airportRarityAccent(airport: AirportSnapshotEntryDto): Color {
    val rarity = airport.displayRarity()
    return if (rarity.isVaulted) CrestGold else rarity.tier?.accent() ?: MaterialTheme.colorScheme.outline
}

/** An airport card framed and softly glowing in its tier colour, like the country card. Airports without a tier get a plain outline. */
@Composable
internal fun AirportRarityCard(airport: AirportSnapshotEntryDto, modifier: Modifier = Modifier, compact: Boolean = false, content: @Composable () -> Unit) {
    val vaulted = airport.displayRarity()
    val tier = vaulted.tier
    val accent = airportRarityAccent(airport)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (compact) 1.dp else 1.5.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier.rarityGlow(tier, strengthScale = if (compact) 0.45f else 1f).testTag("airport-card-${airport.iataCode}")
    ) {
        Column(
            Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = if (compact) 0.08f else 0.16f), accent.copy(alpha = 0f)))).padding(if (compact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp)
        ) { content() }
    }
}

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.offline.airports.AirportRarity

/** Airports and countries share one rarity vocabulary, so an airport tier is drawn with the country tier of the same name. */
internal fun AirportRarity.tier(): CountryRarity = CountryRarity.valueOf(name)

/** The same pill the flag cards use; nothing is drawn when the airport has no tier (no figure, or not active). */
@Composable
internal fun AirportRarityBadge(airport: AirportSnapshotEntryDto?, modifier: Modifier = Modifier) {
    val rarity = airport?.let { AirportRarity.of(it) } ?: return
    RarityBadge(rarity.tier(), modifier.testTag("airport-rarity-${rarity.name.lowercase()}"))
}

/** "About 2.7M passengers a year (2023)", worded like the country visitors line; no year is shown when the figure has none. */
internal fun UiStrings.passengersLine(passengers: Long, year: Int?): String {
    val line = if (passengers < 100) text(UiText.AIRPORT_RARITY_PASSENGERS_TINY) else text(UiText.AIRPORT_RARITY_PASSENGERS, compactVisitors(passengers))
    return if (year != null) "$line ($year)" else line
}

/** How strongly the glow around a rarity tier is drawn: the rarer, the stronger (same scale as the country card). */
private fun CountryRarity?.glowStrength(): Float = when (this) {
    CountryRarity.MYTHIC -> 1f
    CountryRarity.LEGENDARY -> 0.85f
    CountryRarity.EPIC -> 0.65f
    CountryRarity.RARE -> 0.48f
    CountryRarity.UNCOMMON -> 0.3f
    CountryRarity.COMMON, null -> 0.14f
}

/**
 * A soft outer glow in the tier colour, drawn behind the card (leave about 16 dp of space around it). It is still by default, because
 * a list can hold ten cards; with [breathing] it pulses like the country card, faster and deeper for rarer tiers.
 */
@Composable
internal fun Modifier.rarityGlow(rarity: CountryRarity?, breathing: Boolean = false): Modifier {
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val strength = rarity.glowStrength()
    if (!breathing) return drawBehind { drawGlow(accent, strength, 22.dp.toPx(), 12.dp.toPx()) }
    val millis = when (rarity) { CountryRarity.MYTHIC -> 1500; CountryRarity.LEGENDARY -> 1900; CountryRarity.EPIC -> 2300; CountryRarity.RARE -> 2800; else -> 3600 }
    val depth = when (rarity) { CountryRarity.MYTHIC -> 0.6f; CountryRarity.LEGENDARY -> 0.5f; CountryRarity.EPIC -> 0.4f; CountryRarity.RARE -> 0.32f; else -> 0.18f }
    val breath = rememberInfiniteTransition().animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(millis, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )
    return drawBehind { // read while drawing, so the card is not recomposed on every frame
        val pulse = 1f - depth * (1f - breath.value)
        drawGlow(accent, strength * pulse, 22.dp.toPx(), (10f + 6f * pulse).dp.toPx())
    }
}

/** An airport card framed and softly glowing in its tier colour, like the country card. Airports without a tier get a plain outline. */
@Composable
internal fun AirportRarityCard(airport: AirportSnapshotEntryDto, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val tier = AirportRarity.of(airport)?.tier()
    val accent = tier?.accent() ?: MaterialTheme.colorScheme.outline
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier.rarityGlow(tier).testTag("airport-card-${airport.iataCode}")
    ) {
        Column(
            Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.16f), accent.copy(alpha = 0f)))).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) { content() }
    }
}

/**
 * The rarity of a flight's two airports as a pair of cards under the route: IATA code and the tier pill on one line, the yearly
 * passengers below. An airport without a tier leaves its half empty; with neither, nothing is drawn.
 */
@Composable
internal fun AirportRarityStrip(origin: String, destination: String, airports: Map<String, AirportSnapshotEntryDto>) {
    val rated = listOf(origin, destination).map { code -> airports[code]?.takeIf { AirportRarity.of(it) != null } }
    if (rated.all { it == null }) return
    val strings = LocalUiStrings.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        rated.forEach { airport ->
            if (airport == null) {
                Spacer(Modifier.weight(1f))
            } else {
                AirportRarityCard(airport, Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(airport.iataCode, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        AirportRarityBadge(airport)
                    }
                    Text(
                        strings.passengersLine(airport.annualPassengers ?: 0, airport.passengersYear),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportRarity
import io.tripventory.shared.offline.airports.AirportRarityTiers

/** Accent of one rarity tier. The word carries the meaning; colour and edge width only reinforce it (never colour alone). */
private data class RarityLook(val accent: Color, val edgeWidth: Float, val edge: Brush)

@Composable
private fun rarityLook(rarity: AirportRarity): RarityLook {
    val dark = isSystemInDarkTheme()
    val accent = when (rarity) {
        AirportRarity.COMMON -> if (dark) Color(0xFF9AA3B8) else Color(0xFF6B7488)
        AirportRarity.UNCOMMON -> if (dark) Color(0xFF65DCC5) else Color(0xFF008F7A)
        AirportRarity.RARE -> if (dark) Color(0xFF9AAEFF) else Color(0xFF315CFF)
        AirportRarity.ELITE -> if (dark) Color(0xFFC3A6FF) else Color(0xFF6A3FD8)
        AirportRarity.MYTHIC -> if (dark) Color(0xFFFFB86B) else Color(0xFFB4570A)
    }
    // Only the top tier gets a gradient edge; the rest are flat so the scale stays quiet.
    val edge = if (rarity == AirportRarity.MYTHIC) {
        Brush.verticalGradient(listOf(if (dark) Color(0xFFFFD08A) else Color(0xFFE08A1E), if (dark) Color(0xFFFF8FB1) else Color(0xFFC0306A)))
    } else Brush.verticalGradient(listOf(accent, accent))
    return RarityLook(accent, 2f + rarity.ordinal, edge)
}

private fun rarityKey(rarity: AirportRarity) = when (rarity) {
    AirportRarity.COMMON -> UiText.RARITY_COMMON
    AirportRarity.UNCOMMON -> UiText.RARITY_UNCOMMON
    AirportRarity.RARE -> UiText.RARITY_RARE
    AirportRarity.ELITE -> UiText.RARITY_ELITE
    AirportRarity.MYTHIC -> UiText.RARITY_MYTHIC
}

/** A small tag: tier word on a faint tint of its accent with a thin edge that thickens with rarity. */
@Composable
internal fun AirportRarityTag(rarity: AirportRarity, strings: UiStrings, modifier: Modifier = Modifier) {
    val look = rarityLook(rarity)
    val label = strings.text(rarityKey(rarity))
    Row(
        modifier = modifier
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(6.dp))
            .background(look.accent.copy(alpha = 0.12f))
            .clearAndSetSemantics { contentDescription = strings.text(UiText.RARITY_CONTENT_DESCRIPTION, label) }
            .testTag("airport-rarity-${rarity.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Box(Modifier.width(look.edgeWidth.dp).fillMaxHeight().background(look.edge))
        Text(
            label.uppercase(),
            modifier = Modifier.padding(start = 7.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.9.sp),
            fontWeight = FontWeight.SemiBold,
            color = look.accent
        )
    }
}

/** The tag for an airport, or nothing when it has no tier (no figure, or not active). */
@Composable
internal fun AirportRarityTag(airport: AirportSnapshotEntryDto?, strings: UiStrings, modifier: Modifier = Modifier) {
    val rarity = airport?.let { AirportRarityTiers.of(it) } ?: return
    AirportRarityTag(rarity, strings, modifier)
}

/** "Rare airport · about 180 000 passengers a year (2023)"; the figure line explains the tag without implying precision. */
internal fun airportRarityDescription(airport: AirportSnapshotEntryDto, strings: UiStrings): String? {
    val rarity = AirportRarityTiers.of(airport) ?: return null
    val pax = airport.annualPassengers ?: return null
    return strings.text(UiText.RARITY_DESCRIPTION, strings.text(rarityKey(rarity)).lowercase(), groupDigits(pax), airport.passengersYear ?: "—")
}

package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CompactCount
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.CountryStatus

/** The colour a rarity tier is drawn in, on flags, badges and tiles. Mythic is magenta, Legendary gold, then purple, blue, green and slate. */
internal fun CountryRarity.accent(): Color = when (this) {
    CountryRarity.MYTHIC -> Color(0xFFE5389B)
    CountryRarity.LEGENDARY -> Color(0xFFF2A100)
    CountryRarity.EPIC -> Color(0xFF9B4DCA)
    CountryRarity.RARE -> Color(0xFF2F80ED)
    CountryRarity.UNCOMMON -> Color(0xFF2E9E6B)
    CountryRarity.COMMON -> Color(0xFF7A8798)
}

internal fun CountryRarity.labelKey(): String = when (this) {
    CountryRarity.MYTHIC -> UiTextWorld.OVERVIEW_RARITY_MYTHIC
    CountryRarity.LEGENDARY -> UiTextWorld.OVERVIEW_RARITY_LEGENDARY
    CountryRarity.EPIC -> UiTextWorld.OVERVIEW_RARITY_EPIC
    CountryRarity.RARE -> UiTextWorld.OVERVIEW_RARITY_RARE
    CountryRarity.UNCOMMON -> UiTextWorld.OVERVIEW_RARITY_UNCOMMON
    CountryRarity.COMMON -> UiTextWorld.OVERVIEW_RARITY_COMMON
}

/** "About 2.7k visitors a year", "Practically no tourists a year" or the no-estimate line; locale-aware numbers. */
internal fun UiStrings.visitorsLine(annualVisitors: Long?): String = when {
    annualVisitors == null -> text(UiTextWorld.OVERVIEW_RARITY_UNKNOWN)
    annualVisitors < 100 -> text(UiTextWorld.OVERVIEW_RARITY_VISITORS_TINY)
    else -> text(UiTextWorld.OVERVIEW_RARITY_VISITORS, compactVisitors(annualVisitors))
}

internal fun UiStrings.compactVisitors(count: Long): String {
    val scaled = CompactCount.scale(count)
    return if (scaled.suffix.isEmpty()) integer(count) else decimal(scaled.value, if (scaled.value >= 10.0 || scaled.value % 1.0 == 0.0) 0 else 1) + scaled.suffix
}

/** A country from the statistics list, in the shape the flag and the country card draw. */
internal fun CountryStatus.labelKey(): String = when (this) {
    CountryStatus.UN_MEMBER -> UiTextWorld.OVERVIEW_STATUS_UN_MEMBER
    CountryStatus.UN_OBSERVER -> UiTextWorld.OVERVIEW_STATUS_UN_OBSERVER
    CountryStatus.DE_FACTO -> UiTextWorld.OVERVIEW_STATUS_DE_FACTO
    CountryStatus.UK_CONSTITUENT -> UiTextWorld.OVERVIEW_STATUS_UK_CONSTITUENT
    CountryStatus.CROWN_DEPENDENCY -> UiTextWorld.OVERVIEW_STATUS_CROWN_DEPENDENCY
    CountryStatus.ASSOCIATED_STATE -> UiTextWorld.OVERVIEW_STATUS_ASSOCIATED_STATE
    CountryStatus.SPECIAL_ADMIN_REGION -> UiTextWorld.OVERVIEW_STATUS_SPECIAL_ADMIN
    CountryStatus.DEPENDENT -> UiTextWorld.OVERVIEW_STATUS_DEPENDENT
    CountryStatus.DISPUTED -> UiTextWorld.OVERVIEW_STATUS_DISPUTED
    CountryStatus.SPECIAL_AREA -> UiTextWorld.OVERVIEW_STATUS_SPECIAL_AREA
}

/** The short explanation shown when the status pill is hovered or tapped; a UN member needs none. */
internal fun CountryStatus.noteKey(): String? = when (this) {
    CountryStatus.UN_MEMBER -> null
    CountryStatus.UN_OBSERVER -> UiTextWorld.OVERVIEW_NOTE_UN_OBSERVER
    CountryStatus.DE_FACTO -> UiTextWorld.OVERVIEW_NOTE_DE_FACTO
    CountryStatus.UK_CONSTITUENT -> UiTextWorld.OVERVIEW_NOTE_UK_CONSTITUENT
    CountryStatus.CROWN_DEPENDENCY -> UiTextWorld.OVERVIEW_NOTE_CROWN_DEPENDENCY
    CountryStatus.ASSOCIATED_STATE -> UiTextWorld.OVERVIEW_NOTE_ASSOCIATED_STATE
    CountryStatus.SPECIAL_ADMIN_REGION -> UiTextWorld.OVERVIEW_NOTE_SPECIAL_ADMIN
    CountryStatus.DEPENDENT -> UiTextWorld.OVERVIEW_NOTE_DEPENDENT
    CountryStatus.DISPUTED -> UiTextWorld.OVERVIEW_NOTE_DISPUTED
    CountryStatus.SPECIAL_AREA -> UiTextWorld.OVERVIEW_NOTE_SPECIAL_AREA
}

internal fun OverviewStatsCountryDto.toCountryItem(): CountryItemDto = CountryItemDto(
    geoEntityId = geoEntityId ?: name,
    name = name,
    isoAlpha2 = isoAlpha2,
    mapKey = mapKey ?: isoAlpha2 ?: name,
    flagEmoji = flagEmoji,
    flagAssetKey = flagAssetKey,
    visited = true,
    lastVisitedOn = lastVisitedOn,
    annualVisitors = annualVisitors,
    population = population,
    safetyLevel = safetyLevel,
    isoAlpha3 = isoAlpha3,
    categoryCodes = categoryCodes
)

/** A small pill naming the rarity tier, tinted in the tier colour. */
@Composable
internal fun RarityBadge(rarity: CountryRarity, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val accent = rarity.accent()
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
        color = accent.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
        modifier = modifier.testTag("rarity-badge-${rarity.name.lowercase()}")
    ) {
        Text(
            text = strings.text(rarity.labelKey()),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = lerp(accent, MaterialTheme.colorScheme.onSurface, 0.35f),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

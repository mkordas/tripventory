package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CompactCount
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.CountryStatus
import io.tripventory.shared.domain.RarityTier

/** The colour a rarity tier is drawn in, on flags, badges, tiles and glows. Mythic is magenta, Legendary gold, then purple, blue, green and slate. */
internal fun RarityTier.accent(): Color = when (this) {
    RarityTier.MYTHIC -> Color(0xFFE5389B)
    RarityTier.LEGENDARY -> Color(0xFFF2A100)
    RarityTier.EPIC -> Color(0xFF9B4DCA)
    RarityTier.RARE -> Color(0xFF2F80ED)
    RarityTier.UNCOMMON -> Color(0xFF2E9E6B)
    RarityTier.COMMON -> Color(0xFF7A8798)
}

internal fun CountryRarity.accent(): Color = tier.accent()

/**
 * How the outer glow of a rarity tier is drawn: its [strength], the breathing period in milliseconds for the animated cards, and how far
 * it dims at the low point of a breath ([depth]). The rarer the tier, the stronger, faster and deeper the glow.
 */
internal class RarityGlow(val strength: Float, val breathMillis: Int, val depth: Float)

/** The single glow table for the country, airport and flight cards. No tier (no figure) draws as Common. */
internal fun RarityTier?.glow(): RarityGlow = when (this) {
    RarityTier.MYTHIC -> RarityGlow(strength = 1f, breathMillis = 1500, depth = 0.6f)
    RarityTier.LEGENDARY -> RarityGlow(strength = 0.85f, breathMillis = 1900, depth = 0.5f)
    RarityTier.EPIC -> RarityGlow(strength = 0.65f, breathMillis = 2300, depth = 0.4f)
    RarityTier.RARE -> RarityGlow(strength = 0.48f, breathMillis = 2800, depth = 0.32f)
    RarityTier.UNCOMMON -> RarityGlow(strength = 0.3f, breathMillis = 3600, depth = 0.18f)
    RarityTier.COMMON, null -> RarityGlow(strength = 0.14f, breathMillis = 3600, depth = 0.18f)
}

internal fun RarityTier.labelKey(): String = when (this) {
    RarityTier.MYTHIC -> UiTextWorld.OVERVIEW_RARITY_MYTHIC
    RarityTier.LEGENDARY -> UiTextWorld.OVERVIEW_RARITY_LEGENDARY
    RarityTier.EPIC -> UiTextWorld.OVERVIEW_RARITY_EPIC
    RarityTier.RARE -> UiTextWorld.OVERVIEW_RARITY_RARE
    RarityTier.UNCOMMON -> UiTextWorld.OVERVIEW_RARITY_UNCOMMON
    RarityTier.COMMON -> UiTextWorld.OVERVIEW_RARITY_COMMON
}

internal fun CountryRarity.labelKey(): String = tier.labelKey()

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

/** A faceted stone, never a progress meter. Each tier has a different silhouette. */
@Composable
internal fun RarityBadge(rarity: RarityTier, modifier: Modifier = Modifier, muted: Boolean = false, announce: Boolean = true) {
    val label = LocalUiStrings.current.text(rarity.labelKey())
    val accent = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else rarity.accent()
    val sides = 3 + rarity.ordinal
    Canvas(
        modifier.size(18.dp).testTag("rarity-badge-${rarity.name.lowercase()}")
            // A clickable parent may announce the rarity as its state, not as the row's name.
            .then(if (announce) Modifier.semantics { contentDescription = label } else Modifier)
    ) {
        val radius = size.minDimension * 0.44f
        fun vertex(index: Int): Offset {
            val angle = 2.0 * PI * index / sides - PI / 2.0
            return center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
        }
        val outline = Path()
        val focus = center + Offset(-radius * 0.18f, -radius * 0.22f)
        repeat(sides) { i ->
            val a = vertex(i)
            val b = vertex(i + 1)
            if (i == 0) outline.moveTo(a.x, a.y)
            outline.lineTo(b.x, b.y)
            val face = Path().apply {
                moveTo(focus.x, focus.y)
                lineTo(a.x, a.y)
                lineTo(b.x, b.y)
                close()
            }
            drawPath(face, accent.copy(alpha = if (muted) 0.12f else if (i % 2 == 0) 0.86f else 0.42f))
        }
        outline.close()
        drawPath(outline, accent, style = Stroke(1.25.dp.toPx()))
    }
}

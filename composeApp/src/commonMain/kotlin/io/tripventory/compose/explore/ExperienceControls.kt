package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.FactorFactState
import kotlin.math.abs
import kotlin.math.roundToLong

/** Approximate USD admission bracket shown as a compact scannable marker. */
internal enum class AdmissionPriceTier(val label: String) {
    FREE("$0"),
    UNDER_10("<$10"),
    TEN_TO_30("$10–30"),
    OVER_30("$30+"),
}

internal data class ResolvedPriceTier(
    val tier: AdmissionPriceTier,
    val minUsd: Double,
    val maxUsd: Double,
    val exactLabel: String,
)

/** Formats an exact USD amount cleanly (`$0`, `$26`, `$19.50`). */
internal fun formatUsdAmount(amount: Double, strings: UiStrings): String {
    val rounded = amount.roundToLong()
    val number = if (abs(amount - rounded) < 0.005) strings.integer(rounded) else strings.decimal(amount, 2)
    return "$$number"
}

private fun classifyUsdTier(maxUsd: Double): AdmissionPriceTier = when {
    maxUsd <= 0.0 -> AdmissionPriceTier.FREE
    maxUsd < 10.0 -> AdmissionPriceTier.UNDER_10
    maxUsd <= 30.0 -> AdmissionPriceTier.TEN_TO_30
    else -> AdmissionPriceTier.OVER_30
}

/**
 * Maps an exact USD price smoothly onto the 4 equal-width visual barometer segments
 * (`$0`, `<$10`, `$10–30`, `$30+`).
 */
internal fun usdScaleFraction(usd: Double): Float = when {
    usd <= 0.0 -> 0.125f
    usd < 10.0 -> 0.25f + (usd / 10.0).toFloat() * 0.25f
    usd <= 30.0 -> 0.50f + ((usd - 10.0) / 20.0).toFloat() * 0.25f
    else -> 0.75f + (((usd - 30.0) / 70.0).coerceIn(0.05, 0.92)).toFloat() * 0.25f
}

/**
 * Reads an attraction's verified exact USD admission facts into a visual barometer model.
 * Uses fresh canonical facts first; falls back to aggregating fresh variant admission facts.
 * Returns null for missing or non-USD prices rather than fabricating conversions.
 */
internal fun resolveAdmissionPriceTier(guide: ExperienceGuideDto, strings: UiStrings): ResolvedPriceTier? {
    fun resolveFromFactors(factors: List<ExperienceFactorDto>): ResolvedPriceTier? {
        val active = factors.filterNot { it.stale }
        val prices = active.filter {
            it.code == ExperienceFactorCode.ADMISSION_PRICE &&
                it.factState != FactorFactState.ABSENT &&
                it.factState != FactorFactState.NOT_APPLICABLE &&
                it.measurement?.unit == ExperienceMeasureUnit.CURRENCY_MINOR
        }.mapNotNull { it.measurement }
        if (prices.isEmpty()) {
            val isFree = active.any {
                it.code == ExperienceFactorCode.FREE_ENTRY && it.factState == FactorFactState.PRESENT
            }
            return if (isFree) {
                ResolvedPriceTier(AdmissionPriceTier.FREE, 0.0, 0.0, formatUsdAmount(0.0, strings))
            } else {
                null
            }
        }
        var minUsd = Double.MAX_VALUE
        var maxUsd = -1.0
        for (m in prices) {
            if (m.currency != "USD") return null
            val scale = m.currencyScale ?: 0
            val divisor = (1..scale).fold(1.0) { acc, _ -> acc * 10.0 }
            val lo = m.minimum / divisor
            val hi = m.maximum / divisor
            if (lo < minUsd) minUsd = lo
            if (hi > maxUsd) maxUsd = hi
        }
        if (maxUsd < 0.0 || minUsd == Double.MAX_VALUE) return null
        val loText = formatUsdAmount(minUsd, strings)
        val hiText = formatUsdAmount(maxUsd, strings)
        val exactLabel = if (loText == hiText) hiText else "$loText–$hiText"
        return ResolvedPriceTier(classifyUsdTier(maxUsd), minUsd, maxUsd, exactLabel)
    }

    return resolveFromFactors(guide.freshFactors())
        ?: resolveFromFactors(guide.variants.flatMap { it.factors })
}

@Composable
private fun priceTierAccent(tier: AdmissionPriceTier): Color = when (tier) {
    AdmissionPriceTier.FREE, AdmissionPriceTier.UNDER_10 -> TripventorySemanticColors.success
    AdmissionPriceTier.TEN_TO_30 -> MaterialTheme.colorScheme.primary
    AdmissionPriceTier.OVER_30 -> TripventorySemanticColors.warning
}

/** Custom Canvas price barometer pairing exact USD readout with a 4-tier luminous position scale. */
@Composable
internal fun PriceTierTelemetryTile(
    resolved: ResolvedPriceTier,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val accent = priceTierAccent(resolved.tier)
    val accentLight = when (resolved.tier) {
        AdmissionPriceTier.FREE, AdmissionPriceTier.UNDER_10 -> Color(0xFF83DEC0)
        AdmissionPriceTier.TEN_TO_30 -> Color(0xFFA8B8FF)
        AdmissionPriceTier.OVER_30 -> Color(0xFFFFD8A3)
    }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val priceTitle = strings.text(UiTextExperience.factorKey(ExperienceFactorCode.ADMISSION_PRICE))
    val description = "$priceTitle: ${resolved.exactLabel} (${resolved.tier.label})"
    val minTierOrdinal = classifyUsdTier(resolved.minUsd).ordinal
    val maxTierOrdinal = resolved.tier.ordinal
    val startFraction = usdScaleFraction(resolved.minUsd)
    val endFraction = usdScaleFraction(resolved.maxUsd)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = description }
            .testTag("place-experience-price-tier"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(ExperienceGlyphs.Currency, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(
                    priceTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    resolved.exactLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                ) {
                    Text(
                        resolved.tier.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val w = size.width
                val trackH = 6.dp.toPx()
                val trackTop = (size.height - trackH) / 2f
                val gap = 4.dp.toPx()
                val segCount = AdmissionPriceTier.entries.size
                val segW = (w - gap * (segCount - 1)) / segCount
                val segRadius = CornerRadius(trackH / 2f, trackH / 2f)

                for (i in 0 until segCount) {
                    val left = i * (segW + gap)
                    val active = i in minTierOrdinal..maxTierOrdinal
                    if (active) {
                        drawRoundRect(
                            color = accent.copy(alpha = 0.24f),
                            topLeft = Offset((left - 1.5.dp.toPx()).coerceAtLeast(0f), trackTop - 2.5.dp.toPx()),
                            size = Size((segW + 3.dp.toPx()).coerceAtMost(w - (left - 1.5.dp.toPx()).coerceAtLeast(0f)), trackH + 5.dp.toPx()),
                            cornerRadius = CornerRadius(trackH, trackH),
                        )
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(accent, accentLight),
                                startX = left,
                                endX = left + segW,
                            ),
                            topLeft = Offset(left, trackTop),
                            size = Size(segW, trackH),
                            cornerRadius = segRadius,
                        )
                    } else {
                        drawRoundRect(
                            color = track,
                            topLeft = Offset(left, trackTop),
                            size = Size(segW, trackH),
                            cornerRadius = segRadius,
                        )
                    }
                }

                val centerY = size.height / 2f
                val startX = (startFraction * w).coerceIn(5.dp.toPx(), w - 5.dp.toPx())
                val endX = (endFraction * w).coerceIn(startX, w - 5.dp.toPx())
                if (resolved.minUsd < resolved.maxUsd && endX - startX > 3.dp.toPx()) {
                    drawLine(
                        color = Color(0xFFE8EEFF).copy(alpha = 0.92f),
                        start = Offset(startX, centerY),
                        end = Offset(endX, centerY),
                        strokeWidth = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(accent, radius = 4.5.dp.toPx(), center = Offset(startX, centerY))
                    drawCircle(Color(0xFFE8EEFF), radius = 2.4.dp.toPx(), center = Offset(startX, centerY))
                    drawCircle(accent, radius = 4.5.dp.toPx(), center = Offset(endX, centerY))
                    drawCircle(Color(0xFFE8EEFF), radius = 2.4.dp.toPx(), center = Offset(endX, centerY))
                } else {
                    drawCircle(accent.copy(alpha = 0.35f), radius = 7.dp.toPx(), center = Offset(endX, centerY))
                    drawCircle(accent, radius = 4.8.dp.toPx(), center = Offset(endX, centerY))
                    drawCircle(Color(0xFFE8EEFF), radius = 2.5.dp.toPx(), center = Offset(endX, centerY))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AdmissionPriceTier.entries.forEach { bracket ->
                    val active = bracket == resolved.tier
                    Text(
                        bracket.label,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Compact capsule chip matching Tripventory's Explore filter pills. */
@Composable
internal fun ExperiencePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    filledPrimary: Boolean = false,
) {
    val bg = when {
        selected && filledPrimary -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val fg = when {
        selected && filledPrimary -> MaterialTheme.colorScheme.onPrimary
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = if (selected) {
        if (filledPrimary) null else BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected },
    ) {
        Surface(shape = RoundedCornerShape(50), color = bg, border = border) {
            Row(
                Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icon?.let {
                    Icon(it, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontSize = 12.sp,
                    color = fg,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

/** Compact visible capsule inside a full 48 dp selection target. Labels wrap instead of truncating. */
@Composable
internal fun ExperienceInterestPill(
    label: String,
    accessibilityLabel: String,
    selected: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                this.selected = selected
                contentDescription = accessibilityLabel
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(50),
            color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
            border = BorderStroke(
                1.dp,
                if (selected) colors.primary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.42f),
            ),
        ) {
            Row(
                Modifier.heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (selected) StatIcons.CheckCircle else icon,
                    contentDescription = null,
                    tint = foreground,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = foreground,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Unified borderless tonal surface grouping multiple hairline-separated disclosure rows. */
@Composable
internal fun ExperienceDrawerGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/** One compact hairline-delimited row inside an [ExperienceDrawerGroup]. */
@Composable
internal fun ExperienceDrawerRow(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    tag: String,
    onToggle: () -> Unit,
    badge: String? = null,
    showTopDivider: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expansionState = LocalUiStrings.current.text(if (expanded) UiTextExperience.EXPANDED else UiTextExperience.COLLAPSED)
    Column(Modifier.fillMaxWidth()) {
        if (showTopDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .background(if (expanded) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f) else Color.Transparent)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .testTag(tag)
                .semantics { stateDescription = expansionState },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!badge.isNullOrBlank()) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            Icon(
                if (expanded) ExperienceGlyphs.ChevronUp else ExperienceGlyphs.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}

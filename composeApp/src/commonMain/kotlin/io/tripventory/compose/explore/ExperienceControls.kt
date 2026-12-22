package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.experience.ConstraintFit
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
    val exactLabel: String?,
)

// Coarse bucket rates solely for assigning approximate USD brackets ($0 / <$10 / $10–30 / $30+).
private val USD_BUCKET_RATES = mapOf(
    "USD" to 1.0,
    "EUR" to 1.1,
    "GBP" to 1.27,
    "CHF" to 1.12,
    "CAD" to 0.74,
    "AUD" to 0.66,
    "JPY" to 0.0067,
    "PLN" to 0.25,
    "CZK" to 0.044,
    "INR" to 0.012,
    "MXN" to 0.055,
)

private fun formatMajorAmount(amount: Double, currency: String, strings: UiStrings): String {
    val rounded = amount.roundToLong()
    return if (abs(amount - rounded) < 0.01) strings.integer(rounded) else strings.decimal(amount, 2)
}

private fun classifyUsdTier(maxUsd: Double): AdmissionPriceTier = when {
    maxUsd <= 0.0 -> AdmissionPriceTier.FREE
    maxUsd < 10.0 -> AdmissionPriceTier.UNDER_10
    maxUsd <= 30.0 -> AdmissionPriceTier.TEN_TO_30
    else -> AdmissionPriceTier.OVER_30
}

/**
 * Classifies an attraction's verified admission facts into a compact USD bracket.
 * Uses fresh canonical facts first; falls back to aggregating fresh variant admission facts.
 * Returns null for missing or unsupported currencies rather than guessing.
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
            return if (isFree) ResolvedPriceTier(AdmissionPriceTier.FREE, null) else null
        }
        val currencies = prices.mapNotNull { it.currency }.distinct()
        var maxUsd = -1.0
        var minLocal = Double.MAX_VALUE
        var maxLocal = -1.0
        val singleCurrency = currencies.singleOrNull()
        for (m in prices) {
            val code = m.currency ?: return null
            val rate = USD_BUCKET_RATES[code] ?: return null
            val scale = m.currencyScale ?: 0
            val divisor = (1..scale).fold(1.0) { acc, _ -> acc * 10.0 }
            val lo = m.minimum / divisor
            val hi = m.maximum / divisor
            if (hi * rate > maxUsd) maxUsd = hi * rate
            if (singleCurrency != null) {
                if (lo < minLocal) minLocal = lo
                if (hi > maxLocal) maxLocal = hi
            }
        }
        if (maxUsd < 0.0) return null
        val exact = if (singleCurrency != null && maxLocal > 0.0) {
            val loText = formatMajorAmount(minLocal, singleCurrency, strings)
            val hiText = formatMajorAmount(maxLocal, singleCurrency, strings)
            if (loText == hiText) "$hiText $singleCurrency" else "$loText–$hiText $singleCurrency"
        } else null
        return ResolvedPriceTier(classifyUsdTier(maxUsd), exact)
    }

    return resolveFromFactors(guide.freshFactors())
        ?: resolveFromFactors(guide.variants.flatMap { it.factors })
}

internal fun priceTierFit(actual: AdmissionPriceTier?, cap: AdmissionPriceTier): ConstraintFit = when {
    actual == null -> ConstraintFit.UNKNOWN
    actual.ordinal <= cap.ordinal -> ConstraintFit.WITHIN
    else -> ConstraintFit.EXCEEDS
}

@Composable
private fun priceTierAccent(tier: AdmissionPriceTier): Color = when (tier) {
    AdmissionPriceTier.FREE, AdmissionPriceTier.UNDER_10 -> TripventorySemanticColors.success
    AdmissionPriceTier.TEN_TO_30 -> MaterialTheme.colorScheme.primary
    AdmissionPriceTier.OVER_30 -> TripventorySemanticColors.warning
}

/** Sleek 4-segment visual USD bracket strip (`$0 · <$10 · $10–30 · $30+`). */
@Composable
internal fun PriceTierTelemetryTile(
    resolved: ResolvedPriceTier,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val accent = priceTierAccent(resolved.tier)
    Surface(
        modifier = modifier.fillMaxWidth().testTag("place-experience-price-tier"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(ExperienceGlyphs.Currency, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(
                    strings.text(UiTextExperience.factorKey(ExperienceFactorCode.ADMISSION_PRICE)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    resolved.tier.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                resolved.exactLabel?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AdmissionPriceTier.entries.forEach { bracket ->
                    val active = bracket == resolved.tier
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        color = if (active) accent.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                        border = if (active) BorderStroke(1.dp, accent.copy(alpha = 0.7f)) else null,
                    ) {
                        Text(
                            bracket.label,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(vertical = 3.dp, horizontal = 2.dp),
                        )
                    }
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
    Surface(
        shape = RoundedCornerShape(50),
        color = bg,
        border = border,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected },
    ) {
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
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Compact unified segmented bar control (replaces bulky Material FilterChips). */
@Composable
internal fun <T> ExperienceSegmentedBar(
    options: List<T>,
    selectedOption: T?,
    label: (T) -> String,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val isSelected = option == selectedOption
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(role = Role.Tab) { onSelect(option) }
                        .semantics { selected = isSelected }
                        .testTag(tag(option)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(option),
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 12.sp,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

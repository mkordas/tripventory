package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.experience.PlaceTimingAssessment
import io.tripventory.shared.experience.TripTimingAdvice

private const val MAX_INLINE_TIMING_PLACES = 5

internal fun formatTimingPlaceNames(
    places: List<PlaceTimingAssessment>,
    limit: Int = MAX_INLINE_TIMING_PLACES,
): String {
    if (places.size <= limit) return places.joinToString(", ") { it.name }
    val shown = places.take(limit).joinToString(", ") { it.name }
    return "$shown +${places.size - limit}"
}

/**
 * Read-only seasonal timing summary strip for Collection detail and Road Trip detail screens.
 * Renders nothing when all items lack experience summaries.
 */
@Composable
internal fun SeasonalTimingSummaryStrip(
    advice: TripTimingAdvice,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    selectedMonth: Int? = null,
    onSelectMonth: ((Int?) -> Unit)? = null,
    partialScope: Boolean = false,
) {
    if (!advice.hasAnyTimingData) return
    val hasBodyContent = advice.bestOverlappingRanges.isNotEmpty() ||
        advice.avoidPlaces.isNotEmpty() ||
        advice.mixedCautionPlaces.isNotEmpty() ||
        advice.peakPlaces.isNotEmpty() ||
        advice.unknownCount > 0
    if (!hasBodyContent && onSelectMonth == null) return

    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme

    Surface(
        modifier = modifier.fillMaxWidth().testTag("$tagPrefix-timing-strip"),
        shape = RoundedCornerShape(12.dp),
        color = scheme.surfaceContainer,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = StatIcons.CalendarMonth,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = strings.text(if (partialScope) UiTextExperience.TIMING_ASSISTANT_TITLE_SHOWN else UiTextExperience.TIMING_ASSISTANT_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                )
            }

            if (onSelectMonth != null) {
                val monthOptions: List<Int?> = listOf(null) + (1..12).toList()
                val monthListState = rememberLazyListState()
                LaunchedEffect(selectedMonth) {
                    val targetIndex = selectedMonth?.coerceIn(1, 12) ?: 0
                    monthListState.animateScrollToItem(targetIndex)
                }
                LazyRow(
                    state = monthListState,
                    modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-timing-months"),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(monthOptions) { month ->
                        val label = if (month == null) {
                            strings.text(UiTextExperience.TIMING_ASSISTANT_MONTH_ALL)
                        } else {
                            strings.shortMonthName(month)
                        }
                        val tag = if (month == null) "$tagPrefix-timing-month-all" else "$tagPrefix-timing-month-$month"
                        ChoicePill(
                            label = label,
                            chosen = selectedMonth == month,
                            tag = tag,
                            onPick = { onSelectMonth(month) },
                        )
                    }
                }
            }

            if (advice.bestOverlappingRanges.isNotEmpty()) {
                val formatted = formatMonthRanges(advice.bestOverlappingRanges, strings)
                val compromise = advice.bestOverlapHasAvoidWarnings
                TimingSummaryLine(
                    icon = if (compromise) StatIcons.Info else StatIcons.CalendarMonth,
                    tint = if (compromise) TripventorySemanticColors.warning else scheme.primary,
                    text = strings.text(
                        if (compromise) UiTextExperience.TIMING_ASSISTANT_COMPROMISE
                        else UiTextExperience.TIMING_ASSISTANT_BEST_OVERLAP,
                        formatted,
                    ),
                    tag = "$tagPrefix-timing-overlap",
                    maxLines = if (compromise) Int.MAX_VALUE else 3,
                )
            }

            if (advice.avoidPlaces.isNotEmpty()) {
                TimingSummaryLine(
                    icon = StatIcons.Shield,
                    tint = TripventorySemanticColors.warning,
                    text = strings.text(
                        UiTextExperience.TIMING_ASSISTANT_AVOID,
                        formatTimingPlaceNames(advice.avoidPlaces),
                    ),
                    tag = "$tagPrefix-timing-avoid",
                )
            }

            if (advice.mixedCautionPlaces.isNotEmpty()) {
                TimingSummaryLine(
                    icon = StatIcons.Info,
                    tint = TripventorySemanticColors.warning,
                    text = strings.text(
                        UiTextExperience.TIMING_ASSISTANT_MIXED,
                        formatTimingPlaceNames(advice.mixedCautionPlaces),
                    ),
                    tag = "$tagPrefix-timing-mixed",
                )
            }

            if (advice.peakPlaces.isNotEmpty()) {
                TimingSummaryLine(
                    icon = StatIcons.CheckCircle,
                    tint = TripventorySemanticColors.success,
                    text = strings.text(
                        UiTextExperience.TIMING_ASSISTANT_PEAK,
                        formatTimingPlaceNames(advice.peakPlaces),
                    ),
                    tag = "$tagPrefix-timing-peak",
                )
            }

            if (advice.unknownCount > 0) {
                Text(
                    text = strings.text(UiTextExperience.TIMING_ASSISTANT_UNKNOWN_COUNT, advice.unknownCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("$tagPrefix-timing-unknown"),
                )
            }
        }
    }
}

@Composable
private fun TimingSummaryLine(
    icon: ImageVector,
    tint: Color,
    text: String,
    tag: String,
    maxLines: Int = 3,
) {
    Row(
        modifier = Modifier.fillMaxWidth().testTag(tag),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

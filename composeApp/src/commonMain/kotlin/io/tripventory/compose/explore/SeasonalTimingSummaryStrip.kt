package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CardDetailsDisclosure
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.UiTextWorld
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
    val surfaceColor = scheme.surfaceContainer

    Surface(
        modifier = modifier.fillMaxWidth().testTag("$tagPrefix-timing-strip"),
        shape = RoundedCornerShape(12.dp),
        color = surfaceColor,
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
                val monthListState = rememberLazyListState(
                    initialFirstVisibleItemIndex = (selectedMonth ?: 1).coerceIn(1, 12) - 1,
                )
                LaunchedEffect(selectedMonth) {
                    val targetIndex = (selectedMonth ?: 1).coerceIn(1, 12) - 1
                    val layout = monthListState.layoutInfo
                    val alreadyVisible = layout.visibleItemsInfo.any { item ->
                        item.index == targetIndex && item.offset >= layout.viewportStartOffset &&
                            item.offset + item.size <= layout.viewportEndOffset
                    }
                    if (!alreadyVisible) monthListState.animateScrollToItem(targetIndex)
                }
                val allMonths: @Composable () -> Unit = {
                    ChoicePill(
                        label = strings.text(UiTextExperience.TIMING_ASSISTANT_MONTH_ALL),
                        chosen = selectedMonth == null,
                        tag = "$tagPrefix-timing-month-all",
                        stableSelectionLayout = true,
                        onPick = { onSelectMonth(null) },
                    )
                }
                val monthPills: @Composable (Modifier) -> Unit = { rowModifier ->
                    Box(
                        modifier = rowModifier.drawWithContent {
                            drawContent()
                            val fadeWidth = 14.dp.toPx().coerceAtMost(size.width / 2f)
                            if (monthListState.canScrollBackward && fadeWidth > 0f) {
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(surfaceColor, Color.Transparent),
                                        startX = 0f,
                                        endX = fadeWidth,
                                    ),
                                    topLeft = Offset.Zero,
                                    size = Size(fadeWidth, size.height),
                                )
                            }
                            if (monthListState.canScrollForward && fadeWidth > 0f) {
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colors = listOf(Color.Transparent, surfaceColor),
                                        startX = size.width - fadeWidth,
                                        endX = size.width,
                                    ),
                                    topLeft = Offset(size.width - fadeWidth, 0f),
                                    size = Size(fadeWidth, size.height),
                                )
                            }
                        },
                    ) {
                        LazyRow(
                            state = monthListState,
                            modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-timing-months"),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            // Selection changes the advice below, not the identity or geometry
                            // of keyboard-focusable month controls.
                            items((1..12).toList(), key = { it }) { month ->
                                ChoicePill(
                                    label = strings.shortMonthName(month),
                                    chosen = selectedMonth == month,
                                    tag = "$tagPrefix-timing-month-$month",
                                    stableSelectionLayout = true,
                                    onPick = { onSelectMonth(month) },
                                )
                            }
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // Keep the reset reachable even when the current month is offscreen.
                    // At narrow widths / large type, give the month rail the full width.
                    if (maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) < 280f) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            allMonths()
                            monthPills(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            allMonths()
                            Box(
                                Modifier
                                    .width(1.dp)
                                    .height(20.dp)
                                    .background(scheme.outlineVariant.copy(alpha = 0.45f)),
                            )
                            monthPills(Modifier.weight(1f))
                        }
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
                TimingPlacesLine(
                    icon = StatIcons.Shield,
                    tint = TripventorySemanticColors.warning,
                    textKey = UiTextExperience.TIMING_ASSISTANT_AVOID,
                    places = advice.avoidPlaces,
                    tag = "$tagPrefix-timing-avoid",
                )
            }

            if (advice.mixedCautionPlaces.isNotEmpty()) {
                TimingPlacesLine(
                    icon = StatIcons.Info,
                    tint = TripventorySemanticColors.warning,
                    textKey = UiTextExperience.TIMING_ASSISTANT_MIXED,
                    places = advice.mixedCautionPlaces,
                    tag = "$tagPrefix-timing-mixed",
                )
            }

            if (advice.peakPlaces.isNotEmpty()) {
                TimingPlacesLine(
                    icon = StatIcons.CheckCircle,
                    tint = TripventorySemanticColors.success,
                    textKey = UiTextExperience.TIMING_ASSISTANT_PEAK,
                    places = advice.peakPlaces,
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

/** The compact preview must not make any seasonal warning inaccessible. */
@Composable
private fun TimingPlacesLine(
    icon: ImageVector,
    tint: Color,
    textKey: String,
    places: List<PlaceTimingAssessment>,
    tag: String,
) {
    val strings = LocalUiStrings.current
    TimingSummaryLine(
        icon = icon,
        tint = tint,
        text = strings.text(textKey, formatTimingPlaceNames(places)),
        tag = tag,
        maxLines = Int.MAX_VALUE,
    )
    if (places.size > MAX_INLINE_TIMING_PLACES) {
        CardDetailsDisclosure(
            identity = places.joinToString("|") { it.id },
            tag = "$tag-all",
            label = strings.text(UiTextWorld.EXPLORE_LEDGER_SHOW_ALL, strings.integer(places.size.toLong())),
        ) {
            Text(
                text = places.joinToString("\n") { it.name },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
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

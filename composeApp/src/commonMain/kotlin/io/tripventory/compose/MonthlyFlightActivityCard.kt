package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.api.MonthlyFlightActivityDto

/**
 * Yearly travel recap and accessible 12-month flight activity chart (TV-054, TV-055).
 *
 * Always renders all 12 calendar months (including empty months with 0 flights / 0 km),
 * supports switching calendar years, surfaces partial-coordinate caveats explicitly, and
 * keeps non-flight transport distance strictly separate.
 */
@Composable
internal fun MonthlyFlightActivityCard(
    statistics: FlightStatisticsDto,
    selectedYearOverride: Int?,
    loading: Boolean,
    strings: UiStrings,
    onSelectYear: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    showYearControls: Boolean = true
) {
    val year = statistics.referenceYear
    val period = statistics.currentYear
    val monthsByNumber = statistics.monthlyActivity.associateBy { it.month }
    val allTwelveMonths = (1..12).map { month ->
        monthsByNumber[month] ?: MonthlyFlightActivityDto(
            month = month,
            completedFlightCount = 0,
            flownDistanceKm = 0.0
        )
    }
    val maxFlights = allTwelveMonths.maxOfOrNull { it.completedFlightCount }?.coerceAtLeast(1) ?: 1
    val maxDistance = allTwelveMonths.maxOfOrNull { it.flownDistanceKm }?.takeIf { it > 0.0 } ?: 1.0
    val chartSummaryA11y = strings.text(
        UiText.MONTHLY_CHART_A11Y_SUMMARY,
        year,
        period.completedFlightCount,
        strings.decimal(period.flownDistanceKm, 1)
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth().testTag("monthly-flight-activity-card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactHeader = maxWidth < 440.dp
                if (compactHeader) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = strings.text(UiText.RECAP_TITLE, year),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("yearly-recap-title")
                        )
                        if (showYearControls) YearControls(
                            year = year,
                            selectedYearOverride = selectedYearOverride,
                            loading = loading,
                            strings = strings,
                            onSelectYear = onSelectYear
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.text(UiText.RECAP_TITLE, year),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("yearly-recap-title")
                        )
                        if (showYearControls) YearControls(
                            year = year,
                            selectedYearOverride = selectedYearOverride,
                            loading = loading,
                            strings = strings,
                            onSelectYear = onSelectYear
                        )
                    }
                }
            }

            if (period.completedFlightCount == 0) {
                Text(
                    text = strings.text(UiText.RECAP_EMPTY_YEAR, year),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("yearly-recap-empty")
                )
            } else {
                Text(
                    text = strings.text(
                        UiText.RECAP_SUMMARY_LINE,
                        period.completedFlightCount,
                        strings.decimal(period.flownDistanceKm, 1)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("yearly-recap-summary")
                )
            }

            if (period.plannedFlightCount > 0) {
                Text(
                    text = strings.text(UiText.RECAP_PLANNED_NOTE, year, period.plannedFlightCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("yearly-recap-planned")
                )
            }

            if (period.flownSegmentsMissingCoordinates > 0) {
                Text(
                    text = strings.text(UiText.RECAP_PARTIAL_CAVEAT, period.flownSegmentsMissingCoordinates),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("yearly-recap-partial")
                )
            }

            if (period.completedFlightCount > 0) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = chartSummaryA11y }
                        .testTag("monthly-flight-chart")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = strings.text(UiText.MONTHLY_CHART_TITLE, year),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )

                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val singleRow = maxWidth >= 500.dp
                            if (singleRow) {
                                MonthlyBarRow(
                                    months = allTwelveMonths,
                                    maxFlights = maxFlights,
                                    maxDistance = maxDistance,
                                    strings = strings
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    MonthlyBarRow(
                                        months = allTwelveMonths.take(6),
                                        maxFlights = maxFlights,
                                        maxDistance = maxDistance,
                                        strings = strings
                                    )
                                    MonthlyBarRow(
                                        months = allTwelveMonths.drop(6),
                                        maxFlights = maxFlights,
                                        maxDistance = maxDistance,
                                        strings = strings
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YearControls(
    year: Int,
    selectedYearOverride: Int?,
    loading: Boolean,
    strings: UiStrings,
    onSelectYear: (Int?) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = { onSelectYear((year - 1).coerceAtLeast(1900)) },
            enabled = !loading && year > 1900,
            modifier = Modifier
                .semantics { contentDescription = strings.text(UiText.RECAP_PREV_YEAR) }
                .testTag("recap-prev-year")
        ) {
            Text("‹")
        }
        Text(
            text = year.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.widthIn(min = 48.dp).testTag("recap-year-value"),
            textAlign = TextAlign.Center
        )
        OutlinedButton(
            onClick = { onSelectYear((year + 1).coerceAtMost(2200)) },
            enabled = !loading && year < 2200,
            modifier = Modifier
                .semantics { contentDescription = strings.text(UiText.RECAP_NEXT_YEAR) }
                .testTag("recap-next-year")
        ) {
            Text("›")
        }
        if (selectedYearOverride != null) {
            TextButton(
                onClick = { onSelectYear(null) },
                enabled = !loading,
                modifier = Modifier.testTag("recap-current-year-reset")
            ) {
                Text(strings.text(UiText.RECAP_CURRENT_YEAR_BTN))
            }
        }
    }
}

@Composable
private fun MonthlyBarRow(
    months: List<MonthlyFlightActivityDto>,
    maxFlights: Int,
    maxDistance: Double,
    strings: UiStrings
) {
    val maxBarHeightDp = 72.dp
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        months.forEach { entry ->
            val monthLabel = strings.shortMonthName(entry.month)
            val a11yLabel = strings.text(
                UiText.MONTHLY_CHART_MONTH_A11Y,
                monthLabel,
                entry.completedFlightCount,
                strings.decimal(entry.flownDistanceKm, 1)
            )
            val heightFraction = when {
                entry.completedFlightCount == 0 -> 0f
                entry.flownDistanceKm > 0.0 -> (entry.flownDistanceKm / maxDistance).toFloat().coerceIn(0.18f, 1f)
                else -> (entry.completedFlightCount.toFloat() / maxFlights.toFloat()).coerceIn(0.18f, 1f)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) { contentDescription = a11yLabel }
                    .testTag("monthly-chart-bar-${entry.month}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = entry.completedFlightCount.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (entry.completedFlightCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (entry.completedFlightCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Box(
                    modifier = Modifier.fillMaxWidth().height(maxBarHeightDp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val barHeight = if (entry.completedFlightCount > 0) {
                        (maxBarHeightDp * heightFraction).coerceAtLeast(10.dp)
                    } else {
                        4.dp
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.7f)
                            .height(barHeight)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(
                                if (entry.completedFlightCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                    )
                }
                Text(
                    text = monthLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.OverviewMonthDto

private val MAX_BAR_HEIGHT = 84.dp

/**
 * Flights by calendar month: all years combined by default, the months of one year once a year is chosen. Always twelve bars,
 * including empty months. Bar height follows the number of flights (distance breaks ties between equal counts).
 */
@Composable
internal fun OverviewMonthlyChart(months: List<OverviewMonthDto>, year: Int?, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val byMonth = months.associateBy { it.month }
    val all = (1..12).map { byMonth[it] ?: OverviewMonthDto(it) }
    val totalFlights = all.sumOf { it.flights }
    val maxFlights = all.maxOf { it.flights }.coerceAtLeast(1)
    val summary = strings.text(UiTextWorld.OVERVIEW_MONTHLY_A11Y_SUMMARY, totalFlights, strings.decimal(all.sumOf { it.distanceKm }, 0))
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = summary }.testTag("overview-monthly-chart")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (year == null) strings.text(UiTextWorld.OVERVIEW_MONTHLY_TITLE_ALL) else strings.text(UiTextWorld.OVERVIEW_MONTHLY_TITLE_YEAR, year),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("overview-monthly-title")
            )
            if (totalFlights == 0) {
                Text(strings.text(UiTextWorld.OVERVIEW_MONTHLY_EMPTY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    all.forEach { entry ->
                        val label = strings.shortMonthName(entry.month)
                        val a11y = strings.text(UiTextWorld.OVERVIEW_MONTHLY_A11Y, label, entry.flights, strings.decimal(entry.distanceKm, 0))
                        val busiest = entry.flights == maxFlights
                        Column(
                            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = a11y }.testTag("overview-monthly-bar-${entry.month}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                entry.flights.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (entry.flights > 0) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (entry.flights > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Box(Modifier.fillMaxWidth().height(MAX_BAR_HEIGHT), contentAlignment = Alignment.BottomCenter) {
                                val height = if (entry.flights == 0) 4.dp else (MAX_BAR_HEIGHT * (entry.flights.toFloat() / maxFlights)).coerceAtLeast(10.dp)
                                Box(
                                    Modifier.fillMaxWidth(0.72f).height(height).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).background(
                                        when {
                                            entry.flights == 0 -> MaterialTheme.colorScheme.surfaceVariant
                                            busiest -> MaterialTheme.colorScheme.tertiary
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                    )
                                )
                            }
                            Text(label, fontSize = 10.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

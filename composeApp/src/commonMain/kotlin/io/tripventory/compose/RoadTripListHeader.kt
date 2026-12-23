package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The heading and localized sort controls reflow instead of squeezing one another. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoadTripListHeader(
    count: Int,
    sort: TripSort,
    strings: UiStrings,
    onSortChanged: (TripSort) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 600.dp || LocalDensity.current.fontScale > 1.2f
        val heading: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    strings.text(UiText.MY_TRIPS),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("road-trip-list-heading"),
                )
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
                }
            }
        }
        val controls: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = sort == TripSort.ADDED,
                    onClick = { onSortChanged(TripSort.ADDED) },
                    label = { Text(strings.text(UiTextWorld.ROAD_SORT_ADDED), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("road-trip-sort-added"),
                )
                FilterChip(
                    selected = sort == TripSort.TRIP_DATE,
                    onClick = { onSortChanged(TripSort.TRIP_DATE) },
                    label = { Text(strings.text(UiTextWorld.ROAD_SORT_DATE), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("road-trip-sort-date"),
                )
            }
        }
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                heading()
                controls()
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                heading()
                Spacer(Modifier.weight(1f))
                controls()
            }
        }
    }
}

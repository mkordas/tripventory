package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripDto

/**
 * "Italy, ★ Vatican City": each country once. A country this trip reached for the first time carries a star, tinted, and hovering
 * (or long-pressing / tapping) it explains first recorded visit, not first-ever travel.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TripCountriesRow(
    trip: RoadTripDto, strings: UiStrings, style: TextStyle, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, trailingContent: @Composable () -> Unit = {},
) {
    val entries = tripCountryEntries(trip)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val freshStyle = style.copy(fontWeight = FontWeight.SemiBold)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically, maxLines = maxLines) {
        entries.forEachIndexed { index, (name, fresh) ->
            val label = if (index < entries.lastIndex) "$name," else name
            if (fresh) {
                // Keep the real star beside the first line of the name. Let the actual
                // two text nodes measure naturally; a separately estimated wrapper width
                // can wrap a short translated label on Web or clip a long one on JVM.
                val freshWidth = if (density.fontScale > 1.25f) Modifier.fillMaxWidth() else Modifier
                TooltipBox(
                    modifier = freshWidth,
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { DisableSelection { PlainTooltip { Text(strings.text(UiTextWorld.ROAD_NEW_LEGEND).removePrefix("★").trim(), style = MaterialTheme.typography.bodySmall) } } },
                    state = rememberTooltipState()
                ) {
                    val description = strings.text(UiTextWorld.ROAD_FIRST_TIME, name)
                    Row(freshWidth.testTag("road-trip-country-fresh-${trip.id}-$index")
                        .semantics(mergeDescendants = true) { contentDescription = description },
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("★", Modifier.width(IntrinsicSize.Max).alignByBaseline().testTag("road-trip-country-star-${trip.id}-$index"),
                            style = freshStyle, color = color)
                        Text(label, Modifier.width(IntrinsicSize.Max).alignByBaseline(), style = freshStyle, color = color)
                    }
                }
            } else {
                Text(label, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailingContent()
    }
}

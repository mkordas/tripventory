package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripDto
import kotlin.math.ceil

/**
 * "Italy, ★ Vatican City": each country once. A country this trip reached for the first time carries a star, tinted, and hovering
 * (or long-pressing / tapping) it explains first recorded visit, not first-ever travel.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TripCountriesRow(trip: RoadTripDto, strings: UiStrings, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    val entries = tripCountryEntries(trip)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val freshStyle = style.copy(fontWeight = FontWeight.SemiBold)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), maxLines = maxLines) {
        entries.forEachIndexed { index, (name, fresh) ->
            val label = if (index < entries.lastIndex) "$name," else name
            if (fresh) {
                // Keep short stars inline at ordinary font sizes, but reserve their actual
                // unconstrained paragraph width, rounded up with physical-pixel breathing room.
                // An exact width (not just a minimum) keeps Text's intrinsic measuring from
                // reallocating a fractional last glyph; width respects FlowRow constraints,
                // so long names still wrap at the available width.
                val freshText = "★ $label"
                val freshWidth = if (density.fontScale > 1.25f) Modifier.fillMaxWidth() else {
                    val measured = measurer.measure(freshText, style = freshStyle, softWrap = false)
                    val pixels = ceil(measured.multiParagraph.width).toInt() + 2
                    Modifier.width(with(density) { pixels.toDp() })
                }
                TooltipBox(
                    modifier = freshWidth,
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { DisableSelection { PlainTooltip { Text(strings.text(UiTextWorld.ROAD_NEW_LEGEND).removePrefix("★").trim(), style = MaterialTheme.typography.bodySmall) } } },
                    state = rememberTooltipState()
                ) {
                    val description = strings.text(UiTextWorld.ROAD_FIRST_TIME, name)
                    Text(freshText, modifier = freshWidth.semantics { contentDescription = description },
                        style = freshStyle, color = color)
                }
            } else {
                Text(label, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

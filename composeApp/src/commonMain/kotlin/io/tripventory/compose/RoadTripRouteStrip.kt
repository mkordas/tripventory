package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripCityStopDto

/** The places of a trip as dots joined by a dotted line; passing-through places are hollow and dimmed. */
@Composable
internal fun RoadTripRouteStrip(stops: List<RoadTripCityStopDto>, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outline
    Row(modifier.horizontalScroll(rememberScrollState()).testTag("road-trip-route-strip"), verticalAlignment = Alignment.CenterVertically) {
        stops.forEachIndexed { index, stop ->
            if (index > 0) {
                Canvas(Modifier.padding(horizontal = 6.dp).width(22.dp).height(2.dp)) {
                    drawLine(muted, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
                }
            }
            Box(
                Modifier.size(9.dp).let { if (stop.transit) it.border(1.5.dp, muted, CircleShape) else it.background(primary, CircleShape) }
            )
            Text(
                stop.cityName,
                style = MaterialTheme.typography.labelMedium,
                fontStyle = if (stop.transit) FontStyle.Italic else FontStyle.Normal,
                color = if (stop.transit) muted else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 5.dp).widthIn(max = 144.dp)
            )
        }
    }
}

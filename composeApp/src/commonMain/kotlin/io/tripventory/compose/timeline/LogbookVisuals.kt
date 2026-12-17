package io.tripventory.compose.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons

// Presentation only: never infer an airport identity from a display title.
private val routeTitle = Regex("([A-Z]{3}|N/A)\\s*→\\s*([A-Z]{3}|N/A)")

internal fun logbookFlightCodes(title: String): Pair<String, String>? =
    routeTitle.matchEntire(title)?.destructured?.let { (origin, destination) -> origin to destination }

/** A compact route diagram shared by the timeline and the featured anniversary. */
@Composable
internal fun LogbookFlightRoute(title: String, modifier: Modifier = Modifier) {
    val codes = logbookFlightCodes(title)
    if (codes == null) {
        Text(title, modifier = modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        return
    }
    BoxWithConstraints(modifier.widthIn(max = 320.dp).fillMaxWidth().testTag("logbook-flight-route")) {
        if (maxWidth.value < 156f * LocalDensity.current.fontScale) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            return@BoxWithConstraints
        }
        FlightCodeDiagram(codes)
    }
}

@Composable
private fun FlightCodeDiagram(codes: Pair<String, String>) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(codes.first, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Box(Modifier.weight(1f).widthIn(max = 160.dp).height(32.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val inset = 3.dp.toPx()
                val baseline = size.height * .76f
                val path = Path().apply {
                    moveTo(inset, baseline)
                    cubicTo(size.width * .32f, size.height * .05f, size.width * .68f, size.height * .05f, size.width - inset, baseline)
                }
                drawPath(path, accent.copy(alpha = .7f), style = Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                ))
                drawCircle(accent, 2.5.dp.toPx(), Offset(inset, baseline))
                drawCircle(accent, 2.5.dp.toPx(), Offset(size.width - inset, baseline))
            }
            Icon(TripventoryIcons.Flight, contentDescription = "→", tint = accent,
                modifier = Modifier.size(20.dp).rotate(90f))
        }
        Text(codes.second, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

/** Draw the rail behind the row, including its bottom spacing, so variable-height cards stay connected. */
@Composable
internal fun LogbookTimelineItem(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().drawBehind {
            val x = 7.dp.toPx()
            val nodeY = 24.dp.toPx()
            drawLine(accent.copy(alpha = .32f), Offset(x, if (first) nodeY else 0f),
                Offset(x, if (last) nodeY else size.height), strokeWidth = 1.5.dp.toPx())
            drawCircle(accent.copy(alpha = .18f), 6.dp.toPx(), Offset(x, nodeY))
            drawCircle(accent, 3.dp.toPx(), Offset(x, nodeY))
        }.padding(start = 22.dp, bottom = if (last) 0.dp else 12.dp)
    ) {
        content()
    }
}

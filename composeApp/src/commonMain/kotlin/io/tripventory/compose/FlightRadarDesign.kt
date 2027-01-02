package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun RadarHeading(title: String, expanded: Boolean, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(20.dp)) {
            val radius = size.width * .46f
            val ink = colors.primary
            drawCircle(ink, radius, style = Stroke(1.5.dp.toPx()))
            drawCircle(ink.copy(.6f), radius * .54f, style = Stroke(1.dp.toPx()))
            drawArc(ink.copy(.32f), -100f, 58f, true)
            drawLine(ink, center, center + Offset(radius * .72f, -radius * .69f), 1.5.dp.toPx())
            drawCircle(colors.onSurface, 1.6.dp.toPx(), center + Offset(-radius * .46f, radius * .28f))
        }
        Text(title, Modifier.weight(1f).padding(horizontal = 10.dp), style = MaterialTheme.typography.titleSmall,
            color = colors.onPrimaryContainer)
        if (enabled) Canvas(Modifier.size(20.dp)) {
            val dy = if (expanded) -3.dp.toPx() else 3.dp.toPx()
            for (side in listOf(-6, 6)) drawLine(colors.secondary, center + Offset(side.dp.toPx(), -dy / 2),
                center + Offset(0f, dy / 2), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun RadarEndpoints(from: String, to: String, city: (String) -> String?) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 235.dp * LocalDensity.current.fontScale
        val style = if (compact) type.titleLarge else type.headlineLarge
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(from, style = style)
            Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                    val d = 15.dp.toPx()
                    if (center.x > d) for (x in listOf(0f, size.width)) {
                        val edge = Offset(x, center.y)
                        drawLine(colors.primary.copy(.52f), edge, Offset(center.x + if (x == 0f) -d else d, center.y), 1.dp.toPx())
                        drawCircle(colors.primary, 2.dp.toPx(), edge)
                    }
                }
                Icon(TripventoryIcons.Flight, null, Modifier.size(20.dp).graphicsLayer { rotationZ = 90f }, tint = colors.primary)
            }
            Text(to, style = style)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val names = listOfNotNull(city(from), city(to))
        if (maxWidth < 220.dp * LocalDensity.current.fontScale) {
            Text(names.joinToString(" – "), color = colors.secondary, style = type.bodyMedium)
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(city(from).orEmpty(), Modifier.weight(1f), color = colors.secondary, style = type.bodyMedium)
            Text(city(to).orEmpty(), Modifier.weight(1f), color = colors.secondary, style = type.bodyMedium, textAlign = TextAlign.End)
        }
    }
}

@Composable
internal fun RadarProfile(code: String?, model: String?, registration: String?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).drawBehind {
            val origin = center
            val radius = size.height * 1.65f
            val haze = Brush.radialGradient(listOf(colors.primary.copy(.32f), Color.Transparent), origin, radius)
            val fade = Brush.verticalGradient(listOf(Color.Transparent, colors.primary.copy(.24f), Color.Transparent))
            drawRect(haze, alpha = .7f)
            drawRect(Brush.verticalGradient(listOf(colors.surfaceContainerLow, Color.Transparent, colors.surfaceContainerLow)))
            for (step in 1..4) drawCircle(fade, radius * step / 4, origin, style = Stroke(1.dp.toPx()))
        }) {
            RadarArtwork(code, model)
        }
        val separator = if (LocalDensity.current.fontScale > 1.4f) "\n" else "   ·   "
        Text(listOfNotNull(model, registration).joinToString(separator), style = MaterialTheme.typography.labelLarge,
            color = colors.onPrimaryContainer, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun RadarMeasure(title: String, value: String, ink: Color, end: Boolean) {
    val align = if (end) TextAlign.End else TextAlign.Start
    Column(horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align)
        Text(value, style = MaterialTheme.typography.headlineSmall, color = ink, textAlign = align)
    }
}

@Composable
internal fun RadarRow(tag: String, active: Boolean, number: String, from: String, to: String,
                      details: String?, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (active) colors.onPrimaryContainer else colors.onSurface
    BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .background(if (active) colors.primaryContainer else Color.Transparent)
        .semantics { selected = active }.testTag(tag).clickable(role = Role.Button, onClick = select)
        .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
        val stack = maxWidth < 220.dp * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(12.dp)) {
                    drawCircle(if (active) colors.primary else colors.outline, 5.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                    if (active) drawCircle(colors.primary, 2.5.dp.toPx())
                }
                Text(from, style = MaterialTheme.typography.titleMedium, color = ink)
                Icon(TripventoryIcons.Flight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = 90f }, tint = colors.secondary)
                Text(to, style = MaterialTheme.typography.titleMedium, color = ink)
                if (!stack) Text(number, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = ink, textAlign = TextAlign.End)
            }
            if (stack) Text(number, style = MaterialTheme.typography.labelMedium, color = ink)
            if (!details.isNullOrBlank()) Text(details, Modifier.padding(start = 20.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

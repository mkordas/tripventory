package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.*
import kotlinx.datetime.*
import kotlin.math.*
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun FlightAction(
    icon: ImageVector, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true, danger: Boolean = false,
    label: @Composable () -> Unit,
) {
    val ink = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(onClick = onClick, enabled = enabled, modifier = modifier, shape = MaterialTheme.shapes.medium,
        color = ink.copy(alpha = if (danger) .06f else .10f), contentColor = if (danger) ink else MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = ink)
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
        }
    }
}

@Composable
internal fun FlightZoneClocks(
    flight: SavedFlightOption, facts: FlightTimeZoneFacts, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings,
) {
    val arrival = runCatching {
        LocalDateTime.parse((if (facts.actual) flight.actualArrivalLocal else flight.scheduledArrivalLocal).orEmpty())
    }.getOrNull()
    // Compare the same instant even on a night when the departure airport changes its clocks.
    val atOrigin = runCatching {
        val offset = UtcOffset(seconds = facts.change.arrivalOffsetMinutes * 60)
        val instant = requireNotNull(arrival).toInstant(offset)
        val origin = requireNotNull(airportOffsetAt(instant, facts.departureZone))
        (instant + origin.totalSeconds.seconds).toLocalDateTime(TimeZone.UTC) to origin.totalSeconds / 60
    }.getOrNull()
    val originOffset = atOrigin?.second ?: facts.change.departureOffsetMinutes
    val shift = facts.change.arrivalOffsetMinutes - originOffset
    val sign = if (shift > 0) "+" else if (shift < 0) "−" else ""
    val basis = strings.text(if (facts.actual) UiTextAviation.FLIGHT_DETAIL_ACTUAL else UiTextAviation.FLIGHT_DETAIL_SCHEDULED)
    Text(strings.text(UiTextAviation.FLIGHT_DETAIL_ARRIVAL) + " · " + basis,
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth.value < 262 * LocalDensity.current.fontScale
        @Composable fun Clocks(mod: Modifier) {
            ZoneDial(facts.origin, airports[facts.origin]?.cityName, atOrigin?.first, originOffset, mod)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (shift == 0) "0h" else sign + formatDuration(abs(shift).toLong()), modifier = Modifier.testTag("flight-detail-tz-summary"),
                    style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Icon(TripventoryIcons.Flight, null, Modifier.size(24.dp).graphicsLayer { rotationZ = if (stacked) 180f else 90f },
                    tint = MaterialTheme.colorScheme.primary)
            }
            ZoneDial(facts.destination, airports[facts.destination]?.cityName, arrival, facts.change.arrivalOffsetMinutes, mod)
        }
        if (stacked) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Clocks(Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Clocks(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ZoneDial(code: String, city: String?, local: LocalDateTime?, offset: Int, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (local != null) {
            val tint = if (local.hour in 6..17) scheme.tertiary else scheme.primary
            Canvas(Modifier.size(76.dp)) {
                val r = size.width / 2
                fun point(t: Float, length: Float): Offset {
                    val angle = t * 2 * PI
                    return center + Offset(sin(angle).toFloat(), -cos(angle).toFloat()) * (r * length)
                }
                drawCircle(Brush.verticalGradient(listOf(tint.copy(alpha = .24f), tint.copy(alpha = .03f))))
                drawCircle(tint.copy(alpha = .5f), r - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
                repeat(12) {
                    drawLine(tint, point(it/12f, if (it%3 == 0) .72f else .82f), point(it/12f,.88f), 1.5.dp.toPx(), StrokeCap.Round)
                }
                drawLine(scheme.onSurface, center, point((local.hour + local.minute/60f)/12, .48f), 3.dp.toPx(), StrokeCap.Round)
                drawLine(tint, center, point(local.minute/60f,.68f), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(tint, 3.dp.toPx())
            }
            Text(formatClock(local.hour, local.minute), modifier = Modifier.testTag("flight-zone-$code"), style = MaterialTheme.typography.titleLarge)
        }
        Text(city ?: code, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        Text(formatUtcOffset(offset), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
    }
}

@Composable
internal fun FlightQuickAction(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, modifier = modifier, shape = MaterialTheme.shapes.medium,
        color = scheme.primary.copy(alpha = .10f), contentColor = scheme.onSurface) {
        BoxWithConstraints(Modifier.heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
            val width = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            if (width < 88f) {
                Icon(icon, label, Modifier.size(22.dp), tint = scheme.primary)
            } else if (width < 146f) {
                Column(Modifier.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, null, Modifier.size(20.dp), tint = scheme.primary)
                    Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(icon, null, Modifier.size(20.dp), tint = scheme.primary)
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

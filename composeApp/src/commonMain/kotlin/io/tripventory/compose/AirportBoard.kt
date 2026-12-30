package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.flight.journey.UiTextFlightJourney as Journey
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDelayIndexDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import kotlinx.datetime.LocalDateTime

@Composable
internal fun DisruptionGauge(index: AirportDelayIndexDto) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var help by remember { mutableStateOf(false) }
    val (label, accent) = when (index.level) {
        "HIGH" -> UiTextAviation.AIRPORT_DELAY_HIGH to colors.error
        "MODERATE" -> UiTextAviation.AIRPORT_DELAY_MODERATE to TripventorySemanticColors.warning
        "LOW" -> UiTextAviation.AIRPORT_DELAY_LOW to TripventorySemanticColors.success
        else -> UiTextAviation.AIRPORT_DELAY_INDEX to colors.primary
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .background(Brush.horizontalGradient(listOf(accent.copy(alpha = .14f), colors.surfaceContainerHigh)))
        .padding(12.dp)) {
        val dial: @Composable () -> Unit = {
            Box(Modifier.size(68.dp * scale), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                    val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(accent.copy(alpha = .18f), 135f, 270f, false, style = stroke)
                    if (index.disruptedPercentage > 0) {
                        drawArc(accent, 135f, 2.7f * index.disruptedPercentage, false, style = stroke)
                    }
                }
                Text("${index.disruptedPercentage}%", style = type.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
        val info: @Composable () -> Unit = {
            IconButton(onClick = { help = !help }, modifier = Modifier.size(48.dp).testTag("airport-board-info")) {
                Icon(StatIcons.Info, strings.text(if (help) "common.dismiss" else UiTextAviation.AIRPORT_DELAY_INDEX),
                    Modifier.size(20.dp), tint = if (help) colors.primary else colors.onSurfaceVariant)
            }
        }
        val facts: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(label), style = type.titleSmall, color = accent, fontWeight = FontWeight.Bold)
                Text(strings.text("airport.board_count", index.disruptedFlights, index.totalFlights), style = type.bodySmall)
                index.averageDelayMinutes?.let {
                    Text(strings.text(UiTextAviation.AIRPORT_AVERAGE_DELAY, it), style = type.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth.value / scale < 250) {
                Column {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { dial(); info() }
                    facts()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    dial()
                    Box(Modifier.weight(1f).padding(start = 12.dp)) { facts() }
                    info()
                }
            }
        }
        if (help) Text(strings.text("airport.board_method"), Modifier.padding(top = 8.dp).testTag("airport-board-method"),
            style = type.bodySmall, color = colors.onSurfaceVariant)
    }
}

internal fun boardStatusKey(status: String?): String =
    when (status.orEmpty().lowercase().filter(Char::isLetter)) {
        "scheduled" -> Journey.PHASE_SCHEDULED
        "expected" -> "airport.board_expected"
        "ontime" -> "airport.board_ontime"
        "delayed" -> Journey.PHASE_DELAYED
        "cancelled", "canceled" -> Journey.PHASE_CANCELLED
        "canceleduncertain", "cancelleduncertain" -> "airport.board_uncertain"
        "boarding" -> "airport.board_boarding"
        "gateclosed" -> "airport.board_closed"
        "checkin" -> "airport.board_checkin"
        "departed" -> Journey.PHASE_DEPARTED
        "enroute", "airborne", "inair" -> "airport.board_airborne"
        "taxiing" -> "airport.board_taxi"
        "approaching" -> Journey.PHASE_APPROACHING
        "diverted" -> Journey.PHASE_DIVERTED
        "arrived", "landed" -> Journey.PHASE_LANDED
        else -> Journey.PHASE_UNKNOWN
    }

private val BOARD_LOCAL_TIME = Regex("""^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})(?::([0-5]\d)(?:\.\d{1,9})?)?(?:Z|[+-]\d{2}:\d{2})?$""")

internal fun boardTime(value: String?): String? {
    val match = value?.let(BOARD_LOCAL_TIME::matchEntire) ?: return null
    val date = match.groupValues[1]
    val time = match.groupValues[2]
    return runCatching { LocalDateTime.parse("$date${'T'}$time"); time }.getOrNull()
}

/** One request per deliberate revision, consumed even if unavailable or interrupted. */
internal class ExplicitBoardRequestGate {
    private var consumed = -1
    fun consume(revision: Int, canQuery: Boolean, foreground: Boolean, disconnected: Boolean): Boolean {
        if (revision <= consumed) return false
        consumed = revision
        return canQuery && foreground && !disconnected
    }
}

@Composable
internal fun AirportBoardRows(
    flights: List<AirportBoardFlightDto>, airport: AirportDirectoryItemDto, api: AirportDirectoryApi?, departures: Boolean,
    expectedOwner: String? = null, canUseBoard: () -> Boolean = { true },
) {
    val focus = LocalFocusManager.current
    var count by remember { mutableStateOf(30) }
    var selected by remember { mutableStateOf<AirportBoardFlightDto?>(null) }
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth.value / scale >= 490
        val stacked = maxWidth.value / scale < 242
        Column {
            flights.take(count).forEachIndexed { index, flight ->
                val scheduled = boardTime(flight.scheduledTimeLocal)
                val updated = boardTime(flight.estimatedTimeLocal)
                val late = flight.delayMinutes?.takeIf { it > 0 }
                val status = boardStatusKey(flight.status)
                val accent = when (status) {
                    Journey.PHASE_CANCELLED, Journey.PHASE_DIVERTED -> colors.error
                    Journey.PHASE_DELAYED, "airport.board_uncertain" -> TripventorySemanticColors.warning
                    Journey.PHASE_LANDED, Journey.PHASE_DEPARTED, "airport.board_ontime" -> TripventorySemanticColors.success
                    else -> colors.onSurfaceVariant
                }
                if (index > 0) HorizontalDivider(color = colors.outlineVariant.copy(alpha = .45f))
                Row(Modifier.fillMaxWidth().testTag("airport-board-flight-$index").heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { focus.clearFocus(force = true); selected = flight }
                    .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val time: @Composable () -> Unit = {
                        Column {
                            Text(updated ?: scheduled ?: "—", style = type.titleMedium, fontWeight = FontWeight.Bold,
                                color = if (late != null) TripventorySemanticColors.warning else colors.onSurface)
                            if (updated != null && scheduled != null && scheduled != updated)
                                Text(scheduled, style = type.labelSmall, color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
                        }
                    }
                    val identity: @Composable () -> Unit = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            flight.otherAirportCode?.let {
                                Text(it, Modifier.background(colors.primary.copy(alpha = .12f), MaterialTheme.shapes.extraSmall)
                                    .padding(horizontal = 5.dp, vertical = 2.dp), color = colors.primary, style = type.labelMedium)
                            }
                            if (!wide) Text(flight.flightNumber, style = type.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        flight.otherAirportName?.takeUnless { it.equals(flight.otherAirportCode, true) }?.let {
                            Text(it, style = type.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val state: @Composable () -> Unit = {
                        Text(strings.text(status), color = accent, style = type.labelMedium)
                        late?.let { Text("+$it min", style = type.labelMedium, color = TripventorySemanticColors.warning) }
                    }
                    if (stacked) {
                        Column(Modifier.weight(1f)) { time(); identity(); state() }
                    } else {
                        Box(Modifier.width(64.dp * scale)) { time() }
                        Column(Modifier.weight(1f).padding(end = 6.dp)) { identity() }
                        if (wide) {
                            Column(Modifier.weight(.85f)) {
                                Text(flight.flightNumber, style = type.labelLarge)
                                flight.airlineName?.let { Text(it, style = type.bodySmall, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant) }
                            }
                            Column(Modifier.weight(.55f)) {
                                flight.gate?.let { Text("${strings.text(UiTextAviation.AIRPORT_GATE)} $it", style = type.labelMedium) }
                                flight.terminal?.let { Text("${strings.text(UiTextAviation.AIRPORT_TERMINAL)} $it", style = type.bodySmall) }
                            }
                        }
                        Column(Modifier.widthIn(max = 96.dp * scale), horizontalAlignment = Alignment.End) { state() }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
            if (count < flights.size) TextButton(onClick = { focus.clearFocus(force = true); count += 30 }, modifier = Modifier.fillMaxWidth()) {
                Text(strings.text("airport.board_more", flights.size - count))
            }
        }
    }
    selected?.let { flight ->
        BoardRadarDialog(airport, flight, departures, api, expectedOwner = expectedOwner, canUseBoard = { selected == flight && canUseBoard() }) { selected = null }
    }
}

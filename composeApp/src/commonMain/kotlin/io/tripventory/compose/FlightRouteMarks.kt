package io.tripventory.compose

import androidx.compose.material.icons.filled.Info
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.FlightRouteGeometry
import kotlin.math.*
import kotlinx.coroutines.sync.withLock

internal fun routeMarks(
    from: GeoCoordinate?, to: GeoCoordinate?, km: Double?, elevation: Int?, departureHour: Int?,
    briefing: FlightPotentialBriefingDto? = null,
): List<String> = buildList {
    when {
        km == null || km <= 0 -> Unit
        km < 250 -> add("hop")
        km < 1500 -> add("short")
        km >= 12000 -> add("ultra")
        km >= 4000 -> add("long")
    }
    val arc = if (from != null && to != null) FlightRouteGeometry.greatCircle(from, to, 0.25) else emptyList()
    val unique = arc.size > 2
    if (briefing != null) {
        if (briefing.crossesEquator.state == "KNOWN" && briefing.crossesEquator.value == true) add("equator")
        if (briefing.crossesDateLine.state == "KNOWN" && briefing.crossesDateLine.value == true) add("dateline")
    } else if (unique && from != null && to != null) {
        // Match the endpoint rules used by FlightPotentialService before landing.
        if (from.latitude * to.latitude <= 0) add("equator")
        if (abs(from.longitude - to.longitude) > 180) add("dateline")
    }
    if (unique && from != null && to != null) {
        if (from.longitude * to.longitude < 0 && abs(from.longitude - to.longitude) < 180) add("meridian")
        val north = arc.maxOf { it.latitude }
        val south = arc.minOf { it.latitude }
        fun crosses(line: Double) = south < line && north > line
        if (crosses(66.56)) add("arctic")
        if (crosses(-66.56)) add("antarctic")
        if (crosses(23.44)) add("cancer")
        if (crosses(-23.44)) add("capricorn")
    }
    if (elevation != null && elevation >= 2000) add("high")
    if (elevation != null && elevation < 0) add("low")
    when (departureHour) {
        in 5..6 -> add("early")
        in 0..4, in 22..23 -> add("night")
        else -> Unit
    }
}

/** Only unambiguous IATA or ICAO equipment codes from the saved segment. */
internal fun aircraftMark(code: String?): String? = when (code?.trim()?.uppercase()) {
    "747", "741", "742", "743", "744", "748", "74H", "74J", "74M", "74R", "74L", "B741", "B742", "B743", "B744", "B748", "B74S" -> "jumbo"
    "380", "388", "A388" -> "super"
    "787", "788", "789", "78X", "B788", "B789", "B78X" -> "dream"
    "777", "772", "773", "77L", "77W", "77X", "B772", "B773", "B77L", "B77W" -> "triple"
    "350", "359", "35K", "A359", "A35K" -> "mask"
    "7M7", "7M8", "7M9", "7MJ", "B37M", "B38M", "B39M", "B3XM" -> "split"
    "32N", "A20N" -> "neo"
    "AT4", "AT5", "AT6", "AT7", "ATR", "AT43", "AT44", "AT45", "AT46", "AT72", "AT73", "AT75", "AT76" -> "atr"
    "DH1", "DH2", "DH3", "DH4", "DH8", "DH8A", "DH8B", "DH8C", "DH8D" -> "dash"
    "E70", "E75", "E90", "E95", "290", "295", "E170", "E75L", "E75S", "E190", "E195", "E290", "E295" -> "ejets"
    "221", "223", "BCS1", "BCS3" -> "maple"
    else -> null
}

internal fun segmentMarks(
    flight: SavedFlightOption, traits: List<String>, specialApproach: Boolean,
): List<String> = buildList {
    aircraftMark(flight.aircraftTypeCode)?.let { add(it) }
    if ("SHORT_RUNWAY" in traits) add("runway")
    if ("UNUSUAL_SURFACE" in traits) add("surface")
    if (specialApproach || "SPECIAL_APPROACH" in traits) add("approach")

    // Compare local calendar dates, never infer an elapsed duration from them.
    if (flight.isCoarseHistorical) return@buildList
    val actual = !flight.dateOnly && (flight.status == "COMPLETED" || flight.status == "DIVERTED")
    val departure = if (actual) flight.actualDepartureLocal else flight.scheduledDepartureLocal
    val arrival = if (actual) flight.actualArrivalLocal else flight.scheduledArrivalLocal
    fun day(value: String?) = value?.let { runCatching { kotlinx.datetime.LocalDate.parse(it.take(10)) }.getOrNull() }
    val start = day(departure)
    val end = day(arrival)
    if (start?.toString()?.endsWith("-02-29") == true) add("leap")
    if (start != null && end != null) {
        if (end < start) add("yesterday")
        if (end.year == start.year + 1 && start.monthNumber == 12 && end.monthNumber == 1) add("newyear")
    }
    if (!flight.dateOnly && end != null && arrival?.substringAfter('T', "")?.take(5) == "00:00") add("midnight")
}

@Composable
internal fun FlightRouteMarks(
    flight: SavedFlightOption, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings,
    briefing: FlightPotentialBriefingDto? = null,
) {
    val flown = flight.status == "COMPLETED" || flight.status == "DIVERTED"
    val origin = airports[flight.originIata]
    val destination = airports[if (flight.status == "DIVERTED") flight.actualDestinationIata else flight.destinationIata]
    val from = GeoCoordinate.fromNullable(origin?.latitude, origin?.longitude)
    val to = GeoCoordinate.fromNullable(destination?.latitude, destination?.longitude)
    val km = if (briefing != null) briefing.distanceKilometers.value?.takeIf { briefing.distanceKilometers.state == "KNOWN" }
        else if (from != null && to != null) FlightDistanceCalculator.greatCircleKm(from, to) else null
    val hour = (if (flown) flight.actualDepartureLocal else flight.scheduledDepartureLocal)
        ?.substringAfter('T', "")?.take(2)?.toIntOrNull()
    val marks = remember(from, to, km, destination, flight, briefing) {
        val approach = briefing?.destinationSpecialApproach
        routeMarks(from, to, km, destination?.elevationMeters, hour, briefing) +
            segmentMarks(flight, destination?.aviationTraits.orEmpty(), approach?.state == "KNOWN" && !approach.value.isNullOrBlank())
    }
    if (km == null && marks.isEmpty()) return
    if (flown) {
        FlightDetailPanel(title = strings.text("flightd.after_landing")) {
            RouteArtwork(flight.id, km, marks, strings, flown)
        }
    } else {
        RouteArtwork(flight.id, km, marks, strings, flown)
    }
}

private data class MarkPaths(val base: Path, val detail: Path, val silhouette: Boolean)

private object FlightMarkArtwork {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private var cached: Map<String, MarkPaths>? = null

    suspend fun load(): Map<String, MarkPaths> = lock.withLock {
        cached?.let { return@withLock it }
        val raw = readBundledResourceBytes("files/flight-marks.tsv").decodeToString()
        raw.lineSequence().filter { it.isNotBlank() }.mapNotNull { row ->
            // One malformed path must not prevent the rest of the sheet from rendering.
            runCatching {
                val fields = row.split('\t')
                val (id, base, accent) = fields
                val silhouette = fields.getOrNull(3) == "silhouette"
                fun layer(data: String) = PathParser().parsePathString(data).toPath().apply {
                    if (silhouette) fillType = PathFillType.EvenOdd
                }
                id to MarkPaths(layer(base), layer(accent), silhouette)
            }.getOrNull()
        }.toMap().also { cached = it }
    }
}

@Composable
private fun RouteArtwork(flightId: String, km: Double?, marks: List<String>, strings: UiStrings, flown: Boolean) {
    val colors = MaterialTheme.colorScheme
    var info by remember(flightId) { mutableStateOf(false) }
    if (km != null || marks.any { it in setOf("arctic", "antarctic", "meridian", "equator", "dateline", "cancer", "capricorn") }) {
        Surface(onClick = { info = !info }, shape = MaterialTheme.shapes.medium,
            color = colors.primary.copy(alpha = .08f), modifier = Modifier.fillMaxWidth().testTag("flight-briefing-distance")) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(TripventoryIcons.Public, null, tint = colors.primary, modifier = Modifier.size(30.dp))
                Text(km?.let { strings.decimal(it, decimals = 0) + " km" } ?: strings.text(UiTextAviation.FLIGHTD_BRIEFING_CROSSING_LABEL),
                    Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Icon(androidx.compose.material.icons.Icons.Filled.Info, strings.text("flightd.route_info"), tint = colors.primary)
            }
        }
        if (info) Text(strings.text("flightd.route_info"), Modifier.testTag("flight-distance-info"),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    if (marks.isEmpty()) return
    val paths by produceState<Map<String, MarkPaths>>(emptyMap()) {
        value = cancellableRunCatching { FlightMarkArtwork.load() }.getOrDefault(emptyMap())
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth.value / (100 * LocalDensity.current.fontScale)).toInt().coerceIn(1, 4)
        val markWidth = maxWidth / columns
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            marks.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    group.forEach { id ->
                        Column(Modifier.width(markWidth).testTag("flight-mark-$id"), horizontalAlignment = Alignment.CenterHorizontally) {
                            val tint = if (flown) colors.primary else colors.onSurfaceVariant
                            val accent = if (flown) colors.tertiary else colors.primary.copy(alpha = .72f)
                            val artwork = paths[id]
                            if (artwork == null) {
                                Icon(TripventoryIcons.Flight, null, Modifier.size(64.dp).padding(16.dp), tint = tint)
                            } else Canvas(Modifier.size(64.dp)) {
                                val r = size.width / 2
                                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = if (flown) .28f else .10f), Color.Transparent)))
                                drawCircle(tint.copy(alpha = .36f), r * .86f, style = Stroke(1.dp.toPx(),
                                    pathEffect = if (flown) null else PathEffect.dashPathEffect(floatArrayOf(r*.15f,r*.10f))))
                                val (base, detail) = artwork
                                // Aircraft use a 64-unit filled silhouette with cutouts for windows and engine intakes.
                                if (artwork.silhouette) {
                                    translate(r * .27f, r * .27f) {
                                        scale(r * 1.46f / 64, pivot = Offset.Zero) {
                                            drawPath(base, tint)
                                            drawPath(detail, if (flown) accent else colors.primary)
                                        }
                                    }
                                } else translate(r*.47f, r*.47f) {
                                    scale(r*1.06f/24, pivot = Offset.Zero) {
                                        val pen = Stroke(1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                                        drawPath(base, tint, style = pen)
                                        drawPath(detail, accent, style = pen)
                                    }
                                }
                            }
                            Text(strings.text("flightd.mark_$id"), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RadarArtwork(code: String?, model: String?) {
    val type = model?.uppercase()?.replace("AIRBUS ", "") ?: code
    if (type?.startsWith("A320") == true || type?.startsWith("A321") == true || type in setOf("A20N", "A21N", "32N", "32Q", "320", "321")) {
        RadarAirbus(type?.startsWith("A321") == true || type in setOf("A21N", "32Q", "321"))
        return
    }
    val mark = aircraftMark(code)
    val colors = MaterialTheme.colorScheme
    val paths by produceState<MarkPaths?>(null, mark) {
        value = mark?.let { FlightMarkArtwork.load()[it] }?.takeIf { it.silhouette }
    }
    Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
        val art = paths
        if (art == null) Icon(TripventoryIcons.Flight, null, Modifier.size(44.dp), tint = colors.primary)
        else Canvas(Modifier.size(100.dp)) {
            scale(size.width / 64f, pivot = Offset.Zero) {
                drawPath(art.base, colors.onSurface)
                drawPath(art.detail, colors.primary)
            }
        }
    }
}

/** Side elevation for the A320 family. The longer fuselage has two extra door pairs. */
@Composable
private fun RadarAirbus(stretched: Boolean) {
    val colors = MaterialTheme.colorScheme
    val paths = remember {
        listOf(
            "M28 52 L9 10 L20 10 Q25 10 29 15 L58 50 Z",
            "M5 51 Q10 47 63 47 L249 47 Q265 47 274 56 Q289 60 290 68 Q288 77 258 78 L83 78 Q53 76 5 54 Z",
            "M250 50 L261 51 L271 57 L253 57 Z",
            "M40 57 L8 42 L1 42 L16 58 Z",
            "M143 67 L79 82 L67 82 L60 75 L66 87 L133 83 L182 70 Z",
            "M155 78 L166 70 L180 71 L174 79 Z",
            "M146 80 Q160 75 182 77 Q189 80 185 96 Q165 98 146 92 Z"
        ).map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(Modifier.fillMaxWidth().height(116.dp)) {
        val width = min(size.width * .94f, (if (stretched) 382 else 324).dp.toPx())
        val height = min(size.height, width / if (stretched) 3.35f else 2.85f)
        translate((size.width - width) / 2, (size.height - height) / 2) {
            scale(width / 292f, height / 105f, pivot = Offset.Zero) {
                val ink = colors.surfaceContainerLowest
                val silver = Brush.verticalGradient(listOf(colors.secondary, Color.White, colors.onSurface,
                    colors.secondary, colors.outline), startY = 47f, endY = 78f)
                val blue = Brush.linearGradient(listOf(TripventorySemanticColors.polar, colors.primary, colors.primaryContainer),
                    start = Offset(14f, 10f), end = Offset(44f, 53f))
                drawPath(paths[0], blue)
                drawLine(colors.onPrimaryContainer, Offset(22f, 36f), Offset(36f, 25f), 2.4f)
                drawLine(colors.onPrimaryContainer.copy(.65f), Offset(26f, 40f), Offset(39f, 30f), 1.3f)
                drawPath(paths[1], silver)
                drawPath(paths[2], ink)
                drawLine(colors.onSurface, Offset(261f, 50f), Offset(264f, 58f), 1.2f)
                drawLine(colors.onSurface, Offset(255f, 50f), Offset(257f, 58f), 1.1f)
                drawPath(paths[3], colors.outline)
                drawLine(colors.secondary, Offset(10f, 43f), Offset(39f, 56f), 1.4f)
                val doors = if (stretched) listOf(53, 105, 174, 241) else listOf(53, 241)
                for (x in doors) drawRoundRect(colors.outline, Offset(x.toFloat(), 51f),
                    androidx.compose.ui.geometry.Size(5f, 18f), androidx.compose.ui.geometry.CornerRadius(2f), style = Stroke(.8f))
                for (x in 63..235 step if (stretched) 5 else 6) {
                    if (doors.none { x in it - 3..it + 8 }) drawRoundRect(ink, Offset(x - 1.3f, 56f),
                        androidx.compose.ui.geometry.Size(2.6f, 3.8f), androidx.compose.ui.geometry.CornerRadius(1.2f))
                }
                drawPath(paths[4], Brush.verticalGradient(listOf(colors.outline, colors.secondary, colors.onSurface),
                    startY = 67f, endY = 87f))
                drawLine(colors.primary, Offset(61f, 76f), Offset(66f, 86f), 2f)
                drawPath(paths[5], colors.outline)
                drawPath(paths[6], Brush.verticalGradient(listOf(colors.secondary, colors.primary, colors.primaryContainer),
                    startY = 77f, endY = 96f))
                drawOval(colors.secondary, Offset(178f, 77f), androidx.compose.ui.geometry.Size(9f, 19f))
                drawOval(ink, Offset(180f, 79f), androidx.compose.ui.geometry.Size(6f, 15f))
                drawOval(colors.outline, Offset(181f, 85f), androidx.compose.ui.geometry.Size(2f, 3f))
            }
        }
    }
}

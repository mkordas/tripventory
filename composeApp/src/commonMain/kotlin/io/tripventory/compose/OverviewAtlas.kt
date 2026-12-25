package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightFilter.Companion.fromIata
import io.tripventory.shared.domain.SavedFlightFilter.Companion.toIata
import io.tripventory.shared.domain.SavedFlightFilter.Companion.year
import io.tripventory.shared.flight.FlightRouteStyle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.SettingsCacheStorage
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal enum class AtlasLayer(val label: String) {
    VISITS(UiTextWorld.COUNTRY_MAP_LEGEND_VISITED),
    ROUTES(UiTextWorld.ATLAS_ROUTES),
    AIRPORTS(UiTextWorld.OVERVIEW_STATS_AIRPORTS),
    SIGHTS(UiTextWorld.GM_COLLECTED_LANDMARKS)
}

internal class AtlasControls {
    // Device display settings only. No account IDs, locations or history are persisted.
    private val store = SettingsCacheStorage()
    private val key = "tripventory.display.atlas.hidden"
    var hidden by mutableStateOf(runCatching {
        store.getStringOrNull(key).orEmpty().split(',').mapNotNull { name ->
            AtlasLayer.entries.find { it.name == name }
        }.toSet()
    }.getOrDefault(emptySet()))
        private set
    var full by mutableStateOf(false)
    fun toggle(layer: AtlasLayer) {
        hidden = if (layer in hidden) hidden - layer else hidden + layer
        io.tripventory.shared.common.bestEffort { store.putString(key, hidden.joinToString(",") { it.name }) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AtlasButton(icon: ImageVector, label: String, tag: String, click: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { DisableSelection { PlainTooltip { Text(label) } } }, state = rememberTooltipState()
    ) {
        IconButton(onClick = click, modifier = Modifier.size(48.dp).testTag(tag)) {
            Icon(icon, label, Modifier.size(20.dp))
        }
    }
}

@Composable
// The header also lives in the fullscreen dialog and hosts tooltips. Their text
// must never join the parent page's SelectionRegistrar across layout roots.
internal fun AtlasHeader(stats: OverviewStatsDto?, controls: AtlasControls) = DisableSelection {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth.value / LocalDensity.current.fontScale >= 760f
        val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
        val landscape = controls.full && window.width > window.height && window.height / LocalDensity.current.density < 540
        val metrics = listOf(
            UiTextWorld.OVERVIEW_STAT_COUNTRIES to stats?.visitedCountries,
            UiText.NAV_FLIGHTS to stats?.flights,
            UiTextWorld.OVERVIEW_STATS_AIRPORTS to stats?.airports
        )
        @Composable fun metric(key: String, count: Int?) {
            Column {
                Text(count?.toString() ?: "—", style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold)
                Text(strings.text(key), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().padding(vertical = if (wide && !landscape) 12.dp else 0.dp).padding(start = if (wide) 24.dp else 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextWorld.OVERVIEW_STATS_TITLE), Modifier.weight(1f),
                    style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                if (wide && !landscape) Row(Modifier.weight(1.65f).padding(end = 32.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    metrics.forEach { (key, count) -> metric(key, count) }
                }
                AtlasButton(TripventoryIcons.Tune, strings.text(UiTextWorld.ATLAS_LAYERS), "atlas-layers") {
                    open = !open
                }
                AtlasButton(if (controls.full) Icons.Default.Close else TripventoryIcons.CenterFocusStrong,
                    strings.text(if (controls.full) UiTextWorld.COUNTRY_CLOSE else UiTextWorld.ATLAS_FULL),
                    "atlas-full") { focus.clearFocus(force = true); controls.full = !controls.full }
            }
            if (open) {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    AtlasLayer.entries.forEach { layer ->
                        val enabled = layer !in controls.hidden
                        TextButton(onClick = { controls.toggle(layer) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-layer-${layer.name}")
                                .semantics { selected = enabled }) {
                            Checkbox(enabled, onCheckedChange = null)
                            Spacer(Modifier.width(6.dp))
                            Text(strings.text(layer.label))
                        }
                    }
                }
            }
            if (!wide && !landscape) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 12.dp)) {
                val columns = if (maxWidth.value / LocalDensity.current.fontScale < 255) 2 else 3
                FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    metrics.forEach { (key, count) ->
                        Column(Modifier.weight(1f)) {
                            metric(key, count)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AtlasTime(stops: EraStops, years: List<Int>, year: Int?, through: Int?, committedThrough: Int?,
                       ready: Boolean, changeYear: (Int?) -> Unit, changeThrough: (Int?) -> Unit) {
    if (stops.years.isEmpty()) return
    val strings = LocalUiStrings.current
    val all = strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)
    val period = year?.toString() ?: committedThrough?.let { strings.text(UiTextWorld.ATLAS_THROUGH, it) } ?: all
    var open by remember { mutableStateOf(false) }
    val lifecycle = io.tripventory.compose.motion.rememberMotionAppLifecycle()
    val generation = lifecycle.current.pauseGeneration
    var playing by remember(stops, year, generation) { mutableStateOf(false) }
    val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
    val index = stops.indexOf(through)
    val end = stops.allTimeIndex
    LaunchedEffect(playing, index, ready, reduced) {
        if (!playing) return@LaunchedEffect
        if (reduced || index == end) { playing = false; return@LaunchedEffect }
        if (!ready) {
            delay(5000)
            playing = false
            return@LaunchedEffect
        }
        delay(1500)
        if (lifecycle.canAdvance(generation)) changeThrough(stops.throughAt(index + 1))
    }
    val focus = LocalFocusManager.current
    DisableSelection {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(max = 144.dp)) {
                TextButton(onClick = { playing = false; open = !open }, modifier = Modifier.testTag("atlas-period")) {
                    Text(period, Modifier.weight(1f, fill = false).testTag("overview-era-label"))
                    if (through != committedThrough) Text("…")
                    else Icon(Icons.Default.ArrowDropDown, strings.text(UiText.YEAR))
                }
            }
            if (open) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    (listOf<Int?>(null) + years).forEach { y ->
                        TextButton(onClick = {
                            focus.clearFocus(force = true)
                            open = false
                            changeThrough(null)
                            changeYear(y)
                        }, modifier = Modifier.testTag("overview-stats-year-${y ?: "all"}").semantics {
                            selected = y == year && through == null
                        }) { Text(y?.toString() ?: all) }
                    }
                }
            } else if (year != null) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { changeYear(null) }) { Text(all) }
            } else {
                if (!reduced) AtlasButton(if (playing) TripventoryIcons.Pause else Icons.Default.PlayArrow,
                    strings.text(if (playing) UiTextMotion.PAUSE else UiTextMotion.PLAY), "atlas-play") {
                    if (!playing && index == end) changeThrough(stops.throughAt(0))
                    playing = !playing
                }
                // Material Slider extends its accessibility bounds 10 dp before the track.
                Spacer(Modifier.width(10.dp))
                val color = MaterialTheme.colorScheme.primary
                val measure = rememberTextMeasurer()
                val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                val labels = remember(stops, labelStyle, measure) { stops.years.map { measure.measure(it.toString(), labelStyle) } }
                key(end) {
                    val state = rememberSliderState(value = index.toFloat(), trackRange = 0f..end.toFloat(), steps = end - 1)
                    LaunchedEffect(index) { state.value = index.toFloat() }
                    Slider(state = state, onValueChange = {
                        playing = false
                        changeThrough(stops.throughAt(it.roundToInt()))
                    }, modifier = Modifier.weight(1f).height(48.dp).testTag("overview-era-slider").semantics {
                        stateDescription = period
                        contentDescription = strings.text(UiTextWorld.OVERVIEW_ERA_HINT)
                    }.drawWithContent {
                        val margin = 8.dp.toPx()
                        val showLabels = labels.first().size.height < size.height * .45f && size.width >= 110.dp.toPx()
                        val y = if (showLabels) 15.dp.toPx() else center.y
                        fun at(i: Int) = Offset(margin + (size.width - 2 * margin) * i / end, y)
                        if (showLabels) {
                            val stride = kotlin.math.ceil(64.dp.toPx() * end / size.width).toInt().coerceAtLeast(1)
                            var right = -1f
                            for (i in labels.indices step stride) {
                                val label = labels[i]
                                val x = (at(i).x - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                                if (x > right) {
                                    drawText(label, topLeft = Offset(x, y + 9.dp.toPx()))
                                    right = x + label.size.width + 10.dp.toPx()
                                }
                            }
                        }
                        drawLine(color.copy(alpha = .28f), at(0), at(end), 2.dp.toPx())
                        drawLine(color, at(0), at(index), 2.dp.toPx())
                        for (i in 0..end) drawCircle(color, 2.dp.toPx(), at(i))
                        drawCircle(color, 7.dp.toPx(), at(index))
                        drawCircle(Color.White, 3.dp.toPx(), at(index))
                    })
                }
            }
        }
    }
}

/** Only saved segments can open a detail route. Pending offline drafts have no such ID. */
internal class AtlasHistory(
    val flights: List<io.tripventory.shared.domain.SavedFlightOption>,
    val year: Int?,
    val through: Int?,
    val open: (String) -> Unit
) {
    fun matches(route: io.tripventory.shared.flight.FlightRoute) = flights.filter { flight ->
        val date = flight.year()
        val style = when (flight.status) {
            "COMPLETED", "DIVERTED" -> FlightRouteStyle.COMPLETED
            "PLANNED" -> FlightRouteStyle.PLANNED
            "UNCONFIRMED" -> FlightRouteStyle.UNCONFIRMED
            else -> null
        }
        style == route.style && (year == null || date == year) &&
            (through == null || (date != null && date <= through)) &&
            ((flight.fromIata() == route.originIata && flight.toIata() == route.destinationIata) ||
                (flight.fromIata() == route.destinationIata && flight.toIata() == route.originIata))
    }
}

@Composable
internal fun CorridorDetail(route: io.tripventory.shared.flight.FlightRoute, history: AtlasHistory,
                            close: () -> Unit, modifier: Modifier) {
    val strings = LocalUiStrings.current
    val matches = remember(history, route) { history.matches(route) }
    val status = when (route.style) {
        FlightRouteStyle.COMPLETED -> UiTextAviation.FM_POPUP_COMPLETED
        FlightRouteStyle.PLANNED -> UiTextAviation.FM_POPUP_PLANNED
        FlightRouteStyle.UNCONFIRMED -> UiTextAviation.FM_POPUP_UNCONFIRMED
    }
    var expanded by remember(route) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Surface(modifier.testTag("flight-route-popup"), shape = MaterialTheme.shapes.medium) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false).padding(start = 12.dp)) {
                Text("${route.originIata} – ${route.destinationIata}", style = MaterialTheme.typography.titleSmall)
                Text(strings.text(UiTextAviation.FM_POPUP_DETAIL, strings.text(status), route.flightCount),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (matches.isNotEmpty()) TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("atlas-history")) {
                Text(strings.text(UiText.NAV_FLIGHTS))
            }
            AtlasButton(Icons.Default.Close, strings.text(UiTextWorld.COUNTRY_CLOSE), "atlas-close-route", close)
        }
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text("${route.originIata} – ${route.destinationIata}") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(matches.size) { i ->
                    val flight = matches[i]
                    TextButton(onClick = {
                        focus.clearFocus(force = true)
                        expanded = false
                        history.open(flight.id)
                    }) {
                        Text(listOfNotNull(flight.flightNumber, "${flight.fromIata()} – ${flight.toIata()}",
                            flight.year()?.toString()).filter { it.isNotBlank() }.joinToString("  ·  "))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text(strings.text(UiTextWorld.COUNTRY_CLOSE)) } }
    )
}

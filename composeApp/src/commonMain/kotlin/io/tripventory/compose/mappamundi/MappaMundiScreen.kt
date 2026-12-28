package io.tripventory.compose.mappamundi

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.explore.Segments
import io.tripventory.compose.explore.ledgerPluralKey
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.TravelContinent
import io.tripventory.shared.mappamundi.MappaMeasure
import io.tripventory.shared.mappamundi.offersDays
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Compose's route source must never survive a change of identity or language. */
internal class MappaOwnerKey(
    private val account: String, private val language: String, private val api: Any, private val cache: Any,
    private val controller: Any,
) {
    override fun equals(other: Any?): Boolean = other is MappaOwnerKey &&
        account == other.account && language == other.language && api === other.api && cache === other.cache &&
        controller === other.controller
    override fun hashCode(): Int = 31 * account.hashCode() + language.hashCode()
}

internal val mappaInputScopes = privateAirportHistoryKeys + listOf(
    OfflineReadCache.KEY_COUNTRIES_PROGRESS, OfflineReadCache.KEY_ROAD_TRIPS, OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
)
internal val mappaPrivateScopes = mappaInputScopes + listOf("overview-stats", statsKey(null))
private fun currentStamp(cache: OfflineReadCache, stamp: PrivateReadRevocations, scopes: List<String>) =
    scopes.all { stamp.currentFor(cache.privateReadRevocations.value, it) }
private fun validLifetimeStats(stats: OverviewStatsDto) = stats.year == null && stats.through == null &&
    stats.countries.all { it.mappa != null }

/** An exact live footprint belongs to the current route/account, not a single composition. */
internal class MappaSource {
    private var current: PrivateHistoryProjection<OverviewStatsDto>? = null
    private var revision: Any? = null

    fun open(stats: PrivateHistoryProjection<OverviewStatsDto>?, refreshKey: Any?, navigate: (AppRoute) -> Unit) {
        remember(stats, refreshKey)
        navigate(AppRoute.MappaMundi)
    }

    fun snapshot(cache: OfflineReadCache, refreshKey: Any?, retry: Int = 0): PrivateHistoryProjection<OverviewStatsDto>? =
        current?.takeIf { retry == 0 && revision == refreshKey && it.visible(cache, mappaPrivateScopes) != null }

    fun remember(stats: PrivateHistoryProjection<OverviewStatsDto>?, refreshKey: Any?) {
        current = stats
        revision = refreshKey
    }

    fun clear() { remember(null, null) }
}

/** Keeps route-owned state and its matching lifetime refresh key outside the large route host. */
internal class MappaHandoff(private val source: MappaSource, val refreshKey: Any?) {
    fun open(stats: PrivateHistoryProjection<OverviewStatsDto>?, navigate: (AppRoute) -> Unit) =
        source.open(stats, refreshKey, navigate)

    @Composable
    fun Screen(api: TravelDataApi, cache: OfflineReadCache, back: () -> Unit) =
        MappaMundiScreen(source, refreshKey, api, cache, back)
}

@Composable
internal fun rememberMappaHandoff(
    account: String,
    language: String,
    api: TravelDataApi,
    cache: OfflineReadCache,
    controller: AppSessionController,
    route: AppRoute,
    pending: List<PendingMutation>,
    visitRevision: Int,
    preferenceRevision: Int,
): MappaHandoff {
    val owner = MappaOwnerKey(account, language, api, cache, controller)
    val source = remember(owner) { MappaSource() }
    val historyRevision by controller.mappaHistoryRevision.collectAsState()
    val key = listOf(owner, historyRevision, pending, visitRevision, preferenceRevision)
    LaunchedEffect(route, source) { if (route != AppRoute.MappaMundi) source.clear() }
    return MappaHandoff(source, key)
}

/** Keep only the lifetime Overview→Mappa handoff bounded; other reads keep their existing policy. */
internal const val LIFETIME_ATLAS_READ_TIMEOUT_MILLIS = 15_000L
internal suspend fun readLifetimeMappaStats(read: suspend () -> OverviewStatsDto?): OverviewStatsDto? =
    withTimeoutOrNull(LIFETIME_ATLAS_READ_TIMEOUT_MILLIS) { cancellableRunCatching { read() }.getOrNull() }

internal fun lifetimeMappaEntryEnabled(year: Int?, requestedThrough: Int?, readSettled: Boolean): Boolean =
    year != null || requestedThrough != null || readSettled

@Composable
internal fun MappaEntry(enabled: Boolean = true, open: () -> Unit) {
    val focus = LocalFocusManager.current
    val strings = LocalUiStrings.current
    val loading = strings.text(UiText.STATE_LOADING)
    val theme = MaterialTheme.colorScheme
    // A disabled Compose Web Surface may retain its aria-disabled DOM state
    // after the read settles. Recreate only this control when its admission
    // changes; the same authoritative gate still controls the actual action.
    key(enabled) {
        Surface(onClick = { focus.clearFocus(force = true); open() }, enabled = enabled,
            shape = MaterialTheme.shapes.large, color = theme.primary.copy(alpha = 0.10f), contentColor = theme.onSurface,
            border = BorderStroke(1.dp, theme.primary.copy(alpha = 0.28f)),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag("overview-mappa")
                .then(if (enabled) Modifier else Modifier.semantics { stateDescription = loading })) {
            Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MappaEmblem(Modifier.size(56.dp, 44.dp))
                Column(Modifier.weight(1f)) {
                    Text(strings.text("mappa.open"), style = MaterialTheme.typography.titleSmall)
                    Text(strings.text("mappa.caption"), style = MaterialTheme.typography.bodySmall, color = theme.onSurfaceVariant)
                }
                if (enabled) Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(20.dp), tint = theme.primary)
                else CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** Abstract drifting islands in continent colours; they show no real place or total. */
@Composable
private fun MappaEmblem(modifier: Modifier) {
    val palette = continentColors()
    val deep = MaterialTheme.colorScheme.background
    val inks = remember(palette, deep) {
        listOf(TravelContinent.EU, TravelContinent.AS, TravelContinent.NA, TravelContinent.SA)
            .map { MappaInk(palette.getValue(it.name), deep) }
    }
    val island = remember {
        Path().apply {
            val reach = floatArrayOf(1f, 0.74f, 0.95f, 0.70f, 0.98f, 0.82f, 0.66f, 0.92f)
            val points = reach.mapIndexed { i, r -> Offset(r * cos(i * PI.toFloat() / 4), r * sin(i * PI.toFloat() / 4)) }
            fun middle(i: Int) = (points[i % 8] + points[(i + 1) % 8]) / 2f
            moveTo(middle(0).x, middle(0).y)
            for (i in 1..8) quadraticTo(points[i % 8].x, points[i % 8].y, middle(i).x, middle(i).y)
            close()
        }
    }
    val spots = listOf(Triple(0.46f, 0.50f, 0.40f), Triple(0.85f, 0.32f, 0.25f), Triple(0.12f, 0.26f, 0.20f), Triple(0.17f, 0.78f, 0.18f))
    Canvas(modifier) {
        spots.forEachIndexed { i, (x, y, r) ->
            fun at(drop: Float, block: DrawScope.() -> Unit) = withTransform({
                translate(size.width * x, size.height * y + drop)
                rotate(70f * i, pivot = Offset.Zero)
                scale(size.height * r, size.height * r, pivot = Offset.Zero)
            }) { block() }
            at(3.dp.toPx()) { drawPath(island, inks[i].side) }
            at(0f) {
                drawPath(island, inks[i].body)
                drawPath(island, inks[i].edge, style = Stroke(0.05f))
            }
        }
    }
}

@Composable
internal fun MappaMundiScreen(source: MappaSource, refreshKey: Any?, api: TravelDataApi, cache: OfflineReadCache, back: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var retry by remember(source) { mutableIntStateOf(0) }
    val disconnected by OfflineMode.disconnected.collectAsState()
    // Collect for immediate recomposition, then consult live stamps as well. A revoke/regrant
    // coalesced into one frame must never revive a previously projected map.
    val privateFrame = privateHistoryFrame(cache, mappaPrivateScopes)
    var content by remember(source, cache) { mutableStateOf<PrivateHistoryProjection<MappaContentSnapshot>?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, retry, refreshKey, disconnected) {
        failed = false
        val stamp = cache.privateReadRevocations.value
        if (mappaInputScopes.any(cache::privateReadDenied)) {
            source.clear(); content = null; failed = true
            return@LaunchedEffect
        }
        val live = source.snapshot(cache, refreshKey, retry)
        if (live == null) source.clear()
        // Do not retry a deliberate offline transition or a superseded read.
        val read = live?.let { MappaLifetimeResult(it, disconnected) } ?: loadMappaLifetime(cache, stamp, disconnected) {
            api.overviewStats(null, platformTimeZoneId())
        }
        currentCoroutineContext().ensureActive()
        val result = read?.projection
        val snapshot = result?.visible(cache, mappaPrivateScopes)
        if (read == null || result == null || snapshot == null || !validLifetimeStats(snapshot)) {
            content = null; failed = true
            return@LaunchedEffect
        }
        val progress = cache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        val selection = io.tripventory.compose.countries.CountryCategorySelection.fromProgress(progress)
        val keys = snapshot.countries.mapTo(hashSetOf()) { it.key }
        val rings = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (rings.isNullOrEmpty() || result.visible(cache, mappaPrivateScopes) == null) {
            content = null; failed = true
            return@LaunchedEffect
        }
        val geometry = projectWorld(rings.filter {
            it.countryKey in keys || WorldMapData.isVisibleKey(
                it.countryKey, includeUkConstituents = selection.includeUkConstituents,
                includeDisputedOverlays = selection.includeDisputedOverlays, expandedGroups = selection.isoExpandedGroups
            )
        })
        val next = PrivateHistoryProjection(cache, result.stamp, MappaContentSnapshot(snapshot, geometry, read.offline))
        if (next.visible(cache, mappaPrivateScopes) == null) return@LaunchedEffect
        content = next
        if (!read.offline) source.remember(result, refreshKey)
    }
    DisableSelection {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(onClick = { focus.clearFocus(force = true); back() }, modifier = Modifier.testTag("mappa-back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                Spacer(Modifier.width(8.dp))
                Text(strings.text(UiText.NAV_OVERVIEW))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text("mappa.title"), style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Text(strings.text("mappa.caption"), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val visible = content?.visible(cache, mappaPrivateScopes)
            when {
                failed || privateFrame.denied || (content != null && visible == null) -> {
                    Text(strings.text("mappa.unavailable"))
                    if (!disconnected) TextButton(onClick = { focus.clearFocus(force = true); retry++ }) { Text(strings.text(UiText.STATE_RETRY)) }
                }
                visible == null -> Text(strings.text(UiText.STATE_LOADING))
                else -> {
                    if (visible.offline) Text(strings.text(UiText.STATE_OFFLINE))
                    key(source) { MappaContent(visible.stats.countries, visible.world) }
                }
            }
        }
    }
}

private data class MappaContentSnapshot(val stats: OverviewStatsDto, val world: MappaWorld, val offline: Boolean)

internal data class MappaLifetimeResult(val projection: PrivateHistoryProjection<OverviewStatsDto>, val offline: Boolean)

/** Lifetime aggregate has its own guarded cache; old unguarded Overview copies are never promoted. */
internal suspend fun loadMappaLifetime(
    cache: OfflineReadCache,
    stamp: PrivateReadRevocations,
    disconnected: Boolean,
    read: suspend () -> OverviewStatsDto?,
): MappaLifetimeResult? {
    val overview = "overview-stats"
    val period = statsKey(null)
    fun currentInputs() = currentStamp(cache, stamp, mappaPrivateScopes) && mappaInputScopes.none(cache::privateReadDenied)
    fun cached(): MappaLifetimeResult? = cache.load(
        OfflineReadCache.KEY_MAPPA_LIFETIME, OverviewStatsDto.serializer(),
    )?.takeIf(::validLifetimeStats)?.let { PrivateHistoryProjection(cache, stamp, it) }
        ?.takeIf { it.visible(cache, mappaPrivateScopes) != null }?.let { MappaLifetimeResult(it, true) }
    if (!currentInputs()) return null
    if (disconnected) return cached()
    val overviewAttempt = cache.beginPrivateRead(overview)
    val periodAttempt = cache.beginPrivateRead(period)
    fun current() = currentInputs() && cache.currentPrivateRead(overview, overviewAttempt) &&
        cache.currentPrivateRead(period, periodAttempt)
    val response = withTimeoutOrNull(LIFETIME_ATLAS_READ_TIMEOUT_MILLIS) { cancellableRunCatching { read() } }
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val fresh = response?.getOrNull()?.takeIf(::validLifetimeStats)
    if (fresh == null) {
        if (isAuthoritativeDenial(response?.exceptionOrNull())) {
            val keys = cache.overviewPeriodKeys().toList() + listOf(period, OfflineReadCache.KEY_MAPPA_LIFETIME)
            cache.resolvePrivateRead(overview, overviewAttempt, false, keys, relatedDenial = period to periodAttempt)
            return null
        }
        return if (response == null || response.exceptionOrNull()?.let(::isRetryableForOfflineRead) == true) cached() else null
    }
    if (!cache.resolvePrivateRead(period, periodAttempt, true, listOf(period)) ||
        !cache.resolvePrivateRead(overview, overviewAttempt, true, cache.overviewPeriodKeys().toList() + period)) return null
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val projection = PrivateHistoryProjection(cache, stamp, fresh)
    if (projection.visible(cache, mappaPrivateScopes) == null) return null
    cache.save(OfflineReadCache.KEY_MAPPA_LIFETIME, OverviewStatsDto.serializer(), fresh)
    return MappaLifetimeResult(projection, false)
}

/** Three views of the same totals. Every one works with every measure. */
internal enum class MappaMode(val id: String) { ATLAS("atlas"), BUBBLES("bubbles"), GLOBE("globe") }

internal fun UiStrings.measureText(measure: MappaMeasure, value: Int): String {
    val prefix = "mappa." + measure.name.lowercase()
    val key = ledgerPluralKey(value, language.code, "$prefix.one", "$prefix.few", "$prefix.many")
    return text(key, integer(value.toLong()))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MappaContent(countries: List<OverviewStatsCountryDto>, world: MappaWorld, initial: MappaMode = MappaMode.ATLAS) {
    val strings = LocalUiStrings.current
    val theme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val measures = remember(countries) {
        val days = offersDays(countries.mapNotNull { it.mappa })
        MappaMeasure.entries.filter { it != MappaMeasure.DAYS || days }
    }
    var mode by remember { mutableStateOf(initial) }
    var measure by remember { mutableStateOf(MappaMeasure.VISITS) }
    var measureChosen by remember { mutableStateOf(false) }
    var showDots by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<String?>(null) }
    val marks = remember(world, countries, measure, mode) {
        if (mode == MappaMode.ATLAS) world.floating(countries, measure) else world.marks(countries, measure)
    }
    val camera = remember(world) { MappaCamera() }
    val orbit = remember(world) { GlobeOrbit() }
    val values = remember(countries, measure, strings) {
        countries.associate { it.key to strings.measureText(measure, measure.value(requireNotNull(it.mappa))) }
    }
    val labels = remember(countries, values, strings) {
        countries.associate {
            val rarity = CountryRarity.of(it.annualVisitors)
            it.key to listOf(it.name, values.getValue(it.key), strings.text(rarity?.labelKey() ?: UiTextWorld.OVERVIEW_RARITY_UNKNOWN))
                .joinToString(", ")
        }
    }
    val ranking = remember(countries, measure) {
        countries.sortedWith(compareByDescending<OverviewStatsCountryDto> { measure.value(requireNotNull(it.mappa)) }.thenBy { it.key })
    }
    val palette = continentColors()
    val choose: (String) -> Unit = { focus.clearFocus(force = true); selected = it }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth.value / LocalDensity.current.fontScale >= 860f
        val map: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (countries.isNotEmpty()) Segments(
                    MappaMode.entries.map { it.id to strings.text("mappa.mode_" + it.id) }, mode.id, "mappa-mode"
                ) { id ->
                    mode = MappaMode.entries.first { it.id == id }
                    camera.reset()
                    // Height reads best as time spent; an explicit choice of measure always wins.
                    if (mode == MappaMode.GLOBE && !measureChosen && MappaMeasure.DAYS in measures) measure = MappaMeasure.DAYS
                }
                Surface(shape = MaterialTheme.shapes.extraLarge, color = theme.background,
                    border = BorderStroke(1.dp, theme.outlineVariant.copy(alpha = 0.6f))) {
                    Column {
                        if (countries.isNotEmpty()) Text(strings.text("mappa.view_" + mode.id), style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 8.dp).testTag("mappa-view"))
                        // A taller canvas than the 2:1 world lets the resting view close in on the travelled part.
                        val aspect = if (countries.isEmpty()) 2f else if (wide) 1.5f else if (mode == MappaMode.GLOBE) 1.1f else 1.35f
                        if (mode == MappaMode.GLOBE) MappaGlobe(world, marks, measure, labels, values, showDots, selected, orbit, aspect, choose)
                        else MappaMundiCanvas(world, marks, labels, values, showDots, selected, camera, aspect, choose)
                        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.heightIn(min = 48.dp).toggleable(showDots, role = Role.Checkbox) { showDots = it }
                                .testTag("mappa-dots"), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(showDots, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                                Text(strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_UNVISITED), style = MaterialTheme.typography.labelLarge)
                            }
                            Row {
                                if (mode == MappaMode.GLOBE) MappaZoom(orbit::zoomBy, orbit::reset)
                                else MappaZoom({ camera.move(it) }, camera::reset)
                            }
                        }
                    }
                }
                if (countries.isEmpty()) Surface(shape = MaterialTheme.shapes.large, color = theme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        MappaEmblem(Modifier.size(56.dp, 44.dp))
                        Text(strings.text("mappa.empty"), Modifier.weight(1f).testTag("mappa-empty"),
                            style = MaterialTheme.typography.titleMedium)
                    }
                } else if (marks.none { it.radius > 0f }) Text(strings.text("mappa.no_values"))
                if (countries.isNotEmpty()) Segments(
                    measures.map { it.name.lowercase() to strings.text("mappa." + it.name.lowercase()) },
                    measure.name.lowercase(), "mappa"
                ) { id -> measure = measures.first { it.name.lowercase() == id }; measureChosen = true; camera.reset() }
                ContinentShares(countries, measure)
            }
        }
        val details: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val country = countries.firstOrNull { it.key == selected }
                if (country != null) {
                    val value = values.getValue(country.key)
                    val year = country.mappa?.firstYear
                    CountryInfoCard(country.toCountryItem(), actions = null, onClose = { selected = null }, scrollContent = false,
                        measureLine = if (year != null && measure == MappaMeasure.VISITS) strings.text("mappa.since", value, year) else value)
                }
                var expanded by remember { mutableStateOf(false) }
                val top = ranking.firstOrNull()?.let { measure.value(requireNotNull(it.mappa)) } ?: 0
                Surface(shape = MaterialTheme.shapes.large, color = theme.surfaceContainerLow) {
                    Column {
                        ranking.take(if (expanded) ranking.size else 5).forEach { item ->
                            val active = item.key == selected
                            val color = palette[item.mappa?.continent] ?: theme.secondary
                            Row(Modifier.fillMaxWidth()
                                .background(if (active) theme.primaryContainer else Color.Transparent)
                                .clickable { choose(item.key) }.heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("mappa-row-" + item.key).clearAndSetSemantics {
                                    contentDescription = labels.getValue(item.key)
                                    role = Role.Button
                                    this.selected = active
                                    onClick { choose(item.key); true }
                                }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CountryFlag(item.toCountryItem(), Modifier.size(36.dp, 28.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                        itemVerticalAlignment = Alignment.Bottom) {
                                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                                        Text(values.getValue(item.key), style = MaterialTheme.typography.labelMedium, color = theme.onSurfaceVariant)
                                    }
                                    val share = if (top == 0) 0f else measure.value(requireNotNull(item.mappa)).toFloat() / top
                                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(theme.onSurface.copy(alpha = 0.08f))) {
                                        if (share > 0f) Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape)
                                            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color))))
                                    }
                                }
                                CountryRarity.of(item.annualVisitors)?.let { RarityBadge(it.tier) }
                            }
                        }
                    }
                }
                if (ranking.size > 5) TextButton(onClick = { expanded = !expanded }) {
                    Text(strings.text(if (expanded) "mappa.less" else "mappa.all"))
                }
            }
        }
        if (wide && countries.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.weight(2.2f)) { map() }
                Box(Modifier.weight(1f)) { details() }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { map(); details() }
    }
}

/** The legend doubles as each continent's share of the chosen measure. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContinentShares(countries: List<OverviewStatsCountryDto>, measure: MappaMeasure) {
    val strings = LocalUiStrings.current
    val theme = MaterialTheme.colorScheme
    val palette = continentColors()
    val shares = remember(countries, measure) {
        countries.mapNotNull { it.mappa }.filter { it.continent != null }.groupBy { it.continent.orEmpty() }
            .map { (code, totals) -> code to totals.sumOf { measure.value(it).toLong() } }
            .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
    }
    if (shares.isEmpty()) return
    Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (shares.any { it.second > 0 }) Row(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            shares.filter { it.second > 0 }.forEach { (code, total) ->
                Box(Modifier.weight(total.toFloat()).fillMaxHeight().background(palette[code] ?: theme.secondary))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shares.forEach { (code, _) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).background(palette[code] ?: theme.secondary, CircleShape))
                    Text(strings.text("explore.continent_" + code.lowercase()), style = MaterialTheme.typography.labelMedium,
                        color = theme.onSurfaceVariant)
                }
            }
        }
    }
}

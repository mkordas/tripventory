package io.tripventory.compose.mappamundi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.explore.ledgerPluralKey
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.mappamundi.MappaMeasure
import io.tripventory.shared.mappamundi.offersDays
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Single-use handoff from the account's live lifetime atlas. A deep link uses the same read and cache. */
internal class MappaSource {
    private var current: OverviewStatsDto? = null

    fun open(stats: OverviewStatsDto?, navigate: (AppRoute) -> Unit) {
        current = stats
        navigate(AppRoute.MappaMundi)
    }

    fun take(): OverviewStatsDto? = current.also { current = null }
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
    TextButton(onClick = { focus.clearFocus(force = true); open() }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overview-mappa")
            .then(if (enabled) Modifier else Modifier.semantics { stateDescription = loading })) {
        if (enabled) Icon(TripventoryIcons.Public, null, Modifier.size(20.dp))
        else CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(strings.text("mappa.open"), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun MappaMundiScreen(source: MappaSource, api: TravelDataApi, cache: OfflineReadCache, back: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var retry by remember(source) { mutableIntStateOf(0) }
    var stats by remember(source) { mutableStateOf<OverviewStatsDto?>(null) }
    var world by remember(source) { mutableStateOf<MappaWorld?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    var offline by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, retry) {
        failed = false
        val live = source.take()
        val key = statsKey(null)
        val fresh = live ?: cancellableRunCatching {
            api.overviewStats(null, platformTimeZoneId())
        }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (fresh != null && live == null) cache.save(key, OverviewStatsDto.serializer(), fresh)
        offline = fresh == null
        val snapshot = fresh ?: cache.load(key, OverviewStatsDto.serializer())
        if (snapshot == null || snapshot.countries.any { it.mappa == null }) {
            failed = true
            return@LaunchedEffect
        }
        val progress = cache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        val selection = io.tripventory.compose.countries.CountryCategorySelection.fromProgress(progress)
        val keys = snapshot.countries.mapTo(hashSetOf()) { it.key }
        val rings = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrNull()
        currentCoroutineContext().ensureActive()
        if (rings.isNullOrEmpty()) {
            failed = true
            return@LaunchedEffect
        }
        world = projectWorld(rings.filter {
            it.countryKey in keys || WorldMapData.isVisibleKey(
                it.countryKey, includeUkConstituents = selection.includeUkConstituents,
                includeDisputedOverlays = selection.includeDisputedOverlays, expandedGroups = selection.isoExpandedGroups
            )
        })
        stats = snapshot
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
            val data = stats
            val geometry = world
            when {
                failed -> {
                    Text(strings.text("mappa.unavailable"))
                    TextButton(onClick = { focus.clearFocus(force = true); retry++ }) { Text(strings.text(UiText.STATE_RETRY)) }
                }
                data == null || geometry == null -> Text(strings.text(UiText.STATE_LOADING))
                else -> {
                    if (offline) Text(strings.text(UiText.STATE_OFFLINE))
                    key(source) { MappaContent(data.countries, geometry) }
                }
            }
        }
    }
}

internal fun UiStrings.measureText(measure: MappaMeasure, value: Int): String {
    val prefix = "mappa." + measure.name.lowercase()
    val key = ledgerPluralKey(value, language.code, "$prefix.one", "$prefix.few", "$prefix.many")
    return text(key, integer(value.toLong()))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MappaContent(countries: List<OverviewStatsCountryDto>, world: MappaWorld) {
    val strings = LocalUiStrings.current
    val theme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val measures = remember(countries) {
        val days = offersDays(countries.mapNotNull { it.mappa })
        MappaMeasure.entries.filter { it != MappaMeasure.DAYS || days }
    }
    var measure by remember { mutableStateOf(MappaMeasure.VISITS) }
    var showDots by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<String?>(null) }
    val marks = remember(world, countries, measure) { world.marks(countries, measure) }
    val camera = remember(world) { MappaCamera() }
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
                if (countries.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    measures.forEach { option ->
                        val tag = "mappa-" + option.name.lowercase()
                        FilterChip(
                            selected = measure == option, onClick = { measure = option; camera.reset() },
                            label = { Text(strings.text("mappa." + option.name.lowercase())) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
                        )
                    }
                }
                Surface(shape = MaterialTheme.shapes.large, color = theme.surfaceContainerLow) {
                    Column {
                        MappaMundiCanvas(world, marks, labels, showDots, selected, camera, choose)
                        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.heightIn(min = 48.dp).toggleable(showDots, role = Role.Checkbox) { showDots = it }
                                .testTag("mappa-dots"), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(showDots, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                                Text(strings.text(UiTextWorld.COUNTRY_MAP_LEGEND_UNVISITED), style = MaterialTheme.typography.labelLarge)
                            }
                            Row { MappaZoom(camera) }
                        }
                    }
                }
                if (countries.isEmpty()) Text(strings.text("mappa.empty"), Modifier.testTag("mappa-empty"))
                else if (marks.none { it.radius > 0f }) Text(strings.text("mappa.no_values"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    countries.mapNotNull { it.mappa?.continent }.distinct().sorted().forEach { code ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(10.dp).background(palette[code] ?: theme.secondary, CircleShape))
                            Text(strings.text("explore.continent_" + code.lowercase()), style = MaterialTheme.typography.labelMedium,
                                color = theme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        val details: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val country = countries.firstOrNull { it.key == selected }
                if (country != null) {
                    val value = values.getValue(country.key)
                    val year = country.mappa?.firstYear
                    CountryInfoCard(country.toCountryItem(), CountryCardActions.None, onClose = { selected = null },
                        measureLine = if (year != null && measure == MappaMeasure.VISITS) strings.text("mappa.since", value, year) else value)
                }
                var expanded by remember { mutableStateOf(false) }
                ranking.take(if (expanded) ranking.size else 5).forEach { item ->
                    val active = item.key == selected
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .background(if (active) theme.primaryContainer else theme.surfaceContainerLow)
                        .clickable { choose(item.key) }.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("mappa-row-" + item.key).clearAndSetSemantics {
                            contentDescription = labels.getValue(item.key)
                            role = Role.Button
                            this.selected = active
                            onClick { choose(item.key); true }
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CountryFlag(item.toCountryItem(), Modifier.size(36.dp, 28.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall)
                            Text(values.getValue(item.key), style = MaterialTheme.typography.bodySmall, color = theme.onSurfaceVariant)
                        }
                        CountryRarity.of(item.annualVisitors)?.let { RarityBadge(it.tier) }
                    }
                }
                if (ranking.size > 5) TextButton(onClick = { expanded = !expanded }) {
                    Text(strings.text(if (expanded) "mappa.less" else "mappa.all"))
                }
            }
        }
        if (wide && countries.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.weight(2f)) { map() }
                Box(Modifier.weight(1f)) { details() }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { map(); details() }
    }
}

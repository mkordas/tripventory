package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * The Overview's one travel card: the figures (share of the world, countries, flights, distance, airports, time in the air,
 * airlines; all time or one year), the flags and one interactive map with every flight. Selecting a country on the map shows
 * what it is and, depending on the profile choice, either a link to the settings that unlock marking by hand or a button to
 * mark it. Everything is cached, so the card also works offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewTravelCard(
    api: TravelDataApi,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    accountNamespace: String,
    year: Int?,
    onYearSelected: (Int?) -> Unit,
    onOpenSettings: () -> Unit,
    refreshKey: Any? = null
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var years by remember(accountNamespace) { mutableStateOf<List<Int>>(emptyList()) }
    var stats by remember(accountNamespace) { mutableStateOf<OverviewStatsDto?>(readCache.load(statsKey(null), OverviewStatsDto.serializer())) }
    var progress by remember(readCache) { mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())) }
    var reload by remember { mutableIntStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var marking by remember { mutableStateOf(false) }

    LaunchedEffect(api, accountNamespace, year, refreshKey, reload) {
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val fresh = cancellableRunCatching { api.overviewStats(year, zone) }.getOrNull()
        if (fresh != null) {
            stats = fresh
            cache(readCache, year, fresh)
            if (fresh.availableYears.isNotEmpty()) years = fresh.availableYears
        } else {
            stats = readCache.load(statsKey(year), OverviewStatsDto.serializer()) ?: stats
        }
    }
    LaunchedEffect(api, readCache, refreshKey, reload) {
        cancellableRunCatching { api.countriesProgress() }.getOrNull()?.let {
            progress = it
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
        }
    }

    val routes = rememberFlightRouteMap(catalogue, readCache, outbox, refreshKey)
    val included = remember(progress) { progress?.categoryProgress.orEmpty().filter { it.included }.mapTo(hashSetOf()) { it.code } }
    val current = stats
    // In a single-year view the map highlights the countries of that year, not everything ever visited.
    val mapCountries = remember(progress, current, year) {
        val all = progress?.countries.orEmpty()
        if (year == null || current == null) all
        else {
            val names = current.countries.mapTo(hashSetOf()) { it.name }
            val isos = current.countries.mapNotNullTo(hashSetOf()) { it.isoAlpha2 }
            all.map { it.copy(visited = it.name in names || (it.isoAlpha2 != null && it.isoAlpha2 in isos)) }
        }
    }
    val selected: CountryItemDto? = mapCountries.firstOrNull { it.geoEntityId == selectedId }
    val manualMarking = progress?.allowManualCountryMarking == true

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("overview-stats")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiText.OVERVIEW_STATS_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = year == null,
                    onClick = { onYearSelected(null) },
                    label = { Text(strings.text(UiText.OVERVIEW_STATS_ALL_TIME)) },
                    modifier = Modifier.testTag("overview-stats-year-all")
                )
                years.forEach { y ->
                    FilterChip(
                        selected = year == y,
                        onClick = { onYearSelected(y) },
                        label = { Text(y.toString()) },
                        modifier = Modifier.testTag("overview-stats-year-$y")
                    )
                }
            }
            if (current != null) {
                Text(
                    strings.text(UiText.OVERVIEW_STATS_WORLD, strings.decimal(current.worldPercent, 1)),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("overview-stats-world")
                )
                LinearProgressIndicator(
                    progress = { if (current.totalCountries == 0) 0f else (current.visitedCountries.toFloat() / current.totalCountries).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    strings.text(UiText.OVERVIEW_STATS_COUNTRIES_OF, strings.integer(current.visitedCountries.toLong()), strings.integer(current.totalCountries.toLong())),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("overview-stats-countries")
                )
                if (current.countries.isNotEmpty()) {
                    // One text run, not one composable per flag: a long list of emoji is expensive to lay out on the web.
                    Text(
                        current.countries.joinToString(" ") { it.flagEmoji ?: "\uD83C\uDFF3" },
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.testTag("overview-stats-flags")
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(strings.text(UiText.OVERVIEW_STATS_FLIGHTS), strings.integer(current.flights.toLong()), "overview-stats-flights")
                    StatTile(
                        strings.text(UiText.OVERVIEW_STATS_DISTANCE),
                        strings.text(UiText.OVERVIEW_STATS_KM, strings.integer(current.distanceKm.roundToLong())),
                        "overview-stats-distance"
                    )
                    StatTile(strings.text(UiText.OVERVIEW_STATS_AIRPORTS), strings.integer(current.airports.toLong()), "overview-stats-airports")
                    StatTile(strings.text(UiText.OVERVIEW_STATS_TIME_IN_AIR), airTime(strings, current.minutesInAir), "overview-stats-air-time")
                    StatTile(strings.text(UiText.OVERVIEW_STATS_AIRLINES), strings.integer(current.airlines.toLong()), "overview-stats-airlines")
                }
            }
            CountryMapPicker(
                countries = mapCountries,
                selectedCountryId = selectedId,
                description = strings.text(UiText.GM_TITLE),
                includeUkConstituents = "UK_CONSTITUENT_COUNTRY" in included,
                isoExpandedGroups = WorldMapData.isoExpandedGroups(included),
                includeDisputedOverlays = included.any { it.startsWith("DE_FACTO") } || "DISPUTED_AREA" in included,
                includedCategoryCodes = included,
                flightRoutes = routes?.takeIf { it.routes.isNotEmpty() },
                onSelect = { selectedId = it.geoEntityId }
            )
            selected?.let { country ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().testTag("overview-country-panel")) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CountryFlag(country, Modifier.size(width = 36.dp, height = 24.dp))
                            Text(country.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        }
                        if (country.visited) {
                            Text(
                                strings.text(UiText.COUNTRY_ALREADY_VISITED, country.lastVisitedOn?.let { strings.date(it) } ?: strings.text(UiText.UNKNOWN_DATE)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!manualMarking) {
                            Text(strings.text(UiText.COUNTRY_DERIVED_NOTE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = onOpenSettings, modifier = Modifier.testTag("overview-open-settings")) { Text(strings.text(UiText.OVERVIEW_OPEN_SETTINGS)) }
                        } else if (!country.visited) {
                            Button(
                                onClick = {
                                    marking = true
                                    scope.launch {
                                        runCatching { api.createVisit(CreateVisitRequestDto(geoEntityId = country.geoEntityId, precision = "UNKNOWN")) }
                                        marking = false
                                        reload++
                                    }
                                },
                                enabled = !marking,
                                modifier = Modifier.testTag("overview-mark-visited")
                            ) { Text(strings.text(UiText.COUNTRY_MARK_VISITED)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, tag: String) {
    Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun airTime(strings: UiStrings, minutes: Long): String {
    val hours = minutes / 60
    return if (hours >= 48) strings.text(UiText.OVERVIEW_STATS_DURATION_DH, strings.integer(hours / 24), hours % 24)
    else strings.text(UiText.OVERVIEW_STATS_DURATION_HM, hours, minutes % 60)
}

private fun statsKey(year: Int?) = "overview_stats_${year ?: "all"}"

private fun cache(readCache: OfflineReadCache, year: Int?, stats: OverviewStatsDto) =
    readCache.save(statsKey(year), OverviewStatsDto.serializer(), stats)

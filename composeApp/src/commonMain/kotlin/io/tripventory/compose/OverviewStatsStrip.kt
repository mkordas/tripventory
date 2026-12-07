package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.math.roundToLong

/**
 * Figures under the Overview map: share of the world visited, countries with flags, flights, distance, airports, time in the air
 * and airlines. All time by default; a year chip narrows every figure to that calendar year. The last answer per year is cached
 * so the strip still shows offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewStatsStrip(api: TravelDataApi, accountNamespace: String, refreshKey: Int = 0) {
    val strings = LocalUiStrings.current
    val cache = remember(accountNamespace) { OfflineReadCache(namespace = accountNamespace) }
    var year by remember(accountNamespace) { mutableStateOf<Int?>(null) }
    var years by remember(accountNamespace) { mutableStateOf<List<Int>>(emptyList()) }
    var stats by remember(accountNamespace) { mutableStateOf<OverviewStatsDto?>(cache.load(cacheKey(null), OverviewStatsDto.serializer())) }

    LaunchedEffect(api, accountNamespace, year, refreshKey) {
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val fresh = cancellableRunCatching { api.overviewStats(year, zone) }.getOrNull()
        if (fresh != null) {
            stats = fresh
            cache.save(cacheKey(year), OverviewStatsDto.serializer(), fresh)
            if (year == null || fresh.availableYears.isNotEmpty()) years = fresh.availableYears.ifEmpty { years }
        } else {
            stats = cache.load(cacheKey(year), OverviewStatsDto.serializer()) ?: stats
        }
    }
    val current = stats ?: return

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().testTag("overview-stats")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiText.OVERVIEW_STATS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = year == null,
                    onClick = { year = null },
                    label = { Text(strings.text(UiText.OVERVIEW_STATS_ALL_TIME)) },
                    modifier = Modifier.testTag("overview-stats-year-all")
                )
                years.forEach { y ->
                    FilterChip(
                        selected = year == y,
                        onClick = { year = y },
                        label = { Text(y.toString()) },
                        modifier = Modifier.testTag("overview-stats-year-$y")
                    )
                }
            }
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
                strings.text(UiText.OVERVIEW_STATS_COUNTRIES_OF, current.visitedCountries, current.totalCountries),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("overview-stats-countries")
            )
            if (current.countries.isEmpty()) {
                Text(strings.text(UiText.OVERVIEW_STATS_NO_COUNTRIES), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                // One text run, not one composable per flag: a long list of emoji is expensive to lay out on the web.
                Text(
                    current.countries.joinToString(" ") { it.flagEmoji ?: "🏳" },
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.testTag("overview-stats-flags")
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(strings.text(UiText.OVERVIEW_STATS_FLIGHTS), current.flights.toString(), "overview-stats-flights")
                StatTile(
                    strings.text(UiText.OVERVIEW_STATS_DISTANCE),
                    strings.text(UiText.OVERVIEW_STATS_KM, strings.decimal(current.distanceKm.roundToLong().toDouble(), 0)),
                    "overview-stats-distance"
                )
                StatTile(strings.text(UiText.OVERVIEW_STATS_AIRPORTS), current.airports.toString(), "overview-stats-airports")
                StatTile(strings.text(UiText.OVERVIEW_STATS_TIME_IN_AIR), airTime(strings, current.minutesInAir), "overview-stats-air-time")
                StatTile(strings.text(UiText.OVERVIEW_STATS_AIRLINES), current.airlines.toString(), "overview-stats-airlines")
            }
            Text(strings.text(UiText.OVERVIEW_STATS_FLIGHTS_NOTE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    return if (hours >= 48) strings.text(UiText.OVERVIEW_STATS_DURATION_DH, hours / 24, hours % 24)
    else strings.text(UiText.OVERVIEW_STATS_DURATION_HM, hours, minutes % 60)
}

private fun cacheKey(year: Int?) = "overview_stats_${year ?: "all"}"

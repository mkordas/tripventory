package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.OverviewFlightHighlightDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.domain.CountryRarity
import kotlin.math.roundToLong

private const val EARTH_CIRCUMFERENCE_KM = 40_075.0
private const val MOON_DISTANCE_KM = 384_400.0

internal class StatTileSpec(val emoji: String, val label: String, val value: String, val caption: String?, val tag: String, val accent: Color)

/** The "world explored" banner: share of the world, countries visited of all counted, and a progress bar. */
@Composable
internal fun WorldHero(stats: OverviewStatsDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, primary.copy(alpha = 0.3f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(primary.copy(alpha = 0.26f), MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f)))).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🌍", style = MaterialTheme.typography.headlineMedium)
                Text(
                    strings.text(UiText.OVERVIEW_STATS_WORLD, strings.decimal(stats.worldPercent, 1)),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("overview-stats-world")
                )
            }
            LinearProgressIndicator(
                progress = { if (stats.totalCountries == 0) 0f else (stats.visitedCountries.toFloat() / stats.totalCountries).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 8.dp).clip(RoundedCornerShape(50)),
                trackColor = primary.copy(alpha = 0.15f)
            )
            Text(
                strings.text(UiText.OVERVIEW_STATS_COUNTRIES_OF, strings.integer(stats.visitedCountries.toLong()), strings.integer(stats.totalCountries.toLong())),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("overview-stats-countries")
            )
        }
    }
}

/** The figures as modern tiles: the five headline numbers, then everything that can be derived from the flights. */
@Composable
internal fun OverviewStatTiles(stats: OverviewStatsDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val tiles = remember(stats, strings) { statTiles(stats, strings) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth < 420.dp -> 2
            maxWidth < 760.dp -> 3
            else -> 4
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { StatTile(it, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun statTiles(stats: OverviewStatsDto, strings: UiStrings): List<StatTileSpec> {
    val blue = Color(0xFF2F80ED)
    val teal = Color(0xFF14A38B)
    val orange = Color(0xFFF2800A)
    val pink = Color(0xFFD6457E)
    val violet = Color(0xFF7C5CDB)
    val gold = Color(0xFFF2A100)
    val tiles = mutableListOf<StatTileSpec>()
    tiles += StatTileSpec("✈️", strings.text(UiText.OVERVIEW_STATS_FLIGHTS), strings.integer(stats.flights.toLong()), null, "overview-stats-flights", blue)
    tiles += StatTileSpec("📏", strings.text(UiText.OVERVIEW_STATS_DISTANCE), strings.text(UiText.OVERVIEW_STATS_KM, strings.integer(stats.distanceKm.roundToLong())), null, "overview-stats-distance", teal)
    tiles += StatTileSpec("🛬", strings.text(UiText.OVERVIEW_STATS_AIRPORTS), strings.integer(stats.airports.toLong()), null, "overview-stats-airports", orange)
    tiles += StatTileSpec("⏱️", strings.text(UiText.OVERVIEW_STATS_TIME_IN_AIR), airTime(strings, stats.minutesInAir), null, "overview-stats-air-time", violet)
    tiles += StatTileSpec("🏷️", strings.text(UiText.OVERVIEW_STATS_AIRLINES), strings.integer(stats.airlines.toLong()), null, "overview-stats-airlines", pink)
    if (stats.flights == 0) return tiles
    if (stats.distanceKm > 0.0) {
        tiles += StatTileSpec("🌐", strings.text(UiText.OVERVIEW_STAT_AROUND_EARTH), strings.text(UiText.OVERVIEW_STAT_TIMES_VALUE, strings.decimal(stats.distanceKm / EARTH_CIRCUMFERENCE_KM, 2)), null, "overview-stat-earth", teal)
        tiles += StatTileSpec("🌙", strings.text(UiText.OVERVIEW_STAT_MOON), strings.text(UiText.OVERVIEW_STATS_PERCENT, strings.decimal(stats.distanceKm / MOON_DISTANCE_KM * 100.0, 1)), null, "overview-stat-moon", violet)
        tiles += StatTileSpec(
            "📐", strings.text(UiText.OVERVIEW_STAT_AVERAGE),
            strings.text(UiText.OVERVIEW_STATS_KM, strings.integer((stats.distanceKm / stats.flights).roundToLong())),
            airTime(strings, stats.minutesInAir / stats.flights), "overview-stat-average", blue
        )
    }
    stats.longestFlight?.let { tiles += StatTileSpec("🏆", strings.text(UiText.OVERVIEW_STAT_LONGEST), it.route(), it.caption(strings), "overview-stat-longest", gold) }
    stats.shortestFlight?.takeIf { it != stats.longestFlight }?.let { tiles += StatTileSpec("🐇", strings.text(UiText.OVERVIEW_STAT_SHORTEST), it.route(), it.caption(strings), "overview-stat-shortest", orange) }
    stats.topAirport?.let { tiles += StatTileSpec("💛", strings.text(UiText.OVERVIEW_STAT_TOP_AIRPORT), it.label, strings.text(UiText.OVERVIEW_STAT_TIMES, strings.integer(it.count.toLong())), "overview-stat-top-airport", gold) }
    stats.topRoute?.let { tiles += StatTileSpec("🔁", strings.text(UiText.OVERVIEW_STAT_TOP_ROUTE), it.label, strings.text(UiText.OVERVIEW_STAT_TIMES, strings.integer(it.count.toLong())), "overview-stat-top-route", teal) }
    stats.topAirline?.let { tiles += StatTileSpec("🧳", strings.text(UiText.OVERVIEW_STAT_TOP_AIRLINE), it.label, strings.text(UiText.OVERVIEW_STAT_FLIGHTS_COUNT, strings.integer(it.count.toLong())), "overview-stat-top-airline", pink) }
    stats.monthly.maxByOrNull { it.flights }?.takeIf { it.flights > 0 }?.let {
        tiles += StatTileSpec("📅", strings.text(UiText.OVERVIEW_STAT_BUSIEST_MONTH), strings.shortMonthName(it.month), strings.text(UiText.OVERVIEW_STAT_FLIGHTS_COUNT, strings.integer(it.flights.toLong())), "overview-stat-busiest-month", blue)
    }
    // Rarest first: the first country with a known estimate is the rarest one the traveller has reached.
    CountryRarity.rarestFirst(stats.countries.filter { it.annualVisitors != null }, { it.annualVisitors }, { it.name }).firstOrNull()?.let { rarest ->
        val tier = CountryRarity.of(rarest.annualVisitors)
        tiles += StatTileSpec(
            "💎", strings.text(UiText.OVERVIEW_STAT_RAREST), (rarest.flagEmoji ?: "") + " " + rarest.name,
            tier?.let { strings.text(it.labelKey()) + " · " + strings.compactVisitors(rarest.annualVisitors!!) }, "overview-stat-rarest", tier?.accent() ?: gold
        )
    }
    return tiles
}

private fun OverviewFlightHighlightDto.route() = "$originIata → $destinationIata"

private fun OverviewFlightHighlightDto.caption(strings: UiStrings): String =
    strings.text(UiText.OVERVIEW_STATS_KM, strings.integer(distanceKm.roundToLong())) + (date?.let { " · " + strings.date(it) } ?: "")

@Composable
private fun StatTile(spec: StatTileSpec, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    Surface(shape = shape, color = Color.Transparent, border = BorderStroke(1.dp, spec.accent.copy(alpha = 0.28f)), modifier = modifier.testTag(spec.tag)) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(spec.accent.copy(alpha = 0.20f), spec.accent.copy(alpha = 0.05f)))).padding(14.dp).heightIn(min = 112.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(spec.accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { Text(spec.emoji, style = MaterialTheme.typography.titleMedium) }
            Text(spec.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(spec.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            spec.caption?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

internal fun airTime(strings: UiStrings, minutes: Long): String {
    val hours = minutes / 60
    return if (hours >= 48) strings.text(UiText.OVERVIEW_STATS_DURATION_DH, strings.integer(hours / 24), hours % 24)
    else strings.text(UiText.OVERVIEW_STATS_DURATION_HM, hours, minutes % 60)
}

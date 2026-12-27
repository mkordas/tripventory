package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.key
import androidx.compose.ui.focus.FocusRequester
import io.tripventory.shared.domain.AppRoute
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.OverviewFlightHighlightDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.StatisticsCoverage
import io.tripventory.shared.domain.StatisticsCoverageState
import kotlin.math.roundToLong

private const val EARTH_CIRCUMFERENCE_KM = 40_075.0
private const val MOON_DISTANCE_KM = 384_400.0

internal class StatTileSpec(val icon: androidx.compose.ui.graphics.vector.ImageVector, val label: String, val value: String, val caption: String?, val tag: String, val accent: Color, val rarity: RarityTier? = null)

/** The "world explored" banner: share of the world, countries visited of all counted, and a progress bar. */
@Composable
internal fun WorldHero(stats: OverviewStatsDto, onOpenUnvisited: () -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onOpenUnvisited,
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, primary.copy(alpha = 0.3f)),
        modifier = modifier.fillMaxWidth().testTag("overview-world-hero")
    ) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(primary.copy(alpha = 0.26f), MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f)))).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.Icon(StatIcons.Public, contentDescription = null, tint = primary, modifier = Modifier.size(30.dp))
                Text(
                    if (stats.worldPercentCoverage.state == StatisticsCoverageState.UNKNOWN) {
                        strings.text(UiTextWorld.OVERVIEW_STATS_UNKNOWN)
                    } else {
                        strings.text(
                            UiTextWorld.OVERVIEW_STATS_WORLD,
                            honestPercentNumber(strings, stats.worldPercent, stats.worldPercentCoverage)
                        )
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("overview-stats-world")
                )
            }
            LinearProgressIndicator(
                progress = { if (stats.totalCountries == 0) 0f else (stats.visitedCountries.toFloat() / stats.totalCountries).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 8.dp).clip(RoundedCornerShape(50)),
                trackColor = primary.copy(alpha = 0.15f)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strings.text(UiTextWorld.OVERVIEW_STATS_COUNTRIES_OF, strings.integer(stats.visitedCountries.toLong()), strings.integer(stats.totalCountries.toLong())),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("overview-stats-countries")
                )
                Text("${strings.text(UiTextWorld.OVERVIEW_WORLD_CTA)} ›", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = primary)
            }
        }
    }
}

/** The figures as modern tiles: the five headline numbers, then everything that can be derived from the flights. */
@Composable
internal fun rememberOverviewTiles(
    stats: OverviewStatsDto?,
    rarestAirport: AirportSnapshotEntryDto?,
    lifetime: Boolean = true,
): List<StatTileSpec> {
    val strings = LocalUiStrings.current
    // Airline codes become full names once the bundled name list is read; until then the code stands in.
    var namesLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { bestEffort { FlightReferenceNames.ensureLoaded() }; namesLoaded = true }
    return remember(stats, strings, namesLoaded, rarestAirport, lifetime) {
        if (stats == null) emptyList() else statTiles(stats, strings, namesLoaded, rarestAirport, lifetime)
    }
}

@Composable
internal fun OverviewStatTiles(
    tiles: List<StatTileSpec>,
    records: List<RecordTileData>,
    recordPeriod: String?,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val all = remember(tiles, records, recordPeriod) { tiles + records.map { it.asStatTile(recordPeriod) } }
    val actions = actionableRecordTags(records, onOpenEntity != null)
    val cache = remember { mutableMapOf<String, FocusRequester>() }
    val requesters = recordFocusRequesters(actions, cache)
    // Keep cells keyed under one parent so hydration can move a focused tile across rows.
    Layout(modifier = modifier.fillMaxWidth().focusGroup(), content = {
        all.forEachIndexed { index, spec ->
            key(spec.tag) {
                val record = records.getOrNull(index - tiles.size)
                if (record == null) StatTile(spec)
                else {
                    val position = actions.indexOf(record.tag)
                    RecordTile(spec, record, Modifier, onOpenEntity, requesters[record.tag],
                        actions.getOrNull(position - 1)?.let(requesters::get),
                        actions.getOrNull(position + 1)?.let(requesters::get))
                }
            }
        }
    }) { cells, constraints ->
        val width = constraints.maxWidth
        val available = width.toDp() / fontScale.coerceAtLeast(1f)
        val columns = when {
            available < 260.dp -> 1
            available < 420.dp -> 2
            available < 640.dp -> 3
            available < 900.dp -> 4
            else -> 5
        }
        val gap = 8.dp.roundToPx()
        val rows = overviewRowSizes(cells.size, columns)
        val placements = mutableListOf<Triple<androidx.compose.ui.layout.Placeable, Int, Int>>()
        var top = 0
        var start = 0
        for (size in rows) {
            val row = cells.subList(start, start + size)
            val cellWidth = (width - gap * (size - 1)) / size
            val height = row.maxOf { it.minIntrinsicHeight(cellWidth) }
            row.forEachIndexed { index, cell ->
                val x = index * (cellWidth + gap)
                val w = if (index == size - 1) width - x else cellWidth
                placements += Triple(cell.measure(Constraints.fixed(w, height)), x, top)
            }
            top += height + gap
            start += size
        }
        layout(width, (top - gap).coerceAtLeast(0)) {
            placements.forEach { (cell, x, y) -> cell.placeRelative(x, y) }
        }
    }
}

// Spread spare cells over the last rows instead of stretching a lone record across a desktop.
internal fun overviewRowSizes(count: Int, columns: Int): List<Int> {
    if (count == 0) return emptyList()
    val rows = (count + columns - 1) / columns
    return List(rows) { count / rows + if (it < count % rows) 1 else 0 }
}

private object StatColors {
    val blue = Color(0xFF2F80ED)
    val teal = Color(0xFF14A38B)
    val orange = Color(0xFFF2800A)
    val pink = Color(0xFFD6457E)
    val violet = Color(0xFF7C5CDB)
    val gold = Color(0xFFF2A100)
}

internal fun RecordTileData.asStatTile(period: String?): StatTileSpec = with(StatColors) {
    val (icon, accent) = when {
        tag.startsWith("airport-") -> StatIcons.Explore to blue
        tag.startsWith("observed-") -> StatIcons.Landscape to teal
        tag.startsWith("place-") -> StatIcons.Place to violet
        tag.startsWith("rarest-") -> StatIcons.Diamond to gold
        tag.startsWith("busiest-") -> StatIcons.CalendarMonth to pink
        tag == "aircraft" || tag == "tail" -> TripventoryIcons.Flight to orange
        tag == "route" -> StatIcons.Repeat to teal
        tag == "airline" -> StatIcons.Luggage to pink
        else -> StatIcons.EmojiEvents to gold
    }
    val caption = listOfNotNull(note, period).joinToString(" · ").ifBlank { null }
    StatTileSpec(icon, label, value, caption, "record-$tag", rarity?.accent() ?: accent, rarity)
}

internal fun rarestAirportCaption(strings: UiStrings, isVaulted: Boolean, lifetime: Boolean): String? =
    listOfNotNull(
        if (isVaulted) strings.text(UiTextAviation.AIRPORT_RARITY_VAULTED) else null,
        if (lifetime) null else strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME),
    ).joinToString(" · ").ifBlank { null }

private fun statTiles(
    stats: OverviewStatsDto,
    strings: UiStrings,
    namesLoaded: Boolean,
    rarestAirport: AirportSnapshotEntryDto?,
    lifetime: Boolean = true,
): List<StatTileSpec> = with(StatColors) {
    val tiles = mutableListOf<StatTileSpec>()
    tiles += StatTileSpec(TripventoryIcons.Flight, strings.text(UiTextWorld.OVERVIEW_STATS_FLIGHTS), strings.integer(stats.flights.toLong()), null, "overview-stats-flights", blue)
    tiles += StatTileSpec(
        StatIcons.Straighten,
        strings.text(UiTextWorld.OVERVIEW_STATS_DISTANCE),
        honestDistanceValue(strings, stats.distanceKm, stats.distanceCoverage),
        statisticMissingCaption(strings, stats.distanceCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS),
        "overview-stats-distance",
        teal
    )
    tiles += StatTileSpec(StatIcons.FlightLand, strings.text(UiTextWorld.OVERVIEW_STATS_AIRPORTS), strings.integer(stats.airports.toLong()), null, "overview-stats-airports", orange)
    tiles += StatTileSpec(
        StatIcons.Timer,
        strings.text(UiTextWorld.OVERVIEW_STATS_TIME_IN_AIR),
        honestStatisticValue(strings, stats.timeInAirCoverage, airTime(strings, stats.minutesInAir)),
        statisticMissingCaption(strings, stats.timeInAirCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_TIMES),
        "overview-stats-air-time",
        violet
    )
    tiles += StatTileSpec(StatIcons.FlightTakeoff, strings.text(UiTextWorld.OVERVIEW_STATS_AIRLINES), strings.integer(stats.airlines.toLong()), null, "overview-stats-airlines", pink)
    if (stats.flights == 0) return@with tiles
    if (stats.distanceCoverage.state != StatisticsCoverageState.UNKNOWN && stats.distanceKm > 0.0) {
        tiles += StatTileSpec(
            StatIcons.Public,
            strings.text(UiTextWorld.OVERVIEW_STAT_AROUND_EARTH),
            honestEarthCircuitsValue(strings, stats.distanceKm / EARTH_CIRCUMFERENCE_KM, stats.distanceCoverage),
            statisticMissingCaption(strings, stats.distanceCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS),
            "overview-stat-earth",
            teal
        )
        tiles += StatTileSpec(
            StatIcons.DarkMode,
            strings.text(UiTextWorld.OVERVIEW_STAT_MOON),
            honestPercentValue(strings, stats.distanceKm / MOON_DISTANCE_KM * 100.0, stats.distanceCoverage),
            statisticMissingCaption(strings, stats.distanceCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS),
            "overview-stat-moon",
            violet
        )
        tiles += StatTileSpec(
            StatIcons.Timeline, strings.text(UiTextWorld.OVERVIEW_STAT_AVERAGE),
            honestDistanceValue(strings, stats.distanceKm / stats.flights, stats.distanceCoverage),
            listOfNotNull(
                averageAirTimeCaption(strings, stats.minutesInAir, stats.flights, stats.timeInAirCoverage),
                statisticMissingCaption(strings, stats.distanceCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_AIRPORTS),
                statisticMissingCaption(strings, stats.timeInAirCoverage, UiTextWorld.OVERVIEW_STATS_MISSING_TIMES)
            ).joinToString(" · ").ifBlank { null }, "overview-stat-average", blue
        )
    }
    stats.longestFlight?.let { tiles += StatTileSpec(StatIcons.EmojiEvents, strings.text(UiTextWorld.OVERVIEW_STAT_LONGEST), it.route(), it.caption(strings), "overview-stat-longest", gold) }
    stats.shortestFlight?.takeIf { it != stats.longestFlight }?.let { tiles += StatTileSpec(StatIcons.Bolt, strings.text(UiTextWorld.OVERVIEW_STAT_SHORTEST), it.route(), it.caption(strings), "overview-stat-shortest", orange) }
    rarestAirport?.let { airport ->
        val rarity = airport.displayRarity()
        tiles += StatTileSpec(
            StatIcons.EmojiEvents,
            strings.text(UiTextAviation.OVERVIEW_STAT_RAREST_AIRPORT),
            airport.iataCode,
            rarestAirportCaption(strings, rarity.isVaulted, lifetime),
            "overview-stat-rarest-airport",
            rarity.tier?.accent() ?: gold,
            rarity = rarity.tier,
        )
    }
    stats.topAirport?.let { tiles += StatTileSpec(StatIcons.Favorite, strings.text(UiTextWorld.OVERVIEW_STAT_TOP_AIRPORT), it.label, strings.text(UiTextWorld.OVERVIEW_STAT_TIMES, strings.integer(it.count.toLong())), "overview-stat-top-airport", gold) }
    stats.topRoute?.let { tiles += StatTileSpec(StatIcons.Repeat, strings.text(UiTextWorld.OVERVIEW_STAT_TOP_ROUTE), it.label, strings.text(UiTextWorld.OVERVIEW_STAT_TIMES, strings.integer(it.count.toLong())), "overview-stat-top-route", teal) }
    stats.topAirline?.let { tiles += StatTileSpec(StatIcons.Luggage, strings.text(UiTextWorld.OVERVIEW_STAT_TOP_AIRLINE), (if (namesLoaded) FlightReferenceNames.airlineName(it.label, "") else null) ?: it.label, strings.text(UiTextWorld.OVERVIEW_STAT_FLIGHTS_COUNT, strings.integer(it.count.toLong())), "overview-stat-top-airline", pink) }
    stats.monthly.maxByOrNull { it.flights }?.takeIf { it.flights > 0 }?.let {
        tiles += StatTileSpec(StatIcons.CalendarMonth, strings.text(UiTextWorld.OVERVIEW_STAT_BUSIEST_MONTH), strings.monthName(it.month), strings.text(UiTextWorld.OVERVIEW_STAT_FLIGHTS_COUNT, strings.integer(it.flights.toLong())), "overview-stat-busiest-month", blue)
    }
    // Rarest first: the first country with a known estimate is the rarest one the traveller has reached.
    CountryRarity.rarestFirst(stats.countries.filter { it.annualVisitors != null }, { it.annualVisitors }, { it.name }).firstOrNull()?.let { rarest ->
        val tier = CountryRarity.of(rarest.annualVisitors)
        tiles += StatTileSpec(
            StatIcons.Diamond, strings.text(UiTextWorld.OVERVIEW_STAT_RAREST), (rarest.flagEmoji ?: "") + " " + rarest.name,
            rarest.annualVisitors?.let { strings.text(UiTextWorld.OVERVIEW_RAREST_LEISURE_ESTIMATE, strings.integer(it)) },
            "overview-stat-rarest", tier?.accent() ?: gold, rarity = tier?.tier
        )
    }
    tiles
}

private fun OverviewFlightHighlightDto.route() = "$originIata → $destinationIata"

private fun OverviewFlightHighlightDto.caption(strings: UiStrings): String =
    strings.text(UiTextWorld.OVERVIEW_STATS_KM, strings.integer(distanceKm.roundToLong())) + (date?.let { " · " + strings.date(it) } ?: "")

@Composable
internal fun StatTile(
    spec: StatTileSpec,
    modifier: Modifier = Modifier,
    content: Modifier = Modifier,
    focused: Boolean = false,
    linked: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    val foregroundAccent = lerp(spec.accent, MaterialTheme.colorScheme.onSurface, 0.45f)
    Surface(shape = shape, color = Color.Transparent, border = BorderStroke(1.dp, if (focused) MaterialTheme.colorScheme.primary else spec.accent.copy(alpha = 0.25f)), modifier = modifier.testTag(spec.tag)) {
        // Everything is centred in the tile, so a short value such as "5" sits in the middle rather than in a corner.
        Column(
            content.fillMaxSize().background(Brush.linearGradient(listOf(spec.accent.copy(alpha = 0.18f), spec.accent.copy(alpha = 0.04f))))
                .padding(horizontal = 8.dp, vertical = 10.dp).heightIn(min = 84.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (linked) androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                    Modifier.align(Alignment.CenterEnd).size(16.dp), tint = foregroundAccent)
                Box(Modifier.size(30.dp).clip(CircleShape).background(spec.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    if (spec.rarity != null) RarityBadge(spec.rarity)
                    else androidx.compose.material3.Icon(spec.icon, contentDescription = null, tint = foregroundAccent, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(spec.value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(spec.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            spec.caption?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = foregroundAccent, textAlign = TextAlign.Center)
            }
        }
    }
}

internal fun airTime(strings: UiStrings, minutes: Long): String {
    if (minutes in 0L..59L) return strings.text(UiTextWorld.OVERVIEW_STATS_DURATION_M, strings.integer(minutes))
    val hours = minutes / 60
    return if (hours >= 48) strings.text(UiTextWorld.OVERVIEW_STATS_DURATION_DH, strings.integer(hours / 24), hours % 24)
    else strings.text(UiTextWorld.OVERVIEW_STATS_DURATION_HM, hours, minutes % 60)
}

internal fun honestStatisticValue(strings: UiStrings, coverage: StatisticsCoverage, value: String): String =
    when (coverage.state) {
        StatisticsCoverageState.COMPLETE -> value
        StatisticsCoverageState.PARTIAL -> strings.text(UiTextWorld.OVERVIEW_STATS_AT_LEAST, value)
        StatisticsCoverageState.UNKNOWN -> strings.text(UiTextWorld.OVERVIEW_STATS_UNKNOWN)
    }

internal fun honestDistanceValue(strings: UiStrings, kilometers: Double, coverage: StatisticsCoverage): String {
    val displayed = if (coverage.state == StatisticsCoverageState.PARTIAL) kotlin.math.floor(kilometers).toLong()
        else kilometers.roundToLong()
    return honestStatisticValue(strings, coverage, strings.text(UiTextWorld.OVERVIEW_STATS_KM, strings.integer(displayed)))
}

internal fun honestEarthCircuitsValue(strings: UiStrings, circuits: Double, coverage: StatisticsCoverage): String {
    val displayed = if (coverage.state == StatisticsCoverageState.PARTIAL) kotlin.math.floor(circuits * 100) / 100 else circuits
    return honestStatisticValue(strings, coverage,
        strings.text(UiTextWorld.OVERVIEW_STAT_TIMES_VALUE, strings.decimal(displayed, 2)))
}

internal fun averageAirTimeCaption(strings: UiStrings, minutes: Long, flights: Int, coverage: StatisticsCoverage): String? {
    if (flights <= 0 || minutes < 0) return null
    return when (coverage.state) {
        StatisticsCoverageState.UNKNOWN -> null
        StatisticsCoverageState.COMPLETE -> {
            // Older responses use COMPLETE's zero-count sentinel.
            if (coverage.knownInputs != 0 && coverage.knownInputs != flights) null
            else airTime(strings, minutes / flights)
        }
        StatisticsCoverageState.PARTIAL -> {
            // The total stays a lower bound elsewhere. This average describes only flights
            // with both times, not an invented zero-minute duration for untimed records.
            val known = coverage.knownInputs
            if (known <= 0 || known.toLong() + coverage.missingInputs.toLong() != flights.toLong()) null
            else strings.text(UiTextWorld.OVERVIEW_STAT_AVERAGE_TIMED, airTime(strings, minutes / known))
        }
    }
}

internal fun statisticMissingCaption(
    strings: UiStrings,
    coverage: StatisticsCoverage,
    missingKey: String
): String? = if (coverage.state == StatisticsCoverageState.PARTIAL) {
    strings.text(missingKey, strings.integer(coverage.missingInputs.toLong()))
} else null

internal fun honestPercentNumber(strings: UiStrings, percent: Double, coverage: StatisticsCoverage): String {
    val value = when {
        percent <= 0.0 -> strings.integer(0)
        // Do not round a partial lower bound upward or combine "at least" with "<1".
        coverage.state == StatisticsCoverageState.PARTIAL -> strings.decimal(kotlin.math.floor(percent * 10) / 10, 1)
        percent < 1.0 -> strings.text(UiTextWorld.OVERVIEW_STATS_PERCENT_BELOW_ONE)
        else -> strings.decimal(percent, 1)
    }
    return honestStatisticValue(strings, coverage, value)
}

internal fun honestPercentValue(strings: UiStrings, percent: Double, coverage: StatisticsCoverage): String =
    if (coverage.state == StatisticsCoverageState.UNKNOWN ||
        coverage.state == StatisticsCoverageState.PARTIAL && percent > 0.0 && percent < 0.1
    ) strings.text(UiTextWorld.OVERVIEW_STATS_UNKNOWN)
    else strings.text(UiTextWorld.OVERVIEW_STATS_PERCENT, honestPercentNumber(strings, percent, coverage))

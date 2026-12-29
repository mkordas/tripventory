package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.api.TravelAnalyticsYearDto

private fun TravelAnalyticsDto.kind(name: String) = kinds.firstOrNull { it.kind == name }

/** D8: a returning traveller sees their recorded state first. Always the lifetime figures, and it says so. */
internal fun overviewHeadline(strings: UiStrings, lifetime: TravelAnalyticsDto?, compact: Boolean): String? {
    val countries = lifetime?.kind("COUNTRY")?.inPeriod ?: return null
    val headline = strings.text(UiTextWorld.OVERVIEW_HEADLINE, strings.integer(countries.toLong()),
        strings.integer(lifetime.continents.inPeriod.toLong())).replace(": ", ":\u00a0")
    return if (compact) headline.replace(" · ", "\n") else headline
}

/** Countries in the period, with how many of them are new in the records. Unknown is never shown as zero. */
@Composable
internal fun OverviewPeriodHeadline(figures: TravelAnalyticsDto?, lifetime: Boolean, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val countries = figures?.kind("COUNTRY")
    Column(modifier.fillMaxWidth().testTag("overview-period-headline"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            if (countries == null) strings.text(UiTextWorld.OVERVIEW_STATS_UNKNOWN)
            else strings.text(UiTextWorld.OVERVIEW_PERIOD_COUNTRIES, strings.integer(countries.inPeriod.toLong())),
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        )
        if (countries != null) {
            val notes = buildList {
                if (!lifetime) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_NEW, strings.integer(countries.new.toLong())))
                if (countries.possible > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_POSSIBLE, strings.integer(countries.possible.toLong())))
            }
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private class PeriodTile(val icon: ImageVector, val accent: Color, val label: String, val value: String,
    val notes: List<String>, val tag: String)

/** D9 and D14: the five figures of the period on one surface, with the comparison and the records caveat below. */
@Composable
internal fun OverviewPeriodTiles(
    figures: TravelAnalyticsDto?,
    period: OverviewPeriod,
    periodName: String,
    lifetime: Boolean,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val unknown = strings.text(UiTextWorld.OVERVIEW_STATS_UNKNOWN)
    fun number(value: Int) = strings.integer(value.toLong())
    fun entity(kind: String, icon: ImageVector, accent: Color, key: String, tag: String): PeriodTile {
        val figure = figures?.kind(kind)
        val notes = figure?.let {
            buildList {
                if (!lifetime) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_NEW, number(it.new)))
                if (it.firstUnknown > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_FIRST_UNKNOWN, number(it.firstUnknown)))
                if (it.possible > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_POSSIBLE, number(it.possible)))
                if (lifetime && it.undatedOnly > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_UNDATED, number(it.undatedOnly)))
            }
        }.orEmpty()
        return PeriodTile(icon, accent, strings.text(key), figure?.let { number(it.inPeriod) } ?: unknown, notes, tag)
    }
    val flights = figures?.flights
    val flightNotes = flights?.let {
        buildList {
            if (it.dateOnly > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_DATE_ONLY, number(it.dateOnly)))
            if (it.monthOnly > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_MONTH_ONLY, number(it.monthOnly)))
            if (it.yearOnly > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_YEAR_ONLY, number(it.yearOnly)))
            if (it.possible > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_POSSIBLE, number(it.possible)))
            if (it.possibleDuplicates > 0) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_DUPLICATES, number(it.possibleDuplicates)))
        }
    }.orEmpty()
    val tiles = listOf(
        PeriodTile(TripventoryIcons.Flight, Color(0xFF6EA8FE), strings.text(UiTextWorld.OVERVIEW_STATS_FLIGHTS),
            flights?.let { number(it.count) } ?: unknown, flightNotes, "overview-stats-flights"),
        entity("AIRPORT", StatIcons.FlightLand, Color(0xFFFFB066), UiTextWorld.OVERVIEW_STATS_AIRPORTS, "overview-stats-airports"),
        entity("CITY", StatIcons.Place, Color(0xFF5FD0BC), UiTextWorld.OVERVIEW_PERIOD_CITIES, "overview-stats-cities"),
        entity("UNESCO", StatIcons.Public, Color(0xFFB9A4FF), UiTextWorld.OVERVIEW_PERIOD_UNESCO, "overview-stats-unesco"),
        entity("SIGHT", StatIcons.Diamond, Color(0xFFF58FBB), UiTextWorld.OVERVIEW_PERIOD_SIGHTS, "overview-stats-sights"),
    )
    Column(modifier.fillMaxWidth().testTag("overview-period-summary"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("overview-period-tiles")) {
            BoxWithConstraints(Modifier.padding(vertical = 4.dp)) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = when {
                    maxWidth < 280.dp * scale -> 1
                    maxWidth < 640.dp * scale -> 2
                    else -> 5
                }
                Column {
                    tiles.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { tile ->
                                // Every figure names its period to assistive technology.
                                val spoken = (listOf("${tile.label}, $periodName: ${tile.value}") + tile.notes).joinToString(". ")
                                Column(
                                    Modifier.weight(1f).heightIn(min = 104.dp).testTag(tile.tag).clearAndSetSemantics { contentDescription = spoken }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(tile.icon, contentDescription = null, tint = tile.accent, modifier = Modifier.size(18.dp))
                                        Text(tile.value, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.Bold)
                                    }
                                    Text(tile.label, style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    tile.notes.forEach {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (figures != null) OverviewPeriodComparison(figures, period)
    }
}

@Composable
private fun OverviewPeriodComparison(figures: TravelAnalyticsDto, period: OverviewPeriod) {
    val strings = LocalUiStrings.current
    val recordsStart = figures.recordsStart
    val lines = buildList {
        figures.comparison?.let { comparison ->
            if (comparison.noEarlierRecords) add(strings.text(UiTextWorld.OVERVIEW_PERIOD_NO_EARLIER))
            else {
                fun signed(value: Int) = (if (value > 0) "+" else "") + strings.integer(value.toLong())
                // A year to date compares the same dates of both years, and says which.
                val partialYear = period is OverviewPeriod.Year && comparison.from.to != "${period.year}-12-31"
                val earlier = when {
                    partialYear -> strings.text(UiTextWorld.OVERVIEW_PERIOD_SAME_DATES,
                        strings.date(comparison.from.from), strings.date(comparison.from.to), comparison.to.from.take(4))
                    period is OverviewPeriod.Month -> strings.text(UiTextWorld.OVERVIEW_PERIOD_VS,
                        "${strings.monthName(period.month)} ${period.year - 1}")
                    else -> strings.text(UiTextWorld.OVERVIEW_PERIOD_VS, comparison.to.from.take(4))
                }
                add(if (period is OverviewPeriod.Year && !partialYear) "${period.year} · $earlier" else earlier)
                val changes = strings.text(UiTextWorld.OVERVIEW_PERIOD_DELTAS, signed(comparison.countries), signed(comparison.newCountries),
                    signed(comparison.flights), signed(comparison.newAirports))
                // Pair related metrics and keep the signed number with its label even at large text sizes.
                changes.split(" · ").chunked(2).forEach { pair ->
                    add(pair.joinToString(" · ") { it.substringBeforeLast(' ') + "\u00a0" + it.substringAfterLast(' ') })
                }
                comparison.earlierRecordsStart?.let { add(strings.text(UiTextWorld.OVERVIEW_PERIOD_RECORDS_START, strings.date(it))) }
            }
            comparison.earlierFullYear?.let {
                add(strings.text(UiTextWorld.OVERVIEW_PERIOD_FULL_YEAR, it.year.toString(),
                    strings.integer(it.countries.toLong()), strings.integer(it.flights.toLong())))
            }
        }
        // "New" means new in what was recorded: say so when this period starts the records.
        val start = figures.period.from
        if (start != null && recordsStart != null && recordsStart >= start && recordsStart <= (figures.period.to ?: recordsStart)) {
            add(strings.text(UiTextWorld.OVERVIEW_PERIOD_RECORDS_START, strings.date(recordsStart)))
        }
    }.distinct()
    if (lines.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("overview-period-comparison")) {
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** All time only: one compact bar per year, the new countries highlighted. A bar selects its year. */
@Composable
internal fun OverviewByYear(years: List<TravelAnalyticsYearDto>, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (years.isEmpty()) return
    val strings = LocalUiStrings.current
    val most = years.maxOf { it.countries }.coerceAtLeast(1)
    Column(modifier.fillMaxWidth().testTag("overview-by-year"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(UiTextWorld.OVERVIEW_PERIOD_BY_YEAR), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), reverseScrolling = true),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            years.sortedBy { it.year }.forEach { year ->
                val spoken = strings.text(UiTextWorld.OVERVIEW_PERIOD_YEAR_BAR, year.year.toString(),
                    strings.integer(year.countries.toLong()), strings.integer(year.newCountries.toLong()),
                    strings.integer(year.flights.toLong()))
                Column(
                    Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onSelect(year.year) }
                        .testTag("overview-by-year-${year.year}").clearAndSetSemantics {
                            contentDescription = spoken
                        }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(strings.integer(year.countries.toLong()), style = MaterialTheme.typography.labelSmall)
                    Box(Modifier.height(56.dp).width(20.dp), contentAlignment = Alignment.BottomCenter) {
                        Column(Modifier.width(20.dp).clip(RoundedCornerShape(4.dp))) {
                            val newCount = year.newCountries.coerceIn(0, year.countries)
                            Box(Modifier.width(20.dp).height((52f * newCount / most).dp).background(MaterialTheme.colorScheme.primary))
                            Box(Modifier.width(20.dp).height((52f * (year.countries - newCount) / most).coerceAtLeast(2f).dp)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)))
                        }
                    }
                    Text(year.year.toString(), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

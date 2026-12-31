package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateRangeField
import io.tripventory.shared.deals.*

private fun Set<String>.toggle(value: String) = if (value in this) this - value else this + value

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DealCriteria(
    filter: DealFilter, rows: List<Deal>, history: DealHistory, change: (DealFilter) -> Unit,
) {
    val strings = LocalUiStrings.current
    StepDateRangeField(filter.startDate.orEmpty(), filter.endDate.orEmpty(), { start,end ->
        change(filter.copy(startDate=start.ifBlank { null },endDate=end.ifBlank { null },month=null))
    }, strings.text("deals.dates"), "deals-dates", allowFuture=true)
    Text(strings.text("deals.routes"),style=MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        if (history.countries != null) FilterChip(filter.newCountry, { change(filter.copy(newCountry=!filter.newCountry)) },
            { Text(strings.text("deals.newCountry")) })
        if (history.places != null) FilterChip(filter.newPlace, { change(filter.copy(newPlace=!filter.newPlace)) },
            { Text(strings.text("deals.newPlace")) })
        FilterChip(filter.connectionsOnly, { change(filter.copy(connectionsOnly=!filter.connectionsOnly,direct=false)) },
            { Text(strings.text("deals.connections")) })
        if (rows.any { it.island == true }) FilterChip(filter.islandsOnly, { change(filter.copy(islandsOnly=!filter.islandsOnly)) },
            { Text(strings.text("deals.islands")) })
        rows.mapNotNull { it.bagKg }.distinct().sorted().forEach { kg ->
            FilterChip(filter.bagKg == kg, { change(filter.copy(bagKg=kg.takeUnless { filter.bagKg == it })) },
                { Text("≥ $kg kg") })
        }
    }
    if (filter.segment != Segment.OW && rows.any { it.roundTrip }) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf(0 to 0,1 to 3,4 to 7,8 to 14,15 to 365).forEach { (low,high) ->
                val selected = filter.minNights == low && filter.maxNights == high
                FilterChip(selected, {
                    change(filter.copy(minNights=low.takeUnless { selected },maxNights=high.takeUnless { selected }))
                }, { Text(strings.text("deals.nights","$low–$high")) })
            }
        }
    }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        rows.flatMap { it.outbound + it.inbound }.map { it.carrier }.distinct().sorted().forEach { code ->
            FilterChip(code in filter.carriers,{ change(filter.copy(carriers=filter.carriers.toggle(code))) },{ Text(code) })
        }
        rows.mapNotNull { it.continent }.distinct().sorted().forEach { code ->
            FilterChip(code in filter.continents,{ change(filter.copy(continents=filter.continents.toggle(code))) },{ Text(code) })
        }
        rows.map { it.region }.distinct().sorted().forEach { region ->
            FilterChip(region in filter.regions,{ change(filter.copy(regions=filter.regions.toggle(region))) },
                { Text(region.replace('_',' ')) })
        }
    }
}

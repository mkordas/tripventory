package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.deals.*
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlin.time.Clock
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.DealsScreen(
    api: TravelDataApi, airports: AirportOfflineCatalogue,
    cache: io.tripventory.shared.offline.OfflineReadCache,
    outbox: io.tripventory.shared.offline.OfflineOutbox, ledger: LedgerFlights?,
    onOpenEntity: ((String) -> Unit)?, close: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var rows by remember { mutableStateOf<List<Deal>?>(null) }
    var filter by remember { mutableStateOf(DealFilter()) }
    var draft by remember { mutableStateOf<DealFilter?>(null) }
    var hidden by remember { mutableStateOf(listOf<String>()) }
    var compact by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = Clock.System.now()
        }
    }
    LaunchedEffect(api, attempt) {
        failure = false
        cancellableRunCatching {
            if (rows == null) api.getTravellerSettings()?.let {
                filter = filter.copy(
                    origins = it.homeAirportIatas.toSet().intersect(pilotOrigins),
                    wdc = it.wizzDiscountClub,
                )
            }
            while (true) {
                rows = api.flightDeals()
                now = Clock.System.now()
                delay(45000)
            }
        }.onFailure { failure = true }
    }
    val current = draft ?: filter
    val known by produceState<Set<String>?>(null, ledger, airports) {
        value = null
        if (ledger?.availability?.hasKnownTotal == true) {
            value = cancellableRunCatching {
                val catalogue = airports.all()
                val snapshot = io.tripventory.compose.loadAirportFactSnapshot(cache, outbox)
                if (!snapshot.complete || !io.tripventory.compose.hasCompleteRankingEndpoints(catalogue, snapshot.flights)) {
                    return@cancellableRunCatching null
                }
                val visited = io.tripventory.shared.offline.airports.VisitedAirports.ids(
                    catalogue, snapshot.flights, snapshot.visits
                )
                catalogue.filter { it.geoEntityId in visited }.map { it.iataCode }.toSet().ifEmpty { null }
            }.getOrNull()
        }
    }
    val history = DealHistory(airports = known, hidden = hidden.toSet())
    val visible = remember(rows, current, history, now) { current.select(rows.orEmpty(), now, history) }
    fun exit() {
        focus.clearFocus(force = true)
        if (draft != null) draft = null else close()
    }
    TextButton(onClick = ::exit) { Text(strings.text(if (draft == null) "entity.back" else "common.cancel")) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 1200.dp).weight(1f, fill = false).testTag("deals-results"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(strings.text("deals.title"), style = MaterialTheme.typography.headlineSmall)
            if (filter.origins.isEmpty()) Text(strings.text("deals.pilot"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (selection in listOf(setOf("KRK"), setOf("KTW"), pilotOrigins)) {
                    FilterChip(current.origins == selection, {
                        val changed = current.copy(origins = selection)
                        if (draft == null) filter = changed else draft = changed
                    }, { Text(selection.singleOrNull() ?: strings.text("deals.both")) })
                }
                FilterChip(current.wdc, {
                    val changed = current.copy(wdc = !current.wdc)
                    if (draft == null) filter = changed else draft = changed
                }, { Text("WDC") }, Modifier.testTag("deals-wdc"))
                if (draft == null) {
                    FilterChip(compact, { compact = !compact }, { Text(strings.text("deals.list")) })
                    TextButton({ draft = filter }, Modifier.testTag("deals-filter")) { Text(strings.text("explore.filters")) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (segment in Segment.entries.filterNot { it == Segment.SAVED }) {
                    FilterChip(current.segment == segment, {
                        val changed = current.copy(segment = segment)
                        if (draft == null) filter = changed else draft = changed
                    }, { Text(strings.text("deals." + segment.name.lowercase())) })
                }
            }
        }
        if (draft != null) {
            item {
                OutlinedTextField(current.budget?.div(100)?.toString().orEmpty(), { value ->
                    if (value.length <= 6 && value.all { it in '0'..'9' }) {
                        draft = current.copy(budget = value.toLongOrNull()?.times(100))
                    }
                }, label = { Text(strings.text("deals.budget")) }, singleLine = true)
                Slider((current.budget?.div(100) ?: 5000).coerceAtMost(5000).toFloat(),
                    { draft = current.copy(budget = it.toLong() * 100) }, valueRange = 0f..5000f,
                    modifier = Modifier.testTag("deals-budget"))
                if (known != null) FilterChip(current.newAirport, { draft = current.copy(newAirport = !current.newAirport) },
                    { Text(strings.text("deals.new")) })
                FilterChip(current.direct, { draft = current.copy(direct = !current.direct) },
                    { Text(strings.text("deals.direct")) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val months = current.copy(month = null).select(rows.orEmpty(), now, history)
                        .groupingBy { it.outbound.first().localStart.date.toString().take(7) }.eachCount()
                    months.keys.sorted().forEach { month ->
                        FilterChip(current.month == month, {
                            draft = current.copy(month = month.takeUnless { current.month == it })
                        }, { Text("$month · ${months[month]}") })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Order.entries.forEach { order ->
                        FilterChip(current.order == order, { draft = current.copy(order = order) },
                            { Text(strings.text(if (order == Order.MATCH) "deals.all" else "deals." + order.name.lowercase())) })
                    }
                }
                TextButton({ draft = DealFilter(wdc = filter.wdc) }) { Text(strings.text("flight.timeline.filter.clear")) }
            }
        } else {
            item {
                when {
                    failure -> {
                        Text(strings.text("deals.error"))
                        TextButton({ attempt++ }) { Text(strings.text("common.state.retry")) }
                    }
                    rows == null -> LinearProgressIndicator()
                    rows.isNullOrEmpty() -> Text(strings.text("deals.empty"), Modifier.testTag("deals-empty"))
                    visible.isEmpty() -> {
                        Text(strings.text("deals.none"))
                        TextButton({ filter = DealFilter(wdc = filter.wdc) }) { Text(strings.text("flight.timeline.filter.clear")) }
                    }
                }
                if (hidden.isNotEmpty()) TextButton({ hidden = hidden.dropLast(1) }) {
                    Text(strings.text("sightach.undo") + " · " + hidden.last())
                }
            }
            items(visible, key = { it.id }) { row ->
                DealCard(row, current.wdc, compact, known?.contains(row.destination) == false, airports, onOpenEntity) { hidden = hidden + row.destination }
            }
        }
    }
    if (draft != null) Button({
        filter = current
        exit()
    }, Modifier.fillMaxWidth().imePadding().navigationBarsPadding().testTag("deals-apply")) {
        Text(strings.text("deals.show", visible.size))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DealCard(
    row: Deal, wdc: Boolean, compact: Boolean, newAirport: Boolean, airports: AirportOfflineCatalogue,
    onOpenEntity: ((String) -> Unit)?, hide: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var expanded by remember(row.id) { mutableStateOf(false) }
    val destination by produceState<io.tripventory.shared.api.AirportSnapshotEntryDto?>(null, row.destination) {
        value = cancellableRunCatching { airports.search(row.destination).firstOrNull { it.iataCode == row.destination } }.getOrNull()
    }
    val price = row.price(wdc) ?: return
    fun money(p: Long) = "${p / 100}.${(p % 100).toString().padStart(2,'0')} PLN"
    Card(Modifier.fillMaxWidth().testTag("deal-" + row.id)) {
        Column(Modifier.padding(if (compact) 10.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (newAirport) Text(strings.text("deals.new"), color = MaterialTheme.colorScheme.primary)
            if (row.source == "DEMO") Text("DEMO", style = MaterialTheme.typography.labelMedium)
            if (!compact) Text(listOfNotNull(destination?.cityName, row.country).joinToString(" · "),
                style = MaterialTheme.typography.titleLarge)
            Text("${row.origin}  →  ${row.destination}", style = MaterialTheme.typography.titleMedium)
            Text(listOfNotNull(row.outbound.first().localStart.date, row.inbound.firstOrNull()?.localStart?.date).joinToString(" – ") { strings.date(it.toString()) })
            Text(money(price) + if (price == row.club && price != row.regular) " · WDC" else "",
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text(strings.text(if (row.roundTrip) "deals.rt" else "deals.ow") + " · " + strings.text("deals.budget"))
            Text((row.outbound + row.inbound).map { it.carrier }.distinct().joinToString() +
                " · " + strings.text("deals.stops", row.stops))
            if (expanded) {
                for (leg in row.outbound + row.inbound) {
                    Text("${leg.carrier} · ${leg.from} ${strings.dateTime(leg.localStart.toString())} → ${leg.to} ${strings.dateTime(leg.localEnd.toString())}")
                }
                row.regular?.let { Text(money(it)) }
                row.club?.let { Text("WDC · " + money(it)) }
                row.bagKg?.let { Text("$it kg") }
                Text("${row.source} · ${row.checked}", style = MaterialTheme.typography.bodySmall)
            }
            FlowRow {
                TextButton({ expanded = !expanded }) { Text(strings.text("deals.details")) }
                destination?.let { airport ->
                    if (onOpenEntity != null) TextButton({ onOpenEntity(airport.geoEntityId) }) { Text(airport.name) }
                }
                TextButton(hide) { Text(strings.text("deals.hide")) }
            }
        }
    }
}

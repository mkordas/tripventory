package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.OfflineMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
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
import kotlinx.datetime.daysUntil
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.tripventory.shared.explore.InkState
import androidx.compose.ui.platform.LocalUriHandler

internal val LocalDealsViewport = staticCompositionLocalOf<Modifier> { Modifier }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.DealsScreen(
    api: TravelDataApi, airports: AirportOfflineCatalogue,
    cache: io.tripventory.shared.offline.OfflineReadCache,
    outbox: io.tripventory.shared.offline.OfflineOutbox, ledger: LedgerFlights?,
    onOpenEntity: ((String) -> Unit)?,
    places: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?, store: ExploreStateStore?,
    onVisit: ((String) -> Unit)?, onFlights: (() -> Unit)?, afterChange: suspend () -> Unit, close: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var rows by remember { mutableStateOf<List<Deal>?>(null) }
    var filter by remember { mutableStateOf(DealFilter(origins=emptySet())) }
    var draft by remember { mutableStateOf<DealFilter?>(null) }
    var hidden by remember { mutableStateOf(listOf<String>()) }
    var compact by remember { mutableStateOf(false) }
    var prefs by remember { mutableStateOf<DealPreferences?>(null) }
    var saveError by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var fx by remember { mutableStateOf(DealFx.PLN) }
    var alerts by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snapshot = store?.snapshot?.collectAsState()?.value
    val language = strings.language.code
    val countries by produceState<Map<String,io.tripventory.shared.api.CountryItemDto>>(emptyMap(),api) {
        value = cancellableRunCatching { api.countriesProgress().countries.mapNotNull { country ->
            country.isoAlpha2?.let { it to country }
        }.toMap() }.getOrDefault(emptyMap())
    }
    val catalogue by produceState<io.tripventory.shared.explore.ExploreCatalogue?>(null,places,language) {
        value = cancellableRunCatching { places?.exploreCatalogue(language) }.getOrNull()
    }
    val airportMap by produceState<Map<String,io.tripventory.shared.api.AirportSnapshotEntryDto>>(emptyMap(),airports) {
        value = cancellableRunCatching { airports.all().filter { it.lifecycleStatus == "ACTIVE" }
            .associateBy { it.iataCode } }.getOrDefault(emptyMap())
    }
    fun save(retry: Boolean = false) {
        val prior = prefs ?: return
        val target = prior.copy(filter=filter,compact=compact,hidden=hidden,alerts=alerts)
        if (target == prior || saving) return
        saving = true
        scope.launch {
            cancellableRunCatching {
                val remote = if (retry) api.getTravellerSettings()?.dealPreferences else null
                if (remote != null && remote.version != prior.version) {
                    // A concurrent edit wins. Reload instead of overwriting newer hidden destinations.
                    filter = remote.filter ?: DealFilter()
                    draft = null
                    hidden = remote.hidden
                    compact = remote.compact
                    alerts = remote.alerts
                    remote
                } else api.saveDeals(target)
            }.onSuccess {
                prefs = it
                saveError = false
            }.onFailure { saveError = true }
            saving = false
        }
    }
    var failure by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = rememberMotionAppLifecycle().current
    val offline by OfflineMode.disconnected.collectAsState()
    var status by remember { mutableStateOf("WAITING") }
    var requestedCurrency by remember { mutableStateOf("PLN") }
    LaunchedEffect(lifecycle.inForeground) {
        if (!lifecycle.inForeground) return@LaunchedEffect
        while (true) {
            delay(1000)
            now = Clock.System.now()
        }
    }
    LaunchedEffect(api, attempt, offline, lifecycle.inForeground) {
        if (!lifecycle.inForeground || offline) return@LaunchedEffect
        var backoff = 2000L
        while (true) {
          cancellableRunCatching {
            if (prefs == null) api.getTravellerSettings()?.let {
                val saved = it.dealPreferences
                hidden = saved.hidden
                compact = saved.compact
                alerts = saved.alerts
                val currency = it.referenceCurrency
                requestedCurrency = currency
                if (currency != "PLN") {
                    val rates = cancellableRunCatching { api.fxRates("PLN", setOf(currency)) }.getOrNull()
                    val rate = rates?.takeUnless { r -> r.stale || r.offlineFallback }?.rows?.firstOrNull { r ->
                        r.quote == currency && r.base == "PLN"
                    }
                    if (rate != null) fx = DealFx.from(currency,rate.rate.toString()) ?: DealFx.PLN
                }
                filter = saved.filter ?: filter.copy(
                    origins = it.homeAirportIatas.toSet().intersect(pilotOrigins),
                    wdc = it.wizzDiscountClub,
                )
                prefs = saved.copy(filter = filter)
            }
            val first = api.dealPage()
            val all = first.rows.toMutableList()
            var cursor = first.next
            while (cursor != null) {
                val last = cursor
                val page = api.dealPage(last)
                check(page.next?.let { it > last } != false)
                all.addAll(page.rows)
                cursor = page.next
            }
            status = first.status
            rows = all
            now = Clock.System.now()
          }.onSuccess {
              failure = false
              backoff = 2000L
          }.onFailure { failure = true }
          delay(if (failure) backoff else 45000L)
          if (failure) backoff = (backoff * 2).coerceAtMost(60000L)
        }
    }
    val current = (draft ?: filter).atRate(fx)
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
    val suggestions = remember(rows,airportMap,catalogue,countries,snapshot,hidden) {
        rows.orEmpty().map { it.localSuggestion(airportMap,catalogue,countries,snapshot,hidden) }
    }
    val history = remember(known,hidden,snapshot,countries,suggestions) {
        val ids = suggestions.mapNotNull { it.placeId }
        val state = snapshot?.state
        DealHistory(airports = known, hidden = hidden.toSet(),
            countries = countries.filterValues { it.visited }.keys.ifEmpty { null },
            places = if (state == null || state.isPartial || snapshot?.isStale != false || (state.footprintBeenIds.isEmpty() && state.evidencesByPlace.isEmpty())) null else
                ids.filter { state.inkStateOf(it) in setOf(InkState.INKED, InkState.GO_AGAIN) }.toSet(),
            wanted = ids.filter { state?.inkStateOf(it) in setOf(InkState.WANT, InkState.GO_AGAIN) }.toSet())
    }
    LaunchedEffect(filter,compact,hidden,alerts,prefs,saving) {
        if (prefs != null && !saving && !saveError) save()
    }
    val activeCount = with(current) {
        listOf(origins.isNotEmpty() && origins != pilotOrigins, budget != null, segment != Segment.ALL, direct || connectionsOnly,
            bagKg != null, month != null, carriers.isNotEmpty(), regions.isNotEmpty(), newCountry,
            newAirport, newPlace, minNights != null || maxNights != null, islandsOnly, continents.isNotEmpty(),
            startDate != null || endDate != null).count { it }
    }
    val visible = remember(suggestions, current, history, now) { current.select(suggestions, now, history) }
    fun exit() {
        focus.clearFocus(force = true)
        if (draft != null) draft = null else close()
    }
    if (saveError) TextButton({ saveError = false; save(retry = true) }) { Text(strings.text("deals.saveError")) }
    val results = rememberLazyListState()
    val filters = rememberLazyListState()
    LaunchedEffect(filter) { results.scrollToItem(0) }
    val panel = if (draft == null) Modifier.fillMaxWidth() else Modifier.widthIn(max = 620.dp).fillMaxWidth()
    Row(panel,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick=::exit,enabled=!saving,modifier=Modifier.weight(1f,fill=false)) {
            Text(strings.text(if (draft == null) "entity.back" else "common.cancel"))
        }
        Spacer(Modifier.weight(0.1f))
        if (current.origins.isNotEmpty()) {
            val lastCheck = visible.maxByOrNull { kotlin.time.Instant.parse(it.checked) }?.checked
            Text(current.origins.sorted().joinToString(" / ") + " · " + visible.size +
                (lastCheck?.let { " · " + it.substringAfter('T').take(5) + " UTC" } ?: ""),
                style=MaterialTheme.typography.labelLarge)
        }
    }
    BoxWithConstraints(panel.weight(1f)) {
        val columns = if (maxWidth >= 800.dp && !compact) 2 else 1
        LazyColumn(Modifier.fillMaxWidth().testTag("deals-results"),
            state=if (draft == null) results else filters,
            contentPadding=PaddingValues(bottom=32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(strings.text(if (draft==null) "deals.title" else "explore.filters"), style = MaterialTheme.typography.headlineSmall)
            visible.maxByOrNull { kotlin.time.Instant.parse(it.checked) }?.let {
                Text(strings.text("live.odyssey.updated", strings.dateTime(it.checked) + " UTC"),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (current.budgetCurrency != null && current.budgetCurrency != fx.currency) {
                Text("${current.budgetMajor} ${current.budgetCurrency} · " + strings.text("deals.error"))
            }
            if (draft != null) Text(strings.text("deals.depart"),style=MaterialTheme.typography.labelLarge)
            if (current.origins.isEmpty()) Text(strings.text("deals.pilot"), Modifier.testTag("deals-no-origin"))
            if (offline) Text(strings.text("common.state.offline"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (selection in listOf(setOf("KRK"), setOf("KTW"), pilotOrigins)) {
                    FilterChip(current.origins == selection, {
                        val changed = current.copy(origins = selection)
                        if (draft == null) filter = changed else draft = changed
                    }, { Text(selection.singleOrNull() ?: strings.text("deals.both")) }, Modifier.testTag("deals-origin-" + (selection.singleOrNull() ?: "BOTH")))
                }
                FilterChip(current.wdc, {
                    val changed = current.copy(wdc = !current.wdc)
                    if (draft == null) filter = changed else draft = changed
                }, { Text("WDC") }, Modifier.testTag("deals-wdc"))
                if (draft == null) {
                    FilterChip(compact, { compact = !compact }, { Text(strings.text("deals.list")) })
                    TextButton({ scope.launch { filters.scrollToItem(0) }; draft = filter }, Modifier.testTag("deals-filter")) { Text(strings.text("explore.filters") + " ($activeCount)") }
                }
            }
            if (draft != null) Text(strings.text("deals.trip"),style=MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (segment in Segment.entries) {
                    FilterChip(current.segment == segment, {
                        val changed = current.copy(segment = segment, minNights = if (segment == Segment.OW) null else current.minNights, maxNights = if (segment == Segment.OW) null else current.maxNights)
                        if (draft == null) filter = changed else draft = changed
                    }, { Text(strings.text("deals." + segment.name.lowercase())) })
                }
            }
        }
        if (draft != null) {
            item {
                var amount by remember(fx, current.budget == null) {
                    mutableStateOf(current.budgetMajor?.takeIf { fx.currency == current.budgetCurrency }?.toString()
                        ?: current.budget?.let { fx.format(it,false).substringBefore('.') .substringBefore(' ') }.orEmpty())
                }
                Text(strings.text("deals.cap"),style=MaterialTheme.typography.titleMedium)
                if (requestedCurrency != "PLN") Text(if (fx.currency=="PLN") strings.text("deals.fxMissing")
                    else "1 PLN ≈ " + fx.format(100,language!="en"))
                OutlinedTextField(amount, { value ->
                    if (value.length <= 6 && value.all { it in '0'..'9' }) {
                        amount = value
                        draft = current.withBudget(value.toLongOrNull(), fx)
                    }
                }, placeholder={ Text(strings.text("deals.noLimit")) },
                    label = { Text(strings.text("deals.budget").replace("PLN", fx.currency)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (current.budget == null) Text(strings.text("deals.noLimit"))
                Slider((amount.toFloatOrNull() ?: 5000f).coerceAtMost(5000f),
                    { amount = it.toInt().toString(); draft = current.withBudget(it.toLong(), fx) }, valueRange = 0f..5000f,
                    modifier = Modifier.padding(horizontal = 8.dp).testTag("deals-budget"))
                DealCriteria(current,suggestions,history) { draft = it }
                if (known != null) FilterChip(current.newAirport, { draft = current.copy(newAirport = !current.newAirport) },
                    { Text(strings.text("deals.new")) })
                FilterChip(current.direct, { draft = current.copy(direct = !current.direct,connectionsOnly=false) },
                    { Text(strings.text("deals.direct")) })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val months = current.copy(month = null).select(suggestions, now, history)
                        .groupingBy { it.outbound.first().localStart.date.toString().take(7) }.eachCount()
                    months.keys.sorted().forEach { month ->
                        FilterChip(current.month == month, {
                            draft = current.copy(month = month.takeUnless { current.month == it })
                        }, { Text("$month · ${months[month]}") })
                    }
                }
                Text(strings.text("explore.sort"),style=MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Order.entries.forEach { order ->
                        FilterChip(current.order == order, { draft = current.copy(order = order) },
                            { Text(strings.text(if (order == Order.MATCH) "deals.match" else "deals." + order.name.lowercase())) })
                    }
                }

            }
        } else {
            item {
                when {
                    failure -> {
                        Text(strings.text("deals.error"))
                        TextButton({ attempt++ }) { Text(strings.text("common.state.retry")) }
                    }
                    rows == null && !offline -> LinearProgressIndicator()
                    current.origins.isEmpty() || offline -> Unit
                    rows.isNullOrEmpty() -> {
                        Text(strings.text(when (status) {
                            "PAUSED" -> "deals.pausedFeed"
                            "OBSERVING" -> "deals.observe"
                            "NO_MATCH" -> "deals.noMatch"
                            "EXPIRED" -> "deals.expiredFeed"
                            else -> "deals.wait"
                        }), Modifier.testTag("deals-empty"))
                        TextButton({ attempt++ }) { Text(strings.text("common.state.retry")) }
                    }
                    rows.orEmpty().none { it.eligible(now) } -> Text(strings.text("deals.expiredFeed"))
                    visible.isEmpty() -> {
                        Text(strings.text("deals.none"))
                        TextButton({ filter = DealFilter(wdc = filter.wdc) }) { Text(strings.text("flight.timeline.filter.clear")) }
                    }
                }
                if (hidden.isNotEmpty()) FlowRow {
                    hidden.forEach { id ->
                        TextButton({ hidden = hidden - id }, Modifier.testTag("deal-undo-" + id)) { Text(strings.text("sightach.undo") + " · " + id.take(8)) }
                    }
                }

            }
            items(visible.chunked(columns), key = { it.first().id }) { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { row ->
                        key(row.id) {
                            Box(Modifier.weight(1f)) {
                                DealCard(row, current.wdc, compact, history, airports, onOpenEntity,
                                    store, onVisit, onFlights, afterChange, fx) {
                                    hidden = (hidden + it).distinct().takeLast(500)
                                }
                            }
                        }
                    }
                    if (group.size < columns) Spacer(Modifier.weight(1f))
                }
            }
            if (rows.orEmpty().any { it.source in setOf("DEMO","TEST") }) item {
                FilterChip(alerts, { alerts = !alerts }, { Text(strings.text("deals.alerts")) },
                    enabled = prefs != null && !offline)
            }
        }
        }
    }
    if (draft != null) Row(panel.imePadding().navigationBarsPadding(),
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        TextButton({ draft = DealFilter(wdc = filter.wdc); scope.launch { filters.scrollToItem(0) } },
            Modifier.weight(1f).testTag("deals-clear")) { Text(strings.text("flight.timeline.filter.clear")) }
        Button({
            filter = current
            scope.launch { results.scrollToItem(0) }
            exit()
        }, Modifier.weight(1.5f).testTag("deals-apply"), enabled=current.origins.isNotEmpty()) {
            Text(strings.text("deals.show", visible.size))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DealCard(
    row: Deal, wdc: Boolean, compact: Boolean, history: DealHistory, airports: AirportOfflineCatalogue,
    onOpenEntity: ((String) -> Unit)?, store: ExploreStateStore?, onVisit: ((String) -> Unit)?,
    onFlights: (() -> Unit)?, afterChange: suspend () -> Unit, fx: DealFx, hide: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    var expanded by remember(row.id) { mutableStateOf(false) }
    val destination by produceState<io.tripventory.shared.api.AirportSnapshotEntryDto?>(null, row.destination) {
        value = cancellableRunCatching { airports.search(row.destination).firstOrNull { it.iataCode == row.destination } }.getOrNull()
    }
    val price = row.price(wdc) ?: return
    fun money(p: Long) = fx.format(p,strings.language.code != "en")
    val uri = LocalUriHandler.current
    val place = row.placeId
    val name = row.placeName
    val newAirport = history.airports?.contains(row.destination) == false
    Card(Modifier.fillMaxWidth().testTag("deal-" + row.id)) {
        Column(Modifier.padding(if (compact) 10.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val reason = when {
                place in history.wanted -> "explore.state_want"
                history.countries?.contains(row.country) == false -> "deals.newCountry"
                place != null && history.places?.contains(place) == false -> "deals.newPlace"
                newAirport -> "deals.new"
                else -> null
            }
            if (reason != null) Text(strings.text(reason), color = MaterialTheme.colorScheme.primary)
            if (place != null && name != null) {
                if (!compact || expanded) ApprovedPlacePhotoFallback(place,name)
                TextButton({ onOpenEntity?.invoke(place) }) { Text(name,style=MaterialTheme.typography.titleMedium) }
                row.onwardKm?.let { Text(strings.text("deals.onward", it)) }
            }
            if (row.source in setOf("DEMO","TEST")) Text(row.source, style = MaterialTheme.typography.labelMedium)
            if (!compact) Text(listOfNotNull(destination?.cityName ?: row.destinationCity, row.country).joinToString(" · "),
                style = MaterialTheme.typography.titleLarge)
            val routeLabel = strings.text("deals.route",row.origin,row.destination)
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = routeLabel },
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.origin, style = MaterialTheme.typography.titleMedium)
                Icon(io.tripventory.compose.StatIcons.FlightTakeoff, null, Modifier.size(18.dp))
                Text(row.destination, style = MaterialTheme.typography.titleMedium)
            }
            Text(listOfNotNull(row.outbound.first().localStart.date, row.inbound.firstOrNull()?.localStart?.date).joinToString(" – ") { strings.date(it.toString()) })
            Text(money(price) + if (price == row.club && price != row.regular) " · WDC" else "",
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            Text(strings.text(if (row.roundTrip) "deals.rt" else "deals.ow") + " · " + strings.text("deals.budget").replace("PLN",fx.currency))
            Text((row.outbound + row.inbound).map { it.carrier }.distinct().joinToString() +
                " · " + strings.text("deals.stops", row.stops))
            if (expanded) {
                Text(strings.text("deals.noSample"),style=MaterialTheme.typography.bodySmall,
                    modifier=Modifier.testTag("deal-expanded-" + row.id))
                for (leg in row.outbound + row.inbound) {
                    Text("${leg.carrier} · ${leg.from} ${strings.dateTime(leg.localStart.toString())} – ${leg.to} ${strings.dateTime(leg.localEnd.toString())}")
                }
                Text(strings.text("flightd.duration", (row.outbound.last().end - row.outbound.first().start).toString()))
                row.inbound.firstOrNull()?.let { back ->
                    val arrival = row.outbound.last()
                    Text(strings.text("deals.nights", arrival.localEnd.date.daysUntil(back.localStart.date)) +
                        " · ${row.destination} · ${back.start - arrival.end}")
                    Text(strings.text("flightd.duration", (row.inbound.last().end - back.start).toString()))
                }
                row.regular?.let { Text(money(it)) }
                row.club?.let { Text("WDC · " + money(it)) }
                row.bagKg?.let { Text("$it kg") }
                if (wdc) row.savings?.let { Text(strings.text("deals.saving",money(it))) }
                if (fx.currency != "PLN") Text(DealFx.PLN.format(price,strings.language.code != "en"))
                Text("${row.source} · ${strings.dateTime(row.checked)} UTC", style = MaterialTheme.typography.bodySmall)
                if (place != null && name != null && store != null && onVisit != null) {
                    EntityWantActions(store,place,name,{ onVisit(place) },afterChange,history.places?.contains(place) == true)
                }
                if (onFlights != null) TextButton(onFlights) { Text(strings.text("flight.timeline.title")) }
                val offline by OfflineMode.disconnected.collectAsState()
                val link = row.bookingUrl?.takeUnless { offline }
                if (link != null && Regex("https://(www[.]ryanair[.]com|www[.]kayak[.]pl|wizzair[.]com|r[.]pl)/[a-zA-Z0-9/_-]{0,300}").matches(link)) {
                    TextButton({ if (row.eligible(Clock.System.now())) uri.openUri(link) }) { Text(strings.text(if (row.genericLink) "deals.engine" else "deals.source")) }
                }
                TextButton({ hide(row.country) }) { Text(strings.text("deals.hideCountry")) }
                if (place != null) TextButton({ hide(place) }) { Text(strings.text("deals.hidePlace")) }
            }
            FlowRow {
                TextButton({ expanded = !expanded }, Modifier.testTag("deal-details-" + row.id)) { Text(strings.text("deals.details")) }
                destination?.let { airport ->
                    if (onOpenEntity != null) TextButton({ onOpenEntity(airport.geoEntityId) }) { Text(airport.name) }
                }
                TextButton({ hide(row.destination) }, Modifier.testTag("deal-hide-" + row.id)) { Text(strings.text("deals.hide")) }
            }
        }
    }
}

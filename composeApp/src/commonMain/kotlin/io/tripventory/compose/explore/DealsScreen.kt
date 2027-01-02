package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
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
import kotlinx.datetime.*
import kotlin.time.Instant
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
    var bookmarks by remember { mutableStateOf(emptySet<String>()) }
    var availability by remember { mutableStateOf<Availability?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf(false) }
    var home by remember { mutableStateOf(io.tripventory.compose.platformTimeZoneId()) }
    var calendar by remember(api) { mutableStateOf(CalendarStatus()) }
    var calendarEpoch by remember(api) { mutableStateOf(0) }
    var calendarEnabled by remember(api) { mutableStateOf(false) }
    var calendarFailed by remember(api) { mutableStateOf(true) }
    var reveal by remember { mutableStateOf(false) }
    var limits by remember { mutableStateOf(emptyMap<String,Limit>()) }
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
        val target = prior.copy(saved=bookmarks,availability=availability,calendarDismissed=dismissed,filter=filter,compact=compact,hidden=hidden,alerts=alerts)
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
                bookmarks = remote.saved
                availability = remote.availability
                dismissed = remote.calendarDismissed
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
    LaunchedEffect(lifecycle.inForeground,rows,calendar) {
        if (!lifecycle.inForeground) return@LaunchedEffect
        while (true) {
            now = Clock.System.now()
            val fareBoundary = rows.orEmpty().asSequence().filter { it.eligible(now) }
                .map { minOf(it.outbound.first().start,Instant.parse(it.expires)) }.minOrNull()
            val syncBoundary = calendar.checked?.let { Instant.parse(it) + kotlin.time.Duration.parse("1h") }
            val next = listOfNotNull(fareBoundary,syncBoundary).filter { it>now }.minOrNull() ?: break
            delay((next - now).inWholeMilliseconds.coerceAtLeast(1))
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
                bookmarks = saved.saved
                availability = saved.availability
                dismissed = saved.calendarDismissed
                home = it.homeTimeZoneId ?: home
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
            calendarEnabled = first.calendarEnabled
            // The status route is owner-scoped and remains available while OAuth
            // is disabled. A new session must not mistake a retained selection for
            // an empty calendar; an unavailable status also means dates unconfirmed.
            val epoch=calendarEpoch
            cancellableRunCatching { api.calendarStatus() }.onSuccess {
                if (epoch==calendarEpoch) {
                    calendar=it
                    calendarFailed=false
                }
            }.onFailure { if (epoch==calendarEpoch) calendarFailed=true }
            limits = first.limits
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
                catalogue.filter { it.geoEntityId in visited }.map { it.iataCode }.toSet()
            }.getOrNull()
        }
    }
    val suggestions = remember(rows,airportMap,catalogue,countries,snapshot,hidden) {
        rows.orEmpty().map { it.localSuggestion(airportMap,catalogue,countries,snapshot,hidden) }
    }
    val history = remember(known,hidden,snapshot,countries,suggestions,bookmarks) {
        val ids = suggestions.mapNotNull { it.placeId }
        val state = snapshot?.state
        DealHistory(saved=bookmarks, airports = known, hidden = hidden.toSet(),
            countries = countries.takeIf { it.isNotEmpty() }?.filterValues { it.visited }?.keys,
            places = if (state == null || state.isPartial || snapshot?.isStale != false) null else
                ids.filter { state.inkStateOf(it) in setOf(InkState.INKED, InkState.GO_AGAIN) }.toSet(),
            wanted = ids.filter { state?.inkStateOf(it) in setOf(InkState.WANT, InkState.GO_AGAIN) }.toSet())
    }
    LaunchedEffect(filter,compact,hidden,alerts,prefs,saving,bookmarks,availability,dismissed) {
        if (prefs != null && !saving && !saveError) save()
    }
    val activeCount = with(current) {
        listOf(origins.isNotEmpty() && origins != pilotOrigins, budget != null, segment != Segment.ALL, direct || connectionsOnly,
            bagKg != null, month != null, carriers.isNotEmpty(), regions.isNotEmpty(), newCountry,
            newAirport, newPlace, minNights != null || maxNights != null, islandsOnly, continents.isNotEmpty(),
            startDate != null || endDate != null,wholeTrip,leave!=Leave.ANY,charterOnly,savedOnly).count { it }
    }
    val holidays = workHolidays(availability?.schedule?.market)
    val stale = calendarFailed || !calendar.current(now) || (!calendarEnabled || offline) && calendar.selected
    val index = remember(suggestions,availability,current.wholeTrip,holidays,calendar,stale) {
        if (availability != null || current.wholeTrip || calendar.selected || stale)
            availabilityFor(suggestions,availability ?: Availability(),holidays,calendar.copy(selected=calendar.selected || stale,fresh=!stale),now) else null
    }
    val matching = remember(suggestions, current, history, now, index, limits, availability) {
        if (availability != null && index == null) emptyList()
        else current.select(suggestions, now, history,index,limits)
    }
    val conflicts = remember(index,matching,current,history,suggestions,now) {
        if (index==null) emptyList() else current.copy(leave=Leave.ANY,wholeTrip=false)
            .select(suggestions,now,history,limits=limits).filter { index.evaluate(it)?.blocked==true }
    }
    val windows = remember(matching,index,now,offline) {
        if (offline) emptyList() else index?.windows(matching,now).orEmpty()
    }
    var selectedGap by remember(filter,availability) { mutableStateOf<Busy?>(null) }
    val selectedWindow = windows.firstOrNull { it.gap == selectedGap }
    val visible = when {
        draft != null -> matching
        selectedWindow != null -> matching.filter { it.id in selectedWindow.ids }
        reveal -> matching + conflicts
        else -> matching
    }
    fun exit() {
        focus.clearFocus(force = true)
        when {
            editing -> editing=false
            draft != null -> draft=null
            selectedWindow != null -> selectedGap=null
            else -> close()
        }
    }
    if (saveError) TextButton({ saveError = false; save(retry = true) }) { Text(strings.text("deals.saveError")) }
    val results = rememberLazyListState()
    val filters = rememberLazyListState()
    LaunchedEffect(filter,selectedGap) { results.scrollToItem(0) }
    val panel = if (draft == null) Modifier.fillMaxWidth() else Modifier.widthIn(max = 620.dp).fillMaxWidth()
    Row(panel,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick=::exit,enabled=!saving,contentPadding=PaddingValues(horizontal=2.dp),modifier=Modifier.weight(1.25f,fill=false)) {
            Text(strings.text(if (draft == null) "entity.back" else "common.cancel"))
        }
        Text(strings.text("deals.title"),style=MaterialTheme.typography.titleSmall,modifier=Modifier.weight(1f,fill=false))
        Spacer(Modifier.weight(0.1f))
        if (current.origins.isNotEmpty()) {
            val lastCheck = visible.maxByOrNull { kotlin.time.Instant.parse(it.checked) }?.checked
            TextButton({ scope.launch { filters.scrollToItem(0) }; draft = filter },
                enabled=draft == null, modifier=Modifier.testTag("deals-airports")) {
            Text(current.origins.sorted().joinToString(" + ") + " · " + visible.size +
                (lastCheck?.let { " · " + Instant.parse(it).toLocalDateTime(TimeZone.currentSystemDefault()).time.toString().take(5) } ?: ""),
                style=MaterialTheme.typography.labelLarge)
            }
        }
    }
    BoxWithConstraints(panel.weight(1f)) {
        val columns = if (maxWidth >= 800.dp && !compact) 2 else 1
        LazyColumn(Modifier.fillMaxWidth().testTag("deals-results"),
            state=if (draft == null) results else filters,
            contentPadding=PaddingValues(bottom=32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            if (draft != null) Text(strings.text("explore.filters"), style = MaterialTheme.typography.headlineSmall)
            if (current.budgetCurrency != null && current.budgetCurrency != fx.currency) {
                Text("${current.budgetMajor} ${current.budgetCurrency} · " + strings.text("deals.error"))
            }
            if (draft != null) Text(strings.text("deals.depart"),style=MaterialTheme.typography.labelLarge)
            if (current.origins.isEmpty()) Text(strings.text("deals.pilot"), Modifier.testTag("deals-no-origin"))
            if (offline) Text(strings.text("common.state.offline"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (draft != null || current.origins.isEmpty()) for (selection in listOf(setOf("KRK"), setOf("KTW"), pilotOrigins)) {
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
            if (draft==null && prefs!=null && (current.origins.isNotEmpty() || editing)) {
                if (editing) AvailabilityEditor(availability,home,{ editing=false }) {
                    availability=it
                    editing=false
                } else if ((!dismissed && availability==null) || calendar.connected || notice) {
                    FlowRow {
                        TextButton({ notice=!notice },Modifier.testTag("deals-google"),contentPadding=PaddingValues(horizontal=2.dp)) { Text(strings.text("deals.time.google")) }
                        TextButton({ editing=true },Modifier.testTag("deals-manual"),contentPadding=PaddingValues(horizontal=2.dp)) { Text(strings.text("deals.time.manual")) }
                        if (!calendar.connected) TextButton({ dismissed=true; notice=false },contentPadding=PaddingValues(horizontal=2.dp)) { Text(strings.text("story.review.skip")) }
                    }
                    if (notice && calendarEnabled) CalendarConsent(api,calendar) { calendarEpoch++; calendar=it; calendarFailed=false; now=Clock.System.now() }
                    else if (notice && calendar.connected) {
                        if (!stale) Text(strings.text("deals.time.stale"),style=MaterialTheme.typography.bodySmall)
                        TextButton({
                            scope.launch {
                                cancellableRunCatching { api.calendarDisconnect() }.onSuccess {
                                    calendarEpoch++; calendar=CalendarStatus(); calendarFailed=false
                                    now=Clock.System.now()
                                }.onFailure { calendarFailed=true }
                            }
                        }) { Text(strings.text("deals.time.disconnect")) }
                    } else if (!calendar.connected || notice) Text(strings.text(if (notice) "deals.time.unavailable" else "deals.time.promise"),
                        style=MaterialTheme.typography.bodySmall)
                } else if (availability!=null) TextButton({ editing=true }) {
                    Text(strings.text("deals.time.work")+" · "+availability?.rules.orEmpty().size)
                }
            }
            if (draft != null) Text(strings.text("deals.trip"),style=MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (draft != null) for (segment in Segment.entries.filterNot { it in setOf(Segment.CHARTER,Segment.SAVED) }) {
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
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    FilterChip(current.savedOnly || current.segment==Segment.SAVED,{
                        draft=current.copy(savedOnly=!current.savedOnly && current.segment!=Segment.SAVED,
                            segment=if (current.segment==Segment.SAVED) Segment.ALL else current.segment)
                    },{ Text(strings.text("deals.saved")) })
                    FilterChip(current.charterOnly || current.segment==Segment.CHARTER,{
                        draft=current.copy(charterOnly=!current.charterOnly && current.segment!=Segment.CHARTER,
                            segment=if (current.segment==Segment.CHARTER) Segment.ALL else current.segment)
                    },{ Text(strings.text("deals.charter")) })
                    if (availability?.schedule!=null || current.leave!=Leave.ANY)
                        for (choice in Leave.entries.drop(1)) FilterChip(choice==current.leave,{
                            draft=current.copy(leave=if (choice==current.leave) Leave.ANY else choice)
                        },{ Text(strings.text("deals.time."+choice.name.lowercase())) })
                    FilterChip(current.wholeTrip,{ draft=current.copy(wholeTrip=!current.wholeTrip) },
                        { Text(strings.text("deals.time.whole")) })
                }
                TextButton({ draft=null; notice=true; dismissed=false }) { Text(strings.text("deals.time.google")) }
                TextButton({ draft=null; editing=true }) { Text(strings.text("deals.time.work")) }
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
                    val months = current.copy(month = null).select(suggestions, now, history,index,limits)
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
                        if (status!="PAUSED") TextButton({ attempt++ }) { Text(strings.text("common.state.retry")) }
                    }
                    rows.orEmpty().none { it.eligible(now) } -> Text(strings.text("deals.expiredFeed"))
                    visible.isEmpty() -> {
                        Text(strings.text("deals.none"))
                        TextButton({ filter = DealFilter(origins=filter.origins,wdc = filter.wdc) }) { Text(strings.text("flight.timeline.filter.clear")) }
                    }
                }
                if (stale) Text(strings.text("deals.time.stale"))
                if (!editing && !stale && (availability?.rules?.isNotEmpty()==true ||
                        availability?.schedule != null || calendar.selected)) {
                    DealWindows(windows,selectedWindow) { selectedGap=it?.gap }
                }
                if (conflicts.isNotEmpty() && selectedWindow==null) FilterChip(reveal,{ reveal=!reveal },{
                    Text(strings.text("deals.time.conflicts")+" · "+conflicts.size+" · "+strings.text("deals.time.show"))
                },Modifier.testTag("deals-reveal"))
                if (hidden.isNotEmpty()) FlowRow {
                    TextButton({ manage=!manage }) { Text(strings.text("deals.time.hidden")+" ("+hidden.size+")") }
                    hidden.takeLast(1).forEach { id ->
                        TextButton({ hidden = hidden - id }, Modifier.testTag("deal-undo-" + id)) { Text(strings.text("sightach.undo") + " · " + id.take(8)) }
                    }
                }

            }
            if (current.savedOnly || current.segment==Segment.SAVED || bookmarks.size>=500) {
                val absent = bookmarks - visible.map { it.id }.toSet()
                items(absent.toList()) { id ->
                    TextButton({ bookmarks=bookmarks-id }) {
                        Text(strings.text("common.remove")+" · "+strings.text("deals.saved")+" · "+id.take(8))
                    }
                }
            }
            if (manage) items(hidden.dropLast(1)) { id ->
                TextButton({ hidden=hidden-id }) { Text(strings.text("sightach.undo")+" · "+id) }
            }
            if (hidden.size>=500 || bookmarks.size>=500) item { Text(strings.text("deals.time.limit")) }
            items(visible.chunked(columns), key = { it.first().id }) { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    group.forEach { row ->
                        key(row.id) {
                            Box(Modifier.weight(1f)) {
                                DealCard(row, current.wdc, compact, history, airports, onOpenEntity,
                                    store, onVisit, onFlights, afterChange, fx, index?.evaluate(row), stale,
                                    { bookmarks=if (row.id in bookmarks) bookmarks-row.id else bookmarks+row.id }) {
                                    if (hidden.size<500) hidden = (hidden + it).distinct()
                                }
                            }
                        }
                    }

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
        TextButton({ draft = DealFilter(origins=filter.origins,wdc = filter.wdc); scope.launch { filters.scrollToItem(0) } },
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
    onFlights: (() -> Unit)?, afterChange: suspend () -> Unit, fx: DealFx, fit: Fit?, stale: Boolean, bookmark: () -> Unit, hide: (String) -> Unit,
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
    val card = Modifier.fillMaxWidth().testTag("deal-" + row.id)
    Card(if (expanded) card else card.clickable { expanded=true }) {
        Column(Modifier.padding(if (compact) 10.dp else 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val reason = when {
                place in history.wanted -> "explore.state_want"
                history.countries?.contains(row.country) == false -> "deals.newCountry"
                place != null && history.places?.contains(place) == false -> "deals.newPlace"
                newAirport -> "deals.new"
                else -> null
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull(destination?.cityName ?: row.destinationCity ?: row.destination, row.country).joinToString(" · "),
                    style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                Text(money(price) + if (price == row.club && price != row.regular) " · WDC" else "",
                    style=MaterialTheme.typography.titleMedium, color=MaterialTheme.colorScheme.primary,
                    modifier=Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.End)
            }
            val hints = listOfNotNull(reason?.let { strings.text(it) },row.source.takeIf { it in setOf("DEMO","TEST") })
            if (hints.isNotEmpty()) Text(hints.joinToString(" · "),style=MaterialTheme.typography.labelMedium,
                color=MaterialTheme.colorScheme.primary)
            if (place != null && name != null) {
                if (!compact || expanded) ApprovedPlacePhotoFallback(place,name)
                TextButton({ onOpenEntity?.invoke(place) }) { Text(name,style=MaterialTheme.typography.titleMedium) }
                row.onwardKm?.let { Text(strings.text("deals.onward", it)) }
            }
            val routeLabel = strings.text("deals.route",row.origin,row.destination)
            Row(Modifier.semantics(mergeDescendants = true) { contentDescription = routeLabel },
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.origin, style = MaterialTheme.typography.titleMedium)
                Icon(io.tripventory.compose.StatIcons.FlightTakeoff, null, Modifier.size(18.dp))
                Text(row.destination, style = MaterialTheme.typography.titleMedium)
            }
            val outbound = row.outbound.first().localStart
            val inbound = row.inbound.firstOrNull()?.localStart
            Text(listOfNotNull(outbound,inbound).joinToString(" – ") { strings.dateTime(it.toString()) },
                style=MaterialTheme.typography.bodyMedium)
            if (inbound != null && !expanded) Text(strings.text("deals.nights", row.outbound.last().localEnd.date.daysUntil(inbound.date)),
                style=MaterialTheme.typography.bodySmall)
            Text(strings.text(if (row.roundTrip) "deals.rt" else "deals.ow") + " · " + strings.text("deals.budget").replace("PLN",fx.currency))
            Text((row.outbound + row.inbound).map { it.carrier }.distinct().joinToString() +
                " · " + if (row.stops==0) strings.text("deals.direct") else strings.text("deals.stops", row.stops))
            when {
                fit?.blocked==true -> Text(strings.text("deals.time.conflicts"),color=MaterialTheme.colorScheme.error)
                fit?.confirmed==false -> if (!stale) Text(strings.text("deals.time.stale"))
                !row.roundTrip -> Text(strings.text("deals.time.return"))
                fit?.flexible==true -> Text(strings.text("deals.time.flex"))
                fit!=null && fit.remoteMinutes>0 -> Text(strings.text("deals.time.remote")+" · "+durationLabel(fit.remoteMinutes.toLong()))
                fit?.possibleFree==true -> Text(strings.text("deals.time.maybe"))
                fit?.workMinutes?.isEmpty()==true -> Text(strings.text("deals.time.none"))
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(strings.text("deals.details"), style=MaterialTheme.typography.titleMedium,
                    modifier=Modifier.testTag("deal-expanded-" + row.id))
                fit?.let {
                    val zone = DealZone(it.zoneId)
                    Text("≈ " + strings.dateTime(zone.local(it.trip.start).toString()) +
                        " – " + strings.dateTime(zone.local(it.trip.end).toString()) + " · " + zone.id,
                        style = MaterialTheme.typography.bodySmall)
                    it.workMinutes?.forEach { (day,minutes) -> Text(strings.date(day.toString()) + " · " + durationLabel(minutes.toLong())) }
                    val end = it.trip.end
                    it.nextBlock?.let { next ->
                        Text(strings.text("deals.time.slack") + " · " + durationLabel((next-end).inWholeMinutes))
                    }
                }
                DealLegSection(row.id, "outbound", strings.text("story.leg.outbound"), row.outbound)
                if (row.inbound.isNotEmpty()) {
                    DealLegSection(row.id, "return", strings.text("story.leg.return_leg"), row.inbound)
                    val back = row.inbound.first()
                    val arrival = row.outbound.last()
                    Text(strings.text("deals.nights", arrival.localEnd.date.daysUntil(back.localStart.date)) +
                        " · ${row.destination} · ${back.start - arrival.end}",
                        style=MaterialTheme.typography.labelLarge)
                }
                Surface(Modifier.fillMaxWidth().testTag("deal-expanded-price-" + row.id),
                    shape=MaterialTheme.shapes.medium, color=MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            row.regular?.let {
                                Column {
                                    Text(strings.text("deals.regularFare"),style=MaterialTheme.typography.labelMedium)
                                    Text(money(it),style=MaterialTheme.typography.titleSmall)
                                }
                            }
                            row.club?.let {
                                Column {
                                    Text("WDC",style=MaterialTheme.typography.labelMedium)
                                    Text(money(it),style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        row.bagKg?.let { Text(strings.text("deals.bagIncluded",it),style=MaterialTheme.typography.bodySmall) }
                        if (wdc) row.savings?.let { Text(strings.text("deals.saving",money(it)),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary) }
                        if (fx.currency != "PLN") Text(DealFx.PLN.format(price,strings.language.code != "en"))
                        Text(strings.text("deals.noSample"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${row.source} · ${strings.dateTime(row.checked)} UTC", style = MaterialTheme.typography.bodySmall)
                    }
                }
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
                FilterChip(row.id in history.saved,bookmark,{ Text(strings.text(if (row.id in history.saved) "deals.saved" else "sightach.save")) },
                    Modifier.testTag("deal-save-"+row.id),enabled=row.id in history.saved || history.saved.size<500)
                TextButton({ hide(row.destination) }, Modifier.testTag("deal-hide-" + row.id)) { Text(strings.text("deals.hide")) }
            }
        }
    }
}

@Composable
private fun DealLegSection(rowId:String, direction:String, title:String, legs:List<DealLeg>) {
    if (legs.isEmpty()) return
    val strings = LocalUiStrings.current
    Surface(Modifier.fillMaxWidth().testTag("deal-leg-$direction-$rowId"),
        shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(title+" · "+(legs.last().end-legs.first().start),style=MaterialTheme.typography.titleSmall)
            legs.forEachIndexed { index, leg ->
                if (index>0) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                Text(leg.carrier,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = maxWidth < 260.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
                    val from: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            Text(leg.from,style=MaterialTheme.typography.titleMedium)
                            Text(strings.dateTime(leg.localStart.toString()),style=MaterialTheme.typography.bodySmall)
                            Text(leg.fromZone,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val to: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                            Text(leg.to,style=MaterialTheme.typography.titleMedium)
                            Text(strings.dateTime(leg.localEnd.toString()),style=MaterialTheme.typography.bodySmall)
                            Text(leg.toZone,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (stacked) Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        from(Modifier.fillMaxWidth())
                        to(Modifier.fillMaxWidth())
                    } else Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        from(Modifier.weight(1f))
                        Icon(io.tripventory.compose.StatIcons.FlightTakeoff,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                        to(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

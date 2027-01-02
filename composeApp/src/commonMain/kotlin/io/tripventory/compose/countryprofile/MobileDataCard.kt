package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.connect.*
import io.tripventory.shared.countryprofile.ChecklistItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.serializer
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import io.tripventory.compose.explore.lens.LocalTripSources
import io.tripventory.compose.TravelDataApi
import kotlinx.coroutines.delay

internal expect val mobileChannel: String

internal class MobileState(val cache: OfflineReadCache?, val api: TravelDataApi? = null) {
    private val saved = cache?.load(OfflineReadCache.KEY_DATA_SIM, String.serializer())
        ?.split('|')?.takeIf { it.size == 3 && it[0].matches(Regex("[A-Z_]{3,48}")) &&
            it.drop(1).all { flag -> flag == "true" || flag == "false" } }
    var onboard by mutableStateOf(false)
        private set
    var alternative by mutableStateOf(saved?.get(2) == "true")
        private set
    var line by mutableStateOf(saved?.first())
        private set
    private fun persist() {
        val key = line ?: return
        cache?.save(OfflineReadCache.KEY_DATA_SIM, String.serializer(), "$key|false|$alternative")
    }
    fun toggleOnboard() {
        onboard = !onboard
    }
    fun toggleAlternative() {
        alternative = !alternative
        persist()
    }
    var rules by mutableStateOf(RoamingRules.empty)
    var arrival by mutableStateOf<LocalDate?>(null)
    var validFrom by mutableStateOf<LocalDate?>(null)
    var destination by mutableStateOf<String?>(null)
    var through by mutableStateOf("")
    var remaining by mutableStateOf("")
    var measured by mutableStateOf<LocalDate?>(null)
    var planned by mutableStateOf(1)
    var days by mutableStateOf(3)
    val stops = mutableStateOf(listOf<DataRequest>())
    var esim by mutableStateOf<Boolean?>(null)
    var firstReady by mutableStateOf(false)

    // A changed interval moves subsequent undated stops until the next fixed date.
    fun resetFollowing(from: Int) {
        val updated = stops.value.toMutableList()
        for (i in from until updated.size) {
            val stop = updated[i]
            if (stop.localDay != null || stop.startHour != null) break
            updated[i] = stop.copy(covered = false)
        }
        stops.value = updated
    }

    fun choose(key: String?) {
        if (key == null || key != line) {
            alternative = false
            firstReady = false
            stops.value = stops.value.map { it.copy(covered = false) }
            validFrom = null
            destination = null
            through = ""
            remaining = ""
            measured = null
        }
        line = key
        if (key == null) {
            onboard = false
            planned = 1
            esim = null
            cache?.remove(OfflineReadCache.KEY_DATA_SIM)
        } else persist()
    }

    fun visit(key: String, today: LocalDate, connected: Boolean): Visit {
        val sim = line
        val end = runCatching { LocalDate.parse(through) }.getOrNull()
        val pack = if (sim != null && end != null && destination == key && validFrom != null) {
            Allowance(sim, setOf(key), requireNotNull(validFrom), end, remaining.toLongOrNull()?.times(1000L), measured)
        } else null
        return Visit(key, arrival ?: today, sim,
            network = if (onboard) Network.ONBOARD else Network.LAND,
            alternativeTariff = alternative, alreadyConnected = connected, allowance = pack,
            plannedMb = planned * 1000L, esim = esim)
    }
}

@Composable
internal fun LoadRoamingRules(state: MobileState, cache: OfflineReadCache?) {
    LaunchedEffect(state, cache) {
        val key = OfflineReadCache.KEY_ROAMING
        val cached = cache?.load(key, String.serializer())
        cached?.let { runCatching { RoamingRules.parse(it) }.onSuccess { state.rules = it } }
        val raw = cancellableRunCatching {
            readBundledResourceBytes("files/country/roaming.tsv").decodeToString()
        }.getOrNull() ?: return@LaunchedEffect
        if (raw != cached) {
            val parsed = runCatching { RoamingRules.parse(raw) }.getOrNull() ?: return@LaunchedEffect
            state.rules = parsed
            cache?.save(key, String.serializer(), raw)
        }
    }
}

private val carriers = mapOf(
    "Orange" to "https://www.orange.pl/view/roaming",
    "Play" to "https://www.play.pl/roaming",
    "Plus" to "https://roaming.plus.pl/",
    "T-Mobile" to "https://www.t-mobile.pl/roaming",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MobileDataCard(
    mapKey: String,
    name: String,
    state: MobileState,
    directory: TravellerDirectory,
    item: ChecklistItemDto? = null,
    zone: String,
    toggle: ((String, Boolean) -> Unit)? = null,
    itinerary: List<MobileLeg> = emptyList(),
    landed: LocalDate? = null,
    routeLabel: String? = null,
) {
    val strings = LocalUiStrings.current
    val uri = LocalUriHandler.current
    var open by remember(state) { mutableStateOf(false) }
    val date by produceState(Clock.System.now().mobileDay(zone), zone) {
        while (true) {
            value = Clock.System.now().mobileDay(zone)
            delay(60_000)
        }
    }
    val today = date ?: return
    val pageFocus = androidx.compose.ui.platform.LocalFocusManager.current
    val initial = itinerary.firstOrNull()
    val visit = state.visit(mapKey, today, item?.completed ?: state.firstReady).let { it.copy(day = state.arrival ?: initial?.stop?.localDay ?: landed ?: today) }
    val advice = state.rules.forStay(visit, today, state.days)
    val domestic = mapKey == "POL" && visit.line == "POL" && !advice.onboard
    val color = if (domestic || advice.verdict == Verdict.INCLUDED) TripventorySemanticColors.success
        else MaterialTheme.colorScheme.tertiary
    val verdict = strings.text(when {
        advice.onboard -> "cp.net.ship"
        state.line == null -> "cp.net.ask"
        domestic -> "cp.net.domestic"
        advice.shortage -> "cp.net.short"
        advice.hasAllowance && advice.verdict == Verdict.INCLUDED -> "cp.net.pack"
        advice.hasAllowance -> "cp.net.check"
        advice.stale -> "cp.net.stale"
        advice.verdict == Verdict.INCLUDED -> "cp.net.included"
        advice.verdict == Verdict.CHECK -> "cp.net.check"
        advice.verdict == Verdict.RISK -> "cp.net.risk"
        else -> "cp.net.unknown"
    })
    val line = directory.countries.find { it.key == state.line }?.name ?: state.line
    val simLabel = when (state.line) {
        null -> "SIM"
        "POL" -> strings.text("cp.net.polish")
        else -> "SIM · $line"
    }
    val title = strings.text(UiTextCountryProfile.MOBILE_DATA)
    val warning = strings.text("cp.net.off")
    val regional = if (initial != null || landed != null) RegionalWarning.forStop(mapKey, initial?.city)
        else RegionalWarning.forDestination(mapKey)
    Surface(
        onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("cp-mobile"),
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.size(20.dp)) {
                    repeat(4) { i ->
                        val h = size.height * (i + 1) / 4
                        drawRect(color, Offset(size.width * i / 4, size.height - h), Size(size.width / 6, h))
                    }
                }
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(simLabel, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.widthIn(max = 132.dp).padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            if (routeLabel != null) Text(routeLabel, style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(verdict, style = MaterialTheme.typography.titleSmall,
                color = if (advice.verdict == Verdict.INCLUDED) color else MaterialTheme.colorScheme.onSurface)
            if (!domestic && advice.verdict != Verdict.INCLUDED) Text(warning, color = color)
            if (regional != null && !state.onboard) Text(strings.text("cp.net." + regional.label),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("cp-mobile-regional"))
        }
    }
    if (!open) return
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Web renders the sheet in a separate layout tree from the page selection registrar.
    DisableSelection {
        ModalBottomSheet(onDismissRequest = { pageFocus.clearFocus(force = true); open = false }, sheetState = sheet) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp).testTag("cp-mobile-details"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                var editSim by remember { mutableStateOf(false) }
                var editTrip by remember { mutableStateOf(false) }
                var help by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton({ editSim = !editSim }, Modifier.testTag("cp-mobile-sim")) { Text("$simLabel ▾") }
                }
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val date = strings.date(visit.day.toString())
                        Text(if (state.arrival == null && initial == null && landed == null)
                            strings.text("cp.net.today") + " · " + date else date, style = MaterialTheme.typography.labelLarge)
                        Text(if (!domestic && state.line == "POL" && advice.verdict == Verdict.RISK && !advice.onboard && !advice.shortage)
                            strings.text("cp.net.disable") else verdict, color = color, style = MaterialTheme.typography.titleMedium)
                        if (!domestic && advice.verdict != Verdict.INCLUDED && !advice.onboard && (advice.verdict != Verdict.RISK || state.line != "POL" || advice.shortage)) Text(warning)
                        if (mapKey == "SABA" && !advice.onboard) Text(strings.text("cp.net.saba"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (regional != null && !state.onboard) {
                    Text(strings.text("cp.net." + regional.label))
                    TextButton({ uri.openUri(regional.source) }) {
                        Text("${regional.publisher} · ${strings.date(regional.reviewed)}")
                    }
                }
                if (state.line == null || editSim) {
                    var query by remember { mutableStateOf("") }
                    FlowRow {
                        TextButton({ focus.clearFocus(force = true); state.choose("POL"); editSim = false; query = "" }, Modifier.testTag("cp-mobile-pl")) {
                            Text(strings.text("cp.net.polish"))
                        }
                        TextButton({ focus.clearFocus(force = true); state.choose(null); editSim = false; query = "" }, Modifier.testTag("cp-mobile-reset")) { Text(strings.text("cp.net.reset")) }
                    }
                    OutlinedTextField(query, { query = it }, label = { Text(strings.text("cp.net.line")) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (query.isNotBlank()) {
                        directory.countries.filter { it.name.contains(query.trim(), true) || it.iso.equals(query.trim(), true) }
                            .take(5).forEach { country ->
                                TextButton({ focus.clearFocus(force = true); state.choose(country.key); editSim = false; query = "" }) { Text(country.name) }
                            }
                    }
                }
                if (state.line != null && !state.onboard && ((!domestic && !visit.alreadyConnected) || state.stops.value.isNotEmpty())) {
                    if (advice.verdict != Verdict.INCLUDED || editTrip || state.stops.value.isNotEmpty()) MobileDevice(state)
                    if (state.line == "POL" && state.esim == true && state.api != null) {
                        MobileComparison(state.api, state, mapKey, directory, advice, visit, today, initial?.stop, editTrip)
                    }
                }
                if (item == null && !state.onboard && state.line != null && !domestic) {
                    FilterChip(state.firstReady, { state.firstReady = !state.firstReady },
                        label = { Text("$name · " + strings.text("cp.net.done")) },
                        modifier = Modifier.testTag("cp-mobile-done"))
                }
                if (item != null && toggle != null) {
                    FilterChip(item.completed, { toggle(item.key, !item.completed) },
                        label = { Text(strings.text("cp.net.done")) }, modifier = Modifier.testTag("cp-mobile-done"))
                }
                if (!state.onboard) {
                    TextButton({ editTrip = !editTrip }, Modifier.testTag("cp-mobile-route")) {
                        val period = if (state.days == 1)
                            strings.text(io.tripventory.compose.UiTextAviation.FLIGHTD_AGE_DAY_ONE, 1)
                        else "${state.days} ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}"
                        Text(strings.text("cp.net.period") + " · $period · ${state.planned} GB ▾")
                    }
                    if (editTrip) {
                        MobileAllowanceFields(state, today, mapKey, visit.day)
                        MobileRouteEditor(state, directory)
                    }
                }
                FilterChip(state.onboard, { state.toggleOnboard() },
                    label = { Text(strings.text("cp.net.onboard")) }, modifier = Modifier.testTag("cp-mobile-onboard"))
                if (!state.onboard && editSim) FilterChip(state.alternative, { state.toggleAlternative() },
                    label = { Text(strings.text("cp.net.alternative")) })
                TextButton({ help = !help }, Modifier.testTag("cp-mobile-help")) { Text(strings.text("cp.net.help") + " ▾") }
                if (help) {
                    Text(strings.text("cp.net.calls"))
                    if (!state.onboard) Text(strings.text("cp.net.ship"))
                    if (state.line == "POL") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            carriers.forEach { (name, url) ->
                                TextButton({ uri.openUri(url) }) { Text(name) }
                            }
                        }
                    }
                    if (!state.onboard && state.esim != false) Text(strings.text("cp.net.setup"))
                    if (!state.onboard) Text(strings.text("cp.net.return"))
                    if (!state.onboard) Text(strings.text("cp.net.other"))
                    TextButton({ uri.openUri(state.rules.source(mapKey)) }) {
                        Text("European Commission · ${strings.date(CHECKED)}")
                    }
                }
                Text("Tripventory Connect", style = MaterialTheme.typography.labelSmall)
                TextButton({ focus.clearFocus(force = true); open = false }) { Text(strings.text("country.close")) }
            }
        }
    }
}

@Composable
internal fun ArrivalMobileData(
    flight: io.tripventory.shared.domain.SavedFlightOption,
    stay: io.tripventory.shared.api.FlightLandingDto,
    country: String,
    cache: OfflineReadCache?,
    owner: Any,
) {
    val key = stay.countryMapKey
    val arrivalZone = flight.actualArrivalZone ?: flight.arrivalZone
    val today = Clock.System.now().mobileDay(arrivalZone) ?: return
    if (key != null && stay.counted && !flight.dateOnly &&
        LocalDate.parse(stay.arrivedOn).daysUntil(today) in 0..1
    ) {
        val api = LocalTripSources.current?.api
        val mobile = remember(owner, cache, flight, key, api) { MobileState(cache, api) }
        LoadRoamingRules(mobile, cache)
        MobileDataCard(key, country, mobile, travellerDirectory(cache), zone = arrivalZone, landed = LocalDate.parse(stay.arrivedOn))
    }
}

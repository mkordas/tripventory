package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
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
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.connect.*
import io.tripventory.shared.countryprofile.ChecklistItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.builtins.serializer
import kotlin.time.Clock

internal class MobileState(val cache: OfflineReadCache?) {
    var onboard by mutableStateOf(false)
    var alternative by mutableStateOf(false)
    var line by mutableStateOf<String?>(null)
    var rules by mutableStateOf(RoamingRules.empty)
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
    zone: TimeZone = TimeZone.currentSystemDefault(),
    toggle: ((String, Boolean) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val uri = LocalUriHandler.current
    var open by remember(state) { mutableStateOf(false) }
    val today = Clock.System.now().toLocalDateTime(zone).date
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val advice = state.rules.decide(Visit(
        mapKey, today, state.line,
        network = if (state.onboard) Network.ONBOARD else Network.LAND,
        alternativeTariff = state.alternative,
        alreadyConnected = item?.completed == true,
    ), today)
    val color = if (advice.verdict == Verdict.INCLUDED) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.tertiary
    val verdict = strings.text(when {
        advice.onboard -> "cp.net.ship"
        state.line == null -> "cp.net.ask"
        advice.stale -> "cp.net.stale"
        advice.verdict == Verdict.INCLUDED -> "cp.net.included"
        advice.verdict == Verdict.CHECK -> "cp.net.check"
        advice.verdict == Verdict.RISK -> "cp.net.risk"
        else -> "cp.net.unknown"
    })
    val line = directory.countries.find { it.key == state.line }?.name ?: state.line
    val title = strings.text(UiTextCountryProfile.MOBILE_DATA)
    val warning = strings.text("cp.net.off")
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
                Text(line?.let { "SIM · $it" } ?: "SIM", color = color, modifier = Modifier.widthIn(max = 112.dp))
            }
            Text(verdict, style = MaterialTheme.typography.bodyMedium)
            if (advice.verdict != Verdict.INCLUDED) Text(warning, color = color)
        }
    }
    if (!open) return
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = { focus.clearFocus(force = true); open = false }, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp).testTag("cp-mobile-details"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("$title · $name", style = MaterialTheme.typography.titleLarge)
            Text("SIM · ${line ?: "?"} · $today")
            Text(verdict, color = color)
            if (advice.verdict != Verdict.INCLUDED) Text(warning)
            var query by remember { mutableStateOf("") }
            Row {
                TextButton({ focus.clearFocus(force = true); state.line = "POL"; query = "" }, Modifier.testTag("cp-mobile-pl")) {
                    Text(strings.text("cp.net.polish"))
                }
                TextButton({ focus.clearFocus(force = true); state.onboard = false; state.alternative = false; state.line = null; query = "" }) { Text(strings.text("cp.net.reset")) }
            }
            OutlinedTextField(query, { query = it }, label = { Text(strings.text("cp.net.line")) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            if (query.isNotBlank()) {
                directory.countries.filter { it.name.contains(query.trim(), true) || it.iso.equals(query.trim(), true) }
                    .take(5).forEach { country ->
                        TextButton({ focus.clearFocus(force = true); state.line = country.key; query = "" }) { Text(country.name) }
                    }
            }
            FilterChip(state.onboard, { state.onboard = !state.onboard },
                label = { Text(strings.text("cp.net.onboard")) }, modifier = Modifier.testTag("cp-mobile-onboard"))
            FilterChip(state.alternative, { state.alternative = !state.alternative },
                label = { Text(strings.text("cp.net.alternative")) })
            if (item != null && toggle != null) {
                FilterChip(item.completed, { toggle(item.key, !item.completed) },
                    label = { Text(strings.text("cp.net.done")) }, modifier = Modifier.testTag("cp-mobile-done"))
            }
            Text(strings.text("cp.net.calls"))
            if (!state.onboard) Text(strings.text("cp.net.ship"))
            if (mapKey == "SABA") Text(strings.text("cp.net.saba"))
            if (state.line == "POL") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    carriers.forEach { (name, url) ->
                        TextButton({ uri.openUri(url) }) { Text(name) }
                    }
                }
            }
            Text(strings.text("cp.net.setup"))
            Text(strings.text("cp.net.other"))
            TextButton({ uri.openUri(state.rules.source(mapKey)) }) {
                Text("European Commission · $CHECKED")
            }
            Text("Tripventory Connect", style = MaterialTheme.typography.labelSmall)
            TextButton({ focus.clearFocus(force = true); open = false }) { Text(strings.text("country.close")) }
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
    val arrivalZone = runCatching { TimeZone.of(flight.actualArrivalZone ?: flight.arrivalZone) }.getOrNull()
    if (key != null && stay.counted && !flight.dateOnly && arrivalZone != null &&
        stay.arrivedOn == Clock.System.now().toLocalDateTime(arrivalZone).date.toString()
    ) {
        val mobile = remember(owner, cache, flight.id, key) { MobileState(cache) }
        LoadRoamingRules(mobile, cache)
        MobileDataCard(key, country, mobile, travellerDirectory(cache), zone = arrivalZone)
    }
}

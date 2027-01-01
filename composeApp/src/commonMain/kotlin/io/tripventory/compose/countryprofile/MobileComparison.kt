package io.tripventory.compose.countryprofile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.connect.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Clock

private data class ComparisonInput(
    val requests: List<DataRequest>, val offers: List<MobileOffer>, val hotspot: Boolean, val fewest: Boolean,
)

private fun amount(minor: Long, decimals: Int, code: String, language: String): String {
    val digits = minor.toString().padStart(decimals + 1, '0')
    if (decimals == 0) return "$digits $code"
    val separator = if (language == "en") "." else ","
    return digits.dropLast(decimals) + separator + digits.takeLast(decimals) + " " + code
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileComparison(
    api: TravelDataApi, state: MobileState, key: String, directory: TravellerDirectory, advice: Advice,
) {
    val strings = LocalUiStrings.current
    fun duration(days: Int) = if (days == 1) strings.text(UiTextAviation.FLIGHTD_AGE_DAY_ONE, days)
        else "${strings.integer(days.toLong())} ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}"
    val focus = LocalFocusManager.current
    val uri = LocalUriHandler.current
    var extra by state.stops
    var query by remember { mutableStateOf("") }
    var hotspot by remember { mutableStateOf(false) }
    var fewest by remember { mutableStateOf(false) }
    var requested by remember(api, key) { mutableStateOf(false) }
    if (!requested) {
        TextButton({ focus.clearFocus(force = true); requested = true }, Modifier.testTag("cp-mobile-compare")) {
            Text(strings.text(if (advice.compareEsim) "cp.net.compare" else "cp.net.options"))
        }
        return
    }

    var revision by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(Clock.System.now().epochSeconds) }
    var fetched by remember { mutableStateOf(0L) }
    var failed by remember { mutableStateOf(false) }
    var offers by remember { mutableStateOf<List<MobileOffer>?>(null) }
    val offline by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(api, revision, offline) {
        if (offline) {
            offers = emptyList()
            failed = true
            return@LaunchedEffect
        }
        offers = null
        failed = false
        val response = cancellableRunCatching {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { api.mobileOffers(mobileChannel) } ?: error("Offer timeout")
        }
        failed = response.isFailure
        fetched = Clock.System.now().epochSeconds
        now = fetched
        offers = response.getOrDefault(emptyList())
        while (now - fetched in 0L..59L) {
            delay(1000)
            now = Clock.System.now().epochSeconds
        }
    }
    val raw = offers
    if (raw == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val fresh = !offline && now - fetched in 0L..59L
    val active = remember(raw, now, fresh) { if (fresh) raw.mapNotNull { it.current(now) } else emptyList() }
    if (active.isEmpty()) {
        Text(strings.text(if (failed || !fresh) "cp.net.retry" else "cp.net.none"))
        TextButton({ revision++ }) { Text(strings.text("cp.net.refresh")) }
        return
    }

    val route = listOf(DataRequest(key, state.days, state.planned)) + extra
    // A verified allowance applies only to the initial stay, including when a later stop revisits it.
    val requests = if (advice.hasAllowance && advice.verdict == Verdict.INCLUDED) extra else route
    val names = remember(directory) { directory.countries.associate { it.key to it.name } }
    Text(strings.text("cp.net.period"))
    route.forEachIndexed { index, stop ->
        Text("${index + 1}. ${names[stop.key] ?: stop.key} · ${stop.gb} GB · ${duration(stop.days)}")
        if (index != 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 7, 10, 15, 30).forEach { n ->
                    FilterChip(stop.days == n, {
                        extra = extra.toMutableList().apply { set(index - 1, stop.copy(days = n)) }
                    }, label = { Text(n.toString()) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 10, 20).forEach { gb ->
                    FilterChip(stop.gb == gb, {
                        extra = extra.toMutableList().apply { set(index - 1, stop.copy(gb = gb)) }
                    }, label = { Text("$gb GB") })
                }
                TextButton({ extra = extra.toMutableList().apply { removeAt(index - 1) } }) {
                    Text(strings.text("cp.net.remove"))
                }
            }
        }
    }
    if (extra.size < 11) {
        OutlinedTextField(query, { query = it }, label = { Text(strings.text("cp.net.add")) },
            modifier = Modifier.fillMaxWidth().testTag("cp-mobile-add"), singleLine = true)
        if (query.isNotBlank()) directory.countries.filter { it.name.contains(query.trim(), true) }.take(4).forEach { c ->
            TextButton({
                focus.clearFocus(force = true)
                extra = extra + DataRequest(c.key, 3, 1)
                query = ""
            }, Modifier.testTag("cp-mobile-add-${c.key}")) { Text(c.name) }
        }
    }
    FilterChip(hotspot, { hotspot = !hotspot }, label = { Text("Hotspot") })
    FilterChip(fewest, { fewest = !fewest }, label = { Text(strings.text("cp.net.fewest")) })
    // A changed requirement must invalidate the previous action in the same composition.
    val snapshot = remember(requests, active, hotspot, fewest) {
        ComparisonInput(requests, active, hotspot, fewest)
    }
    val result = remember(snapshot) { mutableStateOf<Selection?>(null) }
    LaunchedEffect(snapshot) {
        val at = now
        result.value = withContext(Dispatchers.Default) {
            compareMobilePlans(snapshot.requests, snapshot.offers, at, snapshot.hotspot, snapshot.fewest)
        }
    }
    val plan = result.value ?: return
    val chosen = plan.assignments.filterNotNull().distinct().mapNotNull { id -> active.find { it.id == id } }
    val gaps = plan.gaps.map { names[it.key] ?: it.key }.distinct()
    if (gaps.isNotEmpty()) Text(strings.text("cp.net.gaps") + " · " + gaps.joinToString(),
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.testTag("cp-mobile-gaps"))
    if (plan.approximate) Text(strings.text("cp.net.approx"))
    val unit = plan.currency
    val total = plan.totalMinor
    val precision = chosen.firstOrNull()?.decimals
    if (unit != null && total != null && precision != null && chosen.size > 1) {
        Text(strings.text("cp.net.total") + " · " + amount(total, precision, unit, strings.language.code))
    }
    val links = if (requests.size == 1 && !hotspot && chosen.isEmpty())
        active.filter { it.gb == null && requests.single().key in it.destinations }.take(3) else emptyList()
    if (chosen.isEmpty() && links.isEmpty()) Text(strings.text("cp.net.none"))
    if (chosen.isNotEmpty()) Text(strings.text("cp.net.criteria"))
    (chosen + links).forEach { offer ->
        val seller = if (offer.partner == "AIRALO") "Airalo" else "MobiMatter"
        val covered = requests.filterIndexed { i, _ -> offer in links || plan.assignments[i] == offer.id }
        HorizontalDivider()
        Text(strings.text("cp.net.ad") + " · " + seller, style = MaterialTheme.typography.labelLarge)
        Text(covered.joinToString(" → ") { names[it.key] ?: it.key })
        if (offer.gb != null && offer.days != null) {
            Text("${offer.gb} GB · ${duration(requireNotNull(offer.days))} · ${strings.text("cp.net.first")}")
            val price = offer.priceMinor
            val code = offer.currency
            val scale = offer.decimals
            if (price != null && code != null && scale != null) Text(amount(price, scale, code, strings.language.code), style = MaterialTheme.typography.headlineSmall)
        }
        Text(strings.text("cp.net.disclose"), style = MaterialTheme.typography.bodySmall)
        var broken by remember(offer) { mutableStateOf(false) }
        var opened by remember(offer) { mutableStateOf<Long?>(null) }
        Button({
            val second = Clock.System.now().epochSeconds
            if (OfflineMode.disconnected.value || second - fetched !in 0L..59L || offer.current(second) != offer) revision++
            else if (opened != second) {
                opened = second
                broken = runCatching { uri.openUri(offer.url) }.isFailure
            }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cp-mobile-open-${offer.partner}")) {
            Text(strings.text("cp.net.open") + " " + seller)
        }
        if (broken) Text(strings.text("cp.net.retry"))
    }
}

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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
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
    visit: Visit, today: LocalDate, initial: DataRequest?, editing: Boolean,
) {
    val strings = LocalUiStrings.current
    fun duration(days: Int) = if (days == 1) strings.text(UiTextAviation.FLIGHTD_AGE_DAY_ONE, days)
        else "${strings.integer(days.toLong())} ${strings.text(UiTextCountryProfile.ENTRY_DAYS)}"
    val focus = LocalFocusManager.current
    val uri = LocalUriHandler.current
    val extra by state.stops
    val first = if (initial != null && state.arrival == null && initial.days == state.days)
        initial.copy(gb = state.planned) else DataRequest(key, state.days, state.planned, localDay = visit.day)
    val names = remember(directory) { directory.countries.associate { it.key to it.name } }
    var includeAlternatives by remember(state, key, visit.line) { mutableStateOf(false) }
    val route = state.rules.evaluateRoute(listOf(first) + extra,
        visit.copy(alternativesRequested = includeAlternatives), today)
    val requests = route.filterNot { it.covered }.sortedBy { it.startHour }
    if (route.size > 1) route.forEach { stop ->
        Text(listOfNotNull(names[stop.key] ?: stop.key, stop.localDay?.let { strings.date(it.toString()) },
            if (stop.covered) strings.text("cp.net.protected") else "${stop.gb} GB").joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium)
    }
    if (editing && advice.verdict == Verdict.INCLUDED && !advice.hasAllowance && key != visit.line && !visit.alreadyConnected) {
        FilterChip(includeAlternatives, { includeAlternatives = !includeAlternatives },
            label = { Text(strings.text("cp.net.options")) })
    }
    if (requests.isEmpty()) return
    var hotspot by remember { mutableStateOf(false) }
    var fewest by remember { mutableStateOf(false) }
    var requested by remember(api, key, advice.compareEsim, includeAlternatives) {
        mutableStateOf(advice.compareEsim || includeAlternatives)
    }
    if (!requested) {
        TextButton({ focus.clearFocus(force = true); requested = true }, Modifier.testTag("cp-mobile-compare")) {
            Text(strings.text(if (advice.compareEsim) "cp.net.compare" else "cp.net.options"))
        }
        return
    }

    var revision by remember { mutableStateOf(0) }
    var now by remember { mutableStateOf(Clock.System.now().epochSeconds) }

    val offline by OfflineMode.disconnected.collectAsState()
    // Never re-enable a rejected action while a new authorisation is still in flight.
    var failed by remember(api, revision, offline) { mutableStateOf(false) }
    var offers by remember(api, revision, offline) { mutableStateOf<List<MobileOffer>?>(null) }
    LaunchedEffect(api, revision, offline) {
        if (offline) {
            offers = emptyList()
            failed = true
            return@LaunchedEffect
        }
        failed = false
        val response = cancellableRunCatching {
            kotlinx.coroutines.withTimeoutOrNull(8_000) { api.mobileOffers(mobileChannel) } ?: error("Offer timeout")
        }
        failed = response.isFailure
        now = Clock.System.now().epochSeconds
        offers = response.getOrDefault(emptyList())
    }
    // A verified click can return a new catalogue with different expiry times.
    LaunchedEffect(offers, offline) {
        while (true) {
            val deadline = offers.orEmpty().flatMap { listOfNotNull(it.estimate?.until, it.priceUntil, it.linkUntil, it.availableUntil, it.coverageUntil) }
                .filter { it > now }.minOrNull() ?: break
            delay((deadline - now).coerceAtMost(60) * 1000)
            now = Clock.System.now().epochSeconds
        }
    }
    val raw = offers
    if (raw == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val fresh = !offline && !failed
    val active = remember(raw, now, fresh) { if (fresh) raw.mapNotNull { it.current(now) } else emptyList() }
    if (active.isEmpty()) {
        Text(strings.text(if (failed || !fresh) "cp.net.retry" else "cp.net.none"))
        TextButton({ revision++ }) { Text(strings.text("cp.net.refresh")) }
        return
    }

    if (editing) FilterChip(hotspot, { hotspot = !hotspot }, label = { Text("Hotspot") })
    if (editing) FilterChip(fewest, { fewest = !fewest }, label = { Text(strings.text("cp.net.fewest")) })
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
    val winner = result.value ?: return
    val variants = listOf(winner) + winner.alternatives
    var option by remember(snapshot) { mutableStateOf(0) }
    val plan = variants.getOrNull(option) ?: winner
    val purchases = plan.assignments.filterNotNull().distinct().mapNotNull { id ->
        active.find { it.id == id.substringBefore('#') }?.let { id to it }
    }
    val chosen = purchases.map { it.second }
    val gaps = plan.gaps.map { gap ->
        val date = requests.find { it.arrivalSecond == gap.startSecond && it.key == gap.key }?.localDay
        (names[gap.key] ?: gap.key) + (date?.let { " · " + strings.date(it.toString()) } ?: "")
    }
    if (route.size > 1 && chosen.isNotEmpty()) {
        Text(strings.text("cp.net.matched") + " · ${route.size - gaps.size}/${route.size}",
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("cp-mobile-matched"))
    }
    if (gaps.isNotEmpty() && (route.size > 1 || chosen.isNotEmpty())) Text(strings.text("cp.net.gaps") +
        (if (strings.language.code == "en") " " else " · ") + gaps.joinToString(),
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.testTag("cp-mobile-gaps"))
    if (plan.approximate) Text(strings.text("cp.net.approx"))
    val unit = plan.currency
    val total = plan.totalMinor
    val converted = unit == "PLN" && chosen.any { it.currency != unit }
    val precision = if (converted) 2 else chosen.firstOrNull()?.decimals
    if (unit != null && total != null && precision != null && chosen.size > 1) {
        Text(strings.text("cp.net.total") + " · " + (if (converted) "≈ " else "") + amount(total, precision, unit, strings.language.code))
    }
    val links = plan.destinationLinks(active, now, hotspot)
    if (chosen.isEmpty() && links.isEmpty()) Text(strings.text("cp.net.none"))

    // Every visible purchase or destination link shares one authorization flight.
    // Otherwise an older response can overwrite a newer catalogue or open a second seller page.
    var checking by remember(api, key, revision, offline) { mutableStateOf(false) }
    key(snapshot, option, visit, revision) {
        (purchases + links.map { it.id to it }).forEach { (purchase, offer) ->
            val seller = if (offer.partner == "AIRALO") "Airalo" else "MobiMatter"
            val isLink = offer in links
            val covered = if (isLink) plan.gaps.filter { it.key in offer.destinations }.distinctBy { it.key }
                else plan.stops.filterIndexed { i, _ -> plan.assignments[i] == purchase }
            HorizontalDivider()
            Text(strings.text("cp.net.ad") + " · " + seller, style = MaterialTheme.typography.labelLarge)
            Text(covered.joinToString(" → ") { stop ->
                val date = if (offer.repeatable) requests.find { it.key == stop.key && it.arrivalSecond == stop.startSecond }?.localDay else null
                (names[stop.key] ?: stop.key) + (date?.let { " · " + strings.date(it.toString()) } ?: "")
            })
            if (isLink) Text(strings.text("cp.net.linkOnly"), style = MaterialTheme.typography.bodyMedium)
            if (offer.gb != null && offer.days != null) {
                Text("${offer.gb} GB · ${duration(requireNotNull(offer.days))} · ${strings.text("cp.net.first")}")
                val price = offer.priceMinor
                val code = offer.currency
                val scale = offer.decimals
                if (price != null && code != null && scale != null) Text(amount(price, scale, code, strings.language.code), style = MaterialTheme.typography.headlineSmall)
            }
            offer.estimate?.let { fx ->
                Text("≈ " + amount(fx.minor, 2, "PLN", strings.language.code) + " · " + fx.provider + " · " + strings.date(fx.date))
            }
            Text(strings.text("cp.net.disclose"), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("cp-mobile-disclosure-${offer.partner}"))
            var broken by remember(offer) { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            if (broken) {
                Text(strings.text("cp.net.retry"))
                TextButton({ revision++ }) { Text(strings.text("cp.net.refresh")) }
                return@forEach
            }
            val actionTag = if (isLink && route.size > 1)
                "cp-mobile-link-${offer.partner}-${offer.destinations.single()}" else "cp-mobile-open-${offer.partner}"
            Button({
                if (!checking) {
                    checking = true
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            val authorized = cancellableRunCatching {
                                kotlinx.coroutines.withTimeoutOrNull(8_000) { api.mobileOffers(mobileChannel, verify = true) }
                            }.getOrNull()
                            currentCoroutineContext().ensureActive()
                            val second = Clock.System.now().epochSeconds
                            // Refresh other sellers and stops even when this particular link survives.
                            offers = authorized.orEmpty()
                            now = second
                            if (OfflineMode.disconnected.value || authorized == null ||
                                !offer.confirmedBy(authorized, second) || (!isLink && chosen.any { !it.confirmedBy(authorized, second) })) {
                                failed = authorized == null
                                broken = true
                            } else {
                                broken = runCatching { uri.openUri(offer.url) }.isFailure
                            }
                        } finally {
                            checking = false
                        }
                    }
                }
            }, enabled = !checking, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(actionTag)) {
                val destination = if (gaps.isNotEmpty() || route.size > 1) covered.joinToString(" + ") { names[it.key] ?: it.key } else ""
                Text(listOf(destination, strings.text("cp.net.open") + " " + seller).filter { it.isNotEmpty() }.joinToString(" · "))
            }
        }
    }
    if (variants.size > 1) {
        Text(strings.text("cp.net.criteria"))
        FlowRow {
            variants.forEachIndexed { i, variant ->
                val id = variant.assignments.singleOrNull()
                val product = active.singleOrNull { it.id == id }
                val price = product?.priceMinor
                val scale = product?.decimals
                val unit = product?.currency
                val label = if (product != null && price != null && scale != null && unit != null) {
                    val brand = if (product.partner == "AIRALO") "Airalo" else "MobiMatter"
                    "$brand · " + amount(price, scale, unit, strings.language.code)
                } else variant.currency.orEmpty()
                FilterChip(option == i, { option = i }, label = { Text(label) },
                    modifier = Modifier.testTag("cp-mobile-choice-$i"))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileRouteEditor(state: MobileState, directory: TravellerDirectory) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var extra by state.stops
    var query by remember { mutableStateOf("") }
    val names = remember(directory) { directory.countries.associate { it.key to it.name } }
    extra.forEachIndexed { position, stop ->
        val index = position + 1
        run {
            Text("${index + 1}. ${names[stop.key] ?: stop.key} · ${stop.gb} GB",
                modifier = Modifier.testTag("cp-mobile-stop-$index"))
            FilterChip(stop.covered, {
                extra = extra.toMutableList().apply { set(position, stop.copy(covered = !stop.covered)) }
            }, label = { Text(strings.text("cp.net.done")) }, modifier = Modifier.testTag("cp-mobile-ready-$index"))
            io.tripventory.compose.StepDateField(stop.localDay?.toString().orEmpty(), { value ->
                val day = runCatching { LocalDate.parse(value) }.getOrNull()
                if (day != stop.localDay) {
                    extra = extra.toMutableList().apply {
                        set(position, stop.copy(localDay = day, startHour = day?.toEpochDays()?.times(24L),
                            endHour = null, arrivalSecond = null, departureSecond = null, covered = false))
                    }
                    state.resetFollowing(index)
                }
            }, strings.text("cp.net.start"), "cp-mobile-date-$index", allowFuture = true)
            Text(strings.text("cp.net.days"), modifier = Modifier.testTag("cp-mobile-days-label-$index"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 7, 10, 15, 30, stop.days).distinct().sorted().forEach { n ->
                    FilterChip(stop.days == n, {
                        if (n != stop.days) {
                            extra = extra.toMutableList().apply {
                                set(position, stop.copy(days = n, endHour = null, departureSecond = null, covered = false))
                            }
                            state.resetFollowing(index)
                        }
                    }, label = { Text(n.toString()) })
                }
            }
            Text(strings.text("cp.net.usage"), modifier = Modifier.testTag("cp-mobile-usage-label-$index"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 3, 5, 10, 20).forEach { gb ->
                    FilterChip(stop.gb == gb, {
                        if (gb != stop.gb) extra = extra.toMutableList().apply { set(position, stop.copy(gb = gb, covered = false)) }
                    }, label = { Text("$gb GB") })
                }
            }
            TextButton({
                extra = extra.toMutableList().apply { removeAt(position) }
                state.resetFollowing(position)
            }, modifier = Modifier.testTag("cp-mobile-remove-$index")) {
                Text(strings.text("cp.net.remove"))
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
}

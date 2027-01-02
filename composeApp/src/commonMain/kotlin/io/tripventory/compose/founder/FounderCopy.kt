package io.tripventory.compose.founder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.FOUNDER_COPIES_CACHE_KEY
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** A copy that was sent, with the stops the traveller saw. It stays until the server's answer arrives. */
@Serializable
internal data class FounderPendingCopy(val request: CopyFounderJourneyRequestDto, val stops: List<FounderStopDto>)

/** In-memory reselection only; the rejected request was definitely not committed. */
internal data class FounderCopyReselection(val seen: List<FounderStopDto>, val startsOn: String)

/** Unconfirmed copies of the signed-in account. They survive a restart and are erased with the account's local data. */
internal class FounderCopyStore(private val cache: OfflineReadCache?) {
    private val serializer = MapSerializer(String.serializer(), FounderPendingCopy.serializer())

    private fun all(): Map<String, FounderPendingCopy> = cache?.load(FOUNDER_COPIES_CACHE_KEY, serializer).orEmpty()
    fun read(slug: String): FounderPendingCopy? = all()[slug]
    fun write(slug: String, copy: FounderPendingCopy?) {
        val before = all()
        val after = if (copy == null) before - slug else before + (slug to copy)
        if (after != before) cache?.save(FOUNDER_COPIES_CACHE_KEY, serializer, after)
    }
}

internal enum class FounderStopChange { ADDED, REMOVED, MOVED }

/**
 * What is different between the places the traveller chose from and the ones published now. A repeated place counts each time.
 * A stop that only shifted because of its neighbours is not a change; a new day or a new order is.
 */
internal fun stopChanges(before: List<FounderStopDto>, after: List<FounderStopDto>): List<Pair<FounderStopChange, FounderStopDto>> {
    val waiting = before.toMutableList()
    val matches = after.map { stop ->
        val same = waiting.filter { it.geoEntityId == stop.geoEntityId }
        (same.firstOrNull { it.day == stop.day } ?: same.firstOrNull())?.also { waiting.remove(it) }
    }
    val steady = longestRising(matches.mapNotNull { it?.position })
    return waiting.map { FounderStopChange.REMOVED to it } + after.zip(matches).mapNotNull { (stop, old) ->
        when {
            old == null -> FounderStopChange.ADDED to stop
            old.day != stop.day || old.position !in steady -> FounderStopChange.MOVED to stop
            else -> null
        }
    }
}

/** The largest group of stops that kept their order among themselves. */
private fun longestRising(positions: List<Int>): Set<Int> {
    val best = mutableListOf<List<Int>>()
    positions.forEach { position -> best += best.filter { it.last() < position }.maxByOrNull { it.size }.orEmpty() + position }
    return best.maxByOrNull { it.size }.orEmpty().toSet()
}

/** A long list offers the action again after its last stop. */
private const val LONG_JOURNEY = 6

/**
 * The stops of a journey, and the same list as a choice. A copy always names the exact published version the traveller saw.
 * When that version changed, nothing is saved: the differences appear and every stop is chosen again.
 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun JourneyStops(
    founder: FounderScope, guide: FounderGuideDto, reselection: FounderCopyReselection?,
    consumeReselection: () -> Unit, onConflict: (FounderCopyReselection) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val cache = LocalAccountReadCache.current?.second
    val store = remember(cache) { FounderCopyStore(cache) }
    val interrupted = remember(guide.slug, store) { store.read(guide.slug) }
    val resume = reselection?.takeIf { interrupted == null }
    var pending by remember(guide.slug, store) { mutableStateOf(interrupted) }
    // The version the choice below belongs to.
    var basis by remember(guide.slug, store) { mutableStateOf(interrupted?.request?.version ?: guide.version) }
    var seen by remember(guide.slug, store) { mutableStateOf(interrupted?.stops ?: guide.stops) }
    var changes by remember(guide.slug) { mutableStateOf(resume?.let { stopChanges(it.seen, guide.stops) }) }
    var open by remember(guide.slug, store) { mutableStateOf(interrupted != null || resume != null) }
    var chosen by remember(guide.slug, store) { mutableStateOf((interrupted?.request?.positions ?: if (resume != null) emptyList() else guide.stops.map { it.position }).toSet()) }
    var startsOn by remember(guide.slug, store) { mutableStateOf(interrupted?.request?.startsOn ?: resume?.startsOn.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var done by remember(guide.slug) { mutableStateOf(false) }
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    val top = remember { BringIntoViewRequester() }
    fun forget() { pending = null; store.write(guide.slug, null) }
    // Consume only after this newly authorized guide has initialized the form.
    LaunchedEffect(reselection) { if (reselection != null) consumeReselection() }
    // An unconfirmed copy is repeated first: the server may already have it, whatever the page shows now.
    LaunchedEffect(guide.version, pending) {
        if (pending == null && basis != guide.version) {
            if (open) { changes = stopChanges(seen, guide.stops); chosen = emptySet() } else chosen = guide.stops.map { it.position }.toSet()
            basis = guide.version
            seen = guide.stops
        }
    }
    fun send() {
        val request = pending?.request ?: CopyFounderJourneyRequestDto(Uuid.random().toString(), startsOn, chosen.sorted(), basis, guide.locale)
        // Kept before it leaves the device, so a lost answer or a restart repeats the same request.
        FounderPendingCopy(request, seen).let { pending = it; store.write(guide.slug, it) }
        busy = true
        error = null
        scope.launch {
            val result = cancellableRunCatching { founder.api.copyJourney(guide.slug, request) }
            currentCoroutineContext().ensureActive()
            result.onSuccess { forget(); done = true }
                .onFailure { failure ->
                    val refused = failure as? ApiCallException
                    when {
                        refused?.conflict == FOUNDER_GUIDE_CHANGED -> {
                            val rejected = FounderCopyReselection(seen, request.startsOn)
                            forget()
                            onConflict(rejected)
                        }
                        // A refusal is an answer: nothing was saved, and the traveller can correct the choice.
                        refused != null && refused.statusCode in 400..499 && refused.statusCode !in setOf(401, 408, 429) -> {
                            forget(); error = userFacingError(failure, strings.text(UiTextFounder.ACTION_FAILED))
                        }
                        else -> error = userFacingError(failure, strings.text(UiTextFounder.COPY_UNCONFIRMED))
                    }
                }
            busy = false
        }
    }

    Column(Modifier.fillMaxWidth().bringIntoViewRequester(top), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (done) {
            Column(Modifier.testTag("founder-copy-done"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenStateNotice(strings.text(UiTextFounder.COPY_DONE))
                Button(onClick = { founder.navigate(AppRoute.RoadTrips) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text(UiTextFounder.COPY_OPEN)) }
            }
        }
        if (!open || done) {
            val start = { focus.clearFocus(force = true); open = true; done = false; scope.launch { top.bringIntoView() }; Unit }
            if (!done) Button(onClick = start, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-copy")) { Text(strings.text(UiTextFounder.COPY_TITLE)) }
            Stops(founder, guide.stops)
            if (!done && guide.stops.size >= LONG_JOURNEY) OutlinedButton(onClick = start, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-copy-end")) { Text(strings.text(UiTextFounder.COPY_TITLE)) }
            return@Column
        }
        FounderGroup(strings.text(UiTextFounder.COPY_TITLE), "founder-copy-form") {
            changes?.let { Changes(it) }
            FounderNote(strings.text(UiTextFounder.COPY_INTRO))
            val fixed = busy || pending != null
            val stops = if (pending != null) seen else guide.stops
            stops.forEachIndexed { index, stop ->
                if (stop.day != stops.getOrNull(index - 1)?.day) stop.day?.let {
                    Text(strings.text(UiTextFounder.DAY, it.toString()), Modifier.padding(top = if (index == 0) 0.dp else 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                }
                val checked = stop.position in chosen
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("founder-copy-stop-${stop.position}")
                        .clickable(enabled = !fixed, role = Role.Checkbox) { chosen = if (checked) chosen - stop.position else chosen + stop.position }
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, onCheckedChange = null, enabled = !fixed, modifier = Modifier.padding(end = 12.dp))
                    Text(stop.name)
                }
            }
            StepDateField(startsOn, { startsOn = it }, strings.text(UiTextFounder.COPY_START), "founder-copy-start", allowFuture = true, optional = false, enabled = !fixed)
            if (pending != null && !busy) ScreenStateNotice(strings.text(UiTextFounder.COPY_RETRY), tag = "founder-copy-pending")
            Button(
                enabled = !busy && chosen.isNotEmpty() && startsOn.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp).testTag("founder-copy-confirm"),
                onClick = { focus.clearFocus(force = true); send() },
            ) { Text(strings.text(UiTextFounder.COPY_CONFIRM, strings.integer(chosen.size.toLong()))) }
            error?.let { ErrorBanner(it) }
        }
    }
}

@Composable
private fun Changes(changes: List<Pair<FounderStopChange, FounderStopDto>>) {
    val strings = LocalUiStrings.current
    Column(Modifier.testTag("founder-copy-changed").semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.text(UiTextFounder.COPY_CHANGED), style = MaterialTheme.typography.titleSmall)
        changes.forEach { (change, stop) ->
            val name = listOfNotNull(stop.name, stop.day?.let { strings.text(UiTextFounder.DAY, it.toString()) }).joinToString(" · ")
            Text(strings.text(UiTextFounder.change(change.name), name), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

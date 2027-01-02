package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.LoungeProfileDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.briefing.linkedLoungeVisitId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

internal fun canOfferLinkedLoungeVisit(flight: SavedFlightOption, now: Instant): Boolean {
    if (flight.dateOnly || flight.status != "PLANNED" || flight.timePrecision != "EXACT_INSTANT" ||
        flight.actualDepartureLocal != null || flight.actualDepartureOffset != null ||
        flight.actualArrivalLocal != null || flight.actualArrivalOffset != null) return false
    val scheduled = flight.scheduledDepartureInstant?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return false
    val distance = scheduled - now
    return distance >= (-2).hours && distance <= 24.hours
}

/** Manual confirmation only; one linked receipt per saved flight, exact lounge branch and access card. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoungeVisitEntrySlot(
    unboundApi: TravelDataApi, accountNamespace: String, flight: SavedFlightOption, airportId: String,
    airportIata: String, lounge: LoungeProfileDto, canRead: () -> Boolean,
) {
    val generation = LocalLoungeLoginGeneration.current
    val latestRead by rememberUpdatedState(canRead)
    var now by remember(flight.id,flight.rowVersion) { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(flight.id,flight.rowVersion) {
        while (true) { delay(30_000); now = Clock.System.now() }
    }
    fun current() = latestRead() && !OfflineMode.disconnected.value &&
        canOfferLinkedLoungeVisit(flight, Clock.System.now()) && lounge.airportId == airportId
    if (!canOfferLinkedLoungeVisit(flight,now) || !current()) return
    key(unboundApi,accountNamespace,generation,flight.id,flight.rowVersion,lounge.branchId) {
        val strings = LocalUiStrings.current
        val api = remember(unboundApi,accountNamespace,generation) { unboundApi.forLoungeAccount(accountNamespace,generation) }
        if (api != null) {
            val scope = rememberCoroutineScope()
            var open by remember { mutableStateOf(false) }
            var cards by remember { mutableStateOf<List<UserLoungeAccessDto>?>(null) }
            var visits by remember { mutableStateOf<List<UserLoungeVisitDto>>(emptyList()) }
            var selected by remember { mutableStateOf<String?>(null) }
            var guests by remember { mutableStateOf("0") }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var pending by remember { mutableStateOf<UserLoungeVisitDto?>(null) }
            fun receipt(id: String) = visits.firstOrNull { it.id == id && it.airportId == airportId && it.branchId == lounge.branchId &&
                it.flightSegmentKey == flight.id }
            suspend fun refresh(): Boolean {
                val result = cancellableRunCatching { api.loungeAccess() to api.loungeVisits(includeUndone=true) }
                currentCoroutineContext().ensureActive()
                if (!current() || result.isFailure) {
                    cards = null
                    visits = emptyList()
                    selected = null
                    error = "briefing.lounge.read_failed"
                    return false
                }
                val (available,existing) = result.getOrThrow()
                cards = available.filter { it.active && !it.archived && it.id != null }
                visits = existing
                if (selected !in cards.orEmpty().map { it.id }) selected = null
                error = null
                return true
            }
            fun load() {
                if (!current() || busy) return
                open = true
                busy = true
                scope.launch { try { refresh() } finally { busy = false } }
            }
            fun submit(request: UserLoungeVisitDto) {
                if (!current() || busy || cards == null || (pending != null && pending != request)) return
                pending = request
                busy = true
                scope.launch {
                    try {
                        val result = cancellableRunCatching { api.recordLoungeVisit(request) }
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        val returned = result.getOrNull()?.takeIf {
                            it.id == request.id && it.airportId == airportId && it.branchId == lounge.branchId &&
                                it.accessId == request.accessId && it.flightSegmentKey == flight.id
                        }
                        val status = (result.exceptionOrNull() as? ApiCallException)?.statusCode
                        val refreshed = refresh()
                        if (returned != null || (refreshed && receipt(requireNotNull(request.id))?.accessId == request.accessId)) {
                            pending = null
                            error = if (refreshed) null else "briefing.lounge.saved_reload"
                        } else if (refreshed && status != null && status in listOf(400,409,404,422)) {
                            pending = null
                            error = "briefing.lounge.rejected"
                        } else {
                            error = "briefing.lounge.retry_same"
                        }
                    } finally { busy = false }
                }
            }
            if (!open) {
                TextButton(onClick=::load,modifier=Modifier.heightIn(min=48.dp).testTag("lounge-visit-open-${lounge.branchId}")) {
                    Text(strings.text("briefing.lounge.record_visit"))
                }
            } else {
                Column(Modifier.fillMaxWidth().testTag("lounge-visit-confirm-${lounge.branchId}"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(strings.text("briefing.lounge.record_explain"),style=MaterialTheme.typography.bodySmall)
                    error?.let { Text(strings.text(it),color=MaterialTheme.colorScheme.error) }
                    if (busy) Text(strings.text("briefing.lounge.loading"))
                    val data = cards
                    val retry = pending
                    if (data == null) {
                        TextButton(onClick=::load,enabled=!busy,modifier=Modifier.heightIn(min=48.dp)) { Text(strings.text("briefing.lounge.retry")) }
                    } else if (retry != null) {
                        TextButton(onClick={submit(retry)},enabled=!busy,modifier=Modifier.heightIn(min=48.dp)) { Text(strings.text("briefing.lounge.retry")) }
                    } else if (data.isEmpty()) {
                        Text(strings.text("briefing.lounge.record_empty"))
                    } else {
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            data.forEach { card ->
                                FilterChip(selected=card.id==selected,onClick={selected=card.id;error=null},enabled=!busy,
                                    label={Text(card.alias)},modifier=Modifier.heightIn(min=48.dp))
                            }
                        }
                        val cardId = selected
                        val stableId = cardId?.let {linkedLoungeVisitId(it,flight.id,lounge.branchId)}
                        val existing = stableId?.let(::receipt)?.takeIf { it.accessId==cardId }
                        if (existing != null) {
                            Text(strings.text(if (existing.undone) "briefing.lounge.visit_undone" else "briefing.lounge.visit_recorded"),
                                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.primary)
                        } else {
                            OutlinedTextField(guests,{guests=it.take(2)},enabled=!busy,label={Text(strings.text("briefing.lounge.guests"))},
                                modifier=Modifier.fillMaxWidth(),singleLine=true)
                            val count = guests.toIntOrNull()
                            Button(onClick={
                                submit(UserLoungeVisitDto(id=requireNotNull(stableId),accessId=requireNotNull(cardId),
                                    airportIata=airportIata,branchId=lounge.branchId,flightSegmentKey=flight.id,
                                    guestsCount=requireNotNull(count),visitedAt=Clock.System.now().toString()))
                            },enabled=!busy && stableId!=null && count!=null && count in 0..99,
                                modifier=Modifier.heightIn(min=48.dp).testTag("lounge-visit-save-${lounge.branchId}")) {
                                Text(strings.text("briefing.lounge.confirm_visit"))
                            }
                        }
                    }
                }
            }
        }
    }
}

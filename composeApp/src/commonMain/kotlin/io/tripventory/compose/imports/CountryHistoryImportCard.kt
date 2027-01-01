package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.size
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.serialization.builtins.ListSerializer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.ApiCallException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.tripventory.compose.FlightApi
import io.tripventory.compose.countryprofile.travellerDirectory
import io.tripventory.compose.isRetryableForOffline
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.json.Json
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepWhenField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextCountryHistory
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.fromVisit
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryHistoryResultDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.StageCountryHistoryRequestDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import kotlinx.coroutines.launch

internal data class CountryWhen(
    val precision: String,
    val startsOn: String?,
    val endsOn: String?
)

internal fun parseCountryNames(text: String): List<String> =
    text.lines().map(String::trim).filter(String::isNotEmpty)

internal fun countryWhen(pick: WhenPick, today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())): CountryWhen {
    if (pick.today) return CountryWhen("EXACT_DAY", today.toString(), today.toString())
    val year = pick.year ?: return CountryWhen("UNKNOWN", null, null)
    val month = pick.month ?: return CountryWhen("YEAR", "$year-01-01", "$year-12-31")
    val start = pick.start
    if (start == null) {
        val first = LocalDate(year, month, 1)
        val last = first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
        return CountryWhen("MONTH", first.toString(), last.toString())
    }
    val end = pick.endDay?.takeIf { it > start }
    val date = start.toString()
    return if (end == null) CountryWhen("EXACT_DAY", date, date) else CountryWhen("DATE_RANGE", date, end.toString())
}

private fun countryEntry(name: String, whenValue: CountryWhen): CountryHistoryEntryDto {
    return CountryHistoryEntryDto(
        name = name,
        precision = whenValue.precision,
        startsOn = whenValue.startsOn,
        endsOn = whenValue.endsOn
    )
}

private fun CountryHistoryProposalDto.pick(): WhenPick = WhenPick.fromVisit(precision, startsOn, endsOn)

private val proposalList = ListSerializer(CountryHistoryProposalDto.serializer())

/** Persist only device-authored proposals separately from private server history.
 * The old pre-release mixed key is read only for device drafts; never as a server fallback.
 */
internal class CountryMemoryHistoryStorage(private val cache: OfflineReadCache) {
    fun localRows(): List<CountryHistoryProposalDto> =
        (cache.load(OfflineReadCache.KEY_COUNTRY_HISTORY_LOCAL_DRAFTS, proposalList)
            ?: cache.load(OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS, proposalList)).orEmpty().filter { it.local }

    fun serverRows(): List<CountryHistoryProposalDto> =
        if (CountryMemoryReadAccess(cache).denied) emptyList()
        else cache.load(OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS, proposalList).orEmpty().filterNot { it.local }

    suspend fun replace(rows: List<CountryHistoryProposalDto>, requireStorage: Boolean = false,
        stillCurrent: () -> Boolean = { true }): Boolean {
        if (!stillCurrent()) return false
        val local = rows.filter { it.local }
        val persisted = cancellableRunCatching {
            cache.save(OfflineReadCache.KEY_COUNTRY_HISTORY_LOCAL_DRAFTS, proposalList, local) == LocalWriteResult.Stored &&
                cache.confirmsPersisted(OfflineReadCache.KEY_COUNTRY_HISTORY_LOCAL_DRAFTS, proposalList, local)
        }.getOrDefault(false)
        if (requireStorage) check(persisted)
        if (!stillCurrent()) return false
        // The separate, verified local copy now supersedes the old mixed key, including empty.
        if (persisted) cache.remove(OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS)
        if (!CountryMemoryReadAccess(cache).denied) {
            cache.save(OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS, proposalList, rows.filterNot { it.local })
        }
        return true
    }
}

internal class CountryMemoryReadAccess(private val cache: OfflineReadCache) {
    private val accountEpoch = cache.privateReadRevocations.value.accountEpoch
    val accountCurrent: Boolean get() = accountEpoch == cache.privateReadRevocations.value.accountEpoch
    val denied: Boolean get() = !accountCurrent || scopes.any(cache::privateReadDenied)
    fun projectionCurrent(stamp: PrivateReadRevocations): Boolean = accountCurrent &&
        scopes.all { stamp.currentFor(cache.privateReadRevocations.value, it) }
    fun begin(scope: String) = cache.beginPrivateRead(scope)
    fun current(scope: String, attempt: Long) = accountCurrent && cache.currentPrivateRead(scope, attempt)
    suspend fun reject(scope: String, attempt: Long): Boolean {
        if (!current(scope, attempt)) return false
        val routeAttempt = begin(ROUTE)
        return cache.resolvePrivateRead(scope, attempt, false, listOf(PROGRESS, PROPOSALS), ROUTE to routeAttempt)
    }
    suspend fun grant(scope: String, attempt: Long) = current(scope, attempt) && cache.resolvePrivateRead(scope, attempt, true,
        if (scope == ROUTE) listOf(PROGRESS, PROPOSALS) else listOf(scope))
    suspend fun grantProgress(attempt: Long, fresh: CountryProgressDto) =
        current(PROGRESS, attempt) && cache.grantCountryProgress(attempt, fresh)
    companion object {
        const val PROGRESS = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        const val PROPOSALS = OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS
        const val ROUTE = "country-memory-private-pair"
        val scopes = setOf(PROGRESS, PROPOSALS, ROUTE)
    }
}

private fun authoritativeCountryHistoryDenial(failure: Throwable?) =
    (failure as? ApiCallException)?.statusCode in setOf(401, 403)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryHistoryImportCard(
    cache: OfflineReadCache,
    outbox: OfflineOutbox,
    onQueued: suspend (Boolean) -> Unit,
    queue: List<io.tripventory.shared.offline.PendingMutation>,
    api: TravelDataApi,
    flightApi: FlightApi,
    onCountryChanged: () -> Unit = {}
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val draft = remember(cache) { CountryDraft(cache) }
    val historyAccess = remember(cache) { CountryMemoryReadAccess(cache) }
    val historyStorage = remember(cache) { CountryMemoryHistoryStorage(cache) }
    val readDenials by cache.privateReadDenials.collectAsState()
    val readRevocations by cache.privateReadRevocations.collectAsState()
    var projectionStamp by remember(cache) { mutableStateOf(cache.privateReadRevocations.value) }
    fun accessCurrent() = !historyAccess.denied && historyAccess.projectionCurrent(projectionStamp)
    val directory = androidx.compose.runtime.key(draft.directoryRetry) { travellerDirectory(cache).countries }
    LaunchedEffect(draft.input.text, draft.date) { draft.persist() }
    var progress by remember(cache) {
        mutableStateOf(if (historyAccess.denied) null else cache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()))
    }
    var manualAllowed by remember(api) { mutableStateOf(progress?.allowManualCountryMarking == true) }
    var preferencesOffline by remember(api) { mutableStateOf(false) }
    var queued by remember(api) { mutableStateOf(false) }
    fun updateProgress(value: CountryProgressDto, stillCurrent: () -> Boolean = ::accessCurrent) {
        if (historyAccess.denied || !stillCurrent()) return
        progress = value
        cache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), value)
    }
    var pending by remember(cache) {
        mutableStateOf(if (historyAccess.denied) emptyList() else historyStorage.serverRows() + historyStorage.localRows())
    }

    suspend fun replacePending(rows: List<CountryHistoryProposalDto>, requireStorage: Boolean = false,
        stillCurrent: () -> Boolean = ::accessCurrent): Boolean {
        if (!historyStorage.replace(rows, requireStorage, stillCurrent) || !stillCurrent() || historyAccess.denied) return false
        pending = rows
        return true
    }
    var results by remember(api) {
        mutableStateOf<List<Pair<CountryHistoryEntryDto, CountryHistoryResultDto>>>(emptyList())
    }
    var selected by remember(api) { mutableStateOf<Set<String>>(emptySet()) }
    val editPicks = remember(api) { mutableStateMapOf<String, WhenPick>() }
    var loading by remember(api) { mutableStateOf(true) }
    var pendingLoadFailed by remember(api) { mutableStateOf(false) }
    var staging by remember(api) { mutableStateOf(false) }
    var editingId by remember(api) { mutableStateOf<String?>(null) }
    var confirming by remember(api) { mutableStateOf(false) }
    var dismissingId by remember(api) { mutableStateOf<String?>(null) }
    var preferencesBusy by remember(api) { mutableStateOf(false) }
    var message by remember(api) { mutableStateOf<String?>(null) }
    var error by remember(api) { mutableStateOf<String?>(null) }

    fun busy(): Boolean =
        loading || staging || editingId != null || confirming || dismissingId != null || preferencesBusy

    val accessDenied = readDenials.any { it in CountryMemoryReadAccess.scopes } ||
        CountryMemoryReadAccess.scopes.any { !projectionStamp.currentFor(readRevocations, it) } || !accessCurrent()
    val blocked = remember(queue) { queue.memoryBlocked() } || accessDenied
    fun offline() = !accessCurrent() || pendingLoadFailed || preferencesOffline || queued || blocked

    suspend fun enqueue(payload: MemoryPayload): Boolean {
        val pending = outbox.pending()
        currentCoroutineContext().ensureActive()
        check(accessCurrent() && !pending.memoryBlocked())
        val send = !offline()
        val mutation = outbox.enqueue(
            mutationType = if (payload.manualMarking != null) MANUAL else MEMORY,
            payloadJson = Json.encodeToString(payload),
            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
        )
        queued = true
        message = null
        cancellableRunCatching { onQueued(send) }
        val remaining = outbox.pending()
        queued = remaining.memoryPayloads().isNotEmpty()
        val current = remaining.firstOrNull { it.clientMutationId == mutation.clientMutationId }
        check(current?.state != io.tripventory.shared.offline.MutationState.CONFLICT)
        return current == null
    }

    fun clearDeniedHistory() {
        progress = null
        pending = emptyList()
        manualAllowed = false
        results = emptyList()
        selected = emptySet()
        editPicks.clear()
        pendingLoadFailed = true
        preferencesOffline = true
        error = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
    }

    suspend fun denyHistory(failure: Throwable?, scope: String, attempt: Long): Boolean {
        if (!authoritativeCountryHistoryDenial(failure)) return false
        if (!historyAccess.current(scope, attempt)) return true // stale response cannot revoke a newer read
        clearDeniedHistory()
        historyAccess.reject(scope, attempt)
        return true
    }

    suspend fun applyFreshSuggestions(remote: List<CountryHistoryProposalDto>, saved: List<CountryHistoryProposalDto>,
        stillCurrent: () -> Boolean): Boolean {
        val refreshed = mergeMemories(remote, saved, outbox.pending().memoryPayloads())
        if (!stillCurrent() || historyAccess.denied) return false
        val before = pending.associateBy { it.id }
        val after = refreshed.associateBy { it.id }
        editPicks.keys.filter { id -> after[id] == null || before[id] != after[id] }
            .forEach { editPicks.remove(it) }
        if (!replacePending(refreshed, stillCurrent = stillCurrent)) return false
        selected = selected.intersect(after.keys)
        pendingLoadFailed = false
        return true
    }

    suspend fun refreshPending(): Boolean {
        if (!accessCurrent()) return false // recovery requires both private reads
        val scope = CountryMemoryReadAccess.PROPOSALS
        val attempt = historyAccess.begin(scope)
        val response = cancellableRunCatching { flightApi.countryHistoryProposals() }
        currentCoroutineContext().ensureActive()
        if (!historyAccess.current(scope, attempt)) return false
        val remote = response.getOrNull()
        if (remote == null) {
            if (!denyHistory(response.exceptionOrNull(), scope, attempt)) pendingLoadFailed = true
            return false
        }
        if (!historyAccess.grant(scope, attempt) || historyAccess.denied) return false
        currentCoroutineContext().ensureActive()
        if (!historyAccess.current(scope, attempt)) return false
        return applyFreshSuggestions(remote, historyStorage.localRows()) { historyAccess.current(scope, attempt) }
    }

    suspend fun load() {
        error = null
        if (!historyAccess.accountCurrent) { clearDeniedHistory(); loading = false; return }
        val all = outbox.pending()
        currentCoroutineContext().ensureActive()
        if (!historyAccess.accountCurrent) { clearDeniedHistory(); loading = false; return }
        val changes = all.memoryPayloads()
        val recovering = !accessCurrent()
        val local = (historyStorage.localRows() + all.rejectedDrafts()).distinctBy { it.id }
        if (!recovering) {
            replacePending(mergeMemories(historyStorage.serverRows(), local, changes))
        }
        currentCoroutineContext().ensureActive()
        if (!historyAccess.accountCurrent) { clearDeniedHistory(); loading = false; return }
        queued = changes.isNotEmpty()
        val progressScope = CountryMemoryReadAccess.PROGRESS
        val proposalsScope = CountryMemoryReadAccess.PROPOSALS
        val progressAttempt = historyAccess.begin(progressScope)
        val proposalsAttempt = historyAccess.begin(proposalsScope)
        val routeAttempt = historyAccess.begin(CountryMemoryReadAccess.ROUTE)
        fun currentPair() = historyAccess.current(progressScope, progressAttempt) &&
            historyAccess.current(proposalsScope, proposalsAttempt) &&
            historyAccess.current(CountryMemoryReadAccess.ROUTE, routeAttempt)
        val response = cancellableRunCatching { api.countriesProgress() }
        currentCoroutineContext().ensureActive()
        if (!currentPair()) { loading = false; return }
        if (denyHistory(response.exceptionOrNull(), progressScope, progressAttempt)) { loading = false; return }
        val latest = response.getOrNull()
        preferencesOffline = latest == null
        if (recovering && latest == null) { loading = false; return }
        val suggestions = cancellableRunCatching { flightApi.countryHistoryProposals() }
        currentCoroutineContext().ensureActive()
        if (!currentPair()) { loading = false; return }
        if (denyHistory(suggestions.exceptionOrNull(), proposalsScope, proposalsAttempt)) { loading = false; return }
        val remote = suggestions.getOrNull()
        pendingLoadFailed = remote == null
        if (recovering && remote == null) { loading = false; return }
        // On recovery both fresh responses must exist before either durable denial can be lifted.
        // On ordinary offline reads, only the successfully fetched endpoint may clear its scope.
        if (latest != null && !historyAccess.grantProgress(progressAttempt, latest)) { loading = false; return }
        if (!currentPair()) { loading = false; return }
        if (remote != null && !historyAccess.grant(proposalsScope, proposalsAttempt)) { loading = false; return }
        if (!currentPair()) { loading = false; return }
        if (latest != null && remote != null && !historyAccess.grant(CountryMemoryReadAccess.ROUTE, routeAttempt)) {
            loading = false
            return
        }
        currentCoroutineContext().ensureActive()
        if (!currentPair() || historyAccess.denied) { loading = false; return }
        manualAllowed = changes.mapNotNull { it.manualMarking }.lastOrNull()
            ?: (latest ?: progress)?.allowManualCountryMarking ?: false
        if (latest != null) updateProgress(latest.copy(allowManualCountryMarking = manualAllowed)
            .withConfirmedMemories(changes.flatMap { it.deviceRows }), ::currentPair)
        if (remote != null && !applyFreshSuggestions(remote, local, ::currentPair)) { loading = false; return }
        if (latest != null && remote != null && currentPair() && !historyAccess.denied) {
            // Publish the authorization stamp only after both current responses have actually
            // replaced the retained state. Coalesced denial/grant cannot reveal old rows.
            projectionStamp = cache.privateReadRevocations.value
        }
        loading = false
    }

    LaunchedEffect(accessDenied) { if (!accessCurrent()) clearDeniedHistory() }
    LaunchedEffect(api, flightApi) { load() }
    // Sync can drain the outbox during load(). Recheck when the screen becomes idle
    // even if there is no further queue emission after the last acknowledgement.
    val canReconcile = queued && !busy() && !accessDenied && historyAccess.accountCurrent
    LaunchedEffect(queue, canReconcile) {
        if (canReconcile && outbox.pending().memoryPayloads().isEmpty() && accessCurrent() && !busy()) {
            loading = true
            scope.launch {
                load()
                onCountryChanged()
            }
        }
    }

    val names = remember(draft.input.text) { parseCountryNames(draft.input.text) }
    val countryById = remember(progress, accessDenied) {
        if (accessDenied) emptyMap() else progress?.countries?.associateBy { it.geoEntityId }.orEmpty()
    }
    val canStage = !busy() && !blocked && manualAllowed && draft.storageResult == LocalWriteResult.Stored && names.size in 1..MAX_COUNTRY_HISTORY_ENTRIES &&
        (!offline() || directory.isNotEmpty() || countryById.isNotEmpty())

    fun setManualMarking(checked: Boolean) {
        if (busy() || blocked) return
        val current = progress
        preferencesBusy = true
        scope.launch {
            var attempt: Long? = null
            cancellableRunCatching {
                val remote = if (offline() || current == null) null else {
                    attempt = historyAccess.begin(CountryMemoryReadAccess.PROGRESS)
                    cancellableRunCatching {
                        api.updateCountryCategoryPreferences(UpdateCountryCategoryPreferencesDto(allowManualCountryMarking = checked))
                    }.getOrElse { if (isRetryableForOffline(it)) null else throw it }
                }
                currentCoroutineContext().ensureActive()
                check(accessCurrent() && (attempt?.let { historyAccess.current(CountryMemoryReadAccess.PROGRESS, it) } ?: true))
                if (remote == null) enqueue(MemoryPayload(manualMarking = checked)) else message = null
                manualAllowed = remote?.allowManualCountryMarking ?: checked
                (remote ?: current?.copy(allowManualCountryMarking = checked))?.let { updateProgress(it) }
                error = null
                onCountryChanged()
            }.onFailure { failure ->
                val denied = attempt?.let { denyHistory(failure, CountryMemoryReadAccess.PROGRESS, it) } ?: false
                if (!denied) error = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
            }
            preferencesBusy = false
        }
    }

    fun stage(entries: List<CountryHistoryEntryDto>, pickedIndex: Int? = null) {
        if (busy() || blocked || !manualAllowed) return
        message = null
        staging = true
        error = null
        scope.launch {
            var attempt: Long? = null
            cancellableRunCatching {
                check(draft.persist() == LocalWriteResult.Stored)
                currentCoroutineContext().ensureActive()
                check(accessCurrent())
                val remote = if (offline() || entries.any { it.countryId?.startsWith("map:") == true }) null else cancellableRunCatching {
                    attempt = historyAccess.begin(CountryMemoryReadAccess.PROPOSALS)
                    flightApi.stageCountryHistory(StageCountryHistoryRequestDto(entries))
                }.getOrElse {
                    if (!isRetryableForOffline(it)) throw it
                    pendingLoadFailed = true
                    null
                }
                currentCoroutineContext().ensureActive()
                check(accessCurrent() && (attempt?.let { historyAccess.current(CountryMemoryReadAccess.PROPOSALS, it) } ?: true))
                remote ?: stageLocalMemories(entries, directory, progress, pending, outbox::newClientMutationId).also {
                    check(replacePending(it.pending, requireStorage = true))
                }.response
            }
                .onSuccess { response ->
                    if (!accessCurrent()) return@onSuccess
                    if (pickedIndex != null) {
                        val row = results.getOrNull(pickedIndex)
                        val updated = response.results.singleOrNull()?.takeIf { it.index == 0 }
                        if (row != null && updated != null) {
                            results = results.toMutableList().also { it[pickedIndex] = row.first to updated }
                        } else error = strings.text(UiTextCountryHistory.STAGE_FAILED)
                    } else {
                        val byIndex = response.results.associateBy { it.index }
                        if (response.results.size == entries.size && byIndex.keys == entries.indices.toSet()) {
                            results = entries.mapIndexed { index, entry -> entry to byIndex.getValue(index) }
                        } else {
                            results = emptyList()
                            error = strings.text(UiTextCountryHistory.STAGE_FAILED)
                        }
                    }
                    if (!offline()) refreshPending()
                }
                .onFailure { failure ->
                    val denied = attempt?.let { denyHistory(failure, CountryMemoryReadAccess.PROPOSALS, it) } ?: false
                    if (!denied) error = strings.text(UiTextCountryHistory.STAGE_FAILED)
                }
            staging = false
        }
    }

    fun saveEdit(id: String) {
        if (busy() || blocked || !manualAllowed || pending.none { it.id == id }) return
        val pick = editPicks[id] ?: return
        val whenValue = countryWhen(pick)
        editingId = id
        scope.launch {
            cancellableRunCatching {
                val row = pending.first { it.id == id }
                val date = MemoryDate(whenValue.precision, whenValue.startsOn, whenValue.endsOn)
                if (!row.local) enqueue(MemoryPayload(MemoryAction("EDIT", listOf(row.reviewed()), date)))
                val updated = row.copy(precision = date.precision, startsOn = date.startsOn, endsOn = date.endsOn)
                replacePending(pending.map { if (it.id == id) updated else it }, requireStorage = row.local)
            }.onSuccess {
                editPicks.remove(id)
                error = null
            }.onFailure { error = strings.text(UiTextCountryHistory.EDIT_FAILED) }
            editingId = null
        }
    }

    fun dismiss(id: String) {
        if (busy() || blocked) return
        dismissingId = id
        error = null
        scope.launch {
            cancellableRunCatching {
                val row = pending.first { it.id == id }
                if (!row.local) enqueue(MemoryPayload(MemoryAction("DISMISS", listOf(row.reviewed()))))
                replacePending(pending.filterNot { it.id == id }, requireStorage = row.local)
            }.onSuccess {
                    selected = selected - id
                    editPicks.remove(id)
                    if (!offline()) refreshPending()
                }
                .onFailure { error = strings.text(UiTextDiscovery.PROPOSAL_FAILED) }
            dismissingId = null
        }
    }

    fun confirm() {
        if (busy() || blocked || !manualAllowed || selected.any { it in editPicks }) return
        val ids = pending.mapNotNull { proposal -> proposal.id.takeIf(selected::contains) }
        if (ids.isEmpty() || ids.size > MAX_COUNTRY_HISTORY_ENTRIES) return
        confirming = true
        error = null
        scope.launch {
            val rows = pending.filter { it.id in selected }
            cancellableRunCatching {
                val sent = enqueue(MemoryPayload(MemoryAction("CONFIRM", rows.map { it.reviewed() }), deviceRows = rows))
                replacePending(pending.filterNot { it.id in selected })
                progress?.withConfirmedMemories(rows)?.let { updateProgress(it) }
                selected = emptySet()
                ids.forEach { editPicks.remove(it) }
                if (sent) {
                    refreshPending()
                    message = strings.text(UiTextCountryHistory.CONFIRMED)
                }
                onCountryChanged()
            }.onFailure { error = strings.text(UiTextDiscovery.PROPOSAL_FAILED) }
            confirming = false
        }
    }

    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("country-history-import")
    ) {
        CountryMemoryHeader()
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val editor = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CountryMemoryEditor(draft, names, MAX_COUNTRY_HISTORY_ENTRIES, directory)
                }
            }
            val options = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    StepWhenField(
                        pick = draft.date,
                        onPick = { draft.date = it },
                        label = strings.text(UiTextEntity.CHECKIN_WHEN),
                        tag = "country-history-when",
                        modifier = Modifier.fillMaxWidth()
                    )

                    val consentTitle = strings.text(UiText.SETTINGS_MANUAL_MARKING_TITLE)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = consentTitle }
                            .toggleable(
                                value = manualAllowed && !accessDenied,
                                interactionSource = null,
                                indication = null,
                                enabled = !busy() && !blocked,
                                role = Role.Switch,
                                onValueChange = ::setManualMarking
                            )
                            .testTag("country-history-manual-consent").heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(consentTitle, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(strings.text(UiText.SETTINGS_MANUAL_MARKING_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (preferencesBusy) CircularProgressIndicator(Modifier.size(24.dp))
                        else Switch(checked = manualAllowed && !accessDenied, onCheckedChange = null, enabled = !busy() && !blocked)
                    }

                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 720.dp && LocalDensity.current.fontScale <= 1.3f) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f)) { editor() }
                        Column(Modifier.weight(1f)) { options() }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        editor()
                        options()
                    }
                }
            }

            if (draft.storageResult != null && draft.storageResult != LocalWriteResult.Stored) {
                Text(strings.text(if (draft.storageResult == LocalWriteResult.QuotaExceeded) UiText.OFFLINE_COPY_STORAGE_FULL else UiText.OFFLINE_COPY_FAILED), color = colors.error,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("country-memory-draft-storage-error"))
                TextButton(onClick = { scope.launch { draft.persist() } }) { Text(strings.text(UiText.STATE_RETRY)) }
            }
            if (!loading && (preferencesOffline || pendingLoadFailed)) {
                Surface(color = colors.primaryContainer, shape = MaterialTheme.shapes.medium) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(strings.text(if (historyAccess.denied) UiTextWorld.COUNTRY_PREFERENCES_FAILED else UiTextCountryHistory.PENDING_FAILED), color = colors.onPrimaryContainer,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("country-history-error"))
                        TextButton(
                            onClick = {
                                if (!busy()) {
                                    focus.clearFocus(force = true)
                                    if (directory.isEmpty()) draft.directoryRetry++
                                    loading = true
                                    scope.launch { load() }
                                }
                            },
                            enabled = !busy(),
                            modifier = Modifier.testTag("country-history-retry")
                        ) { Text(strings.text(UiText.STATE_RETRY)) }
                    }
                }
            }

            Button(
                onClick = {
                    val date = countryWhen(draft.date)
                    stage(names.map { countryEntry(it, date) })
                },
                enabled = canStage,
                modifier = Modifier.fillMaxWidth().heightIn(48.dp).testTag("country-history-stage")
            ) {
                if (staging) CircularProgressIndicator(Modifier.size(20.dp))
                else Text(strings.text(UiTextCountryHistory.STAGE))
            }

            if (blocked) {
                Text(strings.text(UiTextDiscovery.PROPOSAL_FAILED), color = colors.error)
            } else if (queued) {
                Text(strings.text(UiTextCountryHistory.QUEUED), color = colors.tertiary,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("country-history-queued"))
            }
            results.takeUnless { accessDenied }.orEmpty().forEachIndexed { index, (entry, result) ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag("country-history-result-$index")
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val label = when (result.status) {
                            "STAGED" -> strings.text(UiTextCountryHistory.STATUS_STAGED, result.country?.name.orEmpty())
                            "AMBIGUOUS" -> strings.text(UiTextCountryHistory.STATUS_AMBIGUOUS)
                            "UNMATCHED" -> strings.text(UiTextCountryHistory.STATUS_UNMATCHED)
                            "DUPLICATE" -> strings.text(UiTextCountryHistory.STATUS_DUPLICATE, result.country?.name.orEmpty())
                            "OUTSIDE_LENS" -> {
                                val namesOutsideLens = result.candidates.joinToString { it.name }
                                strings.text(UiTextCountryHistory.STATUS_OUTSIDE_LENS,
                                    namesOutsideLens.ifBlank { result.country?.name ?: entry.name.orEmpty() })
                            }
                            else -> result.status
                        }
                        Text("${index + 1}. ${entry.name.orEmpty()}", style = MaterialTheme.typography.labelMedium)
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        if (result.status == "AMBIGUOUS") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                result.candidates.forEach { candidate ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { stage(listOf(entry.copy(name = null, countryId = candidate.id)), pickedIndex = index) },
                                        enabled = !busy() && !blocked && manualAllowed,
                                        label = { Text(candidate.name) },
                                        modifier = Modifier.testTag("country-history-candidate-${candidate.id}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!accessDenied && pending.isNotEmpty() && !loading) {
                HorizontalDivider(color = colors.outlineVariant)
                Text(strings.text(UiTextCountryHistory.PENDING_TITLE),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            if (loading) {
                Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodySmall)
            } else if (!accessDenied && pending.isNotEmpty()) {
                pending.forEach { proposal ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().testTag("country-history-proposal-${proposal.id}")
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = proposal.id in selected,
                                    onCheckedChange = { checked ->
                                        if (!busy()) selected = toggleCountryHistorySelection(selected, proposal.id, checked)
                                    },
                                    enabled = !busy() && (proposal.id in selected || selected.size < MAX_COUNTRY_HISTORY_ENTRIES),
                                    modifier = Modifier
                                        .semantics { contentDescription = proposal.country.name }
                                        .testTag("country-history-select-${proposal.id}")
                                )
                                countryById[proposal.country.id]?.let { country ->
                                    CountryFlag(country, Modifier.size(width = 34.dp, height = 23.dp))
                                }
                                Text(proposal.country.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            }
                            val pick = editPicks[proposal.id] ?: proposal.pick()
                            StepWhenField(
                                pick = pick,
                                onPick = { next ->
                                    if (!busy() && manualAllowed) {
                                        if (countryWhen(next) == countryWhen(proposal.pick())) editPicks.remove(proposal.id)
                                        else editPicks[proposal.id] = next
                                    }
                                },
                                label = strings.text(UiTextEntity.CHECKIN_WHEN),
                                tag = "country-history-when-${proposal.id}",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy() && manualAllowed
                            )
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { saveEdit(proposal.id) },
                                    enabled = proposal.id in editPicks && !busy() && !blocked && manualAllowed,
                                    modifier = Modifier.testTag("country-history-save-${proposal.id}")
                                ) { Text(strings.text(UiTextDiscovery.VISIT_SAVE)) }
                                TextButton(
                                    onClick = { focus.clearFocus(force = true); dismiss(proposal.id) },
                                    enabled = !busy() && !blocked,
                                    modifier = Modifier.testTag("country-history-dismiss-${proposal.id}")
                                ) { Text(strings.text(UiTextImportCleanup.REMOVE_FROM_IMPORT)) }
                            }
                        }
                    }
                }
                if (selected.size >= MAX_COUNTRY_HISTORY_ENTRIES) {
                    Text(strings.text(UiTextCountryHistory.SELECTION_LIMIT, MAX_COUNTRY_HISTORY_ENTRIES),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(
                    onClick = { focus.clearFocus(force = true); confirm() },
                    enabled = !blocked && !busy() && manualAllowed && selected.size in 1..MAX_COUNTRY_HISTORY_ENTRIES && selected.none { it in editPicks },
                    modifier = Modifier.fillMaxWidth().heightIn(48.dp).testTag("country-history-confirm")
                ) {
                    if (confirming) CircularProgressIndicator(Modifier.size(20.dp))
                    else Text(strings.text(UiTextCountryHistory.CONFIRM_SELECTED, selected.size))
                }
            }

            error?.let {
                val tag = if (preferencesOffline || pendingLoadFailed) "country-history-action-error" else "country-history-error"
                Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag(tag))
            }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("country-history-message"))
            }
        }
    }
}

private const val MAX_COUNTRY_HISTORY_ENTRIES = 250

internal fun toggleCountryHistorySelection(selected: Set<String>, id: String, checked: Boolean): Set<String> =
    when {
        !checked -> selected - id
        selected.size < MAX_COUNTRY_HISTORY_ENTRIES -> selected + id
        else -> selected
    }

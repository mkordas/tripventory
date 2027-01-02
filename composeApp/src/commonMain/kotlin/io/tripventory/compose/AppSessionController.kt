package io.tripventory.compose

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.FlightNumberSearchRequest
import io.tripventory.shared.api.FlightSearchRequest
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.api.SelectFlightRequest
import io.tripventory.shared.domain.AddFlightEvent
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.AddFlightReducer
import io.tripventory.shared.domain.AddFlightState
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.DashboardEvent
import io.tripventory.shared.domain.DashboardReducer
import io.tripventory.shared.domain.DashboardUiState
import io.tripventory.shared.domain.FlightNumberInput
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.domain.FlightSearchQuery
import io.tripventory.shared.domain.FlightStatisticsEvent
import io.tripventory.shared.domain.FlightStatisticsReducer
import io.tripventory.shared.domain.FlightStatisticsUiState
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.SyncSummary
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** Each independent authenticated read has a foreground bound, never a synthetic empty result. */
internal const val FLIGHT_HISTORY_SOURCE_TIMEOUT_MS = 15_000L

/** Availability of both saved-flight sources; an empty list is not proof of an empty history. */
internal enum class FlightHistoryAvailability {
    LOADING, READY, CACHED, PARTIAL, UNAVAILABLE;

    val hasKnownTotal: Boolean get() = this == READY || this == CACHED
}

/**
 * The account-scoped session behind [App]: server reads, the add-flight search, the offline queue and flight
 * corrections. A plain class so it can be driven with fakes; [App] creates one per account and API, collects the
 * flows and wires callbacks. Call [close] when it is replaced.
 *
 * @param strings the current UI strings (the language can change while the controller lives).
 * @param airportFallback the on-device airport copy used when the server search fails.
 */
internal class AppSessionController(
    private val flightApi: FlightApi,
    private val outbox: OfflineOutbox,
    private val readCache: OfflineReadCache,
    private val offlineSync: OfflineSyncEngine,
    private val scope: CoroutineScope,
    private val strings: () -> UiStrings,
    private val airportFallback: suspend (String) -> List<AirportOption> = { emptyList() },
    private val onOfflineSynced: suspend () -> Unit = {},
    private val syncOffline: suspend () -> SyncSummary = { offlineSync.syncOnce() },
) {
    private var timedHistoryKnown = cachedFlightsOrNull() != null
    private var dateOnlyHistoryKnown = cachedDateOnlyFlightsOrNull() != null
    private val historyLoadMutex = Mutex()
    // First complete load is startup hydration, even with cached/partial rows.
    private val historyBaselineEstablished = MutableStateFlow(false)
    private val _mappaHistoryRevision = MutableStateFlow(0L)
    private var lateDateReceipt: Job? = null
    private data class HistorySourceRead(val job: Job, val abort: () -> Unit)
    private var timedHistorySource: HistorySourceRead? = null
    private var datedHistorySource: HistorySourceRead? = null
    // This session-owned state is observed directly by Compose, including the lazy header.
    // Saved rows may be identical before and after the date-only receipt settles.
    // An independent snapshot invalidation must still render the authoritative total.
    private val _flightHistoryAvailability = mutableStateOf(cachedHistoryAvailability())
    private val _briefingAccessAllowed = MutableStateFlow(false)
    private var briefingHistoryResolved = false
    private var briefingPendingHydrated = false
    private var briefingHistoryDenied = briefingHistoryWasDenied(readCache)
    private fun updateBriefingAccess() {
        _briefingAccessAllowed.value = briefingHistoryResolved && briefingPendingHydrated && !briefingHistoryDenied && !briefingPrivateHistoryDenied(readCache)
    }
    private val _briefingMutations = MutableStateFlow<Set<String>>(emptySet())
    private val _state = MutableStateFlow(initialFlightState())
    private val _dashboard = MutableStateFlow(initialDashboard())
    private val _flightStats = MutableStateFlow(initialFlightStats())
    private val _pendingMutations = MutableStateFlow(emptyList<PendingMutation>())
    private val _syncMessage = MutableStateFlow<String?>(null)
    private val _selectedRecapYear = MutableStateFlow<Int?>(null)
    private var recapSelectionGeneration = 0L
    private var recapSessionGeneration = 0L
    private var controllerClosed = false
    private val ownedSessionJobs = MutableStateFlow<Set<Job>>(emptySet())
    private fun sessionActive(generation: Long) = !controllerClosed && generation == recapSessionGeneration

    val state: StateFlow<AddFlightState> = _state.asStateFlow()
    val flightHistoryAvailability: State<FlightHistoryAvailability> = _flightHistoryAvailability
    val mappaHistoryRevision: StateFlow<Long> = _mappaHistoryRevision.asStateFlow()
    val briefingAccessAllowed = _briefingAccessAllowed.asStateFlow()
    val briefingMutations = _briefingMutations.asStateFlow()
    fun canReadFlightBriefing(flightId: String): Boolean =
        !controllerClosed && _briefingAccessAllowed.value && !briefingPrivateHistoryDenied(readCache) && flightId !in _briefingMutations.value &&
            !hasPendingBriefingCorrection(_pendingMutations.value, flightId)
    /** A file handoff must still belong to the complete, current, authorized history shown to the traveller. */
    fun flightHistoryExportGuard(rows: List<SavedFlightOption>): () -> Boolean {
        val session = recapSessionGeneration
        val stamp = readCache.privateReadRevocations.value
        return {
            sessionActive(session) && _flightHistoryAvailability.value.hasKnownTotal &&
                _state.value.savedFlights == rows && !briefingPrivateHistoryDenied(readCache) &&
                (privateFlightProjectionKeys + FLIGHT_BRIEFING_HISTORY_SCOPE).all {
                    !readCache.privateReadDenied(it) && stamp.currentFor(readCache.privateReadRevocations.value, it)
                }
        }
    }
    val dashboard: StateFlow<DashboardUiState> = _dashboard.asStateFlow()
    val flightStats: StateFlow<FlightStatisticsUiState> = _flightStats.asStateFlow()
    val pendingMutations: StateFlow<List<PendingMutation>> = _pendingMutations.asStateFlow()
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()
    val selectedRecapYear: StateFlow<Int?> = _selectedRecapYear.asStateFlow()

    private var originSearchJob: Job? = null
    private var destinationSearchJob: Job? = null
    private var flightSearchJob: Job? = null

    private fun cachedFlightsOrNull(): List<FlightActivityDto>? =
        readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_FLIGHTS) }

    private fun cachedDateOnlyFlightsOrNull(): List<DateOnlyFlightDto>? =
        readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS) }

    private fun cachedFlights(): List<FlightActivityDto> = cachedFlightsOrNull().orEmpty()

    private fun cachedDateOnlyFlights(): List<DateOnlyFlightDto> = cachedDateOnlyFlightsOrNull().orEmpty()

    private fun cachedHistoryAvailability(): FlightHistoryAvailability = when {
        timedHistoryKnown && dateOnlyHistoryKnown -> FlightHistoryAvailability.CACHED
        timedHistoryKnown || dateOnlyHistoryKnown -> FlightHistoryAvailability.PARTIAL
        else -> FlightHistoryAvailability.LOADING
    }

    private fun initialFlightState(): AddFlightState {
        val saved = mergeSavedFlights(cachedFlights(), cachedDateOnlyFlights())
        return if (saved.isEmpty()) AddFlightState() else AddFlightState(savedFlights = saved)
    }

    private fun initialDashboard(): DashboardUiState {
        val cached = readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer()).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_DASHBOARD_SUMMARY) }
        return if (cached != null) DashboardUiState(summary = cached, loading = false) else DashboardUiState(loading = true)
    }

    private fun initialFlightStats(): FlightStatisticsUiState {
        val cached = readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer()).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_FLIGHT_STATISTICS) }
        return if (cached != null) FlightStatisticsUiState(statistics = cached, loading = false) else FlightStatisticsUiState(loading = true)
    }

    /**
     * Bind queued work to the controller session before dispatch. Reads and automatic durable
     * sync jobs are cancelled on disposal. A direct, potentially non-idempotent mutation already
     * in progress is not blindly cancelled after a possible server commit; its reloads are fenced.
     */
    private fun launchForSession(cancelOnClose: Boolean = false, block: suspend CoroutineScope.() -> Unit): Job {
        val generation = recapSessionGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (sessionActive(generation)) block()
        }
        if (cancelOnClose) {
            ownedSessionJobs.update { it + job }
            job.invokeOnCompletion { ownedSessionJobs.update { it - job } }
        }
        if (sessionActive(generation)) job.start() else job.cancel()
        return job
    }

    /** Disposes owned reads, searches and durable sync, not the shared app scope. */
    fun close() {
        controllerClosed = true
        _briefingAccessAllowed.value = false
        recapSessionGeneration++
        recapSelectionGeneration++
        val reads = ownedSessionJobs.value
        ownedSessionJobs.value = emptySet()
        reads.forEach { it.cancel() }
        lateDateReceipt = null
        timedHistorySource?.abort?.invoke(); timedHistorySource = null
        datedHistorySource?.abort?.invoke(); datedHistorySource = null
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        flightSearchJob?.cancel()
    }

    /**
     * Run when the controller's account starts: clears account-scoped state back to what the cache holds, then
     * runs the independent startup requests side by side. The Overview and Flights screens load their own extras
     * through [loadForDestination].
     */
    private var startupRemotePending = false

    suspend fun start(offline: Boolean = false, onStarted: () -> Unit = {}) = coroutineScope {
        close() // discard work launched under the previous session
        controllerClosed = false
        val session = recapSessionGeneration
        historyBaselineEstablished.value = false
        briefingHistoryResolved = false
        briefingPendingHydrated = false
        briefingHistoryDenied = briefingHistoryWasDenied(readCache)
        updateBriefingAccess()
        timedHistoryKnown = cachedFlightsOrNull() != null
        dateOnlyHistoryKnown = cachedDateOnlyFlightsOrNull() != null
        _flightHistoryAvailability.value = cachedHistoryAvailability()
        _state.value = initialFlightState()
        _selectedRecapYear.value = null
        _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.AccountReset)
        readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer()).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_DASHBOARD_SUMMARY) }?.let { cached ->
            _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadSucceeded(cached))
        }
        _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.AccountReset)
        readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer()).takeUnless { readCache.privateReadDenied(OfflineReadCache.KEY_FLIGHT_STATISTICS) }?.let { cached ->
            _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadSucceeded(cached))
        }
        _pendingMutations.value = emptyList()
        _syncMessage.value = null
        startupRemotePending = offline
        onStarted()
        launch {
            if (!sessionActive(session)) return@launch
            refreshPendingMutations()
            if (!offline && sessionActive(session)) launchForSession(cancelOnClose = true) { performOfflineSync() }
        }
        if (!offline) launch { if (sessionActive(session)) loadMyFlights() }
    }

    /** Flags mid-session disconnection so the next online transition re-syncs flights and queued writes once. */
    fun markDisconnected() {
        if (!controllerClosed) startupRemotePending = true
    }

    /** A reconnect belongs to the account session, not the route effect that first noticed it. */
    suspend fun resumeWhenOnline() {
        if (controllerClosed || !startupRemotePending) return
        val session = recapSessionGeneration
        startupRemotePending = false
        val history = launchForSession(cancelOnClose = true) { if (sessionActive(session)) loadMyFlights() }
        val sync = launchForSession(cancelOnClose = true) { if (sessionActive(session)) performOfflineSync() }
        sync.join()
        history.join()
    }

    /** Loads what opening [destination] needs, side by side. */
    suspend fun loadForDestination(destination: AppDestination) = coroutineScope {
        val session = recapSessionGeneration
        loadsOnOpen(destination).forEach { load -> launch { if (sessionActive(session)) runLoads(listOf(load)) } }
    }

    fun dispatch(event: AddFlightEvent) {
        if (controllerClosed) return
        publishFlightState { AddFlightReducer.reduce(it, event) }
    }

    private fun publishFlightState(transform: (AddFlightState) -> AddFlightState): Boolean {
        var changed = false
        _state.update { current -> transform(current).also { changed = it.savedFlights != current.savedFlights } }
        if (changed) markCommittedHistoryMutation()
        return changed
    }

    private fun markCommittedHistoryMutation() { _mappaHistoryRevision.update { it + 1L } }

    fun dismissMessages() {
        _state.value = _state.value.copy(noticeMessage = null, errorMessage = null)
        _syncMessage.value = null
    }

    suspend fun runLoads(loads: List<AppLoad>) {
        val session = recapSessionGeneration
        loads.forEach { load ->
            if (!sessionActive(session)) return
            when (load) {
                AppLoad.FLIGHTS -> loadMyFlights()
                AppLoad.DASHBOARD -> loadDashboardSummary()
                AppLoad.STATISTICS -> loadFlightStatistics()
            }
        }
    }

    fun launchLoads(loads: List<AppLoad>) {
        launchForSession(cancelOnClose = true) { runLoads(loads) }
    }

    /** Only certified mutations invalidate the atlas before the next history response. */
    fun launchLoadsAfterHistoryMutation(loads: List<AppLoad>) {
        if (controllerClosed) return
        markCommittedHistoryMutation()
        launchLoads(loads)
    }

    fun selectRecapYear(year: Int?) {
        if (controllerClosed) return
        if (_selectedRecapYear.value != year) {
            // Previous year's values are not an offline copy of the newly selected year.
            _dashboard.value = DashboardUiState(loading = true)
            _flightStats.value = FlightStatisticsUiState(loading = true)
        }
        _selectedRecapYear.value = year
        val selection = ++recapSelectionGeneration
        val session = recapSessionGeneration
        launchForSession(cancelOnClose = true) {
            if (!sessionActive(session) || selection != recapSelectionGeneration) return@launchForSession
            loadFlightStatistics(yearOverride = year)
            if (!sessionActive(session) || selection != recapSelectionGeneration) return@launchForSession
            loadDashboardSummary(yearOverride = year)
        }
    }

    suspend fun loadDashboardSummary(yearOverride: Int? = _selectedRecapYear.value) {
        if (controllerClosed) return
        val key = OfflineReadCache.KEY_DASHBOARD_SUMMARY
        val scope = if (yearOverride == null) key else "$key:$yearOverride"
        val attempt = readCache.beginPrivateRead(scope)
        val session = recapSessionGeneration
        val selection = recapSelectionGeneration
        fun currentView() = session == recapSessionGeneration && selection == recapSelectionGeneration &&
            yearOverride == _selectedRecapYear.value
        if (currentView()) _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val response = cancellableRunCatching { flightApi.dashboardSummary(timeZoneId = timeZoneId, year = yearOverride) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (session != recapSessionGeneration || !readCache.currentPrivateRead(scope, attempt)) return
        val summary = response.getOrNull()
        if (summary != null) {
            if (!readCache.resolvePrivateRead(scope, attempt, true, if (yearOverride == null) listOf(key) else emptyList())) return
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (session != recapSessionGeneration || !readCache.currentPrivateRead(scope, attempt)) return
            if (yearOverride == null) readCache.save(key, DashboardSummaryDto.serializer(), summary)
            if (currentView()) _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadSucceeded(summary))
        } else {
            val error = strings().text(UiTextWorld.DASHBOARD_ERROR)
            val failure = response.exceptionOrNull()
            val denied = isAuthoritativeDenial(failure)
            val retryable = failure?.let(::isRetryableForOfflineRead) == true
            if (denied || !retryable || (yearOverride == null && readCache.privateReadDenied(key))) {
                if (currentView()) _dashboard.value = DashboardUiState(loading = false, errorMessage = error)
                if (denied && yearOverride == null) {
                    if (readCache.resolvePrivateRead(scope, attempt, false, listOf(key)) &&
                        session == recapSessionGeneration && readCache.currentPrivateRead(scope, attempt)) readCache.remove(key)
                }
            } else if (currentView()) _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadFailed(error))
        }
    }

    suspend fun loadFlightStatistics(yearOverride: Int? = _selectedRecapYear.value) {
        if (controllerClosed) return
        val key = OfflineReadCache.KEY_FLIGHT_STATISTICS
        val scope = if (yearOverride == null) key else "$key:$yearOverride"
        val attempt = readCache.beginPrivateRead(scope)
        val session = recapSessionGeneration
        val selection = recapSelectionGeneration
        fun currentView() = session == recapSessionGeneration && selection == recapSelectionGeneration &&
            yearOverride == _selectedRecapYear.value
        if (currentView()) _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val response = cancellableRunCatching { flightApi.flightStatistics(timeZoneId = timeZoneId, year = yearOverride) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (session != recapSessionGeneration || !readCache.currentPrivateRead(scope, attempt)) return
        val stats = response.getOrNull()
        if (stats != null) {
            if (!readCache.resolvePrivateRead(scope, attempt, true, if (yearOverride == null) listOf(key) else emptyList())) return
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (session != recapSessionGeneration || !readCache.currentPrivateRead(scope, attempt)) return
            if (yearOverride == null) readCache.save(key, FlightStatisticsDto.serializer(), stats)
            if (currentView()) _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadSucceeded(stats))
        } else {
            val error = strings().text(UiTextAviation.FLIGHT_STATS_ERROR)
            val failure = response.exceptionOrNull()
            val denied = isAuthoritativeDenial(failure)
            val retryable = failure?.let(::isRetryableForOfflineRead) == true
            if (denied || !retryable || (yearOverride == null && readCache.privateReadDenied(key))) {
                if (currentView()) _flightStats.value = FlightStatisticsUiState(loading = false, errorMessage = error)
                if (denied && yearOverride == null) {
                    if (readCache.resolvePrivateRead(scope, attempt, false, listOf(key)) &&
                        session == recapSessionGeneration && readCache.currentPrivateRead(scope, attempt)) readCache.remove(key)
                }
            } else if (currentView()) _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadFailed(error))
        }
    }

    suspend fun loadMyFlights() = loadMyFlightsForSession(recapSessionGeneration)

    private suspend fun loadMyFlightsForSession(session: Long) = historyLoadMutex.withLock {
        if (!sessionActive(session)) return@withLock
        if (_flightHistoryAvailability.value == FlightHistoryAvailability.UNAVAILABLE) {
            _flightHistoryAvailability.value = FlightHistoryAvailability.LOADING
        }
        try {
            loadMyFlightsForSessionLocked(session)
        } finally {
            // A current-session cancellation, refused durable grant or superseded read
            // can return before the final availability transition. This synchronous,
            // non-suspending settlement owns the history mutex; it cannot grant a total
            // or change another account's state. Already authorized timed rows remain usable.
            if (sessionActive(session) && _flightHistoryAvailability.value == FlightHistoryAvailability.LOADING) {
                val hasAuthorizedRows = _state.value.savedFlights.any { row ->
                    !readCache.privateReadDenied(if (row.dateOnly) OfflineReadCache.KEY_DATE_ONLY_FLIGHTS else OfflineReadCache.KEY_FLIGHTS)
                }
                val hasAuthorizedLane = (timedHistoryKnown && !readCache.privateReadDenied(OfflineReadCache.KEY_FLIGHTS)) ||
                    (dateOnlyHistoryKnown && !readCache.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
                _flightHistoryAvailability.value = if (hasAuthorizedRows || hasAuthorizedLane)
                    FlightHistoryAvailability.PARTIAL else FlightHistoryAvailability.UNAVAILABLE
                historyStage("SETTLED_" + _flightHistoryAvailability.value.name)
            }
        }
    }
    // A platform read may ignore cancellation while awaiting transport/body delivery.
    // Wait on a session-owned result, not a structured child that foreground timeout
    // must join. A timed-out read can never publish data or clear a denial.
    private suspend fun <T> readHistorySource(dateOnly: Boolean, read: suspend () -> T): Result<T> {
        val previous = if (dateOnly) datedHistorySource else timedHistorySource
        if (previous != null && !previous.job.isCompleted)
            return Result.failure(IllegalStateException("Previous flight history source is still retiring"))
        val result = CompletableDeferred<Result<T>>()
        val reader = launchForSession(cancelOnClose = true) {
            val value = cancellableRunCatching { read() }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            result.complete(value)
        }
        val source = HistorySourceRead(reader) { result.cancel(); reader.cancel() }
        if (dateOnly) datedHistorySource = source else timedHistorySource = source
        reader.invokeOnCompletion { cause ->
            if (cause != null) result.completeExceptionally(cause) else result.cancel()
        }
        try {
            return withTimeoutOrNull(FLIGHT_HISTORY_SOURCE_TIMEOUT_MS) { result.await() }
                ?: Result.failure(IllegalStateException("Flight history source timed out"))
        } finally {
            // A completed result has no pending transport work. Release its DTO
            // and allow the next explicit refresh even before the Job's final callback.
            val finished = result.isCompleted && !result.isCancelled
            // Prevent a late result from being observed and cancel without joining.
            source.abort()
            if (finished || reader.isCompleted) {
                if (dateOnly && datedHistorySource === source) datedHistorySource = null
                if (!dateOnly && timedHistorySource === source) timedHistorySource = null
            }
        }
    }

    private fun historyStage(stage: String) {
        if (platformIsDevEnvironment()) println("TV_HISTORY_STAGE $stage")
    }

    private suspend fun loadMyFlightsForSessionLocked(session: Long) {
        historyStage("START")
        // Each source is independent; a failed refresh must not erase the other source or its cached rows.
        val timedKey = OfflineReadCache.KEY_FLIGHTS
        val dateKey = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val briefingAttempt = readCache.beginPrivateRead(FLIGHT_BRIEFING_HISTORY_SCOPE)
        // Older installs may have only the compatibility marker or a source-specific
        // denial. Establish the durable pair before a successful single source can
        // lift its own marker and expose an old briefing after another restart.
        if (briefingHistoryWasDenied(readCache) && !readCache.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE)) {
            briefingHistoryDenied = true
            updateBriefingAccess()
            setBriefingHistoryDenied(readCache, true)
            if (!readCache.resolvePrivateRead(
                    FLIGHT_BRIEFING_HISTORY_SCOPE, briefingAttempt, false,
                    listOf(OfflineReadCache.KEY_FLIGHT_BRIEFINGS),
                )) return
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!sessionActive(session)) return
        }
        val timedAttempt = readCache.beginPrivateRead(timedKey)
        historyStage("TIMED_READ")
        val timed = readHistorySource(dateOnly = false) { flightApi.myFlights() }
        historyStage(if (timed.isSuccess) "TIMED_OK" else "TIMED_FAILED")
        val timedRecovery = readCache.privateReadDenied(timedKey) || readCache.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!sessionActive(session)) return
        // An authoritative rejection must take effect before the independent date-only source returns.
        val historyError = timed.exceptionOrNull()
        if (isAuthoritativeDenial(historyError)) {
            briefingHistoryDenied = true
            updateBriefingAccess()
            setBriefingHistoryDenied(readCache, true)
            timedHistoryKnown = false
            publishFlightState { AddFlightReducer.reduce(it, FlightsLoaded(it.savedFlights.filter { row -> row.dateOnly })) }
            _flightHistoryAvailability.value = cachedHistoryAvailability()
            if (!readCache.resolvePrivateRead(
                    timedKey, timedAttempt, false, listOf(timedKey, OfflineReadCache.KEY_FLIGHT_BRIEFINGS),
                    relatedDenial = FLIGHT_BRIEFING_HISTORY_SCOPE to briefingAttempt,
                )) return
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!sessionActive(session)) return
            persistBriefingHistoryDenial(readCache)
        } else if (timed.isSuccess && !readCache.grantTimedFlightHistory(timedAttempt, timed.getOrThrow())) return
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!sessionActive(session)) return
        if (!readCache.currentPrivateRead(timedKey, timedAttempt)) return
        // A cold list can show freshly authorized timed rows while the independent
        // historical source/receipt is pending. Do not expose a recovered denial,
        // a changed cached historical month, a total, or any offline receipt early.
        historyStage("TIMED_CHECKED")
        val freshTimedRows = timed.getOrNull()?.takeIf { it.isNotEmpty() }
        if (freshTimedRows != null && !timedRecovery && !readCache.privateReadDenied(timedKey) &&
            _flightHistoryAvailability.value == FlightHistoryAvailability.LOADING && _state.value.savedFlights.isEmpty()) {
            timedHistoryKnown = true
            val publishTimed: (AddFlightState) -> AddFlightState = { current ->
                AddFlightReducer.reduce(current, FlightsLoaded(freshTimedRows.map { it.toSavedOption() }))
            }
            // Startup hydration establishes the baseline. A later successful retry, however,
            // changes already-observed history at this early publication, not at final hydration.
            if (historyBaselineEstablished.value) publishFlightState(publishTimed)
            else _state.update(publishTimed)
        }
        // Retire the previous generation before opening a new date-only attempt.
        lateDateReceipt?.cancel()
        lateDateReceipt = null
        val dateAttempt = readCache.beginPrivateRead(dateKey)
        historyStage("DATE_READ")
        val dates = readHistorySource(dateOnly = true) { flightApi.myDateOnlyFlights() }
        historyStage(if (dates.isSuccess) "DATE_OK" else "DATE_FAILED")
        val dateRecovery = readCache.privateReadDenied(dateKey) || readCache.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!sessionActive(session)) return
        val dateError = dates.exceptionOrNull()
        if (isAuthoritativeDenial(dateError)) {
            briefingHistoryDenied = true
            updateBriefingAccess()
            setBriefingHistoryDenied(readCache, true)
            dateOnlyHistoryKnown = false
            publishFlightState { AddFlightReducer.reduce(it, FlightsLoaded(it.savedFlights.filterNot { row -> row.dateOnly })) }
            _flightHistoryAvailability.value = cachedHistoryAvailability()
            if (!readCache.resolvePrivateRead(
                    dateKey, dateAttempt, false, listOf(dateKey, OfflineReadCache.KEY_FLIGHT_BRIEFINGS),
                    relatedDenial = FLIGHT_BRIEFING_HISTORY_SCOPE to briefingAttempt,
                )) return
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!sessionActive(session)) return
            persistBriefingHistoryDenial(readCache)
        } else if (dates.isSuccess && !readCache.grantDateOnlyFlightHistory(dateAttempt, dates.getOrThrow())) return
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!sessionActive(session)) return
        if (!readCache.currentPrivateRead(timedKey, timedAttempt) ||
            !readCache.currentPrivateRead(dateKey, dateAttempt)) return
        historyStage("DATE_CHECKED")
        timed.getOrNull()?.let { flights ->
            if (!timedRecovery) readCache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), flights)
            pruneFlightBriefings(readCache, flights)
        }
        historyStage("TIMED_CACHE_DONE")
        dates.getOrNull()?.let { flights ->
            if (!dateRecovery) readCache.saveDateOnlyHistory(flights, ownerCurrent = { sessionActive(session) }) { observe ->
                launchForSession(cancelOnClose = true) { observe() }.also { lateDateReceipt = it }
            }
            if (!sessionActive(session)) return
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!sessionActive(session)) return
        if (!readCache.currentPrivateRead(timedKey, timedAttempt) ||
            !readCache.currentPrivateRead(dateKey, dateAttempt)) return
        historyStage("DATE_CACHE_DONE")
        // A superseded persistence attempt must not establish a known total.
        timedHistoryKnown = timedHistoryKnown || timed.isSuccess
        dateOnlyHistoryKnown = dateOnlyHistoryKnown || dates.isSuccess
        var historyChanged = false
        _state.update { current ->
            val timedRows = timed.getOrNull()?.map { it.toSavedOption() } ?: current.savedFlights.filterNot { it.dateOnly }.takeUnless { readCache.privateReadDenied(timedKey) }.orEmpty()
            val dateRows = dates.getOrNull()?.map { it.toSavedOption() } ?: current.savedFlights.filter { it.dateOnly }.takeUnless { readCache.privateReadDenied(dateKey) }.orEmpty()
            val rows = if (dateRows.isEmpty()) timedRows else (timedRows + dateRows).sortedByDescending {
                (it.actualDepartureLocal ?: it.scheduledDepartureLocal).orEmpty().take(10)
            }
            historyChanged = rows != current.savedFlights
            AddFlightReducer.reduce(current, FlightsLoaded(rows))
        }
        if (historyBaselineEstablished.value && historyChanged) markCommittedHistoryMutation()
        historyBaselineEstablished.value = true
        if (timed.isSuccess && dates.isSuccess) {
            val granted = !readCache.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE) ||
                readCache.grantFlightBriefingHistory(
                    briefingAttempt, timedAttempt, dateAttempt, timed.getOrThrow(), dates.getOrThrow(),
                )
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!sessionActive(session) || !readCache.currentPrivateRead(timedKey, timedAttempt) ||
                !readCache.currentPrivateRead(dateKey, dateAttempt) ||
                !readCache.currentPrivateRead(FLIGHT_BRIEFING_HISTORY_SCOPE, briefingAttempt)) return
            if (granted && !briefingPrivateHistoryDenied(readCache)) {
                briefingHistoryDenied = false
                setBriefingHistoryDenied(readCache, false)
            }
        }
        briefingHistoryResolved = briefingHistoryResolved || readCache.privateFlightHistoryStorageAvailable ||
            (timed.isSuccess && dates.isSuccess)
        updateBriefingAccess()
        _flightHistoryAvailability.value = when {
            timed.isSuccess && dates.isSuccess -> FlightHistoryAvailability.READY
            timedHistoryKnown && dateOnlyHistoryKnown -> FlightHistoryAvailability.CACHED
            timedHistoryKnown || dateOnlyHistoryKnown || _state.value.savedFlights.isNotEmpty() -> FlightHistoryAvailability.PARTIAL
            else -> FlightHistoryAvailability.UNAVAILABLE
        }
        historyStage("SETTLED_" + _flightHistoryAvailability.value.name)
    }

    fun onOriginChanged(value: String) {
        // A text field may deliver an unchanged value on focus/IME reconciliation.
        // Do not discard a valid selection or restart an already-current search.
        val current = _state.value
        if (value == current.originInput && (originSearchJob?.isActive == true ||
                flightSearchJob?.isActive == true || current.originOptions.isNotEmpty() || current.selectedOrigin != null ||
                (FlightNumberInput.isFlightNumber(value) && current.phase in setOf(FlightSearchPhase.RESULTS, FlightSearchPhase.EMPTY)))) return
        flightSearchJob?.cancel(); dispatch(OriginInputChanged(value)); searchAirports(value, true)
    }

    fun onDestinationChanged(value: String) {
        val current = _state.value
        if (value == current.destinationInput && (destinationSearchJob?.isActive == true ||
                current.destinationOptions.isNotEmpty() || current.selectedDestination != null)) return
        flightSearchJob?.cancel(); dispatch(DestinationInputChanged(value)); searchAirports(value, false)
    }

    fun reverseRoute() {
        // Pending lookups answer for the old direction.
        originSearchJob?.cancel(); destinationSearchJob?.cancel(); flightSearchJob?.cancel()
        dispatch(RouteReversed)
    }

    fun onDepartureDateChanged(value: String) {
        val current = _state.value
        // The date picker/IME may reconcile an unchanged value. Do not cancel a
        // by-number lookup already in flight, or clear its completed results.
        if (value == current.departureDate && FlightNumberInput.isFlightNumber(current.originInput) &&
            (flightSearchJob?.isActive == true || current.phase in setOf(FlightSearchPhase.RESULTS, FlightSearchPhase.EMPTY))) return
        flightSearchJob?.cancel(); dispatch(DepartureDateChanged(value))
        if (FlightNumberInput.isFlightNumber(_state.value.originInput)) searchByNumber()
    }

    fun searchByNumber() {
        flightSearchJob?.cancel()
        val current = _state.value
        if (current.departureDate.isBlank()) return // look up the number when a date is chosen
        val request = FlightNumberSearchRequest(FlightNumberInput.normalize(current.originInput), current.departureDate)
        val session = recapSessionGeneration
        fun stillCurrent(): Boolean {
            val state = _state.value
            return sessionActive(session) && FlightNumberInput.isFlightNumber(state.originInput) &&
                FlightNumberInput.normalize(state.originInput) == request.flightNumber && state.departureDate == request.departureDate
        }
        dispatch(SearchStarted)
        flightSearchJob = launchForSession(cancelOnClose = true) {
            delay(300)
            if (!stillCurrent()) return@launchForSession
            runCatching {
                val found = flightApi.searchFlightsByNumber(request)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                found.map { it.toOption(strings()) }
            }.onSuccess { found -> if (stillCurrent()) dispatch(SearchCompleted(found)) }
                .onFailure { error ->
                    // A noncooperative transport can throw after cancellation. The
                    // criteria may have returned to the same number/date/session.
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (error !is CancellationException && stillCurrent()) dispatch(SearchFailed(strings().text(UiText.GENERIC_ERROR)))
                }
        }
    }

    fun searchAirports(query: String, origin: Boolean) {
        val normalized = query.trim()
        if (origin) originSearchJob?.cancel() else destinationSearchJob?.cancel()
        if (origin && FlightNumberInput.isFlightNumber(normalized)) { searchByNumber(); return }
        if (normalized.length < 2) return
        val stillCurrent = {
            if (origin) _state.value.originInput.trim().equals(normalized, ignoreCase = true)
            else _state.value.destinationInput.trim().equals(normalized, ignoreCase = true)
        }
        val job = launchForSession(cancelOnClose = true) {
            delay(220) // Debounce keystrokes; the server remains the source of truth.
            runCatching { flightApi.searchAirports(normalized) }
                .onSuccess { airports ->
                    if (stillCurrent()) {
                        val options = airports.mapNotNull(AirportDto::toOption)
                        dispatch(if (origin) OriginOptionsLoaded(options) else DestinationOptionsLoaded(options))
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) return@onFailure
                    val local = airportFallback(normalized) // on-device copy when the server is unreachable
                    if (local.isEmpty()) dispatch(OperationFailed(strings().text(UiText.GENERIC_ERROR)))
                    else if (stillCurrent()) dispatch(if (origin) OriginOptionsLoaded(local) else DestinationOptionsLoaded(local))
                }
        }
        if (origin) originSearchJob = job else destinationSearchJob = job
    }

    fun executeSearch() {
        flightSearchJob?.cancel()
        val current = _state.value
        val origin = current.selectedOrigin ?: run { dispatch(OperationFailed(strings().text(UiTextWorld.SELECT_ORIGIN))); return }
        val destination = current.selectedDestination ?: run { dispatch(OperationFailed(strings().text(UiTextWorld.SELECT_DESTINATION))); return }
        val request = runCatching {
            FlightSearchQuery(origin.iataCode, destination.iataCode, current.departureDate)
            FlightSearchRequest(origin.iataCode, destination.iataCode, current.departureDate)
        }.getOrElse { dispatch(OperationFailed(strings().text(UiText.CHECK_SEARCH))); return }

        val criteriaKey = Triple(request.originIata, request.destinationIata, request.departureDate)
        val stillCurrent = {
            Triple(_state.value.selectedOrigin?.iataCode, _state.value.selectedDestination?.iataCode, _state.value.departureDate) == criteriaKey
        }
        dispatch(SearchStarted)
        flightSearchJob = launchForSession(cancelOnClose = true) {
            runCatching { flightApi.searchFlights(request) }
                .onSuccess { candidates ->
                    if (stillCurrent()) dispatch(SearchCompleted(candidates.map { it.toOption(strings()) }))
                }
                .onFailure { error ->
                    if (error !is CancellationException && stillCurrent()) dispatch(SearchFailed(strings().text(UiText.GENERIC_ERROR)))
                }
        }
    }

    fun addFlight(option: FlightOption) {
        if (controllerClosed) return
        val session = recapSessionGeneration
        dispatch(SelectionStarted(option.candidateId))
        launchForSession {
            runCatching { flightApi.selectFlight(SelectFlightRequest(option.providerCode, option.candidateId)) }
                .onSuccess { saved ->
                    if (!sessionActive(session)) return@onSuccess
                    val savedFlight = saved.toSavedOption()
                    val changed = publishFlightState { current ->
                        AddFlightReducer.reduce(current, FlightSaved(savedFlight)).copy(
                            noticeMessage = strings().text(UiTextAviation.FLIGHT_ADDED, savedFlight.flightNumber),
                        )
                    }
                    if (!changed) markCommittedHistoryMutation()
                    runLoads(reloadsAfterFlightChange())
                }
                .onFailure { error ->
                    if (!sessionActive(session)) return@onFailure
                    if (isRetryableForOffline(error)) {
                        val payload = FlightSelectionOfflinePayload(option.providerCode, option.candidateId)
                        outbox.enqueue(
                            mutationType = "FLIGHT_SELECT",
                            payloadJson = Json.encodeToString(payload),
                            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                        )
                        _pendingMutations.value = outbox.pending()
                        _state.value = _state.value.copy(
                            phase = FlightSearchPhase.RESULTS,
                            noticeMessage = strings().text(UiTextAviation.FLIGHT_CORRECTION_QUEUED),
                            errorMessage = null
                        )
                    } else {
                        dispatchFailure(error)
                    }
                }
        }
    }

    /** Server refusal: its localized message (e.g. which activity overlaps) and the support code, never raw internals. */
    private fun dispatchFailure(error: Throwable) {
        val shown = userFacingError(error, strings().text(UiText.GENERIC_ERROR))
        dispatch(OperationFailed(shown.message, shown.supportCode))
    }

    suspend fun refreshPendingMutations() {
        val session = recapSessionGeneration
        if (!sessionActive(session)) return
        val pending = outbox.pending()
        if (!sessionActive(session)) return
        _pendingMutations.value = pending
        briefingPendingHydrated = true
        updateBriefingAccess()
    }

    suspend fun performOfflineSync(explicitManualFlightId: String? = null): SyncSummary {
        val session = recapSessionGeneration
        if (!sessionActive(session)) throw CancellationException("controller session closed")
        val summary = if (explicitManualFlightId == null) syncOffline() else offlineSync.syncOnce(explicitManualFlightId)
        if (!sessionActive(session)) return summary
        refreshPendingMutations()
        if (!sessionActive(session)) return summary
        if (summary.applied > 0 || summary.conflicts > 0 || summary.discarded > 0) onOfflineSynced()
        if (!sessionActive(session)) return summary
        _syncMessage.value = syncMessage(summary).render(strings())
        runLoads(reloadsAfterSync(summary))
        return summary
    }

    fun saveFlightCorrection(flight: SavedFlightOption, input: FlightCompletionInput) {
        if (controllerClosed) return
        val session = recapSessionGeneration
        if (flight.id in _briefingMutations.value) return
        _briefingMutations.update { it + flight.id }
        forgetFlightBriefing(readCache, flight.id)
        val status = if (input.actualDestinationIata.isBlank()) "COMPLETED" else "DIVERTED"
        val request = FlightCorrectionRequestDto(
            expectedVersion = flight.rowVersion,
            status = status,
            actualDeparture = FlightMomentInputDto(input.actualDepartureLocal, flight.actualDepartureZone ?: flight.departureZone, input.actualDepartureOffset),
            actualArrival = FlightMomentInputDto(input.actualArrivalLocal, input.arrivalZone, input.actualArrivalOffset),
            actualAircraftRegistration = input.aircraftRegistration.takeIf(String::isNotBlank),
            actualDestinationIata = input.actualDestinationIata.takeIf(String::isNotBlank)
        )
        launchForSession {
            try {
                runCatching { flightApi.correctFlight(flight.id, request) }
                    .onSuccess {
                        if (!sessionActive(session)) return@onSuccess
                        _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CORRECTION_SAVED), errorMessage = null)
                        markCommittedHistoryMutation()
                        runLoads(reloadsAfterFlightChange())
                    }
                    .onFailure { error ->
                        if (!sessionActive(session)) return@onFailure
                        val isRetryable = error !is ApiCallException || error.statusCode == 429 || error.statusCode >= 500
                        if (isRetryable) {
                            val payload = FlightCorrectionSyncPayload(flight.id, request)
                            outbox.enqueue(
                                mutationType = "FLIGHT_MANUAL_CORRECTION",
                                payloadJson = Json.encodeToString(payload),
                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                                baseVersion = flight.rowVersion
                            )
                            refreshPendingMutations()
                            _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CORRECTION_QUEUED), errorMessage = null)
                        } else dispatchFailure(error)
                    }
            } finally {
                forgetFlightBriefing(readCache, flight.id)
                _briefingMutations.update { it - flight.id }
            }
        }
    }

    fun cancelFlight(flight: SavedFlightOption) {
        if (controllerClosed) return
        val session = recapSessionGeneration
        if (flight.id in _briefingMutations.value) return
        _briefingMutations.update { it + flight.id }
        forgetFlightBriefing(readCache, flight.id)
        val request = FlightCorrectionRequestDto(expectedVersion = flight.rowVersion, status = "CANCELLED")
        launchForSession {
            try {
                runCatching { flightApi.correctFlight(flight.id, request) }
                    .onSuccess {
                        if (!sessionActive(session)) return@onSuccess
                        markCommittedHistoryMutation()
                        runLoads(reloadsAfterFlightChange())
                        if (!sessionActive(session)) return@onSuccess
                        _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CANCELLED), errorMessage = null)
                    }
                    .onFailure { error ->
                        if (!sessionActive(session)) return@onFailure
                        val isRetryable = error !is ApiCallException || error.statusCode == 429 || error.statusCode >= 500
                        if (isRetryable) {
                            val payload = FlightCorrectionSyncPayload(flight.id, request)
                            outbox.enqueue("FLIGHT_MANUAL_CORRECTION", Json.encodeToString(payload), Clock.System.now().toEpochMilliseconds(), flight.rowVersion)
                            refreshPendingMutations()
                            _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CANCELLATION_QUEUED), errorMessage = null)
                        } else dispatchFailure(error)
                    }
            } finally {
                forgetFlightBriefing(readCache, flight.id)
                _briefingMutations.update { it - flight.id }
            }
        }
    }
}

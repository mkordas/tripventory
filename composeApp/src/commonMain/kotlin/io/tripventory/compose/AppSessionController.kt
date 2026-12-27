package io.tripventory.compose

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
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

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
    // The first completed history publication is startup hydration, even with cached/partial rows.
    private val historyBaselineEstablished = MutableStateFlow(false)
    private val _mappaHistoryRevision = MutableStateFlow(0L)
    private val _flightHistoryAvailability = MutableStateFlow(cachedHistoryAvailability())
    private val _briefingAccessAllowed = MutableStateFlow(false)
    private var briefingHistoryResolved = false
    private var briefingPendingHydrated = false
    private var briefingHistoryDenied = briefingHistoryWasDenied(readCache)
    private fun updateBriefingAccess() {
        _briefingAccessAllowed.value = briefingHistoryResolved && briefingPendingHydrated && !briefingHistoryDenied
    }
    private val _briefingMutations = MutableStateFlow<Set<String>>(emptySet())
    private val _state = MutableStateFlow(initialFlightState())
    private val _dashboard = MutableStateFlow(initialDashboard())
    private val _flightStats = MutableStateFlow(initialFlightStats())
    private val _pendingMutations = MutableStateFlow(emptyList<PendingMutation>())
    private val _syncMessage = MutableStateFlow<String?>(null)
    private val _selectedRecapYear = MutableStateFlow<Int?>(null)

    val state: StateFlow<AddFlightState> = _state.asStateFlow()
    val flightHistoryAvailability: StateFlow<FlightHistoryAvailability> = _flightHistoryAvailability.asStateFlow()
    val mappaHistoryRevision: StateFlow<Long> = _mappaHistoryRevision.asStateFlow()
    val briefingAccessAllowed = _briefingAccessAllowed.asStateFlow()
    val briefingMutations = _briefingMutations.asStateFlow()
    fun canReadFlightBriefing(flightId: String): Boolean =
        _briefingAccessAllowed.value && flightId !in _briefingMutations.value &&
            !hasPendingBriefingCorrection(_pendingMutations.value, flightId)
    val dashboard: StateFlow<DashboardUiState> = _dashboard.asStateFlow()
    val flightStats: StateFlow<FlightStatisticsUiState> = _flightStats.asStateFlow()
    val pendingMutations: StateFlow<List<PendingMutation>> = _pendingMutations.asStateFlow()
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()
    val selectedRecapYear: StateFlow<Int?> = _selectedRecapYear.asStateFlow()

    private var originSearchJob: Job? = null
    private var destinationSearchJob: Job? = null
    private var flightSearchJob: Job? = null

    private fun cachedFlightsOrNull(): List<FlightActivityDto>? =
        readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))

    private fun cachedDateOnlyFlightsOrNull(): List<DateOnlyFlightDto>? =
        readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))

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
        val cached = readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer())
        return if (cached != null) DashboardUiState(summary = cached, loading = false) else DashboardUiState(loading = true)
    }

    private fun initialFlightStats(): FlightStatisticsUiState {
        val cached = readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer())
        return if (cached != null) FlightStatisticsUiState(statistics = cached, loading = false) else FlightStatisticsUiState(loading = true)
    }

    /** Cancels this controller's searches. */
    fun close() {
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        flightSearchJob?.cancel()
    }

    /**
     * Run when the controller's account starts: clears account-scoped state back to what the cache holds, then
     * runs the independent startup requests side by side. The Overview and Flights screens load their own extras
     * through [loadForDestination].
     */
    suspend fun start() = coroutineScope {
        close() // searches started under the previous user's token
        historyLoadMutex.withLock { historyBaselineEstablished.value = false }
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
        readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer())?.let { cached ->
            _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadSucceeded(cached))
        }
        _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.AccountReset)
        readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer())?.let { cached ->
            _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadSucceeded(cached))
        }
        _pendingMutations.value = emptyList()
        _syncMessage.value = null
        launch { loadMyFlights() }
        launch {
            refreshPendingMutations()
            scope.launch { performOfflineSync() }
        }
    }

    /** Loads what opening [destination] needs, side by side. */
    suspend fun loadForDestination(destination: AppDestination) = coroutineScope {
        loadsOnOpen(destination).forEach { load -> launch { runLoads(listOf(load)) } }
    }

    fun dispatch(event: AddFlightEvent) {
        publishFlightState { AddFlightReducer.reduce(it, event) }
    }

    /** Direct edits are real footprint changes, even before the first history response. */
    private fun publishFlightState(transform: (AddFlightState) -> AddFlightState): Boolean {
        var changed = false
        _state.update { current ->
            transform(current).also { changed = it.savedFlights != current.savedFlights }
        }
        if (changed) markCommittedHistoryMutation()
        return changed
    }

    fun dismissMessages() {
        _state.value = _state.value.copy(noticeMessage = null, errorMessage = null)
        _syncMessage.value = null
    }

    suspend fun runLoads(loads: List<AppLoad>) {
        loads.forEach { load ->
            when (load) {
                AppLoad.FLIGHTS -> loadMyFlights()
                AppLoad.DASHBOARD -> loadDashboardSummary()
                AppLoad.STATISTICS -> loadFlightStatistics()
            }
        }
    }

    fun launchLoads(loads: List<AppLoad>) {
        scope.launch { runLoads(loads) }
    }

    /** Called only after a committed flight edit, never for startup/read Retry. */
    fun launchLoadsAfterHistoryMutation(loads: List<AppLoad>) {
        markCommittedHistoryMutation()
        launchLoads(loads)
    }

    private fun markCommittedHistoryMutation() {
        // A certified success is a real invalidation even if startup already
        // published its rows. Later reads still compare rows independently:
        // an identical follow-up is silent, a distinct intervening edit is not.
        _mappaHistoryRevision.update { it + 1L }
    }

    fun selectRecapYear(year: Int?) {
        _selectedRecapYear.value = year
        scope.launch { loadFlightStatistics(yearOverride = year); loadDashboardSummary(yearOverride = year) }
    }

    suspend fun loadDashboardSummary(yearOverride: Int? = _selectedRecapYear.value) {
        _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        runCatching { flightApi.dashboardSummary(timeZoneId = timeZoneId, year = yearOverride) }
            .onSuccess { summary ->
                if (yearOverride == null) {
                    readCache.save(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer(), summary)
                }
                _dashboard.value = DashboardReducer.reduce(_dashboard.value, DashboardEvent.LoadSucceeded(summary))
            }
            .onFailure {
                _dashboard.value = DashboardReducer.reduce(
                    _dashboard.value,
                    DashboardEvent.LoadFailed(strings().text(UiTextWorld.DASHBOARD_ERROR))
                )
            }
    }

    suspend fun loadFlightStatistics(yearOverride: Int? = _selectedRecapYear.value) {
        _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        runCatching { flightApi.flightStatistics(timeZoneId = timeZoneId, year = yearOverride) }
            .onSuccess { stats ->
                if (yearOverride == null) {
                    readCache.save(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer(), stats)
                }
                _flightStats.value = FlightStatisticsReducer.reduce(_flightStats.value, FlightStatisticsEvent.LoadSucceeded(stats))
            }
            .onFailure {
                _flightStats.value = FlightStatisticsReducer.reduce(
                    _flightStats.value,
                    FlightStatisticsEvent.LoadFailed(strings().text(UiTextAviation.FLIGHT_STATS_ERROR))
                )
            }
    }

    suspend fun loadMyFlights() = historyLoadMutex.withLock {
        if (_flightHistoryAvailability.value == FlightHistoryAvailability.UNAVAILABLE) {
            _flightHistoryAvailability.value = FlightHistoryAvailability.LOADING
        }
        // Each source is independent for transient/offline failures; a retryable error must not erase
        // the other source or its cached rows. An authoritative non-retryable rejection fails closed.
        val timed = runCatching { flightApi.myFlights() }.onFailure { if (it is CancellationException) throw it }
        val timedError = timed.exceptionOrNull()
        val timedDenied = timedError != null && !isRetryableForOffline(timedError)
        if (timedDenied) {
            briefingHistoryDenied = true
            updateBriefingAccess()
            readCache.remove(OfflineReadCache.KEY_FLIGHTS)
            timedHistoryKnown = false
            _state.update { current ->
                AddFlightReducer.reduce(current, FlightsLoaded(current.savedFlights.filter { it.dateOnly }))
            }
            if (_flightHistoryAvailability.value.hasKnownTotal) {
                _flightHistoryAvailability.value = FlightHistoryAvailability.LOADING
            }
            persistBriefingHistoryDenial(readCache)
        }
        val dates = runCatching { flightApi.myDateOnlyFlights() }.onFailure { if (it is CancellationException) throw it }
        val datesError = dates.exceptionOrNull()
        val datesDenied = datesError != null && !isRetryableForOffline(datesError)
        if (datesDenied) {
            briefingHistoryDenied = true
            updateBriefingAccess()
            readCache.remove(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS)
            dateOnlyHistoryKnown = false
            _state.update { current ->
                AddFlightReducer.reduce(current, FlightsLoaded(current.savedFlights.filterNot { it.dateOnly }))
            }
            if (_flightHistoryAvailability.value.hasKnownTotal) {
                _flightHistoryAvailability.value = FlightHistoryAvailability.LOADING
            }
            persistBriefingHistoryDenial(readCache)
        }
        timed.getOrNull()?.let { flights ->
            readCache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), flights)
            pruneFlightBriefings(readCache, flights)
            timedHistoryKnown = true
        }
        dates.getOrNull()?.let { flights ->
            val serializer = ListSerializer(DateOnlyFlightDto.serializer())
            val changed = cachedDateOnlyFlightsOrNull() != flights
            val stored = readCache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, serializer, flights)
            // A successful IndexedDB enqueue does not mean the new history survives immediate reload.
            // Publish the refreshed date only after the changed cache generation has finished flushing.
            // A failed cache write still exposes authoritative server data and the existing offline-copy warning.
            if (changed && stored == LocalWriteResult.Stored) {
                readCache.confirmsPersisted(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, serializer, flights)
            }
            dateOnlyHistoryKnown = true
        }
        var historyChanged = false
        _state.update { current ->
            val timedRows = when {
                timedDenied -> emptyList()
                else -> timed.getOrNull()?.map { it.toSavedOption() } ?: current.savedFlights.filterNot { it.dateOnly }
            }
            val dateRows = when {
                datesDenied -> emptyList()
                else -> dates.getOrNull()?.map { it.toSavedOption() } ?: current.savedFlights.filter { it.dateOnly }
            }
            val rows = if (dateRows.isEmpty()) timedRows else (timedRows + dateRows).sortedByDescending {
                (it.actualDepartureLocal ?: it.scheduledDepartureLocal).orEmpty().take(10)
            }
            // A denied source was already cleared above, so compare alone would miss it.
            historyChanged = timedDenied || datesDenied || rows != current.savedFlights
            AddFlightReducer.reduce(current, FlightsLoaded(rows))
        }
        if (historyBaselineEstablished.value && historyChanged) _mappaHistoryRevision.update { it + 1L }
        historyBaselineEstablished.value = true
        if (timed.isSuccess && dates.isSuccess) {
            briefingHistoryDenied = false
            setBriefingHistoryDenied(readCache, false)
        }
        briefingHistoryResolved = true
        updateBriefingAccess()
        _flightHistoryAvailability.value = when {
            timed.isSuccess && dates.isSuccess -> FlightHistoryAvailability.READY
            timedHistoryKnown && dateOnlyHistoryKnown -> FlightHistoryAvailability.CACHED
            timedHistoryKnown || dateOnlyHistoryKnown || _state.value.savedFlights.isNotEmpty() -> FlightHistoryAvailability.PARTIAL
            else -> FlightHistoryAvailability.UNAVAILABLE
        }
    }

    fun onOriginChanged(value: String) {
        // A text field may deliver an unchanged value on focus/IME reconciliation.
        // Do not discard a valid selection or restart an already-current search.
        val current = _state.value
        if (value == current.originInput && (originSearchJob?.isActive == true ||
                flightSearchJob?.isActive == true || current.originOptions.isNotEmpty() || current.selectedOrigin != null)) return
        flightSearchJob?.cancel(); dispatch(OriginInputChanged(value)); searchAirports(value, true)
    }

    fun onDestinationChanged(value: String) {
        val current = _state.value
        if (value == current.destinationInput && (destinationSearchJob?.isActive == true ||
                current.destinationOptions.isNotEmpty() || current.selectedDestination != null)) return
        flightSearchJob?.cancel(); dispatch(DestinationInputChanged(value)); searchAirports(value, false)
    }

    fun onDepartureDateChanged(value: String) {
        flightSearchJob?.cancel(); dispatch(DepartureDateChanged(value))
        if (FlightNumberInput.isFlightNumber(_state.value.originInput)) searchByNumber()
    }

    fun searchByNumber() {
        flightSearchJob?.cancel()
        val number = _state.value.originInput
        if (_state.value.departureDate.isBlank()) return // the number is looked up as soon as a date is chosen
        dispatch(SearchStarted)
        flightSearchJob = scope.launch {
            delay(300)
            runCatching { flightApi.searchFlightsByNumber(FlightNumberSearchRequest(FlightNumberInput.normalize(number), _state.value.departureDate)) }
                .onSuccess { found -> if (_state.value.originInput == number) dispatch(SearchCompleted(found.map { it.toOption(strings()) })) }
                .onFailure { if (it !is CancellationException) dispatch(SearchFailed(strings().text(UiText.GENERIC_ERROR))) }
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
        val job = scope.launch {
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
        flightSearchJob = scope.launch {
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
        dispatch(SelectionStarted(option.candidateId))
        scope.launch {
            runCatching { flightApi.selectFlight(SelectFlightRequest(option.providerCode, option.candidateId)) }
                .onSuccess { saved ->
                    val savedFlight = saved.toSavedOption()
                    val changed = publishFlightState { current ->
                        AddFlightReducer.reduce(current, FlightSaved(savedFlight)).copy(
                            noticeMessage = strings().text(UiTextAviation.FLIGHT_ADDED, savedFlight.flightNumber)
                        )
                    }
                    // Startup may already have published this committed row.
                    if (!changed) markCommittedHistoryMutation()
                    runLoads(reloadsAfterFlightChange())
                }
                .onFailure { error ->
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
        _pendingMutations.value = outbox.pending()
        briefingPendingHydrated = true
        updateBriefingAccess()
    }

    suspend fun performOfflineSync(explicitManualFlightId: String? = null): SyncSummary {
        val summary = if (explicitManualFlightId == null) syncOffline() else offlineSync.syncOnce(explicitManualFlightId)
        refreshPendingMutations()
        if (summary.applied > 0 || summary.conflicts > 0 || summary.discarded > 0) onOfflineSynced()
        _syncMessage.value = syncMessage(summary).render(strings())
        runLoads(reloadsAfterSync(summary))
        return summary
    }

    fun saveFlightCorrection(flight: SavedFlightOption, input: FlightCompletionInput) {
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
        scope.launch {
            try {
                runCatching { flightApi.correctFlight(flight.id, request) }
                    .onSuccess {
                        _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CORRECTION_SAVED), errorMessage = null)
                        markCommittedHistoryMutation()
                        runLoads(reloadsAfterFlightChange())
                    }
                    .onFailure { error ->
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
        if (flight.id in _briefingMutations.value) return
        _briefingMutations.update { it + flight.id }
        forgetFlightBriefing(readCache, flight.id)
        val request = FlightCorrectionRequestDto(expectedVersion = flight.rowVersion, status = "CANCELLED")
        scope.launch {
            try {
                runCatching { flightApi.correctFlight(flight.id, request) }
                    .onSuccess {
                        markCommittedHistoryMutation()
                        runLoads(reloadsAfterFlightChange())
                        _state.value = _state.value.copy(noticeMessage = strings().text(UiTextAviation.FLIGHT_CANCELLED), errorMessage = null)
                    }
                    .onFailure { error ->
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

package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightSearchRequest
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.api.SelectFlightRequest
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationState
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import io.tripventory.shared.domain.AddFlightEvent
import io.tripventory.shared.domain.AddFlightReducer
import io.tripventory.shared.domain.AddFlightState
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.DashboardEvent
import io.tripventory.shared.domain.DashboardReducer
import io.tripventory.shared.domain.DashboardUiState
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.domain.FlightSearchQuery
import io.tripventory.shared.domain.FlightStatisticsEvent
import io.tripventory.shared.domain.FlightStatisticsReducer
import io.tripventory.shared.domain.FlightStatisticsUiState
import io.tripventory.shared.domain.FlightTimelineEvent
import io.tripventory.shared.domain.FlightTimelineFilter
import io.tripventory.shared.domain.FlightTimelineReducer
import io.tripventory.shared.domain.FlightTimelineUiState
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings


private enum class AppDestination(val labelKey: String) {
    OVERVIEW(UiText.NAV_OVERVIEW),
    FLIGHTS(UiText.NAV_FLIGHTS),
    ROAD_TRIPS(UiText.NAV_ROAD_TRIPS),
    PLACES(UiText.NAV_PLACES);
}

@Composable
private fun AppDestinationIcon(destination: AppDestination) {
    when (destination) {
        AppDestination.OVERVIEW -> androidx.compose.material3.Icon(Icons.Filled.Dashboard, contentDescription = null)
        AppDestination.FLIGHTS -> androidx.compose.material3.Icon(Icons.Filled.Flight, contentDescription = null)
        AppDestination.ROAD_TRIPS -> androidx.compose.material3.Icon(Icons.Filled.Route, contentDescription = null)
        AppDestination.PLACES -> androidx.compose.material3.Icon(Icons.Filled.Place, contentDescription = null)
    }
}

@Composable
fun App(
    accessTokenProvider: AccessTokenProvider? = null,
    googleAuthProvider: GoogleAuthProvider? = null,
    languageTag: String = platformLanguageTag(),
    api: FlightApi? = null,
    roadTripApi: RoadTripApi? = null,
    travelDataApi: TravelDataApi? = null,
    locationRecorder: DeviceLocationRecorder? = null,
    airportDirectoryApi: AirportDirectoryApi? = null
) {
    val preferences = remember { Settings() }
    var preferredLanguage by remember { mutableStateOf(preferences.getStringOrNull("tripventory.ui.language") ?: UiLanguages.SYSTEM) }
    val displayLanguage = UiLanguages.fromCode(preferredLanguage, languageTag)
    var loadedLocaleVersion by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(displayLanguage.code) {
        var changed = false
        if (!UiStrings.isLoaded(displayLanguage)) {
            UiStrings.ensureLoaded(displayLanguage)
            changed = true
        }
        if (!TerritoryNames.isLoaded(displayLanguage)) {
            TerritoryNames.ensureLoaded(displayLanguage)
            changed = true
        }
        if (changed) loadedLocaleVersion++
    }
    val uiStrings = remember(displayLanguage.code, loadedLocaleVersion) { UiStrings(displayLanguage) }
    val activeLanguageTag = if (preferredLanguage == UiLanguages.SYSTEM) {
        UiLanguages.supportedTagOrEnglish(languageTag)
    } else displayLanguage.tag
    SideEffect { setPlatformUiLanguageTag(activeLanguageTag) }
    val activeFlightApi = api ?: remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        KtorFlightApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
    }
    val activeRoadTripApi = roadTripApi ?: remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        KtorRoadTripApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
    }
    val activeTravelDataApi = travelDataApi ?: remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        KtorTravelDataApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
    }
    val activeAirportDirectoryApi = airportDirectoryApi ?: remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        KtorAirportDirectoryApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
    }
    // Public reference data, shared by all accounts. Lazy: nothing is read or parsed until the first offline search.
    val airportCatalogue = remember(activeFlightApi) {
        val store = AirportLocalStore(SettingsCacheStorage(preferences))
        AirportOfflineCatalogue(store, AirportCatalogSync({ known -> activeFlightApi.airportSnapshot(known) }, store))
    }
    val strings = uiStrings
    val latestStrings by androidx.compose.runtime.rememberUpdatedState(strings)
    val scope = rememberCoroutineScope()
    val mainListState = rememberLazyListState()
    var showOptionsDialog by remember { mutableStateOf(false) }
    var countryPrefsVersion by remember { mutableIntStateOf(0) }
    val uriHandler = LocalUriHandler.current
    var googleAccount by remember(googleAuthProvider) { mutableStateOf(googleAuthProvider?.currentAccountOrNull()) }
    var googleAuthRestoring by remember(googleAuthProvider) {
        mutableStateOf(googleAuthProvider != null && googleAuthProvider.currentAccountOrNull() == null)
    }
    var googleAuthBusy by remember { mutableStateOf(false) }
    var googleAuthError by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.DisposableEffect(googleAuthProvider) {
        googleAuthProvider?.setOnSessionExpired {
            googleAccount = null
            googleAuthError = latestStrings.text(UiText.AUTH_SESSION_EXPIRED)
        }
        onDispose { googleAuthProvider?.setOnSessionExpired(null) }
    }
    androidx.compose.runtime.LaunchedEffect(googleAuthProvider) {
        if (googleAuthProvider == null) {
            googleAuthRestoring = false
            return@LaunchedEffect
        }
        googleAuthRestoring = true
        val restore = runCatching { googleAuthProvider.restoreSession() }
        googleAccount = restore.getOrNull()
        googleAuthError = restore.exceptionOrNull()?.let { latestStrings.text(UiText.AUTH_FAILED) }
        googleAuthRestoring = false
    }
    if (googleAuthProvider != null && googleAccount == null) {
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
        TripventoryTheme {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("TRIPVENTORY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    Text(strings.text(UiText.APP_TAGLINE), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text(strings.text(UiText.AUTH_DESCRIPTION))
                    LanguagePicker(
                        selectedCode = preferredLanguage,
                        displayLanguage = displayLanguage,
                        strings = strings,
                        onSelected = { code ->
                            preferences.putString("tripventory.ui.language", code)
                            preferredLanguage = code
                            googleAuthError = null
                        }
                    )
                    Spacer(Modifier.height(18.dp))
                    if (googleAuthRestoring) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text(strings.text(UiText.AUTH_RESTORING))
                        }
                    } else {
                        Button(
                            onClick = {
                                googleAuthBusy = true
                                googleAuthError = null
                                scope.launch {
                                    runCatching { googleAuthProvider.signIn(activeLanguageTag) }
                                        .onSuccess { googleAccount = it }
                                        .onFailure { googleAuthError = strings.text(UiText.AUTH_FAILED) }
                                    googleAuthBusy = false
                                }
                            },
                            enabled = !googleAuthBusy,
                            modifier = Modifier.fillMaxWidth().testTag("google-sign-in-button")
                        ) {
                            if (googleAuthBusy) CircularProgressIndicator() else Text(strings.text(UiText.AUTH_CONTINUE_GOOGLE))
                        }
                    }
                    googleAuthError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        }
        return
    }
    val tokenProvider = googleAuthProvider ?: accessTokenProvider
    val accountNamespace = googleAccount?.subject ?: "local"
    val offlineOutbox = remember(accountNamespace) { OfflineOutbox(namespace = accountNamespace) }
    val readCache = remember(accountNamespace) { OfflineReadCache(preferences, namespace = accountNamespace) }
    val offlineTransport = remember(tokenProvider) { KtorOfflineMutationTransport.create(tokenProvider) }
    val offlineSync = remember(offlineOutbox, offlineTransport) { OfflineSyncEngine(offlineOutbox, offlineTransport) }
    var pendingMutations by remember { mutableStateOf(emptyList<PendingMutation>()) }
    var syncMessage by remember { mutableStateOf<String?>(null) }
    var state by remember(accountNamespace) {
        val cachedFlights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        mutableStateOf(
            if (cachedFlights.isEmpty()) AddFlightState()
            else AddFlightState(savedFlights = cachedFlights.map { it.toSavedOption() })
        )
    }
    var dashboardState by remember(accountNamespace) {
        val cachedSummary = readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer())
        mutableStateOf(
            if (cachedSummary != null) DashboardUiState(summary = cachedSummary, loading = false)
            else DashboardUiState(loading = true)
        )
    }
    var flightStatsState by remember(accountNamespace) {
        val cachedStats = readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer())
        mutableStateOf(
            if (cachedStats != null) FlightStatisticsUiState(statistics = cachedStats, loading = false)
            else FlightStatisticsUiState(loading = true)
        )
    }
    var selectedRecapYear by remember { mutableStateOf<Int?>(null) }
    var flightTimelineState by remember { mutableStateOf(FlightTimelineUiState(loading = true)) }
    var selectedDestination by remember { mutableStateOf(AppDestination.FLIGHTS) }
    var originSearchJob by remember { mutableStateOf<Job?>(null) }
    var destinationSearchJob by remember { mutableStateOf<Job?>(null) }
    var flightSearchJob by remember { mutableStateOf<Job?>(null) }

    fun dispatch(event: AddFlightEvent) {
        state = AddFlightReducer.reduce(state, event)
    }

    suspend fun loadDashboardSummary(yearOverride: Int? = selectedRecapYear) {
        dashboardState = DashboardReducer.reduce(dashboardState, DashboardEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        runCatching { activeFlightApi.dashboardSummary(timeZoneId = timeZoneId, year = yearOverride) }
            .onSuccess { summary ->
                if (yearOverride == null) {
                    readCache.save(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer(), summary)
                }
                dashboardState = DashboardReducer.reduce(
                    dashboardState,
                    DashboardEvent.LoadSucceeded(summary)
                )
            }
            .onFailure {
                dashboardState = DashboardReducer.reduce(
                    dashboardState,
                    DashboardEvent.LoadFailed(latestStrings.text(UiText.DASHBOARD_ERROR))
                )
            }
    }

    suspend fun loadFlightStatistics(yearOverride: Int? = selectedRecapYear) {
        flightStatsState = FlightStatisticsReducer.reduce(flightStatsState, FlightStatisticsEvent.LoadStarted)
        val timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        runCatching { activeFlightApi.flightStatistics(timeZoneId = timeZoneId, year = yearOverride) }
            .onSuccess { stats ->
                if (yearOverride == null) {
                    readCache.save(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer(), stats)
                }
                flightStatsState = FlightStatisticsReducer.reduce(
                    flightStatsState,
                    FlightStatisticsEvent.LoadSucceeded(stats)
                )
            }
            .onFailure {
                flightStatsState = FlightStatisticsReducer.reduce(
                    flightStatsState,
                    FlightStatisticsEvent.LoadFailed(latestStrings.text(UiText.FLIGHT_STATS_ERROR))
                )
            }
    }

    suspend fun loadFlightTimeline(
        page: Int = 0,
        append: Boolean = false,
        filterOverride: FlightTimelineFilter? = null
    ) {
        val activeFilter = (filterOverride ?: flightTimelineState.filter).copy(
            timeZoneId = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        )
        flightTimelineState = FlightTimelineReducer.reduce(
            flightTimelineState,
            if (append) FlightTimelineEvent.LoadMoreStarted else FlightTimelineEvent.LoadStarted
        )
        runCatching {
            activeFlightApi.flightTimeline(
                page = page,
                size = flightTimelineState.pageSize,
                year = activeFilter.year,
                timeZoneId = activeFilter.timeZoneId,
                airline = activeFilter.airline,
                airport = activeFilter.airport,
                status = activeFilter.status?.name
            )
        }
            .onSuccess { timelinePage ->
                flightTimelineState = FlightTimelineReducer.reduce(
                    flightTimelineState,
                    FlightTimelineEvent.PageLoaded(timelinePage, append = append)
                )
            }
            .onFailure {
                flightTimelineState = FlightTimelineReducer.reduce(
                    flightTimelineState,
                    FlightTimelineEvent.LoadFailed(latestStrings.text(UiText.FLIGHT_TIMELINE_ERROR), append = append)
                )
            }
    }

    suspend fun loadMyFlights() {
        runCatching { activeFlightApi.myFlights() }
            .onSuccess { flights ->
                readCache.save(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()), flights)
                dispatch(FlightsLoaded(flights.map(FlightActivityDto::toSavedOption)))
            }
            .onFailure {
                if (state.savedFlights.isEmpty()) {
                    dispatch(OperationFailed(strings.text(UiText.GENERIC_ERROR)))
                }
            }
    }

    fun searchAirports(query: String, origin: Boolean) {
        val normalized = query.trim()
        if (origin) originSearchJob?.cancel() else destinationSearchJob?.cancel()
        if (normalized.length < 2) return
        val job = scope.launch {
            delay(220) // Debounce keystrokes; the server remains the source of truth.
            runCatching { activeFlightApi.searchAirports(normalized) }
                .onSuccess { airports ->
                    val stillCurrent = if (origin) state.originInput.equals(normalized, ignoreCase = true)
                    else state.destinationInput.equals(normalized, ignoreCase = true)
                    if (stillCurrent) {
                        val options = airports.mapNotNull(AirportDto::toOption)
                        dispatch(if (origin) OriginOptionsLoaded(options) else DestinationOptionsLoaded(options))
                    }
                }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) return@onFailure
                    // Offline or the server is unreachable: fall back to the on-device airport copy, if one was downloaded.
                    val local = runCatching { airportCatalogue.search(normalized) }.getOrDefault(emptyList())
                    val stillCurrent = if (origin) state.originInput.equals(normalized, ignoreCase = true)
                    else state.destinationInput.equals(normalized, ignoreCase = true)
                    if (local.isEmpty()) {
                        dispatch(OperationFailed(strings.text(UiText.GENERIC_ERROR)))
                    } else if (stillCurrent) {
                        val options = local.mapNotNull(AirportSnapshotEntryDto::toOption)
                        dispatch(if (origin) OriginOptionsLoaded(options) else DestinationOptionsLoaded(options))
                    }
                }
        }
        if (origin) originSearchJob = job else destinationSearchJob = job
    }

    fun executeSearch() {
        flightSearchJob?.cancel()
        val origin = state.selectedOrigin ?: run { dispatch(OperationFailed(strings.text(UiText.SELECT_ORIGIN))); return }
        val destination = state.selectedDestination ?: run { dispatch(OperationFailed(strings.text(UiText.SELECT_DESTINATION))); return }
        val request = runCatching {
            FlightSearchQuery(origin.iataCode, destination.iataCode, state.departureDate)
            FlightSearchRequest(origin.iataCode, destination.iataCode, state.departureDate)
        }.getOrElse { dispatch(OperationFailed(strings.text(UiText.CHECK_SEARCH))); return }

        val criteriaKey = Triple(request.originIata, request.destinationIata, request.departureDate)
        dispatch(SearchStarted)
        flightSearchJob = scope.launch {
            runCatching { activeFlightApi.searchFlights(request) }
                .onSuccess { candidates ->
                    val stillCurrent = Triple(
                        state.selectedOrigin?.iataCode,
                        state.selectedDestination?.iataCode,
                        state.departureDate
                    ) == criteriaKey
                    if (stillCurrent) dispatch(SearchCompleted(candidates.map { it.toOption(strings) }))
                }
                .onFailure { error ->
                    if (error !is kotlinx.coroutines.CancellationException) {
                        val stillCurrent = Triple(
                            state.selectedOrigin?.iataCode,
                            state.selectedDestination?.iataCode,
                            state.departureDate
                        ) == criteriaKey
                        if (stillCurrent) dispatch(SearchFailed(strings.text(UiText.GENERIC_ERROR)))
                    }
                }
        }
    }

    fun addFlight(option: FlightOption) {
        dispatch(SelectionStarted(option.candidateId))
        scope.launch {
            runCatching { activeFlightApi.selectFlight(SelectFlightRequest(option.providerCode, option.candidateId)) }
                .onSuccess { saved ->
                    val savedFlight = saved.toSavedOption()
                    state = AddFlightReducer.reduce(state, FlightSaved(savedFlight)).copy(
                        noticeMessage = strings.text(UiText.FLIGHT_ADDED, savedFlight.flightNumber)
                    )
                    loadMyFlights()
                    loadDashboardSummary()
                    loadFlightStatistics()
                    loadFlightTimeline()
                }
                .onFailure { error ->
                    val apiError = error as? ApiCallException
                    val statusCode = apiError?.statusCode
                    val retryable = statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
                    if (retryable) {
                        val payload = FlightSelectionOfflinePayload(option.providerCode, option.candidateId)
                        offlineOutbox.enqueue(
                            mutationType = "FLIGHT_SELECT",
                            payloadJson = Json.encodeToString(payload),
                            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                        )
                        pendingMutations = offlineOutbox.pending()
                        state = state.copy(
                            phase = FlightSearchPhase.RESULTS,
                            noticeMessage = strings.text(UiText.FLIGHT_CORRECTION_QUEUED),
                            errorMessage = null
                        )
                    } else {
                        val conflictDetail = if (statusCode == 409) apiError.message.takeIf(String::isNotBlank) else null
                        dispatch(OperationFailed(conflictDetail ?: strings.text(UiText.GENERIC_ERROR)))
                    }
                }
        }
    }

    suspend fun refreshPendingMutations() {
        pendingMutations = offlineOutbox.pending()
    }

    suspend fun performOfflineSync() {
        val summary = offlineSync.syncOnce()
        refreshPendingMutations()
        syncMessage = when {
            summary.conflicts > 0 -> strings.text(UiText.SYNC_CONFLICTS, summary.conflicts)
            summary.applied > 0 -> strings.text(UiText.SYNC_APPLIED, summary.applied)
            summary.remaining > 0 -> strings.text(UiText.SYNC_REMAINING, summary.remaining)
            else -> strings.text(UiText.SYNC_DONE)
        }
        if (summary.applied > 0) {
            loadMyFlights()
            loadDashboardSummary()
            loadFlightStatistics()
            loadFlightTimeline()
        }
    }

    fun syncPendingMutations() {
        scope.launch { performOfflineSync() }
    }

    var captureNotice by remember { mutableStateOf<String?>(null) }

    /** Offline-first: the edit is queued on the device at once and sync runs in the background, so a weak connection never blocks the user. */
    fun saveManualFlight(flight: ManualFlightDto) {
        scope.launch {
            runCatching {
                offlineOutbox.enqueue(
                    mutationType = "FLIGHT_MANUAL_CREATE",
                    payloadJson = Json.encodeToString(ManualFlightOfflinePayload(flight)),
                    createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                )
            }.onSuccess {
                captureNotice = strings.text(UiText.MF_SAVED_QUEUED)
                pendingMutations = offlineOutbox.pending()
                performOfflineSync()
            }.onFailure { captureNotice = strings.text(UiText.GENERIC_ERROR) }
        }
    }

    /** An airport visit is stored for the airport only: no stay group, so nothing propagates to a city or country. */
    fun saveAirportVisit(airport: AirportSnapshotEntryDto, date: String) {
        scope.launch {
            runCatching {
                offlineOutbox.enqueue(
                    mutationType = "VISIT_CREATE",
                    payloadJson = Json.encodeToString(VisitCreateOfflinePayload(CreateVisitRequestDto(airport.geoEntityId, "EXACT_DAY", date, date))),
                    createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                )
            }.onSuccess {
                captureNotice = strings.text(UiText.MF_VISIT_SAVED_QUEUED)
                pendingMutations = offlineOutbox.pending()
                performOfflineSync()
            }.onFailure { captureNotice = strings.text(UiText.GENERIC_ERROR) }
        }
    }

    fun saveFlightCorrection(flight: SavedFlightOption, input: FlightCompletionInput) {
        val status = if (input.actualDestinationIata.isBlank()) "COMPLETED" else "DIVERTED"
        val request = FlightCorrectionRequestDto(
            expectedVersion = flight.rowVersion,
            status = status,
            actualDeparture = FlightMomentInputDto(input.actualDepartureLocal, flight.departureZone, input.actualDepartureOffset),
            actualArrival = FlightMomentInputDto(input.actualArrivalLocal, flight.arrivalZone, input.actualArrivalOffset),
            actualAircraftRegistration = input.aircraftRegistration.takeIf(String::isNotBlank),
            actualDestinationIata = input.actualDestinationIata.takeIf(String::isNotBlank)
        )
        scope.launch {
            runCatching { activeFlightApi.correctFlight(flight.id, request) }
                .onSuccess {
                    state = state.copy(noticeMessage = strings.text(UiText.FLIGHT_CORRECTION_SAVED), errorMessage = null)
                    loadMyFlights()
                    loadDashboardSummary()
                    loadFlightStatistics()
                    loadFlightTimeline()
                }
                .onFailure { error ->
                    val isRetryable = error !is ApiCallException || error.statusCode == 429 || error.statusCode >= 500
                    if (isRetryable) {
                        val payload = FlightCorrectionSyncPayload(flight.id, request)
                        offlineOutbox.enqueue(
                            mutationType = "FLIGHT_MANUAL_CORRECTION",
                            payloadJson = Json.encodeToString(payload),
                            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                            baseVersion = flight.rowVersion
                        )
                        refreshPendingMutations()
                        state = state.copy(noticeMessage = strings.text(UiText.FLIGHT_CORRECTION_QUEUED), errorMessage = null)
                    } else dispatch(OperationFailed(strings.text(UiText.GENERIC_ERROR)))
                }
        }
    }

    fun cancelFlight(flight: SavedFlightOption) {
        val request = FlightCorrectionRequestDto(expectedVersion = flight.rowVersion, status = "CANCELLED")
        scope.launch {
            runCatching { activeFlightApi.correctFlight(flight.id, request) }
                .onSuccess {
                    loadMyFlights()
                    loadDashboardSummary()
                    loadFlightStatistics()
                    loadFlightTimeline()
                    state = state.copy(noticeMessage = strings.text(UiText.FLIGHT_CANCELLED), errorMessage = null)
                }
                .onFailure { error ->
                    val isRetryable = error !is ApiCallException || error.statusCode == 429 || error.statusCode >= 500
                    if (isRetryable) {
                        val payload = FlightCorrectionSyncPayload(flight.id, request)
                        offlineOutbox.enqueue("FLIGHT_MANUAL_CORRECTION", Json.encodeToString(payload), Clock.System.now().toEpochMilliseconds(), flight.rowVersion)
                        refreshPendingMutations()
                        state = state.copy(noticeMessage = strings.text(UiText.FLIGHT_CANCELLATION_QUEUED), errorMessage = null)
                    } else dispatch(OperationFailed(strings.text(UiText.GENERIC_ERROR)))
                }
        }
    }

    androidx.compose.runtime.LaunchedEffect(activeFlightApi, accountNamespace) {
        // Cancel searches started under the previous user's token before switching accounts.
        originSearchJob?.cancel()
        destinationSearchJob?.cancel()
        flightSearchJob?.cancel()
        // Clear account-scoped in-memory state before reading the newly selected account.
        val cachedFlights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        state = if (cachedFlights.isEmpty()) AddFlightState() else AddFlightState(savedFlights = cachedFlights.map(FlightActivityDto::toSavedOption))
        selectedRecapYear = null
        dashboardState = DashboardReducer.reduce(dashboardState, DashboardEvent.AccountReset)
        readCache.load(OfflineReadCache.KEY_DASHBOARD_SUMMARY, DashboardSummaryDto.serializer())?.let { cached ->
            dashboardState = DashboardReducer.reduce(dashboardState, DashboardEvent.LoadSucceeded(cached))
        }
        flightStatsState = FlightStatisticsReducer.reduce(flightStatsState, FlightStatisticsEvent.AccountReset)
        readCache.load(OfflineReadCache.KEY_FLIGHT_STATISTICS, FlightStatisticsDto.serializer())?.let { cached ->
            flightStatsState = FlightStatisticsReducer.reduce(flightStatsState, FlightStatisticsEvent.LoadSucceeded(cached))
        }
        flightTimelineState = FlightTimelineReducer.reduce(flightTimelineState, FlightTimelineEvent.AccountReset)
        pendingMutations = emptyList()
        syncMessage = null
        loadMyFlights()
        loadDashboardSummary(yearOverride = null)
        loadFlightStatistics(yearOverride = null)
        loadFlightTimeline()
        refreshPendingMutations()
        syncPendingMutations()
    }

    androidx.compose.runtime.LaunchedEffect(state.selectedOrigin, state.selectedDestination, state.departureDate) {
        if (state.canSearch) {
            executeSearch()
        }
    }

    androidx.compose.runtime.LaunchedEffect(airportCatalogue, accountNamespace) {
        // Background refresh only: starts well after the first screen, is bounded in time so a weak connection never
        // keeps it hanging, fails silently and keeps the previous copy. A 304 makes a repeat run nearly free.
        delay(AIRPORT_REFRESH_DELAY_MS)
        runCatching { kotlinx.coroutines.withTimeout(AIRPORT_REFRESH_TIMEOUT_MS) { airportCatalogue.refresh() } }
    }

    androidx.compose.runtime.LaunchedEffect(selectedDestination, activeFlightApi, accountNamespace) {
        if (selectedDestination == AppDestination.OVERVIEW) {
            loadDashboardSummary()
            loadFlightStatistics()
        }
    }

    CompositionLocalProvider(LocalUiStrings provides uiStrings) {
    TripventoryTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val expandedLayout = maxWidth >= 840.dp
                Row(modifier = Modifier.fillMaxSize()) {
                    if (expandedLayout) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            header = {
                                Text(
                                    "T",
                                    modifier = Modifier.padding(vertical = 18.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        ) {
                            AppDestination.entries.forEach { destination ->
                                NavigationRailItem(
                                    selected = selectedDestination == destination,
                                    onClick = { selectedDestination = destination },
                                    icon = { AppDestinationIcon(destination) },
                                    label = { Text(strings.text(destination.labelKey)) },
                                    alwaysShowLabel = true,
                                    modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            NavigationRailItem(
                                selected = showOptionsDialog,
                                onClick = { showOptionsDialog = true },
                                icon = { Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE)) },
                                label = { Text(strings.text(UiText.SETTINGS_TITLE)) },
                                alwaysShowLabel = true,
                                modifier = Modifier.testTag("navigation-options")
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = mainListState,
                modifier = Modifier.widthIn(max = 1040.dp).fillMaxSize().testTag("main-scroll-list"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (selectedDestination == AppDestination.OVERVIEW) {
                                Text("TRIPVENTORY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text(strings.text(selectedDestination.labelKey), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            }
                            if (!expandedLayout) {
                                IconButton(
                                    onClick = { showOptionsDialog = true },
                                    modifier = Modifier.testTag("navigation-options")
                                ) {
                                    Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
                                }
                            }
                        }
                        if (selectedDestination == AppDestination.OVERVIEW) {
                            Text(strings.text(UiText.APP_TAGLINE), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                            if (googleAuthProvider != null && googleAccount != null) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(googleAccount?.email ?: googleAccount?.displayName ?: strings.text(UiText.AUTH_GOOGLE_ACCOUNT), style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = {
                                        scope.launch {
                                            googleAuthProvider.signOut()
                                            googleAccount = null
                                        }
                                    }) { Text(strings.text(UiText.AUTH_SIGN_OUT)) }
                                }
                            }
                        }
                    }
                }
                if (selectedDestination == AppDestination.OVERVIEW) {
                    item {
                        DashboardOverviewPanel(
                            dashboardState = dashboardState,
                            flightStatsState = flightStatsState,
                            selectedRecapYear = selectedRecapYear,
                            pendingMutations = pendingMutations,
                            syncMessage = syncMessage,
                            strings = strings,
                            onRetryDashboard = { scope.launch { loadDashboardSummary() } },
                            onRetryFlightStats = { scope.launch { loadFlightStatistics() } },
                            onSelectRecapYear = { year ->
                                selectedRecapYear = year
                                scope.launch {
                                    loadFlightStatistics(yearOverride = year)
                                    loadDashboardSummary(yearOverride = year)
                                }
                            },
                            onOpenPlaces = { selectedDestination = AppDestination.PLACES },
                            onOpenFlights = { selectedDestination = AppDestination.FLIGHTS },
                            onOpenTransport = { selectedDestination = AppDestination.ROAD_TRIPS },
                            onSyncNow = ::syncPendingMutations,
                            onDiscardMutation = { mutationId ->
                                scope.launch {
                                    offlineOutbox.discard(mutationId)
                                    refreshPendingMutations()
                                }
                            }
                        )
                    }
                    item {
                        HomeWorldCollections(
                            api = activeTravelDataApi,
                            languageTag = activeLanguageTag,
                            accountNamespace = accountNamespace
                        )
                    }
                }
                if (selectedDestination == AppDestination.FLIGHTS) {
                item {
                    val showDestination = state.originInput.isNotBlank() || state.selectedOrigin != null
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(strings.text(UiText.FLIGHT_ADD), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (expandedLayout) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = state.originInput,
                                        onValueChange = { value ->
                                            flightSearchJob?.cancel()
                                            dispatch(OriginInputChanged(value))
                                            searchAirports(value, true)
                                        },
                                        modifier = Modifier.weight(1f).testTag("origin-airport-field"),
                                        label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                                        placeholder = { Text(strings.text(UiText.AIRPORT_SEARCH)) },
                                        singleLine = true
                                    )
                                    AnimatedVisibility(
                                        visible = showDestination,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        OutlinedTextField(
                                            value = state.destinationInput,
                                            onValueChange = { value ->
                                                flightSearchJob?.cancel()
                                                dispatch(DestinationInputChanged(value))
                                                searchAirports(value, false)
                                            },
                                            modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                                            label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                                            placeholder = { Text(strings.text(UiText.AIRPORT_SEARCH)) },
                                            singleLine = true
                                        )
                                    }
                                    DatePickerField(
                                        value = state.departureDate,
                                        onValueChange = {
                                            flightSearchJob?.cancel()
                                            dispatch(DepartureDateChanged(it))
                                        },
                                        label = strings.text(UiText.DEPARTURE_DATE),
                                        modifier = Modifier.weight(0.85f).testTag("departure-date-field")
                                    )
                                }
                            } else {
                                OutlinedTextField(
                                    value = state.originInput,
                                    onValueChange = { value ->
                                        flightSearchJob?.cancel()
                                        dispatch(OriginInputChanged(value))
                                        searchAirports(value, true)
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("origin-airport-field"),
                                    label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                                    placeholder = { Text(strings.text(UiText.AIRPORT_SEARCH)) },
                                    singleLine = true
                                )
                                AnimatedVisibility(visible = showDestination) {
                                    OutlinedTextField(
                                        value = state.destinationInput,
                                        onValueChange = { value ->
                                            flightSearchJob?.cancel()
                                            dispatch(DestinationInputChanged(value))
                                            searchAirports(value, false)
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                                        label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                                        placeholder = { Text(strings.text(UiText.AIRPORT_SEARCH)) },
                                        singleLine = true
                                    )
                                }
                                DatePickerField(
                                    value = state.departureDate,
                                    onValueChange = {
                                        flightSearchJob?.cancel()
                                        dispatch(DepartureDateChanged(it))
                                    },
                                    label = strings.text(UiText.DEPARTURE_DATE),
                                    modifier = Modifier.fillMaxWidth().testTag("departure-date-field")
                                )
                            }
                            if (state.originOptions.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.originOptions.forEach { airport ->
                                        AirportSuggestion(airport) { dispatch(OriginSelected(airport)) }
                                    }
                                }
                            }
                            if (state.destinationOptions.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.destinationOptions.forEach { airport ->
                                        AirportSuggestion(airport) { dispatch(DestinationSelected(airport)) }
                                    }
                                }
                            }
                            if (state.phase == FlightSearchPhase.SEARCHING) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                state.errorMessage?.let { message ->
                    item { MessageCard(message, strings, isError = true) { dispatch(DismissMessage) } }
                }
                state.noticeMessage?.let { message ->
                    item { MessageCard(message, strings, isError = false) { dispatch(DismissMessage) } }
                }
                if (state.phase == FlightSearchPhase.EMPTY) {
                    item { Text(strings.text(UiText.NO_FLIGHTS), style = MaterialTheme.typography.bodyMedium) }
                }
                if (state.candidates.isNotEmpty()) {
                    item { Text(strings.text(UiText.MATCHING_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                    items(state.candidates, key = { it.candidateId }) { option ->
                        FlightCandidateCard(option, state.phase == FlightSearchPhase.SELECTING, strings) { addFlight(option) }
                    }
                }
                if (state.savedFlights.isNotEmpty()) {
                    item { Text(strings.text(UiText.MY_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                    items(state.savedFlights, key = { it.id }) { flight ->
                        SavedFlightCard(flight, strings, activeFlightApi, ::saveFlightCorrection, ::cancelFlight)
                    }
                }
                item {
                    FlightTimelinePanel(
                        uiState = flightTimelineState,
                        strings = strings,
                        onFilterChanged = { updatedFilter ->
                            flightTimelineState = FlightTimelineReducer.reduce(
                                flightTimelineState,
                                FlightTimelineEvent.FilterChanged(updatedFilter)
                            )
                            scope.launch { loadFlightTimeline(page = 0, append = false, filterOverride = updatedFilter) }
                        },
                        onClearFilters = {
                            flightTimelineState = FlightTimelineReducer.reduce(
                                flightTimelineState,
                                FlightTimelineEvent.FiltersCleared
                            )
                            scope.launch {
                                loadFlightTimeline(
                                    page = 0,
                                    append = false,
                                    filterOverride = flightTimelineState.filter
                                )
                            }
                        },
                        onLoadMore = {
                            scope.launch { loadFlightTimeline(page = flightTimelineState.page + 1, append = true) }
                        },
                        onRetry = {
                            scope.launch { loadFlightTimeline(page = 0, append = false) }
                        }
                    )
                }
                item { OfflineAirportCapturePanel(airportCatalogue, captureNotice, ::saveManualFlight, ::saveAirportVisit) }
                item { AirportExplorerPanel(activeAirportDirectoryApi, accountNamespace = accountNamespace) }
                }
                if (selectedDestination == AppDestination.ROAD_TRIPS) {
                    item { RoadTripPanel(activeRoadTripApi, locationRecorder, offlineOutbox, languageTag = activeLanguageTag, accountNamespace = accountNamespace) { performOfflineSync() } }
                }
                if (selectedDestination == AppDestination.PLACES) {
                    item {
                        TravelDataPanel(
                            api = activeTravelDataApi,
                            offlineOutbox = offlineOutbox,
                            accountNamespace = accountNamespace,
                            countryPrefsVersion = countryPrefsVersion,
                            onOpenRoadTrips = { selectedDestination = AppDestination.ROAD_TRIPS },
                            onOpenFlights = { selectedDestination = AppDestination.FLIGHTS }
                        ) { refreshPendingMutations() }
                    }
                }
                if (selectedDestination == AppDestination.PLACES) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text(strings.text(UiText.SHARED_UI_NOTE), style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { uriHandler.openUri("https://www.geonames.org/") }) {
                            Text(strings.text(UiText.GEO_CREDIT), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
                            if (selectedDestination != AppDestination.FLIGHTS) {
                                FloatingActionButton(
                                    onClick = {
                                        selectedDestination = AppDestination.FLIGHTS
                                        scope.launch { mainListState.scrollToItem(0) }
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(20.dp)
                                        .testTag("global-add-flight")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = strings.text(UiText.FLIGHT_ADD))
                                }
                            }
                        }
                        if (!expandedLayout) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                AppDestination.entries.forEach { destination ->
                                    NavigationBarItem(
                                        selected = selectedDestination == destination,
                                        onClick = { selectedDestination = destination },
                                        icon = { AppDestinationIcon(destination) },
                                        label = { Text(strings.text(destination.labelKey), maxLines = 1) },
                                        alwaysShowLabel = true,
                                        modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (showOptionsDialog) {
                AlertDialog(
                    onDismissRequest = { showOptionsDialog = false },
                    title = { Text(strings.text(UiText.SETTINGS_TITLE)) },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            LanguagePicker(
                                selectedCode = preferredLanguage,
                                displayLanguage = displayLanguage,
                                strings = strings,
                                onSelected = { code ->
                                    preferences.putString("tripventory.ui.language", code)
                                    preferredLanguage = code
                                    state = state.copy(noticeMessage = null, errorMessage = null)
                                    syncMessage = null
                                }
                            )
                            HorizontalDivider()
                            CountryCountingPreferencesSection(
                                api = activeTravelDataApi,
                                offlineOutbox = offlineOutbox,
                                accountNamespace = accountNamespace,
                                refreshOfflineQueue = { refreshPendingMutations() },
                                onPreferencesUpdated = {
                                    countryPrefsVersion++
                                }
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showOptionsDialog = false }) {
                            Text(strings.text(UiText.COUNTRY_CLOSE))
                        }
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun LanguagePicker(
    selectedCode: String,
    displayLanguage: UiLanguage,
    strings: UiStrings,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("${strings.text(UiText.LANGUAGE)}: ${if (selectedCode == UiLanguages.SYSTEM) strings.text(UiText.LANGUAGE_SYSTEM) else displayLanguage.nativeName}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(strings.text(UiText.LANGUAGE_SYSTEM)) },
                onClick = { onSelected(UiLanguages.SYSTEM); expanded = false }
            )
            UiLanguages.supported.forEach { language ->
                DropdownMenuItem(
                    text = { Text(language.nativeName) },
                    onClick = { onSelected(language.code); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun AirportSuggestion(airport: AirportOption, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Text("${airport.iataCode} · ${airport.name}", fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(airport.cityName, airport.countryName).joinToString(", "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FlightCandidateCard(option: FlightOption, isSaving: Boolean, strings: UiStrings, onSelect: () -> Unit) {
    Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(option.flightNumber, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${option.originIata} → ${option.destinationIata}", style = MaterialTheme.typography.titleMedium)
            }
            Text("${option.departureLabel}  ·  ${option.arrivalLabel}", style = MaterialTheme.typography.bodyLarge)
            if (option.dataQualityLabel.startsWith("SYNTHETIC")) {
                Text("${strings.text(UiText.DEMO_DATA)} · ${strings.text(UiText.NOT_REAL_SCHEDULE)}", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelSmall)
            }
            Button(onClick = onSelect, enabled = !isSaving, modifier = Modifier.fillMaxWidth()) {
                Text(if (isSaving) strings.text(UiText.ADDING) else strings.text(UiText.ADD_FLIGHT_TO_LOG, option.flightNumber))
            }
        }
    }
}

private data class FlightCompletionInput(
    val actualDepartureLocal: String,
    val actualDepartureOffset: String,
    val actualArrivalLocal: String,
    val actualArrivalOffset: String,
    val aircraftRegistration: String,
    val actualDestinationIata: String
)

@Composable
private fun SavedFlightCard(
    flight: SavedFlightOption,
    strings: UiStrings,
    api: FlightApi,
    onComplete: (SavedFlightOption, FlightCompletionInput) -> Unit,
    onCancel: (SavedFlightOption) -> Unit
) {
    var editing by remember(flight.id) { mutableStateOf(false) }
    var departureLocal by remember(flight.id) { mutableStateOf(flight.actualDepartureLocal.orEmpty()) }
    var departureOffset by remember(flight.id) { mutableStateOf(flight.actualDepartureOffset.orEmpty()) }
    var arrivalLocal by remember(flight.id) { mutableStateOf(flight.actualArrivalLocal.orEmpty()) }
    var arrivalOffset by remember(flight.id) { mutableStateOf(flight.actualArrivalOffset.orEmpty()) }
    var aircraft by remember(flight.id) { mutableStateOf(flight.actualAircraftRegistration.orEmpty()) }
    var divertedTo by remember(flight.id) { mutableStateOf(flight.actualDestinationIata.orEmpty()) }
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(flight.flightNumber, fontWeight = FontWeight.SemiBold)
                    Text(flight.routeLabel, style = MaterialTheme.typography.bodySmall)
                }
                Text(localizedFlightStatus(strings, flight.status), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            FlightDetailSummary(flight, strings)
            if (flight.status != "CANCELLED") {
                OutlinedButton(onClick = { editing = !editing }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (editing) strings.text(UiText.ACTUAL_DETAILS_CLOSE) else strings.text(UiText.ACTUAL_DETAILS_OPEN))
                }
                if (editing) {
                    Text(strings.text(UiText.ACTUAL_DEPARTURE, flight.departureZone), style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(departureLocal, { departureLocal = it }, label = { Text(strings.text(UiText.LOCAL_DEPARTURE_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-local"))
                    OutlinedTextField(departureOffset, { departureOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-departure-offset"))
                    Text(strings.text(UiText.ACTUAL_ARRIVAL, flight.arrivalZone), style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(arrivalLocal, { arrivalLocal = it }, label = { Text(strings.text(UiText.LOCAL_ARRIVAL_FORMAT)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-local"))
                    OutlinedTextField(arrivalOffset, { arrivalOffset = it }, label = { Text(strings.text(UiText.UTC_OFFSET)) }, modifier = Modifier.fillMaxWidth().testTag("flight-actual-arrival-offset"))
                    OutlinedTextField(aircraft, { aircraft = it }, label = { Text(strings.text(UiText.AIRCRAFT_OPTIONAL)) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(divertedTo, { divertedTo = it.uppercase() }, label = { Text(strings.text(UiText.DIVERTED_IATA)) }, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = { onComplete(flight, FlightCompletionInput(departureLocal, departureOffset, arrivalLocal, arrivalOffset, aircraft, divertedTo)) },
                        enabled = departureLocal.isNotBlank() && departureOffset.isNotBlank() && arrivalLocal.isNotBlank() && arrivalOffset.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (divertedTo.isBlank()) strings.text(UiText.SAVE_COMPLETED) else strings.text(UiText.SAVE_DIVERTED)) }
                }
                TextButton(onClick = { onCancel(flight) }) { Text(strings.text(UiText.MARK_CANCELLED)) }
            }
            FlightCorrectionHistoryPanel(flight.id, api, strings, flight.rowVersion)
        }
    }
}

@Composable
private fun MessageCard(message: String, strings: UiStrings, isError: Boolean, onDismiss: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(message, modifier = Modifier.weight(1f), color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer)
            TextButton(onClick = onDismiss) { Text(uiText(UiText.DISMISS)) }
        }
    }
}

private const val AIRPORT_REFRESH_DELAY_MS = 8_000L
private const val AIRPORT_REFRESH_TIMEOUT_MS = 90_000L

private fun AirportSnapshotEntryDto.toOption(): AirportOption? = AirportOption(iataCode, name, cityName, countryName)
    .takeIf { iataCode.matches(Regex("[A-Z0-9]{3}")) }

private fun AirportDto.toOption(): AirportOption? = iataCode
    ?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) }
    ?.let { AirportOption(it, name, cityName, countryName) }
private fun FlightCandidateDto.toOption(strings: UiStrings) = FlightOption(
    providerCode, candidateId, flightNumber,
    "$originIata · ${strings.dateTime(scheduledDeparture.localDateTime)} ${scheduledDeparture.timeZoneId}",
    "$destinationIata · ${strings.dateTime(scheduledArrival.localDateTime)} ${scheduledArrival.timeZoneId}",
    dataQualityLabel, originIata, destinationIata
)
private fun FlightActivityDto.toSavedOption() = SavedFlightOption(
    id = id,
    flightNumber = flight.flightNumber,
    routeLabel = "${flight.originIata} → ${flight.destinationIata}",
    status = status,
    rowVersion = rowVersion,
    departureZone = flight.scheduledDeparture.timeZoneId,
    arrivalZone = flight.scheduledArrival.timeZoneId,
    actualDepartureLocal = actualDeparture?.localDateTime,
    actualDepartureOffset = actualDeparture?.utcOffset,
    actualArrivalLocal = actualArrival?.localDateTime,
    actualArrivalOffset = actualArrival?.utcOffset,
    actualAircraftRegistration = actualAircraftRegistration,
    actualDestinationIata = actualDestinationIata,
    scheduledDepartureLocal = flight.scheduledDeparture.localDateTime,
    scheduledArrivalLocal = flight.scheduledArrival.localDateTime,
    scheduledDestinationIata = flight.destinationIata,
    aircraftTypeCode = flight.aircraftTypeCode,
    actualDepartureZone = actualDeparture?.timeZoneId,
    actualArrivalZone = actualArrival?.timeZoneId,
    departureSource = provenance.actualDeparture,
    arrivalSource = provenance.actualArrival,
    aircraftSource = provenance.aircraftRegistration,
    destinationSource = provenance.actualDestination,
    manualCorrectionAt = manualCorrectionAt
)

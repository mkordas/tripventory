package io.tripventory.compose

import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.width
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.FlightNumberInput
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.SavedFlightFilter
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings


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
    LaunchedEffect(displayLanguage.code) {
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
    // A shared snapshot link (#/s/<token>, TV-376) is public: it is shown before session restore, catalogue loads and the sign-in gate, so it never touches account data.
    var publicShare by remember { mutableStateOf(AppRoutes.parse(platformRouteHash()) as? AppRoute.SharedSnapshot) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(250)
            val parsed = AppRoutes.parse(platformRouteHash()) as? AppRoute.SharedSnapshot
            if (parsed != publicShare) publicShare = parsed
        }
    }
    publicShare?.let { share ->
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
            TripventoryTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    io.tripventory.compose.wrapped.SharedSnapshotPage(
                        token = share.token,
                        source = remember { io.tripventory.compose.wrapped.KtorSharedSnapshotSource(platformApiBaseUrl()) },
                        onCollect = { platformSetRouteHash(AppRoutes.toHash(AppRoute.Overview)); publicShare = null }
                    )
                }
            }
        }
        return
    }
    val activeLanguageTag = if (preferredLanguage == UiLanguages.SYSTEM) {
        UiLanguages.supportedTagOrEnglish(languageTag)
    } else displayLanguage.tag
    SideEffect { setPlatformUiLanguageTag(activeLanguageTag) }
    val activeFlightApi = api ?: remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        KtorFlightApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
    }
    val activeLogbookApi = remember(accessTokenProvider, googleAuthProvider, activeLanguageTag) {
        io.tripventory.compose.timeline.KtorLogbookApi.create(googleAuthProvider ?: accessTokenProvider, activeLanguageTag)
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
    val activeAircraftTypeApi = remember(accessTokenProvider, googleAuthProvider) { KtorAircraftTypeApi.create(googleAuthProvider ?: accessTokenProvider) }
    val airportCatalogue = rememberAirportCatalogue(activeFlightApi, preferences)
    val placeCatalogue = rememberPlaceCatalogue(activeTravelDataApi, preferences)
    val strings = uiStrings
    val latestStrings by rememberUpdatedState(strings)
    val scope = rememberCoroutineScope()
    var showOptionsDialog by remember { mutableStateOf(false) }
    var showQuickCapture by remember { mutableStateOf(false) }
    var showConflictDrawer by remember { mutableStateOf(false) }
    var countryPrefsVersion by remember { mutableIntStateOf(0) }
    val uriHandler = LocalUriHandler.current
    var googleAccount by remember(googleAuthProvider) { mutableStateOf(googleAuthProvider?.currentAccountOrNull()) }
    var googleAuthRestoring by remember(googleAuthProvider) {
        mutableStateOf(googleAuthProvider != null && googleAuthProvider.currentAccountOrNull() == null)
    }
    var googleAuthBusy by remember { mutableStateOf(false) }
    var googleAuthError by remember { mutableStateOf<String?>(null) }
    DisposableEffect(googleAuthProvider) {
        googleAuthProvider?.setOnSessionExpired {
            googleAccount = null
            googleAuthError = latestStrings.text(UiText.AUTH_SESSION_EXPIRED)
        }
        onDispose { googleAuthProvider?.setOnSessionExpired(null) }
    }
    LaunchedEffect(googleAuthProvider) {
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
    val accountNamespace = googleAccount?.subject ?: previewAccountNamespace(platformApiBaseUrl()) ?: "local"
    val overviewPrefsStore = remember { OverviewSectionPrefsStore() }
    var overviewPrefs by remember(accountNamespace) { mutableStateOf(overviewPrefsStore.load(accountNamespace)) }
    var overviewVisitRevision by remember(accountNamespace) { mutableIntStateOf(0) }
    var overviewFindReload by remember(accountNamespace) { mutableIntStateOf(0) }
    val setBrowseMemory = remember(accountNamespace) { io.tripventory.compose.explore.SetBrowseMemory() }
    val offlineOutbox = remember(accountNamespace) { OfflineOutbox(namespace = accountNamespace) }
    val offlineCopyStatus = remember(accountNamespace) { OfflineCopyStatus() }
    val readCache = remember(accountNamespace) {
        OfflineReadCache(namespace = accountNamespace, onSave = offlineCopyStatus::record)
    }
    val offlineTransport = remember(tokenProvider) { KtorOfflineMutationTransport.create(tokenProvider) }
    val offlineSync = remember(offlineOutbox, offlineTransport) { OfflineSyncEngine(offlineOutbox, offlineTransport) }
    val controller = remember(accountNamespace, activeFlightApi, offlineSync, scope) {
        AppSessionController(
            flightApi = activeFlightApi,
            outbox = offlineOutbox,
            readCache = readCache,
            offlineSync = offlineSync,
            scope = scope,
            strings = { latestStrings },
            airportFallback = { airportCatalogue.searchOptions(it) }
        )
    }
    DisposableEffect(controller) { onDispose { controller.close() } }
    LaunchedEffect(controller) { controller.start() }
    val state by controller.state.collectAsState()
    val dashboardState by controller.dashboard.collectAsState()
    var firstAtlasDismissed by remember(accountNamespace) { mutableStateOf(false) }
    val pendingMutations by controller.pendingMutations.collectAsState()
    val selectedRecapYear by controller.selectedRecapYear.collectAsState()
    var flightFilter by remember(controller) { mutableStateOf(SavedFlightFilter()) }
    var route by remember { mutableStateOf(AppRoutes.parse(platformRouteHash())) }
    var capturePending by remember(accountNamespace) { mutableStateOf<QuickCaptureTarget?>(null) }
    var captureFocus by remember(accountNamespace) { mutableStateOf<QuickCaptureTarget?>(null) }
    var captureCheckInSearch by remember(accountNamespace) { mutableStateOf(false) }
    var captureCheckInEntity by remember(accountNamespace) { mutableStateOf<String?>(null) }
    fun clearCapture() {
        capturePending = null
        captureFocus = null
        captureCheckInSearch = false
        captureCheckInEntity = null
    }
    var roadTripToEdit by remember { mutableStateOf<String?>(null) }
    // Airports handed over by a Discovery prompt for a trip between them (TV-289), prefilled once in the road trip editor.
    var roadTripPrefill by remember { mutableStateOf<List<PlaceDto>?>(null) }
    val logbookMemory = remember(accountNamespace) { io.tripventory.compose.timeline.LogbookMemoryNavigation() }
    val selectedDestination = route.destination()
    val overviewRefreshKey = listOf(state.savedFlights.size, pendingMutations.size, pendingMutations.map { it.state }, overviewVisitRevision)
    val overviewSights = rememberOverviewSights(
        api = activeTravelDataApi, readCache = readCache, languageTag = activeLanguageTag,
        accountNamespace = accountNamespace, refreshKey = overviewRefreshKey, enabled = route == AppRoute.Overview
    )
    val rarestFinds = rememberRarestFinds(
        api = activeTravelDataApi, readCache = readCache, accountNamespace = accountNamespace,
        languageTag = activeLanguageTag,
        enabled = route == AppRoute.Overview && overviewPrefs.showRarityVaultPreview,
        refreshKey = listOf(state.savedFlights, pendingMutations, countryPrefsVersion, overviewVisitRevision, overviewFindReload)
    )
    // One scroll state per screen: a scroll index left over from a longer screen must not be applied to a shorter list.
    val destinationScroll = androidx.compose.runtime.saveable.rememberSaveable(selectedDestination, saver = LazyListState.Saver) { LazyListState() }
    val overviewScroll = androidx.compose.runtime.saveable.rememberSaveable(accountNamespace, saver = LazyListState.Saver) { LazyListState() }
    val mainListState = when {
        route == AppRoute.Logbook -> logbookMemory.logbookScroll
        route == AppRoute.Overview -> overviewScroll
        else -> destinationScroll
    }
    fun navigate(target: AppRoute) {
        clearCapture()
        if (route.destination() == target.destination() && route != target &&
            (route is AppRoute.EntityCard || target is AppRoute.EntityCard)
        ) {
            mainListState.requestScrollToItem(0)
        }
        logbookMemory.navigating(route, target)
        if (target !is AppRoute.EntityCard) setBrowseMemory.leaveEntityCards()
        route = target
        platformSetRouteHash(AppRoutes.toHash(target))
    }
    fun navigateTo(destination: AppDestination) = navigate(destination.route())
    fun openCapture(target: QuickCaptureTarget) {
        showQuickCapture = false
        navigate(target.route)
        capturePending = target
        captureCheckInSearch = target == QuickCaptureTarget.CHECK_IN
    }
    // Resolve the destination's scroll state after navigation, never the list captured by the old click handler.
    LaunchedEffect(route, capturePending) {
        val target = capturePending ?: return@LaunchedEffect
        if (route != target.route) return@LaunchedEffect
        mainListState.scrollToItem(0)
        withFrameNanos { }
        captureFocus = target.takeUnless { it == QuickCaptureTarget.IMPORT }
        capturePending = null
    }
    LaunchedEffect(accountNamespace) {
        // The address bar is the source of truth, so Back/Forward, a pasted link and a refresh all land on the same screen.
        val initialHash = AppRoutes.toHash(route)
        if (platformRouteHash() != initialHash) platformSetRouteHash(initialHash)
        while (true) {
            delay(250)
            val raw = platformRouteHash()
            val current = AppRoutes.parse(raw)
            if (current != route) {
                clearCapture()
                if (route.destination() == current.destination() &&
                    (route is AppRoute.EntityCard || current is AppRoute.EntityCard)
                ) {
                    mainListState.requestScrollToItem(0)
                }
                logbookMemory.navigating(route, current)
                if (current !is AppRoute.EntityCard) setBrowseMemory.leaveEntityCards()
                route = current
            }
            val canonical = AppRoutes.toHash(current)
            if (raw.isNotBlank() && raw != canonical) platformSetRouteHash(canonical)
        }
    }
    val airportRevision by airportCatalogue.revision.collectAsState()
    // The account-scoped cache revision tracks successful flight/visit writes even when their counts do not change.
    val airportCounters by androidx.compose.runtime.key(accountNamespace) {
        produceState(emptyMap<String, AirportCounters>(), airportCatalogue, airportRevision, offlineCopyStatus.worldmarkRevision, pendingMutations, state.savedFlights, route is AppRoute.FlightDetail) {
            if (route is AppRoute.FlightDetail) {
                val counters = loadAirportCounters(airportCatalogue.all(), readCache, offlineOutbox)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                value = counters
            } else {
                value = emptyMap()
            }
        }
    }
    val airportsByIata by produceState(emptyMap<String, AirportSnapshotEntryDto>(), airportCatalogue, airportRevision, selectedDestination == AppDestination.FLIGHTS) {
        if (selectedDestination == AppDestination.FLIGHTS) bestEffort { value = airportCatalogue.all().associateBy { it.iataCode } }
    }
    val weatherSource = rememberAirportWeatherSource()

    LaunchedEffect(state.selectedOrigin, state.selectedDestination, state.departureDate) {
        delay(400) // debounce: a changed key cancels this effect
        if (state.canSearch) {
            controller.executeSearch()
        }
    }

    val previewScoped = previewAccountNamespace(platformApiBaseUrl()) != null
    val needsOfflineCatalogue = !previewScoped || selectedDestination != AppDestination.OVERVIEW
    LaunchedEffect(airportCatalogue, accountNamespace, needsOfflineCatalogue) {
        if (needsOfflineCatalogue && (!previewScoped || !airportCatalogue.isAvailable())) airportCatalogue.refreshInBackground()
    }
    LaunchedEffect(placeCatalogue, accountNamespace, needsOfflineCatalogue) {
        if (needsOfflineCatalogue && (!previewScoped || !placeCatalogue.isAvailable())) placeCatalogue.refreshInBackground()
    }

    LaunchedEffect(selectedDestination, controller) { controller.loadForDestination(selectedDestination) }

    CompositionLocalProvider(LocalUiStrings provides uiStrings, LocalOfflineCopyStatus provides offlineCopyStatus) {
    TripventoryTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // One container around the whole app (navigation, headers, lists) so text can be selected and copied anywhere; dialogs opt out below.
            androidx.compose.foundation.text.selection.SelectionContainer {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val expandedLayout = maxWidth >= 840.dp
                val railWidth = if (expandedLayout) 96.dp else 0.dp
                val isLogbook = route == AppRoute.Logbook
                val mainContentMaxWidth = when {
                    isLogbook -> 760.dp
                    route is AppRoute.FlightDetail -> 1280.dp
                    else -> 1040.dp
                }
                val bodyWidth = maxWidth - railWidth
                val hasSyncConflicts = pendingMutations.any { it.state == io.tripventory.shared.offline.MutationState.CONFLICT }
                // Detail, logbook and Explore use header capture; other narrow screens use a dedicated dock.
                val captureInHeader = isLogbook || route is AppRoute.FlightDetail || selectedDestination == AppDestination.EXPLORE
                val dockCapture = hasSyncConflicts || (!captureInHeader && bodyWidth < mainContentMaxWidth + 128.dp)
                Row(modifier = Modifier.fillMaxSize()) {
                    if (expandedLayout) {
                        NavigationRail(
                            modifier = Modifier.width(railWidth),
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
                                    onClick = { navigateTo(destination) },
                                    icon = { AppDestinationIcon(destination) },
                                    // One line, smaller type and an ellipsis: long names ("Achievements", "Osiągnięcia") must not spill out of the rail.
                                    label = { Text(strings.text(destination.labelKey), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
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
                        DevBuildBadge(
                            enabled = api == null && platformIsDevEnvironment(),
                            modifier = Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                        OfflineCopyNotice(offlineCopyStatus, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                        if (isLogbook) {
                            io.tripventory.compose.timeline.LogbookHeader(
                                onBack = { navigate(AppRoute.RoadTrips) },
                                onCapture = { showQuickCapture = true },
                                onSettings = if (expandedLayout) null else ({ showOptionsDialog = true }),
                                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = mainContentMaxWidth)
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            androidx.compose.foundation.text.selection.SelectionContainer { LazyColumn(
                state = mainListState,
                modifier = Modifier.widthIn(max = mainContentMaxWidth).fillMaxSize().testTag("main-scroll-list"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 20.dp, top = if (isLogbook) 8.dp else 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (!isLogbook && route !is AppRoute.FlightDetail) item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (selectedDestination == AppDestination.OVERVIEW) {
                                Text("TRIPVENTORY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text(strings.text(selectedDestination.labelKey),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (selectedDestination == AppDestination.EXPLORE) {
                                    FilledTonalButton(
                                        onClick = { showQuickCapture = true },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                            .testTag("global-quick-capture"),
                                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.text(UiTextQuickCapture.ACTION),
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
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
                        }
                        if (selectedDestination == AppDestination.OVERVIEW) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    strings.text(UiText.APP_TAGLINE),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                if (route != AppRoute.Trash) {
                                    io.tripventory.compose.wrapped.OverviewWorldmark(
                                        api = activeTravelDataApi, readCache = readCache, accountNamespace = accountNamespace, airportCatalogue = airportCatalogue,
                                        aircraftTypeApi = activeAircraftTypeApi, refreshKey = listOf(state.savedFlights, dashboardState.summary, pendingMutations),
                                        localRevision = offlineCopyStatus.worldmarkRevision,
                                        showLabel = expandedLayout,
                                        onOpen = { navigate(AppRoute.WrappedWorldmark) }
                                    )
                                }
                            }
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
                if (route == AppRoute.Trash) {
                    item {
                        ActivityTrashPage(
                            api = activeTravelDataApi, strings = strings,
                            onBack = { navigate(AppRoute.Overview) },
                            onRestored = { readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY); controller.launchLoads(listOf(AppLoad.DASHBOARD)) }
                        )
                    }
                }
                if (selectedDestination == AppDestination.OVERVIEW && route != AppRoute.Trash) {
                    item {
                        OverviewTravelCard(
                            api = activeTravelDataApi, catalogue = airportCatalogue, readCache = readCache, outbox = offlineOutbox,
                            accountNamespace = accountNamespace, sightsState = overviewSights, year = selectedRecapYear,
                            onYearSelected = controller::selectRecapYear,
                            onOpenSettings = { showOptionsDialog = true },
                            onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                            onOpenTrips = { navigateTo(AppDestination.ROAD_TRIPS) },
                            refreshKey = overviewRefreshKey,
                            countryPrefsVersion = countryPrefsVersion,
                            onCountryPreferencesChanged = { countryPrefsVersion++ },
                            logbook = activeLogbookApi,
                            sectionPrefs = overviewPrefs,
                            onVisitsChanged = { overviewVisitRevision++ },
                            onToggleSection = { section ->
                                overviewPrefs = overviewPrefs.toggled(section)
                                overviewPrefsStore.save(accountNamespace, overviewPrefs)
                            },
                            placeCatalogue = placeCatalogue,
                            onOpenMarginNoteRoute = { navigate(it) }
                        )
                    }
                    if (dashboardOverviewPanelVisible(dashboardState)) item {
                        DashboardOverviewPanel(
                            dashboardState = dashboardState,
                            strings = strings,
                            onRetryDashboard = { controller.launchLoads(listOf(AppLoad.DASHBOARD)) },
                            onOpenPlaces = { navigateTo(AppDestination.EXPLORE) },
                            onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                            onOpenFlightImport = { navigate(AppRoute.FlightImport) },
                            firstAtlasDismissed = firstAtlasDismissed,
                            onDismissFirstAtlas = { firstAtlasDismissed = true }
                        )
                    }
                    if (overviewPrefs.showRarityVaultPreview) {
                        item {
                            OverviewRarestFindsBand(
                                state = rarestFinds, pendingEdits = pendingMutations.isNotEmpty(),
                                onRetry = { overviewFindReload++ },
                                onOpen = { id -> navigate(AppRoute.EntityCard(id, overviewRoot = id)) }
                            )
                        }
                    }
                }
                (route as? AppRoute.FlightDetail)?.let { detail ->
                    item {
                        FlightDetailPage(
                            flight = state.savedFlights.firstOrNull { it.id == detail.flightId },
                            airports = airportsByIata, api = activeFlightApi, weatherSource = weatherSource, strings = strings,
                            onBack = { navigate(logbookMemory.backFrom(detail, AppRoute.Flights)) },
                            backLabel = logbookMemory.backLabel(detail, strings),
                            onComplete = controller::saveFlightCorrection, onCancel = controller::cancelFlight,
                            onRemoved = {
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                navigate(logbookMemory.backFrom(detail, AppRoute.Flights))
                                controller.launchLoads(reloadsAfterFlightChange())
                            },
                            onCountriesChanged = { controller.launchLoads(listOf(AppLoad.DASHBOARD)) },
                            airportCounters = airportCounters,
                            onOpenPlace = { navigate(AppRoute.EntityCard(it)) },
                            onOpenOptions = if (expandedLayout) null else ({ showOptionsDialog = true }),
                            onQuickCapture = { showQuickCapture = true },
                            travelApi = activeTravelDataApi,
                            onVisitsChanged = {
                                overviewVisitRevision++
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterFlightChange())
                            }
                        )
                    }
                }
                if (route == AppRoute.FlightImport) {
                    item {
                        TextButton(
                            onClick = { navigate(AppRoute.Flights) },
                            modifier = Modifier.testTag("flight-import-back")
                        ) { Text(strings.text(UiTextWorld.EXPLORE_BACK_TO_FLIGHTS)) }
                    }
                    item {
                        io.tripventory.compose.imports.FlightImportHubScreen(
                            api = activeTravelDataApi,
                            accountNamespace = accountNamespace,
                            flightApi = activeFlightApi,
                            airports = airportsByIata,
                            onOpenFlight = { id -> navigate(AppRoute.FlightDetail(id)) },
                            onFlightChanged = { controller.launchLoads(reloadsAfterFlightChange()) },
                            discoveryNavigation = DiscoveryNavigation(
                                addFlight = {
                                    navigateTo(AppDestination.FLIGHTS)
                                    scope.launch { mainListState.scrollToItem(0) }
                                },
                                addPastTrip = { navigateTo(AppDestination.ROAD_TRIPS) },
                                addAirportTrip = { stops -> roadTripPrefill = stops; navigateTo(AppDestination.ROAD_TRIPS) },
                                openEntity = { id -> navigate(AppRoute.EntityCard(id)) }
                            )
                        )
                    }
                }
                if (selectedDestination == AppDestination.FLIGHTS && route == AppRoute.Flights) {
                item {
                    val numberMode = FlightNumberInput.isFlightNumber(state.originInput)
                    val showDestination = !numberMode && (state.originInput.isNotBlank() || state.selectedOrigin != null)
                    val onOriginChange = controller::onOriginChanged
                    val onDestinationChange = controller::onDestinationChanged
                    val onDateChange = controller::onDepartureDateChanged
                    val originFocus = remember { FocusRequester() }
                    LaunchedEffect(captureFocus == QuickCaptureTarget.FLIGHT) {
                        if (captureFocus == QuickCaptureTarget.FLIGHT) {
                            withFrameNanos { }
                            originFocus.requestFocus()
                            captureFocus = null
                        }
                    }
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(strings.text(UiTextAviation.FLIGHT_ADD), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            if (expandedLayout) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = state.originInput,
                                        onValueChange = onOriginChange,
                                        modifier = Modifier.weight(1f).focusRequester(originFocus).testTag("origin-airport-field"),
                                        label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                                        placeholder = { Text(strings.text(UiTextAviation.FLIGHT_ORIGIN_SEARCH)) },
                                        singleLine = true
                                    )
                                    AnimatedVisibility(
                                        visible = showDestination,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        OutlinedTextField(
                                            value = state.destinationInput,
                                            onValueChange = onDestinationChange,
                                            modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                                            label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                                            placeholder = { Text(strings.text(UiTextAviation.AIRPORT_SEARCH)) },
                                            singleLine = true
                                        )
                                    }
                                }
                            } else {
                                OutlinedTextField(
                                    value = state.originInput,
                                    onValueChange = onOriginChange,
                                    modifier = Modifier.fillMaxWidth().focusRequester(originFocus).testTag("origin-airport-field"),
                                    label = { Text(strings.text(UiText.ORIGIN_AIRPORT)) },
                                    placeholder = { Text(strings.text(UiTextAviation.FLIGHT_ORIGIN_SEARCH)) },
                                    singleLine = true
                                )
                                AnimatedVisibility(visible = showDestination) {
                                    OutlinedTextField(
                                        value = state.destinationInput,
                                        onValueChange = onDestinationChange,
                                        modifier = Modifier.fillMaxWidth().testTag("destination-airport-field"),
                                        label = { Text(strings.text(UiText.DESTINATION_AIRPORT)) },
                                        placeholder = { Text(strings.text(UiTextAviation.AIRPORT_SEARCH)) },
                                        singleLine = true
                                    )
                                }
                            }
                            StepDateField(
                                value = state.departureDate, onValueChange = onDateChange, label = strings.text(UiText.DEPARTURE_DATE),
                                tag = "departure-date-field", allowFuture = true, optional = false
                            )
                            if (numberMode) Text(strings.text(UiTextAviation.FLIGHT_NUMBER_MODE_HINT), style = MaterialTheme.typography.bodySmall)
                            if (state.originOptions.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.originOptions.forEach { airport ->
                                        AirportSuggestion(airport) { controller.dispatch(OriginSelected(airport)) }
                                    }
                                }
                            }
                            if (state.destinationOptions.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.destinationOptions.forEach { airport ->
                                        AirportSuggestion(airport) { controller.dispatch(DestinationSelected(airport)) }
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
                    item { ErrorBanner(UserFacingError(message, state.errorSupportCode)) { controller.dispatch(DismissMessage) } }
                }
                state.noticeMessage?.let { message ->
                    item { MessageCard(message, strings, isError = false) { controller.dispatch(DismissMessage) } }
                }
                if (state.phase == FlightSearchPhase.EMPTY) {
                    item { Text(strings.text(UiText.NO_FLIGHTS), style = MaterialTheme.typography.bodyMedium) }
                }
                if (state.candidates.isNotEmpty()) {
                    item { Text(strings.text(UiText.MATCHING_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                    items(state.candidates, key = { it.candidateId }) { option ->
                        FlightCandidateCard(option, state.phase == FlightSearchPhase.SELECTING, strings) { controller.addFlight(option) }
                    }
                }
                if (state.savedFlights.isNotEmpty()) {
                    val countryOf = { iata: String -> airportsByIata[iata]?.countryName }
                    val shown = flightFilter.apply(state.savedFlights, countryOf)
                    item { Text(strings.text(UiText.MY_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                    item { FlightListFilterBar(state.savedFlights, flightFilter, countryOf, strings) { flightFilter = it } }
                    if (flightFilter.hasActiveFilters) {
                        item { Text(if (shown.isEmpty()) strings.text(UiTextAviation.FLIGHT_TIMELINE_EMPTY_FILTERED) else strings.text(UiTextAviation.FLIGHT_TIMELINE_COUNT_SUMMARY, shown.size, state.savedFlights.size), style = MaterialTheme.typography.labelMedium) }
                    }
                    items(shown, key = { it.id }) { flight ->
                        FlightListItem(flight, airportsByIata, strings) { navigate(AppRoute.FlightDetail(flight.id)) }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { navigate(AppRoute.FlightImport) },
                        modifier = Modifier.testTag("open-flight-import")
                    ) { Text(strings.text(UiTextAviation.IMPORT_FLIGHTS)) }
                }
                item { OfflineAirportCaptureHost(airportCatalogue, offlineOutbox, strings, activeFlightApi) { controller.refreshPendingMutations(); controller.performOfflineSync() } }
                item { AirportInsights(airportCatalogue, readCache, offlineOutbox, strings, pendingMutations, activeAircraftTypeApi, activeTravelDataApi, activeRoadTripApi) }
                item { AirportExplorerPanel(activeAirportDirectoryApi, accountNamespace = accountNamespace, collector = remember(airportCatalogue, readCache, offlineOutbox) { AirportCollectorSources(airportCatalogue, readCache, offlineOutbox) }) }
                }
                (route as? AppRoute.RoadTripDetail)?.let { detail ->
                    item {
                        RoadTripDetailPage(
                            activeRoadTripApi, detail.tripId, accountNamespace, strings,
                            onBack = { navigate(logbookMemory.backFrom(detail, AppRoute.RoadTrips)) },
                            backLabel = logbookMemory.backLabel(detail, strings),
                            onEdit = { roadTripToEdit = detail.tripId; navigate(AppRoute.RoadTrips) },
                            onOpenPlace = { navigate(AppRoute.EntityCard(it)) }
                        )
                    }
                }
                if (route == AppRoute.Logbook) {
                    item {
                        io.tripventory.compose.timeline.LogbookRoutePanel(activeLogbookApi, readCache, logbookMemory, ::navigate)
                    }
                }
                if (selectedDestination == AppDestination.ROAD_TRIPS && route !is AppRoute.RoadTripDetail && route != AppRoute.Logbook) {
                    item {
                        RoadTripPanel(
                            activeRoadTripApi, locationRecorder, offlineOutbox, languageTag = activeLanguageTag, accountNamespace = accountNamespace,
                            onOpenTrip = { navigate(AppRoute.RoadTripDetail(it)) }, editTripId = roadTripToEdit, onEditHandled = { roadTripToEdit = null },
                            prefillStops = roadTripPrefill, onPrefillHandled = { roadTripPrefill = null },
                            placeCatalogue = placeCatalogue,
                            quickCapture = captureFocus == QuickCaptureTarget.TRIP,
                            onQuickCaptureHandled = { captureFocus = null }
                        ) { controller.performOfflineSync() }
                    }
                    item {
                        RoadTripGpxImportPanel(
                            api = activeRoadTripApi,
                            travelDataApi = activeTravelDataApi,
                            strings = strings,
                            onCreated = { navigate(AppRoute.RoadTripDetail(it)) },
                            onLandmarksSaved = { controller.launchLoads(reloadsAfterFlightChange()) }
                        )
                    }
                    item {
                        androidx.compose.material3.TextButton(
                            onClick = { navigate(AppRoute.Logbook) },
                            modifier = Modifier.testTag("open-logbook")
                        ) { androidx.compose.material3.Text(strings.text(UiTextWorld.LOGBOOK_OPEN)) }
                    }
                }
                (route as? AppRoute.EntityCard)?.let { card ->
                    item {
                        io.tripventory.compose.explore.EntityDetailPage(
                            api = activeTravelDataApi, entityId = card.entityId,
                            setBrowseMemory = setBrowseMemory,
                            openCheckIn = captureCheckInEntity == card.entityId,
                            onCheckInOpened = { captureCheckInEntity = null },
                            backLabel = if (card.overviewRoot != null) strings.text(UiText.NAV_OVERVIEW) else logbookMemory.backLabel(card, strings),
                            onBack = {
                                val parent = setBrowseMemory.backFrom(card.entityId)
                                val root = card.overviewRoot
                                navigate(parent?.let { AppRoute.EntityCard(it, root) }
                                    ?: root?.takeIf { it != card.entityId }?.let { AppRoute.EntityCard(it, root) }
                                    ?: if (root != null) AppRoute.Overview else logbookMemory.backFrom(card, AppRoute.Explore()))
                            },
                            onOpenEntity = { id ->
                                if (id != card.entityId) {
                                    setBrowseMemory.openMember(card.entityId, id)
                                    navigate(AppRoute.EntityCard(id, card.overviewRoot))
                                }
                            },
                            onChanged = { controller.launchLoads(reloadsAfterFlightChange()) }
                        )
                    }
                }
                if (selectedDestination == AppDestination.ACHIEVEMENTS) {
                    item {
                        io.tripventory.compose.achievements.AchievementsScreen(
                            api = activeTravelDataApi,
                            readCache = readCache,
                            accountNamespace = accountNamespace,
                            airportCatalogue = airportCatalogue,
                            aircraftTypeApi = activeAircraftTypeApi,
                            journey = (route as? AppRoute.WrappedJourney)?.let { io.tripventory.shared.domain.wrapped.WrappedRange.parse(it.from, it.to) },
                            worldmark = route == AppRoute.WrappedWorldmark
                        )
                    }
                }
                if (selectedDestination == AppDestination.EXPLORE && route !is AppRoute.EntityCard) {
                    item {
                        io.tripventory.compose.explore.ExploreScreen(
                            api = activeTravelDataApi,
                            airportCatalogue = airportCatalogue,
                            readCache = readCache,
                            offlineOutbox = offlineOutbox,
                            accountNamespace = accountNamespace,
                            countryPrefsVersion = countryPrefsVersion,
                            onOpenRoadTrips = { navigateTo(AppDestination.ROAD_TRIPS) },
                            onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                            onOpenFlight = { id -> navigate(AppRoute.FlightDetail(id)) },
                            section = (route as? AppRoute.Explore)?.section,
                            onSectionChanged = { navigate(AppRoute.Explore(it)) },
                            onOpenEntity = { navigate(AppRoute.EntityCard(it)) },
                            onSearchEntity = { id ->
                                val checkIn = captureCheckInSearch
                                navigate(AppRoute.EntityCard(id))
                                if (checkIn) captureCheckInEntity = id
                            },
                            quickCapture = captureFocus == QuickCaptureTarget.CHECK_IN,
                            onQuickCaptureHandled = { captureFocus = null },
                            placeCatalogue = placeCatalogue
                        ) { controller.refreshPendingMutations() }
                    }
                }
                if (selectedDestination == AppDestination.EXPLORE && route !is AppRoute.EntityCard) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        Text(strings.text(UiText.SHARED_UI_NOTE), style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { uriHandler.openUri("https://www.geonames.org/") }) {
                            Text(strings.text(UiText.GEO_CREDIT), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }}
                            if (!dockCapture && !captureInHeader) {
                                FloatingActionButton(
                                    onClick = { showQuickCapture = true },
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).testTag("global-quick-capture")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                                }
                            }
                        }
                        if (dockCapture) {
                            GlobalCaptureDock(
                                showCapture = !captureInHeader,
                                syncConflictCount = pendingMutations.count { it.state == io.tripventory.shared.offline.MutationState.CONFLICT },
                                onCapture = { showQuickCapture = true },
                                onConflicts = { showConflictDrawer = true }
                            )
                        }
                        if (!expandedLayout) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                AppDestination.entries.forEach { destination ->
                                    NavigationBarItem(
                                        selected = selectedDestination == destination,
                                        onClick = { navigateTo(destination) },
                                        icon = { AppDestinationIcon(destination) },
                                        label = {
                                            val labelKey = if (destination == AppDestination.ACHIEVEMENTS) UiText.NAV_ACHIEVEMENTS_COMPACT else destination.labelKey
                                            Text(strings.text(labelKey), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        },
                                        alwaysShowLabel = true,
                                        modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }  // closes the SelectionContainer around the app content
            if (showConflictDrawer) {
                io.tripventory.compose.offline.SyncConflictDrawer(
                    queue = pendingMutations,
                    onDismiss = { showConflictDrawer = false },
                    onSaveTimes = { mutation, payload ->
                        scope.launch {
                            bestEffort { offlineOutbox.resolveConflict(mutation.clientMutationId, payload, mutation.baseVersion) }
                            controller.refreshPendingMutations()
                            controller.performOfflineSync()
                        }
                    },
                    onChoice = { mutation, choice ->
                        scope.launch {
                            bestEffort {
                                // Edit Times is handled by the drawer's own editor (onSaveTimes); only Save Date-Only / Discard arrive here.
                                if (choice != io.tripventory.shared.offline.ConflictChoice.EDIT_TIMES) io.tripventory.shared.offline.ConflictResolution.apply(offlineOutbox, mutation, choice)
                            }
                            controller.refreshPendingMutations()
                            controller.performOfflineSync()
                        }
                    }
                )
            }
            if (showQuickCapture) {
                QuickCaptureSheet(
                    onDismiss = { showQuickCapture = false },
                    onAddFlight = { openCapture(QuickCaptureTarget.FLIGHT) },
                    onAddTrip = { openCapture(QuickCaptureTarget.TRIP) },
                    onCheckIn = { openCapture(QuickCaptureTarget.CHECK_IN) },
                    onImport = { openCapture(QuickCaptureTarget.IMPORT) },
                    api = activeFlightApi,
                    onPasted = { controller.launchLoads(reloadsAfterFlightChange()) }
                )
            }
            if (showOptionsDialog) {
                androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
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
                                    controller.dismissMessages()
                                }
                            )
                            HorizontalDivider()
                            TextButton(
                                onClick = { showOptionsDialog = false; navigate(AppRoute.Trash) },
                                modifier = Modifier.fillMaxWidth().testTag("open-trash")
                            ) { Text(strings.text(UiTextTrash.OPEN)) }
                            HorizontalDivider()
                            CountryCountingPreferencesSection(
                                api = activeTravelDataApi,
                                offlineOutbox = offlineOutbox,
                                accountNamespace = accountNamespace,
                                refreshOfflineQueue = { controller.refreshPendingMutations() },
                                onPreferencesUpdated = {
                                    countryPrefsVersion++
                                }
                            )
                            HorizontalDivider()
                            io.tripventory.compose.settings.PrivacySettingsSection(
                                api = activeTravelDataApi
                            )
                            HorizontalDivider()
                            io.tripventory.compose.settings.AccountDataSection(
                                api = activeTravelDataApi,
                                onAccountErased = {
                                    readCache.clearAll()
                                    for (mutation in offlineOutbox.pending()) {
                                        offlineOutbox.remove(mutation.clientMutationId)
                                    }
                                    showOptionsDialog = false
                                    if (googleAuthProvider != null) {
                                        googleAuthProvider.signOut()
                                        googleAccount = null
                                    } else {
                                        controller.start()
                                    }
                                }
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showOptionsDialog = false }) {
                            Text(strings.text(UiTextWorld.COUNTRY_CLOSE))
                        }
                    }
                ) }
            }
        }
    }
    }
}

package io.tripventory.compose

import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.explore.lens.rememberTripSourcesValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationBarItem
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.width
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.SavedFlightFilter
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.UriHandler
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.explore.ExploreSection
import io.tripventory.compose.explore.SetBrowseMemory
import io.tripventory.compose.settings.SettingsGroup
import io.tripventory.compose.settings.SettingsHost
import io.tripventory.compose.telemetry.FunnelOnboardingConsentCard
import io.tripventory.compose.timeline.LogbookApi
import io.tripventory.compose.timeline.LogbookMemoryNavigation
import io.tripventory.shared.domain.AddFlightState
import io.tripventory.shared.domain.DashboardUiState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.CoroutineScope

@Composable
internal fun AppRouteHost(
    accountNamespace: String,
    motionExportController: io.tripventory.compose.motion.export.WrappedMotionExportController? = null,
    activeAircraftTypeApi: AircraftTypeApi,
    activeAirportDirectoryApi: AirportDirectoryApi,
    activeFlightApi: FlightApi,
    activeLanguageTag: String,
    activeLogbookApi: LogbookApi,
    activeRoadTripApi: RoadTripApi,
    activeStoryApi: io.tripventory.compose.story.StoryApi,
    activeTravelDataApi: TravelDataApi,
    entityDetailApi: TravelDataApi,
    overviewPrefsStore: OverviewSectionPrefsStore,
    showDeveloperBadge: Boolean,
    airportCatalogue: AirportOfflineCatalogue,
    airportCatalogueRefreshPending: Boolean,
    airportCounters: Map<String, AirportCounters>,
    airportsByIata: Map<String, AirportSnapshotEntryDto>,
    controller: AppSessionController,
    dashboardState: DashboardUiState,
    displayLanguage: UiLanguage,
    exploreStore: ExploreStateStore,
    flightHistoryAvailability: FlightHistoryAvailability,
    funnelTelemetry: FunnelTelemetryController,
    briefingAccessAllowed: Boolean,
    briefingMutations: Set<String>,
    googleAuthProvider: GoogleAuthProvider?,
    locationRecorder: DeviceLocationRecorder?,
    logbookMemory: LogbookMemoryNavigation,
    mainListState: LazyListState,
    offlineCopyStatus: OfflineCopyStatus,
    offlineOutbox: OfflineOutbox,
    overviewRefreshKey: Any?,
    overviewSights: OverviewSightsState,
    pendingMutations: List<PendingMutation>,
    placeCatalogue: PlaceOfflineCatalogue,
    preferences: Settings,
    rarestFinds: RarestFindsState,
    readCache: OfflineReadCache,
    selectedRecapYear: Int?,
    setBrowseMemory: SetBrowseMemory,
    scope: CoroutineScope,
    state: AddFlightState,
    strings: UiStrings,
    uriHandler: UriHandler,
    weatherSource: AirportWeatherSource,
    navigate: (AppRoute) -> Unit,
    navigateTo: (AppDestination) -> Unit,
    navigateFeature: (AppRoute) -> Unit,
    onLeaveSettings: () -> Unit,
    openCapture: (QuickCaptureTarget) -> Unit,
    reloadsAfterFlightChange: () -> List<AppLoad>,
    captureCheckInEntityState: MutableState<String?>,
    captureFocusState: MutableState<QuickCaptureTarget?>,
    countryPrefsVersionState: MutableState<Int>,
    firstAtlasDismissedState: MutableState<Boolean>,
    flightFilterState: MutableState<SavedFlightFilter>,
    googleAccountState: MutableState<GoogleAccount?>,
    accountCleanupWarning: Boolean,
    accountCleanupText: String = UiTextAccount.LOCAL_CLEANUP_UNVERIFIED,
    onAccountCleanup: (io.tripventory.compose.settings.AccountCleanup) -> Unit,
    overviewFindReloadState: MutableState<Int>,
    overviewPrefsState: MutableState<OverviewSectionPrefs>,
    overviewVisitRevisionState: MutableState<Int>,
    preferredLanguageState: MutableState<String>,
    roadTripPrefillState: MutableState<List<PlaceDto>?>,
    roadTripToEditState: MutableState<String?>,
    routeState: MutableState<AppRoute>,
    showConflictDrawerState: MutableState<Boolean>,
    showFlightEditorState: MutableState<Boolean>,
    showFlightToolsState: MutableState<Boolean>,
    showQuickCaptureState: MutableState<Boolean>,
    wrappedStudioOpenState: MutableState<Boolean>
) {
    var captureCheckInEntity by captureCheckInEntityState
    var captureFocus by captureFocusState
    var countryPrefsVersion by countryPrefsVersionState
    var firstAtlasDismissed by firstAtlasDismissedState
    var flightFilter by flightFilterState
    var googleAccount by googleAccountState
    var overviewFindReload by overviewFindReloadState
    var overviewPrefs by overviewPrefsState
    var overviewVisitRevision by overviewVisitRevisionState
    var preferredLanguage by preferredLanguageState
    var roadTripPrefill by roadTripPrefillState
    var roadTripToEdit by roadTripToEditState
    var route by routeState
    val worldmark = io.tripventory.compose.wrapped.rememberWorldmarkReturn(accountNamespace, route)
    var showConflictDrawer by showConflictDrawerState
    var showFlightEditor by showFlightEditorState
    var showFlightTools by showFlightToolsState
    val visitDraft = remember(accountNamespace) { VisitDraft() }
    val visitSaveScope = androidx.compose.runtime.key(accountNamespace) { androidx.compose.runtime.rememberCoroutineScope() }
    val albumNavigationMemory = remember(accountNamespace) { io.tripventory.compose.explore.album.AlbumNavigationMemory() }
    val flightToolsFocus = remember(accountNamespace) { FocusRequester() }
    var toolsFocusAttached by remember(accountNamespace, route == AppRoute.Flights) { mutableStateOf(false) }
    var firstRecordFocus by remember(accountNamespace, route == AppRoute.Flights) {
        mutableStateOf<FocusRequester?>(null)
    }
    var selectedAirport by remember(accountNamespace, showFlightTools, route == AppRoute.Flights) {
        mutableStateOf<AirportDirectoryItemDto?>(null)
    }
    LaunchedEffect(selectedAirport?.geoEntityId) {
        if (selectedAirport != null) {
            androidx.compose.runtime.withFrameNanos { }
            mainListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "flight-tools-airport-explorer" }
                ?.let { mainListState.scrollToItem(it.index) }
        }
    }
    var showQuickCapture by showQuickCaptureState
    var wrappedStudioOpen by wrappedStudioOpenState
    val funnelConsentState by funnelTelemetry.consentState.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    val selectedDestination = route.destination()
    val unvisitedTimeline = rememberUnvisitedTimelineReader(readCache, activeTravelDataApi, accountNamespace,
        selectedDestination == AppDestination.OVERVIEW && route != AppRoute.Trash && route !is AppRoute.TravelStory,
        googleAuthProvider, googleAccountState)
    val isSettings = route is AppRoute.Settings
    val uiStrings = strings

    val activeStoryDraftId = io.tripventory.compose.story.rememberActiveStoryDraftId(
        storyApi = activeStoryApi,
        accountNamespace = accountNamespace,
        refreshKey = showQuickCapture
    )
    val storyVoiceCapability = remember { io.tripventory.compose.platform.platformStoryVoiceCapability() }
    val evidenceReturnMemory = remember(accountNamespace) { io.tripventory.compose.explore.EvidenceReturnMemory() }
    val openEvidenceTarget = evidenceReturnMemory.opener(navigate)

    CompositionLocalProvider(
        LocalUiStrings provides uiStrings,
        rememberTripSourcesValue(accountNamespace, state.savedFlights, airportCatalogue, placeCatalogue, exploreStore, activeTravelDataApi),
        io.tripventory.compose.flight.preview.LocalWindowCatalogue provides placeCatalogue,
        LocalOfflineCopyStatus provides offlineCopyStatus,
        LocalAccountReadCache provides (accountNamespace to readCache),
        io.tripventory.compose.explore.LocalOpenPersonalFitSettings provides {
            navigate(AppRoute.Settings(SettingsGroup.PERSONAL_FIT.slug))
        },
        io.tripventory.compose.countryprofile.LocalOpenCountryProfile provides { key ->
            navigate(AppRoute.CountryProfile(key))
        },
    ) {
    TripventoryTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            io.tripventory.compose.explore.InkInMomentHost(accountNamespace, route, activeTravelDataApi, exploreStore) {
            io.tripventory.compose.autovisit.AutoVisitArrivalEffect(placeCatalogue, activeLanguageTag)
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val expandedLayout = maxWidth >= 840.dp
                val railWidth = if (expandedLayout) 96.dp else 0.dp
                val isLogbook = route == AppRoute.Logbook
                val inFlightJourney = route is AppRoute.FlightJourney
                val isStoryTaskRoute = route is AppRoute.TravelStory || route is AppRoute.JourneyDetail
                val isExploreMap = selectedDestination == AppDestination.EXPLORE &&
                    (route as? AppRoute.Explore)?.let {
                        it.section == null || it.section.equals("map", ignoreCase = true)
                    } == true
                val isExploreMapPhone = !expandedLayout && isExploreMap
                val mainContentMaxWidth = when {
                    isExploreMap -> 1920.dp
                    isLogbook -> 760.dp
                    route is AppRoute.FlightDetail -> 1280.dp
                    else -> 1040.dp
                }
                val bodyWidth = maxWidth - railWidth
                val viewportHeight = maxHeight
                val hasSyncConflicts = pendingMutations.any { it.state == io.tripventory.shared.offline.MutationState.CONFLICT }
                val inWrappedStudio = selectedDestination == AppDestination.ACHIEVEMENTS && wrappedStudioOpen
                val chrome = resolveAppChromeLayout(
                    route = route,
                    expandedLayout = expandedLayout,
                    hasSyncConflicts = hasSyncConflicts,
                    inWrappedStudio = inWrappedStudio,
                    bodyWidthDp = bodyWidth.value,
                    mainContentMaxWidthDp = mainContentMaxWidth.value,
                )
                val isCountryMemories = route.isCountryMemoriesRoute()
                val isOverviewPage = selectedDestination == AppDestination.OVERVIEW && !isCountryMemories
                val isFirstRunOverview = isOverviewPage &&
                    route == AppRoute.Overview &&
                    io.tripventory.compose.overview.firstAtlasEntryVisible(dashboardState, firstAtlasDismissed)
                val overviewWidgetsVisible = io.tripventory.compose.overview.overviewDisclosuresVisible(
                    state = dashboardState, dismissed = firstAtlasDismissed,
                    isFirstRunOverview = isFirstRunOverview, hasWidgetDeepLink = route.overviewWidget() != null,
                )
                val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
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
                                    selected = !isSettings && selectedDestination == destination,
                                    onClick = { navigateTo(destination) },
                                    icon = { AppDestinationIcon(destination) },
                                    // Ellipsize long labels within the rail.
                                    label = { Text(strings.text(destination.labelKey), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    alwaysShowLabel = true,
                                    modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            NavigationRailItem(
                                selected = isSettings,
                                onClick = { if (!isSettings) navigate(AppRoute.Settings()) },
                                icon = { Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE)) },
                                label = { Text(strings.text(UiText.SETTINGS_TITLE)) },
                                alwaysShowLabel = true,
                                modifier = Modifier.testTag("navigation-options")
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                        OfflineModeNotice()
                        DevBuildBadge(
                            enabled = showDeveloperBadge,
                            modifier = Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 4.dp)
                        )
                        OfflineCopyNotice(offlineCopyStatus, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                        if (isLogbook) {
                            io.tripventory.compose.timeline.LogbookHeader(
                                onBack = { navigate(AppRoute.RoadTrips) },
                                onCapture = { showQuickCapture = true },
                                onSettings = if (expandedLayout) null else ({ navigate(AppRoute.Settings()) }),
                                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = mainContentMaxWidth)
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val settingsRoute = route as? AppRoute.Settings
            if (settingsRoute != null) {
                SettingsHost(
                    selectedGroup = SettingsGroup.fromSlug(settingsRoute.group),
                    expandedLayout = expandedLayout,
                    selectedCode = preferredLanguage,
                    displayLanguage = displayLanguage,
                    strings = strings,
                    api = activeTravelDataApi,
                    offlineOutbox = offlineOutbox,
                    accountNamespace = accountNamespace,
                    countryPrefsVersion = countryPrefsVersion,
                    googleAccount = googleAccount,
                    onSignOut = if (googleAuthProvider != null && googleAccount != null) {
                        {
                            funnelTelemetry.withAccountBoundary {
                                try {
                                    runCatching { motionExportController?.eraseAccount(accountNamespace) }
                                } finally {
                                    try { googleAuthProvider.signOut() } finally { googleAccount = null }
                                }
                            }
                        }
                    } else null,
                    refreshOfflineQueue = { controller.refreshPendingMutations() },
                    onBack = {
                        if (!expandedLayout && settingsRoute.group != null) {
                            navigate(AppRoute.Settings())
                        } else {
                            onLeaveSettings()
                        }
                    },
                    onSelectGroup = { group -> navigate(AppRoute.Settings(group.slug)) },
                    onOpenTrash = { navigate(AppRoute.Trash) },
                    onLanguageSelected = { code ->
                        preferences.putString("tripventory.ui.language", code)
                        preferredLanguage = code
                        controller.dismissMessages()
                    },
                    onCountryPreferencesChanged = { countryPrefsVersion++ },
                    onAccountErased = {
                        funnelTelemetry.withAccountBoundary {
                            // Remote erasure has succeeded. Attempt each local cleanup even
                            // if another fails; never leave the old authenticated session active.
                            io.tripventory.compose.settings.cleanUpErasedAccount(
                                accountNamespace, onAccountCleanup, readCache, offlineOutbox,
                                eraseMotion = { motionExportController?.eraseAccount(accountNamespace) },
                            ) {
                                navigate(AppRoute.Overview)
                                if (googleAuthProvider != null) {
                                    try {
                                        googleAuthProvider.signOut()
                                    } finally {
                                        googleAccount = null
                                    }
                                }
                            }
                            if (googleAuthProvider == null) controller.start()
                        }
                    },
                    funnelConsentState = funnelConsentState,
                    funnelCapability = funnelTelemetry.capability,
                    onToggleFunnelConsent = { enabled ->
                        if (enabled) funnelTelemetry.optIn() else funnelTelemetry.withdrawConsent()
                    },
                    onShareSnapshotCreated = { funnelTelemetry.onShareSnapshotCreated() },
                    storyApi = activeStoryApi
                )
            } else if (inFlightJourney) {
                val journeyRoute = route as AppRoute.FlightJourney
                io.tripventory.compose.flight.journey.LiveFlightJourneyScreen(
                    flightId = journeyRoute.flightId,
                    readCache = readCache,
                    placeCatalogue = placeCatalogue,
                    api = activeFlightApi,
                    strings = strings,
                    airportsByIata = airportsByIata,
                    onBack = { navigate(AppRoute.FlightDetail(journeyRoute.flightId)) },
                    modifier = Modifier.fillMaxSize()
                )
    } else if (isStoryTaskRoute) {
      androidx.compose.foundation.text.selection.SelectionContainer {
        io.tripventory.compose.story.StoryFocusedHost(
          route = route,
          storyApi = activeStoryApi,
          travelDataApi = activeTravelDataApi,
          maxContentWidth = mainContentMaxWidth,
          accountNamespace = accountNamespace,
          onNavigate = navigate,
          onSavedRefresh = {
            overviewVisitRevision++
            readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
            controller.launchLoads(reloadsAfterFlightChange())
          }
        )
      }
            } else {
            val historyFlights = state.savedFlights
            val historyFilter = flightFilter
            val connections = if (route == AppRoute.Flights) remember(historyFlights, airportsByIata) {
                flightConnections(historyFlights, airportsByIata)
            } else emptyMap()
            val flightHistory = if (route == AppRoute.Flights) {
                rememberFlightHistoryProjection(historyFlights, historyFilter, airportsByIata)
            } else null
            val preview = if (flightHistory != null && !showFlightEditor && !showFlightTools && flightHistoryAvailability == FlightHistoryAvailability.READY)
                rememberFlightPlanPreview(accountNamespace, activeFlightApi, historyFlights, dashboardState.summary, overviewVisitRevision, pendingMutations) else null
            val listLayout = resolveAppListLayout(route, expandedLayout, chrome, isFirstRunOverview, isExploreMapPhone, safeInsets)
            val compactTrips = listLayout.compactTrips
            var mainViewportPx by remember { mutableStateOf(0) }
            var globalHeaderPx by remember { mutableStateOf(0) }
            val wideRouteContentHeight = resolveWideRouteContentHeight(
                expandedLayout, mainViewportPx, globalHeaderPx, chrome.showGlobalHeader, LocalDensity.current,
                listLayout.padding.calculateTopPadding(), listLayout.padding.calculateBottomPadding(), listLayout.itemSpacing,
            )
            val placeContent = rememberPlaceContentRenderer(
                api = activeTravelDataApi,
                route = route,
                selectedDestination = selectedDestination,
                briefingAccessAllowed = briefingAccessAllowed,
                savedFlights = state.savedFlights,
                pendingMutations = pendingMutations,
                flightHistoryAvailability = flightHistoryAvailability,
                airportCatalogue = airportCatalogue,
                airportCatalogueRefreshPending = airportCatalogueRefreshPending,
                readCache = readCache,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                visitDraft = visitDraft,
                visitSaveScope = visitSaveScope,
                albumNavigationMemory = albumNavigationMemory,
                exploreStore = exploreStore,
                placeCatalogue = placeCatalogue,
                captureFocus = captureFocus,
                onQuickCaptureHandled = { captureFocus = null },
                onCheckInEntity = { id -> captureCheckInEntity = id },
                searchEditorObscured = showQuickCapture || isSettings || showConflictDrawer,
                isExploreMapPhone = isExploreMapPhone,
                onQuickCapture = { showQuickCapture = true },
                navigate = navigate,
                navigateTo = navigateTo,
                navigateFeature = navigateFeature,
                evidenceReturnMemory = evidenceReturnMemory,
                onOpenEvidenceTarget = openEvidenceTarget,
                onVisitsChanged = { overviewVisitRevision++; controller.launchLoads(reloadsAfterFlightChange()) },
                wideRouteContentHeight = wideRouteContentHeight,
                refreshOfflineQueue = { controller.refreshPendingMutations() },
            )
            val showFirstAtlasFirst = isOverviewPage &&
                route != AppRoute.Trash && route !is AppRoute.TravelStory &&
                io.tripventory.compose.overview.firstAtlasEntryVisible(dashboardState, firstAtlasDismissed)
            val overviewAirportRankingVisible = !isFirstRunOverview && !showFirstAtlasFirst
            val overviewItemsBeforeWidgets = (if (chrome.showGlobalHeader) 1 else 0) +
                (if (dashboardOverviewPanelVisible(dashboardState, disconnected)) 1 else 0) +
                (if (!isFirstRunOverview) 1 else 0) +
                (if (!isFirstRunOverview && overviewPrefs.showRarityVaultPreview) 1 else 0) +
                (if (overviewAirportRankingVisible) 1 else 0)
            val overviewLedgerDemanded = if (isOverviewPage && route != AppRoute.Trash && route !is AppRoute.TravelStory) {
                rememberOverviewLedgerDemand(route, mainListState, accountNamespace)
            } else false
            if (isOverviewPage && route != AppRoute.Trash && route !is AppRoute.TravelStory) {
                OverviewAnchor(route, mainListState, overviewItemsBeforeWidgets)
            }
            androidx.compose.foundation.text.selection.SelectionContainer { LazyColumn(
                state = mainListState,
                modifier = Modifier.widthIn(max = mainContentMaxWidth).fillMaxSize().testTag("main-scroll-list")
                    .onSizeChanged { mainViewportPx = it.height },
                contentPadding = listLayout.padding,
                verticalArrangement = Arrangement.spacedBy(listLayout.itemSpacing)
            ) {
                // The first-run and normal header have different lazy content insets.
                // Recreate the header's semantics with the actual layout instead of retaining
                // a stale accessibility target when the welcome screen is dismissed.
                if (chrome.showGlobalHeader) item(key = if (isFirstRunOverview) "first-atlas-header" else "global-header") {
                    Column(
                        modifier = (if (isFirstRunOverview) Modifier.padding(horizontal = 20.dp) else Modifier)
                            .testTag(if (isFirstRunOverview) "first-atlas-header" else "global-header")
                            .onSizeChanged { globalHeaderPx = it.height },
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (selectedDestination == AppDestination.OVERVIEW) {
                                Text("TRIPVENTORY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text(strings.text(if (route == AppRoute.Flights) UiText.MY_FLIGHTS else selectedDestination.labelKey),
                                    modifier = Modifier.weight(1f),
                                    style = if (compactTrips) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            }
                            GlobalHeaderActions(
                                route = route,
                                selectedDestination = selectedDestination,
                                expandedLayout = expandedLayout,
                                inWrappedStudio = inWrappedStudio,
                                isFirstRunOverview = isFirstRunOverview,
                                strings = strings,
                                onQuickCapture = { showQuickCapture = true },
                                onOpenSettings = { navigate(AppRoute.Settings()) },
                            )
                        }
          if (isOverviewPage && route !is AppRoute.TravelStory && !isFirstRunOverview) {
                            // The first-run hero already presents the tagline, including on deep Overview routes.
                            if (!showFirstAtlasFirst) io.tripventory.compose.wrapped.OverviewTitle {
                                if (route != AppRoute.Trash) {
                                    io.tripventory.compose.wrapped.OverviewWorldmark(
                                        api = activeTravelDataApi, readCache = readCache, accountNamespace = accountNamespace, airportCatalogue = airportCatalogue,
                                        aircraftTypeApi = activeAircraftTypeApi, refreshKey = listOf(state.savedFlights, dashboardState.summary, pendingMutations),
                                        cataloguePending = airportCatalogueRefreshPending, timelineReader = unvisitedTimeline,
                                        hasVisits = (dashboardState.summary?.visitedPlaces ?: 0) > 0,
                                        localRevision = offlineCopyStatus.worldmarkRevision,
                                        showLabel = expandedLayout, worldmark = worldmark,
                                        navigate = navigate
                                    )
                                }
                            }
                            if (googleAuthProvider != null && googleAccount != null) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(googleAccount?.email ?: googleAccount?.displayName ?: strings.text(UiText.AUTH_GOOGLE_ACCOUNT), style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = {
                                        val boundary = funnelTelemetry.beginAccountBoundary()
                                        scope.launch {
                                            funnelTelemetry.withAccountBoundary(boundary) {
                                                try {
                                                    runCatching { motionExportController?.eraseAccount(accountNamespace) }
                                                } finally {
                                                    try { googleAuthProvider.signOut() } finally { googleAccount = null }
                                                }
                                            }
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
                            onRestored = {
                                overviewVisitRevision++
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterTrashRestore())
                            }
                        )
                    }
                }
      if (isOverviewPage && route != AppRoute.Trash && route !is AppRoute.TravelStory) {
          val emitDashboardPanel: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
            if (dashboardOverviewPanelVisible(dashboardState, disconnected)) item {
              DashboardOverviewPanel(
                dashboardState = dashboardState,
                strings = strings,
                onRetryDashboard = { controller.launchLoads(listOf(AppLoad.DASHBOARD)) },
                onOpenPlaces = { navigateTo(AppDestination.EXPLORE) },
                onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                onOpenFlightImport = { navigate(AppRoute.FlightImport) },
                firstAtlasDismissed = firstAtlasDismissed,
                onDismissFirstAtlas = {
                  firstAtlasDismissed = true
                  preferences.putBoolean("tripventory.first_atlas.dismissed.$accountNamespace", true)
                  funnelTelemetry.onOnboardingDismissed()
                },
                onStartVoiceStory = if (storyVoiceCapability.offersVoiceEntry) {
                  { navigate(AppRoute.TravelStory(startVoice = true)) }
                } else null,
                onStartTextStory = { navigate(AppRoute.TravelStory()) },
                viewportHeight = viewportHeight,
                onFirstAtlasPresented = { funnelTelemetry.onOnboardingSourceChooserShown(isFirstRunFlow = true) },
                telemetryConsentSlot = {
                  if (funnelTelemetry.capability.enabled && funnelConsentState.needsOnboardingPrompt) {
                    FunnelOnboardingConsentCard(
                      onAllow = { funnelTelemetry.optIn() },
                      onDecline = { funnelTelemetry.decline() }
                    )
                  }
                }
              )
            }
          }
          if (showFirstAtlasFirst) emitDashboardPanel()
          if (!isFirstRunOverview) item {
              OverviewTravelCard(
                  historyFlights = historyFlights,
                  onOpenAtlasFlight = { navigate(AppRoute.FlightDetail(it)) },
                  api = activeTravelDataApi, catalogue = airportCatalogue, readCache = readCache, outbox = offlineOutbox,
                  accountNamespace = accountNamespace, sightsState = overviewSights, year = selectedRecapYear,
                  airportCatalogueRefreshPending = airportCatalogueRefreshPending,
                  onYearSelected = controller::selectRecapYear,
                  onOpenSettings = { navigate(AppRoute.Settings()) },
                  onOpenFlights = { navigateTo(AppDestination.FLIGHTS) },
                  onOpenTrips = { navigateTo(AppDestination.ROAD_TRIPS) },
                  refreshKey = overviewRefreshKey,
                  countryPrefsVersion = countryPrefsVersion,
                  onCountryPreferencesChanged = { countryPrefsVersion++ },
                  logbook = activeLogbookApi,
                  sectionPrefs = overviewPrefs,
                  onVisitsChanged = { overviewVisitRevision++ },
                  funnelTelemetry = funnelTelemetry,
                  onToggleSection = { section ->
                      overviewPrefs = overviewPrefs.toggled(section)
                      overviewPrefsStore.save(accountNamespace, overviewPrefs)
                  },
                  placeCatalogue = placeCatalogue,
                  onOpenMarginNoteRoute = { navigate(it) }
              )
          }
          if (!showFirstAtlasFirst) emitDashboardPanel()
                    if (!isFirstRunOverview && overviewPrefs.showRarityVaultPreview) {
                        item {
                            OverviewRarestFindsBand(
                                state = rarestFinds, pendingEdits = pendingMutations.isNotEmpty(),
                                onRetry = { overviewFindReload++ },
                                onOpen = { id -> navigate(AppRoute.EntityCard(id, overviewRoot = id)) }
                            )
                        }
                    }
                    if (overviewAirportRankingVisible) unvisitedAirportsItem(
                        airportCatalogue, readCache, offlineOutbox, strings, overviewRefreshKey, flightHistoryAvailability,
                        flightHistoryAllowed = briefingAccessAllowed, state.savedFlights, activeTravelDataApi,
                        accountNamespace, googleAuthProvider, googleAccountState,
                        onRetryHistory = { controller.launchLoads(listOf(AppLoad.FLIGHTS)) },
                        timelineReader = unvisitedTimeline,
                    )
                    if (overviewWidgetsVisible) {
                        overviewPlaceWidgets(route, viewportHeight, overviewLedgerDemanded, placeContent)
                    }
                }
                (route as? AppRoute.FlightDetail)?.let { detail ->
                    item {
                        FlightDetailPage(
                            airportCatalogue = airportCatalogue, compactDetail = chrome.focusedNarrowDetail,
                            flight = state.savedFlights.firstOrNull { it.id == detail.flightId },
                            potentialHistoryAvailability = flightHistoryAvailability,
                            briefingReadCache = readCache,
                            briefingBlockedByPendingCorrection = !briefingAccessAllowed || detail.flightId in briefingMutations ||
                                hasPendingBriefingCorrection(pendingMutations, detail.flightId),
                            canReadBriefing = { controller.canReadFlightBriefing(detail.flightId) },
                            airports = airportsByIata, api = activeFlightApi, weatherSource = weatherSource, strings = strings,
                            onBack = { navigate(evidenceReturnMemory.consumeBackFrom(detail) ?: logbookMemory.backFrom(detail, AppRoute.Flights)) },
                            backLabel = logbookMemory.backLabel(detail, strings),
                            onComplete = controller::saveFlightCorrection, onCancel = controller::cancelFlight,
                            onRemoved = {
                                forgetFlightBriefing(readCache, detail.flightId)
                                io.tripventory.compose.flight.journey.removePreparedJourney(readCache, detail.flightId)
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                navigate(logbookMemory.backFrom(detail, AppRoute.Flights))
                                controller.launchLoads(reloadsAfterFlightChange())
                            },
                            onCountriesChanged = { controller.launchLoads(listOf(AppLoad.DASHBOARD)) },
                            airportCounters = airportCounters,
                            onOpenPlace = { navigate(AppRoute.EntityCard(it)) },
                            onOpenOptions = if (chrome.showFlightDetailHeaderOptions) ({ navigate(AppRoute.Settings()) }) else null,
                            onQuickCapture = if (chrome.showFlightDetailHeaderCapture) ({ showQuickCapture = true }) else null,
                            travelApi = activeTravelDataApi,
                            onVisitsChanged = {
                                overviewVisitRevision++
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterFlightChange())
                            },
                            onAddAirportTrip = { stops ->
                                roadTripPrefill = stops
                                navigateTo(AppDestination.ROAD_TRIPS)
                            },
                            onHistoricalUpdated = {
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterFlightChange())
                            },
                            onFlightLiveUpdated = {
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterFlightChange())
                            },
                            onOpenJourney = { id -> navigate(AppRoute.FlightJourney(id)) }
                        )
                    }
                }
                if (route == AppRoute.FlightImport) {
                    item {
                        io.tripventory.compose.imports.FlightImportBack(strings) { navigate(AppRoute.Flights) }
                    }
                    item {
                        io.tripventory.compose.imports.FlightImportHubScreen(
                            api = activeTravelDataApi,
                            accountNamespace = accountNamespace,
                            funnelTelemetry = funnelTelemetry,
                            flightApi = activeFlightApi,
                            airports = airportsByIata,
                            onOpenFlight = { id -> navigate(AppRoute.FlightDetail(id)) },
                            onFlightChanged = { controller.launchLoads(reloadsAfterFlightChange()) },
                            discoveryNavigation = DiscoveryNavigation(
                                addFlight = { openCapture(QuickCaptureTarget.FLIGHT) },
                                addPastTrip = { navigateTo(AppDestination.ROAD_TRIPS) },
                                addAirportTrip = { stops -> roadTripPrefill = stops; navigateTo(AppDestination.ROAD_TRIPS) },
                                openEntity = { id -> navigate(AppRoute.EntityCard(id)) }
                            )
                        )
                        // The expanded export controls belong to the current account only.
                        androidx.compose.runtime.key(accountNamespace, readCache, controller) {
                            FlightCsvExportAction(state.savedFlights, flightHistoryAvailability, strings, readCache,
                                controller.flightHistoryExportGuard(state.savedFlights))
                        }
                    }
                }
                if (preview != null && preview.open) {
                    flightPlanItems(preview, strings, airportsByIata, expandedLayout, refresh = { controller.launchLoads(listOf(AppLoad.FLIGHTS)) })
                } else if (flightHistory != null) {
                    item("flight-history-header") {
                        val focus = androidx.compose.ui.platform.LocalFocusManager.current
                        FlightHistoryHeader(state.savedFlights, flightHistoryAvailability, showFlightEditor, showFlightTools, strings,
                            onRetry = { controller.launchLoads(listOf(AppLoad.FLIGHTS)) },
                            onAddOrClose = {
                                focus.clearFocus(force = true)
                                if (showFlightEditor) {
                                    showFlightEditor = false
                                    captureFocus = null
                                } else openCapture(QuickCaptureTarget.FLIGHT)
                            },
                            onImport = { focus.clearFocus(force = true); navigate(AppRoute.FlightImport) },
                            onTools = {
                                // Keep focus on the disclosure that stays mounted for keyboard users.
                                if (showFlightEditor) focus.clearFocus(force = true)
                                showFlightEditor = false
                                captureFocus = null
                                showFlightTools = !showFlightTools
                            },
                            toolsFocusRequester = flightToolsFocus, firstRecordFocusRequester = firstRecordFocus,
                            onToolsFocusAttached = { toolsFocusAttached = it }, onPreview = preview?.let { { focus.clearFocus(force = true); it.open = true } })
                    }
                    if (showFlightEditor) {
                        item("flight-capture-form") {
                            FlightCaptureForm(state, controller, expandedLayout, strings,
                                requestFocus = captureFocus == QuickCaptureTarget.FLIGHT,
                                onFocusHandled = { captureFocus = null })
                        }
                    }
                    if (accountCleanupWarning) {
                        item { Text(strings.text(accountCleanupText),
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("account-local-cleanup-warning")) }
                    }
                    state.errorMessage?.let { message ->
                        item { ErrorBanner(UserFacingError(message, state.errorSupportCode)) { controller.dispatch(DismissMessage) } }
                    }
                    state.noticeMessage?.let { message ->
                        item { MessageCard(message, strings, isError = false) { controller.dispatch(DismissMessage) } }
                    }
                    if (showFlightEditor) {
                        if (state.phase == FlightSearchPhase.EMPTY) {
                            item { Text(strings.text(UiText.NO_FLIGHTS), style = MaterialTheme.typography.bodyMedium) }
                        }
                        if (state.candidates.isNotEmpty()) {
                            item { Text(strings.text(UiText.MATCHING_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) }
                            items(state.candidates, key = { it.candidateId }) { option ->
                                FlightCandidateCard(option, state.phase == FlightSearchPhase.SELECTING, strings) { controller.addFlight(option) }
                            }
                        }
                        item { OfflineAirportCaptureHost(
                            airportCatalogue, offlineOutbox, strings, activeFlightApi, funnelTelemetry,
                            syncManualFlight = { id ->
                                controller.refreshPendingMutations()
                                controller.performOfflineSync(id).confirmedExplicitManualFlight
                            }
                        ) { controller.refreshPendingMutations(); controller.performOfflineSync() } }
                    }
                    if (showFlightTools) {
                        // A record is a directly actionable destination, not a control buried after the
                        // long offline entry form and the combined airport-insights lazy item.
                        if (selectedAirport == null) item(key = "flight-tools-personal-records") {
                            PersonalRecordsCard(
                                airportCatalogue, readCache, offlineOutbox, activeAircraftTypeApi,
                                strings, pendingMutations, activeTravelDataApi, activeRoadTripApi,
                                onOpenEntity = navigate,
                                entryFocusRequester = flightToolsFocus.takeIf { toolsFocusAttached },
                                onFirstRecordFocusChanged = { firstRecordFocus = it },
                            )
                        }
                        if (selectedAirport == null) item { OfflineAirportCaptureHost(
                            airportCatalogue, offlineOutbox, strings, activeFlightApi, funnelTelemetry,
                            syncManualFlight = { id ->
                                controller.refreshPendingMutations()
                                controller.performOfflineSync(id).confirmedExplicitManualFlight
                            }
                        ) { controller.refreshPendingMutations(); controller.performOfflineSync() } }
                        if (selectedAirport == null) item(key = "flight-tools-airport-insights") {
                            AirportInsights(
                                airportCatalogue, readCache, offlineOutbox, strings, overviewRefreshKey,
                                activeAircraftTypeApi
                            )
                        }
                        item(key = "flight-tools-airport-explorer") {
                            AirportExplorerPanel(
                                activeAirportDirectoryApi,
                                selected = selectedAirport,
                                onSelectionChanged = { selectedAirport = it },
                                accountNamespace = accountNamespace,
                                collector = rememberAirportCollectorSources(
                                    airportCatalogue,
                                    readCache,
                                    offlineOutbox,
                                    state.savedFlights,
                                    flightHistoryAvailability.hasKnownTotal
                                ),
                                onOpenFlight = { navigate(AppRoute.FlightDetail(it)) },
                                onOpenFlights = { flightFilter = it; navigate(AppRoute.Flights) },
                                travelDataApi = activeTravelDataApi,
                            )
                        }
                    }
                    flightHistoryItems(
                        historyFlights, flightHistoryAvailability, airportsByIata, historyFilter,
                        flightHistory, strings, connections, readCache,
                        onFilter = { flightFilter = it }, onOpen = { navigate(AppRoute.FlightDetail(it)) },
                    )
                }
                (route as? AppRoute.RoadTripDetail)?.let { detail ->
                    item {
                        RoadTripDetailPage(
                            activeRoadTripApi, detail.tripId, accountNamespace, strings,
                            onBack = { navigate(evidenceReturnMemory.consumeBackFrom(detail) ?: logbookMemory.backFrom(detail, AppRoute.RoadTrips)) },
                            backLabel = logbookMemory.backLabel(detail, strings),
                            onEdit = { roadTripToEdit = detail.tripId; navigate(AppRoute.RoadTrips) },
                            onOpenPlace = { navigate(AppRoute.EntityCard(it)) },
                            flightApi = activeFlightApi,
                            airports = airportsByIata,
                            travelApi = activeTravelDataApi,
                            placeCatalogue = placeCatalogue,
                            onFlightChanged = { controller.launchLoads(reloadsAfterFlightChange()) },
                            onVisitsChanged = {
                                overviewVisitRevision++
                                readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                controller.launchLoads(reloadsAfterFlightChange())
                            }
                        )
                    }
                }
                if (route == AppRoute.Logbook) {
                    item {
                        io.tripventory.compose.timeline.LogbookRoutePanel(activeLogbookApi, readCache, logbookMemory, navigate)
                    }
                }
        if (route == AppRoute.RoadTrips || (route is AppRoute.Explore && selectedDestination == AppDestination.ROAD_TRIPS)) {
            item {
                TripsViewPicker(route != AppRoute.RoadTrips) { navigateFeature(it) }
            }
            if (route != AppRoute.RoadTrips) item { placeContent(ExploreSection.VISITS) }
        }
        if (route == AppRoute.RoadTrips) {
                    item {
                        RoadTripPanel(
                            activeRoadTripApi, activeTravelDataApi, locationRecorder, offlineOutbox, languageTag = activeLanguageTag, accountNamespace = accountNamespace,
                            onOpenTrip = { navigate(AppRoute.RoadTripDetail(it)) }, editTripId = roadTripToEdit, onEditHandled = { roadTripToEdit = null },
                            prefillStops = roadTripPrefill, onPrefillHandled = { roadTripPrefill = null },
                            placeCatalogue = placeCatalogue, airportCatalogue = airportCatalogue,
                            airportDirectory = activeAirportDirectoryApi,
                            toolbar = { primaryAction ->
                                androidx.compose.runtime.key(accountNamespace) {
                                    RoadTripGpxImportPanel(
                                        api = activeRoadTripApi, travelDataApi = activeTravelDataApi, strings = strings,
                                        onCreated = { navigate(AppRoute.RoadTripDetail(it)) },
                                        onLandmarksSaved = {
                                            overviewVisitRevision++
                                            readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                            controller.launchLoads(reloadsAfterFlightChange())
                                        },
                                        flightApi = activeFlightApi, airports = airportsByIata,
                                        onOpenEntity = { navigate(AppRoute.EntityCard(it)) }, onOpenLogbook = { navigate(AppRoute.Logbook) },
                                        accountNamespace = accountNamespace, funnelTelemetry = funnelTelemetry, primaryAction = primaryAction
                                    )
                                }
                            },
                            quickCapture = captureFocus == QuickCaptureTarget.TRIP,
                            onQuickCaptureHandled = { captureFocus = null }
                        ) { controller.performOfflineSync() }
                    }
          item {
            io.tripventory.compose.story.SavedJourneysCard(activeStoryApi, { navigate(AppRoute.JourneyDetail(it)) })
          }
                }
                (route as? AppRoute.EntityCard)?.let { card ->
                    item {
                        androidx.compose.runtime.key(accountNamespace) { io.tripventory.compose.explore.EntityCardRouteContent(
                            card = card,
                            compactDetail = chrome.focusedNarrowDetail,
                            expandedLayout = expandedLayout,
                            activeTravelDataApi = activeTravelDataApi,
                            entityDetailApi = entityDetailApi,
                            offlineOutbox = offlineOutbox,
                            airportCollector = rememberAirportCollectorSources(
                                airportCatalogue, readCache, offlineOutbox, state.savedFlights, flightHistoryAvailability.hasKnownTotal
                            ),
                            accountNamespace = accountNamespace,
                            strings = strings,
                            exploreStore = exploreStore,
                            placeCatalogue = placeCatalogue,
                            setBrowseMemory = setBrowseMemory,
                            logbookMemory = logbookMemory,
                            evidenceReturnMemory = evidenceReturnMemory,
                            onOpenEvidenceTarget = openEvidenceTarget,
                            openCheckIn = captureCheckInEntity == card.entityId,
                            onCheckInOpened = { captureCheckInEntity = null },
                            refreshOfflineQueue = { controller.refreshPendingMutations() },
                            navigate = navigate,
                            onChanged = { controller.launchLoads(reloadsAfterFlightChange()) },
                        ) }
                    }
                }
                if (selectedDestination == AppDestination.ACHIEVEMENTS) {
                    item {
                        val filmRoute = route
                        val filmOwnerCurrent = remember(accountNamespace, googleAuthProvider, googleAccount, filmRoute) {
                            val owner = captureAirportHistoryOwnerFence(accountNamespace.takeIf { googleAuthProvider != null }) {
                                googleAuthProvider?.currentAccountOrNull()?.takeIf { googleAccountState.value?.subject == it.subject }
                            }
                            val current: () -> Boolean = { routeState.value == filmRoute && owner() }
                            current
                        }
                        io.tripventory.compose.achievements.AchievementsScreen(
                            api = activeTravelDataApi,
                            readCache = readCache,
                            accountNamespace = accountNamespace,
                            airportCatalogue = airportCatalogue,
                            aircraftTypeApi = activeAircraftTypeApi,
                            journey = (route as? AppRoute.WrappedJourney)?.let { io.tripventory.shared.domain.wrapped.WrappedRange.parse(it.from, it.to) },
                            worldmark = route == AppRoute.WrappedWorldmark,
                            placeCatalogue = placeCatalogue,
                            exploreStore = exploreStore,
                            exportController = motionExportController,
                            filmOwnerCurrent = filmOwnerCurrent,
                            onWrappedVisibilityChanged = { visible ->
                                wrappedStudioOpen = visible
                                if (!visible) funnelTelemetry.onFeatureSurfaceLeft(FunnelEvent.FEATURE_OPENED_WRAPPED)
                            },
                            onWrappedOpenedByUser = { funnelTelemetry.onFeatureEntered(FunnelEvent.FEATURE_OPENED_WRAPPED) }
                        )
                    }
                }
                if (isCountryMemories) {
                    io.tripventory.compose.imports.addCountryMemoriesItems(
                        this, accountNamespace, readCache, offlineOutbox,
                        activeTravelDataApi, activeFlightApi, pendingMutations, controller,
                        onBack = { navigate(AppRoute.Explore("countries")) },
                        onCountryChanged = { countryPrefsVersion++; overviewVisitRevision++ },
                    )
                } else if (route is AppRoute.Explore && selectedDestination == AppDestination.EXPLORE) {
                    item { placeContent(ExploreSection.MAP) }
                }
                if (route is AppRoute.StampAlbum) item { placeContent(ExploreSection.ALBUM) }
                if (route is AppRoute.CountryProfile) {
                    val cpRoute = route as AppRoute.CountryProfile
                    item {
                        io.tripventory.compose.countryprofile.CountryProfileScreen(
                            api = activeTravelDataApi,
                            countryKey = cpRoute.countryKey,
                            legacyCurrency = exploreStore.experienceFitConstraints().admissionCurrency,
                            initialSection = cpRoute.section,
                            onBack = { navigate(worldmark.countryBack(cpRoute)) },
                            onOpenCountry = { key -> navigate(AppRoute.CountryProfile(key)) },
                            onSectionChanged = { sec -> navigate(AppRoute.CountryProfile(cpRoute.countryKey, sec)) },
                        )
                    }
                }
                geoNamesAttributionItem(route, selectedDestination, isCountryMemories, isOverviewPage,
                    overviewWidgetsVisible, uriHandler, strings)
            }}
                            if (chrome.showFloatingCapture && !isFirstRunOverview) {
                                FloatingActionButton(
                                    onClick = { showQuickCapture = true },
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp).testTag("global-quick-capture")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                                }
                            }
            }
                        }
                        if (chrome.showCaptureDock && (!isFirstRunOverview || hasSyncConflicts)) {
                            GlobalCaptureDock(
                                showCapture = chrome.showCaptureInDock && !isFirstRunOverview,
                                syncConflictCount = pendingMutations.count { it.state == io.tripventory.shared.offline.MutationState.CONFLICT },
                                onCapture = { showQuickCapture = true },
                                onConflicts = { showConflictDrawer = true },
                                applyBottomSafeArea = !chrome.showBottomNavigation,
                            )
                        }
                        if (chrome.showBottomNavigation) {
                            io.tripventory.compose.explore.InkInNavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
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
                    onPasted = { controller.launchLoads(reloadsAfterFlightChange()) },
                    onOpenTravelStory = { draftId ->
                        showQuickCapture = false
                        navigate(AppRoute.TravelStory(draftId = draftId))
                    },
                    activeDraftId = activeStoryDraftId
                )
            }
        }
    }
    }
}

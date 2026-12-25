package io.tripventory.compose

import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.SavedFlightFilter
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.UriHandler
import io.tripventory.compose.explore.ExploreStateStore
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
    captureCheckInSearch: Boolean,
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
    var showConflictDrawer by showConflictDrawerState
    var showFlightEditor by showFlightEditorState
    var showFlightTools by showFlightToolsState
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
    val selectedDestination = route.destination()
    val isSettings = route is AppRoute.Settings
    val uiStrings = strings

    val activeStoryDraftId = io.tripventory.compose.story.rememberActiveStoryDraftId(
        storyApi = activeStoryApi,
        accountNamespace = accountNamespace,
        refreshKey = showQuickCapture
    )
    val storyVoiceCapability = remember { io.tripventory.compose.platform.platformStoryVoiceCapability() }
    val evidenceReturnMemory = remember(accountNamespace) { io.tripventory.compose.explore.EvidenceReturnMemory() }
    val openEvidenceTarget: (io.tripventory.shared.api.EvidenceTargetDto, io.tripventory.compose.explore.EvidenceReturnContext) -> Unit = { target, context ->
        val destination = io.tripventory.compose.explore.run { target.toAppRoute() }
        if (destination != null) {
            evidenceReturnMemory.recordNavigation(destination, context)
            navigate(destination)
        }
    }

    CompositionLocalProvider(
        LocalUiStrings provides uiStrings,
        LocalOfflineCopyStatus provides offlineCopyStatus,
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
                val isExploreMapPhone = !expandedLayout &&
                    selectedDestination == AppDestination.EXPLORE &&
                    (route as? AppRoute.Explore)?.let {
                        it.section == null || it.section.equals("map", ignoreCase = true)
                    } == true
                val mainContentMaxWidth = when {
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
                val isFirstRunOverview = selectedDestination == AppDestination.OVERVIEW &&
                    route == AppRoute.Overview &&
                    io.tripventory.compose.overview.firstAtlasEntryVisible(dashboardState, firstAtlasDismissed)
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
                                    // One line, smaller type and an ellipsis: long names ("Achievements", "Osiągnięcia") must not spill out of the rail.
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
            val flightHistory = if (route == AppRoute.Flights) {
                rememberFlightHistoryProjection(historyFlights, historyFilter, airportsByIata)
            } else null
            val horizontalPadding = when {
                isFirstRunOverview -> 0.dp
                chrome.focusedNarrowDetail -> 16.dp
                else -> 20.dp
            }
            val topPadding = (if (chrome.compactTopPadding || isFirstRunOverview) 8.dp else 20.dp) +
                if (chrome.focusedNarrowDetail) safeInsets.calculateTopPadding() else 0.dp
            val bottomPadding = 20.dp +
                if (chrome.focusedNarrowDetail && !chrome.showCaptureDock) safeInsets.calculateBottomPadding() else 0.dp
            androidx.compose.foundation.text.selection.SelectionContainer { LazyColumn(
                state = mainListState,
                modifier = Modifier.widthIn(max = mainContentMaxWidth).fillMaxSize().testTag("main-scroll-list"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = horizontalPadding, top = topPadding, end = horizontalPadding, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(if (route == AppRoute.Flights || isExploreMapPhone || chrome.focusedNarrowDetail || isFirstRunOverview) 8.dp else 16.dp)
            ) {
                // The first-run and normal header have different lazy content insets.
                // Recreate the header's semantics with the actual layout instead of retaining
                // a stale accessibility target when the welcome screen is dismissed.
                if (chrome.showGlobalHeader) item(key = if (isFirstRunOverview) "first-atlas-header" else "global-header") {
                    Column(
                        modifier = (if (isFirstRunOverview) Modifier.padding(horizontal = 20.dp) else Modifier)
                            .testTag(if (isFirstRunOverview) "first-atlas-header" else "global-header"),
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
                                if (route == AppRoute.Flights) {
                                    IconButton(
                                        onClick = { showQuickCapture = true },
                                        modifier = Modifier.testTag("global-quick-capture")
                                    ) {
                                        Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                                    }
                                }
                                if (!expandedLayout) {
                                    IconButton(
                                        onClick = { navigate(AppRoute.Settings()) },
                                        modifier = Modifier.testTag("navigation-options")
                                    ) {
                                        Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
                                    }
                                }
                            }
                        }
          if (selectedDestination == AppDestination.OVERVIEW && route !is AppRoute.TravelStory && !isFirstRunOverview) {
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
                            onRestored = { readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY); controller.launchLoads(listOf(AppLoad.DASHBOARD)) }
                        )
                    }
                }
      if (selectedDestination == AppDestination.OVERVIEW && route != AppRoute.Trash && route !is AppRoute.TravelStory) {
          val showFirstAtlasFirst = io.tripventory.compose.overview.firstAtlasEntryVisible(dashboardState, firstAtlasDismissed)
          val emitDashboardPanel: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
            if (dashboardOverviewPanelVisible(dashboardState)) item {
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
                }
                (route as? AppRoute.FlightDetail)?.let { detail ->
                    item {
                        FlightDetailPage(
                            compactDetail = chrome.focusedNarrowDetail,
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
                            onOpenJourney = { id -> navigate(AppRoute.FlightJourney(id)) }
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
                            funnelTelemetry = funnelTelemetry,
                            flightApi = activeFlightApi,
                            airports = airportsByIata,
                            onOpenFlight = { id -> navigate(AppRoute.FlightDetail(id)) },
                            onFlightChanged = { controller.launchLoads(reloadsAfterFlightChange()) },
                            onCountryChanged = { controller.launchLoads(listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS)) },
                            discoveryNavigation = DiscoveryNavigation(
                                addFlight = { openCapture(QuickCaptureTarget.FLIGHT) },
                                addPastTrip = { navigateTo(AppDestination.ROAD_TRIPS) },
                                addAirportTrip = { stops -> roadTripPrefill = stops; navigateTo(AppDestination.ROAD_TRIPS) },
                                openEntity = { id -> navigate(AppRoute.EntityCard(id)) }
                            )
                        )
                    }
                }
                if (flightHistory != null) {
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
                            toolsFocusRequester = flightToolsFocus,
                            firstRecordFocusRequester = firstRecordFocus,
                            onToolsFocusAttached = { toolsFocusAttached = it })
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
                                airportCatalogue, readCache, offlineOutbox, strings, pendingMutations,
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
                        flightHistory, strings,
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
        if (selectedDestination == AppDestination.ROAD_TRIPS && route !is AppRoute.RoadTripDetail && route !is AppRoute.JourneyDetail && route != AppRoute.Logbook) {
          item {
            io.tripventory.compose.story.SavedJourneysCard(activeStoryApi, { navigate(AppRoute.JourneyDetail(it)) })
          }
                    item {
                        RoadTripPanel(
                            activeRoadTripApi, activeTravelDataApi, locationRecorder, offlineOutbox, languageTag = activeLanguageTag, accountNamespace = accountNamespace,
                            onOpenTrip = { navigate(AppRoute.RoadTripDetail(it)) }, editTripId = roadTripToEdit, onEditHandled = { roadTripToEdit = null },
                            prefillStops = roadTripPrefill, onPrefillHandled = { roadTripPrefill = null },
                            placeCatalogue = placeCatalogue,
                            quickCapture = captureFocus == QuickCaptureTarget.TRIP,
                            onQuickCaptureHandled = { captureFocus = null }
                        ) { controller.performOfflineSync() }
                    }
                    item {
                        androidx.compose.runtime.key(accountNamespace) {
                            RoadTripGpxImportPanel(
                                api = activeRoadTripApi,
                                travelDataApi = activeTravelDataApi,
                                strings = strings,
                                onCreated = { navigate(AppRoute.RoadTripDetail(it)) },
                                onLandmarksSaved = {
                                    overviewVisitRevision++
                                    readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                                    controller.launchLoads(reloadsAfterFlightChange())
                                },
                                flightApi = activeFlightApi,
                                airports = airportsByIata,
                                onOpenEntity = { navigate(AppRoute.EntityCard(it)) },
                                gpsAvailable = locationRecorder != null,
                                accountNamespace = accountNamespace,
                                funnelTelemetry = funnelTelemetry
                            )
                        }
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
                        val mapModel = remember(accountNamespace) {
                            io.tripventory.compose.explore.ExploreViewModelStore.getOrCreate(accountNamespace)
                        }
                        val editorial by mapModel.editorial.collectAsState()
                        LaunchedEffect(mapModel, activeTravelDataApi) { mapModel.loadEditorialSights(activeTravelDataApi) }
                        if (AppRoutes.isEditorialSubject(card.entityId)) {
                            io.tripventory.compose.explore.EditorialSightDetail(
                                subjectId = card.entityId,
                                state = editorial,
                                onRetry = { scope.launch { mapModel.loadEditorialSights(activeTravelDataApi, forceRefresh = true) } },
                                onBack = { navigate(AppRoute.Explore()) },
                            )
                        } else io.tripventory.compose.explore.EntityDetailPage(
                            compactDetail = chrome.focusedNarrowDetail,
                            api = entityDetailApi, accountNamespace = accountNamespace, entityId = card.entityId,
                            focusBackOnArrival = card.fromFlightRecords && expandedLayout,
                            focusChecklist = card.focusChecklist,
                            focusVisitId = card.focusVisitId,
                            evidenceReturnMemory = evidenceReturnMemory,
                            onOpenEvidenceTarget = openEvidenceTarget,
                            exploreStore = exploreStore,
                            refreshOfflineQueue = { controller.refreshPendingMutations() },
                            placeCatalogue = placeCatalogue,
                            setBrowseMemory = setBrowseMemory,
                            openCheckIn = captureCheckInEntity == card.entityId,
                            onCheckInOpened = { captureCheckInEntity = null },
                            backLabel = when {
                                card.overviewRoot != null -> strings.text(UiText.NAV_OVERVIEW)
                                card.fromFlightRecords -> strings.text(UiText.NAV_FLIGHTS)
                                else -> logbookMemory.backLabel(card, strings)
                            },
                            onBack = {
                                val evidenceReturn = evidenceReturnMemory.consumeBackFrom(card)
                                if (evidenceReturn != null) {
                                    navigate(evidenceReturn)
                                } else {
                                    val parent = setBrowseMemory.backFrom(card.entityId)
                                    val root = card.overviewRoot
                                    navigate(parent?.let { card.copy(entityId = it) }
                                        ?: root?.takeIf { it != card.entityId }?.let { AppRoute.EntityCard(it, root) }
                                        ?: when {
                                            root != null -> AppRoute.Overview
                                            card.fromFlightRecords -> AppRoute.Flights
                                            else -> logbookMemory.backFrom(card, AppRoute.Explore())
                                        })
                                }
                            },
                            onOpenEntity = { id ->
                                if (id != card.entityId) {
                                    setBrowseMemory.openMember(card.entityId, id)
                                    navigate(card.copy(entityId = id))
                                }
                            },
                            onShowHuntOnMap = { ids ->
                                io.tripventory.compose.explore.ExploreViewModelStore.getOrCreate(accountNamespace)
                                    .openHuntLens(ids)
                                navigate(AppRoute.Explore())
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
                            worldmark = route == AppRoute.WrappedWorldmark,
                            placeCatalogue = placeCatalogue,
                            exportController = motionExportController,
                            onWrappedVisibilityChanged = { visible ->
                                wrappedStudioOpen = visible
                                if (!visible) funnelTelemetry.onFeatureSurfaceLeft(FunnelEvent.FEATURE_OPENED_WRAPPED)
                            },
                            onWrappedOpenedByUser = { funnelTelemetry.onFeatureEntered(FunnelEvent.FEATURE_OPENED_WRAPPED) }
                        )
                    }
                }
                if (selectedDestination == AppDestination.EXPLORE && route !is AppRoute.EntityCard && route !is AppRoute.CountryProfile) {
                    val exploreSection = when (val currentRoute = route) {
                        is AppRoute.Explore -> currentRoute.section
                        is AppRoute.StampAlbum -> "album"
                        else -> null
                    }
                    val albumRoute = route as? AppRoute.StampAlbum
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
                            section = exploreSection,
                            areaLink = (route as? AppRoute.Explore)?.areaLink,
                            onSectionChanged = { sec ->
                                if (sec == "album") navigate(AppRoute.StampAlbum())
                                else navigateFeature(AppRoute.Explore(sec))
                            },
                            onOpenEntity = { navigate(AppRoute.EntityCard(it)) },
                            exploreStore = exploreStore,
                            onCheckInPlace = { id ->
                                navigate(AppRoute.EntityCard(id))
                                captureCheckInEntity = id
                            },
                            onSearchEntity = { id ->
                                val checkIn = captureCheckInSearch
                                navigate(AppRoute.EntityCard(id))
                                if (checkIn) captureCheckInEntity = id
                            },
                            quickCapture = captureFocus == QuickCaptureTarget.CHECK_IN,
                            onQuickCaptureHandled = { captureFocus = null },
                            searchEditorObscured = showQuickCapture || isSettings || showConflictDrawer,
                            placeCatalogue = placeCatalogue,
                            onQuickCapture = if (isExploreMapPhone) ({ showQuickCapture = true }) else null,
                            onOpenSettings = if (isExploreMapPhone) ({ navigate(AppRoute.Settings()) }) else null,
                            albumKind = albumRoute?.kind,
                            albumCode = albumRoute?.code,
                            onAlbumRouteChanged = { kind, code -> navigate(AppRoute.StampAlbum(kind, code)) },
                            onOpenPrivacySettings = { navigate(AppRoute.Settings("privacy")) },
                            evidenceReturnMemory = evidenceReturnMemory,
                            onOpenEvidenceTarget = openEvidenceTarget,
                        ) { controller.refreshPendingMutations() }
                    }
                }
                if (route is AppRoute.CountryProfile) {
                    val cpRoute = route as AppRoute.CountryProfile
                    item {
                        io.tripventory.compose.countryprofile.CountryProfileScreen(
                            api = activeTravelDataApi,
                            countryKey = cpRoute.countryKey,
                            legacyCurrency = exploreStore.experienceFitConstraints().admissionCurrency,
                            initialSection = cpRoute.section,
                            onBack = { navigate(AppRoute.Explore("countries")) },
                            onOpenCountry = { key -> navigate(AppRoute.CountryProfile(key)) },
                            onSectionChanged = { sec -> navigate(AppRoute.CountryProfile(cpRoute.countryKey, sec)) },
                        )
                    }
                }
                if (selectedDestination == AppDestination.EXPLORE && route !is AppRoute.EntityCard && route !is AppRoute.CountryProfile) {
                    item {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { uriHandler.openUri("https://www.geonames.org/") }) {
                            Text(strings.text(UiText.GEO_CREDIT), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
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

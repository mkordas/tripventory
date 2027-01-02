package io.tripventory.compose

import io.tripventory.compose.autovisit.AutoVisitAuthProvider
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.AutoVisitSessionEffects
import io.tripventory.compose.autovisit.AutoVisitTrigger
import io.tripventory.compose.autovisit.AutoVisitTripRecorder
import io.tripventory.compose.autovisit.LocalAutoVisitEngine
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.width
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.telemetry.KtorFunnelTransport
import io.tripventory.compose.settings.AccountCleanup
import io.tripventory.compose.settings.AccountCleanupGuard
import io.tripventory.compose.settings.cleanUpErasedAccount
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.compose.telemetry.featureRouteChanged
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.telemetry.SettingsFunnelConsentStore
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.domain.AddFlightEvent.*
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.SavedFlightFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings


/** A fail-closed notice, not an action: no retry button can bypass unverifiable local storage. */
@Composable
private fun AccountCleanupNotice(message: String, running: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
            .semantics { liveRegion = if (running) LiveRegionMode.Polite else LiveRegionMode.Assertive },
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, if (running) colors.outlineVariant else colors.error.copy(alpha = 0.65f)),
    ) {
        Column(
            Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (running) CircularProgressIndicator(modifier = Modifier.size(28.dp))
            Text(
                message,
                color = colors.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("account-local-cleanup-warning"),
            )
        }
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
    val preferredLanguageState = remember { mutableStateOf(preferences.getStringOrNull("tripventory.ui.language") ?: UiLanguages.SYSTEM) }
    var preferredLanguage by preferredLanguageState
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
    // A Live Odyssey link (#/live/<token>, TV-1053) is public in the same way; its token stays in the fragment.
    var publicLive by remember { mutableStateOf(AppRoutes.parse(platformRouteHash()) as? AppRoute.LiveOdyssey) }
    // A Fly Together link (#/fly/<token>) works for guests and signed-in users alike.
    var publicFly by remember { mutableStateOf(AppRoutes.parse(platformRouteHash()) as? AppRoute.FlyTogether) }
    val pendingDeepLink by io.tripventory.compose.platform.FlightDeepLinkBridge.pendingToken.collectAsState()
    LaunchedEffect(pendingDeepLink) {
        val token = io.tripventory.compose.platform.FlightDeepLinkBridge.consumePendingToken()
        if (token != null) publicFly = AppRoute.FlyTogether(token)
    }
    val timeline = io.tripventory.compose.timelinefilm.rememberTimelineVisit()
    LaunchedEffect(Unit) {
        while (true) {
            delay(250)
            val route = AppRoutes.parse(platformRouteHash().also(timeline::follow))
            val parsed = route as? AppRoute.SharedSnapshot
            if (parsed != publicShare) publicShare = parsed
            val live = route as? AppRoute.LiveOdyssey
            if (live != publicLive) publicLive = live
            val fly = route as? AppRoute.FlyTogether
            if (fly != publicFly) publicFly = fly
        }
    }
    publicFly?.let { fly ->
        val flyLoginGen = googleAuthProvider?.loginGeneration?.collectAsState()?.value
        val signedIn = remember(googleAuthProvider, flyLoginGen, accessTokenProvider) {
            googleAuthProvider?.currentAccountOrNull() != null || accessTokenProvider != null
        }
        val shareApi = remember(googleAuthProvider, flyLoginGen, accessTokenProvider, displayLanguage.tag) {
            io.tripventory.compose.flight.share.KtorFlightShareApi.create(googleAuthProvider ?: accessTokenProvider, displayLanguage.tag)
        }
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
            TripventoryTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // A change of login generation/account or route cancels all in-flight
                    // preview/claim effects and destroys their account-specific UI state.
                    androidx.compose.runtime.key(fly.token, shareApi, signedIn) {
                        io.tripventory.compose.flight.share.FlyTogetherRouteScreen(
                            token = fly.token, api = shareApi, signedIn = signedIn, strings = uiStrings,
                            onDone = { platformSetRouteHash(AppRoutes.toHash(AppRoute.Flights)); publicFly = null },
                        )
                    }
                }
            }
        }
        return
    }
    publicLive?.let { live ->
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
            TripventoryTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val source = remember { io.tripventory.compose.live.KtorLiveOdysseySource(platformApiBaseUrl()) }
                    DisposableEffect(source) { onDispose { source.close() } }
                    io.tripventory.compose.live.LiveOdysseyPage(token = live.token, source = source)
                }
            }
        }
        return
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
    val googleAccountState = remember(googleAuthProvider) { mutableStateOf(googleAuthProvider?.currentAccountOrNull()) }
    var googleAccount by googleAccountState
    val loginGeneration = googleAuthProvider?.loginGeneration?.collectAsState()?.value
    val tokenProvider = remember(googleAuthProvider, googleAccount?.subject, loginGeneration, accessTokenProvider) {
        if (googleAuthProvider is DemoCodeEntry) {
            AccountBoundTokens(googleAuthProvider, googleAccount?.subject, loginGeneration)
        } else googleAuthProvider ?: accessTokenProvider
    }
    val baseFlightApi = api ?: remember(tokenProvider, activeLanguageTag) {
        KtorFlightApi.create(tokenProvider, activeLanguageTag)
    }
    val activeLogbookApi = remember(tokenProvider, activeLanguageTag) {
        io.tripventory.compose.timeline.KtorLogbookApi.create(tokenProvider, activeLanguageTag)
    }
    val baseRoadTripApi = roadTripApi ?: remember(tokenProvider, activeLanguageTag) {
        KtorRoadTripApi.create(tokenProvider, activeLanguageTag)
    }
    val baseStoryApi = remember(tokenProvider, activeLanguageTag) {
        io.tripventory.compose.story.KtorStoryApi.create(tokenProvider, activeLanguageTag)
    }
    DisposableEffect(baseStoryApi) { onDispose { baseStoryApi.close() } }
    val baseTravelDataApi = travelDataApi ?: remember(tokenProvider, activeLanguageTag) {
        KtorTravelDataApi.create(tokenProvider, activeLanguageTag)
    }
    val activeAirportDirectoryApi = airportDirectoryApi ?: remember(tokenProvider, activeLanguageTag) {
        KtorAirportDirectoryApi.create(tokenProvider, activeLanguageTag)
    }
    val activeAircraftTypeApi = remember(tokenProvider) { KtorAircraftTypeApi.create(tokenProvider) }
    val airportCatalogue = rememberAirportCatalogue(baseFlightApi, preferences)
    val placeCatalogue = rememberPlaceCatalogue(baseTravelDataApi, preferences)
    val strings = uiStrings
    val latestStrings by rememberUpdatedState(strings)
    val scope = rememberCoroutineScope()
    val previewScoped = previewAccountNamespace(platformApiBaseUrl()) != null
    val funnelTelemetry = remember(preferences, scope, previewScoped) {
        FunnelTelemetryController(
            capability = FunnelCapability(enabled = false, shareEventEnabled = false),
            consentStore = SettingsFunnelConsentStore(preferences),
            transport = KtorFunnelTransport(platformApiBaseUrl()),
            scope = scope,
            isEligibleEnvironment = !previewScoped && !platformIsDevEnvironment(),
        )
    }
    val showQuickCaptureState = remember { mutableStateOf(false) }
    var showQuickCapture by showQuickCaptureState
    val showConflictDrawerState = remember { mutableStateOf(false) }
    var showConflictDrawer by showConflictDrawerState
    val countryPrefsVersionState = remember { mutableStateOf(0) }
    var countryPrefsVersion by countryPrefsVersionState
    val uriHandler = LocalUriHandler.current
    var googleAuthRestoring by remember(googleAuthProvider) {
        mutableStateOf(googleAuthProvider != null && googleAuthProvider.currentAccountOrNull() == null)
    }
    var googleAuthBusy by remember { mutableStateOf(false) }
    var googleAuthError by remember { mutableStateOf<String?>(null) }
    // The blocker survives the Settings screen, sign-out and a restart, until the local cleanup has finished.
    val cleanupGuard = remember(preferences) { AccountCleanupGuard(preferences) }
    var accountCleanupWarning by remember(cleanupGuard) { mutableStateOf(cleanupGuard.blocked()) }
    var accountCleanupKnownErasure by remember(cleanupGuard) { mutableStateOf(cleanupGuard.erasedAccount() != null) }
    var accountCleanupRunning by remember(cleanupGuard) { mutableStateOf(accountCleanupWarning && accountCleanupKnownErasure) }
    val accountCleanupText = when {
        accountCleanupRunning -> UiTextAccount.DELETING
        accountCleanupKnownErasure -> UiTextAccount.DELETE_LOCAL_CLEANUP_FAILED
        else -> UiTextAccount.LOCAL_CLEANUP_UNVERIFIED
    }
    fun reportAccountCleanup(account: String, state: AccountCleanup) {
        accountCleanupWarning = cleanupGuard.setBlocked(state != AccountCleanup.NONE, account)
        accountCleanupRunning = state == AccountCleanup.RUNNING
        // Only a known interrupted/confirmed remote erasure may claim an account was deleted.
        accountCleanupKnownErasure = accountCleanupWarning
    }
    // One device export/store owner survives all route and sign-in branches.
    val motionApi = rememberUpdatedState(baseTravelDataApi)
    val motionExportController = remember(scope) {
        io.tripventory.compose.motion.export.WrappedMotionExportController(
            scope,
            io.tripventory.compose.motion.export.WrappedMotionExportEnvironment(
                bridge = platformMotionExportBridge(),
                authority = io.tripventory.compose.motion.export.TravelDataMotionExportAuthority { motionApi.value },
                purgeJournal = io.tripventory.compose.motion.export.SettingsMotionArtifactPurgeJournal(preferences),
            ),
        )
    }
    DisposableEffect(motionExportController) { onDispose { motionExportController.close() } }
    LaunchedEffect(cleanupGuard) { // An earlier cleanup failed, or the app was closed during it.
        val account = cleanupGuard.erasedAccount()?.takeIf { accountCleanupWarning } ?: return@LaunchedEffect
        funnelTelemetry.withAccountBoundary {
            runCatching {
                cleanUpErasedAccount(
                    account,
                    { reportAccountCleanup(account, it) },
                    eraseMotion = { motionExportController.eraseAccount(account) },
                ) { googleAuthProvider?.signOut() }
            }
        }
    }

    DisposableEffect(googleAuthProvider, funnelTelemetry) {
        var active = true // Read and written only on the composition dispatcher.
        val dispatcher = scope.coroutineContext[ContinuationInterceptor] ?: Dispatchers.Main
        googleAuthProvider?.setOnSessionExpired {
            // Catalogue refresh can expire the session from a worker dispatcher. Stop dispatch
            // immediately, then await the serialized account reset on the UI dispatcher.
            val boundary = funnelTelemetry.fenceAccountBoundary()
            withContext(dispatcher + NonCancellable) {
                try {
                    if (active && scope.coroutineContext[Job]?.isActive == true) {
                        if (googleAuthProvider?.currentAccountOrNull() == null) {
                            val expiredDemo = googleAccount?.isDemo == true
                            googleAccount = null
                            googleAuthError = latestStrings.text(if (expiredDemo) UiText.DEMO_ERROR else UiText.AUTH_SESSION_EXPIRED)
                        }
                    }
                } finally {
                    funnelTelemetry.completeAccountBoundary(boundary)
                }
            }
        }
        onDispose {
            active = false
            googleAuthProvider?.setOnSessionExpired(null)
        }
    }
    LaunchedEffect(googleAuthProvider) {
        if (googleAuthProvider == null || accountCleanupWarning) {
            googleAuthRestoring = false
            if (accountCleanupWarning) googleAccount = null
            return@LaunchedEffect
        }
        googleAuthRestoring = true
        try {
            val restore = cancellableRunCatching { googleAuthProvider.restoreSession() }
            googleAccount = restore.getOrNull()?.takeIf { googleAuthProvider.currentAccountOrNull() == it }
            googleAuthError = restore.exceptionOrNull()?.let { latestStrings.text(UiText.AUTH_FAILED) }
        } finally { googleAuthRestoring = false }
    }
    val motionAccount = if (googleAuthProvider != null) googleAccount?.takeUnless { it.isDemo }?.subject
        else previewAccountNamespace(platformApiBaseUrl()) ?: "local"
    LaunchedEffect(motionExportController, motionAccount, googleAuthRestoring, accountCleanupWarning) {
        if (!googleAuthRestoring && !accountCleanupWarning) motionExportController.syncAccount(motionAccount)
    }
    LaunchedEffect(motionAccount, loginGeneration, googleAuthRestoring, accountCleanupWarning) {
        if (!googleAuthRestoring) {
            cancellableRunCatching {
                io.tripventory.compose.explore.map.OfflineRegionsRuntime.syncAccount(
                    motionAccount.takeUnless { accountCleanupWarning }, loginGeneration,
                )
            }
        }
    }
    fun canStartAuth() = googleAuthProvider != null && !googleAuthBusy && !googleAuthRestoring && !accountCleanupWarning &&
        !cleanupGuard.blocked() && googleAccount == null && googleAuthProvider.currentAccountOrNull() == null
    val signIn: () -> Unit = signIn@{
        if (googleAuthProvider == null || !canStartAuth()) return@signIn
        googleAuthBusy = true
        googleAuthError = null
        scope.launch {
            try {
                cancellableRunCatching { googleAuthProvider.signIn(activeLanguageTag) }
                    .onSuccess { if (!cleanupGuard.blocked() && googleAuthProvider.currentAccountOrNull() == it) googleAccount = it }
                    .onFailure { googleAuthError = latestStrings.text(UiText.AUTH_FAILED) }
            } finally { googleAuthBusy = false }
        }
    }
    // Google Timeline is open to guests. Pin authenticated import reads/writes to the exact login,
    // using the same scoped transport as the other story/import flows, never the dynamic root API.
    if (timeline.route != null) {
        val timelineOwner = googleAccount?.takeUnless { it.isDemo || accountCleanupWarning }?.subject
        val timelineGeneration = loginGeneration?.takeIf { it.subject == timelineOwner }
        fun timelineCurrent(): Boolean {
            if (accountCleanupWarning || cleanupGuard.blocked()) return false
            if (googleAuthProvider == null) return true
            val live = googleAuthProvider.currentAccountOrNull()?.takeUnless { it.isDemo }
            return if (timelineOwner == null) live == null else live?.subject == timelineOwner &&
                timelineGeneration != null && googleAuthProvider.loginGeneration?.value === timelineGeneration
        }
        val timelineAccount = remember(timelineOwner, timelineGeneration, tokenProvider, baseStoryApi, baseTravelDataApi, baseFlightApi, accountCleanupWarning) {
            if (!timelineCurrent()) null else {
                val cache = OfflineReadCache(namespace = timelineOwner ?: motionAccount ?: "local")
                val openFlights = { if (timelineCurrent()) platformSetRouteHash(AppRoutes.toHash(AppRoute.Flights)) }
                if (googleAuthProvider == null) io.tripventory.compose.timelinefilm.TimelineAccount(
                    baseStoryApi.invalidateRegionalAfterWrites(cache), baseTravelDataApi.invalidateRegionalAfterWrites(cache), baseFlightApi, {}, openFlights, ::timelineCurrent)
                else if (timelineOwner != null && timelineGeneration != null && tokenProvider is GoogleAuthProvider) {
                    val boundStory = io.tripventory.compose.story.StoryScope(tokenProvider, timelineGeneration, timelineOwner)
                    val boundTravel = boundStory.reviewApi(baseTravelDataApi)
                    if (boundTravel == null) null else io.tripventory.compose.timelinefilm.TimelineAccount(
                        baseStoryApi.forStoryScope(boundStory).invalidateRegionalAfterWrites(cache), boundTravel.invalidateRegionalAfterWrites(cache),
                        (baseFlightApi as? KtorFlightApi)?.forTimelineLogin(timelineGeneration), {}, openFlights, ::timelineCurrent)
                } else null
            }
        }
        if (io.tripventory.compose.timelinefilm.timelineGate(timeline, uiStrings, timelineOwner, timelineGeneration,
                timelineAccount, ::timelineCurrent, googleAuthError, signIn.takeIf { canStartAuth() })) return
    }
    if (accountCleanupWarning && googleAuthProvider == null) {
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
            TripventoryTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text("TRIPVENTORY", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                            AccountCleanupNotice(strings.text(accountCleanupText), accountCleanupRunning)
                        }
                    }
                }
            }
        }
        return
    }
    val demoSessionWithoutGeneration = googleAccount?.isDemo == true && loginGeneration?.subject != googleAccount?.subject
    if (googleAuthProvider != null && (googleAccount == null || accountCleanupWarning || demoSessionWithoutGeneration)) {
        CompositionLocalProvider(LocalUiStrings provides uiStrings) {
            val demoEntry = googleAuthProvider as? DemoCodeEntry
            TripventoryTheme {
                WelcomeScreen(
                    selectedCode = preferredLanguage,
                    language = displayLanguage,
                    onLanguage = { code ->
                        preferences.putString("tripventory.ui.language", code)
                        preferredLanguage = code
                        googleAuthError = null
                    },
                    restoring = googleAuthRestoring || demoSessionWithoutGeneration,
                    busy = googleAuthBusy,
                    blocked = !canStartAuth(),
                    error = googleAuthError,
                    onSignIn = signIn,
                    onDemo = if (demoEntry?.demoAvailable == true && !accountCleanupWarning) (enterDemo@{
                        if (!canStartAuth() || !demoEntry.demoAvailable) return@enterDemo
                        googleAuthBusy = true
                        googleAuthError = null
                        scope.launch {
                            try {
                                cancellableRunCatching { demoEntry.enterDemo(latestStrings) }
                                    .onSuccess { account ->
                                        if (account?.isDemo == true && !cleanupGuard.blocked() &&
                                            googleAuthProvider.currentAccountOrNull() == account) googleAccount = account
                                    }
                                    .onFailure { googleAuthError = latestStrings.text(UiText.DEMO_ERROR) }
                            } finally { googleAuthBusy = false }
                        }
                    }) else null,
                ) {
                    if (accountCleanupWarning) {
                        AccountCleanupNotice(strings.text(accountCleanupText), accountCleanupRunning)
                    }
                }
            }
        }
        return
    }
    val accountNamespace = googleAccount?.subject ?: previewAccountNamespace(platformApiBaseUrl()) ?: "local"
    val demoRestricted = googleAccount?.isDemo == true
    val demoGeneration = loginGeneration.takeIf { demoRestricted }
    var previousSessionBoundary by remember { mutableStateOf(accountNamespace to demoGeneration) }
    LaunchedEffect(accountNamespace, demoGeneration) {
        val current = accountNamespace to demoGeneration
        if (previousSessionBoundary != current) {
            funnelTelemetry.resetForAccountBoundary()
            previousSessionBoundary = current
        }
    }
    // A cookie replacement for the same demo subject is a different private UI lifetime.
    key(accountNamespace, demoGeneration) {
    val scope = rememberCoroutineScope()
    val boardingPassLogin = remember(googleAuthProvider, loginGeneration, accountNamespace, demoRestricted) {
        loginGeneration?.takeIf { !demoRestricted && it.subject == accountNamespace }?.let { expected ->
            io.tripventory.compose.imports.boardingpass.BoardingPassLogin(expected) {
                googleAuthProvider?.loginGeneration?.value === expected &&
                    googleAuthProvider?.currentAccountOrNull()?.subject == expected.subject
            }
        }
    }
    val wrappedStudioOpenState = remember(accountNamespace) { mutableStateOf(false) }
    var wrappedStudioOpen by wrappedStudioOpenState
    val overviewPrefsStore = remember { OverviewSectionPrefsStore() }
    val overviewPrefsState = remember(accountNamespace) { mutableStateOf(overviewPrefsStore.load(accountNamespace)) }
    var overviewPrefs by overviewPrefsState
    val overviewVisitRevisionState = remember(accountNamespace) { mutableStateOf(0) }
    var overviewVisitRevision by overviewVisitRevisionState
    val overviewFindReloadState = remember(accountNamespace) { mutableStateOf(0) }
    var overviewFindReload by overviewFindReloadState
    val setBrowseMemory = remember(accountNamespace) { io.tripventory.compose.explore.SetBrowseMemory() }
    val demoCacheStorage = remember(accountNamespace) {
        if (googleAccount?.isDemo == true) io.tripventory.shared.offline.SessionCacheStorage() else null
    }
    val offlineOutbox = remember(accountNamespace) {
        if (demoCacheStorage == null) OfflineOutbox(namespace = accountNamespace)
        else OfflineOutbox(demoCacheStorage, accountNamespace)
    }
    val offlineCopyStatus = remember(accountNamespace) { OfflineCopyStatus() }
    val readCache = remember(accountNamespace) {
        if (demoCacheStorage == null) OfflineReadCache(namespace = accountNamespace, onSave = offlineCopyStatus::record)
        else OfflineReadCache(demoCacheStorage, accountNamespace, offlineCopyStatus::record)
    }
    LaunchedEffect(googleAuthProvider, demoGeneration) {
        if (demoRestricted && googleAuthProvider is DemoCodeEntry) {
            try { googleAuthProvider.watchDemoSession() } finally {
                withContext(NonCancellable) {
                    try { readCache.clearAll() } finally { offlineOutbox.clear() }
                }
            }
        }
    }
    LaunchedEffect(readCache, offlineCopyStatus) {
        readCache.dateOnlyReceipt.collect(offlineCopyStatus::recordDateOnlyReceipt)
    }
    LaunchedEffect(readCache, offlineCopyStatus) {
        readCache.overviewUnconfirmed.collect { offlineCopyStatus.recordOverviewUnconfirmed(it.isNotEmpty()) }
    }
    val activeTravelDataApi = remember(baseTravelDataApi, readCache) { baseTravelDataApi.invalidateRegionalAfterWrites(readCache) }
    val activeFlightApi = remember(baseFlightApi, readCache) { baseFlightApi.invalidateRegionalAfterWrites(readCache) }
    val activeRoadTripApi = remember(baseRoadTripApi, readCache) { baseRoadTripApi.invalidateRegionalAfterWrites(readCache) }
    // Scope identity must be the same root token provider used by KtorStoryApi.
    // On the browser that provider is now the exact account/generation-bound wrapper.
    val storyScope = remember(tokenProvider, loginGeneration, accountNamespace) {
        (tokenProvider as? GoogleAuthProvider)?.let { io.tripventory.compose.story.StoryScope(it, loginGeneration, accountNamespace) }
    }
    DisposableEffect(storyScope, readCache) { onDispose { readCache.retireOverviewReceipts() } }
    val activeStoryApi = remember(baseStoryApi, readCache, storyScope) {
        (storyScope?.let(baseStoryApi::forStoryScope) ?: baseStoryApi).invalidateRegionalAfterWrites(readCache)
    }
    val entityDetailApi = remember(activeTravelDataApi, readCache) {
        activeTravelDataApi.invalidateObservedElevationsAfterAchievementWrites(readCache)
    }
    // A demo viewer must never arm foreground/headless collection or bind a
    // persistent active-account marker on this device.
    val autoVisit = remember(accountNamespace, demoRestricted) {
        if (demoRestricted) null else AutoVisitRuntime.bind(accountNamespace, placeCatalogue, readCache, offlineOutbox)
    }
    LaunchedEffect(demoRestricted) { if (demoRestricted) AutoVisitRuntime.signedOut() }
    val tripRecorder = remember(locationRecorder, autoVisit) {
        autoVisit?.let { engine ->
            locationRecorder?.let { recorder ->
                AutoVisitTripRecorder(recorder, onStopped = { engine.closeSession(AutoVisitTrigger.TRIP_RECORDING) }) { sample, allowed ->
                    engine.offer(sample, AutoVisitTrigger.TRIP_RECORDING, allowed)
                }
            }
        }
    }
    val tripSyncRevision = remember(offlineOutbox) { kotlinx.coroutines.flow.MutableStateFlow(0L) }
    val offlineTransport = remember(tokenProvider, offlineOutbox, autoVisit) {
        KtorOfflineMutationTransport.create(tokenProvider, expectedAccount = accountNamespace,
            onAutomaticDiscarded = { autoVisit?.onMutationDiscarded(it) },
            maySendAutomatic = { autoVisit?.maySendAutomatic(it) == true }) { mutation, body ->
            readCache.invalidateRegionalCollection()
            io.tripventory.compose.explore.ExploreStateStore.onWantMutationApplied(offlineOutbox, mutation, body)
            autoVisit?.onMutationApplied(mutation, body)
            if (mutation.mutationType == io.tripventory.shared.offline.QueuedPastTrips.MUTATION_TYPE) {
                tripSyncRevision.value++
            }
        }
    }
    val offlineSync = remember(offlineOutbox, offlineTransport) { OfflineSyncEngine(offlineOutbox, offlineTransport) }
    val exploreStore = remember(accountNamespace, activeTravelDataApi, readCache, offlineOutbox, offlineSync) {
        io.tripventory.compose.explore.ExploreStateStore(accountNamespace, activeTravelDataApi, readCache, offlineOutbox, offlineSync)
    }
    val controller = remember(accountNamespace, activeFlightApi, offlineSync, scope, exploreStore) {
        AppSessionController(
            flightApi = activeFlightApi,
            outbox = offlineOutbox,
            readCache = readCache,
            offlineSync = offlineSync,
            scope = scope,
            strings = { latestStrings },
            airportFallback = { airportCatalogue.searchOptions(it) },
            onOfflineSynced = {
                val store = exploreStore
                if (store.snapshot.value.serverRevision != null) store.refresh()
            },
        )
    }
    DisposableEffect(controller) { onDispose { controller.close() } }
    val disconnected by OfflineMode.disconnected.collectAsState()
    val unreachable by OfflineMode.unreachable.collectAsState()
    var controllerStarted by remember(controller) { mutableStateOf(false) }
    LaunchedEffect(controller) {
        controller.start(
            offline = OfflineMode.disconnected.value,
            onStarted = { controllerStarted = true },
        )
    }
    LaunchedEffect(controller, activeRoadTripApi, disconnected) {
        if (!disconnected) {
            tripSyncRevision.collect {
                refreshOfflineRoadTrips(readCache, offlineCopyStatus) { activeRoadTripApi.list() }
            }
        }
    }
    LaunchedEffect(controller, disconnected) {
        if (!disconnected) {
            retryOfflineTrips(offlineOutbox, controller::refreshPendingMutations) { controller.performOfflineSync() }
        }
    }
    val state by controller.state.collectAsState()
    val flightHistoryAvailability by controller.flightHistoryAvailability
    val briefingAccessAllowed by controller.briefingAccessAllowed.collectAsState()
    val briefingMutations by controller.briefingMutations.collectAsState()
    val dashboardState by controller.dashboard.collectAsState()
    val firstAtlasDismissedState = remember(accountNamespace) {
        mutableStateOf(preferences.getBoolean("tripventory.first_atlas.dismissed.$accountNamespace", false))
    }
    var firstAtlasDismissed by firstAtlasDismissedState
    val pendingMutations by controller.pendingMutations.collectAsState()
    LaunchedEffect(controller, offlineOutbox) {
        offlineOutbox.changes.collect { controller.refreshPendingMutations() }
    }
    // Pending edits retry once connectivity returns, without cancelling a send because its own
    // acknowledgement changed the queue. Historical road-trip drafts have their existing dedicated driver.
    LaunchedEffect(controller) {
        retryPendingOfflineWork(controller.pendingMutations, OfflineMode.disconnected) {
            controller.performOfflineSync()
        }
    }
    val selectedRecapYear by controller.selectedRecapYear.collectAsState()
    val flightFilterState = remember(controller) { mutableStateOf(SavedFlightFilter()) }
    var flightFilter by flightFilterState
    val routeState = remember { mutableStateOf(AppRoutes.parse(platformRouteHash())) }
    var route by routeState
    val settingsOriginRouteState = remember(accountNamespace) { mutableStateOf<AppRoute?>(null) }
    var settingsOriginRoute by settingsOriginRouteState
    var capturePending by remember(accountNamespace) { mutableStateOf<QuickCaptureTarget?>(null) }
    val captureFocusState = remember(accountNamespace) { mutableStateOf<QuickCaptureTarget?>(null) }
    var captureFocus by captureFocusState
    val captureCheckInEntityState = remember(accountNamespace) { mutableStateOf<String?>(null) }
    var captureCheckInEntity by captureCheckInEntityState
    val showFlightEditorState = remember(accountNamespace) { mutableStateOf(false) }
    var showFlightEditor by showFlightEditorState
    val showFlightToolsState = remember(accountNamespace) { mutableStateOf(false) }
    var showFlightTools by showFlightToolsState
    fun clearCapture() {
        showFlightEditor = false
        showFlightTools = false
        capturePending = null
        captureFocus = null
        captureCheckInEntity = null
    }
    val roadTripToEditState = remember { mutableStateOf<String?>(null) }
    var roadTripToEdit by roadTripToEditState
    // Airports handed over by a Discovery prompt for a trip between them (TV-289), prefilled once in the road trip editor.
    val roadTripPrefillState = remember(accountNamespace) { mutableStateOf<List<PlaceDto>?>(null) }
    var roadTripPrefill by roadTripPrefillState
    val logbookMemory = remember(accountNamespace) { io.tripventory.compose.timeline.LogbookMemoryNavigation() }
    val selectedDestination = route.destination()
    val showingOverview = route.showsOverviewAtlas()
    val isCountryMemories = route.isCountryMemoriesRoute()
    val overviewRefreshKey = listOf(state.savedFlights, pendingMutations, overviewVisitRevision)
    val overviewSights = rememberOverviewSights(
        api = activeTravelDataApi, readCache = readCache, languageTag = activeLanguageTag,
        // Flight history arrives independently on startup. It must not restart the visit catalogue request.
        accountNamespace = accountNamespace, refreshKey = pendingMutations to overviewVisitRevision,
        enabled = showingOverview
    )
    val rarestFinds = rememberRarestFinds(
        api = activeTravelDataApi, readCache = readCache, accountNamespace = accountNamespace,
        languageTag = activeLanguageTag,
        enabled = showingOverview && overviewPrefs.showRarityVaultPreview,
        refreshKey = listOf(state.savedFlights, pendingMutations, countryPrefsVersion, overviewVisitRevision, disconnected),
        retryGeneration = overviewFindReload
    )
    // One scroll state per screen: a scroll index left over from a longer screen must not be applied to a shorter list.
    val scrollDestination = if (route is AppRoute.Settings) {
        settingsOriginRoute?.destination() ?: AppDestination.OVERVIEW
    } else {
        selectedDestination
    }
    val destinationScroll = remember(accountNamespace, scrollDestination) { LazyListState() }
    val overviewScroll = androidx.compose.runtime.saveable.rememberSaveable(accountNamespace, saver = LazyListState.Saver) { LazyListState() }
    val countryMemoriesScroll = remember(accountNamespace, route.takeIf { isCountryMemories }) { LazyListState() }
    val flightHistoryScroll = androidx.compose.runtime.saveable.rememberSaveable(accountNamespace, saver = LazyListState.Saver) { LazyListState() }
    // Retain the list anchor across detail navigation, but never across accounts.
    val journeysScroll = remember(accountNamespace) { LazyListState() }
    val visitsScroll = remember(accountNamespace) { LazyListState() }
    val albumHubScroll = remember(accountNamespace) { LazyListState() }
    val albumOrigin = when (val current = route) {
        is AppRoute.StampAlbum -> current
        is AppRoute.EntityCard -> current.album
        is AppRoute.Settings -> when (val origin = settingsOriginRoute) {
            is AppRoute.StampAlbum -> origin
            is AppRoute.EntityCard -> origin.album
            else -> null
        }
        else -> null
    }
    val albumPageScroll = remember(accountNamespace, albumOrigin?.kind, albumOrigin?.code) { LazyListState() }
    val albumDetailScroll = remember(accountNamespace, (route as? AppRoute.EntityCard)?.entityId) { LazyListState() }
    val tripDetailScroll = remember(accountNamespace, route.takeIf { it is AppRoute.RoadTripDetail || it is AppRoute.JourneyDetail }) { LazyListState() }
    fun retainedList(current: AppRoute): Boolean = current == AppRoute.RoadTrips ||
        current is AppRoute.Explore && current.section == "visits" || current is AppRoute.StampAlbum
    val mainListState = when {
        route == AppRoute.Flights -> flightHistoryScroll
        route == AppRoute.Logbook -> logbookMemory.logbookScroll
        isCountryMemories -> countryMemoriesScroll
        showingOverview -> overviewScroll
        route == AppRoute.RoadTrips -> journeysScroll
        route is AppRoute.RoadTripDetail || route is AppRoute.JourneyDetail -> tripDetailScroll
        route is AppRoute.Explore && selectedDestination == AppDestination.ROAD_TRIPS -> visitsScroll
        route is AppRoute.StampAlbum -> if (albumOrigin?.code == null) albumHubScroll else albumPageScroll
        albumOrigin != null && route is AppRoute.EntityCard -> albumDetailScroll
        else -> destinationScroll
    }
    val latestMainListState by rememberUpdatedState(mainListState)
    val backStack = remember(accountNamespace) { RouteBackStack() }
    fun navigateInternal(target: AppRoute, explicitFeature: Boolean) {
        clearCapture()
        if (route !is AppRoute.Settings && target is AppRoute.Settings) {
            settingsOriginRoute = route
        }
        if (!retainedList(route) && !retainedList(target) && route.destination() == target.destination() && route != target &&
            (target.destination() == AppDestination.ROAD_TRIPS ||
                route is AppRoute.EntityCard || target is AppRoute.EntityCard ||
                ((route is AppRoute.Explore || route is AppRoute.StampAlbum) &&
                    (target is AppRoute.Explore || target is AppRoute.StampAlbum)))
        ) {
            mainListState.requestScrollToItem(0)
        }
        logbookMemory.navigating(route, target)
        backStack.navigating(route, target)
        if (target !is AppRoute.EntityCard) setBrowseMemory.leaveEntityCards()
        funnelTelemetry.featureRouteChanged(route, target, explicitFeature)
        route = target
        platformSetRouteHash(AppRoutes.toHash(target))
    }
    fun navigate(target: AppRoute) = navigateInternal(target, explicitFeature = false)
    fun navigateFeature(target: AppRoute) = navigateInternal(target, explicitFeature = true)
    fun navigateTo(destination: AppDestination) = navigateFeature(destination.route())
    PlatformBackHandler(enabled = route != AppRoute.Overview) { navigate(backStack.target()) }
    // Composed after the route handler, so an open Flights panel closes first.
    PlatformBackHandler(enabled = route == AppRoute.Flights && (showFlightEditor || showFlightTools)) {
        showFlightEditor = false
        showFlightTools = false
        captureFocus = null
    }
    fun openCapture(target: QuickCaptureTarget) {
        showQuickCapture = false
        navigate(target.route)
        capturePending = target
        showFlightEditor = target == QuickCaptureTarget.FLIGHT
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
                if (route !is AppRoute.Settings && current is AppRoute.Settings) {
                    settingsOriginRoute = route
                }
                if (!retainedList(route) && !retainedList(current) && route.destination() == current.destination() &&
                    (route is AppRoute.EntityCard || current is AppRoute.EntityCard)
                ) {
                    latestMainListState.requestScrollToItem(0)
                }
                logbookMemory.navigating(route, current)
                backStack.navigating(route, current)
                if (current !is AppRoute.EntityCard) setBrowseMemory.leaveEntityCards()
                funnelTelemetry.featureRouteChanged(route, current, explicit = false)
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

    LaunchedEffect(showFlightEditor, state.selectedOrigin, state.selectedDestination, state.departureDate) {
        if (!showFlightEditor) return@LaunchedEffect
        delay(400) // debounce: a changed key cancels this effect
        if (state.canSearch) {
            controller.executeSearch()
        }
    }

    val flightFocus = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(state.phase, controller) {
        if (state.phase == FlightSearchPhase.SAVED && showFlightEditor) {
            flightFocus.clearFocus(force = true)
            showFlightEditor = false
            captureFocus = null
            flightHistoryScroll.requestScrollToItem(0)
        }
    }

    val airportCatalogueRefreshPending = rememberAirportCatalogueRefresh(
        airportCatalogue, accountNamespace, previewScoped, selectedDestination == AppDestination.FLIGHTS ||
            route is AppRoute.EntityCard || (showingOverview && state.savedFlights.isNotEmpty()) ||
            (selectedDestination == AppDestination.EXPLORE && state.savedFlights.any { it.status == "PLANNED" }) ||
            (route as? AppRoute.Explore)?.section.equals("ledger", ignoreCase = true)
    )
    // Legacy widget links still load the catalogue when opening inside Overview.
    val needsPlaceCatalogue = !previewScoped || selectedDestination != AppDestination.OVERVIEW || route is AppRoute.Explore
    LaunchedEffect(placeCatalogue, accountNamespace, needsPlaceCatalogue, disconnected) {
        if (!disconnected && needsPlaceCatalogue && (!previewScoped || !placeCatalogue.isAvailable())) placeCatalogue.refreshInBackground()
    }

    LaunchedEffect(selectedDestination, controller, disconnected, controllerStarted) {
        if (!controllerStarted) return@LaunchedEffect
        if (disconnected) {
            controller.markDisconnected()
        } else {
            controller.resumeWhenOnline()
            controller.loadForDestination(selectedDestination)
        }
    }

    if (autoVisit != null) AutoVisitSessionEffects(autoVisit, route) {
        exploreStore.syncAndRefresh(refreshUnloaded = false)
        controller.refreshPendingMutations()
    }

    val signOutProvider = remember(googleAuthProvider) { googleAuthProvider?.let(::AutoVisitAuthProvider) }
    val endBrowserSession: suspend () -> Unit = endSession@{
        // A retained sign-out action must not terminate a newer same-subject login.
        if (loginGeneration != null && googleAuthProvider?.loginGeneration?.value !== loginGeneration) return@endSession
        val wasDemo = demoRestricted
        try {
            signOutProvider?.signOut()
        } catch (error: Exception) {
            if (wasDemo) googleAuthError = uiStrings.text(UiText.DEMO_ERROR) else throw error
        } finally {
            if (!wasDemo || googleAuthProvider?.currentAccountOrNull() == null) {
                try {
                    if (wasDemo) {
                        readCache.clearAll()
                        offlineOutbox.clear()
                    }
                    motionExportController.eraseAccount(accountNamespace)
                } finally {
                    googleAccount = null
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalAutoVisitEngine provides autoVisit,
        LocalOverviewReceiptScope provides scope,
        LocalOffline provides (disconnected || unreachable),
        io.tripventory.compose.explore.map.LocalOfflineRegionAccount provides accountNamespace.takeUnless { demoRestricted },
        io.tripventory.compose.explore.map.LocalOfflineRegionGeneration provides loginGeneration,
        LocalDemoPrivateActionsBlocked provides demoRestricted,
        io.tripventory.compose.imports.boardingpass.LocalBoardingPassLogin provides boardingPassLogin,
        io.tripventory.compose.story.LocalStoryScope provides storyScope,
    ) {
    io.tripventory.compose.explore.map.OfflineMapsForTrips(state.savedFlights.takeIf { flightHistoryAvailability.hasKnownTotal }, airportCatalogue, airportRevision)
    Column(Modifier.fillMaxSize()) {
    if (googleAccount?.isDemo == true && signOutProvider != null) {
        TripventoryTheme {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(uiStrings.text(UiText.DEMO_MODE), modifier = Modifier.weight(1f).testTag("demo-mode"),
                            style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = {
                            scope.launch {
                                funnelTelemetry.withAccountBoundary { endBrowserSession() }
                            }
                        }, modifier = Modifier.testTag("demo-sign-out")) { Text(uiStrings.text(UiText.AUTH_SIGN_OUT)) }
                    }
                    googleAuthError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                    }
                }
            }
        }
    }
    AppRouteHost(
        accountNamespace = accountNamespace,
        motionExportController = motionExportController.takeUnless { demoRestricted },
        activeAircraftTypeApi = activeAircraftTypeApi,
        flightShareApi = remember(tokenProvider, activeLanguageTag) {
            io.tripventory.compose.flight.share.KtorFlightShareApi.create(tokenProvider, activeLanguageTag)
        },
        activeAirportDirectoryApi = activeAirportDirectoryApi,
        activeFlightApi = activeFlightApi,
        activeLanguageTag = activeLanguageTag,
        activeLogbookApi = activeLogbookApi,
        activeRoadTripApi = activeRoadTripApi,
        activeStoryApi = activeStoryApi,
        activeTravelDataApi = activeTravelDataApi,
        entityDetailApi = entityDetailApi,
        overviewPrefsStore = overviewPrefsStore,
        showDeveloperBadge = api == null && platformIsDevEnvironment(),
        airportCatalogue = airportCatalogue,
        airportCatalogueRefreshPending = airportCatalogueRefreshPending,
        airportCounters = airportCounters,
        airportsByIata = airportsByIata,
        controller = controller,
        dashboardState = dashboardState,
        displayLanguage = displayLanguage,
        exploreStore = exploreStore,
        flightHistoryAvailabilityState = controller.flightHistoryAvailability,
        funnelTelemetry = funnelTelemetry,
        briefingAccessAllowed = briefingAccessAllowed,
        briefingMutations = briefingMutations,
        googleAuthProvider = signOutProvider,
        endBrowserSession = endBrowserSession,
        locationRecorder = tripRecorder,
        logbookMemory = logbookMemory,
        mainListState = mainListState,
        offlineCopyStatus = offlineCopyStatus,
        offlineOutbox = offlineOutbox,
        overviewRefreshKey = overviewRefreshKey,
        overviewSights = overviewSights,
        pendingMutations = pendingMutations,
        placeCatalogue = placeCatalogue,
        preferences = preferences,
        rarestFinds = rarestFinds,
        readCache = readCache,
        selectedRecapYear = selectedRecapYear,
        setBrowseMemory = setBrowseMemory,
        scope = scope,
        state = state,
        strings = strings,
        uriHandler = uriHandler,
        weatherSource = weatherSource,
        navigate = ::navigate,
        navigateTo = ::navigateTo,
        navigateFeature = ::navigateFeature,
        onLeaveSettings = { navigate(settingsOriginRoute ?: AppRoute.Overview) },
        openCapture = ::openCapture,
        reloadsAfterFlightChange = ::reloadsAfterFlightChange,
        captureCheckInEntityState = captureCheckInEntityState,
        captureFocusState = captureFocusState,
        countryPrefsVersionState = countryPrefsVersionState,
        firstAtlasDismissedState = firstAtlasDismissedState,
        flightFilterState = flightFilterState,
        googleAccountState = googleAccountState,
        accountCleanupWarning = accountCleanupWarning,
        accountCleanupText = accountCleanupText,
        onAccountCleanup = { reportAccountCleanup(accountNamespace, it) },
        overviewFindReloadState = overviewFindReloadState,
        overviewPrefsState = overviewPrefsState,
        overviewVisitRevisionState = overviewVisitRevisionState,
        preferredLanguageState = preferredLanguageState,
        roadTripPrefillState = roadTripPrefillState,
        roadTripToEditState = roadTripToEditState,
        routeState = routeState,
        showConflictDrawerState = showConflictDrawerState,
        showFlightEditorState = showFlightEditorState,
        showFlightToolsState = showFlightToolsState,
        showQuickCaptureState = showQuickCaptureState,
        wrappedStudioOpenState = wrappedStudioOpenState
    )
    }
    }
    }
}

/** Connectivity and queue changes interrupt idle waiting, never the active shared sync send. */
internal suspend fun retryPendingOfflineWork(
    pending: StateFlow<List<io.tripventory.shared.offline.PendingMutation>>,
    disconnected: StateFlow<Boolean>,
    sync: suspend () -> Unit,
) {
    fun hasPendingWork(rows: List<io.tripventory.shared.offline.PendingMutation>): Boolean {
        val blocked = mutableSetOf<io.tripventory.shared.offline.MutationStream>()
        for (row in rows) {
            val stream = io.tripventory.shared.offline.streamOf(row)
            if (row.state == io.tripventory.shared.offline.MutationState.CONFLICT) blocked += stream
            if (row.state == io.tripventory.shared.offline.MutationState.PENDING && stream !in blocked &&
                row.mutationType != io.tripventory.shared.offline.QueuedPastTrips.MUTATION_TYPE) return true
        }
        return false
    }
    var delayMillis = 15_000L
    val readiness = combine(pending, disconnected) { queue, offline -> queue to offline }
    while (true) {
        val queue = readiness.first { (rows, offline) -> !offline && hasPendingWork(rows) }.first
        if (withTimeoutOrNull(delayMillis) { readiness.first { (rows, offline) -> offline || rows != queue } } != null) {
            delayMillis = 15_000L
            continue
        }
        if (disconnected.value || pending.value != queue) continue
        cancellableRunCatching { sync() }
        delayMillis = if (pending.value != queue) 15_000L else (delayMillis * 2).coerceAtMost(120_000L)
    }
}

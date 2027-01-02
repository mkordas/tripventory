package io.tripventory.compose.autopilot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.FlightApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitEngine
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CoroutineScope

val LocalAutopilotController = compositionLocalOf<AutopilotAccountController?> { null }

/** Remember an account-scoped [AutopilotAccountController] without bloating App.kt. */
@Composable
fun rememberAutopilotController(
    accountNamespace: String,
    scope: CoroutineScope,
    roadTripApi: RoadTripApi,
    flightApi: FlightApi,
    travelDataApi: TravelDataApi,
    exploreStore: ExploreStateStore,
    placeCatalogue: PlaceOfflineCatalogue,
    airportCatalogue: AirportOfflineCatalogue,
    outbox: OfflineOutbox,
    localStorage: OfflineCacheStorage,
    autoVisitEngine: AutoVisitEngine?,
    rawLocationRecorder: DeviceLocationRecorder?,
    accessTokens: AccessTokenProvider?,
    languageTagProvider: () -> String,
    stringsProvider: () -> UiStrings,
    flushQueue: suspend () -> Unit,
): AutopilotAccountController {
    val api = remember(accountNamespace, accessTokens) {
        KtorAutopilotApi.create(accessTokens, languageTagProvider())
    }
    val controller = remember(accountNamespace, roadTripApi, flightApi, travelDataApi, exploreStore, autoVisitEngine, rawLocationRecorder) {
        AutopilotAccountController(
            accountNamespace = accountNamespace,
            scope = scope,
            autopilotApi = api,
            roadTripApi = roadTripApi,
            flightApi = flightApi,
            travelDataApi = travelDataApi,
            exploreStore = exploreStore,
            placeCatalogue = placeCatalogue,
            airportCatalogue = airportCatalogue,
            outbox = outbox,
            localStorage = localStorage,
            autoVisitEngine = autoVisitEngine,
            rawLocationRecorder = rawLocationRecorder,
            isWebPlatform = AutoVisitRuntime.foregroundSource == null,
            languageTagProvider = languageTagProvider,
            stringsProvider = stringsProvider,
            flushQueue = flushQueue
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.captureSession?.clear() }
    }
    return controller
}

/** Root-level full-screen cockpit overlay mounted cleanly from App.kt. */
@Composable
fun AutopilotRootOverlay(strings: UiStrings) {
    val controller = LocalAutopilotController.current ?: return
    if (!controller.cockpitOpen) return
    LiveTripScreen(
        strings = strings,
        controller = controller,
        onBack = controller::closeCockpit
    )
}

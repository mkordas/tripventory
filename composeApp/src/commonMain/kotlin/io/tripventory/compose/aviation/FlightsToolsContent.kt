package io.tripventory.compose.aviation

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.focus.FocusRequester
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.AirportDirectoryApi
import io.tripventory.compose.AirportExplorerPanel
import io.tripventory.compose.AirportInsights
import io.tripventory.compose.FlightApi
import io.tripventory.compose.LostToTimeShelfState
import io.tripventory.compose.OfflineAirportCaptureHost
import io.tripventory.compose.PersonalRecordsCard
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.records.MarginaliaShelfState
import io.tripventory.compose.records.marginaliaShelf
import io.tripventory.compose.rememberAirportCollectorSources
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

/** Extracted Flights Tools lazy items to keep `AppRouteHost.kt` well below the Kotlin file size limit. */
internal fun LazyListScope.flightsToolsItems(
    selectedAirport: AirportDirectoryItemDto?,
    onSelectionChanged: (AirportDirectoryItemDto?) -> Unit,
    marginalia: MarginaliaShelfState,
    lostToTime: LostToTimeShelfState?,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    activeAircraftTypeApi: AircraftTypeApi?,
    activeAirportDirectoryApi: AirportDirectoryApi,
    activeTravelDataApi: TravelDataApi,
    activeRoadTripApi: RoadTripApi,
    activeFlightApi: FlightApi,
    funnelTelemetry: FunnelTelemetryController?,
    strings: UiStrings,
    pendingMutations: List<io.tripventory.shared.offline.PendingMutation>,
    overviewRefreshKey: Any?,
    accountNamespace: String,
    savedFlights: List<SavedFlightOption>,
    historyComplete: Boolean,
    flightToolsFocus: FocusRequester,
    toolsFocusAttached: Boolean,
    onFirstRecordFocusChanged: (FocusRequester?) -> Unit,
    syncManualFlight: suspend (String) -> Boolean,
    onOfflineSynced: suspend () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onFilterFlights: (SavedFlightFilter) -> Unit,
) {
    if (selectedAirport == null) {
        item(key = "flight-tools-personal-records") {
            PersonalRecordsCard(
                airportCatalogue, readCache, offlineOutbox, activeAircraftTypeApi,
                strings, pendingMutations, activeTravelDataApi, activeRoadTripApi,
                onOpenEntity = onNavigate,
                entryFocusRequester = flightToolsFocus.takeIf { toolsFocusAttached },
                onFirstRecordFocusChanged = onFirstRecordFocusChanged,
            )
        }
        marginaliaShelf(marginalia, strings, onNavigate)
        item(key = "flight-tools-offline-capture") {
            OfflineAirportCaptureHost(
                airportCatalogue, offlineOutbox, strings, activeFlightApi, funnelTelemetry,
                syncManualFlight = syncManualFlight,
                afterQueued = onOfflineSynced,
            )
        }
        item(key = "flight-tools-airport-insights") {
            AirportInsights(
                airportCatalogue, readCache, offlineOutbox, strings, overviewRefreshKey,
                activeAircraftTypeApi,
            )
        }
    }
    item(key = "flight-tools-airport-explorer") {
        AirportExplorerPanel(
            activeAirportDirectoryApi,
            selected = selectedAirport,
            lostToTime = lostToTime,
            onSelectionChanged = onSelectionChanged,
            accountNamespace = accountNamespace,
            collector = rememberAirportCollectorSources(
                airportCatalogue,
                readCache,
                offlineOutbox,
                savedFlights,
                historyComplete,
            ),
            onOpenFlight = { onNavigate(AppRoute.FlightDetail(it)) },
            onOpenFlights = { onFilterFlights(it); onNavigate(AppRoute.Flights) },
            travelDataApi = activeTravelDataApi,
        )
    }
}

internal fun LazyListScope.aircraftPassportItem(
    passport: AppRoute.AircraftPassport,
    savedFlights: List<SavedFlightOption>,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    activeAircraftTypeApi: AircraftTypeApi?,
    overviewRefreshKey: Any?,
    historyAvailability: io.tripventory.compose.FlightHistoryAvailability,
    historyAllowed: Boolean,
    onNavigate: (AppRoute) -> Unit,
) {
    item(key = "aircraft-passport-${passport.icao}") {
        val journal = LocalJournal.current
        AircraftPassportScreen(
            icao = passport.icao,
            fromFlightId = passport.fromFlightId,
            savedFlights = savedFlights,
            airportCatalogue = airportCatalogue,
            readCache = readCache,
            outbox = offlineOutbox,
            aircraftTypeApi = activeAircraftTypeApi,
            refreshKey = overviewRefreshKey,
            historyAvailability = historyAvailability,
            historyAllowed = historyAllowed,
            onBack = {
                val back = passport.fromFlightId?.let { AppRoute.FlightDetail(it) }
                    ?: AppRoute.FlightsCollection(journal?.category ?: "aircraft")
                onNavigate(back)
            },
            onOpenAircraft = { code -> onNavigate(AppRoute.AircraftPassport(code, passport.fromFlightId)) },
            onOpenAirport = { id -> onNavigate(AppRoute.EntityCard(id)) },
            onOpenFlight = { id -> onNavigate(AppRoute.FlightDetail(id)) },
        )
    }
}

internal fun LazyListScope.flightsCollectionItems(
    collection: AppRoute.FlightsCollection,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    activeAircraftTypeApi: AircraftTypeApi?,
    overviewRefreshKey: Any?,
    historyAvailability: io.tripventory.compose.FlightHistoryAvailability,
    historyAllowed: Boolean,
    onShowTools: (Boolean) -> Unit,
    onFilterByAirline: (String) -> Unit,
    onAddFlight: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    item(key = "flights-collection-mode-bar") {
        FlightsModeBar(
            selectedMode = FlightsMode.COLLECTION,
            onSelect = { mode ->
                when (mode) {
                    FlightsMode.HISTORY -> {
                        onShowTools(false)
                        onNavigate(AppRoute.Flights)
                    }
                    FlightsMode.COLLECTION -> Unit
                    FlightsMode.TOOLS -> {
                        onShowTools(true)
                        onNavigate(AppRoute.Flights)
                    }
                }
            },
        )
    }
    item(key = "flights-collection-screen") {
        FlightsCollectionScreen(
            initialCategory = collection.category,
            airportCatalogue = airportCatalogue,
            readCache = readCache,
            outbox = offlineOutbox,
            aircraftTypeApi = activeAircraftTypeApi,
            refreshKey = overviewRefreshKey,
            historyAvailability = historyAvailability,
            historyAllowed = historyAllowed,
            onOpenAircraft = { code -> onNavigate(AppRoute.AircraftPassport(code)) },
            onOpenAirport = { id -> onNavigate(AppRoute.EntityCard(id)) },
            onFilterByAirline = { airline ->
                onFilterByAirline(airline)
                onShowTools(false)
                onNavigate(AppRoute.Flights)
            },
            onAddFlight = {
                onShowTools(false)
                onNavigate(AppRoute.Flights)
                onAddFlight()
            },
            onImportFlights = { onNavigate(AppRoute.FlightImport) },
        )
    }
}

internal fun LazyListScope.flightsHistoryModeBar(
    toolsOpen: Boolean,
    onShowTools: (Boolean) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    item("flights-mode-bar") {
        val journal = LocalJournal.current
        FlightsModeBar(
            selectedMode = if (toolsOpen) FlightsMode.TOOLS else FlightsMode.HISTORY,
            onSelect = { mode ->
                when (mode) {
                    FlightsMode.HISTORY -> onShowTools(false)
                    FlightsMode.COLLECTION -> {
                        onShowTools(false)
                        journal?.open("aircraft") ?: onNavigate(AppRoute.FlightsCollection())
                    }
                    FlightsMode.TOOLS -> onShowTools(true)
                }
            },
        )
    }
}

internal fun LazyListScope.flightImportItems(
    strings: UiStrings,
    activeTravelDataApi: TravelDataApi,
    accountNamespace: String,
    funnelTelemetry: FunnelTelemetryController?,
    activeFlightApi: FlightApi,
    airportsByIata: Map<String, io.tripventory.shared.api.AirportSnapshotEntryDto>,
    savedFlights: List<SavedFlightOption>,
    availability: io.tripventory.compose.FlightHistoryAvailability,
    readCache: OfflineReadCache,
    exportGuardKey: Any,
    exportGuard: () -> Boolean,
    onFlightChanged: () -> Unit,
    onAddFlight: () -> Unit,
    onAddPastTrip: () -> Unit,
    onAddAirportTrip: (List<io.tripventory.shared.api.PlaceDto>) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    item {
        io.tripventory.compose.imports.FlightImportBack(strings) { onNavigate(AppRoute.Flights) }
    }
    item {
        io.tripventory.compose.imports.FlightImportHubScreen(
            api = activeTravelDataApi,
            accountNamespace = accountNamespace,
            funnelTelemetry = funnelTelemetry,
            flightApi = activeFlightApi,
            airports = airportsByIata,
            onOpenFlight = { id -> onNavigate(AppRoute.FlightDetail(id)) },
            onFlightChanged = onFlightChanged,
            discoveryNavigation = io.tripventory.compose.DiscoveryNavigation(
                addFlight = onAddFlight,
                addPastTrip = onAddPastTrip,
                addAirportTrip = onAddAirportTrip,
                openEntity = { id -> onNavigate(AppRoute.EntityCard(id)) },
            ),
        )
        androidx.compose.runtime.key(accountNamespace, readCache, exportGuardKey) {
            io.tripventory.compose.FlightCsvExportAction(savedFlights, availability, strings, readCache, exportGuard)
        }
    }
}

package io.tripventory.compose.explore.lens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.tripventory.compose.*
import io.tripventory.compose.explore.*
import io.tripventory.compose.explore.map.ExploreMap
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.*
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.compose.explore.map.MapNodeMetadata
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal class TripSources(
    val account: String,
    flights: List<SavedFlightOption>,
    val airports: AirportOfflineCatalogue,
    val places: PlaceOfflineCatalogue,
    val store: ExploreStateStore,
    val api: TravelDataApi,
) {
    val planned by lazy { plannedTrips(flights) }
}

internal val LocalTripSources = compositionLocalOf<TripSources?> { null }

internal fun plannedTrips(flights: List<SavedFlightOption>) = flights.filter { it.status == "PLANNED" }
    .sortedWith(compareBy<SavedFlightOption> { it.scheduledDepartureLocal ?: "~~" }.thenBy { it.id })

internal enum class TripArea(val label: String, val km: Int) {
    AIRPORT(UiTextWorld.TRIP_AIRPORT, 50),
    STOPS(UiTextWorld.TRIP_STOPS, 10),
    TRACK(UiTextWorld.TRIP_TRACK, 5),
}

internal data class TripSearch(val area: TripArea, val points: List<GeoPoint>) {
    fun hits(index: ExploreIndex): List<Hit> {
        val radius = area.km * 1000.0
        return if (area == TripArea.TRACK) index.along(points, radius)
        else points.distinct().flatMap { index.within(it, radius) }
            .sortedWith(compareBy<Hit> { it.distanceMeters }.thenBy { it.placeId }).distinctBy { it.placeId }
    }
}

internal fun roadSearch(track: List<GeoPoint>, stops: List<GeoPoint>): TripSearch =
    if (track.all { it.isValid } && track.any { it != track.first() }) TripSearch(TripArea.TRACK, track)
    else TripSearch(TripArea.STOPS, stops.filter { it.isValid })

// A union delta could credit a completion to the wrong member. Only use a single-place response.
internal fun finishingSets(impact: PlaceImpactDto?, id: String): Int? {
    val place = impact?.places?.singleOrNull() ?: return null
    if (place.placeId != id || place.alreadyBeen || place.requiresCountrySide || place.selectedCountrySideIds.isNotEmpty()) return null
    val gains = impact.setProgress.filter { it.afterCollected > it.beforeCollected }
    if (gains.any { it.total == null }) return null
    return gains.count { it.afterCollected == it.total }
}

@Composable
internal fun RoadTripLensLink(trip: RoadTripDto, detail: RoadTripDto?) {
    val sources = LocalTripSources.current ?: return
    val search = remember(trip, detail) {
        val track = detail?.takeIf { it.id == trip.id && it.captureMode == "GPS_RECORDING" }
            ?.trackPoints.orEmpty().sortedBy { it.sequenceNo }.map { GeoPoint(it.latitude, it.longitude) }
        roadSearch(track, trip.cityStops.mapNotNull {
            GeoPoint(it.latitude ?: return@mapNotNull null, it.longitude ?: return@mapNotNull null)
        })
    }
    if (search.points.isEmpty()) return
    val strings = LocalUiStrings.current
    var open by remember(sources.account, trip.id) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    TextButton(onClick = { focus.clearFocus(force = true); open = true }, modifier = Modifier.testTag("next-trip-road")) {
        Text(strings.text(search.area.label, search.area.km))
    }
    if (open) TripDialog(sources, roadTripDateLabel(trip, strings), search, { open = false })
}

@Composable
internal fun NextTripChip(
    flightId: String? = null,
    onDialogVisibilityChanged: (Boolean) -> Unit = {},
) {
    val sources = LocalTripSources.current ?: return
    val trips = sources.planned
    if (trips.isEmpty()) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var open by remember(sources.account, flightId) { mutableStateOf(false) }
    var selected by remember(sources.account, flightId) { mutableStateOf(flightId) }
    val flight = trips.find { it.id == selected } ?: trips.first()
    val latestVisibility by rememberUpdatedState(onDialogVisibilityChanged)
    DisposableEffect(sources.account, flightId) {
        onDispose { if (open) latestVisibility(false) }
    }
    val show = {
        focus.clearFocus(force = true)
        open = true
        latestVisibility(true)
    }
    if (flightId == null) {
        FilterChip(open, show, { Text(strings.text(UiTextWorld.TRIP_NEXT)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("next-trip-chip"))
    } else {
        TextButton(show, Modifier.testTag("next-trip-flight")) {
            Text(strings.text(UiTextWorld.TRIP_NEAR, flight.destinationIata.orEmpty()))
        }
    }
    if (!open) return
    val revision by sources.airports.revision.collectAsState()
    val code = flight.destinationIata
    var airportRetry by remember(code) { mutableIntStateOf(0) }
    var completedRetry by remember(code) { mutableIntStateOf(0) }
    LaunchedEffect(sources.airports, code, airportRetry) {
        if (airportRetry > 0) {
            cancellableRunCatching { sources.airports.refresh() }
            completedRetry = airportRetry
        }
    }
    val search by key(sources.airports, code, completedRetry) {
        produceState<TripSearch?>(null, revision) {
            val airport = cancellableRunCatching { sources.airports.all().find { it.iataCode == code } }.getOrNull()
            val point = airport?.let {
                GeoPoint(it.latitude ?: return@let null, it.longitude ?: return@let null).takeIf { p -> p.isValid }
            }
            value = TripSearch(TripArea.AIRPORT, listOfNotNull(point))
        }
    }
    fun label(item: SavedFlightOption) = listOfNotNull(
        item.flightNumber, item.routeLabel, item.scheduledDepartureLocal?.take(10)?.let { strings.date(it) },
    ).joinToString(" · ")
    var choosing by remember { mutableStateOf(false) }
    TripDialog(sources, label(flight), search.takeIf { completedRetry == airportRetry }, {
        open = false
        choosing = false
        latestVisibility(false)
    }, { airportRetry++ }) {
        if (flightId == null && trips.size > 1) {
            TextButton({ choosing = !choosing }, Modifier.testTag("next-trip-change")) {
                Text(strings.text(UiTextWorld.TRIP_CHANGE))
            }
            val dialogFocus = LocalFocusManager.current
            if (choosing) trips.forEach { option ->
                TextButton({
                    dialogFocus.clearFocus(force = true)
                    selected = option.id
                    choosing = false
                }, Modifier.testTag("next-trip-option-${option.id}")) { Text(label(option)) }
            }
        }
    }
}

@Composable
private fun TripDialog(
    sources: TripSources,
    title: String,
    search: TripSearch?,
    close: () -> Unit,
    retryAirport: () -> Unit = {},
    choices: @Composable ColumnScope.() -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val model = remember(sources.account) { ExploreViewModelStore.getOrCreate(sources.account) }
    val ui by model.uiState.collectAsState()
    val snapshot by sources.store.snapshot.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(model, sources.places, strings.language.code, retry) {
        model.loadCatalogue(sources.places, strings.language.code, forceRefresh = retry > 0)
    }
    val catalogue = ui.catalogue
    LaunchedEffect(sources.store, catalogue?.version, retry) {
        val edition = catalogue?.version ?: return@LaunchedEffect
        if (snapshot.serverRevision == null) sources.store.loadCached(edition)
        if (sources.store.snapshot.value.isStale || snapshot.catalogueEdition != edition || retry > 0) sources.store.refresh(edition)
    }
    TripWindow(close) {
        val focus = LocalFocusManager.current
        Surface(shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth().heightIn(max = 680.dp)) {
            Column(Modifier.padding(16.dp).testTag("next-trip-dialog")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f).testTag("next-trip-title"), style = MaterialTheme.typography.titleMedium)
                    TextButton({ focus.clearFocus(force = true); close() }, Modifier.testTag("next-trip-close")) { Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_CLOSE)) }
                }
                key(title, search, catalogue, retry) {
                    val impacts = remember(sources.api, snapshot.serverRevision, snapshot.appliedPendingCount) { TripImpacts(sources.api) }
                    val hits = remember { if (catalogue != null && search != null) search.hits(catalogue.index) else emptyList() }
                    val state = rememberLazyListState()
                    val scope = rememberCoroutineScope()
                    var selected by remember { mutableStateOf<String?>(null) }
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Column(content = choices) }
                        when {
                            search == null || (catalogue == null && ui.catalogueLoading) -> item { Text(strings.text(UiText.STATE_LOADING)) }
                            catalogue == null || search.points.isEmpty() -> item {
                                Text(strings.text(UiTextWorld.TRIP_UNKNOWN))
                                TextButton({ if (search?.points?.isEmpty() == true) retryAirport() else retry++ }) { Text(strings.text(UiText.STATE_RETRY)) }
                            }
                            else -> {
                                item {
                                    Text(strings.text(search.area.label, search.area.km), Modifier.testTag("next-trip-area"),
                                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                }
                                if (hits.isEmpty()) item { Text(strings.text(UiTextWorld.TRIP_EMPTY)) }
                                else {
                                    item {
                                        TripMap(hits, selected, catalogue.index, snapshot) { id ->
                                            selected = id
                                            scope.launch { state.scrollToItem(3 + hits.indexOfFirst { it.placeId == id }) }
                                        }
                                    }
                                    items(hits, key = { it.placeId }) { hit ->
                                        val place = catalogue.index.findById(hit.placeId) ?: return@items
                                        TripRow(place, hit, snapshot, impacts, selected == place.id) {
                                            selected = place.id
                                            scope.launch { state.scrollToItem(2) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// As in ExploreShareDialog, isolate the Wasm dialog from the main list's selection
// registrar. Its pointer coordinates belong to a separate layout hierarchy.
@Composable
private fun TripWindow(close: () -> Unit, content: @Composable () -> Unit) {
    DisableSelection {
        Dialog(onDismissRequest = close, content = content)
    }
}

@Composable
private fun TripMap(hits: List<Hit>, selected: String?, index: ExploreIndex, snapshot: ExploreStoreSnapshot, select: (String) -> Unit) {
    val camera = remember { MapCameraState() }
    val nodes = remember { hits.map { MapNode.Place(it.placeId, it.matchedPoint) } }
    LaunchedEffect(camera.viewportSize, selected) {
        if (camera.viewportSize.width == 0) return@LaunchedEffect
        val point = hits.firstOrNull { it.placeId == selected }?.matchedPoint
        if (point != null) camera.moveTo(point, 11.0) else camera.fit(GeoBounds.fromPoints(hits.map { it.matchedPoint }))
    }
    ExploreMap(camera, nodes, selected, { if (it is MapNode.Place) select(it.id) }, { _, _ -> },
        modifier = Modifier.fillMaxWidth().height(176.dp),
        nodeMetadata = { node ->
            (node as? MapNode.Place)?.let { index.findById(it.id) }?.let {
                MapNodeMetadata(name = it.name, prominence = it.prominence, artKey = it.artKey, categoryCode = it.categoryCode,
                    inkState = snapshot.knownInk(it.id))
            }
        })

}

private fun ExploreStoreSnapshot.knownInk(id: String): InkState? =
    state.inkStateOf(id).takeIf { serverRevision != null && !editionMismatch && id !in uncertainPlaces }

// Evaluate just the lazy rows on screen. Never send coordinates or a route to the evaluator.
private class TripImpacts(private val api: TravelDataApi) {
    private val permits = Semaphore(2)
    private val results = mutableMapOf<String, PlaceImpactDto>()

    suspend fun get(id: String): PlaceImpactDto? = permits.withPermit {
        results[id] ?: cancellableRunCatching { api.placeImpact(id) }.getOrNull()
            ?.takeIf { it.places.singleOrNull()?.placeId == id }
            ?.also { results[id] = it }
    }
}

@Composable
private fun TripRow(
    place: ExplorePlace,
    hit: Hit,
    snapshot: ExploreStoreSnapshot,
    impacts: TripImpacts,
    selected: Boolean,
    select: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val ink = snapshot.knownInk(place.id)
    Surface(
        onClick = select, shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("next-trip-place-${place.id}"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(place.name, style = MaterialTheme.typography.titleSmall)
            val distance = strings.text(UiTextWorld.EXPLORE_LENS_RADIUS, strings.decimal(hit.distanceMeters / 1000.0))
            val status = when (ink) {
                InkState.WANT -> UiTextWorld.EXPLORE_STATE_WANT
                InkState.GO_AGAIN -> UiTextWorld.EXPLORE_STATE_GO_AGAIN
                InkState.INKED -> UiTextWorld.EXPLORE_STATE_INKED
                else -> null
            }
            Text(listOfNotNull(distance, status?.let { strings.text(it) }).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            place.unescoKind?.let { UnescoKindLabel(it) }
            UnescoAttractionMetadata(place.categoryCode, place.setCodes)
            if (place.canRecordVisit && ink != InkState.INKED && ink != InkState.GO_AGAIN) {
                key(impacts, ink) {
                    var attempt by remember { mutableIntStateOf(0) }
                    var loaded by remember { mutableStateOf(false) }
                    var impact by remember { mutableStateOf<PlaceImpactDto?>(null) }
                    LaunchedEffect(attempt) {
                        impact = impacts.get(place.id)
                        loaded = true
                    }
                    val count = finishingSets(impact, place.id)
                    when {
                        !loaded -> Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodySmall)
                        count != null -> Text(strings.text(UiTextWorld.TRIP_SETS, count),
                            Modifier.testTag("next-trip-sets"), style = MaterialTheme.typography.bodySmall)
                        impact == null -> TextButton({ loaded = false; attempt++ }) {
                            Text(strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_RETRY))
                        }
                        else -> Text(strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_UNAVAILABLE),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.explore.SeasonalTimingSummaryStrip
import io.tripventory.compose.map.RoadTripMap
import io.tripventory.compose.map.RoadTripMapStop
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.compose.roadtrip.TripUniqueContributionCard
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.experience.TripTimingAdvisor
import io.tripventory.shared.experience.TripTimingPlace
import io.tripventory.shared.journey.gpxDownloadName
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer

// Unique credit subtracts other trips from the complete private footprint, including flights and visits.
private val uniqueContributionScopes = listOf(
    OfflineReadCache.KEY_ROAD_TRIPS, OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE,
)

/** The unique-credit card is an authorized online result, not a persisted offline copy. */
internal fun visibleTripUniqueContribution(
    projection: PrivateHistoryProjection<TripUniqueContributionDto>?, cache: OfflineReadCache,
    tripId: String, currentRoute: Boolean, disconnected: Boolean,
): TripUniqueContributionDto? = if (!currentRoute || disconnected) null else
    projection?.visible(cache, uniqueContributionScopes)?.takeIf { it.tripId == tripId }

/** A held read can publish only in the same live request and complete authorization epoch. */
internal suspend fun readTripUniqueContribution(
    cache: OfflineReadCache, tripId: String, currentOwner: () -> Boolean,
    fetch: suspend () -> TripUniqueContributionDto,
): Result<PrivateHistoryProjection<TripUniqueContributionDto>>? {
    val stamp = cache.privateReadRevocations.value
    fun current() = currentOwner() && uniqueContributionScopes.all {
        !cache.privateReadDenied(it) && stamp.currentFor(cache.privateReadRevocations.value, it)
    }
    if (!current()) return null
    val result = cancellableRunCatching { fetch() }
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    if (!current()) return null
    return result.mapCatching { fresh ->
        check(fresh.tripId == tripId) { "Unique trip credit belongs to a different trip" }
        PrivateHistoryProjection(cache, stamp, fresh)
    }
}

/** One trip on its own page (`#/trips/<id>`): where it went on a map, the places in order, the figures and a text summary to share. */
@Composable
internal fun RoadTripDetailPage(
    api: RoadTripApi,
    tripId: String,
    accountNamespace: String,
    strings: UiStrings,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    backLabel: String? = null,
    onOpenPlace: ((String) -> Unit)? = null,
    flightApi: FlightApi? = null,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    travelApi: TravelDataApi? = null,
    placeCatalogue: PlaceOfflineCatalogue? = null,
    onFlightChanged: () -> Unit = {},
    onVisitsChanged: () -> Unit = {}
) {
    val demoRestricted = io.tripventory.compose.LocalDemoPrivateActionsBlocked.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    val tripsKey = OfflineReadCache.KEY_ROAD_TRIPS
    val tripsFrame = privateHistoryFrame(readCache, listOf(tripsKey))
    var trips by remember(accountNamespace, readCache, tripsFrame.key) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty())
    }
    var withTrack by remember(accountNamespace, tripId, readCache, tripsFrame.key) { mutableStateOf<RoadTripDto?>(null) }
    // "Not found" is only said after the list was asked for: a stale cache may not hold a trip created on another device.
    var loaded by remember(tripId, readCache, tripsFrame.key) { mutableStateOf(tripsFrame.denied) }
    // A failed list request is a retryable error, not a missing trip (TV-403).
    var loadError by remember(tripId, readCache, tripsFrame.key) { mutableStateOf<UserFacingError?>(
        if (tripsFrame.denied) userFacingError(ApiCallException(403, ""), strings.text(UiText.LOAD_TRIPS_FAILED)) else null) }
    var attempt by remember(tripId) { mutableStateOf(0) }
    var notice by remember(tripId) { mutableStateOf<String?>(null) }
    var shareText by remember(tripId, readCache, tripsFrame.key) { mutableStateOf<String?>(null) }
    var stayRevision by remember(tripId) { mutableStateOf(0) }
    var stopSummaries by remember(tripId, accountNamespace) { mutableStateOf<Map<String, ExperienceSummaryDto?>>(emptyMap()) }
    var creditedPlaceNames by remember(tripId, accountNamespace) { mutableStateOf<Map<String, String>>(emptyMap()) }
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val saveFile = rememberSaveTextFile()
    suspend fun copyText(text: String): Boolean = platformCopyText(text) ||
        runCatching { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)); true }.getOrDefault(false)

    LaunchedEffect(accountNamespace, tripId, attempt) {
        if (OfflineMode.disconnected.value) {
            loaded = true
            if (trips.none { it.id == tripId }) loadError = UserFacingError(strings.text(UiText.LOAD_TRIPS_FAILED))
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        val generation = readCache.beginPrivateRead(tripsKey)
        val result = cancellableRunCatching { api.list() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        fun current() = readCache.currentPrivateRead(tripsKey, generation) &&
            stamp.currentFor(readCache.privateReadRevocations.value, tripsKey)
        if (!current()) return@LaunchedEffect
        val fresh = result.getOrNull()
        if (fresh != null) {
            if (!readCache.grantRoadTrips(generation, fresh) || !current()) return@LaunchedEffect
            trips = fresh
            loadError = null
        } else {
            val error = result.exceptionOrNull() ?: return@LaunchedEffect
            if (isAuthoritativeDenial(error)) {
                trips = emptyList(); withTrack = null; shareText = null
                readCache.resolvePrivateRead(tripsKey, generation, false, listOf(tripsKey))
            }
            loadError = userFacingError(error, strings.text(UiText.LOAD_TRIPS_FAILED))
        }
        loaded = true
        val summary = trips.firstOrNull { it.id == tripId }
        // The list leaves the GPS points out; fetch them only for a recorded trip.
        if (summary?.captureMode == "GPS_RECORDING" && current() && !readCache.privateReadDenied(tripsKey)) {
            val track = cancellableRunCatching { api.get(tripId) }.getOrNull()
            if (current() && !readCache.privateReadDenied(tripsKey)) withTrack = track
        }
    }

    Column(Modifier.fillMaxWidth().testTag("road-trip-detail-page"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.testTag("road-trip-detail-back")) { Text("← " + (backLabel ?: strings.text(UiTextWorld.ROAD_TITLE))) }
        val trip = trips.firstOrNull { it.id == tripId }
        if (trip == null) {
            val failure = loadError
            when {
                !loaded -> LoadingState()
                failure != null -> RetryState(failure, onRetry = { loaded = false; loadError = null; attempt++ })
                else -> Text(strings.text(UiTextWorld.ROAD_NOT_FOUND), modifier = Modifier.testTag("road-trip-detail-not-found"))
            }
            return@Column
        }
        val timingSnapshotRevision = placeCatalogue?.snapshotUpdates?.collectAsState()?.value
        LaunchedEffect(trip.id, trip.cityStops, placeCatalogue, timingSnapshotRevision) {
            val catalogue = placeCatalogue
            if (catalogue == null || trip.cityStops.isEmpty()) {
                stopSummaries = emptyMap()
                creditedPlaceNames = emptyMap()
            } else {
                val entries = cancellableRunCatching { catalogue.findByIds(trip.cityStops.flatMap { listOfNotNull(it.geoEntityId, it.visitTargetId) }.toSet()) }
                    .getOrDefault(emptyList())
                stopSummaries = entries.associate { it.geoEntityId to it.explore?.experience }
                creditedPlaceNames = entries.filter { it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE" }
                    .associate { it.geoEntityId to it.name }
            }
        }
        SelectionContainer {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val mode = TravelMode.fromApi(trip.travelMode)
                val isGps = trip.captureMode == "GPS_RECORDING"
                val name = roadTripDisplayName(trip, strings)
                val meta = roadTripDateLabel(trip, strings)
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            TravelModeBadge(mode, size = 56)
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("road-trip-detail-title"))
                                if (meta.isNotBlank()) {
                                    Text(meta, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    TripDateCopyAction(trip.id, meta, strings)
                                }
                            }
                        }
                        // The mode in words, not only as an icon.
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("road-trip-detail-mode")) {
                            Text(strings.text(UiTextWorld.ROAD_BY_MODE) + ":", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(localizedTravelMode(strings, mode), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        io.tripventory.compose.wrapped.MotionShareAction(
                            visible = io.tripventory.shared.domain.motion.MotionShareEligibility.completedTrip(trip.status),
                            labelKey = io.tripventory.compose.wrapped.MotionShareLabels.JOURNEY,
                            testTag = "road-trip-share-video",
                            launch = io.tripventory.compose.wrapped.activityStory(trip.id),
                        )
                        if (trip.countriesVisited.isNotEmpty()) {
                            TripCountriesRow(trip, strings, MaterialTheme.typography.bodyMedium, Modifier.fillMaxWidth())
                            if (trip.firstTimeCountries.isNotEmpty()) {
                                Text(strings.text(UiTextWorld.ROAD_NEW_LEGEND), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("road-trip-detail-first-time"))
                            }
                        }
                        trip.distanceKm?.let { km ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(roadTripDistanceLabel(km, trip.hasPartialDistance(), strings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("road-trip-detail-distance"))
                                InfoHint(localizedDistanceMethodology(strings, trip))
                            }
                        }
                        val singleMappedStop = !isGps && trip.cityStops.singleOrNull()?.let {
                            it.latitude != null && it.longitude != null
                        } == true
                        if (trip.distanceKm == null && !singleMappedStop) {
                            Text(localizedDistanceMethodology(strings, trip), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("road-trip-detail-distance-note"))
                        }
                        if (isGps) Text(strings.text(UiTextWorld.GPS_POINTS_SAVED, trip.trackPointCount), style = MaterialTheme.typography.bodySmall)
                    }
                }

                val uniqueFrame = privateHistoryFrame(readCache, uniqueContributionScopes)
                if (trip.status == "COMPLETED" && !uniqueFrame.denied && !OfflineMode.disconnected.collectAsState().value) {
                    val request = remember(api, readCache, trip.id, trip.rowVersion, accountNamespace,
                        uniqueFrame.key, strings.language, attempt) { Any() }
                    val currentRequest by rememberUpdatedState(request)
                    val mounted = remember(request) { mutableStateOf(true) }
                    DisposableEffect(request) {
                        mounted.value = true
                        onDispose { mounted.value = false }
                    }
                    fun currentRoute(): Boolean = mounted.value && currentRequest === request &&
                        platformRouteHash().let { it.isBlank() || AppRoutes.parse(it) == AppRoute.RoadTripDetail(trip.id) }
                    fun currentOwner() = currentRoute() && !OfflineMode.disconnected.value &&
                        uniqueContributionScopes.none { readCache.privateReadDenied(it) }
                    var uniqueContribution by remember(request) {
                        mutableStateOf<PrivateHistoryProjection<TripUniqueContributionDto>?>(null)
                    }
                    var uniqueContributionFailed by remember(request) { mutableStateOf(false) }
                    LaunchedEffect(request) {
                        val result = readTripUniqueContribution(readCache, trip.id, ::currentOwner) {
                            api.uniqueContribution(trip.id)
                        } ?: return@LaunchedEffect
                        result.fold(
                            onSuccess = { uniqueContribution = it },
                            onFailure = { uniqueContributionFailed = true },
                        )
                    }
                    val visible = visibleTripUniqueContribution(uniqueContribution, readCache, trip.id,
                        currentRoute(), OfflineMode.disconnected.value)
                    visible?.let { contribution ->
                        TripUniqueContributionCard(contribution, strings, onOpenPlace?.let { open -> { entityId: String ->
                            val current = visibleTripUniqueContribution(uniqueContribution, readCache, trip.id,
                                currentRoute(), OfflineMode.disconnected.value)
                            if (current != null && (current.countries + current.cities).any { it.entityId == entityId }) open(entityId)
                        } })
                    }
                    if (uniqueContributionFailed && currentOwner()) {
                        Text(
                            strings.text(UiTextWorld.ROAD_ONLY_THIS_TRIP_FAILED),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("road-trip-unique-contribution-failed"),
                        )
                    }
                }

                io.tripventory.compose.explore.lens.RoadTripLensLink(trip, withTrack)
                val timingAdvice = remember(trip.id, trip.cityStops, trip.startsOn, trip.endsOn, trip.startedAt, trip.endedAt, stopSummaries) {
                    TripTimingAdvisor.assessDateSpan(
                        places = trip.cityStops.map { TripTimingPlace(it.geoEntityId, it.cityName, stopSummaries[it.geoEntityId]) },
                        startsOn = trip.startsOn ?: trip.startedAt,
                        endsOn = trip.endsOn ?: trip.endedAt,
                    )
                }
                SeasonalTimingSummaryStrip(advice = timingAdvice, tagPrefix = "road-trip")

                val stops = trip.cityStops.mapNotNull { stop ->
                    val lat = stop.latitude; val lon = stop.longitude
                    if (lat == null || lon == null) null else RoadTripMapStop(GeoCoordinate(lat, lon), stop.transit, stop.cityName)
                }
                val recordedPoints = withTrack?.trackPoints.orEmpty()
                val track = recordedPoints.map { GeoCoordinate(it.latitude, it.longitude) }
                val trackBreaks = recordedPoints.indices.filter { recordedPoints[it].discontinuityBefore }.toSet()
                if (stops.isNotEmpty() || track.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        RoadTripMap(stops, track, "$name · ${strings.text(if (track.isNotEmpty()) UiTextWorld.ROAD_MAP_GPS else UiTextWorld.ROAD_PLACES)}", trackBreaks = trackBreaks)
                        if (track.isNotEmpty() || stops.size > 1) {
                            Text(
                                strings.text(if (track.isNotEmpty()) UiTextWorld.ROAD_MAP_GPS else UiTextWorld.ROAD_MAP_NOTE),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("road-trip-map-note")
                            )
                        }
                    }
                }

                if (!isGps && mode == TravelMode.CAR) {
                    RoadTripMapHandoff(trip.cityStops, strings)
                }

                if (trip.cityStops.isNotEmpty()) {
                    val legs = routeDistance(trip.cityStops.map { PlaceDto(it.geoEntityId, "CITY", it.cityName, "ACTIVE", it.latitude, it.longitude) }).legsKm
                    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(strings.text(UiTextWorld.STOP_ORDER), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            trip.cityStops.forEachIndexed { index, stop ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("${index + 1}.", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                                    Column(
                                        Modifier.weight(1f).then(
                                            if (onOpenPlace != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { onOpenPlace(stop.geoEntityId) }.testTag("road-trip-stop-open") else Modifier
                                        )
                                    ) {
                                        Text(stop.cityName, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                        val detail = listOfNotNull(
                                            strings.text(UiTextWorld.STOP_TRANSIT).takeIf { stop.transit },
                                            legs.getOrNull(index - 1)?.let { "+${strings.decimal(it, 0)} km" }
                                        ).joinToString(" · ")
                                        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    stop.visitTargetId?.takeUnless { it == stop.geoEntityId || stop.transit }?.let { targetId ->
                                        val label = creditedPlaceNames[targetId] ?: strings.text(io.tripventory.compose.story.UiTextStory.REVIEW_SHOW_ATTRACTION)
                                        if (onOpenPlace != null) TextButton(
                                            onClick = { onOpenPlace(targetId) },
                                            modifier = Modifier.testTag("road-trip-credited-place-$index")
                                        ) { Text(label, maxLines = 2) }
                                        else creditedPlaceNames[targetId]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                    }
                                }
                            }
                        }
                    }
                }

                notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("road-trip-detail-notice")) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!demoRestricted) {
                    OutlinedButton(onClick = { shareText = roadTripSummary(trip, strings) }, modifier = Modifier.weight(1f).testTag("road-trip-detail-share")) { Text(strings.text(UiTextWorld.ROAD_SHARE)) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val filename = gpxDownloadName(trip.title.takeIf { trip.customTitle })
                                notice = runCatching { api.exportGpx(tripId) }
                                    .map { gpx -> if (saveFile(filename, "application/gpx+xml", gpx)) strings.text(UiTextWorld.ROAD_GPX_EXPORTED) else strings.text(UiTextWorld.ROAD_GPX_ERROR) }
                                    .getOrElse { strings.text(UiTextWorld.ROAD_GPX_ERROR) }
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("road-trip-detail-gpx-export")
                    ) { Text(strings.text(UiTextWorld.ROAD_GPX_EXPORT)) }
                    }
                    if (!isGps) Button(onClick = onEdit, modifier = Modifier.weight(1f).testTag("road-trip-detail-edit")) { Text(strings.text(UiText.EDIT)) }
                }
            }
        }
        if (trips.any { it.id == tripId }) flightApi?.let { api ->
            FlightDiscoveryPrompts(
                flightId = tripId,
                api = api,
                strings = strings,
                airports = airports,
                travelApi = travelApi,
                onOpenEntity = onOpenPlace,
                stayRevision = stayRevision,
                onFlightChanged = { stayRevision++; onFlightChanged() },
                onVisitChanged = onVisitsChanged,
                sourceKey = tripId,
                selectPrompts = { prompts -> DiscoveryPromptLogic.forRoadTrip(prompts, tripId) },
                cardTag = "road-trip-discovery-prompts"
            )
        }
        if (!demoRestricted) shareText?.let { text ->
            androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
                onDismissRequest = { shareText = null },
                title = { Text(strings.text(UiTextWorld.ROAD_SHARE_TITLE)) },
                text = { SelectionContainer { Text(text, modifier = Modifier.testTag("road-trip-detail-share-text")) } },
                confirmButton = {
                    TextButton(onClick = { scope.launch { if (copyText(text)) notice = strings.text(UiTextWorld.ROAD_COPIED) }; shareText = null }, modifier = Modifier.testTag("road-trip-detail-share-copy")) {
                        Text(strings.text(UiTextWorld.ROAD_SHARE))
                    }
                },
                dismissButton = { TextButton(onClick = { shareText = null }) { Text(strings.text(UiTextAviation.FLIGHTD_CLOSE)) } }
            ) }
        }
    }
}

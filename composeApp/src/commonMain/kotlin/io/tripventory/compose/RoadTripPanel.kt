package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.HistoricalCityStopRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.MutationState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RoadTripPanel(
    api: RoadTripApi,
    locationRecorder: DeviceLocationRecorder?,
    offlineOutbox: OfflineOutbox,
    languageTag: String = "en",
    accountNamespace: String = "local",
    flushOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = remember(accountNamespace) { OfflineReadCache(namespace = accountNamespace) }
    var trips by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty())
    }
    var title by remember { mutableStateOf("") }
    var travelMode by remember { mutableStateOf(TravelMode.CAR) }
    var travelModeMenuExpanded by remember { mutableStateOf(false) }
    var startsOn by remember { mutableStateOf("") }
    var endsOn by remember { mutableStateOf("") }
    var cityQuery by remember { mutableStateOf("") }
    var cityOptions by remember { mutableStateOf(emptyList<PlaceDto>()) }
    val selectedCities = remember { mutableStateListOf<PlaceDto>() }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(strings.language.code) { statusMessage = null; errorMessage = null }
    var busy by remember { mutableStateOf(false) }
    var activeRecordingId by remember { mutableStateOf<String?>(null) }
    var sampleSequence by remember { mutableStateOf(0L) }
    var citySearchJob by remember { mutableStateOf<Job?>(null) }
    val sampleMutex = remember { Mutex() }
    val offlineJson = remember { Json { ignoreUnknownKeys = true; explicitNulls = false } }

    // If the authenticated app surface is removed (for example on sign-out/account switch),
    // stop native GPS collection. Pending samples remain in the old account's outbox.
    DisposableEffect(locationRecorder) {
        onDispose { locationRecorder?.stop() }
    }

    suspend fun queuedTrackPoints(tripId: String): List<RoadTripTrackPointRequestDto> = offlineOutbox.pending()
        .asSequence()
        .filter { it.mutationType == "ROAD_TRIP_TRACK_APPEND" }
        .mapNotNull { mutation -> runCatching {
            offlineJson.decodeFromString<RoadTripTrackAppendOfflinePayload>(mutation.payloadJson).roadTripTrackAppend
        }.getOrNull() }
        .filter { it.tripId == tripId }
        .flatMap { it.points.asSequence() }
        .sortedBy { it.sequenceNo }
        .toList()

    suspend fun queuedLastSequence(tripId: String): Long? = queuedTrackPoints(tripId).maxOfOrNull { it.sequenceNo }

    suspend fun hasQueuedPoints(tripId: String): Boolean = queuedTrackPoints(tripId).isNotEmpty()

    suspend fun hasBlockingConflict(): Boolean = offlineOutbox.pending().any { it.state == MutationState.CONFLICT }

    suspend fun queuePoint(tripId: String, point: RoadTripTrackPointRequestDto) {
        offlineOutbox.enqueue(
            mutationType = "ROAD_TRIP_TRACK_APPEND",
            payloadJson = offlineJson.encodeToString(RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(tripId, listOf(point)))),
            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
            // Replaying the same device sample reuses its mutation ID, not a second command.
            clientMutationId = point.clientSampleId
        )
        statusMessage = strings.text(UiText.GPS_SAMPLE_QUEUED)
    }

    suspend fun refresh() {
        runCatching { api.list() }
            .onSuccess { loaded ->
                trips = loaded
                readCache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), loaded)
                val active = loaded.firstOrNull { it.captureMode == "GPS_RECORDING" && it.status == "RECORDING" }
                activeRecordingId = active?.id
                active?.let { travelMode = TravelMode.fromApi(it.travelMode) }
                val queuedLastSequence = active?.let { queuedLastSequence(it.id) }
                val serverLastSequence = active?.lastSequenceNo ?: -1L
                sampleSequence = maxOf(serverLastSequence, queuedLastSequence ?: -1L) + 1L
            }
            .onFailure { if (trips.isEmpty()) errorMessage = strings.text(UiText.LOAD_TRIPS_FAILED) }
    }

    fun searchCities(query: String) {
        citySearchJob?.cancel()
        if (query.trim().length < 2) { cityOptions = emptyList(); return }
        citySearchJob = scope.launch {
            delay(220)
            runCatching { api.searchCities(query.trim()) }
                .onSuccess { if (cityQuery.trim().equals(query.trim(), true)) cityOptions = it }
                .onFailure { errorMessage = strings.text(UiText.CITY_SEARCH_FAILED) }
        }
    }

    fun beginDeviceCapture(tripId: String, newlyCreated: Boolean = false) {
        val source = locationRecorder
        if (source == null) {
            errorMessage = strings.text(UiText.GPS_UNAVAILABLE_WEB)
            return
        }
        source.start(
            languageTag = languageTag,
            onSample = { sample ->
                scope.launch {
                    sampleMutex.withLock {
                        val sequence = sampleSequence
                        sampleSequence = sequence + 1
                        val point = RoadTripTrackPointRequestDto(
                            sample.clientSampleId, sequence, sample.recordedAt, sample.latitude, sample.longitude,
                            sample.accuracyMeters, sample.altitudeMeters, sample.speedMetersPerSecond, sample.headingDegrees
                        )
                        // Persist every point before attempting the network. A process death or
                        // lost HTTP response must not erase a sample that the device already emitted.
                        var persistedLocally = false
                        runCatching {
                            queuePoint(tripId, point)
                            persistedLocally = true
                            flushOfflineQueue()
                        }.onSuccess {
                            if (hasBlockingConflict()) {
                                errorMessage = strings.text(UiText.GPS_CONFLICT)
                                source.stop()
                            } else if (hasQueuedPoints(tripId)) {
                                errorMessage = null
                                statusMessage = strings.text(UiText.GPS_QUEUE_WAITING)
                            } else {
                                errorMessage = null
                                statusMessage = strings.text(UiText.GPS_TRACK_SAVED)
                            }
                        }.onFailure {
                            errorMessage = if (persistedLocally) {
                                strings.text(UiText.GPS_SYNC_FAILED, strings.text(UiText.GENERIC_ERROR))
                            } else {
                                strings.text(UiText.GPS_STORE_FAILED, strings.text(UiText.GENERIC_ERROR))
                            }
                            // If local persistence itself failed, stop rather than continue silently
                            // dropping samples. Network failures leave the already persisted point queued.
                            if (!persistedLocally) source.stop()
                        }
                    }
                }
            },
            onError = { recorderError ->
                scope.launch {
                    errorMessage = localizedLocationError(strings, recorderError)
                    val permissionProblem = recorderError in setOf(
                        DeviceLocationError.PRECISE_LOCATION_REQUIRED,
                        DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED,
                        DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED
                    )
                    if (newlyCreated && permissionProblem) {
                        // Do not leave an empty server-side recording behind after the user denies
                        // the device permission. A later tap can start a clean session.
                        runCatching { api.delete(tripId) }
                            .onSuccess { activeRecordingId = null; refresh() }
                    }
                }
            }
        )
    }

    LaunchedEffect(api) { refresh() }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiText.ROAD_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(strings.text(UiText.ROAD_DESCRIPTION), style = MaterialTheme.typography.bodyMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(strings.text(UiText.TRAVEL_MODE), style = MaterialTheme.typography.labelMedium)
                    androidx.compose.foundation.layout.Box {
                        OutlinedButton(
                            onClick = { travelModeMenuExpanded = true },
                            enabled = activeRecordingId == null,
                            modifier = Modifier.fillMaxWidth().testTag("trip-travel-mode-picker")
                        ) { Text("${localizedTravelMode(strings, travelMode)} ▾") }
                        DropdownMenu(
                            expanded = travelModeMenuExpanded,
                            onDismissRequest = { travelModeMenuExpanded = false }
                        ) {
                            TravelMode.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(localizedTravelMode(strings, option)) },
                                    onClick = { travelMode = option; travelModeMenuExpanded = false }
                                )
                            }
                        }
                    }
                }
            }

            Text(strings.text(UiText.RECORD_CURRENT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (activeRecordingId != null) {
                Text(strings.text(UiText.RECORDING_MODE, localizedTravelMode(strings, travelMode)), style = MaterialTheme.typography.bodySmall)
            }
            if (activeRecordingId == null) {
                Button(
                    onClick = {
                        if (locationRecorder == null) {
                            errorMessage = strings.text(UiText.GPS_MOBILE_ONLY)
                        } else {
                            busy = true
                            scope.launch {
                                runCatching { api.startRecording(StartRoadTripRecordingRequestDto(title.ifBlank { strings.text(UiText.TRIP_NAME) }, travelMode = travelMode.name)) }
                                    .onSuccess { trip ->
                                        activeRecordingId = trip.id
                                        statusMessage = strings.text(UiText.RECORDING_STARTED)
                                        // Refresh accounts for any earlier local samples before the recorder
                                        // can emit the first new sequence number.
                                        refresh()
                                        beginDeviceCapture(trip.id, newlyCreated = true)
                                    }
                                    .onFailure { errorMessage = strings.text(UiText.START_RECORDING_FAILED) }
                                busy = false
                            }
                        }
                    },
                    enabled = !busy && locationRecorder != null,
                    modifier = Modifier.fillMaxWidth().testTag("road-trip-record-button")
                ) { Text(strings.text(UiText.RECORD_GPS)) }
                if (locationRecorder == null) {
                    Text("${strings.text(UiText.GPS_MOBILE_ONLY)} ${strings.text(UiText.WEB_PAST_ONLY)}", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text(strings.text(UiText.RECORDING_ACTIVE, trips.firstOrNull { it.id == activeRecordingId }?.trackPointCount ?: sampleSequence))
                OutlinedButton(
                    onClick = { beginDeviceCapture(activeRecordingId!!) },
                    enabled = locationRecorder != null && !busy,
                    modifier = Modifier.fillMaxWidth().testTag("road-trip-resume-record-button")
                ) { Text(strings.text(UiText.RESUME_GPS)) }
                Button(
                    onClick = {
                        busy = true
                        locationRecorder?.stop()
                        scope.launch {
                            val tripId = activeRecordingId!!
                            runCatching {
                                flushOfflineQueue()
                                if (hasQueuedPoints(tripId)) error(strings.text(UiText.GPS_QUEUE_WAITING))
                                api.stopRecording(tripId)
                            }.onSuccess {
                                statusMessage = strings.text(UiText.GPS_TRACK_SAVED)
                                activeRecordingId = null
                                refresh()
                            }.onFailure { errorMessage = strings.text(UiText.STOP_RECORDING_FAILED) }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("road-trip-stop-record-button")
                ) { Text(strings.text(UiText.STOP_SAVE)) }
            }

            val uniqueCountries = trips.flatMap { it.countriesVisited }.toSet().size
            val uniqueCities = trips.flatMap { trip -> trip.cityStops.map { it.geoEntityId } }.toSet().size
            val totalKm = trips.mapNotNull { it.distanceKm }.sum()
            val measuredTrips = trips.count { it.distanceKm != null }
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text(UiText.TRAVEL_STATS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(strings.text(UiText.COUNTRY_DISTANCE, uniqueCountries, strings.decimal(totalKm, 0)), style = MaterialTheme.typography.headlineSmall)
                    Text(strings.text(UiText.CITY_TRIPS, uniqueCities, trips.size, measuredTrips), style = MaterialTheme.typography.bodySmall)
                    Text(strings.text(UiText.DISTANCE_NOTE), style = MaterialTheme.typography.bodySmall)
                }
            }

        Text(strings.text(UiText.ADD_PAST_TRIP), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth().testTag("road-trip-title-field"),
                label = { Text(strings.text(UiText.TRIP_NAME)) }, singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = startsOn, onValueChange = { startsOn = it },
                    modifier = Modifier.weight(1f).testTag("road-trip-start-date"),
                    label = { Text(strings.text(UiText.FROM_DATE)) }, singleLine = true
                )
                OutlinedTextField(
                    value = endsOn, onValueChange = { endsOn = it },
                    modifier = Modifier.weight(1f).testTag("road-trip-end-date"),
                    label = { Text(strings.text(UiText.TO_DATE)) }, singleLine = true
                )
            }
            OutlinedTextField(
                value = cityQuery,
                onValueChange = { cityQuery = it; searchCities(it) },
                modifier = Modifier.fillMaxWidth().testTag("road-trip-city-search"),
                label = { Text(strings.text(UiText.CITY_SEARCH)) },
                placeholder = { Text(strings.text(UiText.CITY_ORDER_HELP)) }, singleLine = true
            )
            cityOptions.forEach { place ->
                OutlinedButton(
                    onClick = {
                        selectedCities += place
                        cityQuery = ""
                        cityOptions = emptyList()
                    }, modifier = Modifier.fillMaxWidth()
                ) { Text("+ ${place.name}${place.countryName?.let { " · $it" } ?: ""}") }
            }
            if (selectedCities.isNotEmpty()) {
                Text(strings.text(UiText.STOP_ORDER), fontWeight = FontWeight.SemiBold)
                selectedCities.forEachIndexed { index, place ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("${index + 1}. ${place.name}")
                            place.countryName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                        TextButton(onClick = {
                            if (index > 0) {
                                val previous = selectedCities[index - 1]
                                selectedCities[index - 1] = place
                                selectedCities[index] = previous
                            }
                        }, enabled = index > 0) { Text("↑", modifier = Modifier.semantics { contentDescription = strings.text(UiText.MOVE_STOP_UP) }) }
                        TextButton(onClick = {
                            if (index < selectedCities.lastIndex) {
                                val next = selectedCities[index + 1]
                                selectedCities[index + 1] = place
                                selectedCities[index] = next
                            }
                        }, enabled = index < selectedCities.lastIndex) { Text("↓", modifier = Modifier.semantics { contentDescription = strings.text(UiText.MOVE_STOP_DOWN) }) }
                        TextButton(onClick = { selectedCities.removeAt(index) }) { Text(strings.text(UiText.REMOVE)) }
                    }
                    }
                }
            }
            Button(
                onClick = {
                    busy = true
                    scope.launch {
                        runCatching {
                            api.createHistorical(HistoricalRoadTripRequestDto(
                                title = title.trim(), startsOn = startsOn.trim(), endsOn = endsOn.trim(),
                                cityStops = selectedCities.map { place -> HistoricalCityStopRequestDto(
                                    geoEntityId = place.geoEntityId
                                ) },
                                travelMode = travelMode.name
                            ))
                        }.onSuccess {
                            statusMessage = strings.text(UiText.TRIP_SAVED)
                            title = ""; startsOn = ""; endsOn = ""; cityQuery = ""; selectedCities.clear()
                            refresh()
                        }.onFailure { errorMessage = strings.text(UiText.SAVE_TRIP_FAILED) }
                        busy = false
                    }
                },
                enabled = !busy && title.isNotBlank() && startsOn.isNotBlank() && endsOn.isNotBlank() && selectedCities.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().testTag("road-trip-save-historical")
            ) { Text(strings.text(UiText.SAVE_PAST_TRIP)) }

            statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (trips.isNotEmpty()) {
        Text(strings.text(UiText.MY_TRIPS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        trips.forEach { trip ->
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(trip.title, fontWeight = FontWeight.SemiBold)
                    val detail = when (trip.captureMode) {
                        "GPS_RECORDING" -> "${localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode))} · ${strings.text(UiText.GPS_POINTS_SAVED, trip.trackPointCount)}"
                        else -> "${localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode))} · ${trip.cityStops.joinToString(" → ") { stop -> stop.cityName + (stop.countryNames.firstOrNull()?.let { " ($it)" } ?: "") }} · ${trip.startsOn?.let { strings.date(it) } ?: "?"} – ${trip.endsOn?.let { strings.date(it) } ?: "?"}"
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall)
                    if (trip.countriesVisited.isNotEmpty()) Text(strings.text(UiText.COUNTRIES, trip.countriesVisited.joinToString()), style = MaterialTheme.typography.bodySmall)
                    trip.distanceKm?.let { km ->
                        Text("${strings.decimal(km)} km · ${localizedTripDistance(strings, trip.captureMode)}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            runCatching { api.delete(trip.id) }
                                .onSuccess { if (activeRecordingId == trip.id) { locationRecorder?.stop(); activeRecordingId = null }; refresh() }
                                .onFailure { errorMessage = strings.text(UiText.DELETE_TRIP_FAILED) }
                        }
                    }) { Text(strings.text(UiText.DELETE_TRIP)) }
                }
            }
        }
    }
}

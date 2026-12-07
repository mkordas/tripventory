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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
    var startTime by remember { mutableStateOf("") }
    var endTime by remember { mutableStateOf("") }
    // The zone stored with a loaded trip is kept, so editing from another device never moves its UTC interval.
    var tripZoneId by remember { mutableStateOf<String?>(null) }
    var timeSaveJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // Typing a time passes through valid-looking values ("01:00" on the way to "11:00"); save once typing pauses.
    var cityQuery by remember { mutableStateOf("") }
    var cityOptions by remember { mutableStateOf(emptyList<PlaceDto>()) }
    val selectedCities = remember { mutableStateListOf<PlaceDto>() }
    // Cities that are only passed through; their country is not counted as visited.
    val transitCityIds = remember { mutableStateListOf<String>() }
    var showDistanceNote by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(strings.language.code) { statusMessage = null; errorMessage = null }
    var busy by remember { mutableStateOf(false) }
    var showDates by remember { mutableStateOf(false) }
    var activeDraftTripId by remember { mutableStateOf<String?>(null) }
    val autosaveMutex = remember { Mutex() }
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

    fun autosavePastTrip(
        citiesSnapshot: List<PlaceDto> = selectedCities.toList(),
        modeSnapshot: TravelMode = travelMode,
        fromSnapshot: String = startsOn.trim(),
        toSnapshot: String = endsOn.trim(),
        startTimeRaw: String = startTime,
        endTimeRaw: String = endTime,
        transitSnapshot: Set<String> = transitCityIds.toSet()
    ) {
        val startTimeSnapshot = normalizeClockTime(startTimeRaw)
        val endTimeSnapshot = normalizeClockTime(endTimeRaw)
        val dateRegex = Regex("""\d{4}-\d{2}-\d{2}""")
        val hasDates = fromSnapshot.isNotEmpty() || toSnapshot.isNotEmpty()
        if (hasDates && (!dateRegex.matches(fromSnapshot) || !dateRegex.matches(toSnapshot))) {
            return
        }
        // Hours are saved only as a complete pair on a dated trip; a half-typed time waits.
        val hasTimes = startTimeSnapshot.isNotEmpty() || endTimeSnapshot.isNotEmpty()
        if (hasTimes && (!hasDates || !isClockTime(startTimeSnapshot) || !isClockTime(endTimeSnapshot))) {
            return
        }
        scope.launch {
            autosaveMutex.withLock {
                val tripIdToUpdate = activeDraftTripId
                if (citiesSnapshot.isEmpty()) {
                    if (tripIdToUpdate != null) {
                        runCatching { api.delete(tripIdToUpdate) }
                            .onSuccess { activeDraftTripId = null; refresh() }
                    }
                    return@withLock
                }
                busy = true
                val request = HistoricalRoadTripRequestDto(
                    title = title.trim().takeIf { it.isNotEmpty() },
                    startsOn = fromSnapshot.takeIf { it.isNotEmpty() },
                    endsOn = toSnapshot.takeIf { it.isNotEmpty() },
                    startTime = startTimeSnapshot.takeIf { hasTimes },
                    endTime = endTimeSnapshot.takeIf { hasTimes },
                    timeZoneId = (tripZoneId ?: io.tripventory.shared.DeviceTimeZone.id()).takeIf { hasTimes },
                    cityStops = citiesSnapshot.map { HistoricalCityStopRequestDto(geoEntityId = it.geoEntityId, transit = it.geoEntityId in transitSnapshot) },
                    travelMode = modeSnapshot.name
                )
                val result = if (tripIdToUpdate == null) {
                    runCatching { api.createHistorical(request) }
                } else {
                    runCatching { api.updateHistorical(tripIdToUpdate, request) }
                }
                result.onSuccess { saved ->
                    activeDraftTripId = saved.id
                    errorMessage = null
                    statusMessage = strings.text(UiText.TRIP_SAVED)
                    refresh()
                }.onFailure {
                    errorMessage = strings.text(UiText.SAVE_TRIP_FAILED)
                }
                busy = false
            }
        }
    }

    fun saveTimesSoon() {
        timeSaveJob?.cancel()
        timeSaveJob = scope.launch {
            kotlinx.coroutines.delay(800)
            if (selectedCities.isNotEmpty()) autosavePastTrip()
        }
    }

    LaunchedEffect(api) { refresh() }

    SelectionContainer {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {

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
androidx.compose.foundation.text.selection.DisableSelection {                            DisableSelection {
                            TravelMode.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(localizedTravelMode(strings, option)) },
                                    onClick = { travelMode = option; travelModeMenuExpanded = false; if (selectedCities.isNotEmpty()) autosavePastTrip(modeSnapshot = option) }
                                )
                            }
                            }
                        }}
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
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(strings.text(UiText.TRAVEL_STATS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = { showDistanceNote = true }, modifier = Modifier.size(28.dp).testTag("road-trip-distance-info")) {
                            Icon(Icons.Filled.Info, contentDescription = strings.text(UiText.DISTANCE_INFO), modifier = Modifier.size(18.dp))
                        }
                    }
                    Text(strings.text(UiText.COUNTRY_DISTANCE, uniqueCountries, strings.decimal(totalKm, 0)), style = MaterialTheme.typography.headlineSmall)
                    Text(strings.text(UiText.CITY_TRIPS, uniqueCities, trips.size, measuredTrips), style = MaterialTheme.typography.bodySmall)
                }
            }

        Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Text(strings.text(UiText.ADD_PAST_TRIP), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!showDates) {
                        TextButton(
                            onClick = { showDates = true },
                            modifier = Modifier.testTag("road-trip-add-dates")
                        ) {
                            Icon(Icons.Filled.DateRange, contentDescription = null)
                            Text(" ${strings.text(UiText.ADD_DATES)}")
                        }
                    }
                    if (selectedCities.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                activeDraftTripId = null
                                title = ""
                                startsOn = ""
                                endsOn = ""
                                startTime = ""
                                endTime = ""
                                tripZoneId = null
                                showDates = false
                                cityQuery = ""
                                selectedCities.clear()
                                transitCityIds.clear()
                                statusMessage = null
                            },
                            modifier = Modifier.testTag("road-trip-new-trip")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text(" ${strings.text(UiText.NEW_TRIP)}")
                        }
                    }
                }
            }
            if (showDates) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DatePickerField(
                        value = startsOn,
                        onValueChange = {
                            startsOn = it
                            if (selectedCities.isNotEmpty()) autosavePastTrip(fromSnapshot = it)
                        },
                        label = strings.text(UiText.FROM_DATE),
                        modifier = Modifier.weight(1f).testTag("road-trip-start-date")
                    )
                    DatePickerField(
                        value = endsOn,
                        onValueChange = {
                            endsOn = it
                            if (selectedCities.isNotEmpty()) autosavePastTrip(toSnapshot = it)
                        },
                        label = strings.text(UiText.TO_DATE),
                        modifier = Modifier.weight(1f).testTag("road-trip-end-date")
                    )
                    IconButton(onClick = {
                        startsOn = ""
                        endsOn = ""
                        startTime = ""
                        endTime = ""
                        tripZoneId = null
                        showDates = false
                        if (selectedCities.isNotEmpty()) autosavePastTrip(fromSnapshot = "", toSnapshot = "", startTimeRaw = "", endTimeRaw = "")
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.COMMON_CANCEL))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = startTime,
                        onValueChange = {
                            startTime = it
                            saveTimesSoon()
                        },
                        label = { Text(strings.text(UiText.RT_BEGINS_AT)) },
                        isError = startTime.isNotBlank() && !isClockTime(normalizeClockTime(startTime)),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("road-trip-start-time")
                    )
                    OutlinedTextField(
                        value = endTime,
                        onValueChange = {
                            endTime = it
                            saveTimesSoon()
                        },
                        label = { Text(strings.text(UiText.RT_ENDS_AT)) },
                        isError = endTime.isNotBlank() && !isClockTime(normalizeClockTime(endTime)),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("road-trip-end-time")
                    )
                }
                Text(strings.text(UiText.RT_TIMES_HINT), style = MaterialTheme.typography.bodySmall)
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
                        autosavePastTrip()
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
                        FilterChip(
                            selected = place.geoEntityId in transitCityIds,
                            onClick = {
                                if (place.geoEntityId in transitCityIds) transitCityIds.remove(place.geoEntityId) else transitCityIds.add(place.geoEntityId)
                                autosavePastTrip()
                            },
                            label = { Text(strings.text(UiText.STOP_TRANSIT), style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.semantics { contentDescription = strings.text(UiText.STOP_TRANSIT_DESC, place.name) }
                        )
                        TextButton(onClick = {
                            if (index > 0) {
                                val previous = selectedCities[index - 1]
                                selectedCities[index - 1] = place
                                selectedCities[index] = previous
                                autosavePastTrip()
                            }
                        }, enabled = index > 0) { Text("↑", modifier = Modifier.semantics { contentDescription = strings.text(UiText.MOVE_STOP_UP) }) }
                        TextButton(onClick = {
                            if (index < selectedCities.lastIndex) {
                                val next = selectedCities[index + 1]
                                selectedCities[index + 1] = place
                                selectedCities[index] = next
                                autosavePastTrip()
                            }
                        }, enabled = index < selectedCities.lastIndex) { Text("↓", modifier = Modifier.semantics { contentDescription = strings.text(UiText.MOVE_STOP_DOWN) }) }
                        IconButton(onClick = {
                            selectedCities.removeAt(index)
                            autosavePastTrip()
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = strings.text(UiText.REMOVE))
                        }
                    }
                    }
                }
            }

            statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }

    }

    if (showDistanceNote) {
        androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
            onDismissRequest = { showDistanceNote = false },
            confirmButton = { TextButton(onClick = { showDistanceNote = false }) { Text(strings.text(UiText.COMMON_OK)) } },
            text = { Text(strings.text(UiText.DISTANCE_NOTE), style = MaterialTheme.typography.bodyMedium) }
        ) }
    }

    if (trips.isNotEmpty()) {
        Text(strings.text(UiText.MY_TRIPS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        trips.forEach { trip ->
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        Text(trip.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Row {
                            if (trip.captureMode != "GPS_RECORDING") {
                                IconButton(
                                    onClick = {
                                        activeDraftTripId = trip.id
                                        title = trip.title
                                        travelMode = TravelMode.fromApi(trip.travelMode)
                                        startsOn = trip.startsOn.orEmpty()
                                        endsOn = trip.endsOn.orEmpty()
                                        startTime = trip.startTime?.take(5).orEmpty()
                                        endTime = trip.endTime?.take(5).orEmpty()
                                        tripZoneId = trip.timeZoneId
                                        showDates = trip.startsOn != null || trip.endsOn != null
                                        selectedCities.clear()
                                        transitCityIds.clear()
                                        transitCityIds.addAll(trip.cityStops.filter { it.transit }.map { it.geoEntityId })
                                        selectedCities.addAll(
                                            trip.cityStops.map { stop ->
                                                PlaceDto(
                                                    geoEntityId = stop.geoEntityId,
                                                    name = stop.cityName,
                                                    entityType = "CITY",
                                                    lifecycleStatus = "ACTIVE",
                                                    countryName = stop.countryNames.firstOrNull()
                                                )
                                            }
                                        )
                                        statusMessage = null
                                        errorMessage = null
                                    }
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = strings.text(UiText.EDIT))
                                }
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        runCatching { api.delete(trip.id) }
                                            .onSuccess {
                                                if (activeRecordingId == trip.id) { locationRecorder?.stop(); activeRecordingId = null }
                                                if (activeDraftTripId == trip.id) {
                                                    activeDraftTripId = null
                                                    selectedCities.clear()
                                                    transitCityIds.clear()
                                                    startsOn = ""
                                                    endsOn = ""
                                                    startTime = ""
                                                    endTime = ""
                                                    tripZoneId = null
                                                    showDates = false
                                                }
                                                refresh()
                                            }
                                            .onFailure { errorMessage = strings.text(UiText.DELETE_TRIP_FAILED) }
                                    }
                                }
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = strings.text(UiText.DELETE_TRIP))
                            }
                        }
                    }
                    val datePart = if (trip.startsOn != null && trip.endsOn != null) {
                        " · ${strings.date(trip.startsOn!!)} – ${strings.date(trip.endsOn!!)}"
                    } else ""
                    val detail = when (trip.captureMode) {
                        "GPS_RECORDING" -> "${localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode))} · ${strings.text(UiText.GPS_POINTS_SAVED, trip.trackPointCount)}"
                        else -> "${localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode))} · ${trip.cityStops.joinToString(" → ") { stop -> stop.cityName + (stop.countryNames.firstOrNull()?.let { " ($it)" } ?: "") }}$datePart"
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall)
                    if (trip.countriesVisited.isNotEmpty()) Text(strings.text(UiText.COUNTRIES, trip.countriesVisited.joinToString()), style = MaterialTheme.typography.bodySmall)
                    trip.distanceKm?.let { km ->
                        Text("${strings.decimal(km)} km · ${localizedTripDistance(strings, trip.captureMode)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        }
        }
    }
}

private val clockTimeRegex = Regex("""([01]\d|2[0-3]):[0-5]\d""")

internal fun isClockTime(value: String): Boolean = clockTimeRegex.matches(value)

/** "9:30" and " 09:30 " become "09:30"; anything else is returned trimmed and stays invalid. */
internal fun normalizeClockTime(value: String): String {
    val trimmed = value.trim()
    return if (Regex("""\d:[0-5]\d""").matches(trimmed)) "0$trimmed" else trimmed
}

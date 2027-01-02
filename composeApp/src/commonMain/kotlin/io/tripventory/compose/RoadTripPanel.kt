package io.tripventory.compose

import io.tripventory.compose.explore.ManualCityEquivalent
import io.tripventory.compose.explore.resolveManualCityEquivalent
import io.tripventory.compose.story.CityEquivalentBanner
import io.tripventory.compose.story.UiTextStory
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.async
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.QueuedPastTrip
import io.tripventory.shared.offline.QueuedPastTrips
import io.tripventory.shared.offline.OfflineTripDraft
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** The server id of the trip an editing session writes to; null until its first save creates it. */
internal data class RoadTripDraftStop(
    val key: Long,
    val place: PlaceDto,
    val transit: Boolean = false,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val note: String? = null,
    val visitTargetId: String? = null,
    val equivalent: ManualCityEquivalent = ManualCityEquivalent.None,
    val defaultEquivalent: Boolean = false,
) {
    val ready: Boolean get() = transit || !defaultEquivalent ||
        equivalent is ManualCityEquivalent.None || equivalent is ManualCityEquivalent.Mapped

    fun selectedTarget(tripStartsOn: String?): String {
        if (transit) return place.geoEntityId
        val mapping = (equivalent as? ManualCityEquivalent.Mapped)?.equivalent
        val year = (arrivalOn ?: departureOn ?: tripStartsOn)?.take(4)?.toIntOrNull()
        val fromYear = mapping?.historicalFromYear
        if (mapping != null && year != null && fromYear != null && year < fromYear &&
            (defaultEquivalent || visitTargetId == mapping.attractionGeoEntityId)) return place.geoEntityId
        return if (defaultEquivalent) mapping?.attractionGeoEntityId ?: place.geoEntityId
        else visitTargetId ?: place.geoEntityId
    }
    fun request(persistedId: String?, tripStartsOn: String?): HistoricalCityStopRequestDto =
        HistoricalCityStopRequestDto(place.geoEntityId, arrivalOn, departureOn, note, transit,
            persistedId, selectedTarget(tripStartsOn))
}

private class DraftRef(outbox: OfflineOutbox, id: String? = null) {
    private var nextKey = 0L
    val stopIds = mutableMapOf<Long, String>()
    var notes: String? = null
    var zoneId: String? = null
    fun newKey(): Long = nextKey++

    var tripId by mutableStateOf(id)
    var rowVersion: Long? = null
    /** Mutation id of this form's offline copy, reused so autosave replaces it instead of queueing a second trip. */
    var offline = OfflineTripDraft(outbox)
    var queuedId by mutableStateOf<String?>(null)
}

internal fun roadTripTravelStatsSummary(
    uniqueCountries: Int,
    totalKm: Double?,
    strings: UiStrings,
    partial: Boolean = false
): String = when {
    totalKm == null -> strings.text(UiTextWorld.COUNTRY_DISTANCE_UNKNOWN, uniqueCountries)
    partial -> strings.text(UiTextWorld.COUNTRY_DISTANCE_PARTIAL, uniqueCountries, strings.decimal(totalKm, 0))
    else -> strings.text(UiTextWorld.COUNTRY_DISTANCE, uniqueCountries, strings.decimal(totalKm, 0))
}

/** How long a deleted trip can be brought back before the delete is sent to the server. */
internal const val DELETE_UNDO_WINDOW_MS = 6_000L

private val isoDateRegex = Regex("""\d{4}-\d{2}-\d{2}""")

/**
 * True when a draft can be sent. Dates and hours are all optional and independent (a start date alone, an end hour alone...), but
 * each one that is filled in must be complete, an hour needs its own date, and the start date may not follow the end date.
 * Half-typed values wait instead of being saved.
 */
internal fun isDraftSavable(from: String, to: String, startTime: String, endTime: String): Boolean {
    if (from.isNotEmpty() && !isoDateRegex.matches(from)) return false
    if (to.isNotEmpty() && !isoDateRegex.matches(to)) return false
    if (from.isNotEmpty() && to.isNotEmpty() && from > to) return false
    if (startTime.isNotEmpty() && (from.isEmpty() || !isClockTime(startTime))) return false
    if (endTime.isNotEmpty() && (to.isEmpty() || !isClockTime(endTime))) return false
    return true
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, DelicateCoroutinesApi::class)
@Composable
fun RoadTripPanel(
    api: RoadTripApi,
    travelDataApi: TravelDataApi,
    locationRecorder: DeviceLocationRecorder?,
    offlineOutbox: OfflineOutbox,
    languageTag: String = "en",
    accountNamespace: String = "local",
    onOpenTrip: (String) -> Unit = {},
    editTripId: String? = null,
    onEditHandled: () -> Unit = {},
    prefillStops: List<PlaceDto>? = null,
    onPrefillHandled: () -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    airportCatalogue: AirportOfflineCatalogue? = null,
    airportDirectory: AirportDirectoryApi? = null,
    quickCapture: Boolean = false,
    onQuickCaptureHandled: () -> Unit = {},
    toolbar: @Composable (@Composable () -> Unit) -> Unit = { it() },
    flushOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    val tripsKey = OfflineReadCache.KEY_ROAD_TRIPS
    val tripsFrame = privateHistoryFrame(readCache, listOf(tripsKey))
    var trips by remember(accountNamespace, readCache, tripsFrame.key) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty())
    }
    // Server list load outcome: a failure is never shown as an empty list (TV-403).
    var tripsLoaded by remember(accountNamespace, readCache, tripsFrame.key) { mutableStateOf(tripsFrame.denied) }
    var tripsLoadError by remember(accountNamespace, readCache, tripsFrame.key) { mutableStateOf<UserFacingError?>(
        if (tripsFrame.denied) userFacingError(ApiCallException(403, ""), strings.text(UiText.LOAD_TRIPS_FAILED)) else null) }
    // The past-trip form and the GPS recording each have their own transport mode, so both can be used at the same time.
    var title by remember { mutableStateOf("") }
    var travelMode by remember { mutableStateOf(TravelMode.CAR) }
    var recordMode by remember { mutableStateOf(TravelMode.CAR) }
    var tripSort by remember { mutableStateOf(TripSort.ADDED) }
    var startsOn by remember { mutableStateOf("") }
    var endsOn by remember { mutableStateOf("") }
    var startTime by remember { mutableStateOf("") }
    var endTime by remember { mutableStateOf("") }
    // The zone stored with a loaded trip is kept, so editing from another device never moves its UTC interval.
    var queuedTrips by remember(accountNamespace) { mutableStateOf(emptyList<QueuedPastTrip>()) }
    var timeSaveJob by remember { mutableStateOf<Job?>(null) }
    var cityQuery by remember { mutableStateOf("") }
    var cityOptions by remember { mutableStateOf(emptyList<PlaceDto>()) }
    val selectedCities = remember(accountNamespace) { mutableStateListOf<RoadTripDraftStop>() }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    // Server refusal shown with its support code (TV-281); only used while errorMessage is still that message.
    var serverError by remember { mutableStateOf<UserFacingError?>(null) }
    LaunchedEffect(strings.language.code) { statusMessage = null; errorMessage = null }
    var busy by remember { mutableStateOf(false) }
    // One DraftRef per editing session: a save that is still queued when the user opens another trip keeps writing to its own draft.
    var draft by remember(accountNamespace) { mutableStateOf(DraftRef(offlineOutbox)) }
    val autosaveMutex = remember(offlineOutbox) { Mutex() }
    DisposableEffect(draft) {
        val leaving = draft
        onDispose {
            // Wait for earlier autosaves when switching forms. Cancellation on navigation
            // also releases the last persisted copy for background sync.
            scope.launch { autosaveMutex.withLock { } }.invokeOnCompletion { leaving.offline.close() }
        }
    }
    var activeRecordingId by remember { mutableStateOf<String?>(null) }
    var sampleSequence by remember { mutableStateOf(0L) }
    var citySearchJob by remember { mutableStateOf<Job?>(null) }
    val sampleMutex = remember { Mutex() }
    val offlineJson = remember { Json { ignoreUnknownKeys = true; explicitNulls = false } }
    // A delete is only sent once its undo window has passed; until then the card is replaced by an Undo row.
    val pendingDeletes = remember { mutableStateListOf<String>() }
    val deleteJobs = remember { mutableMapOf<String, Job>() }
    val editorPosition = remember { BringIntoViewRequester() }
    val modePosition = remember { BringIntoViewRequester() }
    var editorExpanded by remember(accountNamespace) { mutableStateOf(false) }
    var quickModeRequired by remember { mutableStateOf(false) }
    var quickCityFocus by remember { mutableStateOf(false) }
    var modeMenuPresent by remember { mutableStateOf(false) }
    var quickFinishRequired by remember { mutableStateOf(false) }
    var editRequests by remember { mutableStateOf(0) }
    LaunchedEffect(editRequests) { if (editRequests > 0) editorPosition.bringIntoView() }

    // If the authenticated app surface is removed (for example on sign-out/account switch),
    // stop native GPS collection. Pending samples remain in the old account's outbox.
    DisposableEffect(locationRecorder) {
        onDispose { locationRecorder?.stop() }
    }
    // Leaving the screen accepts every delete that is still inside its undo window.
    val latestApi by rememberUpdatedState(api)
    DisposableEffect(Unit) {
        onDispose {
            val sender = latestApi
            pendingDeletes.toList().forEach { id ->
                deleteJobs.remove(id)?.cancel()
                GlobalScope.launch { bestEffort { sender.delete(id) } }
            }
        }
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
        statusMessage = strings.text(UiTextWorld.GPS_SAMPLE_QUEUED)
    }

    suspend fun refresh() {
        queuedTrips = QueuedPastTrips.list(offlineOutbox.pending())
        if (OfflineMode.disconnected.value) {
            tripsLoaded = true
            if (trips.isEmpty()) tripsLoadError = UserFacingError(strings.text(UiText.LOAD_TRIPS_FAILED))
            return
        }
        val stamp = readCache.privateReadRevocations.value
        val generation = readCache.beginPrivateRead(tripsKey)
        fun current() = readCache.currentPrivateRead(tripsKey, generation) &&
            stamp.currentFor(readCache.privateReadRevocations.value, tripsKey)
        cancellableRunCatching { api.list() }
            .onSuccess { loaded ->
                if (!current() || !readCache.grantRoadTrips(generation, loaded) || !current()) return@onSuccess
                trips = loaded; tripsLoaded = true; tripsLoadError = null
                val active = loaded.firstOrNull { it.captureMode == "GPS_RECORDING" && it.status == "RECORDING" }
                activeRecordingId = active?.id
                active?.let { recordMode = TravelMode.fromApi(it.travelMode) }
                val queuedLastSequence = active?.let { queuedLastSequence(it.id) }
                val serverLastSequence = active?.lastSequenceNo ?: -1L
                sampleSequence = maxOf(serverLastSequence, queuedLastSequence ?: -1L) + 1L
            }
            .onFailure {
                if (!current()) return@onFailure
                if (isAuthoritativeDenial(it)) {
                    trips = emptyList()
                    readCache.resolvePrivateRead(tripsKey, generation, false, listOf(tripsKey))
                }
                tripsLoaded = true
                if (trips.isEmpty()) tripsLoadError = userFacingError(it, strings.text(UiText.LOAD_TRIPS_FAILED))
            }
    }

    fun searchStops(query: String) {
        citySearchJob?.cancel()
        cityOptions = emptyList()
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        citySearchJob = scope.launch {
            delay(220)
            val searches = listOf("CITY", "ATTRACTION").map { type ->
                async {
                    // Offline answers come straight from the saved copy instead of waiting for requests to fail.
                    val online = if (OfflineMode.disconnected.value) null else cancellableRunCatching {
                        if (type == "CITY") api.searchCities(trimmed) else travelDataApi.searchPlaces(trimmed, type)
                    }.getOrNull()
                    online ?: placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed, type, language = strings.language.code)
                }
            }
            val directory = airportDirectory.takeUnless { OfflineMode.disconnected.value }
            val airports = searchTripAirports(trimmed, directory, airportCatalogue)
            val groups = searches.map { it.await() }
            if (cityQuery.trim() != trimmed) return@launch
            val matches = tripPlaceMatches(trimmed, groups.filterNotNull(), airports)
            cityOptions = matches
            if (groups.all { it == null } && matches.isEmpty()) errorMessage = strings.text(UiTextWorld.CITY_SEARCH_FAILED)
        }
    }

    fun beginDeviceCapture(tripId: String, newlyCreated: Boolean = false) {
        val source = locationRecorder
        if (source == null) {
            errorMessage = strings.text(UiTextWorld.GPS_UNAVAILABLE_WEB)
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
                                errorMessage = strings.text(UiTextWorld.GPS_CONFLICT)
                                source.stop()
                            } else if (hasQueuedPoints(tripId)) {
                                errorMessage = null
                                statusMessage = strings.text(UiTextWorld.GPS_QUEUE_WAITING)
                            } else {
                                errorMessage = null
                                statusMessage = strings.text(UiTextWorld.GPS_TRACK_SAVED)
                            }
                        }.onFailure {
                            errorMessage = if (persistedLocally) {
                                strings.text(UiTextWorld.GPS_SYNC_FAILED, strings.text(UiText.GENERIC_ERROR))
                            } else {
                                strings.text(UiTextWorld.GPS_STORE_FAILED, strings.text(UiText.GENERIC_ERROR))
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

    val focus = androidx.compose.ui.platform.LocalFocusManager.current

    fun resetEditor() {
        focus.clearFocus(force = true)
        editorExpanded = false
        quickModeRequired = false
        quickCityFocus = false
        quickFinishRequired = false
        timeSaveJob?.cancel()
        draft = DraftRef(offlineOutbox)
        title = ""
        startsOn = ""
        endsOn = ""
        startTime = ""
        endTime = ""
        cityQuery = ""
        cityOptions = emptyList()
        selectedCities.clear()
    }

    /** Saves the draft (create or update) under the autosave lock. Returns false when the server refused it. */
    suspend fun persistDraft(
        cities: List<RoadTripDraftStop>, mode: TravelMode, from: String, to: String, startRaw: String, endRaw: String,
        name: String, ref: DraftRef
    ): Boolean = autosaveMutex.withLock {
        val tripIdToUpdate = ref.tripId
        if (cities.isEmpty()) {
            if (tripIdToUpdate != null) {
                if (cancellableRunCatching { api.delete(tripIdToUpdate) }.isFailure) {
                    errorMessage = strings.text(UiText.DELETE_TRIP_FAILED)
                    return@withLock false
                }
                ref.tripId = null
                ref.rowVersion = null
            }
            ref.queuedId?.let { id ->
                if (cancellableRunCatching { offlineOutbox.discard(id) }.isFailure) {
                    errorMessage = strings.text(UiText.SAVE_TRIP_FAILED)
                    return@withLock false
                }
                ref.queuedId = null
                queuedTrips = QueuedPastTrips.list(offlineOutbox.pending())
            }
            ref.offline.close()
            ref.offline = OfflineTripDraft(offlineOutbox)
            if (tripIdToUpdate != null) refresh()
            return@withLock true
        }
        if (cities.any { !it.ready }) return@withLock false
        val hasTimes = startRaw.isNotEmpty() || endRaw.isNotEmpty()
        busy = true
        val request = HistoricalRoadTripRequestDto(
            title = name.trim().takeIf { it.isNotEmpty() },
            startsOn = from.takeIf { it.isNotEmpty() },
            endsOn = to.takeIf { it.isNotEmpty() },
            startTime = startRaw.takeIf { it.isNotEmpty() },
            endTime = endRaw.takeIf { it.isNotEmpty() },
            timeZoneId = (ref.zoneId ?: io.tripventory.shared.DeviceTimeZone.id()).takeIf { hasTimes },
            cityStops = cities.map { it.request(ref.stopIds[it.key], from.takeIf(String::isNotEmpty)) },
            notes = ref.notes,
            expectedRowVersion = ref.rowVersion,
            creationId = ref.offline.id.takeIf { tripIdToUpdate == null },
            travelMode = mode.name
        )
        // Once queued, keep the same operation until the editor closes, even if the
        // network comes back between autosaves. Never race replay with a direct POST.
        val result = if (ref.queuedId != null) null else cancellableRunCatching {
            if (tripIdToUpdate == null) api.createHistorical(request) else api.updateHistorical(tripIdToUpdate, request)
        }
        busy = false
        if (result == null || result.exceptionOrNull()?.let(::isRetryableForOffline) == true) {
            val queued = cancellableRunCatching {
                ref.offline.save(QueuedPastTrips.fromRequest(tripIdToUpdate, request), Clock.System.now().toEpochMilliseconds())
            }
            if (queued.isFailure) {
                serverError = null
                errorMessage = strings.text(UiText.SAVE_TRIP_FAILED)
                return@withLock false
            }
            ref.queuedId = queued.getOrThrow()
            queuedTrips = QueuedPastTrips.list(offlineOutbox.pending())
            errorMessage = null
            statusMessage = strings.text(UiTextWorld.ROAD_SAVED_OFFLINE)
            return@withLock true
        }
        result.onSuccess { saved ->
            ref.tripId = saved.id
            ref.rowVersion = saved.rowVersion
            // Bind returned IDs to the immutable request snapshot, not the live edited list.
            val returned = saved.cityStops.sortedBy { it.ordinal }
            if (returned.size == cities.size && returned.zip(cities).all { (stop, sent) -> stop.geoEntityId == sent.place.geoEntityId }) {
                ref.stopIds.clear()
                returned.zip(cities).forEach { (stop, sent) -> ref.stopIds[sent.key] = stop.id }
            }
            errorMessage = null
            statusMessage = strings.text(UiTextWorld.TRIP_SAVED)
            refresh()
        }.onFailure { error ->
            // The server explains refusals (an overlap, a time that does not exist); show that instead of a bare failure.
            val saveFailed = strings.text(UiText.SAVE_TRIP_FAILED)
            val shown = userFacingError(error, saveFailed).let { if (it.message == saveFailed) it else it.copy(message = "$saveFailed: ${it.message}") }
            serverError = shown
            errorMessage = shown.message
        }
        result.isSuccess
    }

    fun autosavePastTrip(
        citiesSnapshot: List<RoadTripDraftStop> = selectedCities.toList(),
        modeSnapshot: TravelMode = travelMode,
        fromSnapshot: String = startsOn.trim(),
        toSnapshot: String = endsOn.trim(),
        startTimeRaw: String = startTime,
        endTimeRaw: String = endTime,
        nameSnapshot: String = title
    ) {
        val startTimeSnapshot = normalizeClockTime(startTimeRaw)
        val endTimeSnapshot = normalizeClockTime(endTimeRaw)
        if (citiesSnapshot.any { !it.ready } || !isDraftSavable(fromSnapshot, toSnapshot, startTimeSnapshot, endTimeSnapshot)) return
        val ref = draft
        scope.launch { persistDraft(citiesSnapshot, modeSnapshot, fromSnapshot, toSnapshot, startTimeSnapshot, endTimeSnapshot, nameSnapshot, ref) }
    }

    fun resolveStop(ref: DraftRef, stop: RoadTripDraftStop, autosave: Boolean) {
        scope.launch {
            val result = resolveManualCityEquivalent(travelDataApi, stop.place.geoEntityId, stop.place.entityType)
            if (draft !== ref) return@launch
            val index = selectedCities.indexOfFirst { it.key == stop.key }
            if (index < 0) return@launch
            val latest = selectedCities[index]
            selectedCities[index] = latest.copy(equivalent = result)
            if (autosave && latest.defaultEquivalent && selectedCities.all { it.ready }) autosavePastTrip()
        }
    }

    fun addDraftStop(place: PlaceDto, autosave: Boolean) {
        val stop = RoadTripDraftStop(draft.newKey(), place, equivalent = ManualCityEquivalent.Loading, defaultEquivalent = true)
        selectedCities += stop
        resolveStop(draft, stop, autosave)
    }

    fun saveSoon() {
        timeSaveJob?.cancel()
        // Typing a time or a name passes through valid-looking values ("01:00" on the way to "11:00"); save once typing pauses.
        timeSaveJob = scope.launch {
            delay(800)
            if (selectedCities.isNotEmpty()) autosavePastTrip()
        }
    }

    /** Done: save whatever is in the form, then close the editor so the trip sits with the saved ones below. */
    fun finishEditing() {
        timeSaveJob?.cancel()
        val cities = selectedCities.toList()
        val from = startsOn.trim()
        val to = endsOn.trim()
        val startRaw = normalizeClockTime(startTime)
        val endRaw = normalizeClockTime(endTime)
        if (cities.isEmpty()) {
            val ref = draft
            scope.launch {
                if (persistDraft(cities, travelMode, from, to, startRaw, endRaw, title, ref) && draft === ref) resetEditor()
            }
            return
        }
        if (cities.any { !it.ready } || !isDraftSavable(from, to, startRaw, endRaw)) {
            serverError = null // a local refusal: no support code from an earlier request
            errorMessage = strings.text(UiText.SAVE_TRIP_FAILED)
            return
        }
        val mode = travelMode
        val name = title
        val ref = draft
        scope.launch {
            if (persistDraft(cities, mode, from, to, startRaw, endRaw, name, ref)) {
                if (draft === ref) resetEditor()
                statusMessage = strings.text(if (ref.queuedId != null) UiTextWorld.ROAD_SAVED_OFFLINE else UiTextWorld.TRIP_SAVED)
            }
        }
    }

    fun startEditing(trip: RoadTripDto) {
        editorExpanded = true
        quickModeRequired = false
        quickCityFocus = false
        quickFinishRequired = false
        // Anything typed a moment ago is still waiting for its debounce; send it to the draft being left.
        if (selectedCities.isNotEmpty() && timeSaveJob?.isActive == true) autosavePastTrip()
        timeSaveJob?.cancel()
        draft = DraftRef(offlineOutbox, trip.id).also { it.rowVersion = trip.rowVersion; it.notes = trip.notes; it.zoneId = trip.timeZoneId }
        title = if (trip.customTitle) trip.title else ""
        travelMode = TravelMode.fromApi(trip.travelMode)
        startsOn = trip.startsOn.orEmpty()
        endsOn = trip.endsOn.orEmpty()
        startTime = trip.startTime?.take(5).orEmpty()
        endTime = trip.endTime?.take(5).orEmpty()
        cityQuery = ""
        cityOptions = emptyList()
        selectedCities.clear()
        selectedCities.addAll(trip.cityStops.map { stop ->
            val key = draft.newKey()
            draft.stopIds[key] = stop.id
            RoadTripDraftStop(
                key, PlaceDto(
                    geoEntityId = stop.geoEntityId, name = stop.cityName, entityType = stop.entityType,
                    lifecycleStatus = "ACTIVE", latitude = stop.latitude, longitude = stop.longitude, countryName = stop.countryNames.firstOrNull()
                ), stop.transit, stop.arrivalOn, stop.departureOn, stop.note, stop.visitTargetId, ManualCityEquivalent.Loading
            )
        })
        selectedCities.toList().forEach { resolveStop(draft, it, false) }
        statusMessage = null
        errorMessage = null
        editRequests++
    }

    suspend fun commitDelete(tripId: String) {
        runCatching { api.delete(tripId) }
            .onSuccess {
                if (activeRecordingId == tripId) { locationRecorder?.stop(); activeRecordingId = null }
                pendingDeletes.remove(tripId)
                deleteJobs.remove(tripId)
                refresh()
            }
            .onFailure {
                pendingDeletes.remove(tripId)
                deleteJobs.remove(tripId)
                errorMessage = strings.text(UiText.DELETE_TRIP_FAILED)
            }
    }

    fun requestDelete(trip: RoadTripDto) {
        if (draft.tripId == trip.id) resetEditor()
        pendingDeletes.add(trip.id)
        deleteJobs[trip.id] = scope.launch {
            delay(DELETE_UNDO_WINDOW_MS)
            commitDelete(trip.id)
        }
    }

    fun undoDelete(tripId: String) {
        deleteJobs.remove(tripId)?.cancel()
        pendingDeletes.remove(tripId)
    }

    LaunchedEffect(api) { refresh() }
    // The background sync may finish or reject queued trips while this screen is open.
    LaunchedEffect(queuedTrips.isNotEmpty()) {
        while (queuedTrips.isNotEmpty()) {
            delay(4000)
            val before = queuedTrips.size
            queuedTrips = QueuedPastTrips.list(offlineOutbox.pending())
            if (queuedTrips.size < before) refresh()
        }
    }
    // A Discovery prompt hands over stops for a new trip (TV-289): the form starts empty, with them as its stops. Nothing is saved until the user does.
    LaunchedEffect(prefillStops) {
        val stops = prefillStops ?: return@LaunchedEffect
        resetEditor()
        statusMessage = null
        errorMessage = null
        serverError = null
        editorExpanded = true
        stops.forEach { addDraftStop(it, false) }
        editRequests++
        onPrefillHandled()
    }
    // "Edit" on a trip's page opens that trip in the editor here.
    LaunchedEffect(editTripId, trips) {
        val wanted = editTripId ?: return@LaunchedEffect
        val pending = QueuedPastTrips.list(offlineOutbox.pending()).firstOrNull { it.trip.tripId == wanted }
        if (pending != null) {
            statusMessage = strings.text(if (pending.state == MutationState.CONFLICT) UiTextWorld.ROAD_QUEUED_CONFLICT else UiTextWorld.ROAD_QUEUED_WAITING)
            onEditHandled()
            return@LaunchedEffect
        }
        trips.firstOrNull { it.id == wanted }?.let { startEditing(it); onEditHandled() }
    }

    // Trips the user just deleted no longer count, even while they can still be brought back.
    val liveTrips = trips.filter { it.id !in pendingDeletes }

    val compactEditor = compactTripLayout()
    val editorGap = 8.dp
    SelectionContainer {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactEditor) 12.dp else 16.dp)) {

        val emptyEditor = selectedCities.isEmpty() && draft.tripId == null && draft.queuedId == null &&
            cityQuery.isEmpty() && startsOn.isEmpty() && endsOn.isEmpty() && title.isEmpty()
        val canCollapse = (compactEditor || liveTrips.isNotEmpty()) && emptyEditor && !quickCapture && !quickModeRequired && !quickCityFocus
        val collapsed = canCollapse && !editorExpanded
        toolbar {
            if (collapsed) {
                TripPrimaryAction(strings.text(UiTextWorld.ROAD_ADD_SHORT), Icons.Filled.Add,
                    Modifier.bringIntoViewRequester(editorPosition).testTag("road-trip-editor")
                        .semantics { contentDescription = strings.text(UiText.ADD_PAST_TRIP) }) {
                    focus.clearFocus(force = true)
                    editorExpanded = true
                }
            }
        }
        var recordExpanded by remember(accountNamespace) { mutableStateOf(false) }
        if (locationRecorder != null && activeRecordingId == null && !recordExpanded) {
            OutlinedButton(onClick = { focus.clearFocus(force = true); recordExpanded = true }, modifier = Modifier.testTag("road-trip-show-record")) {
                Icon(TripventoryIcons.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(strings.text(UiText.RECORD_CURRENT), Modifier.padding(start = 8.dp))
            }
        } else if (locationRecorder != null) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.fillMaxWidth().testTag("road-trip-record-card")
            ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(
                            if (activeRecordingId != null) TripventoryIcons.FiberManualRecord else TripventoryIcons.MyLocation, contentDescription = null,
                            tint = if (activeRecordingId != null) Color(0xFFFFB4AB) else MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(strings.text(UiText.RECORD_CURRENT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (activeRecordingId == null) IconButton(enabled = !busy, onClick = { focus.clearFocus(force = true); recordExpanded = false }) {
                        Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.DISMISS))
                    }
                }
                if (activeRecordingId != null) {
                    Text(strings.text(UiTextWorld.RECORDING_MODE, localizedTravelMode(strings, recordMode)), style = MaterialTheme.typography.bodySmall)
                    Text(strings.text(UiTextWorld.RECORDING_ACTIVE, trips.firstOrNull { it.id == activeRecordingId }?.trackPointCount ?: sampleSequence), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(
                        onClick = { beginDeviceCapture(activeRecordingId!!) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("road-trip-resume-record-button")
                    ) { Text(strings.text(UiText.RESUME_GPS)) }
                    Button(
                        onClick = {
                            busy = true
                            locationRecorder.stop()
                            scope.launch {
                                val tripId = activeRecordingId!!
                                runCatching {
                                    flushOfflineQueue()
                                    if (hasQueuedPoints(tripId)) error(strings.text(UiTextWorld.GPS_QUEUE_WAITING))
                                    api.stopRecording(tripId)
                                }.onSuccess {
                                    statusMessage = strings.text(UiTextWorld.GPS_TRACK_SAVED)
                                    activeRecordingId = null
                                    refresh()
                                }.onFailure { errorMessage = strings.text(UiTextWorld.STOP_RECORDING_FAILED) }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("road-trip-stop-record-button")
                    ) { Text(strings.text(UiTextWorld.STOP_SAVE)) }
                } else {
                    TravelModeSelector(recordMode, strings, enabled = !busy, tagPrefix = "road-trip-record-mode", tonal = true, onSelect = { recordMode = it })
                    Button(
                        onClick = {
                            busy = true
                            scope.launch {
                                runCatching { api.startRecording(StartRoadTripRecordingRequestDto(travelMode = recordMode.name)) }
                                    .onSuccess { trip ->
                                        activeRecordingId = trip.id
                                        statusMessage = strings.text(UiTextWorld.RECORDING_STARTED)
                                        // Refresh accounts for any earlier local samples before the recorder
                                        // can emit the first new sequence number.
                                        refresh()
                                        beginDeviceCapture(trip.id, newlyCreated = true)
                                    }
                                    .onFailure { errorMessage = strings.text(UiText.START_RECORDING_FAILED) }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("road-trip-record-button")
                    ) {
                        Icon(TripventoryIcons.FiberManualRecord, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("  ${strings.text(UiText.RECORD_GPS)}")
                    }
                }
            }
        }
        }

        // 2. Add a trip that already happened. Works while a recording is running.
        val editorModifier = Modifier.fillMaxWidth().bringIntoViewRequester(editorPosition).testTag("road-trip-editor")
        if (collapsed) {
            if (liveTrips.isNotEmpty()) TripStats(liveTrips, strings, Modifier.fillMaxWidth())
        } else Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            modifier = editorModifier
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = if (compactEditor) 12.dp else 16.dp,
                vertical = if (compactEditor) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.text(if (compactEditor) UiTextWorld.ROAD_ADD_SHORT else UiText.ADD_PAST_TRIP), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (canCollapse) {
                        IconButton(onClick = { focus.clearFocus(force = true); editorExpanded = false }, modifier = Modifier.testTag("road-trip-collapse")) {
                            Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.DISMISS))
                        }
                    }
                }
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val split = maxWidth >= 820.dp && LocalDensity.current.fontScale <= 1.2f
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalArrangement = Arrangement.spacedBy(editorGap)) {
                        Column(Modifier.fillMaxWidth(if (split) 0.39f else 1f), verticalArrangement = Arrangement.spacedBy(editorGap)) {
                            TravelModeSelector(
                                travelMode, strings, enabled = true, tagPrefix = "trip-mode", tonal = true,
                                selectionRequired = quickModeRequired,
                                onMenuPresenceChanged = { modeMenuPresent = it },
                                modifier = Modifier.bringIntoViewRequester(modePosition),
                                onSelect = {
                                    editorExpanded = true
                                    travelMode = it
                                    if (quickModeRequired) { quickModeRequired = false; quickCityFocus = true }
                                    if (selectedCities.isNotEmpty()) autosavePastTrip(modeSnapshot = it)
                                }
                            )
                            // Dates and hours are optional extras: one step date field (first day, optional last day), and the hours only once there is a dated trip.
                            Row(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.runtime.key(draft) {
                                    StepDateRangeField(
                                        from = startsOn, to = endsOn, label = strings.text(UiTextWorld.ROAD_DATES_OPTIONAL), tag = "road-trip-dates",
                                        onOpen = { editorExpanded = true },
                                        modifier = Modifier.weight(1f),
                                        onChange = { from, to ->
                                            startsOn = from; endsOn = to
                                            if (selectedCities.isNotEmpty()) autosavePastTrip(fromSnapshot = from, toSnapshot = to)
                                        }
                                    )
                                }
                                if (startsOn.isNotEmpty() || endsOn.isNotEmpty()) {
                                    IconButton(onClick = {
                                        startsOn = ""; endsOn = ""; startTime = ""; endTime = ""; draft.zoneId = null
                                        if (selectedCities.isNotEmpty()) autosavePastTrip(fromSnapshot = "", toSnapshot = "", startTimeRaw = "", endTimeRaw = "")
                                    }, modifier = Modifier.size(48.dp).testTag("road-trip-clear-dates")) {
                                        Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.COMMON_CANCEL), modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (startsOn.isNotEmpty() || endsOn.isNotEmpty()) {
                                TripTimeOptions(strings, startTime.isNotBlank() || endTime.isNotBlank()) {
                                    // Each hour belongs to its own date; either one can be left out.
                                    if (startsOn.isNotEmpty()) CompactTimeField(startTime, strings.text(UiTextWorld.RT_BEGINS_AT), "road-trip-start-time", startTime.isNotBlank() && !isClockTime(normalizeClockTime(startTime)), strings.text(UiTextWorld.ROAD_GPX_START)) { startTime = it; saveSoon() }
                                    if (endsOn.isNotEmpty()) CompactTimeField(endTime, strings.text(UiTextWorld.RT_ENDS_AT), "road-trip-end-time", endTime.isNotBlank() && !isClockTime(normalizeClockTime(endTime)), strings.text(UiTextWorld.ROAD_GPX_END)) { endTime = it; saveSoon() }
                                }
                            }
                        }
                        Column(if (split) Modifier.weight(1f) else Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(editorGap)) {
                            // Keyboard: Tab or Enter adds the first suggestion and stays in the field for the next place.
                            val cityFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                            var cityFocused by remember { mutableStateOf(false) }
                            val cityPosition = remember { BringIntoViewRequester() }
                            val donePosition = remember { BringIntoViewRequester() }
                            LaunchedEffect(quickCapture) {
                                if (quickCapture) {
                                    editorExpanded = true
                                    // Set the gate before yielding a frame: a fast selection must not be overwritten
                                    // by a late quick-capture effect. Never append to an unfinished previous trip.
                                    if (selectedCities.isNotEmpty()) {
                                        quickFinishRequired = true
                                        androidx.compose.runtime.withFrameNanos { }
                                        donePosition.bringIntoView()
                                    } else {
                                        quickModeRequired = true
                                        androidx.compose.runtime.withFrameNanos { }
                                        modePosition.bringIntoView()
                                    }
                                    onQuickCaptureHandled()
                                }
                            }
                            LaunchedEffect(quickCityFocus, modeMenuPresent, quickModeRequired, quickFinishRequired) {
                                if (quickCityFocus && !modeMenuPresent && !quickModeRequired && !quickFinishRequired) {
                                    // Menu disposal (not the selection click) is the handoff point.
                                    // Let the popup restore the owner's focus and the enabled field
                                    // remeasure before moving focus to the next input.
                                    androidx.compose.runtime.withFrameNanos { }
                                    cityPosition.bringIntoView()
                                    androidx.compose.runtime.withFrameNanos { }
                                    // Retry the handoff if popup focus restoration is still settling.
                                    repeat(8) {
                                        if (!cityFocused) {
                                            androidx.compose.runtime.withFrameNanos { }
                                            cityFocus.requestFocus()
                                        }
                                        delay(50)
                                    }
                                    quickCityFocus = false
                                }
                            }
                            fun addCity(place: PlaceDto) {
                                if (quickModeRequired || quickFinishRequired) return
                                focus.clearFocus(force = true)
                                addDraftStop(place, true)
                                cityQuery = ""
                                cityOptions = emptyList()
                                bestEffort { cityFocus.requestFocus() }
                            }
                            Box(Modifier.fillMaxWidth().then(
                                if (cityFocused && !quickCityFocus) Modifier.testTag("road-trip-city-focus-ready") else Modifier
                            )) {
                                OutlinedTextField(
                                    value = cityQuery,
                                    enabled = !quickModeRequired && !quickFinishRequired,
                                    onValueChange = { cityQuery = it; searchStops(it) },
                                    modifier = Modifier.fillMaxWidth().bringIntoViewRequester(cityPosition).testTag("road-trip-city-search").focusRequester(cityFocus).onFocusChanged { cityFocused = it.isFocused }.onPreviewKeyEvent { event ->
                                        val first = cityOptions.firstOrNull()
                                        if (event.type == KeyEventType.KeyDown && (event.key == Key.Tab || event.key == Key.Enter) && first != null && !event.isShiftPressed) {
                                            addCity(first); true
                                        } else false
                                    },
                                    leadingIcon = { TripGlyph(TripArt.Search) },
                                    shape = RoundedCornerShape(16.dp),
                                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                    label = { Text(strings.text(UiTextWorld.CITY_SEARCH)) },
                                    placeholder = { Text(strings.text(UiTextWorld.CITY_ORDER_HELP), style = MaterialTheme.typography.bodySmall) }, singleLine = true
                                )
                            }
                            if (split && cityQuery.isBlank() && selectedCities.isEmpty() && cityOptions.isEmpty()) TripLandscape()
                            cityOptions.forEachIndexed { optionIndex, place ->
                                // Live preview: how far this place is from the last one on the route.
                                val previewKm = selectedCities.lastOrNull()?.let { routeDistance(listOf(it.place, place)).legsKm.firstOrNull() }
                                TripPlaceOption(place, strings, previewKm, optionIndex == 0 && !compactEditor,
                                    enabled = !quickModeRequired && !quickFinishRequired, onClick = { addCity(place) })
                            }
                            if (selectedCities.isNotEmpty()) {
                                val route = routeDistance(selectedCities.map { it.place })
                                TripRouteHeading(route, strings)
                                selectedCities.forEachIndexed { index, stop ->
                                    val place = stop.place
                                    androidx.compose.runtime.key(stop.key) {
                                        TripStopRow(stop, index, selectedCities.lastIndex, route.legsKm.getOrNull(index - 1), strings,
                                            toggleTransit = {
                                                selectedCities[index] = stop.copy(transit = !stop.transit, visitTargetId = place.geoEntityId, defaultEquivalent = false)
                                                autosavePastTrip()
                                            },
                                            move = { next ->
                                                selectedCities[index] = selectedCities[next]
                                                selectedCities[next] = stop
                                                autosavePastTrip()
                                            },
                                            remove = { selectedCities.removeAt(index); autosavePastTrip() })
                                    }
                                    if (!stop.transit) {
                                        when (val resolution = stop.equivalent) {
                                            is ManualCityEquivalent.Mapped -> {
                                                val selectedTarget = stop.selectedTarget(startsOn)
                                                val year = (stop.arrivalOn ?: stop.departureOn ?: startsOn).take(4).toIntOrNull()
                                                val fromYear = resolution.equivalent.historicalFromYear
                                                if (year != null && fromYear != null && year < fromYear) {
                                                    Text(strings.text(UiTextStory.MANUAL_EQUIVALENT_HISTORICAL, place.name),
                                                        style = MaterialTheme.typography.bodySmall)
                                                } else if (selectedTarget == place.geoEntityId || selectedTarget == resolution.equivalent.attractionGeoEntityId) {
                                                    CityEquivalentBanner(place.name, resolution.equivalent,
                                                        selectedTarget == place.geoEntityId, {
                                                            selectedCities[index] = stop.copy(
                                                                visitTargetId = if (selectedTarget == place.geoEntityId)
                                                                    resolution.equivalent.attractionGeoEntityId else place.geoEntityId,
                                                                defaultEquivalent = false)
                                                            autosavePastTrip()
                                                        }, occurrenceSuffix = "-${stop.key}")
                                                } else {
                                                    Text(strings.text(UiTextStory.MANUAL_EQUIVALENT_UNAVAILABLE), style = MaterialTheme.typography.bodySmall)
                                                    TextButton(onClick = {
                                                        selectedCities[index] = stop.copy(visitTargetId = place.geoEntityId, defaultEquivalent = false)
                                                        autosavePastTrip()
                                                    }) { Text(strings.text(UiTextStory.REVIEW_JUST_THE_TOWN)) }
                                                }
                                            }
                                            ManualCityEquivalent.Loading, ManualCityEquivalent.Unavailable -> {
                                                if (!stop.ready) {
                                                    Text(strings.text(if (resolution == ManualCityEquivalent.Loading)
                                                        UiTextStory.MANUAL_EQUIVALENT_LOADING else UiTextStory.MANUAL_EQUIVALENT_UNAVAILABLE),
                                                        style = MaterialTheme.typography.bodySmall)
                                                    Row {
                                                        TextButton(onClick = {
                                                            selectedCities[index] = stop.copy(visitTargetId = place.geoEntityId, defaultEquivalent = false)
                                                            autosavePastTrip()
                                                        }) { Text(strings.text(UiTextStory.REVIEW_JUST_THE_TOWN)) }
                                                        if (resolution == ManualCityEquivalent.Unavailable) {
                                                            TextButton(onClick = { resolveStop(draft, stop, true) }) { Text(strings.text(UiText.STATE_RETRY)) }
                                                        }
                                                    }
                                                }
                                            }
                                            ManualCityEquivalent.None -> Unit
                                        }
                                    }
                                }
                                var editName by remember(draft) { mutableStateOf(false) }
                                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    itemVerticalAlignment = Alignment.CenterVertically) {
                                    if (!editName && title.isBlank()) {
                                        TextButton(onClick = { focus.clearFocus(force = true); editName = true }, modifier = Modifier.testTag("road-trip-add-name")) {
                                            TripGlyph(TripArt.Tag)
                                            Text(strings.text(UiTextWorld.ADD_TRIP_NAME), Modifier.padding(start = 6.dp))
                                        }
                                    } else OutlinedTextField(
                                        value = title,
                                        onValueChange = { title = it; saveSoon() },
                                        label = { Text(strings.text(UiTextWorld.TRIP_NAME_OPTIONAL)) },
                                        placeholder = { Text(selectedCities.joinToString(" → ") { it.place.name }) },
                                        singleLine = true,
                                        modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().testTag("road-trip-title")
                                    )
                                    if (quickFinishRequired) Text(strings.text(UiTextQuickCapture.FINISH_TRIP), style = MaterialTheme.typography.bodyMedium)
                                    TripPrimaryAction(strings.text(if (busy) UiText.SAVING else UiTextWorld.ROAD_DONE),
                                        Icons.Filled.Check, Modifier.bringIntoViewRequester(donePosition).testTag("road-trip-done"),
                                        enabled = !busy) { finishEditing() }
                                }
                            }
                        }
                    }
                }
            }
        }

        statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        errorMessage?.let { message ->
            val withCode = serverError?.takeIf { it.message == message && it.supportCode != null }
            if (withCode != null) ErrorBanner(withCode) else Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (!collapsed && liveTrips.any { it.id != draft.tripId }) TripStats(liveTrips, strings, Modifier.fillMaxWidth())

        // Trips saved on this device while offline, until they sync.
        queuedTrips.forEach { item ->
            // The form that owns this copy shows it in the editor; the row only appears once Done closes it.
            if (item.clientMutationId != draft.queuedId) {
                val previous = trips.firstOrNull { it.id == item.trip.tripId }
                RoadTripQueuedRow(item, strings, previous?.let { roadTripDisplayName(it, strings) }, placeCatalogue) {
                    scope.launch { offlineOutbox.discard(item.clientMutationId); refresh() }
                }
            }
        }

        // 4. Saved trips. A trip that is being edited sits in the editor above until Done moves it back here.
        val confirmedTrips = remember(trips, queuedTrips) {
            val pendingEdits = queuedTrips.mapNotNullTo(mutableSetOf()) { it.trip.tripId }
            trips.filterNot { it.id in pendingEdits }
        }
        val tripList = rememberSavedTripList(confirmedTrips, draft.tripId, tripSort)
        val listed = tripList.trips
        if (listed.isNotEmpty()) {
            RoadTripListHeader(
                count = listed.count { it.id !in pendingDeletes },
                sort = tripSort,
                strings = strings,
                onSortChanged = { tripSort = it },
            )
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compactEditor) 8.dp else 12.dp)) {
                tripList.groups.forEach { group ->
                    val km = group.totalKm?.let { " · ${roadTripDistanceLabel(it, group.partialDistance, strings, decimals = 0)}" }.orEmpty()
                    if (group.showHeading) Text(
                        (group.year ?: strings.text(UiTextWorld.ROAD_UNDATED)) + km,
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                    )
                    group.trips.forEach { trip ->
                        if (trip.id in pendingDeletes) {
                            RoadTripUndoRow(strings) { undoDelete(trip.id) }
                        } else {
                            RoadTripListItem(trip, strings, onOpen = { onOpenTrip(trip.id) }, onEdit = { startEditing(trip) }, onDelete = { requestDelete(trip) })
                        }
                    }
                }
            }
        }
        if ((collapsed || !tripsLoaded || tripsLoadError != null) && listed.isEmpty() && queuedTrips.isEmpty()) {
            RoadTripListStates(tripsLoaded, trips.size, tripsLoadError) { scope.launch { refresh() } }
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

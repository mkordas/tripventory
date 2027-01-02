package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.EntityRefDto
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.CountrySideTicks
import io.tripventory.compose.explore.ManualCityEquivalentControl
import io.tripventory.compose.explore.rememberManualCityEquivalentChoice
import io.tripventory.compose.explore.fromVisit
import io.tripventory.compose.explore.pickSummary
import io.tripventory.compose.overview.UiTextFirstAtlas
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.domain.CheckInDates
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

internal class VisitDraft {
    var query by mutableStateOf("")
    var selected by mutableStateOf<PlaceDto?>(null)
    var whenPick by mutableStateOf(WhenPick())
    var localSearch by mutableStateOf(false)
    var justTown by mutableStateOf(false)
    var defaultGroup by mutableStateOf(newUuid())
    var stayGroupId by mutableStateOf(defaultGroup)
    var showAdvanced by mutableStateOf(false)
    var sidesFor by mutableStateOf<String?>(null)
    var sideOptions by mutableStateOf(emptySet<String>())
    var sides by mutableStateOf(emptySet<String>())
    var saving by mutableStateOf(false)
    var saveMessage by mutableStateOf<String?>(null)
    var saveError by mutableStateOf(false)
    var saveRevision by mutableStateOf(0)
    var messageLanguage: String? = null
    private var operationId: String? = null
    private var submittedRequest: CreateVisitRequestDto? = null

    fun clearSides() {
        sidesFor = null; sideOptions = emptySet(); sides = emptySet()
    }

    /** Retain the immutable operation identity across route disposal and a failed save. */
    fun operationFor(request: CreateVisitRequestDto, newId: () -> String): String {
        if (operationId == null || submittedRequest != request) operationId = newId()
        submittedRequest = request
        return checkNotNull(operationId)
    }

    fun finishSubmission() {
        operationId = null; submittedRequest = null
    }
}

/** Known browser disconnection goes directly to the existing queued-save branch, never a POST. */
internal suspend fun <T> createVisitUnlessOffline(disconnected: Boolean, create: suspend () -> T): Result<T> =
    if (disconnected) Result.failure(kotlinx.io.IOException("Browser offline"))
    else cancellableRunCatching { create() }

@Composable
internal fun VisitHistoryCard(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    active: Boolean,
    readCache: OfflineReadCache,
    requestFocus: Boolean = false,
    onFocusHandled: () -> Unit = {},
    pendingVisits: Int = 0,
    exploreStore: io.tripventory.compose.explore.ExploreStateStore? = null,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    draft: VisitDraft = remember(accountNamespace) { VisitDraft() },
    saveScope: kotlinx.coroutines.CoroutineScope? = null,
    refreshOfflineQueue: suspend () -> Unit
) {
    key(accountNamespace) {
        VisitHistoryCardContent(api, offlineOutbox, accountNamespace, active, readCache, requestFocus, onFocusHandled,
            pendingVisits, exploreStore, placeCatalogue, draft, saveScope, refreshOfflineQueue)
    }
}

@Composable
private fun VisitHistoryCardContent(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    active: Boolean,
    readCache: OfflineReadCache,
    requestFocus: Boolean,
    onFocusHandled: () -> Unit,
    pendingVisits: Int,
    exploreStore: io.tripventory.compose.explore.ExploreStateStore?,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
    draft: VisitDraft,
    saveScope: kotlinx.coroutines.CoroutineScope?,
    refreshOfflineQueue: suspend () -> Unit,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val disconnected by OfflineMode.disconnected.collectAsState()
    var query by draft::query
    var selected by draft::selected
    var localSearch by draft::localSearch
    var whenPick by draft::whenPick
    var places by remember { mutableStateOf(emptyList<PlaceDto>()) }
    val today = rememberToday()
    val visitDates = CheckInDates.resolve(whenPick.toCheckInWhen(), today)
    val equivalentChoice = rememberManualCityEquivalentChoice(
        api, accountNamespace, selected?.geoEntityId, selected?.entityType?.takeUnless { localSearch }, visitDates,
        justTownOverride = draft.justTown,
        onTownChanged = { draft.justTown = it; draft.clearSides() },
        allowOfflineCity = false,
    )
    val countryFrame = privateHistoryFrame(readCache, listOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS))
    val directSightId = selected?.takeIf { it.entityType == "ATTRACTION" }?.geoEntityId
    var directSides by remember(accountNamespace, readCache, directSightId, localSearch, countryFrame.key, disconnected) { mutableStateOf<List<EntityRefDto>?>(null) }
    var checkingSides by remember(accountNamespace, readCache, directSightId, localSearch, countryFrame.key, disconnected) { mutableStateOf(directSightId != null) }
    var retrySides by remember(accountNamespace, directSightId) { mutableStateOf(0) }
    LaunchedEffect(api, accountNamespace, readCache, directSightId, localSearch, placeCatalogue, retrySides, countryFrame.key, disconnected) {
        val id = directSightId ?: return@LaunchedEffect
        checkingSides = true
        directSides = null
        val response = if (!OfflineMode.disconnected.value && (!localSearch || retrySides > 0)) readManualVisitCatching { api.entityDetail(id) } else null
        val detail = response?.getOrNull()?.takeIf { it.id == id && it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE" }
        val sides = when {
            detail != null -> detail.countrySides
            response == null || response.exceptionOrNull()?.let(::isOfflineFallbackError) == true -> {
                val entry = placeCatalogue?.findById(id)
                val countries = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())?.countries.orEmpty()
                offlineManualCountrySides(entry, countries)
            }
            else -> null // A definitive denial or inconsistent online identity must not fall back.
        }
        currentCoroutineContext().ensureActive()
        directSides = sides
        checkingSides = false
    }
    val mappedTarget = equivalentChoice.attraction
    val countrySides = mappedTarget?.countrySides ?: directSides.orEmpty()
    val needsCountrySide = countrySides.size > 1
    val sidesUnavailable = directSightId != null && !checkingSides && directSides == null
    val sideTarget = mappedTarget?.id ?: directSightId
    val sideOptions = countrySides.mapTo(hashSetOf()) { it.id }
    val selectedSides = if (draft.sidesFor == sideTarget && draft.sideOptions == sideOptions) draft.sides else emptySet()

    var stayGroupId by draft::stayGroupId
    var showAdvanced by draft::showAdvanced
    val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
    val timelineFrame = privateHistoryFrame(readCache, listOf(timelineKey))
    val initialTimeline = remember(accountNamespace, readCache, timelineFrame.key) {
        if (timelineFrame.denied) return@remember null
        val cachedTimeline = readCache.load(
            OfflineReadCache.KEY_VISIT_TIMELINE,
            ListSerializer(VisitTimelineEntryDto.serializer())
        )
        if (cachedTimeline != null) {
            cachedTimeline
        } else {
            // Preserve visit history for users upgrading from versions that only cached KEY_VISITS.
            val migratedVisits = readCache.load(
                OfflineReadCache.KEY_VISITS,
                ListSerializer(VisitEpisodeDto.serializer())
            ).orEmpty().map { visit ->
                VisitTimelineEntryDto(
                    id = "visit:${visit.id}",
                    eventType = "VISIT",
                    activityId = visit.activityId,
                    geoEntityId = visit.geoEntityId,
                    placeName = visit.placeName,
                    startsOn = visit.startsOn,
                    endsOn = visit.endsOn,
                    precision = visit.precision,
                    source = visit.source,
                    confidence = if (visit.source == "DERIVED_PROPAGATION") "DERIVED_EXPLICIT_RULE" else "USER_RECORDED",
                    notes = visit.notes
                )
            }
            if (migratedVisits.isNotEmpty()) {
                readCache.save(
                    OfflineReadCache.KEY_VISIT_TIMELINE,
                    ListSerializer(VisitTimelineEntryDto.serializer()),
                    migratedVisits
                )
            }
            migratedVisits.takeIf { it.isNotEmpty() }
        }
    }
    var timeline by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf(initialTimeline.orEmpty()) }
    var timelineKnown by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf(initialTimeline != null) }
    var timelineFailed by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf(timelineFrame.denied) }
    var timelineOffline by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf(false) }
    var timelineGeneration by remember(accountNamespace) { mutableStateOf(0) }
    val focusManager = LocalFocusManager.current
    var message by draft::saveMessage
    var messageError by draft::saveError
    var busy by draft::saving
    var editing by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf<VisitTimelineEntryDto?>(null) }
    var justDeleted by remember(accountNamespace, readCache, timelineFrame.key) { mutableStateOf(emptyList<VisitTimelineEntryDto>()) }
    LaunchedEffect(strings.language.code) {
        if (draft.messageLanguage != null && draft.messageLanguage != strings.language.code) {
            message = null; messageError = false
        }
        draft.messageLanguage = strings.language.code
    }
    LaunchedEffect(message, messageError, busy) {
        if (message != null && !messageError && !busy) {
            delay(4_000)
            message = null
        }
    }
    LaunchedEffect(justDeleted) { if (justDeleted.isNotEmpty()) { delay(8_000); justDeleted = emptyList() } }

    suspend fun refreshTimeline() {
        val generation = ++timelineGeneration
        timelineFailed = false
        timelineOffline = false
        if (OfflineMode.disconnected.value) {
            timelineFailed = readCache.privateReadDenied(timelineKey)
            timelineOffline = !timelineFailed
            return
        }
        val stamp = readCache.privateReadRevocations.value
        val attempt = readCache.beginPrivateRead(timelineKey)
        val result = readManualVisitCatching { api.listVisitTimeline() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        fun current() = generation == timelineGeneration &&
            stamp.accountEpoch == readCache.privateReadRevocations.value.accountEpoch &&
            readCache.currentPrivateRead(timelineKey, attempt)
        if (!current()) return
        val fresh = result.getOrNull()
        if (fresh != null) {
            if (!readCache.grantVisitTimeline(attempt, fresh)) { if (current()) timelineFailed = true; return }
            if (!current() || readCache.privateReadDenied(timelineKey)) return
            timeline = fresh
            timelineKnown = true
        } else {
            if (isAuthoritativeDenial(result.exceptionOrNull())) {
                timeline = emptyList()
                timelineKnown = false
                editing = null
                justDeleted = emptyList()
                readCache.resolvePrivateRead(timelineKey, attempt, false, listOf(timelineKey, OfflineReadCache.KEY_VISITS))
            }
            if (current()) {
                timelineOffline = !readCache.privateReadDenied(timelineKey) &&
                    result.exceptionOrNull()?.let(::isOfflineFallbackError) == true
                timelineFailed = !timelineOffline
            }
        }
    }
    LaunchedEffect(api, active, pendingVisits, readCache, disconnected, draft.saveRevision) { if (active) refreshTimeline() }
    val searchFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(requestFocus, busy) {
        if (!requestFocus || busy) return@LaunchedEffect
        repeat(12) {
            withFrameNanos { }
            if (!focused) searchFocus.requestFocus()
            withFrameNanos { }
            if (focused) {
                onFocusHandled()
                return@LaunchedEffect
            }
        }
        onFocusHandled()
    }
    // A route change cancels only the lookup, not the account-owned submitted save.
    // Re-entering an unsaved draft repeats its exact query if necessary.
    LaunchedEffect(query, selected, active, api, placeCatalogue, disconnected, accountNamespace) {
        val trimmed = query.trim()
        if (!active || selected != null || trimmed.length < 2) {
            places = emptyList()
            return@LaunchedEffect
        }
        delay(200)
        val response = if (!OfflineMode.disconnected.value) readManualVisitCatching { api.searchPlaces(trimmed) } else null
        val local = response == null || response.exceptionOrNull()?.let(::isOfflineFallbackError) == true
        val results = response?.getOrNull() ?: if (local) {
            placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed, language = strings.language.code).orEmpty()
        } else emptyList()
        currentCoroutineContext().ensureActive()
        if (selected == null && query.trim() == trimmed) {
            localSearch = local
            places = results.filter { allowsManualVisit(it.entityType) }
            messageError = response?.isFailure == true && !local
            message = when {
                messageError -> strings.text(UiText.GENERIC_ERROR)
                places.isNotEmpty() -> null
                local -> strings.text(UiTextWorld.VISIT_NO_LOCAL_MATCH)
                else -> strings.text(UiTextWorld.VISIT_NO_MATCH)
            }
        }
    }

    val empty = timelineKnown && timeline.isEmpty() && !timelineFailed && justDeleted.isEmpty()
    val form = if (focused && !requestFocus) Modifier.testTag("visit-focus-ready") else Modifier
    Column(form.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(strings.text(UiTextQuickCapture.CHECK_IN), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (pendingVisits > 0) {
                Text(strings.text(UiText.OFFLINE_QUEUED, pendingVisits), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("visit-pending"))
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { value ->
                    draft.clearSides()
                    draft.justTown = false
                    query = value; localSearch = false; selected = null; places = emptyList()
                    message = null; messageError = false
                }, modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                    .onFocusChanged { focused = it.isFocused }.testTag("visit-place-search"), label = { Text(strings.text(UiText.SEARCH_PLACE)) },
                    enabled = !busy, singleLine = true, shape = MaterialTheme.shapes.medium,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) })
                if (query.isBlank() && message == null) {
                    Text(strings.text(UiTextWorld.VISIT_AIRPORTS), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                places.forEach { place ->
                    TextButton(
                        onClick = {
                            focusManager.clearFocus(force = true)
                            draft.clearSides()
                            draft.justTown = false
                            selected = place; query = place.name; places = emptyList(); message = null; messageError = false
                        },
                        modifier = Modifier.fillMaxWidth().testTag("visit-result-${place.geoEntityId}"), enabled = !busy
                    ) {
                        Text("${place.name} · ${localizedEntityType(strings, place.entityType)}")
                    }
                }
                if (selected != null) {
                    selected?.takeIf { it.entityType == "CITY" }?.let {
                        ManualCityEquivalentControl(it.name, equivalentChoice, enabled = !busy)
                    }
                    if (sidesUnavailable && !busy) {
                        Text(strings.text(UiTextWorld.VISIT_COUNTRY_SIDES_UNAVAILABLE),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { retrySides++ }, modifier = Modifier.testTag("visit-country-sides-retry")) {
                            Text(strings.text(UiText.STATE_RETRY))
                        }
                    }
                    if (needsCountrySide && !busy) {
                        Text(strings.text(UiTextEntity.CHECKIN_SIDE_TITLE), style = MaterialTheme.typography.titleSmall)
                        CountrySideTicks(countrySides, selectedSides) { id ->
                            draft.sidesFor = sideTarget
                            draft.sideOptions = sideOptions
                            draft.sides = if (id in selectedSides) selectedSides - id else selectedSides + id
                        }
                    }
                    if (!busy) StepWhenField(whenPick, { whenPick = it }, strings.text(UiTextEntity.CHECKIN_WHEN), tag = "visit-when", modifier = Modifier.fillMaxWidth())
                    TextButton(
                        onClick = {
                            focusManager.clearFocus(force = true)
                            showAdvanced = !showAdvanced
                        },
                        enabled = !busy,
                        contentPadding = PaddingValues(start = 0.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
                    ) {
                        Text(strings.text(UiText.ADVANCED_OPTIONS))
                    }
                    if (showAdvanced && !busy) {
                        OutlinedTextField(
                            stayGroupId,
                            { stayGroupId = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(strings.text(UiTextWorld.STAY_GROUP_ID)) },
                            singleLine = true
                        )
                        Text(
                            strings.text(UiTextWorld.STAY_GROUP_HELP),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = { stayGroupId = newUuid() }) {
                            Text(strings.text(UiText.NEW_STAY_GROUP))
                        }
                    }
                    Button(
                        onClick = {
                            if (busy) return@Button
                            val place = selected ?: return@Button
                            val dates = visitDates ?: return@Button
                            focusManager.clearFocus(force = true)
                            if (checkingSides || sidesUnavailable || !equivalentChoice.ready || (needsCountrySide && selectedSides.isEmpty())) return@Button
                            val targetId = mappedTarget?.id ?: place.geoEntityId
                            val countryIds = countrySides.map { it.id }.filter { it in selectedSides }
                            val request = CreateVisitRequestDto(
                                targetId, dates.precision, dates.startsOn, dates.endsOn, stayGroupId.takeIf(String::isNotBlank),
                                countryGeoEntityIds = countryIds.takeIf { it.isNotEmpty() },
                            )
                            val submissionId = draft.operationFor(request, offlineOutbox::newClientMutationId)
                            val queueOnly = localSearch || OfflineMode.disconnected.value
                            busy = true; message = null; messageError = false
                            (saveScope ?: scope).launch {
                                try {
                                    val result = saveManualVisit(request, offlineOutbox, queueOnly = queueOnly, operationId = submissionId, create = { visit, id -> api.createVisitIdempotent(visit, id, accountNamespace) })
                                    currentCoroutineContext().ensureActive()
                                    messageError = result is ManualVisitResult.Rejected || result == ManualVisitResult.StorageFailed
                                    message = strings.text(when (result) {
                                        is ManualVisitResult.Saved -> if (result.visit.source == "DERIVED_PROPAGATION")
                                            UiTextWorld.VISIT_SAVED_PARENT else UiTextWorld.VISIT_SAVED
                                        ManualVisitResult.Queued -> UiTextWorld.VISIT_SAVED_OFFLINE
                                        ManualVisitResult.StorageFailed -> UiTextWorld.VISIT_OFFLINE_FAILED
                                        is ManualVisitResult.Rejected -> UiText.GENERIC_ERROR
                                    })
                                    if (!messageError) {
                                        draft.finishSubmission()
                                        draft.clearSides()
                                        draft.justTown = false
                                        selected = null; query = ""; places = emptyList(); whenPick = WhenPick()
                                        localSearch = false
                                        if (stayGroupId == draft.defaultGroup) {
                                            draft.defaultGroup = newUuid()
                                            stayGroupId = draft.defaultGroup
                                        }
                                        showAdvanced = false
                                        draft.saveRevision++
                                        if (result == ManualVisitResult.Queued) {
                                            cancellableRunCatching { refreshOfflineQueue(); exploreStore?.recompute() }
                                        } else {
                                            cancellableRunCatching { refreshOfflineQueue(); exploreStore?.refresh() }
                                        }
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && !checkingSides && !sidesUnavailable && selected != null && visitDates != null && equivalentChoice.ready && (!needsCountrySide || selectedSides.isNotEmpty()),
                        modifier = Modifier.fillMaxWidth().testTag("visit-save")
                    ) { Text(if (busy) strings.text(UiText.SAVING) else strings.text(UiText.SAVE_VISIT)) }
                }
                message?.let {
                    Text(
                        it, modifier = Modifier.testTag("visit-feedback").padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (messageError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (empty && selected == null && pendingVisits == 0 && !timelineOffline) {
                VisitEmptyHero()
            } else if (!empty || pendingVisits > 0 || timelineOffline || !timelineKnown || timelineFailed) {
                Text(
                    if (timelineKnown && timeline.isNotEmpty()) strings.text(UiText.VISITS_COUNT, timeline.count { it.eventType == "VISIT" })
                    else strings.text(UiTextEntity.YOUR_VISITS),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
            if (timelineOffline) {
                if (!LocalOffline.current) Text(strings.text(UiText.STATE_OFFLINE), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (timelineFailed) {
                Text(strings.text(UiText.LOAD_VISITS_FAILED), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                if (!disconnected) TextButton(onClick = { focusManager.clearFocus(force = true); scope.launch { refreshTimeline() } }) { Text(strings.text(UiText.STATE_RETRY)) }
            } else if (!timelineKnown) {
                Text(strings.text(UiText.STATE_LOADING), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            justDeleted.forEach { gone ->
                VisitUndoRow(strings, gone.placeName) {
                    scope.launch {
                        runCatching { api.restoreActivity(gone.activityId) }
                            .onSuccess { justDeleted = justDeleted - gone; message = strings.text(UiTextVisitEdit.RESTORED); messageError = false; refreshTimeline() }
                            .onFailure { message = strings.text(UiTextVisitEdit.RESTORE_FAILED); messageError = true }
                    }
                }
            }
            timeline.take(50).forEach { entry ->
                key(entry.id) {
                    var details by remember { mutableStateOf(false) }
                    val startsOn = entry.startsOn
                    val endsOn = entry.endsOn
                    val dateSummary = when {
                        entry.precision in setOf("YEAR", "MONTH") -> pickSummary(
                            WhenPick.fromVisit(entry.precision, startsOn, endsOn),
                            strings.text(UiTextEntity.CHECKIN_TODAY), strings.text(UiText.UNKNOWN_DATE), strings::shortMonthName
                        )
                        startsOn != null && endsOn != null && startsOn == endsOn -> strings.date(startsOn)
                        startsOn != null && endsOn != null -> "${strings.date(startsOn)} – ${strings.date(endsOn)}"
                        startsOn != null -> strings.date(startsOn)
                        endsOn != null -> strings.date(endsOn)
                        else -> strings.text(UiText.UNKNOWN_DATE)
                    }
                    val eventLabel = when (entry.eventType) {
                        "TRANSPORT_STOP" -> strings.text(UiTextWorld.EVENT_TRANSPORT_STOP)
                        else -> strings.text(UiTextWorld.EVENT_VISIT)
                    }
                    val activity = entry.relatedActivityTitle?.let { " · $it" }.orEmpty()
                    val mode = entry.travelMode?.let { raw ->
                        io.tripventory.shared.domain.TravelMode.entries.firstOrNull { it.name == raw }
                            ?.let { " · ${localizedTravelMode(strings, it)}" }
                    }.orEmpty()
                    val ordinal = entry.stopOrdinal?.let { " · #${it + 1}" }.orEmpty()
                    val precisionLabel = entry.precision
                        .takeUnless { it == "UNKNOWN" }
                        ?.let { " · ${localizedDatePrecision(strings, it)}" }
                        .orEmpty()
                    Card(
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Icon(
                                        when {
                                            entry.eventType == "TRANSPORT_STOP" -> TripventoryIcons.Route
                                            entry.entityType == "CITY" -> StatIcons.LocationCity
                                            entry.entityType == "ATTRACTION" -> CollectibleEmblems.Attraction
                                            entry.entityType == "AIRPORT" -> TripventoryIcons.Flight
                                            entry.entityType == "TERRITORIAL_UNIT" -> StatIcons.Flag
                                            else -> StatIcons.Place
                                        },
                                        contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp).size(24.dp)
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        entry.placeName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.testTag("visit-timeline-entry-${entry.id}")
                                    )
                                    Text(dateSummary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (entry.eventType == "TRANSPORT_STOP") {
                                        Text(eventLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                IconButton(onClick = { focusManager.clearFocus(force = true); details = !details }, modifier = Modifier.testTag("visit-details-${entry.id}")) {
                                    Icon(
                                        if (details) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                        contentDescription = strings.text(UiTextSightAchievements.DETAILS),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            entry.notes?.takeIf(String::isNotBlank)?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (details) {
                                Text(
                                    "$eventLabel · $dateSummary$precisionLabel$activity$mode$ordinal",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (entry.source in setOf("MANUAL_USER", "MANUAL", "USER", "DERIVED_PROPAGATION")) {
                                    Text(localizedVisitSource(strings, entry.source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val episodeId = VisitEditLogic.episodeId(entry)
                            if (details && episodeId != null && VisitEditLogic.isEditable(entry)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { editing = entry }, modifier = Modifier.testTag("visit-edit-${entry.id}")) { Text(strings.text(UiText.EDIT)) }
                                TextButton(
                                    onClick = {
                                        focusManager.clearFocus(force = true)
                                        scope.launch {
                                            runCatching { api.deleteVisit(episodeId) }
                                                .onSuccess { justDeleted = justDeleted + entry; message = null; refreshTimeline() }
                                                .onFailure { message = strings.text(UiTextVisitEdit.DELETE_FAILED); messageError = true }
                                        }
                                    },
                                    modifier = Modifier.testTag("visit-delete-${entry.id}")
                                ) { Text(strings.text(UiTextVisitEdit.DELETE), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { target ->
        VisitEditSheet(api, target, onDismiss = { editing = null }, onSaved = {
            editing = null; message = strings.text(UiTextVisitEdit.SAVED); messageError = false
            scope.launch { refreshTimeline() }
        })
    }
}

@Composable
private fun VisitEmptyHero() {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().testTag("visit-empty-hero").padding(top = 12.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
            Surface(shape = CircleShape, color = scheme.surfaceContainerHigh, modifier = Modifier.size(112.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(StatIcons.Public, contentDescription = null, tint = scheme.primary.copy(alpha = 0.75f), modifier = Modifier.size(88.dp))
                }
            }
            for ((x, y) in listOf(-38 to -30, 40 to -14, 14 to 38)) {
                Surface(
                    shape = CircleShape, color = scheme.surfaceContainerHighest,
                    modifier = Modifier.offset(x.dp, y.dp).size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(StatIcons.Place, contentDescription = null, tint = scheme.secondary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Text(
            strings.text(UiTextFirstAtlas.TITLE),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Text(
            strings.text(UiTextWorld.VISIT_INTRO),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

internal fun newUuid(): String {
    val chars = "0123456789abcdef"
    val buffer = CharArray(36) { '0' }
    for (index in intArrayOf(8, 13, 18, 23)) buffer[index] = '-'
    for (index in buffer.indices) if (buffer[index] != '-') buffer[index] = chars[Random.nextInt(chars.length)]
    buffer[14] = '4'
    buffer[19] = chars[8 + Random.nextInt(4)]
    return buffer.concatToString()
}

package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CreateCollectionRequestDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.serialization.encodeToString
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.fromVisit
import io.tripventory.compose.explore.pickSummary
import io.tripventory.compose.overview.UiTextFirstAtlas
import io.tripventory.compose.icons.CollectibleEmblems
import kotlinx.coroutines.Job
import io.tripventory.shared.domain.CheckInDates
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class PlacesSection {
    COUNTRIES,
    VISITS,
    COLLECTIONS
}

@Composable
fun TravelDataPanel(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String = "local",
    countryPrefsVersion: Int = 0,
    onOpenRoadTrips: (() -> Unit)? = null,
    onOpenFlights: (() -> Unit)? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    /** Address of the shown section (`countries`, `visits`, `collections`); null means the first. */
    section: String? = null,
    onSectionChanged: ((String) -> Unit)? = null,
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val routedSection = PlacesSection.entries.firstOrNull { it.name.lowercase() == section } ?: PlacesSection.COUNTRIES
    var selectedSection by remember(accountNamespace) { mutableStateOf(routedSection) }
    var openedSections by remember(accountNamespace) { mutableStateOf(setOf(PlacesSection.COUNTRIES, routedSection)) }
    androidx.compose.runtime.LaunchedEffect(routedSection) {
        // Back/Forward or a pasted link changes the address: follow it.
        if (selectedSection != routedSection) { openedSections = openedSections + routedSection; selectedSection = routedSection }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.material3.PrimaryScrollableTabRow(
            selectedTabIndex = selectedSection.ordinal,
            containerColor = MaterialTheme.colorScheme.surface,
            edgePadding = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            PlacesSection.entries.forEachIndexed { _, section ->
                Tab(
                    selected = selectedSection == section,
                    onClick = {
                        openedSections = openedSections + section
                        selectedSection = section
                        onSectionChanged?.invoke(section.name.lowercase())
                    },
                    text = {
                        Text(
                            when (section) {
                                PlacesSection.COUNTRIES -> strings.text(UiTextWorld.COUNTRY_LOG)
                                PlacesSection.VISITS -> strings.text(UiTextWorld.VISIT_HISTORY)
                                PlacesSection.COLLECTIONS -> strings.text(UiText.COLLECTIONS)
                            },
                            maxLines = 1
                        )
                    }
                )
            }
        }
        val sections = PlacesSection.entries.filter { it in openedSections }
        // Keep opened tabs composed so drafts and in-flight work survive switching; place only the active tab.
        Layout(content = {
            sections.forEach { section ->
                key(accountNamespace, section) {
                    Box {
                        when (section) {
                            PlacesSection.COUNTRIES -> WorldCountriesCard(
                                api = api,
                                offlineOutbox = offlineOutbox,
                                accountNamespace = accountNamespace,
                                countryPrefsVersion = countryPrefsVersion,
                                onOpenRoadTrips = onOpenRoadTrips,
                                onOpenFlights = onOpenFlights,
                                onOpenFlight = onOpenFlight,
                                active = section == selectedSection
                            ) { refreshOfflineQueue() }
                            PlacesSection.VISITS -> VisitHistoryCard(api, offlineOutbox, accountNamespace, section == selectedSection, refreshOfflineQueue = refreshOfflineQueue)
                            PlacesSection.COLLECTIONS -> CollectionsCard(api, accountNamespace, section == selectedSection)
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val placeable = measurables[sections.indexOf(selectedSection)].measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    }
}

@Composable
internal fun VisitHistoryCard(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    active: Boolean,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    var query by remember { mutableStateOf("") }
    var places by remember { mutableStateOf(emptyList<PlaceDto>()) }
    var selected by remember { mutableStateOf<PlaceDto?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchGeneration by remember { mutableStateOf(0) }
    var whenPick by remember { mutableStateOf(WhenPick()) }
    val today = rememberToday()
    val visitDates = CheckInDates.resolve(whenPick.toCheckInWhen(), today)
    var stayGroupId by remember { mutableStateOf(newUuid()) }
    var showAdvanced by remember { mutableStateOf(false) }
    val initialTimeline = remember(accountNamespace) {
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
    var timeline by remember(accountNamespace) { mutableStateOf(initialTimeline.orEmpty()) }
    var timelineKnown by remember(accountNamespace) { mutableStateOf(initialTimeline != null) }
    var timelineFailed by remember(accountNamespace) { mutableStateOf(false) }
    var timelineGeneration by remember(accountNamespace) { mutableStateOf(0) }
    val focusManager = LocalFocusManager.current
    var message by remember { mutableStateOf<String?>(null) }
    var messageError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VisitTimelineEntryDto?>(null) }
    var justDeleted by remember { mutableStateOf(emptyList<VisitTimelineEntryDto>()) }
    LaunchedEffect(strings.language.code) { message = null; messageError = false }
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
        cancellableRunCatching { api.listVisitTimeline() }.onSuccess {
            if (generation == timelineGeneration) {
                timeline = it
                timelineKnown = true
                readCache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), it)
            }
        }.onFailure { if (generation == timelineGeneration) timelineFailed = true }
    }
    LaunchedEffect(api, active) { if (active) refreshTimeline() }

    val empty = timelineKnown && timeline.isEmpty() && !timelineFailed && justDeleted.isEmpty()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (empty && selected == null) {
                VisitEmptyHero()
            } else {
                Text(
                    if (timelineKnown && timeline.isNotEmpty()) strings.text(UiText.VISITS_COUNT, timeline.count { it.eventType == "VISIT" })
                    else strings.text(UiTextEntity.YOUR_VISITS),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { value ->
                    query = value; selected = null; places = emptyList()
                    message = null; messageError = false
                    searchJob?.cancel()
                    val generation = ++searchGeneration
                    if (value.trim().length >= 2) searchJob = scope.launch {
                        val trimmed = value.trim()
                        cancellableRunCatching { api.searchPlaces(trimmed) }
                            .onSuccess { if (generation == searchGeneration && selected == null) places = it }
                            .onFailure {
                                val offline = placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed)
                                if (offline != null) {
                                    if (generation == searchGeneration && selected == null) { places = offline; message = null }
                                } else if (generation == searchGeneration && selected == null) {
                                    message = strings.text(UiText.GENERIC_ERROR); messageError = true
                                }
                            }
                    } else places = emptyList()
                }, modifier = Modifier.fillMaxWidth().testTag("visit-place-search"), label = { Text(strings.text(UiText.SEARCH_PLACE)) },
                    enabled = !busy, singleLine = true, shape = MaterialTheme.shapes.medium,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) })
                places.forEach { place ->
                    TextButton(
                        onClick = {
                            focusManager.clearFocus(force = true)
                            searchJob?.cancel(); searchGeneration++
                            selected = place; query = place.name; places = emptyList(); message = null; messageError = false
                        },
                        modifier = Modifier.fillMaxWidth(), enabled = !busy
                    ) {
                        Text("${place.name} · ${localizedEntityType(strings, place.entityType)}")
                    }
                }
                if (selected != null) {
                    if (!busy) StepWhenField(whenPick, { whenPick = it }, strings.text(UiTextEntity.CHECKIN_WHEN), tag = "visit-when", modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = {
                        focusManager.clearFocus(force = true)
                        showAdvanced = !showAdvanced
                    }, enabled = !busy) {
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
                            val request = CreateVisitRequestDto(place.geoEntityId, dates.precision, dates.startsOn, dates.endsOn, stayGroupId.takeIf(String::isNotBlank))
                            busy = true; message = null; messageError = false
                            scope.launch {
                                runCatching { api.createVisit(request) }
                                    .onSuccess {
                                        message = if (it.source == "DERIVED_PROPAGATION") strings.text(UiTextWorld.VISIT_SAVED_PARENT) else strings.text(UiTextWorld.VISIT_SAVED)
                                        selected = null; query = ""; places = emptyList(); whenPick = WhenPick(); showAdvanced = false; refreshTimeline()
                                    }
                                    .onFailure { error ->
                                        val retryable = isRetryableForOffline(error)
                                        if (retryable) {
                                            runCatching {
                                                offlineOutbox.enqueue(
                                                    mutationType = "VISIT_CREATE",
                                                    payloadJson = Json.encodeToString(VisitCreateOfflinePayload(request)),
                                                    createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                                                )
                                            }.onSuccess {
                                                message = strings.text(UiTextWorld.VISIT_SAVED_OFFLINE)
                                                selected = null; query = ""; places = emptyList(); whenPick = WhenPick(); showAdvanced = false
                                                refreshOfflineQueue()
                                            }.onFailure { message = strings.text(UiTextWorld.VISIT_OFFLINE_FAILED); messageError = true }
                                        } else { message = strings.text(UiText.GENERIC_ERROR); messageError = true }
                                    }
                                busy = false
                            }
                        },
                        enabled = !busy && selected != null && visitDates != null,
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
            if (timelineFailed) {
                Text(strings.text(UiText.LOAD_VISITS_FAILED), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { focusManager.clearFocus(force = true); scope.launch { refreshTimeline() } }) { Text(strings.text(UiText.STATE_RETRY)) }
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

@Composable
internal fun CollectionsCard(
    api: TravelDataApi,
    accountNamespace: String,
    active: Boolean,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    var name by remember { mutableStateOf("") }
    var collections by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer())).orEmpty())
    }
    var selectedCollection by remember { mutableStateOf<String?>(null) }
    var memberQuery by remember { mutableStateOf("") }
    var placeOptions by remember { mutableStateOf(emptyList<PlaceDto>()) }
    var members by remember { mutableStateOf(emptyList<CollectionMemberDto>()) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(strings.language.code) { message = null }

    suspend fun refreshCollections() {
        runCatching { api.listCollections() }.onSuccess { list ->
            collections = list
            readCache.save(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer()), list)
            if (selectedCollection == null) selectedCollection = list.firstOrNull()?.id
        }.onFailure { if (collections.isEmpty()) message = strings.text(UiText.LOAD_COLLECTIONS_FAILED) }
    }
    suspend fun refreshMembers() {
        val id = selectedCollection ?: return
        runCatching { api.listCollectionMembers(id) }.onSuccess { members = it }.onFailure { message = strings.text(UiText.LOAD_MEMBERS_FAILED) }
    }
    LaunchedEffect(api, active) { if (active) refreshCollections() }
    LaunchedEffect(api, active, selectedCollection) { if (active) refreshMembers() }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(strings.text(UiText.COLLECTIONS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, modifier = Modifier.weight(1f).testTag("collection-name"), label = { Text(strings.text(UiText.NEW_COLLECTION)) }, singleLine = true)
                Button(onClick = {
                    scope.launch {
                        runCatching { api.createCollection(CreateCollectionRequestDto(name)) }
                            .onSuccess { name = ""; selectedCollection = it.id; refreshCollections(); message = strings.text(UiText.COLLECTION_CREATED) }
                            .onFailure { message = strings.text(UiText.CREATE_COLLECTION_FAILED) }
                    }
                }, enabled = name.isNotBlank()) { Text(strings.text(UiText.CREATE)) }
            }
            collections.forEach { collection ->
                if (selectedCollection == collection.id) Button(onClick = { selectedCollection = collection.id }, modifier = Modifier.fillMaxWidth()) {
                    Text(strings.text(UiText.COLLECTION_PROGRESS, collection.name, collection.visitedCount, collection.memberCount))
                } else OutlinedButton(onClick = { selectedCollection = collection.id }, modifier = Modifier.fillMaxWidth()) {
                    Text(strings.text(UiText.COLLECTION_PROGRESS, collection.name, collection.visitedCount, collection.memberCount))
                }
            }
            if (selectedCollection != null) {
                OutlinedTextField(memberQuery, { value ->
                    memberQuery = value
                    if (value.trim().length >= 2) scope.launch {
                        val trimmed = value.trim()
                        cancellableRunCatching { api.searchPlaces(trimmed) }
                            .onSuccess { if (memberQuery.trim().equals(trimmed, true)) placeOptions = it }
                            .onFailure {
                                val offline = placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed)
                                if (offline != null) {
                                    if (memberQuery.trim().equals(trimmed, true)) { placeOptions = offline; message = null }
                                } else if (memberQuery.trim().equals(trimmed, true)) message = strings.text(UiText.GENERIC_ERROR)
                            }
                    } else placeOptions = emptyList()
                }, modifier = Modifier.fillMaxWidth().testTag("collection-place-search"), label = { Text(strings.text(UiText.ADD_PLACE)) }, singleLine = true)
                placeOptions.forEach { place ->
                    TextButton(onClick = {
                        val collectionId = selectedCollection ?: return@TextButton
                        scope.launch {
                            runCatching { api.addCollectionMember(collectionId, place.geoEntityId) }
                                .onSuccess { memberQuery = ""; placeOptions = emptyList(); refreshCollections(); refreshMembers(); message = strings.text(UiText.PLACE_ADDED, place.name) }
                                .onFailure { message = strings.text(UiText.ADD_MEMBER_FAILED) }
                        }
                    }) { Text("+ ${place.name} · ${localizedEntityType(strings, place.entityType)}") }
                }
                members.forEach { member ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${if (member.visited) "✓" else "○"} ${member.name}",
                            modifier = Modifier.weight(1f).semantics {
                                contentDescription = "${strings.text(if (member.visited) UiText.VISITED else UiText.NOT_VISITED)}: ${member.name}"
                            }
                        )
                        TextButton(onClick = {
                            val id = selectedCollection ?: return@TextButton
                            scope.launch {
                                runCatching { api.removeCollectionMember(id, member.geoEntityId) }
                                    .onSuccess { refreshCollections(); refreshMembers() }
                                    .onFailure { message = strings.text(UiText.GENERIC_ERROR) }
                            }
                        }) { Text(strings.text(UiText.REMOVE)) }
                    }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

private fun newUuid(): String {
    val chars = "0123456789abcdef"
    val buffer = CharArray(36) { '0' }
    for (index in intArrayOf(8, 13, 18, 23)) buffer[index] = '-'
    for (index in buffer.indices) if (buffer[index] != '-') buffer[index] = chars[Random.nextInt(chars.length)]
    buffer[14] = '4'
    buffer[19] = chars[8 + Random.nextInt(4)]
    return buffer.concatToString()
}

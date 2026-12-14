package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WORLD_SET_PAGE_SIZE
import io.tripventory.compose.explore.entityTypeIcon
import io.tripventory.compose.icons.CollectibleCategory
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
    var whenPick by remember { mutableStateOf(WhenPick()) }
    val today = rememberToday()
    val visitDates = CheckInDates.resolve(whenPick.toCheckInWhen(), today)
    var stayGroupId by remember { mutableStateOf(newUuid()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var timeline by remember(accountNamespace) {
        val cachedTimeline = readCache.load(
            OfflineReadCache.KEY_VISIT_TIMELINE,
            ListSerializer(VisitTimelineEntryDto.serializer())
        )
        if (cachedTimeline != null) {
            mutableStateOf(cachedTimeline)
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
            mutableStateOf(migratedVisits)
        }
    }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VisitTimelineEntryDto?>(null) }
    var justDeleted by remember { mutableStateOf(emptyList<VisitTimelineEntryDto>()) }
    LaunchedEffect(strings.language.code) { message = null }
    LaunchedEffect(justDeleted) { if (justDeleted.isNotEmpty()) { delay(8_000); justDeleted = emptyList() } }

    suspend fun refreshTimeline() {
        runCatching { api.listVisitTimeline() }.onSuccess {
            timeline = it
            readCache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), it)
        }.onFailure { if (timeline.isEmpty()) message = strings.text(UiText.LOAD_VISITS_FAILED) }
    }
    LaunchedEffect(api, active) { if (active) refreshTimeline() }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(strings.text(UiTextWorld.VISIT_HISTORY), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(query, { value ->
                query = value; selected = null
                if (value.trim().length >= 2) scope.launch {
                    val trimmed = value.trim()
                    cancellableRunCatching { api.searchPlaces(trimmed) }
                        .onSuccess { if (query.trim().equals(trimmed, true)) places = it }
                        .onFailure {
                            val offline = placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed)
                            if (offline != null) {
                                if (query.trim().equals(trimmed, true)) { places = offline; message = null }
                            } else if (query.trim().equals(trimmed, true)) message = strings.text(UiText.GENERIC_ERROR)
                        }
                } else places = emptyList()
            }, modifier = Modifier.fillMaxWidth().testTag("visit-place-search"), label = { Text(strings.text(UiText.SEARCH_PLACE)) }, singleLine = true)
            places.forEach { place ->
                TextButton(onClick = { selected = place; query = place.name; places = emptyList() }) {
                    Text("${place.name} · ${localizedEntityType(strings, place.entityType)}")
                }
            }
            selected?.let { Text(strings.text(UiText.SELECTED, it.name), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
            StepWhenField(whenPick, { whenPick = it }, strings.text(UiTextEntity.CHECKIN_WHEN), tag = "visit-when", modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(strings.text(UiText.ADVANCED_OPTIONS))
            }
            if (showAdvanced) {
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
                    val place = selected ?: return@Button
                    val dates = visitDates ?: return@Button
                    busy = true
                    scope.launch {
                        val request = CreateVisitRequestDto(place.geoEntityId, dates.precision, dates.startsOn, dates.endsOn, stayGroupId.takeIf(String::isNotBlank))
                        runCatching { api.createVisit(request) }
                            .onSuccess {
                                message = if (it.source == "DERIVED_PROPAGATION") strings.text(UiTextWorld.VISIT_SAVED_PARENT) else strings.text(UiTextWorld.VISIT_SAVED)
                                selected = null; query = ""; places = emptyList(); refreshTimeline()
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
                                        refreshOfflineQueue()
                                    }.onFailure { queueError -> message = "${strings.text(UiTextWorld.VISIT_OFFLINE_FAILED)}: ${strings.text(UiText.GENERIC_ERROR)}" }
                                } else message = strings.text(UiText.GENERIC_ERROR)
                            }
                        busy = false
                    }
                },
                enabled = !busy && selected != null && visitDates != null,
                modifier = Modifier.fillMaxWidth().testTag("visit-save")
            ) { Text(if (busy) strings.text(UiText.SAVING) else strings.text(UiText.SAVE_VISIT)) }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            Text(strings.text(UiText.VISITS_COUNT, timeline.count { it.eventType == "VISIT" }), fontWeight = FontWeight.SemiBold)
            justDeleted.forEach { gone ->
                VisitUndoRow(strings, gone.placeName) {
                    scope.launch {
                        runCatching { api.restoreActivity(gone.activityId) }
                            .onSuccess { justDeleted = justDeleted - gone; message = strings.text(UiTextVisitEdit.RESTORED); refreshTimeline() }
                            .onFailure { message = strings.text(UiTextVisitEdit.RESTORE_FAILED) }
                    }
                }
            }
            timeline.take(50).forEach { entry ->
                val startsOn = entry.startsOn
                val endsOn = entry.endsOn
                val dateSummary = when {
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
                val mode = entry.travelMode?.let { " · $it" }.orEmpty()
                val ordinal = entry.stopOrdinal?.let { " · #${it + 1}" }.orEmpty()
                val precisionLabel = entry.precision
                    .takeUnless { it == "UNKNOWN" }
                    ?.let { " · ${localizedDatePrecision(strings, it)}" }
                    .orEmpty()
                Text(
                    "$eventLabel · ${entry.placeName} · $dateSummary$precisionLabel$activity$mode$ordinal",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("visit-timeline-entry-${entry.id}")
                )
                Text(
                    "${entry.source} · ${entry.confidence}" + (entry.notes?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val episodeId = VisitEditLogic.episodeId(entry)
                if (episodeId != null && VisitEditLogic.isEditable(entry)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { editing = entry }, modifier = Modifier.testTag("visit-edit-${entry.id}")) { Text(strings.text(UiText.EDIT)) }
                    TextButton(
                        onClick = {
                            scope.launch {
                                runCatching { api.deleteVisit(episodeId) }
                                    .onSuccess { justDeleted = justDeleted + entry; message = null; refreshTimeline() }
                                    .onFailure { message = strings.text(UiTextVisitEdit.DELETE_FAILED) }
                            }
                        },
                        modifier = Modifier.testTag("visit-delete-${entry.id}")
                    ) { Text(strings.text(UiTextVisitEdit.DELETE)) }
                }
            }
        }
    }
    editing?.let { target ->
        VisitEditSheet(api, target, onDismiss = { editing = null }, onSaved = {
            editing = null; message = strings.text(UiTextVisitEdit.SAVED)
            scope.launch { refreshTimeline() }
        })
    }
}

@Composable
internal fun CollectionsCard(
    api: TravelDataApi,
    accountNamespace: String,
    active: Boolean,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    onOpenEntity: ((String) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val readCache = rememberOfflineReadCache(accountNamespace)
    var name by remember(accountNamespace) { mutableStateOf("") }
    var collections by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer())).orEmpty())
    }
    var selectedCollection by remember(accountNamespace) { mutableStateOf<String?>(null) }
    val selected = collections.firstOrNull { it.id == selectedCollection }
    val editable = selected?.editable == true
    var memberQuery by remember(accountNamespace, selectedCollection) { mutableStateOf("") }
    var placeOptions by remember(accountNamespace, selectedCollection) { mutableStateOf(emptyList<PlaceDto>()) }
    var members by remember(accountNamespace, selectedCollection) { mutableStateOf(emptyList<CollectionMemberDto>()) }
    var visibleCount by remember(accountNamespace, selectedCollection) { mutableStateOf(WORLD_SET_PAGE_SIZE) }
    var editingMembers by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    var memberBusy by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    LaunchedEffect(strings.language.code) { message = null }

    suspend fun refreshCollections() {
        cancellableRunCatching { api.listCollections() }.onSuccess { list ->
            collections = list
            readCache.save(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer()), list)
            if (selectedCollection == null || list.none { it.id == selectedCollection }) {
                selectedCollection = list.firstOrNull { it.editable }?.id
            }
        }.onFailure { if (collections.isEmpty()) message = strings.text(UiText.LOAD_COLLECTIONS_FAILED) }
    }
    suspend fun refreshMembers() {
        val id = selectedCollection ?: return
        cancellableRunCatching { api.listCollectionMembers(id) }
            .onSuccess { if (selectedCollection == id) members = it }
            .onFailure { if (selectedCollection == id) message = strings.text(UiText.LOAD_MEMBERS_FAILED) }
    }
    LaunchedEffect(api, active) { if (active) refreshCollections() }
    LaunchedEffect(api, active, selectedCollection, strings.language.code) { if (active) refreshMembers() }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(strings.text(UiText.COLLECTIONS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, modifier = Modifier.weight(1f).testTag("collection-name"), label = { Text(strings.text(UiText.NEW_COLLECTION)) }, singleLine = true)
                Button(onClick = {
                    focus.clearFocus(force = true)
                    memberBusy = true
                    scope.launch {
                        try {
                            cancellableRunCatching { api.createCollection(CreateCollectionRequestDto(name)) }
                                .onSuccess { created ->
                                    name = ""
                                    collections = listOf(created) + collections
                                    selectedCollection = created.id
                                    refreshCollections()
                                    message = strings.text(UiText.COLLECTION_CREATED)
                                }
                                .onFailure { message = strings.text(UiText.CREATE_COLLECTION_FAILED) }
                        } finally { memberBusy = false }
                    }
                }, enabled = name.isNotBlank() && !memberBusy, modifier = Modifier.testTag("collection-create")) { Text(strings.text(UiText.CREATE)) }
            }
            collections.forEach { collection ->
                val title = collection.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: collection.name
                val label = strings.text(UiText.COLLECTION_PROGRESS, title, collection.visitedCount, collection.memberCount)
                val tag = "collection-select-${collection.systemCode ?: collection.id}"
                if (selectedCollection == collection.id) Button(
                    onClick = { selectedCollection = collection.id },
                    modifier = Modifier.fillMaxWidth().testTag(tag)
                ) {
                    Text(label)
                } else OutlinedButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        message = null
                        selectedCollection = collection.id
                    },
                    enabled = !memberBusy,
                    modifier = Modifier.fillMaxWidth().testTag(tag)
                ) {
                    Text(label)
                }
            }
            if (selected != null && editable) {
                OutlinedTextField(memberQuery, { value ->
                    memberQuery = value
                    placeOptions = emptyList()
                    if (value.trim().length >= 2) scope.launch {
                        val trimmed = value.trim()
                        cancellableRunCatching { api.searchPlaces(trimmed) }
                            .onSuccess { if (selectedCollection == selected.id && memberQuery.trim().equals(trimmed, true)) placeOptions = it }
                            .onFailure {
                                val offline = placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed)
                                if (offline != null) {
                                    if (selectedCollection == selected.id && memberQuery.trim().equals(trimmed, true)) { placeOptions = offline; message = null }
                                } else if (selectedCollection == selected.id && memberQuery.trim().equals(trimmed, true)) message = strings.text(UiText.GENERIC_ERROR)
                            }
                    } else placeOptions = emptyList()
                }, modifier = Modifier.fillMaxWidth().testTag("collection-place-search"), label = { Text(strings.text(UiText.ADD_PLACE)) }, singleLine = true, enabled = !memberBusy)
                placeOptions.forEach { place ->
                    TextButton(
                        enabled = !memberBusy,
                        modifier = Modifier.testTag("collection-add-${place.geoEntityId}"),
                        onClick = {
                            val collectionId = selected.id
                            focus.clearFocus(force = true)
                            memberBusy = true
                            scope.launch {
                                try {
                                    cancellableRunCatching { api.addCollectionMember(collectionId, place.geoEntityId) }
                                        .onSuccess {
                                            refreshCollections()
                                            if (selectedCollection == collectionId) {
                                                memberQuery = ""; placeOptions = emptyList(); refreshMembers()
                                                message = strings.text(UiText.PLACE_ADDED, place.name)
                                            }
                                        }
                                        .onFailure { if (selectedCollection == collectionId) message = strings.text(UiText.ADD_MEMBER_FAILED) }
                                } finally { memberBusy = false }
                            }
                        }
                    ) { Text("+ ${place.name} · ${localizedEntityType(strings, place.entityType)}") }
                }
                if (members.isNotEmpty()) TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        editingMembers = !editingMembers
                    },
                    enabled = !memberBusy,
                    modifier = Modifier.align(Alignment.End).testTag("collection-edit-members")
                ) { Text(strings.text(if (editingMembers) UiText.DISMISS else UiText.EDIT)) }
            }
            if (selected != null) {
                val showMemberType = remember(members) { members.any { it.entityType != members.firstOrNull()?.entityType } }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    members.take(visibleCount).forEach { member ->
                        key(member.geoEntityId) {
                            CollectionMemberRow(
                                member = member,
                                showType = showMemberType,
                                onOpen = onOpenEntity?.let { open -> { focus.clearFocus(force = true); open(member.geoEntityId) } },
                                onRemove = if (editable && editingMembers) ({
                                    val id = selected.id
                                    focus.clearFocus(force = true)
                                    memberBusy = true
                                    scope.launch {
                                        try {
                                            cancellableRunCatching { api.removeCollectionMember(id, member.geoEntityId) }
                                                .onSuccess {
                                                    refreshCollections()
                                                    if (selectedCollection == id) refreshMembers()
                                                }
                                                .onFailure { if (selectedCollection == id) message = strings.text(UiText.REMOVE_MEMBER_FAILED) }
                                        } finally { memberBusy = false }
                                    }
                                }) else null,
                                removalEnabled = !memberBusy
                            )
                        }
                    }
                }
                if (members.size > visibleCount) TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        visibleCount += WORLD_SET_PAGE_SIZE
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("collection-more-members")
                ) { Text(strings.text(UiTextWorld.EXPLORE_SET_SHOW_MORE, members.size - visibleCount)) }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** A collectible first, with management actions confined to an explicit edit mode. */
@Composable
private fun CollectionMemberRow(
    member: CollectionMemberDto,
    showType: Boolean,
    onOpen: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    removalEnabled: Boolean
) {
    val strings = LocalUiStrings.current
    val status = strings.text(if (member.visited) UiText.VISITED else UiText.NOT_VISITED)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).heightIn(min = 64.dp)
                    .let { if (onOpen != null) it.clickable(onClick = onOpen) else it }
                    .testTag("collection-member-${member.geoEntityId}")
                    .semantics { stateDescription = status }
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (member.entityType == "ATTRACTION") {
                    PlaceArt(
                        artKey = member.artKey,
                        category = CollectibleCategory.fromPlaceCode(member.categoryCode) ?: CollectibleCategory.LANDMARK,
                        state = if (member.visited) InkState.INKED else InkState.GHOST,
                        size = 48.dp,
                        reducedMotion = true
                    )
                } else {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(entityTypeIcon(member.entityType), contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(member.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (showType) Text(
                        localizedEntityType(strings, member.entityType),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (member.visited) Icon(Icons.Filled.Check, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
            if (onRemove != null) IconButton(
                onClick = onRemove,
                enabled = removalEnabled,
                modifier = Modifier.testTag("collection-remove-${member.geoEntityId}")
            ) {
                Icon(Icons.Filled.Delete, contentDescription = "${strings.text(UiText.REMOVE)}: ${member.name}",
                    tint = MaterialTheme.colorScheme.error)
            }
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

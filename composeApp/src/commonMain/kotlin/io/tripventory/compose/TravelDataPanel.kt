package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.compose.explore.CollectionMemberMetadata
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
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.explore.CollectionPageControls
import io.tripventory.compose.explore.CollectionVisitMark
import io.tripventory.compose.explore.RelatedUnescoLabel
import io.tripventory.compose.explore.RelatedUnescoDetails
import io.tripventory.compose.explore.WorldSetProgressBar
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WORLD_SET_PAGE_SIZE
import io.tripventory.compose.explore.labelKey
import io.tripventory.compose.explore.setDisplayName
import io.tripventory.compose.explore.setEmblemCategory
import io.tripventory.compose.explore.tint
import io.tripventory.compose.explore.unescoKind
import io.tripventory.compose.icons.CollectibleEmblem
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
    onOpenEntity: ((String) -> Unit)? = null,
    showHeading: Boolean = true,
    representedSystemCodes: Set<String> = emptySet(),
    countriesByName: Map<String, CountryItemDto> = emptyMap()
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
    // World Sets already present in this screen are not repeated in the general picker.
    val availableCollections = collections.filterNot { it.systemCode?.let(representedSystemCodes::contains) == true }
    val selected = availableCollections.firstOrNull { it.id == selectedCollection }
    val editable = selected?.editable == true
    var choosing by remember(accountNamespace) { mutableStateOf(false) }
    var creating by remember(accountNamespace) { mutableStateOf(false) }
    var memberFilter by remember(accountNamespace, selectedCollection) { mutableStateOf("") }
    var membersLoaded by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    var memberQuery by remember(accountNamespace, selectedCollection) { mutableStateOf("") }
    var placeOptions by remember(accountNamespace, selectedCollection) { mutableStateOf(emptyList<PlaceDto>()) }
    var members by remember(accountNamespace, selectedCollection) { mutableStateOf(emptyList<CollectionMemberDto>()) }
    var memberPageCursors by remember(accountNamespace, selectedCollection, strings.language.code) { mutableStateOf(listOf<String?>(null)) }
    var memberNextCursor by remember(accountNamespace, selectedCollection, strings.language.code) { mutableStateOf<String?>(null) }
    var memberReload by remember(accountNamespace, selectedCollection) { mutableStateOf(0) }
    val memberPageStart = remember(accountNamespace, selectedCollection) { BringIntoViewRequester() }
    var scrollToMemberPage by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    var editingMembers by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    var memberBusy by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var memberLoadError by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    var memberLoadVersion by remember(accountNamespace, selectedCollection) { mutableStateOf(0) }
    var collectionsLoadVersion by remember(accountNamespace) { mutableStateOf(0) }
    LaunchedEffect(strings.language.code) { message = null }

    suspend fun refreshCollections() {
        val version = ++collectionsLoadVersion
        cancellableRunCatching { api.listCollections() }.onSuccess { list ->
            if (version == collectionsLoadVersion) {
                collections = list
                readCache.save(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer()), list)
                if (selectedCollection == null || list.none { it.id == selectedCollection }) {
                    selectedCollection = list.firstOrNull { it.editable }?.id
                }
            }
        }.onFailure { if (version == collectionsLoadVersion && collections.isEmpty()) message = strings.text(UiText.LOAD_COLLECTIONS_FAILED) }
    }
    fun requestMemberPage(cursors: List<String?> = listOf(null), scrollToStart: Boolean = false) {
        // Invalidate immediately, before the next effect starts, so a late reply cannot restore old rows.
        memberLoadVersion++
        memberPageCursors = cursors
        scrollToMemberPage = scrollToStart
        // Keep the last successful rows visible until the requested page replaces them.
        membersLoaded = false
        memberLoadError = false
        memberReload++
    }

    LaunchedEffect(api, active) { if (active) refreshCollections() }
    LaunchedEffect(api, active, selected?.id, memberFilter, memberPageCursors, memberReload, strings.language.code) {
        val id = selected?.id ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        val version = ++memberLoadVersion
        val cursor = memberPageCursors.last()
        val query = memberFilter.trim()
        membersLoaded = false
        memberLoadError = false
        if (query.isNotEmpty()) delay(250)
        cancellableRunCatching { api.collectionMembersPage(id, cursor, query, WORLD_SET_PAGE_SIZE) }
            .onSuccess { page ->
                if (selectedCollection == id && version == memberLoadVersion) {
                    members = page.items
                    memberNextCursor = page.nextCursor
                    membersLoaded = true
                }
            }
            .onFailure { error ->
                if (selectedCollection == id && version == memberLoadVersion) {
                    // A rejected cursor can no longer be retried after a membership change.
                    // Retry without it once; a failure on the first page remains a normal error.
                    if (cursor != null && error is ApiCallException && error.statusCode == 400) {
                        refreshCollections()
                        if (selectedCollection == id && version == memberLoadVersion) {
                            requestMemberPage(scrollToStart = scrollToMemberPage)
                        }
                    } else {
                        memberLoadError = true
                    }
                }
            }
    }
    LaunchedEffect(membersLoaded, memberReload, scrollToMemberPage, choosing, active) {
        if (active && !choosing && membersLoaded && scrollToMemberPage && members.isNotEmpty()) {
            memberPageStart.bringIntoView()
            scrollToMemberPage = false
        }
    }
    LaunchedEffect(representedSystemCodes, availableCollections, selectedCollection) {
        if (selectedCollection != null && collections.any { it.id == selectedCollection } && selected == null) {
            selectedCollection = availableCollections.firstOrNull { it.editable }?.id
        }
    }
    LaunchedEffect(api, active, selected?.id, memberQuery, editable, choosing, memberBusy) {
        val id = selected?.id
        val trimmed = memberQuery.trim()
        if (!active || !editable || choosing || memberBusy || id == null || trimmed.length < 2) return@LaunchedEffect
        delay(250)
        cancellableRunCatching { api.searchPlaces(trimmed) }
            .onSuccess { if (selectedCollection == id && memberQuery.trim().equals(trimmed, true)) placeOptions = it }
            .onFailure {
                val offline = placeCatalogue?.takeIf { it.isAvailable() }?.searchPlaceDtos(trimmed)
                if (selectedCollection == id && memberQuery.trim().equals(trimmed, true)) {
                    if (offline != null) { placeOptions = offline; message = null }
                    else message = strings.text(UiText.GENERIC_ERROR)
                }
            }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showHeading) Text(strings.text(UiText.COLLECTIONS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); creating = !creating },
                    enabled = !memberBusy,
                    modifier = Modifier.testTag("collection-new-toggle")
                ) {
                    if (!creating) Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(strings.text(if (creating) UiText.COMMON_CANCEL else UiText.NEW_COLLECTION),
                        modifier = Modifier.padding(start = if (creating) 0.dp else 6.dp))
                }

            }
            if (creating) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it }, modifier = Modifier.weight(1f).testTag("collection-name"), label = { Text(strings.text(UiText.NEW_COLLECTION)) }, singleLine = true, enabled = !memberBusy)
                Button(onClick = {
                    focus.clearFocus(force = true)
                    memberBusy = true
                    scope.launch {
                        try {
                            cancellableRunCatching { api.createCollection(CreateCollectionRequestDto(name)) }
                                .onSuccess { created ->
                                    name = ""
                                    creating = false
                                    choosing = false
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
            if (selected != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    CollectionChoice(
                        collection = selected,
                        selected = true,
                        enabled = !memberBusy,
                        onClick = { focus.clearFocus(force = true); choosing = !choosing },
                        showArrow = true,
                        modifier = Modifier.weight(1f).testTag("collection-picker")
                    )
                    if (editable && !choosing && (selected.memberCount > 0 || editingMembers)) {
                        FilledTonalButton(
                            onClick = {
                                focus.clearFocus(force = true)
                                message = null
                                editingMembers = !editingMembers
                            },
                            enabled = !memberBusy,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("collection-edit-members")
                        ) {
                            Icon(if (editingMembers) Icons.Filled.Check else Icons.Filled.Edit,
                                contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(strings.text(if (editingMembers) UiText.DONE else UiText.EDIT),
                                modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
            if (selected == null || choosing) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 640.dp) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableCollections.filter { it.id != selectedCollection }.chunked(columns).forEach { group ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { collection ->
                                    CollectionChoice(
                                        collection = collection,
                                        selected = false,
                                        enabled = !memberBusy,
                                        onClick = {
                                            focus.clearFocus(force = true)
                                            message = null
                                            selectedCollection = collection.id
                                            choosing = false
                                            creating = false
                                        },
                                        modifier = Modifier.weight(1f).testTag("collection-select-${collection.systemCode ?: collection.id}")
                                    )
                                }
                                if (group.size < columns) Box(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (selected != null && editable && !choosing) {
                CollectionSearchField(memberQuery, { value ->
                    memberQuery = value
                    placeOptions = emptyList()
                }, strings.text(UiText.ADD_PLACE), "collection-place-search", !memberBusy)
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
                                                memberQuery = ""; placeOptions = emptyList(); requestMemberPage()
                                                message = strings.text(UiText.PLACE_ADDED, place.name)
                                            }
                                        }
                                        .onFailure { if (selectedCollection == collectionId) message = strings.text(UiText.ADD_MEMBER_FAILED) }
                                } finally { memberBusy = false }
                            }
                        }
                    ) { Text("+ ${place.name} · ${localizedEntityType(strings, place.entityType)}") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (selected != null && !choosing) {
                if (selected.memberCount > WORLD_SET_PAGE_SIZE || memberFilter.isNotBlank()) CollectionSearchField(
                    value = memberFilter,
                    onValueChange = { memberFilter = it.take(160); requestMemberPage() },
                    label = strings.text(UiText.SEARCH_PLACE),
                    tag = "collection-filter-members",
                    enabled = !memberBusy
                )
                if (memberLoadError) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.text(UiText.LOAD_MEMBERS_FAILED), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { requestMemberPage(memberPageCursors, scrollToMemberPage) }, enabled = !memberBusy) { Text(strings.text(UiText.STATE_RETRY)) }
                } else if (!membersLoaded) Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodyMedium)
                if (membersLoaded && !memberLoadError && members.isEmpty()) Text(
                    strings.text(UiText.STATE_EMPTY), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (membersLoaded && (memberPageCursors.size > 1 || memberNextCursor != null)) {
                    CollectionPageControls(
                        offset = (memberPageCursors.size - 1) * WORLD_SET_PAGE_SIZE,
                        count = members.size,
                        total = selected.memberCount.takeIf { memberFilter.isBlank() },
                        previousTag = "collection-previous-members",
                        nextTag = "collection-more-members",
                        onPrevious = if (memberPageCursors.size > 1 && !memberBusy) ({
                            focus.clearFocus(force = true)
                            requestMemberPage(memberPageCursors.dropLast(1))
                        }) else null,
                        onNext = memberNextCursor?.takeUnless { memberBusy }?.let { cursor ->
                            { focus.clearFocus(force = true); requestMemberPage(memberPageCursors + cursor) }
                        }
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 840.dp && members.size > 1) 2 else 1
                    var relatedExpandedId by remember(selected.id, members.map { it.geoEntityId }) { mutableStateOf<String?>(null) }
                    val toggleRelated: (String) -> Unit = { id ->
                        relatedExpandedId = if (relatedExpandedId == id) null else id
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        members.chunked(columns).forEachIndexed { index, group ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).let { if (index == 0) it.bringIntoViewRequester(memberPageStart) else it },
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { member ->
                                    key(member.geoEntityId) {
                                        CollectionMemberRow(
                                            member = member,
                                            showType = member.entityType != "ATTRACTION",
                                            countriesByName = countriesByName,
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                            onOpen = onOpenEntity?.let { open -> { focus.clearFocus(force = true); open(member.geoEntityId) } },
                                            onRemove = if (editable && editingMembers) ({
                                                val id = selected.id
                                                focus.clearFocus(force = true)
                                                memberBusy = true
                                                scope.launch {
                                                    try {
                                                        cancellableRunCatching { api.removeCollectionMember(id, member.geoEntityId) }
                                                            .onSuccess {
                                                                if (selectedCollection == id) {
                                                                    if (selected.memberCount <= 1) editingMembers = false
                                                                    members = members.filterNot { it.geoEntityId == member.geoEntityId }
                                                                    requestMemberPage()
                                                                }
                                                                refreshCollections()
                                                            }
                                                            .onFailure { if (selectedCollection == id) message = strings.text(UiText.REMOVE_MEMBER_FAILED) }
                                                    } finally { memberBusy = false }
                                                }
                                            }) else null,
                                            removalEnabled = !memberBusy,
                                            relatedExpanded = member.geoEntityId == relatedExpandedId,
                                            onToggleRelated = { toggleRelated(member.geoEntityId) }
                                        )
                                    }
                                }
                                if (group.size < columns) Box(Modifier.weight(1f))
                            }
                            group.firstOrNull { it.geoEntityId == relatedExpandedId && it.unescoKind == null &&
                                unescoKind(it.relatedUnescoKind) != null && it.relatedUnescoRefs.isNotEmpty() }?.let { member ->
                                RelatedUnescoDetails(
                                    member.name, member.relatedUnescoRefs, member.relatedUnescoLabels,
                                    "collection-${member.geoEntityId}", onClose = { toggleRelated(member.geoEntityId) },
                                    kind = unescoKind(member.relatedUnescoKind)
                                )
                            }
                        }
                    }
                }
                if (membersLoaded && (memberPageCursors.size > 1 || memberNextCursor != null)) {
                    CollectionPageControls(
                        offset = (memberPageCursors.size - 1) * WORLD_SET_PAGE_SIZE,
                        count = members.size,
                        total = selected.memberCount.takeIf { memberFilter.isBlank() },
                        previousTag = "collection-previous-footer-members",
                        nextTag = "collection-more-footer-members",
                        onPrevious = if (memberPageCursors.size > 1 && !memberBusy) ({
                            focus.clearFocus(force = true)
                            requestMemberPage(memberPageCursors.dropLast(1), scrollToStart = true)
                        }) else null,
                        onNext = memberNextCursor?.takeUnless { memberBusy }?.let { cursor ->
                            { focus.clearFocus(force = true); requestMemberPage(memberPageCursors + cursor, scrollToStart = true) }
                        }
                    )
                }
            }
        }
    }
}

/** Match the filled pill search treatment in Explore; the input remains a real accessible text field. */
@Composable
private fun CollectionSearchField(value: String, onValueChange: (String) -> Unit, label: String, tag: String, enabled: Boolean) {
    val strings = LocalUiStrings.current
    TextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        placeholder = { Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1) },
        textStyle = MaterialTheme.typography.bodyMedium,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
        trailingIcon = if (value.isNotEmpty()) ({
            IconButton(onClick = { onValueChange("") }, enabled = enabled) {
                Icon(Icons.Filled.Clear, contentDescription = strings.text(UiText.DISMISS), modifier = Modifier.size(18.dp))
            }
        }) else null,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent
        ),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .semantics { contentDescription = label }.testTag(tag)
    )
}

@Composable
private fun CollectionChoice(
    collection: CollectionDto,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showArrow: Boolean = false
) {
    val strings = LocalUiStrings.current
    val title = when (val code = collection.systemCode) {
        "WORLD_UNESCO", "WORLD_ICONS_250", "TOP_1000_SIGHTS", "WORLD_ISLANDS",
        "WORLD_NATIONAL_PARKS", "WORLD_PEAKS_VOLCANOES", "WORLD_WATERFALLS_CAVES_DESERTS" -> setDisplayName(code)
        else -> collection.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: collection.name
    }
    val tint = MaterialTheme.colorScheme.primary
    Surface(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { stateDescription = strings.text(UiText.COLLECTION_PROGRESS, title, collection.visitedCount, collection.memberCount) },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)) else null
    ) {
        Row(
            Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                if (collection.editable) Icon(StatIcons.Favorite, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                else CollectibleEmblem(setEmblemCategory(collection.systemCode.orEmpty()), tint, Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("${collection.visitedCount} / ${collection.memberCount}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (selected && collection.memberCount > 0) WorldSetProgressBar(
                    collection.visitedCount.toFloat() / collection.memberCount, tint
                )
            }
            if (showArrow) Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = tint)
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
    removalEnabled: Boolean,
    modifier: Modifier = Modifier,
    relatedExpanded: Boolean = false,
    onToggleRelated: () -> Unit = {},
    countriesByName: Map<String, CountryItemDto> = emptyMap()
) {
    val strings = LocalUiStrings.current
    val status = strings.text(if (member.visited) UiText.VISITED else UiText.NOT_VISITED)
    var published by remember(member.artKey) { mutableStateOf(false) }
    val relatedKind = unescoKind(member.relatedUnescoKind).takeIf { member.unescoKind == null && member.relatedUnescoRefs.isNotEmpty() }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (member.visited) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
            else MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).heightIn(min = 64.dp)
                    .let { if (onOpen != null) it.clickable(role = Role.Button, onClick = onOpen) else it }
                    .testTag("collection-member-row-${member.geoEntityId}${if (published) "-published" else ""}")
                    .semantics { stateDescription = status }
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CollectionArtwork(member.artKey, member.categoryCode, unescoKind(member.unescoKind ?: member.relatedUnescoKind),
                    member.visited, member.entityType, onPublishedArt = { published = it },
                    thumbnailCategoryCode = member.thumbnailCategoryCode)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(member.name, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Medium)
                    val kind = unescoKind(member.unescoKind)
                    val classification = if (kind != null) "UNESCO · ${strings.text(kind.labelKey())}"
                        else if (relatedKind == null && showType) localizedEntityType(strings, member.entityType) else null
                    CollectionMemberMetadata(
                        detail = listOfNotNull(member.countryName?.takeIf { it.isNotBlank() }, classification)
                            .joinToString(" · ").ifBlank { null },
                        countryName = member.countryName,
                        countriesByName = countriesByName
                    )
                }
                if (member.visited) CollectionVisitMark()
            }
            if (relatedKind != null) {
                RelatedUnescoLabel(relatedKind, member.relatedUnescoRefs, relatedExpanded,
                    "collection-${member.geoEntityId}", onToggleRelated,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).widthIn(max = 112.dp))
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

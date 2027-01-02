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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.compose.explore.CollectionMemberMetadata
import io.tripventory.compose.explore.CollectionSightScore
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CreateCollectionRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.serialization.encodeToString
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.explore.CollectionPageControls
import io.tripventory.compose.explore.CollectionVisitMark
import io.tripventory.compose.explore.RelatedUnescoLabel
import io.tripventory.compose.explore.RelatedUnescoDetails
import io.tripventory.compose.explore.SeasonalTimingSummaryStrip
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.experience.TripTimingAdvisor
import io.tripventory.shared.experience.TripTimingPlace
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import io.tripventory.compose.explore.WorldSetProgressBar
import io.tripventory.compose.explore.WORLD_SET_PAGE_SIZE
import io.tripventory.compose.explore.labelKey
import io.tripventory.compose.explore.setDisplayName
import io.tripventory.compose.explore.setEmblemCategory
import io.tripventory.compose.explore.tint
import io.tripventory.compose.explore.unescoKind
import io.tripventory.compose.icons.CollectibleEmblem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
                            PlacesSection.VISITS -> VisitHistoryCard(api, offlineOutbox, accountNamespace, section == selectedSection, rememberOfflineReadCache(accountNamespace), refreshOfflineQueue = refreshOfflineQueue)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionsCard(
    api: TravelDataApi,
    accountNamespace: String,
    active: Boolean,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    onOpenEntity: ((String) -> Unit)? = null,
    showHeading: Boolean = true,
    representedSystemCodes: Set<String> = emptySet(),
    countriesByName: Map<String, CountryItemDto> = emptyMap(),
    sightScores: Map<String, io.tripventory.shared.api.SightScore> = emptyMap(),
    canBrowseSystemSet: (String) -> Boolean = { false },
    onBrowseSystemSet: ((String, io.tripventory.compose.explore.SetMemberFilter) -> Unit)? = null,
    evidenceReturnMemory: io.tripventory.compose.explore.EvidenceReturnMemory? = null,
    onOpenEvidenceTarget: ((io.tripventory.shared.api.EvidenceTargetDto, io.tripventory.compose.explore.EvidenceReturnContext) -> Unit)? = null,
    onSystemCollections: ((Map<String, String>) -> Unit)? = null,
    onLayoutSettled: ((Boolean) -> Unit)? = null,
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
    LaunchedEffect(collections) {
        onSystemCollections?.invoke(collections.filter { it.kind == "SYSTEM_SET" }.mapNotNull { item ->
            item.systemCode?.let { it to item.id }
        }.toMap())
    }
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
    var collectionsListSettled by remember(accountNamespace, active, api) { mutableStateOf(false) }
    var memberSummaries by remember(accountNamespace, selectedCollection) { mutableStateOf<Map<String, ExperienceSummaryDto?>>(emptyMap()) }
    val defaultTimingMonth = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()).monthNumber }
    var selectedTimingMonth by remember(accountNamespace, selectedCollection) { mutableStateOf<Int?>(defaultTimingMonth) }
    var receiptOpen by remember(accountNamespace, selectedCollection) { mutableStateOf(false) }
    LaunchedEffect(strings.language.code) { message = null }

    suspend fun refreshCollections() {
        val version = ++collectionsLoadVersion
        collectionsListSettled = false
        cancellableRunCatching { api.listCollections() }.onSuccess { list ->
            if (version == collectionsLoadVersion) {
                collections = list
                readCache.save(OfflineReadCache.KEY_COLLECTIONS, ListSerializer(CollectionDto.serializer()), list)
                if (selectedCollection == null || list.none { it.id == selectedCollection }) {
                    selectedCollection = list.firstOrNull { it.editable }?.id
                }
            }
        }.onFailure { if (version == collectionsLoadVersion && collections.isEmpty()) message = strings.text(UiText.LOAD_COLLECTIONS_FAILED) }
        if (version == collectionsLoadVersion) collectionsListSettled = true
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
    val timingSnapshotRevision = placeCatalogue?.snapshotUpdates?.collectAsState()?.value
    var summariesSettled by remember(members, placeCatalogue, timingSnapshotRevision, selectedCollection) { mutableStateOf(false) }
    LaunchedEffect(members, placeCatalogue, timingSnapshotRevision) {
        val catalogue = placeCatalogue
        if (catalogue == null || members.isEmpty()) {
            memberSummaries = emptyMap()
        } else {
            val entries = cancellableRunCatching { catalogue.findByIds(members.map { it.geoEntityId }.toSet()) }
                .getOrDefault(emptyList())
            memberSummaries = entries.associate { it.geoEntityId to it.explore?.experience }
        }
        summariesSettled = true
    }
    // Country Log is below this card. Its anchor must wait for the real list,
    // selected member page and the derived timing row, including empty/error.
    val layoutSettled = active && collectionsListSettled &&
        (selected == null || memberLoadError || (membersLoaded && (members.isEmpty() || summariesSettled)))
    val latestLayoutSettled by androidx.compose.runtime.rememberUpdatedState(onLayoutSettled)
    LaunchedEffect(active, layoutSettled, accountNamespace) {
        latestLayoutSettled?.invoke(layoutSettled)
    }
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
    LaunchedEffect(active, evidenceReturnMemory, availableCollections, selectedCollection) {
        if (!active) return@LaunchedEffect
        val context = evidenceReturnMemory?.peekRestore() ?: return@LaunchedEffect
        val id = context.setId ?: return@LaunchedEffect
        if (context.memberEntityId != null || availableCollections.none { it.id == id }) return@LaunchedEffect
        // receiptOpen is keyed by selection, so consume only after the restored selection is composed.
        if (selectedCollection != id) selectedCollection = id
        else if (evidenceReturnMemory.consumeReceiptForSet(id)) {
            choosing = false
            receiptOpen = true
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
            val mapScope = selected?.takeIf { !choosing && it.kind == "SYSTEM_SET" }
                ?.systemCode?.takeIf(canBrowseSystemSet)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (mapScope != null && onBrowseSystemSet != null) {
                    io.tripventory.compose.explore.ExploreSetMapActions(mapScope) { filter ->
                        onBrowseSystemSet(mapScope, filter)
                    }
                }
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
                if (selected.memberCount > 0 && selected.visitedCount == selected.memberCount && !choosing) {
                    TextButton(
                        onClick = { focus.clearFocus(force = true); receiptOpen = !receiptOpen },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("collection-receipt-${selected.id}"),
                    ) {
                        Text(strings.text(UiTextEvidence.RECEIPT_OPEN))
                    }
                }
                if (receiptOpen && selected.memberCount > 0 && selected.visitedCount == selected.memberCount) {
                    io.tripventory.compose.explore.SetCompletionReceiptSheet(
                        api = api,
                        collectionId = selected.id,
                        setTitle = selected.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: selected.name,
                        reloadKey = memberReload,
                        onOpenTarget = { target ->
                            onOpenEvidenceTarget?.invoke(
                                target,
                                io.tripventory.compose.explore.EvidenceReturnContext(
                                    returnRoute = io.tripventory.shared.domain.AppRoute.Explore("collections"),
                                    setId = selected.id,
                                ),
                            )
                        },
                        onClose = { receiptOpen = false },
                    )
                }
            }
            if (selected == null || choosing) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 640.dp) 2 else 1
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
                        modifier = Modifier.testTag("collection-add-${place.geoEntityId}")
                            .then(collectionActionLayout("collection-add-${place.geoEntityId}"))
                            .then(seasonalCollectionOptionLayoutEvidence(place.geoEntityId)),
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
                val showSearch = selected.memberCount > WORLD_SET_PAGE_SIZE || memberFilter.isNotBlank()
                val showPager = membersLoaded && (memberPageCursors.size > 1 || memberNextCursor != null)
                val search: @Composable () -> Unit = {
                    CollectionSearchField(
                        value = memberFilter,
                        onValueChange = { memberFilter = it.take(160); requestMemberPage() },
                        label = strings.text(UiTextWorld.EXPLORE_MAP_SEARCH_COMPACT),
                        tag = "collection-filter-members",
                        enabled = !memberBusy
                    )
                }
                val pager: @Composable () -> Unit = {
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
                if (showSearch || showPager) BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 680.dp
                    if (wide && showSearch) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)) { search() }
                            Box(Modifier.weight(0.55f)) { if (showPager) pager() }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            if (showSearch) search()
                            if (showPager) pager()
                        }
                    }
                }
                if (memberLoadError) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.text(UiText.LOAD_MEMBERS_FAILED), modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { requestMemberPage(memberPageCursors, scrollToMemberPage) }, enabled = !memberBusy) { Text(strings.text(UiText.STATE_RETRY)) }
                } else if (!membersLoaded) Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodyMedium)
                if (membersLoaded && !memberLoadError && members.isEmpty()) Text(
                    strings.text(UiText.STATE_EMPTY), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (membersLoaded && !memberLoadError && members.isNotEmpty()) {
                    val timingAdvice = remember(members, memberSummaries, selectedTimingMonth) {
                        TripTimingAdvisor.assess(
                            places = members.map { TripTimingPlace(it.geoEntityId, it.name, memberSummaries[it.geoEntityId]) },
                            selectedMonth = selectedTimingMonth,
                        )
                    }
                    SeasonalTimingSummaryStrip(
                        advice = timingAdvice,
                        tagPrefix = "collection",
                        partialScope = memberFilter.isNotBlank() || memberNextCursor != null ||
                            memberPageCursors.size > 1 || members.size < selected.memberCount,
                        selectedMonth = selectedTimingMonth,
                        onSelectMonth = { selectedTimingMonth = it },
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val scaledWidth = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val columns = if (scaledWidth >= 780.dp && members.size > 1) 2 else 1
                    val stackActions = scaledWidth / columns.toFloat() < 400.dp
                    var relatedExpandedId by remember(selected.id, members.map { it.geoEntityId }) { mutableStateOf<String?>(null) }
                    val toggleRelated: (String) -> Unit = { id ->
                        relatedExpandedId = if (relatedExpandedId == id) null else id
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        members.chunked(columns).forEachIndexed { index, group ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).let { if (index == 0) it.bringIntoViewRequester(memberPageStart) else it },
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { member ->
                                    key(member.geoEntityId) {
                                        CollectionMemberRow(
                                            member = member,
                                            stackActions = stackActions,
                                            showType = member.entityType != "ATTRACTION",
                                            score = sightScores[member.geoEntityId].takeIf { member.entityType == "ATTRACTION" },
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
/** Local-only Compose geometry for physical browser test input. The bridge never records text or account state. */
@Composable
internal fun collectionActionLayout(tag: String): Modifier {
    if (!platformIsDevEnvironment()) return Modifier
    val density = LocalDensity.current.density
    DisposableEffect(tag) {
        onDispose { platformRecordOverviewDisclosureLayout(tag, 0.0, 0.0, 0.0, 0.0) }
    }
    return Modifier.onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            val point = coordinates.positionInWindow()
            platformRecordOverviewDisclosureLayout(tag,
                (point.x / density).toDouble(), (point.y / density).toDouble(),
                (coordinates.size.width / density).toDouble(), (coordinates.size.height / density).toDouble())
        }
    }
}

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
            .then(if (tag == "collection-place-search") collectionActionLayout(tag) else Modifier)
    )
}

/** Only public fixture IDs and geometry, never a private collection ID, title or query. */
@Composable
private fun seasonalCollectionOptionLayoutEvidence(publicEntityId: String): Modifier {
    if (!platformIsDevEnvironment() || publicEntityId !in setOf(
            "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c", "e2a21283-f9b7-26e7-864c-b426d39a2a7e",
        )) return Modifier
    val density = LocalDensity.current.density
    DisposableEffect(publicEntityId) {
        onDispose { platformRecordSeasonalCollectionOptionLayout(publicEntityId, 0.0, 0.0, 0.0, 0.0) }
    }
    return Modifier.onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) {
            val point = coordinates.positionInWindow()
            platformRecordSeasonalCollectionOptionLayout(
                publicEntityId, (point.x / density).toDouble(), (point.y / density).toDouble(),
                (coordinates.size.width / density).toDouble(), (coordinates.size.height / density).toDouble(),
            )
        }
    }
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
    // Record only this public picker tile in the local browser. Its real placement can
    // move during deferred collection-anchor hydration while the native mirror lags.
    val density = LocalDensity.current.density
    val layoutEvidence = if (!selected && collection.systemCode == "WORLD_NATIONAL_PARKS" && platformIsDevEnvironment()) {
        DisposableEffect(Unit) {
            onDispose { platformRecordNationalParksChoiceLayout(0.0, 0.0, 0.0, 0.0) }
        }
        Modifier.onGloballyPositioned { coordinates ->
            if (coordinates.isAttached) {
                val point = coordinates.positionInWindow()
                platformRecordNationalParksChoiceLayout(
                    (point.x / density).toDouble(), (point.y / density).toDouble(),
                    (coordinates.size.width / density).toDouble(), (coordinates.size.height / density).toDouble(),
                )
            }
        }
    } else Modifier
    Surface(
        modifier = modifier.fillMaxWidth().then(layoutEvidence).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
                Text(title, style = if (selected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold)
                Text("${collection.visitedCount} / ${collection.memberCount}", style = MaterialTheme.typography.labelLarge,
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
    stackActions: Boolean,
    showType: Boolean,
    score: io.tripventory.shared.api.SightScore?,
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
        val actions: @Composable () -> Unit = {
            if (relatedKind != null) {
                RelatedUnescoLabel(relatedKind, member.relatedUnescoRefs, relatedExpanded,
                    "collection-${member.geoEntityId}", onToggleRelated,
                    modifier = Modifier.padding(4.dp).let { if (stackActions) it else it.widthIn(max = 112.dp) })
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
        Column(Modifier.fillMaxWidth().padding(end = 4.dp), verticalArrangement = Arrangement.Center) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = 76.dp)
                        .let { if (onOpen != null) it.clickable(role = Role.Button, onClick = onOpen) else it }
                        .testTag("collection-member-row-${member.geoEntityId}${if (published) "-published" else ""}")
                        .semantics { stateDescription = status }
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CollectionArtwork(member.artKey, member.categoryCode, unescoKind(member.unescoKind ?: member.relatedUnescoKind),
                        member.visited, member.entityType, onPublishedArt = { published = it },
                        thumbnailCategoryCode = member.thumbnailCategoryCode)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(member.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val kind = unescoKind(member.unescoKind)
                        val classification = if (kind != null) "UNESCO · ${strings.text(kind.labelKey())}"
                            else if (relatedKind == null && showType) localizedEntityType(strings, member.entityType) else null
                        CollectionMemberMetadata(
                            detail = listOfNotNull(member.countryName?.takeIf { it.isNotBlank() }, classification)
                                .joinToString(if (member.countryName?.contains(',') == true) "\n" else " · ").ifBlank { null },
                            countryName = member.countryName,
                            countriesByName = countriesByName
                        )
                        score?.let { CollectionSightScore(it) }
                    }
                    if (member.visited) CollectionVisitMark()
                }
                if (!stackActions) actions()
            }
            if (stackActions && (relatedKind != null || onRemove != null)) {
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) { actions() }
            }
        }
    }
}

package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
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
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.CsvRowDecisionDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.serialization.encodeToString
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class PlacesSection {
    COUNTRIES,
    VISITS,
    COLLECTIONS,
    IMPORT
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
    /** Address of the shown section (`countries`, `visits`, `collections`, `import`); null means the first. */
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
        androidx.compose.material3.ScrollableTabRow(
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
                                PlacesSection.COUNTRIES -> strings.text(UiText.COUNTRY_LOG)
                                PlacesSection.VISITS -> strings.text(UiText.VISIT_HISTORY)
                                PlacesSection.COLLECTIONS -> strings.text(UiText.COLLECTIONS)
                                PlacesSection.IMPORT -> strings.text(UiText.IMPORT_FLIGHTS)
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
                            PlacesSection.VISITS -> VisitHistoryCard(api, offlineOutbox, accountNamespace, section == selectedSection, refreshOfflineQueue)
                            PlacesSection.COLLECTIONS -> CollectionsCard(api, accountNamespace, section == selectedSection)
                            PlacesSection.IMPORT -> CsvFlightImportCard(api)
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
private fun CsvFlightImportCard(api: TravelDataApi) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var csvText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<CsvImportPreviewDto?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(strings.language.code) { message = null }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.text(UiText.IMPORT_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(strings.text(UiText.CSV_REQUIRED), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = csvText,
                onValueChange = { csvText = it },
                modifier = Modifier.fillMaxWidth().testTag("flight-csv-input"),
                label = { Text(strings.text(UiText.CSV_CONTENT)) },
                placeholder = { Text("flight_number,origin_iata,destination_iata,...") },
                minLines = 4,
                maxLines = 8
            )
            Button(
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        runCatching { api.previewFlightCsv(csvText) }
                            .onSuccess { preview = it; message = strings.text(UiText.PREVIEW_CREATED) }
                            .onFailure { message = strings.text(UiText.PREVIEW_FAILED) }
                        busy = false
                    }
                },
                enabled = !busy && csvText.isNotBlank(),
                modifier = Modifier.fillMaxWidth().testTag("flight-csv-preview")
            ) { Text(if (busy) strings.text(UiText.WORKING) else strings.text(UiText.PREVIEW_CSV)) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            preview?.let { current ->
                Text(strings.text(UiText.BATCH, current.batchId.take(8), localizedCsvStatus(strings, current.status)), fontWeight = FontWeight.SemiBold)
                current.rows.forEach { row ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(strings.text(UiText.ROW, row.rowNumber, row.flightNumber ?: strings.text(UiText.NO_FLIGHT_NUMBER), localizedCsvStatus(strings, row.state)), fontWeight = FontWeight.SemiBold)
                            Text(row.originalRow, style = MaterialTheme.typography.bodySmall)
                            row.issues.forEach { issue ->
                                Text(UiStrings.csvIssue(strings, issue.code, issue.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            if (row.state == "REQUIRES_REVIEW") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { api.reviewFlightCsv(current.batchId, CsvReviewRequestDto(listOf(CsvRowDecisionDto(row.rowNumber, true)))) }
                                                .onSuccess { preview = it }
                                                .onFailure { message = strings.text(UiText.KEEP_ROW_FAILED) }
                                        }
                                    }) { Text(strings.text(UiText.KEEP_ROW)) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            runCatching { api.reviewFlightCsv(current.batchId, CsvReviewRequestDto(listOf(CsvRowDecisionDto(row.rowNumber, false)))) }
                                                .onSuccess { preview = it }
                                                .onFailure { message = strings.text(UiText.SKIP_ROW_FAILED) }
                                        }
                                    }) { Text(strings.text(UiText.SKIP_ROW)) }
                                }
                            }
                        }
                    }
                }
                val readyCount = current.rows.count { it.state == "READY" }
                Button(
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { api.commitFlightCsv(current.batchId) }
                                .onSuccess { preview = it; message = strings.text(UiText.IMPORT_COMMITTED) }
                                .onFailure { message = strings.text(UiText.IMPORT_FAILED) }
                            busy = false
                        }
                    },
                    enabled = !busy && readyCount > 0 && current.status != "COMMITTED",
                    modifier = Modifier.fillMaxWidth().testTag("flight-csv-commit")
                ) { Text(strings.text(UiText.IMPORT_REVIEWED, readyCount)) }
            }
        }
    }
}

@Composable
private fun VisitHistoryCard(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    active: Boolean,
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = remember(accountNamespace) { OfflineReadCache(namespace = accountNamespace) }
    var query by remember { mutableStateOf("") }
    var places by remember { mutableStateOf(emptyList<PlaceDto>()) }
    var selected by remember { mutableStateOf<PlaceDto?>(null) }
    var precision by remember { mutableStateOf("EXACT_DAY") }
    var startsOn by remember { mutableStateOf("") }
    var endsOn by remember { mutableStateOf("") }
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
    LaunchedEffect(strings.language.code) { message = null }

    suspend fun refreshTimeline() {
        runCatching { api.listVisitTimeline() }.onSuccess {
            timeline = it
            readCache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), it)
        }.onFailure { if (timeline.isEmpty()) message = strings.text(UiText.LOAD_VISITS_FAILED) }
    }
    LaunchedEffect(api, active) { if (active) refreshTimeline() }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(strings.text(UiText.VISIT_HISTORY), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            OutlinedTextField(query, { value ->
                query = value; selected = null
                if (value.trim().length >= 2) scope.launch {
                    runCatching { api.searchPlaces(value.trim()) }.onSuccess { places = it }.onFailure { message = strings.text(UiText.GENERIC_ERROR) }
                } else places = emptyList()
            }, modifier = Modifier.fillMaxWidth().testTag("visit-place-search"), label = { Text(strings.text(UiText.SEARCH_PLACE)) }, singleLine = true)
            places.forEach { place ->
                TextButton(onClick = { selected = place; query = place.name; places = emptyList() }) {
                    Text("${place.name} · ${localizedEntityType(strings, place.entityType)}")
                }
            }
            selected?.let { Text(strings.text(UiText.SELECTED, it.name), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
            Text(strings.text(UiText.DATE_PRECISION), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("EXACT_DAY", "DATE_RANGE", "MONTH", "YEAR").forEach { option ->
                    if (precision == option) Button(onClick = { precision = option }) { Text(localizedDatePrecision(strings, option)) }
                    else OutlinedButton(onClick = { precision = option }) { Text(localizedDatePrecision(strings, option)) }
                }
            }
            DatePickerField(
                value = startsOn,
                onValueChange = { startsOn = it },
                label = strings.text(UiText.START_DATE),
                modifier = Modifier.fillMaxWidth().testTag("visit-start-date")
            )
            DatePickerField(
                value = endsOn,
                onValueChange = { endsOn = it },
                label = strings.text(UiText.END_DATE),
                modifier = Modifier.fillMaxWidth().testTag("visit-end-date")
            )
            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(strings.text(UiText.ADVANCED_OPTIONS))
            }
            if (showAdvanced) {
                OutlinedTextField(
                    stayGroupId,
                    { stayGroupId = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.text(UiText.STAY_GROUP_ID)) },
                    singleLine = true
                )
                Text(
                    strings.text(UiText.STAY_GROUP_HELP),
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
                    val end = if (precision == "EXACT_DAY") startsOn else endsOn
                    busy = true
                    scope.launch {
                        val request = CreateVisitRequestDto(place.geoEntityId, precision, startsOn, end, stayGroupId.takeIf(String::isNotBlank))
                        runCatching { api.createVisit(request) }
                            .onSuccess {
                                message = if (it.source == "DERIVED_PROPAGATION") strings.text(UiText.VISIT_SAVED_PARENT) else strings.text(UiText.VISIT_SAVED)
                                selected = null; query = ""; places = emptyList(); refreshTimeline()
                            }
                            .onFailure { error ->
                                val statusCode = (error as? ApiCallException)?.statusCode
                                val retryable = statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
                                if (retryable) {
                                    runCatching {
                                        offlineOutbox.enqueue(
                                            mutationType = "VISIT_CREATE",
                                            payloadJson = Json.encodeToString(VisitCreateOfflinePayload(request)),
                                            createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                                        )
                                    }.onSuccess {
                                        message = strings.text(UiText.VISIT_SAVED_OFFLINE)
                                        refreshOfflineQueue()
                                    }.onFailure { queueError -> message = "${strings.text(UiText.VISIT_OFFLINE_FAILED)}: ${strings.text(UiText.GENERIC_ERROR)}" }
                                } else message = strings.text(UiText.GENERIC_ERROR)
                            }
                        busy = false
                    }
                },
                enabled = !busy && selected != null && startsOn.isNotBlank() && (precision == "EXACT_DAY" || endsOn.isNotBlank()),
                modifier = Modifier.fillMaxWidth().testTag("visit-save")
            ) { Text(if (busy) strings.text(UiText.SAVING) else strings.text(UiText.SAVE_VISIT)) }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            Text(strings.text(UiText.VISITS_COUNT, timeline.count { it.eventType == "VISIT" }), fontWeight = FontWeight.SemiBold)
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
                    "TRANSPORT_STOP" -> if (strings.language.code == "pl") "Zapisany postój" else "Saved transport stop"
                    else -> if (strings.language.code == "pl") "Wizyta" else "Visit"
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
            }
        }
    }
}

@Composable
private fun CollectionsCard(api: TravelDataApi, accountNamespace: String, active: Boolean) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = remember(accountNamespace) { OfflineReadCache(namespace = accountNamespace) }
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
                        runCatching { api.searchPlaces(value.trim()) }.onSuccess { placeOptions = it }.onFailure { message = strings.text(UiText.GENERIC_ERROR) }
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

package io.tripventory.compose.explore

import io.tripventory.compose.AirportEstimateLabel
import io.tripventory.compose.AttributedCatalogueTextView
import io.tripventory.compose.UiTextWorld
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.rememberOpenMapPoint
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.ManualVisitResult
import io.tripventory.compose.allowsManualVisit
import io.tripventory.compose.saveManualVisit
import io.tripventory.compose.newUuid
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.AirportCollectorSources
import io.tripventory.compose.OfflineAirportPassport
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.isRetryableForOfflineRead
import io.tripventory.compose.entityReadScope
import io.tripventory.compose.privateAirportHistoryKeys
import io.tripventory.compose.rememberAirportPassport
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextVisitEdit
import io.tripventory.compose.VisitEditSheet
import io.tripventory.compose.VisitUndoRow
import io.tripventory.compose.map.EntityGeometryMap
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.countryprofile.CountryCollectorHeader
import io.tripventory.compose.countryprofile.CountryCollectorSlots
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.visitGuide
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.RarityTier
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

private fun entityTypeKey(type: String) = when (type) {
    "CITY" -> UiTextEntity.TYPE_CITY
    "ATTRACTION" -> UiTextEntity.TYPE_ATTRACTION
    "AIRPORT" -> UiTextEntity.TYPE_AIRPORT
    "TRANSPORT_HUB" -> UiTextEntity.TYPE_TRANSPORT_HUB
    else -> UiTextEntity.TYPE_TERRITORIAL_UNIT
}

/**
 * Collectible Entity Card (`#/explore/<id>`): rarity badge with glow and `+TP`, the plain-language `because`, parents and contents,
 * curated sets, the caller's own visits, and a 1-tap *Mark visited* that opens [HumanCheckInSheet].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EntityDetailPage(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    entityId: String,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onShowHuntOnMap: (Set<String>) -> Unit,
    onChanged: () -> Unit = {},
    setBrowseMemory: SetBrowseMemory = remember { SetBrowseMemory() },
    backLabel: String? = null,
    openCheckIn: Boolean = false,
    onCheckInOpened: () -> Unit = {},
    exploreStore: ExploreStateStore? = null,
    refreshOfflineQueue: suspend () -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    airportCollector: AirportCollectorSources? = null,
    compactDetail: Boolean = false,
    focusBackOnArrival: Boolean = false,
    focusChecklist: Boolean = false,
    focusVisitId: String? = null,
    evidenceReturnMemory: EvidenceReturnMemory? = null,
    onOpenEvidenceTarget: ((io.tripventory.shared.api.EvidenceTargetDto, EvidenceReturnContext) -> Unit)? = null,
    onOpenLiveSharingSettings: (() -> Unit)? = null,
    /** True on `#/country/<key>`, where the profile shows before its canonical entity ID is known. */
    countryRoute: Boolean = false,
    /** Draws a country as its Country Profile; null keeps the generic card (no profile exists for this territory). */
    countryPage: (@Composable (slots: CountryCollectorSlots?) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val inkInMoment = LocalInkInMoment.current
    val scope = rememberCoroutineScope()
    val openMap = rememberOpenMapPoint()
    var pointMapOpen by remember(entityId) { mutableStateOf(false) }
    // Buttons that remove themselves (or the form they sit in) release focus first: Compose Web throws 'layouts are not part of the same hierarchy' otherwise.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    var entity by remember(entityId) { mutableStateOf<EntityDetailDto?>(null) }
    var experienceGuide by remember(entityId) { mutableStateOf<io.tripventory.shared.api.ExperienceGuideDto?>(null) }
    var cachedPlace by remember(entityId, placeCatalogue) {
        mutableStateOf<io.tripventory.shared.api.PlaceSnapshotEntryDto?>(null)
    }
    LaunchedEffect(entityId, placeCatalogue) {
        try {
            cachedPlace = placeCatalogue?.findById(entityId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            cachedPlace = null
        }
    }
    var showRarityDetails by remember(entityId) { mutableStateOf(false) }
    var missing by remember(entityId) { mutableStateOf(false) }
    var loadFailed by remember(entityId) { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var sheetOpen by remember(entityId) { mutableStateOf(openCheckIn) }
    val checkInPosition = remember { BringIntoViewRequester() }
    val experiencePosition = remember(entityId) { BringIntoViewRequester() }
    val checklistPosition = remember(entityId) { BringIntoViewRequester() }
    val visitsPosition = remember(entityId) { BringIntoViewRequester() }
    LaunchedEffect(openCheckIn) { if (openCheckIn) sheetOpen = true }
    var saving by remember { mutableStateOf(false) }
    val repeatStayGroup = remember(entityId, sheetOpen) { newUuid() }
    var operationId by remember(entityId, sheetOpen) { mutableStateOf(offlineOutbox.newClientMutationId()) }
    var submittedRequest by remember(entityId, sheetOpen) { mutableStateOf<CreateVisitRequestDto?>(null) }
    var saveFailed by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editing by remember(entityId) { mutableStateOf<VisitEpisodeDto?>(null) }
    var deleted by remember(entityId) { mutableStateOf<VisitEpisodeDto?>(null) }
    var visitFocusHandled by remember(entityId, focusVisitId) { mutableStateOf(false) }
    val today: LocalDate = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    LaunchedEffect(entityId, focusChecklist, entity?.id) {
        if (focusChecklist && entity?.entityType == "ATTRACTION") {
            androidx.compose.runtime.withFrameNanos { }
            checklistPosition.bringIntoView()
        }
    }
    LaunchedEffect(entityId, focusVisitId, entity?.visits) {
        val targetVisitId = focusVisitId ?: return@LaunchedEffect
        val loaded = entity ?: return@LaunchedEffect
        if (!visitFocusHandled) {
            visitFocusHandled = true
            editing = loaded.visits.firstOrNull { it.id == targetVisitId }
            androidx.compose.runtime.withFrameNanos { }
            visitsPosition.bringIntoView()
        }
    }
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(exploreStore, entityId, disconnected) {
        val store = exploreStore ?: return@LaunchedEffect
        store.refreshPersonalPreferences()
        if (store.snapshot.value.serverRevision == null) store.loadCached()
        if (!disconnected) store.refresh()
    }
    val readCache = airportCollector?.readCache
    val privateScope = entityReadScope(entityId)
    val denied = readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val blocked = privateScope in denied
    var allowLocal by remember(entityId, accountNamespace) { mutableStateOf(false) }
    fun clearPrivateState() {
        entity = null; experienceGuide = null; editing = null; deleted = null
        sheetOpen = false; notice = null; saveFailed = null
    }
    LaunchedEffect(entityId, reload, disconnected, accountNamespace, readCache) {
        if (entityId.isEmpty()) return@LaunchedEffect
        if (disconnected) {
            allowLocal = !blocked
            loadFailed = true
            return@LaunchedEffect
        }
        loadFailed = false
        allowLocal = false
        val attempt = readCache?.beginPrivateRead(privateScope)
        try {
            val loaded = api.entityDetail(entityId)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (loaded?.id != entityId) {
                clearPrivateState()
                missing = loaded == null
                loadFailed = loaded != null
                return@LaunchedEffect
            }
            if (attempt != null && readCache?.resolvePrivateRead(privateScope, attempt, true, privateAirportHistoryKeys) != true) return@LaunchedEffect
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            entity = loaded; missing = false
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (attempt != null && readCache?.currentPrivateRead(privateScope, attempt) != true) return@LaunchedEffect
            val denied = io.tripventory.compose.isAuthoritativeDenial(failure)
            val retryable = isRetryableForOfflineRead(failure)
            allowLocal = retryable && readCache?.privateReadDenied(privateScope) != true
            if (!allowLocal) {
                clearPrivateState()
                missing = (failure as? ApiCallException)?.statusCode == 404
                if (denied && attempt != null) readCache?.resolvePrivateRead(privateScope, attempt, false, privateAirportHistoryKeys)
            }
            loadFailed = true
        }
    }
    LaunchedEffect(entityId, reload, strings.language.code, entity?.entityType, entity?.lifecycleStatus, disconnected) {
        experienceGuide = null
        val loaded = entity
        if (!disconnected && loaded?.entityType == "ATTRACTION" && loaded.lifecycleStatus == "ACTIVE") {
            experienceGuide = cancellableRunCatching {
                api.experienceGuide(entityId, strings.language.code)
            }.getOrNull()
        } else {
            experienceGuide = null
        }
    }

    suspend fun completeManualVisit(target: EntityDetailDto, visit: VisitEpisodeDto, dates: CheckInDates, priorInk: io.tripventory.shared.explore.InkState?, wasVisited: Boolean) {
        enqueueInkInMoment(
            controller = inkInMoment,
            entityType = target.entityType,
            placeId = target.id,
            placeName = target.name,
            artKey = target.artKey,
            categoryCode = target.categoryCode,
            visit = visit,
            dates = dates,
            priorInk = priorInk,
            wasVisited = wasVisited,
            afterUndo = { notice = null; reload++; onChanged() },
            undatedLabel = strings.text(UiTextEntity.CHECKIN_UNDATED),
            todayLabel = strings.text(UiTextEntity.CHECKIN_TODAY),
            monthName = strings::shortMonthName,
        )
        cancellableRunCatching { exploreStore?.refresh() }
        sheetOpen = false; notice = strings.text(UiTextEntity.CHECKIN_SAVED); reload++; onChanged()
    }
    suspend fun completeQueuedVisit() {
        sheetOpen = false
        notice = strings.text(UiTextWorld.VISIT_SAVED_OFFLINE)
        cancellableRunCatching { refreshOfflineQueue(); exploreStore?.recompute() }
    }

    // Shared by the generic card and the Country Profile, so both keep one check-in, undo and visit state.
    val liveBar: @Composable (EntityDetailDto) -> Unit = { card ->
        if (!sheetOpen) {
            androidx.compose.runtime.key(accountNamespace) {
                io.tripventory.compose.live.PlaceHereNowBar(
                    entity = card,
                    api = api,
                    reloadKey = reload,
                    onCaptured = {
                        scope.launch { cancellableRunCatching { exploreStore?.refresh() } }
                        reload++
                        onChanged()
                    },
                    onOpenLiveSharingSettings = onOpenLiveSharingSettings,
                )
            }
        }
    }
    val checkIn: @Composable (EntityDetailDto) -> Unit = { card ->
        var overviewConfirmed by remember(card.id, sheetOpen) { mutableStateOf(false) }
        LaunchedEffect(card.id, openCheckIn, sheetOpen) {
            if (!allowsManualVisit(card.entityType) && (openCheckIn || sheetOpen)) {
                sheetOpen = false
                if (openCheckIn) onCheckInOpened()
            }
        }
        if (sheetOpen && allowsManualVisit(card.entityType) && card.sightParts.isNotEmpty() && !overviewConfirmed) {
            LaunchedEffect(card.id) {
                androidx.compose.runtime.withFrameNanos { }
                checkInPosition.bringIntoView()
            }
            Column(Modifier.bringIntoViewRequester(checkInPosition).testTag("entity-visit-choice"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceChips(card.sightParts, "entity-visit-parts") {
                    focus.clearFocus(force = true)
                    sheetOpen = false
                    if (openCheckIn) onCheckInOpened()
                    onOpenEntity(it)
                }
                ActionPill(
                    text = strings.text(UiTextEntity.MARK_VISITED) + " · " + card.name,
                    icon = StatIcons.Place, filled = false,
                    modifier = Modifier.testTag("entity-visit-overview"),
                    onClick = { focus.clearFocus(force = true); overviewConfirmed = true },
                )
                TextButton(onClick = {
                    focus.clearFocus(force = true)
                    sheetOpen = false
                    if (openCheckIn) onCheckInOpened()
                }) {
                    Text(strings.text(UiTextEntity.CHECKIN_CANCEL))
                }
            }
        } else if (sheetOpen && allowsManualVisit(card.entityType)) {
            LaunchedEffect(openCheckIn) {
                if (openCheckIn || overviewConfirmed) {
                    androidx.compose.runtime.withFrameNanos { }
                    checkInPosition.bringIntoView()
                    if (openCheckIn) onCheckInOpened()
                }
            }
            HumanCheckInSheet(
                api = api, accountNamespace = accountNamespace, entity = card, today = today, busy = saving, failedMessage = saveFailed,
                modifier = Modifier.bringIntoViewRequester(checkInPosition),
                onDismiss = { focus.clearFocus(force = true); sheetOpen = false; if (openCheckIn) onCheckInOpened() },
                onConfirm = { target, dates, countryIds ->
                    focus.clearFocus(force = true)
                    scope.launch {
                        saving = true; saveFailed = null
                        val wasVisited = target.visited
                        val priorInk = exploreStore?.snapshot?.value?.state?.inkStateOf(target.id)
                        try {
                            val request = CreateVisitRequestDto(target.id, dates.precision, dates.startsOn, dates.endsOn,
                                stayGroupId = repeatStayGroup.takeIf { wasVisited },
                                countryGeoEntityIds = countryIds.takeIf { it.isNotEmpty() })
                            if (submittedRequest != null && submittedRequest != request) operationId = offlineOutbox.newClientMutationId()
                            submittedRequest = request
                            val visit = when (val result = saveManualVisit(request, offlineOutbox, queueOnly = OfflineMode.disconnected.value, operationId = operationId, create = { visit, id -> api.createVisitIdempotent(visit, id, accountNamespace) })) {
                                is ManualVisitResult.Saved -> result.visit
                                is ManualVisitResult.Rejected -> throw result.error
                                ManualVisitResult.StorageFailed -> {
                                    saveFailed = strings.text(UiTextWorld.VISIT_OFFLINE_FAILED)
                                    return@launch
                                }
                                ManualVisitResult.Queued -> {
                                    completeQueuedVisit()
                                    return@launch
                                }
                            }
                            completeManualVisit(target, visit, CheckInDates(dates.precision, dates.startsOn, dates.endsOn), priorInk, wasVisited)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            saveFailed = (error as? ApiCallException)?.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextEntity.CHECKIN_FAILED)
                        } finally {
                            saving = false
                        }
                    }
                }
            )
        }
    }
    val memoryHunt: @Composable (EntityDetailDto) -> Unit = { card ->
        if (card.memoryHunt) MemoryHuntSection(
            api, accountNamespace, card.id, card.name, today, setBrowseMemory, onOpenEntity,
            onChanged = { reload++; onChanged() },
            onShowOnMap = onShowHuntOnMap,
        )
    }
    val placeRelations: @Composable (EntityDetailDto) -> Unit = { card ->
        val parents = if (usesPlaceHero(card)) emptyList() else placeParents(card)
        val children = card.children.filterNot { child -> card.sightParts.any { it.id == child.id } }.distinctBy { it.id }
        val relations = listOf(
            Triple(strings.text(UiTextEntity.PART_OF), parents, "entity-parents"),
            Triple(strings.text(insideKey(card.entityType)), children, if (card.sightParts.isEmpty()) "entity-children" else "entity-other-children"),
            Triple(strings.text(UiTextEntity.RELATED_SIGHTS), card.relatedSights, "entity-related-sights"),
        ).filter { it.second.isNotEmpty() }
        if (relations.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (card.entityType == "ATTRACTION" && maxWidth >= 760.dp &&
                    relations.all { it.second.size <= 4 }) minOf(relations.size, if (maxWidth >= 920.dp) 3 else 2) else 1
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    relations.chunked(columns).forEach { group ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            group.forEach { (title, items, tag) ->
                                if (card.entityType == "ATTRACTION") {
                                    Column(Modifier.weight(1f)) {
                                        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        PlaceChips(items, tag, onOpenEntity)
                                    }
                                } else {
                                    EntitySection(title, Modifier.weight(1f)) { PlaceChips(items, tag, onOpenEntity) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    val placeSets: @Composable (EntityDetailDto) -> Unit = { card ->
        if (card.sets.isNotEmpty()) EntitySection(strings.text(UiTextEntity.SETS)) {
            EntitySetsSection(
                api, card.sets, reload, card.id, setBrowseMemory, onOpenEntity, onShowHuntOnMap,
                evidenceReturnMemory = evidenceReturnMemory,
                onOpenEvidenceTarget = onOpenEvidenceTarget,
            )
        }
    }
    val visitHistory: @Composable (EntityDetailDto, Boolean) -> Unit = { card, showRepeatAction ->
        val usesExploreActions = exploreStore != null && card.lifecycleStatus == "ACTIVE" &&
            (card.entityType == "ATTRACTION" || card.sets.isNotEmpty())
        val exploreSnap = exploreStore?.snapshot?.collectAsState()?.value
        val repeatVisitInSection = showRepeatAction && allowsManualVisit(card.entityType) && usesExploreActions &&
            exploreSnap?.serverRevision != null &&
            !exploreSnap.editionMismatch &&
            !sheetOpen &&
            (card.visited || exploreSnap.state.project(card.id).isBeen)
        val logAnotherAction: (@Composable () -> Unit)? = if (repeatVisitInSection) {
            {
                TextButton(
                    onClick = { focus.clearFocus(force = true); saveFailed = null; sheetOpen = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("entity-mark-visited"),
                ) { Text(strings.text(UiTextEntity.MARK_AGAIN)) }
            }
        } else null
        EntitySection(strings.text(UiTextEntity.YOUR_VISITS), modifier = Modifier.bringIntoViewRequester(visitsPosition), trailing = logAnotherAction) {
            if (card.visits.isEmpty()) NoVisitsState(strings.text(UiTextEntity.NO_VISITS))
            card.visits.forEach { visit ->
                // Narrow screens move Edit and Delete below the date instead of breaking the date apart.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusBadge(StatIcons.CalendarMonth, active = true)
                    Column {
                        Text(visitLabel(visit, strings.text(UiTextEntity.UNDATED)), fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("entity-visit"))
                        // A multi-country visit lists every country side it was saved with.
                        val sideNames = card.countrySides.filter { it.id in visit.countrySideIds }.map { it.name }
                        if (sideNames.isNotEmpty()) Text(
                            sideNames.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-visit-sides")
                        )
                    }
                  }
                  Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Derived rows are never listed here (RV-01); every row is a primary visit, so edit and delete always apply.
                    TextButton(onClick = { focus.clearFocus(force = true); editing = visit }, modifier = Modifier.testTag("entity-visit-edit-${visit.id}"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))) { Text(strings.text(UiText.EDIT)) }
                    TextButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            scope.launch {
                                runCatching { api.deleteVisit(visit.id) }
                                    .onSuccess {
                                        cancellableRunCatching { exploreStore?.refresh() }
                                        deleted = visit; notice = null; reload++; onChanged()
                                    }
                                    .onFailure { notice = strings.text(UiTextVisitEdit.DELETE_FAILED) }
                            }
                        },
                        modifier = Modifier.testTag("entity-visit-delete-${visit.id}"),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                    ) { Text(strings.text(UiTextVisitEdit.DELETE), color = MaterialTheme.colorScheme.error) }
                  }
                }
                // Opens in place under the row that was tapped: as a pop-up it crashed and took seconds to appear on Compose Web.
                if (editing?.id == visit.id) VisitEditSheet(api, visit.asTimelineEntry(card.name), inline = true, onDismiss = { focus.clearFocus(force = true); editing = null }, onSaved = {
                    editing = null; notice = strings.text(UiTextVisitEdit.SAVED); reload++
                    scope.launch { cancellableRunCatching { exploreStore?.refresh() } }
                    onChanged()
                })
            }
        }
        io.tripventory.compose.wrapped.MotionShareAction(
            visible = io.tripventory.shared.domain.motion.MotionShareEligibility.collectedEntity(card.visited),
            labelKey = io.tripventory.compose.wrapped.MotionShareLabels.PLACE,
            testTag = "entity-share-video",
            launch = io.tripventory.compose.wrapped.entityStory(card.id),
        )
        deleted?.let { gone ->
            VisitUndoRow(strings, card.name) {
                scope.launch {
                    runCatching { api.restoreActivity(gone.activityId) }
                        .onSuccess {
                            cancellableRunCatching { exploreStore?.refresh() }
                            deleted = null; reload++; onChanged()
                        }
                        .onFailure { notice = strings.text(UiTextVisitEdit.DELETE_FAILED) }
                }
            }
        }
    }

    val card = entity.takeUnless { blocked }
    if (countryPage != null && (countryRoute || card?.entityType == "TERRITORIAL_UNIT")) {
        countryPage(card?.let { country ->
            CountryCollectorSlots(
                entityId = country.id,
                header = { showLegacyAction ->
                    CountryCollectorHeader(
                        card = country,
                        notice = notice,
                        showLogVisit = showLegacyAction && !sheetOpen,
                        onLogVisit = { focus.clearFocus(force = true); saveFailed = null; sheetOpen = true },
                    ) {
                        liveBar(country)
                        checkIn(country)
                    }
                },
                checkInOpen = sheetOpen,
                currentInk = { exploreStore?.snapshot?.value?.state?.inkStateOf(country.id) },
                onQuickVisitSaved = { visit, dates, priorInk ->
                    completeManualVisit(country, visit, dates, priorInk, country.visited)
                },
                onQuickVisitQueued = { completeQueuedVisit() },
                places = { placeRelations(country) },
                story = {
                    if (focusVisitId != null) LaunchedEffect(focusVisitId) {
                        androidx.compose.runtime.withFrameNanos { }
                        visitsPosition.bringIntoView()
                    }
                    memoryHunt(country)
                    if (country.sets.isNotEmpty()) placeSets(country)
                    visitHistory(country, false)
                },
            )
        })
        return
    }

    // A hero page reads as one column; on wide screens it stays centred instead of stretching.
    val column = if (card?.let(::usesPlaceHero) == true) Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 640.dp) else Modifier
    Column(column.fillMaxWidth().padding(horizontal = 4.dp).testTag("entity-page"), verticalArrangement = Arrangement.spacedBy(if (compactDetail) 8.dp else 14.dp)) {
        var backFocused by remember { mutableStateOf(false) }
        val backRequester = remember { FocusRequester() }
        LaunchedEffect(entityId, focusBackOnArrival) {
            // Records is a keyboard entry point. Give the newly opened destination a stable
            // back target rather than resuming traversal among hundreds of detail controls.
            if (focusBackOnArrival) {
                androidx.compose.runtime.withFrameNanos { }
                backRequester.requestFocus()
            }
        }
        Box(Modifier.testTag("entity-back")) {
            // Keep the stable container ID separate from the actual focused button.
            val back = if (backFocused) Modifier.testTag("entity-back-focused") else Modifier
            TextButton(
                onClick = { focus.clearFocus(force = true); onBack() },
                modifier = back.heightIn(min = 48.dp).focusRequester(backRequester).onFocusChanged { backFocused = it.isFocused },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        backLabel ?: strings.text(UiTextEntity.BACK),
                        modifier = Modifier.padding(start = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        when {
            missing -> Text(strings.text(UiTextEntity.NOT_FOUND), modifier = Modifier.testTag("entity-not-found"))
            (loadFailed || blocked) && card == null -> {
                val airport = rememberAirportPassport(entityId.takeIf { allowLocal && !blocked }, airportCollector)
                if (airport.loading) {
                    LoadingState()
                    return@Column
                }
                if (airport.data != null) {
                    OfflineAirportPassport(airport.data)
                    if (!disconnected) TextButton(onClick = { reload++ }) { Text(strings.text(UiTextEntity.RETRY)) }
                    return@Column
                }
                // Static catalogue copy only: do not infer personal visit state offline.
                cachedPlace?.let { cached ->
                    val meta = cached.explore
                    val description = meta?.resolveDescription(strings.language.code, supportsAttribution = true)
                    Text(meta?.localizedNames?.get(strings.language.code) ?: cached.name, style = MaterialTheme.typography.titleLarge)
                    if (description != null && description.text.isNotBlank()) {
                        AttributedCatalogueTextView(
                            content = description,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            tagPrefix = "entity-cached-description",
                            authoredSourceFallback = meta?.localizedDescriptions?.get("en")
                        )
                    }
                }
                if (disconnected) {
                    if (cachedPlace == null) Text(strings.text(UiText.STATE_NO_COPY), color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    RetryState(error = UserFacingError(strings.text(UiTextEntity.LOAD_FAILED)), onRetry = { reload++ })
                }
            }
            card == null -> LoadingState()
            else -> {
                val tier = card.rarityTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val artStore = LocalPlaceArtStore.current
                    val heroKey = card.artKey ?: cachedPlace?.explore?.artKey
                    var publishedArt by remember(heroKey, artStore) {
                        mutableStateOf(heroKey?.let { artStore.cachedOrNull(it) } != null)
                    }
                    var artResolved by remember(heroKey, artStore) { mutableStateOf(heroKey == null || publishedArt) }
                    LaunchedEffect(heroKey, artStore) {
                        publishedArt = artStore.get(heroKey) != null
                        artResolved = true
                    }
                    // A generic missing-art pin is not a hero illustration. Keep the existing category/UNESCO labels until approved art is available.
                    val hasArt = card.entityType == "ATTRACTION" && publishedArt
                    val hero = usesPlaceHero(card)
                    // The hero shows parents as chips, which already say what the region line would.
                    val regionLine = remember(card) { entityRegionLine(card).takeUnless { hero && placeParents(card).isNotEmpty() } }
                    val coordinates: @Composable () -> Unit = {
                        val latitude = card.latitude
                        val longitude = card.longitude
                        if (regionLine != null || (latitude != null && longitude != null)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (regionLine != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            StatIcons.Place,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            regionLine,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.testTag("entity-region-line"),
                                        )
                                    }
                                }
                                if (latitude != null && longitude != null) {
                                    val canCopy = canCopyCatalogueCoordinate(card.entityType, card.lifecycleStatus)
                                    // One pin cannot stand for a serial place: the person picks which point to go to.
                                    val pickPoint = card.entityType == "ATTRACTION" &&
                                        card.geometry?.let { sightNavigationPoints(it).size > 1 } == true
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        // Tapping opens the exact point in a map app via MapLinks (system chooser on Android).
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(role = Role.Button) {
                                                    if (pickPoint) pointMapOpen = true else openMap(latitude, longitude, card.name)
                                                }
                                                .heightIn(min = 48.dp)
                                                .testTag("entity-location"),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    StatIcons.Place,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                                Text(
                                                    strings.text(if (pickPoint) UiTextSightMap.CHOOSE_POINT else UiTextEntity.OPEN_IN_MAPS),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                        if (canCopy && !pickPoint) {
                                            PlaceCoordinateCopy(card.id, latitude, longitude)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val effectiveWidth = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val sideMap = effectiveWidth >= (if (hasArt) 768f else 544f) && card.entityType == "ATTRACTION" && card.geometry != null
                    val locationMap: @Composable (Modifier, Boolean) -> Unit = { mapModifier, side ->
                        card.geometry?.let { geometry ->
                            val overview: @Composable (Modifier) -> Unit = { inner -> EntityGeometryMap(
                                geometry, strings.text(UiTextEntity.MAP_DESCRIPTION, card.name),
                                modifier = inner,
                                artKey = heroKey.takeIf { card.entityType == "ATTRACTION" },
                                artState = if (card.visited) InkState.INKED else InkState.GHOST,
                                placeLabel = card.name.takeIf { card.entityType == "ATTRACTION" },
                                sidePanel = side,
                                catalogue = placeCatalogue,
                                links = card.sightParts + card.relatedSights,
                                entityId = card.id,
                                priorityCountryNames = card.countrySides.ifEmpty {
                                    card.ancestors.filter { it.entityType == "TERRITORIAL_UNIT" }.take(1)
                                }.map { it.name }.toSet(),
                                regional = hero,
                                corner = if (hero) 0.dp else 16.dp,
                            ) }
                            if (card.entityType == "ATTRACTION") {
                                ExpandableSightMap(
                                    card.name, geometry, mapModifier, open = pointMapOpen, onOpenChange = { pointMapOpen = it },
                                    canCopy = canCopyCatalogueCoordinate(card.entityType, card.lifecycleStatus),
                                ) { overview(Modifier.fillMaxWidth()) }
                            } else {
                                overview(mapModifier)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Card(
                            Modifier.fillMaxWidth().padding(vertical = if (compactDetail) 0.dp else 4.dp).testTag("entity-card"),
                            shape = RoundedCornerShape(20.dp),
                            border = if (hero) placeHeroBorder(tier?.accent())
                                else BorderStroke(1.dp, (tier?.accent() ?: MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.38f)),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            if (hero) PlaceHeroMap { locationMap(Modifier.fillMaxWidth(), false) }
                            Column((if (hero) Modifier.overlapHeroMap() else Modifier).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val summary: @Composable (Modifier) -> Unit = { summaryModifier ->
                                    BoxWithConstraints(summaryModifier) {
                                        val wide = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f) >= 460f
                                        val baseArtSize = when {
                                            maxWidth >= 640.dp -> 200.dp
                                            wide -> 164.dp
                                            else -> 144.dp
                                        }
                                        // Match the optical weight of the slim tower to the broader landmark silhouettes.
                                        val artSize = if (card.artKey == "sight-eiffel-tower") baseArtSize * 1.10f else baseArtSize
                                        val artwork: @Composable () -> Unit = {
                                            androidx.compose.foundation.layout.Box(Modifier.testTag("entity-place-art")) {
                                                PlaceArt(heroKey, CollectibleCategory.fromPlaceCode(card.categoryCode),
                                                    if (card.visited) InkState.INKED else InkState.GHOST, artSize,
                                                    readyTestTag = "entity-place-art-ready", plateBackground = false,
                                                    showMissingArt = card.unescoKind != null)
                                            }
                                        }
                                        val information: @Composable () -> Unit = {
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (hero) PlaceHeroEyebrow(card.entityType, entityKindLabel(card, strings))
                                                else Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
                                                    Text(
                                                        entityKindLabel(card, strings), style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                                    )
                                                }
                                                unescoKind(card.unescoKind)?.let { UnescoKindLabel(it, Modifier.testTag("entity-unesco-kind")) }
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(card.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("entity-name"))
                                                    card.publishedScore?.let { published ->
                                                        val total = if (card.entityType == "AIRPORT") published.score.airportTotal(strings)
                                                            else published.score.display(strings)
                                                        val scoreTitle = strings.text(if (card.entityType == "AIRPORT")
                                                            UiTextAviation.AIRPORT_SCORE_TITLE else UiTextWorld.SIGHT_SCORE_TITLE)
                                                        Text(
                                                            total,
                                                            style = MaterialTheme.typography.headlineMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.testTag("entity-hero-score").semantics {
                                                                contentDescription = "$scoreTitle $total"
                                                            },
                                                        )
                                                    }
                                                }
                                                if (hero) placeParents(card).takeIf { it.isNotEmpty() }?.let { parents ->
                                                    PlaceChips(parents, "entity-parents") { focus.clearFocus(force = true); onOpenEntity(it) }
                                                }
                                                val subtitle = card.shortDescription?.takeIf { it.isNotBlank() }
                                                    ?: card.visitGuide(experienceGuide)?.takeUnless { it.stale }?.signatureExperience
                                                subtitle?.takeIf { it.isNotBlank() }?.let {
                                                    Text(it, style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.testTag("entity-description"))
                                                }
                                                if (tier != null) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        RarityBadge(tier)
                                                        if (card.rarityEstimated) AirportEstimateLabel()
                                                        card.tp?.let { Text(strings.text(UiTextEntity.TP, it), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("entity-tp")) }
                                                        if (!card.rarityBecause.isNullOrBlank()) {
                                                            IconToggleButton(
                                                                checked = showRarityDetails,
                                                                onCheckedChange = { focus.clearFocus(force = true); showRarityDetails = it },
                                                                modifier = Modifier.size(48.dp).testTag("entity-rarity-details"),
                                                            ) {
                                                                Icon(Icons.Filled.Info, contentDescription = strings.text(UiTextEntity.RARITY_DETAILS),
                                                                    modifier = Modifier.size(18.dp), tint = if (showRarityDetails) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                                            }
                                                        }
                                                    }
                                                    if (showRarityDetails) card.rarityBecause?.let {
                                                        Text(strings.text(UiTextEntity.BECAUSE, it), style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-because"))
                                                    }
                                                }
                                                if (!sheetOpen && card.sightParts.isNotEmpty()) {
                                                    VisitTargets(card.sightParts, placeCatalogue, exploreStore) {
                                                        focus.clearFocus(force = true)
                                                        onOpenEntity(it)
                                                    }
                                                }
                                                notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("entity-notice")) }
                                                if (!sheetOpen && allowsManualVisit(card.entityType)) {
                                                    val store = exploreStore
                                                    if (store != null && card.lifecycleStatus == "ACTIVE" && (card.entityType == "ATTRACTION" || card.sets.isNotEmpty())) {
                                                        EntityWantActions(
                                                            store = store,
                                                            entityId = card.id,
                                                            placeName = card.name,
                                                            onBeen = { focus.clearFocus(force = true); saveFailed = null; sheetOpen = true },
                                                            afterChange = refreshOfflineQueue,
                                                            visitedOnCard = card.visited,
                                                        )
                                                    } else if (!hero) {
                                                        ActionPill(
                                                            text = strings.text(if (card.visited) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED), icon = StatIcons.Check, filled = true,
                                                            modifier = Modifier.testTag("entity-mark-visited"),
                                                            onClick = { focus.clearFocus(force = true); saveFailed = null; sheetOpen = true },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (wide && hasArt) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) { information() }
                                                artwork()
                                            }
                                        } else {
                                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (hasArt) {
                                                    androidx.compose.foundation.layout.Box(Modifier.align(Alignment.CenterHorizontally)) { artwork() }
                                                }
                                                information()
                                            }
                                        }
                                    }
                                }
                                if (sideMap) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        summary(Modifier.weight(if (hasArt) 1.55f else 1.12f))
                                        Column(Modifier.weight(1f)) {
                                            locationMap(Modifier.fillMaxWidth(), true)
                                            coordinates()
                                        }
                                    }
                                } else {
                                    summary(Modifier.fillMaxWidth())
                                }
                                // The live-consent request resolves asynchronously. Keep its variable-height
                                // control outside both vertically centered hero rows so hydration cannot move
                                // an already-visible rarity or Log visit target under the traveller's pointer.
                                liveBar(card)
                                if (card.entityType == "ATTRACTION" && artResolved && !hasArt) {
                                    ApprovedPlacePhotoFallback(card.id, card.name)
                                }
                                checkIn(card)
                                if (hero) {
                                    val latitude = card.latitude
                                    val longitude = card.longitude
                                    val wants = exploreStore != null && card.lifecycleStatus == "ACTIVE" && card.sets.isNotEmpty()
                                    val located = latitude != null && longitude != null
                                    PlaceHeroActions(
                                        visitLabel = strings.text(if (card.visited) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED)
                                            .takeIf { !sheetOpen && !wants && allowsManualVisit(card.entityType) },
                                        onVisit = { focus.clearFocus(force = true); saveFailed = null; sheetOpen = true },
                                        mapLabel = strings.text(UiTextEntity.OPEN_IN_MAPS).takeIf { located },
                                        onMap = { if (latitude != null && longitude != null) openMap(latitude, longitude, card.name) },
                                    ) {
                                        if (latitude != null && longitude != null && canCopyCatalogueCoordinate(card.entityType, card.lifecycleStatus)) {
                                            PlaceCoordinateCopy(card.id, latitude, longitude)
                                        }
                                    }
                                }
                            }
                        }
                        if (!sideMap && !hero) {
                            locationMap(Modifier.fillMaxWidth(), false)
                            coordinates()
                        }
                    }
                }
                card.visitGuide(experienceGuide)?.let { guide ->
                    PlaceExperienceCard(
                        guide,
                        modifier = Modifier.bringIntoViewRequester(experiencePosition),
                        score = card.publishedScore?.score?.takeUnless { card.entityType == "AIRPORT" },
                        currentMonth = today.monthNumber,
                        exploreStore = exploreStore,
                        onOpenEntity = onOpenEntity,
                    )
                }
                memoryHunt(card)
                placeRelations(card)
                placeSets(card)
                card.publishedScore?.let { published ->
                    val airportScore = card.entityType == "AIRPORT"
                    val unrankedTotal: (@Composable () -> Unit)? = if (published.officialRank) null else {
                        {
                            Box(Modifier.testTag("sight-score-unranked-total")) { SightScoreBadge(published.score) }
                        }
                    }
                    EntitySection(strings.text(if (airportScore) UiTextAviation.AIRPORT_SCORE_TITLE else UiTextWorld.SIGHT_SCORE_TITLE), trailing = unrankedTotal) {
                        val detailInterests = exploreStore?.personalInterests?.collectAsState()?.value.orEmpty()
                        val detailCurrency = exploreStore?.personalConstraints?.collectAsState()?.value?.admissionCurrency
                        SightScoreProfile(
                            score = published.score,
                            showSummary = published.officialRank,
                            heading = if (published.officialRank) strings.text(
                                if (airportScore) UiTextAviation.AIRPORT_SCORE_RANK else UiTextWorld.SIGHT_SCORE_RANK,
                                strings.integer(published.rank.toLong()),
                                strings.integer(published.rankedCount.toLong()),
                            ) else null,
                            airport = airportScore,
                            personalInterests = detailInterests,
                            preferredCurrency = detailCurrency,
                            onTogglePersonalInterest = if (exploreStore != null) { preset ->
                                toggleExperienceInterest(exploreStore.personalInterests.value, preset, null, exploreStore)
                            } else null,
                        )
                        if (card.entityType == "ATTRACTION") SightScoreShareCard(card.name, card.artKey, published)
                    }
                }
                if (card.entityType == "ATTRACTION") {
                    // Achievements are tracked apart from visits (TV-238); observation territories are the card's own country sides and parents.
                    val territories = (card.countrySides + card.ancestors.filter { it.entityType == "TERRITORIAL_UNIT" }).distinctBy { it.id }
                    Box(Modifier.fillMaxWidth().bringIntoViewRequester(checklistPosition).testTag("entity-checklist-section")) {
                        AttractionAchievementChecklist(
                            api,
                            card.id,
                            territories,
                            today,
                            experienceGuide = card.visitGuide(experienceGuide),
                            onOpenExperienceGuide = { scope.launch { experiencePosition.bringIntoView() } },
                            onChanged = { reload++; onChanged() },
                        )
                    }
                }
                visitHistory(card, true)
            }
        }
    }
}


private fun VisitEpisodeDto.asTimelineEntry(placeName: String) = VisitTimelineEntryDto(
    id = "visit:$id", eventType = "VISIT", activityId = activityId, geoEntityId = geoEntityId, placeName = placeName,
    startsOn = startsOn, endsOn = endsOn, precision = precision, source = source, confidence = "CONFIRMED", notes = notes
)

private val KNOWN_CATEGORIES = setOf("LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT", "CANYON", "CAPE")

/** Attractions show their subcategory (Mountain, Waterfall, ...); everything else keeps its canonical type name. */
internal fun entityKindLabel(card: EntityDetailDto, strings: io.tripventory.compose.UiStrings): String =
    entityKindLabel(card.entityType, card.categoryCode, strings)

internal fun entityKindLabel(entityType: String, categoryCode: String?, strings: io.tripventory.compose.UiStrings): String {
    val category = categoryCode?.takeIf { entityType == "ATTRACTION" && it in KNOWN_CATEGORIES }
    return strings.text(category?.let { UiTextEntity.CATEGORY_PREFIX + it.lowercase() } ?: entityTypeKey(entityType))
}

private fun insideKey(type: String) = when (type) {
    "TERRITORIAL_UNIT" -> UiTextEntity.INSIDE_COUNTRY
    "CITY" -> UiTextEntity.INSIDE_CITY
    else -> UiTextEntity.INSIDE
}

private fun visitLabel(visit: VisitEpisodeDto, undated: String): String = when {
    visit.startsOn == null -> undated
    visit.endsOn == null || visit.endsOn == visit.startsOn -> visit.startsOn!!
    else -> "${visit.startsOn} – ${visit.endsOn}"
}

package io.tripventory.compose.explore

import io.tripventory.compose.AirportEstimateLabel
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
import io.tripventory.compose.MapLinks
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextVisitEdit
import io.tripventory.compose.VisitEditSheet
import io.tripventory.compose.VisitUndoRow
import io.tripventory.compose.map.EntityGeometryMap
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.visitGuide
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.RarityTier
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
    entityId: String,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onChanged: () -> Unit = {},
    setBrowseMemory: SetBrowseMemory = remember { SetBrowseMemory() },
    backLabel: String? = null,
    openCheckIn: Boolean = false,
    onCheckInOpened: () -> Unit = {},
    exploreStore: ExploreStateStore? = null,
    refreshOfflineQueue: suspend () -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
) {
    val strings = LocalUiStrings.current
    val inkInMoment = LocalInkInMoment.current
    val scope = rememberCoroutineScope()
    val openMap = rememberOpenMapPoint()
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
    LaunchedEffect(openCheckIn) { if (openCheckIn) sheetOpen = true }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editing by remember(entityId) { mutableStateOf<VisitEpisodeDto?>(null) }
    var deleted by remember(entityId) { mutableStateOf<VisitEpisodeDto?>(null) }
    val today: LocalDate = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    LaunchedEffect(exploreStore, entityId) {
        val store = exploreStore ?: return@LaunchedEffect
        if (store.snapshot.value.serverRevision == null) store.loadCached()
        store.refresh()
    }

    LaunchedEffect(entityId, reload) {
        loadFailed = false
        try {
            val loaded = api.entityDetail(entityId)
            check(loaded == null || loaded.id == entityId) { "Unexpected entity detail identity" }
            entity = loaded; missing = loaded == null
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    LaunchedEffect(entityId, reload, strings.language.code, entity?.entityType, entity?.lifecycleStatus) {
        experienceGuide = null
        val loaded = entity
        if (loaded?.entityType == "ATTRACTION" && loaded.lifecycleStatus == "ACTIVE") {
            experienceGuide = cancellableRunCatching {
                api.experienceGuide(entityId, strings.language.code)
            }.getOrNull()
        } else {
            experienceGuide = null
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("entity-page"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        var backFocused by remember { mutableStateOf(false) }
        Box(Modifier.testTag("entity-back")) {
            // Keep the stable container ID separate from the actual focused button.
            val back = if (backFocused) Modifier.testTag("entity-back-focused") else Modifier
            TextButton(onClick = onBack, modifier = back.onFocusChanged { backFocused = it.isFocused }) {
                Text(backLabel ?: strings.text(UiTextEntity.BACK))
            }
        }
        val card = entity
        when {
            missing -> Text(strings.text(UiTextEntity.NOT_FOUND), modifier = Modifier.testTag("entity-not-found"))
            loadFailed && card == null -> {
                // Static catalogue copy only: do not infer personal visit state offline.
                cachedPlace?.let { cached ->
                    val meta = cached.explore
                    val description = meta?.localizedDescriptions?.let { descriptions ->
                        descriptions[strings.language.code] ?: descriptions["en"]
                    }
                    if (!description.isNullOrBlank()) {
                        Text(meta?.localizedNames?.get(strings.language.code) ?: cached.name,
                            style = MaterialTheme.typography.titleLarge)
                        Text(description, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("entity-cached-description"))
                    }
                }
                RetryState(error = UserFacingError(strings.text(UiTextEntity.LOAD_FAILED)), onRetry = { reload++ })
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
                    val coordinates: @Composable () -> Unit = {
                        val latitude = card.latitude
                        val longitude = card.longitude
                        if (latitude != null && longitude != null) {
                            val canCopy = canCopyCatalogueCoordinate(card.entityType, card.lifecycleStatus)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // The coordinates are a link: tapping them shows the exact point in a map app (system chooser on Android).
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { openMap(latitude, longitude, card.name) }
                                        .then(if (canCopy) Modifier.heightIn(min = 48.dp) else Modifier)
                                        .padding(vertical = 4.dp).testTag("entity-location")
                                ) {
                                    Icon(StatIcons.Place, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(
                                        strings.text(UiTextEntity.COORDINATES, MapLinks.coordinate(latitude, 4), MapLinks.coordinate(longitude, 4)),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline
                                    )
                                }
                                if (canCopy) {
                                    PlaceCoordinateCopy(card.id, latitude, longitude)
                                }
                            }
                        }
                    }
                    val sideMap = maxWidth >= (if (hasArt) 880.dp else 760.dp) && card.entityType == "ATTRACTION" && card.geometry != null
                    val locationMap: @Composable (Modifier, Boolean) -> Unit = { mapModifier, side ->
                        card.geometry?.let { geometry ->
                            EntityGeometryMap(
                                geometry, strings.text(UiTextEntity.MAP_DESCRIPTION, card.name),
                                modifier = mapModifier,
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
                            )
                        }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Card(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("entity-card"),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, (tier?.accent() ?: MaterialTheme.colorScheme.outlineVariant).copy(alpha = 0.38f)),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val summary: @Composable (Modifier) -> Unit = { summaryModifier ->
                                    BoxWithConstraints(summaryModifier) {
                                        val wide = maxWidth >= 460.dp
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
                                                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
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
                                                        Text(
                                                            published.score.display(strings),
                                                            style = MaterialTheme.typography.headlineMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.testTag("entity-hero-score").semantics {
                                                                contentDescription = strings.text(UiTextWorld.SIGHT_SCORE_TITLE) + " " + published.score.display(strings)
                                                            },
                                                        )
                                                    }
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
                                                                onCheckedChange = { showRarityDetails = it },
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
                                                } else {
                                                    Text(strings.text(UiTextEntity.NO_RARITY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-no-rarity"))
                                                }
                                                if (!sheetOpen && card.sightParts.isNotEmpty()) {
                                                    VisitTargets(card.sightParts, placeCatalogue, exploreStore) {
                                                        focus.clearFocus(force = true)
                                                        onOpenEntity(it)
                                                    }
                                                }
                                                notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("entity-notice")) }
                                                if (!sheetOpen) {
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
                                                    } else {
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
                                if (card.entityType == "ATTRACTION" && artResolved && !hasArt) {
                                    ApprovedPlacePhotoFallback(card.id, card.name)
                                }
                                var overviewConfirmed by remember(card.id, sheetOpen) { mutableStateOf(false) }
                                if (sheetOpen && card.sightParts.isNotEmpty() && !overviewConfirmed) {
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
                                } else if (sheetOpen) {
                                    LaunchedEffect(openCheckIn) {
                                        if (openCheckIn || overviewConfirmed) {
                                            androidx.compose.runtime.withFrameNanos { }
                                            checkInPosition.bringIntoView()
                                            if (openCheckIn) onCheckInOpened()
                                        }
                                    }
                                    HumanCheckInSheet(
                                        entity = card, today = today, busy = saving, failedMessage = saveFailed,
                                        modifier = Modifier.bringIntoViewRequester(checkInPosition),
                                        onDismiss = { sheetOpen = false; if (openCheckIn) onCheckInOpened() },
                                        onConfirm = { dates, countryIds ->
                                            scope.launch {
                                                saving = true; saveFailed = null
                                                val wasVisited = card.visited
                                                val priorInk = exploreStore?.snapshot?.value?.state?.inkStateOf(card.id)
                                                try {
                                                    val visit = api.createVisit(CreateVisitRequestDto(card.id, dates.precision, dates.startsOn, dates.endsOn,
                                                        countryGeoEntityIds = countryIds.takeIf { it.isNotEmpty() }))
                                                    enqueueInkInMoment(
                                                        controller = inkInMoment,
                                                        entityType = card.entityType,
                                                        placeId = card.id,
                                                        placeName = card.name,
                                                        artKey = card.artKey,
                                                        categoryCode = card.categoryCode,
                                                        visit = visit,
                                                        dates = CheckInDates(dates.precision, dates.startsOn, dates.endsOn),
                                                        priorInk = priorInk,
                                                        wasVisited = wasVisited,
                                                        afterUndo = { notice = null; reload++; onChanged() },
                                                        undatedLabel = strings.text(UiTextEntity.CHECKIN_UNDATED),
                                                        todayLabel = strings.text(UiTextEntity.CHECKIN_TODAY),
                                                        monthName = strings::shortMonthName,
                                                    )
                                                    cancellableRunCatching { exploreStore?.refresh() }
                                                    sheetOpen = false; notice = strings.text(UiTextEntity.CHECKIN_SAVED); reload++; onChanged()
                                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                    throw cancelled
                                                } catch (error: Exception) {
                                                    saveFailed = (error as? ApiCallException)?.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextEntity.CHECKIN_FAILED)
                                                }
                                                saving = false
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        if (!sideMap) {
                            locationMap(Modifier.fillMaxWidth(), false)
                            coordinates()
                        }
                    }
                }
                card.visitGuide(experienceGuide)?.let { guide ->
                    PlaceExperienceCard(guide, score = card.publishedScore?.score, currentMonth = today.monthNumber, exploreStore = exploreStore)
                }
                if (card.memoryHunt) MemoryHuntSection(api, card.id, card.name, today, setBrowseMemory, onOpenEntity) { reload++; onChanged() }
                val parents = (card.sightParents + card.ancestors).distinctBy { it.id }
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
                if (card.sets.isNotEmpty()) EntitySection(strings.text(UiTextEntity.SETS)) {
                    EntitySetsSection(api, card.sets, reload, card.id, setBrowseMemory, onOpenEntity)
                }
                card.publishedScore?.let { published ->
                    val unrankedTotal: (@Composable () -> Unit)? = if (published.officialRank) null else {
                        {
                            Box(Modifier.testTag("sight-score-unranked-total")) { SightScoreBadge(published.score) }
                        }
                    }
                    EntitySection(strings.text(UiTextWorld.SIGHT_SCORE_TITLE), trailing = unrankedTotal) {
                        SightScoreProfile(
                            score = published.score,
                            showSummary = published.officialRank,
                            heading = if (published.officialRank) strings.text(
                                UiTextWorld.SIGHT_SCORE_RANK,
                                strings.integer(published.rank.toLong()),
                                strings.integer(published.rankedCount.toLong()),
                            ) else null,
                        )
                        if (card.entityType == "ATTRACTION") SightScoreShareCard(card.name, card.artKey, published)
                    }
                }
                if (card.entityType == "ATTRACTION") {
                    // Achievements are tracked apart from visits (TV-238); observation territories are the card's own country sides and parents.
                    val territories = (card.countrySides + card.ancestors.filter { it.entityType == "TERRITORIAL_UNIT" }).distinctBy { it.id }
                    AttractionAchievementChecklist(api, card.id, territories, today, onChanged = { reload++; onChanged() })
                }
                EntitySection(strings.text(UiTextEntity.YOUR_VISITS)) {
                    if (card.visits.isEmpty()) Text(strings.text(UiTextEntity.NO_VISITS), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-no-visits"))
                    card.visits.forEach { visit ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            StatusBadge(StatIcons.CalendarMonth, active = true)
                            Column(Modifier.weight(1f)) {
                                Text(visitLabel(visit, strings.text(UiTextEntity.UNDATED)), fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("entity-visit"))
                                // A multi-country visit lists every country side it was saved with.
                                val sideNames = card.countrySides.filter { it.id in visit.countrySideIds }.map { it.name }
                                if (sideNames.isNotEmpty()) Text(
                                    sideNames.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-visit-sides")
                                )
                            }
                            // Derived rows are never listed here (RV-01); every row is a primary visit, so edit and delete always apply.
                            TextButton(onClick = { editing = visit }, modifier = Modifier.testTag("entity-visit-edit-${visit.id}")) { Text(strings.text(UiText.EDIT)) }
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        runCatching { api.deleteVisit(visit.id) }
                                            .onSuccess {
                                                cancellableRunCatching { exploreStore?.refresh() }
                                                deleted = visit; notice = null; reload++; onChanged()
                                            }
                                            .onFailure { notice = strings.text(UiTextVisitEdit.DELETE_FAILED) }
                                    }
                                },
                                modifier = Modifier.testTag("entity-visit-delete-${visit.id}")
                            ) { Text(strings.text(UiTextVisitEdit.DELETE), color = MaterialTheme.colorScheme.error) }
                        }
                        // Opens in place under the row that was tapped: as a pop-up it crashed and took seconds to appear on Compose Web.
                        if (editing?.id == visit.id) VisitEditSheet(api, visit.asTimelineEntry(card.name), inline = true, onDismiss = { editing = null }, onSaved = {
                            editing = null; notice = strings.text(UiTextVisitEdit.SAVED); reload++
                            scope.launch { cancellableRunCatching { exploreStore?.refresh() } }
                            onChanged()
                        })
                    }
                }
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
        }
    }
}

internal fun shouldOfferHistoryRetry(snapshot: ExploreStoreSnapshot, requestFailed: Boolean): Boolean =
    requestFailed || (snapshot.historyRevision == null &&
        snapshot.freshness == ExploreFreshness.STALE_OFFLINE && snapshot.lastError != null)

internal fun canRetryHistory(
    refreshing: Boolean,
    loading: Boolean,
    handoffRevision: String? = null,
    eligibleRevision: String? = null,
): Boolean = !refreshing && !loading && (handoffRevision == null || handoffRevision != eligibleRevision)

@Composable
private fun EntityWantActions(
    store: ExploreStateStore,
    entityId: String,
    placeName: String,
    onBeen: () -> Unit,
    afterChange: suspend () -> Unit,
    visitedOnCard: Boolean,
) {
    val strings = LocalUiStrings.current
    val snap by store.snapshot.collectAsState()
    val scope = rememberCoroutineScope()
    val session = remember(store, entityId, scope) { ExploreActionSession(store, scope) }
    session.onBeen = { onBeen() }
    session.afterChange = afterChange
    var history by remember(store, entityId, snap.serverRevision) { mutableStateOf(emptyList<io.tripventory.shared.api.WantEpisodeDto>()) }
    var historyFailed by remember(store, entityId, snap.serverRevision) { mutableStateOf(false) }
    var historyRetry by remember(store, entityId) { mutableStateOf(0) }
    var refreshingHistory by remember(store, entityId) { mutableStateOf(false) }
    var historyHandoffRevision by remember(store, entityId) { mutableStateOf<String?>(null) }
    var historyRequest by remember(store, entityId) { mutableStateOf<Any?>(null) }
    LaunchedEffect(store, entityId, snap.historyRevision, historyRetry) {
        val eligible = store.snapshot.value.historyRevision
        if (historyHandoffRevision != eligible) historyHandoffRevision = null
        val revision = snap.historyRevision ?: return@LaunchedEffect
        // A manual refresh launches exactly one effect via historyRetry after it finishes.
        if (eligible != revision || refreshingHistory) return@LaunchedEffect
        val request = Any()
        historyRequest = request
        historyHandoffRevision = null
        try {
            cancellableRunCatching { store.closedHistory(entityId, revision) }
                .onSuccess { history = it; historyFailed = false }
                .onFailure { historyFailed = true }
        } finally {
            // A cancelled older effect cannot release a newer request's gate.
            if (historyRequest === request) historyRequest = null
        }
    }
    if (snap.serverRevision == null || snap.editionMismatch) {
        ActionPill(
            text = strings.text(if (visitedOnCard) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED),
            icon = StatIcons.Check, filled = true,
            modifier = Modifier.testTag("entity-mark-visited"),
            onClick = onBeen,
        )
        Text(strings.text(UiText.STATE_UNKNOWN), style = MaterialTheme.typography.labelSmall)
        TextButton(onClick = { scope.launch { store.refresh() } }) { Text(strings.text(UiText.STATE_RETRY)) }
    } else {
        val model = session.model(snap, entityId)
        PlaceActions(
            model = model,
            placeId = entityId,
            placeName = placeName,
            enabled = !session.busy,
            detailed = true,
            beenTestTag = "entity-mark-visited",
            visitedOnCard = visitedOnCard,
            closedHistory = visibleClosedHistory(history, snap, entityId),
            onBeen = onBeen,
            onWant = { session.launch { session.want(entityId, model.wantAction) } },
            onLink = { evidenceId -> session.launch { session.want(entityId, WantAction.LINK, evidenceId = evidenceId) } },
            onUnlink = { session.launch { session.want(entityId, WantAction.UNLINK) } },
            onDeleteHistory = { episodeId -> session.launch { session.want(entityId, WantAction.DELETE_HISTORY, episodeId = episodeId) } },
            onRetryConflict = { conflictId -> session.launch { session.retry(conflictId) } },
            onDiscardConflict = { conflictId -> session.launch { session.discard(conflictId) } },
        )
        if (snap.isStale) Text(strings.text(UiText.STATE_OFFLINE), style = MaterialTheme.typography.labelSmall)
        if (shouldOfferHistoryRetry(snap, historyFailed)) {
            TextButton(
                enabled = canRetryHistory(refreshingHistory, historyRequest != null, historyHandoffRevision, snap.historyRevision),
                onClick = {
                    val eligible = store.snapshot.value.historyRevision
                    if (canRetryHistory(refreshingHistory, historyRequest != null, historyHandoffRevision, eligible)) {
                        refreshingHistory = true
                        scope.launch {
                            try {
                                val refreshed = store.refresh().historyRevision
                                historyHandoffRevision = refreshed
                                if (refreshed != null) historyRetry++
                            } finally {
                                // Only this coroutine owns the refresh lock. The handoff can
                                // block Retry only while the same revision is still eligible.
                                refreshingHistory = false
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("entity-history-retry"),
            ) { Text(strings.text(UiText.STATE_RETRY)) }
        }
        ExploreActionError(session)
    }
}

/** The shape [VisitEditSheet] (TV-216) edits; only the visit id and its current values matter, the sheet reloads the row itself. */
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

@Composable
private fun VisitTargets(
    parts: List<io.tripventory.shared.api.EntityRefDto>,
    catalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
    store: ExploreStateStore?,
    onOpen: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val snapshot = store?.snapshot?.collectAsState()?.value
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    Text(strings.text(UiTextEntity.INSIDE), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.fillMaxWidth().testTag("entity-children"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { part ->
            var entry by remember(part.id, catalogue, revision) {
                mutableStateOf<io.tripventory.shared.api.PlaceSnapshotEntryDto?>(null)
            }
            LaunchedEffect(part.id, catalogue, revision) {
                entry = cancellableRunCatching { catalogue?.findById(part.id) }.getOrNull()
            }
            val meta = entry?.takeIf { it.lifecycleStatus == "ACTIVE" }?.explore?.takeIf { it.cataloguePublished }
            Surface(
                onClick = { onOpen(part.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(entityTypeIcon(part.entityType), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(part.name, style = MaterialTheme.typography.titleSmall)
                        meta?.localizedDescriptions?.get(strings.language.code)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (snapshot != null && !snapshot.editionMismatch && !snapshot.isStale &&
                            snapshot.state.project(part.id).isBeen) {
                            Text(strings.text(UiTextEntity.VISITED), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    meta?.publishedScore?.let { SightScoreBadge(it.score) }
                }
            }
        }
    }
}

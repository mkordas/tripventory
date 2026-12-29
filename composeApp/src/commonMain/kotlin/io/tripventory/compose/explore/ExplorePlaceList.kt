package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.testTag as semanticsTestTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.InkState
import io.tripventory.compose.art.InkState as ArtInkState

private fun InkState.toArtInkState(): ArtInkState = when (this) {
    InkState.GHOST -> ArtInkState.GHOST
    InkState.WANT -> ArtInkState.WANT
    InkState.INKED -> ArtInkState.INKED
    InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
}

/**
 * Synchronized Explore place list driven by [ExploreUiState] and shared [ScreenStates].
 * Must sit inside a bounded-height parent (side pane or bounded sheet list container).
 */
@Composable
internal fun ExplorePlaceList(
    uiState: ExploreUiState,
    onSelectAndCenter: (String) -> Unit,
    onOpenPlace: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    onDismissOverlap: () -> Unit,
    onClearFilters: () -> Unit,
    onSearchEverywhere: () -> Unit,
    paired: Boolean = false,
    phoneRows: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val utcMonth = remember { currentUtcMonth() }
    val catalogue = uiState.catalogue
    val index = catalogue?.index
    val listState = rememberLazyGridState()

    val isGlobal = uiState.isGlobalListScope
    val globalUnmapped = remember(uiState.viewportResult.unmappedIds) { uiState.viewportResult.unmappedIds.toSet() }
    val mappedPlaces: List<ExplorePlace>
    val unmappedPlaces: List<ExplorePlace>
    if (index == null) {
        mappedPlaces = emptyList()
        unmappedPlaces = emptyList()
    } else if (uiState.huntLensActive && !isGlobal) {
        mappedPlaces = uiState.displayedIds.mapNotNull { index.findById(it) }
        unmappedPlaces = uiState.activeUnmappedIds.mapNotNull { index.findById(it) }
    } else if (uiState.showUnmapped && !isGlobal) {
        mappedPlaces = emptyList()
        unmappedPlaces = uiState.activeUnmappedIds.mapNotNull { index.findById(it) }
    } else if (isGlobal) {
        // The global index already orders mapped and unmapped rows together.
        mappedPlaces = uiState.displayedIds.mapNotNull { index.findById(it) }
        unmappedPlaces = emptyList()
    } else {
        mappedPlaces = uiState.displayedIds.mapNotNull { index.findById(it) }
        unmappedPlaces = emptyList()
    }

    // The map and result count can update before the lazy item provider observes a new query.
    // Read the current rows inside its content lambda, while keeping the existing scroll state.
    val currentMappedPlaces = rememberUpdatedState(mappedPlaces)

    val overlapPlaces = remember(uiState.overlapCluster, index) {
        val cluster = uiState.overlapCluster ?: return@remember emptyList()
        if (index == null) emptyList() else cluster.memberIds.mapNotNull { index.findById(it) }
    }
    val showOverlap = overlapPlaces.isNotEmpty() && uiState.overlapCluster != null

    val selectedId = uiState.selectedPlaceId
    val overlapKey = uiState.overlapCluster?.key
    LaunchedEffect(selectedId, overlapKey) {
        if (overlapKey != null && showOverlap) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }
        if (selectedId == null) return@LaunchedEffect
        val mappedIdx = mappedPlaces.indexOfFirst { it.id == selectedId }
        if (mappedIdx >= 0) {
            listState.scrollToItem(mappedIdx)
            return@LaunchedEffect
        }
        val unmappedIdx = unmappedPlaces.indexOfFirst { it.id == selectedId }
        if (unmappedIdx >= 0) {
            listState.scrollToItem(mappedPlaces.size + 1 + unmappedIdx)
        }
    }

    val catError = uiState.catalogueError?.let {
        userFacingError(it, strings.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE))
    }
    val totalVisibleCount = mappedPlaces.size + unmappedPlaces.size + if (showOverlap) overlapPlaces.size else 0
    val screenState = if (uiState.statusFilterPending && catalogue != null) ScreenStateKind.UNKNOWN else resolveScreenState(
        count = if (catalogue != null) totalVisibleCount else null,
        loading = catalogue == null && uiState.catalogueLoading,
        error = if (catalogue == null) catError.takeUnless { uiState.catalogueOffline } else null,
        offline = catalogue == null && uiState.catalogueOffline,
    )

    Column(modifier = modifier.fillMaxWidth().testTag("explore-place-list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val showCachedRetry = uiState.catalogueOffline || uiState.catalogueError != null
        val snapshot = uiState.stateSnapshot
        val staleStateKnown = snapshot.isStale && (snapshot.serverRevision != null || snapshot.lastError != null)
        if (catalogue != null && (showCachedRetry || staleStateKnown)) {
            val isOfflineNotice = uiState.catalogueOffline ||
                (staleStateKnown && snapshot.freshness == ExploreFreshness.STALE_OFFLINE)
            val staleDate = if (isOfflineNotice) null else (uiState.catalogueLoadedDate ?: catalogue.version)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OfflineOrStaleNotice(
                    offline = isOfflineNotice,
                    lastUpdated = staleDate,
                    modifier = Modifier.weight(1f),
                )
                if (showCachedRetry) {
                    TextButton(
                        onClick = {
                            focusManager.clearFocus(force = true)
                            onRetryCatalogue()
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-catalogue-retry"),
                    ) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                }
            }
        }

        when (screenState) {
            ScreenStateKind.LOADING -> LoadingState(tag = "explore-catalogue-loading")
            ScreenStateKind.ERROR -> RetryState(
                error = catError ?: UserFacingError(strings.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE)),
                onRetry = onRetryCatalogue,
            )
            ScreenStateKind.OFFLINE -> {
                OfflineOrStaleNotice(offline = true, lastUpdated = null)
                RetryState(
                    error = UserFacingError(strings.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE)),
                    onRetry = onRetryCatalogue,
                )
            }
            ScreenStateKind.EMPTY, ScreenStateKind.UNKNOWN -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(44.dp),
                    ) {
                        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = io.tripventory.compose.TripventoryIcons.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    if (screenState == ScreenStateKind.EMPTY && uiState.hasActiveFilters) {
                        // This changing status must be available to assistive technology even
                        // when the canvas has no result rows. Paint and announce the same copy once.
                        val message = strings.text(UiTextWorld.EXPLORE_FILTER_NO_MATCH)
                        Text(
                            text = message,
                            style = MaterialTheme.typography.titleSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(4.dp).clearAndSetSemantics {
                                semanticsTestTag = "screen-state-empty"
                                contentDescription = message
                                liveRegion = LiveRegionMode.Polite
                            },
                        )
                    } else {
                        EmptyState(unknown = screenState == ScreenStateKind.UNKNOWN, centered = true)
                    }
                    if (catalogue != null && (screenState == ScreenStateKind.EMPTY || uiState.statusFilterPending)) {
                        if (uiState.hasActiveFilters) {
                            androidx.compose.material3.FilledTonalButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    onClearFilters()
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-empty-clear-filters"),
                            ) {
                                Text(strings.text(UiTextWorld.EXPLORE_FILTER_CLEAR))
                            }
                        }
                        if (!isGlobal && !uiState.statusFilterPending) {
                            TextButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    onSearchEverywhere()
                                },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-empty-search-everywhere"),
                            ) {
                                Text(strings.text(UiTextWorld.EXPLORE_SEARCH_EVERYWHERE))
                            }
                        }
                    }
                }
            }
            ScreenStateKind.CONTENT -> {
                Column(Modifier.fillMaxWidth().weight(1f)) {
                LocalExploreActions.current?.let { if (uiState.stateKnown || it.selecting) ExploreBulkWantBar(it) }
                // Keep one resource request and font family across lazy row reuse.
                val flagFamily = if (phoneRows) placeFlagFamily() else null
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (paired) 2 else 1),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.Top,
                ) {
                    if (showOverlap) {
                        item(key = "__overlap_header__", span = { GridItemSpan(maxLineSpan) }) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("explore-overlap-list"),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = strings.text(UiTextWorld.EXPLORE_OVERLAP_TITLE, overlapPlaces.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = {
                                            focusManager.clearFocus(force = true)
                                            onDismissOverlap()
                                        },
                                        modifier = Modifier.size(48.dp).testTag("explore-overlap-close"),
                                    ) {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = strings.text(UiTextWorld.EXPLORE_OVERLAP_CLOSE),
                                        )
                                    }
                                }
                            }
                        }
                        items(overlapPlaces, key = { "overlap-${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { place ->
                            ExplorePlaceRow(
                                place = place,
                                snapshot = uiState.stateSnapshot,
                                inkState = uiState.effectiveExploreState.inkStateOf(place.id),
                                stateKnown = uiState.stateKnown,
                                isSelected = place.id == selectedId,
                                utcMonth = utcMonth,
                                onRowClick = {
                                    focusManager.clearFocus(force = true)
                                    onOpenPlace(place.id)
                                },
                                onOpenClick = {
                                    focusManager.clearFocus(force = true)
                                    onOpenPlace(place.id)
                                },
                            )
                        }
                    }

                    // Preserve the viewport when the first row is marked visited and moves to the end.
                    items(currentMappedPlaces.value, key = if (uiState.discoveryOrder) null else { place -> place.id }) { place ->
                        androidx.compose.runtime.key(place.id) {
                            val isSelected = place.id == selectedId
                            val shouldOpenDirectly = !uiState.query.filter.queryText.isNullOrBlank() ||
                                uiState.mapHidden ||
                                isSelected
                            ExplorePlaceRow(
                                place = place,
                                snapshot = uiState.stateSnapshot,
                                inkState = uiState.effectiveExploreState.inkStateOf(place.id),
                                stateKnown = uiState.stateKnown,
                                isSelected = isSelected,
                                compact = paired || phoneRows || !shouldOpenDirectly,
                                phoneRows = phoneRows,
                                flagFamily = flagFamily,
                                country = place.countryIso3.joinToString(" · ") {
                                    uiState.countryNamesByIso3[it] ?: TerritoryNames.nameFor(it, strings.language)
                                },
                                utcMonth = utcMonth,
                                unmapped = isGlobal && place.id in globalUnmapped,
                                onRowClick = {
                                    if (shouldOpenDirectly) {
                                        focusManager.clearFocus(force = true)
                                        onOpenPlace(place.id)
                                    } else {
                                        onSelectAndCenter(place.id)
                                    }
                                },
                                onOpenClick = {
                                    focusManager.clearFocus(force = true)
                                    onOpenPlace(place.id)
                                },
                            )
                        }
                    }

                    if (unmappedPlaces.isNotEmpty()) {
                        item(key = "__unmapped_header__", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_UNMAPPED_HEADING),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, start = 4.dp, end = 4.dp)
                                    .testTag("explore-unmapped-list"),
                            )
                        }
                        items(unmappedPlaces, key = { "unmapped-${it.id}" }) { place ->
                            ExplorePlaceRow(
                                place = place,
                                snapshot = uiState.stateSnapshot,
                                inkState = uiState.effectiveExploreState.inkStateOf(place.id),
                                stateKnown = uiState.stateKnown,
                                isSelected = place.id == selectedId,
                                utcMonth = utcMonth,
                                onRowClick = {
                                    focusManager.clearFocus(force = true)
                                    onOpenPlace(place.id)
                                },
                                onOpenClick = {
                                    focusManager.clearFocus(force = true)
                                    onOpenPlace(place.id)
                                },
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExplorePlaceRow(
    place: ExplorePlace,
    snapshot: ExploreStoreSnapshot,
    inkState: InkState,
    stateKnown: Boolean,
    isSelected: Boolean,
    utcMonth: Int,
    unmapped: Boolean = false,
    compact: Boolean = false,
    phoneRows: Boolean = false,
    flagFamily: FontFamily? = null,
    country: String = "",
    onRowClick: () -> Unit,
    onOpenClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val session = LocalExploreActions.current
    val bulkOn = session?.selecting == true && place.canRecordVisit
    val bulkMarked = bulkOn && place.id in session.selected
    val model = if (place.canRecordVisit && session != null && stateKnown && !snapshot.editionMismatch) session.model(snapshot, place.id) else null
    val quick = compact && !bulkOn && model != null && model.conflictIds.isEmpty() && !model.beenUncertain
    var artReady by remember(place.id, place.artKey) { mutableStateOf(false) }
    val artState = inkState.toArtInkState()
    val rowTag = "explore-result-${place.id}" + if (artReady) "-art-ready-${artState.name.lowercase()}" else ""
    val category = CollectibleCategory.fromPlaceCode(place.categoryCode) ?: place.unescoKind?.emblem() ?: CollectibleCategory.LANDMARK
    val marked = if (bulkOn) bulkMarked else isSelected
    val containerColor = when {
        marked -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        compact -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainer
    }

    val openArt = if (quick) Modifier.testTag("explore-place-open-${place.id}")
        .semantics { contentDescription = "${strings.text(UiTextWorld.EXPLORE_OPEN_PLACE)}: ${place.name}" }
        .clickable(role = Role.Button, onClick = onOpenClick) else Modifier
    val fallback: (@Composable () -> Unit)? = if (compact) {
        {
            Icon(
                AtlasSymbols.of(category), contentDescription = null,
                modifier = Modifier.size(if (phoneRows) 25.dp else 32.dp).padding(3.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f),
            )
        }
    } else null

    Surface(
        shape = RoundedCornerShape(if (compact) 0.dp else 16.dp),
        color = containerColor,
        border = if (bulkMarked) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else if (!bulkOn && isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
        val rowModifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (phoneRows) 40.dp else 48.dp)
                .semantics { selected = marked }
                .testTag(rowTag)
                .then(if (bulkOn) {
                    Modifier.toggleable(value = bulkMarked, enabled = !session.busy, role = Role.Checkbox,
                        onValueChange = { session.toggle(place.id) })
                } else Modifier.clickable(role = Role.Button, onClick = onRowClick))
                .padding(if (compact) 0.dp else 4.dp)
        if (phoneRows && (model == null || quick || bulkOn)) {
            Row(rowModifier, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlaceArt(
                    artKey = place.artKey, category = category, state = artState,
                    size = 25.dp, plateBackground = false, onArtReady = { artReady = it },
                    modifier = openArt, missingArt = fallback,
                )
                Text(place.name, modifier = Modifier.weight(1f).testTag("explore-ink-${place.id}-${inkState.name}"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                place.publishedScore?.let {
                    Text(it.score.display(strings), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                place.unescoKind?.let { UnescoBadge(it, place.id) }
                PlaceFlags(place.countryIso3, country, flagFamily)
                if (bulkOn) Checkbox(checked = bulkMarked, onCheckedChange = null)
                else if (model != null && session != null) ExploreRowActions(place, model, session, dense = true)
                else IconButton(onClick = onOpenClick, modifier = Modifier.size(40.dp).testTag("explore-place-open-${place.id}")) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, strings.text(UiTextWorld.EXPLORE_OPEN_PLACE))
                }
            }
        } else Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaceArt(
                artKey = place.artKey,
                category = category,
                state = artState,
                size = if (compact) 32.dp else 48.dp,
                plateBackground = !compact,
                modifier = if (quick) openArt.padding(8.dp) else Modifier,
                missingArt = fallback,
                rarity = place.rarity.takeUnless { compact },
                onArtReady = { artReady = it },
            )
            Column(
                modifier = Modifier.weight(1f).padding(vertical = if (compact) 0.dp else 5.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = place.name,
                    style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = if (compact && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val (stateLabel, stateColor) = when (inkState) {
                    InkState.INKED -> strings.text(UiTextWorld.EXPLORE_STATE_INKED) to TripventorySemanticColors.success
                    InkState.WANT -> strings.text(UiTextWorld.EXPLORE_STATE_WANT) to TripventorySemanticColors.warning
                    InkState.GO_AGAIN -> strings.text(UiTextWorld.EXPLORE_STATE_GO_AGAIN) to TripventorySemanticColors.success
                    InkState.GHOST -> strings.text(UiTextWorld.EXPLORE_STATE_NOT_BEEN) to MaterialTheme.colorScheme.onSurfaceVariant
                }
                if (compact) {
                    val known = stateKnown && place.canRecordVisit
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = if (known) Modifier.testTag("explore-ink-${place.id}-${inkState.name}")
                            .semantics { contentDescription = stateLabel } else Modifier,
                    ) {
                        place.unescoKind?.let { UnescoBadge(it, place.id) }
                        if (place.categoryCode != null && place.categoryCode != "LANDMARK" && place.artKey != null && place.unescoKind == null) {
                            CollectibleEmblem(category, MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(14.dp))
                        }
                        if (country.isNotBlank()) Text(
                            country,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        place.rarity?.let { RarityBadge(it, Modifier.size(11.dp)) }
                        if (place.componentCount > 1) Text(
                            "×${strings.integer(place.componentCount.toLong())}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.semantics {
                                contentDescription = strings.text(UiTextWorld.EXPLORE_COMPONENTS_COUNT, place.componentCount)
                            },
                        )
                        ExploreExperiencePillRow(
                            place.experience, utcMonth, "explore-experience-${place.id}",
                            iconsOnly = true,
                            modifier = Modifier.testTag("explore-experience-pills-${place.id}"),
                        )
                    }
                } else {
                    // The card detail retains all collection/category metadata. Avoid repeating
                    // the generic landmark/set line under a recognisable UNESCO label in the map list.
                    val unescoKind = place.unescoKind
                    if (unescoKind != null) UnescoBadge(unescoKind, place.id)
                    else UnescoAttractionMetadata(place.categoryCode, place.setCodes)
                    val secondaryMeta = buildList {
                        if (unmapped) add(strings.text(UiTextWorld.EXPLORE_UNMAPPED_HEADING))
                        if (place.componentCount > 1) add(strings.text(UiTextWorld.EXPLORE_COMPONENTS_COUNT, place.componentCount))
                    }.joinToString(" · ")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (stateKnown && place.canRecordVisit) {
                            Text(
                                text = stateLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = stateColor,
                                modifier = Modifier.testTag("explore-ink-${place.id}-${inkState.name}"),
                            )
                        }
                        place.rarity?.let { RarityBadge(it) }
                        if (secondaryMeta.isNotEmpty()) {
                            Text(
                                text = if (stateKnown && place.canRecordVisit) "· $secondaryMeta" else secondaryMeta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    ExploreExperiencePillRow(
                        experience = place.experience,
                        currentUtcMonth = utcMonth,
                        tagPrefix = "explore-experience-${place.id}",
                        modifier = Modifier.padding(top = 3.dp).testTag("explore-experience-pills-${place.id}"),
                    )
                }
            }
            place.publishedScore?.let {
                Text(it.score.display(strings), style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            if (bulkOn) Checkbox(checked = bulkMarked, onCheckedChange = null)
            else if (quick && model != null && session != null) ExploreRowActions(place, model, session)
            else IconButton(
                onClick = onOpenClick,
                modifier = Modifier.size(48.dp).testTag("explore-place-open-${place.id}"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "${strings.text(UiTextWorld.EXPLORE_OPEN_PLACE)}: ${place.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (compact) HorizontalDivider(
            modifier = Modifier.padding(start = if (phoneRows) 31.dp else 54.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .35f),
        )
        if (model != null && session != null && !bulkOn && !quick) {
            PlaceActions(
                model = model,
                placeId = place.id,
                placeName = place.name,
                enabled = !session.busy,
                detailed = false,
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                onBeen = { session.been(place.id) },
                onWant = { session.launch { session.want(place.id, model.wantAction) } },
                onLink = { evidenceId -> session.launch { session.want(place.id, WantAction.LINK, evidenceId = evidenceId) } },
                onUnlink = { session.launch { session.want(place.id, WantAction.UNLINK) } },
                onDeleteHistory = { episodeId ->
                    session.launch { session.want(place.id, WantAction.DELETE_HISTORY, episodeId = episodeId) }
                },
                onRetryConflict = { conflictId -> session.launch { session.retry(conflictId) } },
                onDiscardConflict = { conflictId -> session.launch { session.discard(conflictId) } },
            )
        }
        }
    }
}

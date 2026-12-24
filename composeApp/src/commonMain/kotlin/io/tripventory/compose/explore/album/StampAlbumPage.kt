package io.tripventory.compose.explore.album

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.explore.ExplorePlacePreview
import io.tripventory.compose.explore.ExploreSetMapActions
import io.tripventory.compose.explore.ExploreStoreSnapshot
import io.tripventory.compose.explore.SetMemberFilter
import io.tripventory.compose.explore.setDisplayName
import io.tripventory.compose.explore.setEmblemCategory
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.InkState
import io.tripventory.compose.art.InkState as ArtInkState

internal val AlbumGold = Color(0xFFF5C95C)
internal val AlbumGoldSurface = Color(0xFF2B2310)
internal val AlbumWantAmber = Color(0xFFF59E0B)

/**
 * Individual Stamp Album page (`TV-828`, `#/explore/album/<kind>/<code>`):
 * displays a country, continent or set as a lazy miniature stamp grid or TV-336-style list,
 * with exact index-backed counts, catalogue edition, descriptive milestones, gold seal on 100%,
 * tap → place preview, TV-810 Map link, and 9:16 Studio share card export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampAlbumPage(
    catalogue: ExploreCatalogue,
    snapshot: ExploreStoreSnapshot,
    scope: AlbumScope,
    api: TravelDataApi,
    privacySettings: PrivacySettingsResponseDto?,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onOpenMapWithFilter: (AlbumScope, SetMemberFilter) -> Unit,
    onOpenAlbumSet: (String) -> Unit,
    onOpenPrivacySettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current

    var displayMode by remember(scope) { mutableStateOf(AlbumDisplayMode.ALBUM) }
    var groupByCountry by remember(scope) { mutableStateOf(false) }
    var searchQuery by remember(scope) { mutableStateOf("") }
    var statusFilter by remember(scope) { mutableStateOf(ExploreStatusFilter.ALL) }
    var sharePanelOpen by remember(scope) { mutableStateOf(false) }
    var selectedPlaceId by remember(scope) { mutableStateOf<String?>(null) }
    var selectedDetail by remember(api, selectedPlaceId, strings.language.code) { mutableStateOf<EntityDetailDto?>(null) }
    var detailFailed by remember(api, selectedPlaceId, strings.language.code) { mutableStateOf(false) }
    var detailRetryTick by remember(api, selectedPlaceId, strings.language.code) { mutableStateOf(0) }

    val page = remember(catalogue, snapshot.state, scope, searchQuery, statusFilter, strings.language) {
        StampAlbumEngine.buildPage(
            catalogue = catalogue,
            state = snapshot.state,
            scope = scope,
            searchQuery = searchQuery,
            statusFilter = statusFilter,
            monthShortName = strings::shortMonthName,
        )
    }

    val title = albumScopeTitle(scope)
    val kindLabel = albumScopeKindSingular(scope.kind)
    val milestoneLabel = page.highestMilestone?.let { milestoneLabel(it) }
    val countryNames = remember(strings.language) { TerritoryNames.allFor(strings.language) }
    val selectedPlace = remember(selectedPlaceId, catalogue) {
        selectedPlaceId?.let { catalogue.index.findById(it) }
    }

    LaunchedEffect(api, selectedPlaceId, selectedPlace?.canRecordVisit, strings.language.code, detailRetryTick) {
        val id = selectedPlaceId ?: return@LaunchedEffect
        if (selectedPlace?.canRecordVisit != true) return@LaunchedEffect
        selectedDetail = null
        detailFailed = false
        cancellableRunCatching { api.entityDetail(id) }
            .onSuccess { returned ->
                val detail = returned?.takeIf { it.id == id }
                selectedDetail = detail
                detailFailed = detail == null
            }
            .onFailure { detailFailed = true }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("stamp-album-page"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onBack()
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-back"),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(strings.text(UiTextWorld.EXPLORE_ALBUM_BACK))
            }
            AlbumEditionInfo(page.catalogueEdition, "stamp-album-edition")
        }

        StampAlbumHeaderCard(
            page = page,
            title = title,
            kindLabel = kindLabel,
            milestoneLabel = milestoneLabel,
            sharePanelOpen = sharePanelOpen,
            onToggleSharePanel = { sharePanelOpen = !sharePanelOpen },
            onOpenMap = { memberFilter -> onOpenMapWithFilter(scope, memberFilter) },
        )

        if (sharePanelOpen) {
            StampAlbumSharePanel(
                page = page,
                title = title,
                subtitle = "${strings.text(UiTextWorld.EXPLORE_ALBUM_TITLE)} · $kindLabel",
                milestoneLabel = milestoneLabel,
                privacySettings = privacySettings,
                onOpenPrivacySettings = onOpenPrivacySettings,
            )
        }

        selectedPlace?.let { place ->
            Column(Modifier.fillMaxWidth().testTag(if (selectedDetail != null) "stamp-album-preview-loaded-${place.id}" else "stamp-album-preview-pending-${place.id}")) {
                if (place.canRecordVisit && selectedDetail == null && !detailFailed) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().testTag("stamp-album-preview-loading-${place.id}"))
                }
                ExplorePlacePreview(
                    place = place,
                    detail = selectedDetail,
                    // Album cards are not the map-marker what-if surface. No fabricated prediction.
                    impact = null,
                    impactEligible = false,
                    selectedCountrySideIds = emptySet(),
                    snapshot = snapshot,
                    countryNamesByIso3 = countryNames,
                    distanceKm = null,
                    onOpenCollection = { code ->
                        selectedPlaceId = null
                        onOpenAlbumSet(code)
                    },
                    onRetryDetail = if (detailFailed) { { detailFailed = false; detailRetryTick++ } } else null,
                    onToggleCountrySide = {},
                    onRetryImpact = null,
                    onOpen = { onOpenEntity(place.id) },
                    onClose = { selectedPlaceId = null },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }

        if (page.total == 0) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("stamp-album-empty"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_ALBUM_EMPTY_PAGE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            return@Column
        }

        // Controls: Album / List mode, optional country grouping, status chips, scoped search
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = displayMode == AlbumDisplayMode.ALBUM,
                        onClick = { displayMode = AlbumDisplayMode.ALBUM },
                        label = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_MODE_ALBUM)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-mode-album"),
                    )
                    FilterChip(
                        selected = displayMode == AlbumDisplayMode.LIST,
                        onClick = { displayMode = AlbumDisplayMode.LIST },
                        label = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_MODE_LIST)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-mode-list"),
                    )
                    if (displayMode == AlbumDisplayMode.LIST && scope.kind != AlbumScopeKind.COUNTRY) {
                        FilterChip(
                            selected = groupByCountry,
                            onClick = { groupByCountry = !groupByCountry },
                            label = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_GROUP_BY_COUNTRY)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-group-country"),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        ExploreStatusFilter.ALL to UiTextEntity.SET_FILTER_ALL,
                        ExploreStatusFilter.BEEN to UiTextEntity.SET_FILTER_COLLECTED,
                        ExploreStatusFilter.NOT_BEEN to UiTextEntity.SET_FILTER_MISSING,
                        ExploreStatusFilter.WANT to UiTextWorld.EXPLORE_STATE_WANT,
                    ).forEach { (filter, labelKey) ->
                        FilterChip(
                            selected = statusFilter == filter,
                            onClick = { statusFilter = filter },
                            label = { Text(strings.text(labelKey)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-filter-${filter.name.lowercase()}"),
                        )
                    }
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_SEARCH_PLACEHOLDER)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(48.dp).testTag("stamp-album-search-clear"),
                            ) {
                                Icon(Icons.Filled.Clear, contentDescription = strings.text(UiTextWorld.EXPLORE_ALBUM_CLEAR_FILTERS))
                            }
                        }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("stamp-album-search"),
                )
            }
        }

        if (page.filteredItems.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().testTag("stamp-album-no-matches"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_ALBUM_NO_MATCHES),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            searchQuery = ""
                            statusFilter = ExploreStatusFilter.ALL
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-clear-filters"),
                    ) {
                        Text(strings.text(UiTextWorld.EXPLORE_ALBUM_CLEAR_FILTERS))
                    }
                }
            }
            return@Column
        }

        if (displayMode == AlbumDisplayMode.ALBUM) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 128.dp),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).testTag("stamp-album-grid"),
            ) {
                items(page.filteredItems, key = { it.place.id }) { item ->
                    StampMiniatureTile(
                        item = item,
                        selected = item.place.id == selectedPlaceId,
                        onClick = { selectedPlaceId = item.place.id },
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).testTag("stamp-album-list"),
            ) {
                if (groupByCountry && scope.kind != AlbumScopeKind.COUNTRY) {
                    page.countryGroups.forEach { group ->
                        item(key = "group-${group.iso3}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 2.dp)
                                    .testTag("stamp-album-country-group-${group.iso3}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = TerritoryNames.nameFor(group.iso3, strings.language),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "${strings.integer(group.inkedCount.toLong())} / ${strings.integer(group.totalCount.toLong())}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        }
                        items(group.items, key = { "${group.iso3}-${it.place.id}" }) { item ->
                            StampListRow(
                                item = item,
                                selected = item.place.id == selectedPlaceId,
                                onClick = { selectedPlaceId = item.place.id },
                            )
                        }
                    }
                } else {
                    items(page.filteredItems, key = { it.place.id }) { item ->
                        StampListRow(
                            item = item,
                            selected = item.place.id == selectedPlaceId,
                            onClick = { selectedPlaceId = item.place.id },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StampAlbumHeaderCard(
    page: StampAlbumPageData,
    title: String,
    kindLabel: String,
    milestoneLabel: String?,
    sharePanelOpen: Boolean,
    onToggleSharePanel: () -> Unit,
    onOpenMap: (SetMemberFilter) -> Unit,
) {
    val strings = LocalUiStrings.current
    val borderColor = if (page.isComplete) AlbumGold.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (page.isComplete) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth().testTag("stamp-album-header"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumCoverEmblem(scope = page.scope, coverPlace = page.coverPlace, isComplete = page.isComplete)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = kindLabel.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (page.isComplete) AlbumGold else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (page.total > 0) {
                        Text(
                            text = "${strings.text(UiTextWorld.EXPLORE_ALBUM_INKED_OF, strings.integer(page.inked.toLong()), strings.integer(page.total.toLong()))} · ${albumProgressLabel(page.inked, page.total)}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (page.isComplete) AlbumGold else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("stamp-album-progress"),
                        )
                    }
                }
            }

            if (page.total > 0) {
                // Progress track with descriptive milestone markers (25/50/75/90/100%)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    if (page.fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(page.fraction)
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (page.isComplete) AlbumGold else MaterialTheme.colorScheme.primary),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("stamp-album-milestones"),
                ) {
                    if (page.isComplete) {
                        GoldSealBadge()
                    }
                    AlbumMilestone.entries.forEach { milestone ->
                        val reached = milestone in page.reachedMilestones
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = when {
                                reached && milestone == AlbumMilestone.COMPLETE -> AlbumGoldSurface
                                reached -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    reached && milestone == AlbumMilestone.COMPLETE -> AlbumGold.copy(alpha = 0.75f)
                                    reached -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                                },
                            ),
                        ) {
                            Text(
                                text = "${milestone.percent}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                                color = when {
                                    reached && milestone == AlbumMilestone.COMPLETE -> AlbumGold
                                    reached -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                if (milestoneLabel != null && !page.isComplete) {
                    Text(
                        text = milestoneLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExploreSetMapActions(
                    tag = "album-${page.scope.kind.routeSegment}-${page.scope.normalizedCode.lowercase()}",
                    onBrowse = onOpenMap,
                )
                TextButton(
                    onClick = onToggleSharePanel,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-export-toggle"),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(strings.text(UiTextWorld.EXPLORE_ALBUM_EXPORT_CARD))
                }
            }
        }
    }
}

@Composable
internal fun GoldSealBadge(modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = AlbumGoldSurface,
        border = BorderStroke(1.dp, AlbumGold.copy(alpha = 0.85f)),
        modifier = modifier.testTag("stamp-album-gold-seal"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Star, contentDescription = null, tint = AlbumGold, modifier = Modifier.size(14.dp))
            Text(
                text = strings.text(UiTextWorld.EXPLORE_ALBUM_GOLD_SEAL),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = AlbumGold,
            )
        }
    }
}

@Composable
internal fun AlbumCoverEmblem(
    scope: AlbumScope,
    coverPlace: ExplorePlace?,
    isComplete: Boolean,
    modifier: Modifier = Modifier,
) {
    val category = if (scope.kind == AlbumScopeKind.SET) {
        setEmblemCategory(scope.normalizedCode)
    } else {
        CollectibleCategory.fromPlaceCode(coverPlace?.categoryCode) ?: CollectibleCategory.LANDMARK
    }
    val tint = if (isComplete) AlbumGold else MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(64.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isComplete) AlbumGoldSurface else tint.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (coverPlace != null && !coverPlace.artKey.isNullOrBlank()) {
            PlaceArt(
                artKey = coverPlace.artKey,
                category = category,
                state = ArtInkState.INKED,
                size = 56.dp,
                rarity = coverPlace.rarity,
                reducedMotion = true,
            )
        } else {
            CollectibleEmblem(category = category, tint = tint, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun StampMiniatureTile(
    item: AlbumStampItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val artState = when (item.inkState) {
        InkState.INKED -> ArtInkState.INKED
        InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
        InkState.WANT -> ArtInkState.WANT
        InkState.GHOST -> ArtInkState.GHOST
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        item.isInked -> AlbumGold.copy(alpha = 0.55f)
        item.inkState == InkState.WANT -> AlbumWantAmber.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    }
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        item.isInked -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val category = CollectibleCategory.fromPlaceCode(item.place.categoryCode) ?: CollectibleCategory.LANDMARK
    val postmark = if (item.isInked) Postmark(item.place.name, item.postmarkDate) else null

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("stamp-album-tile-${item.place.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PlaceArt(
                artKey = item.place.artKey,
                category = category,
                state = artState,
                size = 68.dp,
                rarity = item.place.rarity,
                postmark = postmark,
                reducedMotion = true,
            )
            Text(
                text = item.place.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (item.isInked) FontWeight.SemiBold else FontWeight.Normal,
                color = if (item.isInked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                minLines = 2,
            )
            when {
                item.postmarkDate != null -> Text(
                    text = item.postmarkDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = AlbumGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("stamp-album-postmark-${item.place.id}"),
                )
                item.inkState == InkState.WANT -> Text(
                    text = strings.text(UiTextWorld.EXPLORE_STATE_WANT),
                    style = MaterialTheme.typography.labelSmall,
                    color = AlbumWantAmber,
                    maxLines = 1,
                )
                item.isInked -> Text(
                    text = strings.text(UiTextWorld.EXPLORE_STATE_INKED),
                    style = MaterialTheme.typography.labelSmall,
                    color = TripventorySemanticColors.success,
                    maxLines = 1,
                )
                else -> Spacer(Modifier.height(14.dp))
            }
            if (item.isTransboundary) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = strings.text(
                            UiTextWorld.EXPLORE_ALBUM_TRANSBOUNDARY_BADGE,
                            strings.integer(item.place.countryIso3.distinct().size.toLong()),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StampListRow(
    item: AlbumStampItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val artState = when (item.inkState) {
        InkState.INKED -> ArtInkState.INKED
        InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
        InkState.WANT -> ArtInkState.WANT
        InkState.GHOST -> ArtInkState.GHOST
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("stamp-album-row-${item.place.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CollectionArtwork(
                artKey = item.place.artKey,
                categoryCode = item.place.categoryCode,
                kind = item.place.unescoKind,
                visited = item.isInked,
                artInkState = artState,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = item.place.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item.place.rarity?.let { RarityBadge(it) }
                    val countries = item.place.countryIso3.distinct().joinToString(" · ") {
                        TerritoryNames.nameFor(it, strings.language)
                    }
                    if (countries.isNotEmpty()) {
                        Text(
                            text = countries,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val stateLabel = when (item.inkState) {
                    InkState.INKED -> item.postmarkDate ?: strings.text(UiTextWorld.EXPLORE_STATE_INKED)
                    InkState.GO_AGAIN -> item.postmarkDate ?: strings.text(UiTextWorld.EXPLORE_STATE_GO_AGAIN)
                    InkState.WANT -> strings.text(UiTextWorld.EXPLORE_STATE_WANT)
                    InkState.GHOST -> strings.text(UiTextEntity.SET_FILTER_MISSING)
                }
                val stateColor = when (item.inkState) {
                    InkState.INKED, InkState.GO_AGAIN -> AlbumGold
                    InkState.WANT -> AlbumWantAmber
                    InkState.GHOST -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = stateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = stateColor,
                )
            }
        }
    }
}

@Composable
internal fun albumScopeTitle(scope: AlbumScope): String {
    val strings = LocalUiStrings.current
    return when (scope.kind) {
        AlbumScopeKind.SET -> setDisplayName(scope.normalizedCode)
        AlbumScopeKind.CONTINENT -> strings.text("explore.continent_${scope.normalizedCode.lowercase()}")
        AlbumScopeKind.COUNTRY -> TerritoryNames.nameFor(scope.normalizedCode, strings.language)
    }
}

@Composable
internal fun albumScopeKindSingular(kind: AlbumScopeKind): String {
    val strings = LocalUiStrings.current
    return when (kind) {
        AlbumScopeKind.SET -> strings.text(UiTextWorld.EXPLORE_ALBUM_SCOPE_SET_SINGULAR)
        AlbumScopeKind.CONTINENT -> strings.text(UiTextWorld.EXPLORE_ALBUM_SCOPE_CONTINENT_SINGULAR)
        AlbumScopeKind.COUNTRY -> strings.text(UiTextWorld.EXPLORE_ALBUM_SCOPE_COUNTRY_SINGULAR)
    }
}

@Composable
internal fun milestoneLabel(milestone: AlbumMilestone): String {
    val strings = LocalUiStrings.current
    return when (milestone) {
        AlbumMilestone.QUARTER -> strings.text(UiTextWorld.EXPLORE_ALBUM_MILESTONE_25)
        AlbumMilestone.HALF -> strings.text(UiTextWorld.EXPLORE_ALBUM_MILESTONE_50)
        AlbumMilestone.THREE_QUARTERS -> strings.text(UiTextWorld.EXPLORE_ALBUM_MILESTONE_75)
        AlbumMilestone.ALMOST_COMPLETE -> strings.text(UiTextWorld.EXPLORE_ALBUM_MILESTONE_90)
        AlbumMilestone.COMPLETE -> strings.text(UiTextWorld.EXPLORE_ALBUM_MILESTONE_100)
    }
}

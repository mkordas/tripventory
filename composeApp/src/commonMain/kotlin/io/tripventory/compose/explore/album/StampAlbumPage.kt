package io.tripventory.compose.explore.album

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.explore.SetMapOptions
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.icons.CollectibleEmblems
import androidx.compose.ui.graphics.Brush
import io.tripventory.compose.explore.ExploreStoreSnapshot
import io.tripventory.compose.explore.SetMemberFilter
import io.tripventory.compose.explore.WATER_SET_CODES
import io.tripventory.compose.explore.WaterVisitInfo
import io.tripventory.compose.explore.setDisplayName
import io.tripventory.compose.explore.setEmblemCategory
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.InkState
import io.tripventory.compose.art.InkState as ArtInkState

internal val AlbumGold = Color(0xFFF5C95C)
internal val AlbumGoldSurface = Color(0xFF2B2310)
internal val AlbumWantAmber = Color(0xFFF59E0B)

private enum class AlbumAction { EDITION, MAP, SHARE }

internal class AlbumPageNavigationState {
    var displayMode by mutableStateOf(AlbumDisplayMode.ALBUM)
    var groupByCountry by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var statusFilter by mutableStateOf(ExploreStatusFilter.ALL)
    var searching by mutableStateOf(false)
    val gridScroll = androidx.compose.foundation.lazy.grid.LazyGridState()
    val listScroll = androidx.compose.foundation.lazy.LazyListState()
}

/**
 * Individual Stamp Album page (`TV-828`, `#/explore/album/<kind>/<code>`):
 * displays a country, continent or set as a lazy miniature stamp grid or TV-336-style list,
 * with exact index-backed counts, catalogue edition, descriptive milestones, gold seal on 100%,
 * tap → full place profile, TV-810 Map link, and 9:16 Studio share card export.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampAlbumPage(
    catalogue: ExploreCatalogue,
    snapshot: ExploreStoreSnapshot,
    scope: AlbumScope,
    navigationState: AlbumPageNavigationState,
    privacySettings: PrivacySettingsResponseDto?,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onOpenMapWithFilter: (AlbumScope, SetMemberFilter) -> Unit,
    onOpenPrivacySettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current

    var displayMode by navigationState::displayMode
    var groupByCountry by navigationState::groupByCountry
    var searchQuery by navigationState::searchQuery
    var statusFilter by navigationState::statusFilter
    var action by remember(scope) { mutableStateOf<AlbumAction?>(null) }
    fun toggle(target: AlbumAction) {
        focusManager.clearFocus(force = true)
        action = if (action == target) null else target
    }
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
    Column(
        modifier = modifier.fillMaxWidth().testTag("stamp-album-page"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val mapTag = "album-${scope.kind.routeSegment}-${scope.normalizedCode.lowercase()}"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onBack()
                    },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-back"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(strings.text(UiTextWorld.EXPLORE_ALBUM_BACK), style = MaterialTheme.typography.labelLarge)
                }
            }
            IconButton({ toggle(AlbumAction.EDITION) }, Modifier.size(48.dp).testTag("stamp-album-edition")) {
                Icon(Icons.Filled.Info, strings.text(UiTextWorld.EXPLORE_ALBUM_EDITION_LABEL), Modifier.size(19.dp),
                    tint = if (action == AlbumAction.EDITION) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton({ toggle(AlbumAction.MAP) }, Modifier.size(48.dp).testTag("explore-set-map-$mapTag")) {
                Icon(TripventoryIcons.Public, strings.text(UiTextWorld.EXPLORE_SET_OPEN_MAP), Modifier.size(21.dp),
                    tint = if (action == AlbumAction.MAP) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton({ toggle(AlbumAction.SHARE) }, Modifier.size(48.dp).testTag("stamp-album-export-toggle")) {
                Icon(Icons.Filled.Share, strings.text(UiTextWorld.EXPLORE_ALBUM_EXPORT_CARD), Modifier.size(19.dp),
                    tint = if (action == AlbumAction.SHARE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (action == AlbumAction.EDITION) {
            Text(strings.text(UiTextWorld.EXPLORE_ALBUM_EDITION, page.catalogueEdition), style = MaterialTheme.typography.bodySmall)
            if (page.total > 0) {
                AlbumMilestone.entries.forEach { step ->
                    val reached = step in page.reachedMilestones
                    Text(
                        milestoneLabel(step),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (reached) AlbumGold else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.testTag("stamp-album-milestone-${step.percent}"),
                    )
                }
            }
        }
        if (action == AlbumAction.MAP) {
            SetMapOptions(mapTag) { filter -> onOpenMapWithFilter(scope, filter) }
        }

        StampAlbumHeaderCard(
            page = page,
            title = title,
            kindLabel = kindLabel,
            milestoneLabel = milestoneLabel,
        )
        if (scope.kind == AlbumScopeKind.SET && scope.normalizedCode in WATER_SET_CODES) WaterVisitInfo()

        if (action == AlbumAction.SHARE) {
            StampAlbumSharePanel(
                page = page,
                title = title,
                subtitle = "${strings.text(UiTextWorld.EXPLORE_ALBUM_TITLE)} · $kindLabel",
                milestoneLabel = milestoneLabel,
                privacySettings = privacySettings,
                onOpenPrivacySettings = onOpenPrivacySettings,
            )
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

        AlbumControls(
            scope = scope,
            mode = displayMode, onMode = { displayMode = it },
            grouped = groupByCountry, onGroup = { groupByCountry = it },
            status = statusFilter, onStatus = { statusFilter = it },
            query = searchQuery, onQuery = { searchQuery = it },
            searching = navigationState.searching, onSearching = { navigationState.searching = it },
        )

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
                state = navigationState.gridScroll,
                columns = GridCells.Adaptive(minSize = 128.dp),
                contentPadding = PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).testTag("stamp-album-grid"),
            ) {
                items(page.filteredItems, key = { it.place.id }) { item ->
                    StampMiniatureTile(
                        item = item,
                        showCountryLabel = scope.kind != AlbumScopeKind.COUNTRY,
                        onClick = { focusManager.clearFocus(force = true); onOpenEntity(item.place.id) },
                    )
                }
            }
        } else {
            LazyColumn(
                state = navigationState.listScroll,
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
                                onClick = { focusManager.clearFocus(force = true); onOpenEntity(item.place.id) },
                            )
                        }
                    }
                } else {
                    items(page.filteredItems, key = { it.place.id }) { item ->
                        StampListRow(
                            item = item,
                            onClick = { focusManager.clearFocus(force = true); onOpenEntity(item.place.id) },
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
            modifier = Modifier.fillMaxWidth().background(
                Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), Color.Transparent))
            ).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (page.total > 0) {
                        Text(
                            text = "${strings.text(UiTextWorld.EXPLORE_ALBUM_INKED_OF, strings.integer(page.inked.toLong()), strings.integer(page.total.toLong()))} · ${albumProgressLabel(page.inked, page.total)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (page.isComplete) AlbumGold else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("stamp-album-progress"),
                        )
                    }
                }
            }

            if (page.total > 0) {
                AlbumProgressTrack(page.fraction, page.isComplete, Modifier.testTag("stamp-album-milestones"), showMilestones = true)
                if (page.isComplete) GoldSealBadge()
                if (milestoneLabel != null && !page.isComplete) {
                    Text(
                        text = milestoneLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

        }
    }
}

@Composable
internal fun AlbumProgressTrack(
    fraction: Float,
    complete: Boolean,
    modifier: Modifier = Modifier,
    showMilestones: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.surfaceContainerHighest)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f) }
            .drawWithContent {
                drawContent()
                if (showMilestones) {
                    AlbumMilestone.entries.forEach { step ->
                        if (step.percent < 100) {
                            val x = size.width * step.percent / 100f
                            drawLine(colors.surface.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        }
                    }
                }
            },
    ) {
        if (clamped > 0f) {
            Box(Modifier.fillMaxWidth(clamped).height(4.dp).clip(CircleShape)
                .background(if (complete) AlbumGold else colors.primary))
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
                modifier = Modifier.size(56.dp),
                missingArt = { CollectibleEmblem(category, tint, Modifier.size(32.dp)) },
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
    showCountryLabel: Boolean,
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
        item.isInked -> AlbumGold.copy(alpha = 0.55f)
        item.inkState == InkState.WANT -> AlbumWantAmber.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    }
    val containerColor = when {
        item.isInked -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val category = CollectibleCategory.fromPlaceCode(item.place.categoryCode) ?: CollectibleCategory.LANDMARK
    val postmark = if (item.isInked) Postmark(item.place.name, item.postmarkDate) else null

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("stamp-album-tile-${item.place.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            PlaceArt(
                artKey = item.place.artKey,
                category = category,
                state = artState,
                size = 72.dp,
                modifier = Modifier.size(72.dp),
                missingArt = {
                    val pictogram = when (item.place.artKey) {
                        "sight-machu-picchu" -> CollectibleEmblems.MountainPeak
                        "sight-petra" -> CollectibleEmblems.Ruins
                        else -> CollectibleEmblems.collectionPictogram(item.place.artKey)
                    }
                    val tint = when {
                        item.isInked -> AlbumGold
                        item.inkState == InkState.WANT -> AlbumWantAmber
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Box(Modifier.size(58.dp).clip(CircleShape).background(tint.copy(alpha = 0.09f)),
                        contentAlignment = Alignment.Center) {
                        if (pictogram != null) Icon(pictogram, null, Modifier.size(32.dp), tint)
                        else CollectibleEmblem(category, tint, Modifier.size(32.dp))
                    }
                },
                rarity = item.place.rarity,
                postmark = postmark,
                reducedMotion = true,
            )
            Text(
                text = item.place.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 3,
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
                showCountryLabel -> Text(
                    item.place.countryIso3.firstOrNull()?.let { TerritoryNames.nameFor(it, strings.language) }.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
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
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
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

package io.tripventory.compose.explore.album

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.explore.ExploreViewModel
import io.tripventory.compose.explore.SetMemberFilter
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.launch

/**
 * Stamp Album destination (`TV-828`, `#/explore/album/...`):
 * - Hub mode (`albumKind == null || albumCode == null`): global deduplicated totals,
 *   Completed Showcase, and browse tabs for Sets, Continents (from M49) and Countries.
 * - Page mode (`#/explore/album/<kind>/<code>`): delegates to [StampAlbumPage].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StampAlbumScreen(
    viewModel: ExploreViewModel,
    api: TravelDataApi,
    placeCatalogue: PlaceOfflineCatalogue?,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    albumKind: String? = null,
    albumCode: String? = null,
    sharedStore: ExploreStateStore? = null,
    onAlbumRouteChanged: (String?, String?) -> Unit,
    onOpenEntity: (String) -> Unit,
    onOpenMapWithFilter: (AlbumScope, SetMemberFilter) -> Unit,
    onOpenPrivacySettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()

    val exploreStore = remember(sharedStore, accountNamespace, api, readCache, offlineOutbox) {
        sharedStore ?: ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()
    var storeInitialized by remember(exploreStore) { mutableStateOf(false) }
    var privacySettings by remember(accountNamespace) { mutableStateOf<PrivacySettingsResponseDto?>(null) }

    LaunchedEffect(exploreSnapshot, storeInitialized) {
        if (storeInitialized) {
            viewModel.updateExploreSnapshot(exploreSnapshot)
        }
    }

    LaunchedEffect(strings.language, active) {
        if (active) {
            cancellableRunCatching { TerritoryNames.ensureLoaded(strings.language) }
        }
    }

    val disconnected by io.tripventory.compose.OfflineMode.disconnected.collectAsState()
    LaunchedEffect(placeCatalogue, strings.language.code, active, disconnected) {
        if (active) {
            viewModel.loadCatalogue(placeCatalogue, strings.language.code)
        }
    }

    LaunchedEffect(exploreStore, active, countryPrefsVersion, uiState.catalogue?.version, disconnected) {
        if (active) {
            val edition = uiState.catalogue?.version
            if (exploreStore.snapshot.value.serverRevision == null) {
                exploreStore.loadCached(expectedCatalogueEdition = edition)
            }
            storeInitialized = true
            if (!disconnected) exploreStore.refresh(expectedCatalogueEdition = edition)
        }
    }

    LaunchedEffect(active, exploreSnapshot.historyRevision, disconnected) {
        if (active && !disconnected && exploreSnapshot.historyRevision != null) {
            exploreStore.ensureFullHistory()
        }
    }

    LaunchedEffect(api, accountNamespace, active, disconnected) {
        if (active && !disconnected) {
            privacySettings = cancellableRunCatching { api.getPrivacySettings() }.getOrNull()
        }
    }

    val catalogue = uiState.catalogue
    if (catalogue == null) {
        if (uiState.catalogueLoading) {
            LoadingState(modifier = modifier)
        } else {
            RetryState(
                error = UserFacingError(strings.text(UiText.GENERIC_ERROR)),
                onRetry = {
                    coroutineScope.launch {
                        viewModel.loadCatalogue(placeCatalogue, strings.language.code, forceRefresh = true)
                    }
                },
                modifier = modifier,
            )
        }
        return
    }

    val activeKind = AlbumScopeKind.fromSegment(albumKind)
    val activeCode = albumCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
    if (activeKind != null && activeCode != null) {
        StampAlbumPage(
            catalogue = catalogue,
            snapshot = exploreSnapshot,
            scope = AlbumScope(activeKind, activeCode),
            api = api,
            privacySettings = privacySettings,
            onBack = { onAlbumRouteChanged(activeKind.routeSegment, null) },
            onOpenEntity = onOpenEntity,
            onOpenMapWithFilter = onOpenMapWithFilter,
            onOpenAlbumSet = { setCode -> onAlbumRouteChanged(AlbumScopeKind.SET.routeSegment, setCode) },
            onOpenPrivacySettings = onOpenPrivacySettings,
            modifier = modifier,
        )
        return
    }

    var browseKind by remember(accountNamespace, activeKind) {
        mutableStateOf(activeKind ?: AlbumScopeKind.SET)
    }
    var countrySearch by remember(accountNamespace) { mutableStateOf("") }

    val globalTotals = remember(catalogue, exploreSnapshot.state) {
        StampAlbumEngine.globalTotals(catalogue, exploreSnapshot.state)
    }
    val hasTransboundary = remember(catalogue) {
        StampAlbumEngine.hasTransboundaryPlaces(catalogue)
    }
    val completedShowcase = remember(catalogue, exploreSnapshot.state) {
        StampAlbumEngine.completedShowcase(catalogue, exploreSnapshot.state)
    }
    val allTerritoryCodes = remember(strings.language) {
        TerritoryNames.allFor(strings.language).keys.filter { it.length == 3 && it.all(Char::isLetter) }
    }
    val pages = remember(catalogue, exploreSnapshot.state, browseKind, allTerritoryCodes) {
        StampAlbumEngine.listPages(
            catalogue = catalogue,
            state = exploreSnapshot.state,
            kind = browseKind,
            extraCountryIso3s = if (browseKind == AlbumScopeKind.COUNTRY) allTerritoryCodes else emptyList(),
        )
    }
    val visiblePages = remember(pages, browseKind, countrySearch, strings.language) {
        if (browseKind != AlbumScopeKind.COUNTRY) {
            pages
        } else {
            val q = countrySearch.trim().lowercase()
            if (q.isEmpty()) {
                // Show countries with places first so the hub stays focused; searching reveals zero-member countries too.
                pages.filter { it.total > 0 }
            } else {
                pages.filter { summary ->
                    val name = TerritoryNames.nameFor(summary.scope.normalizedCode, strings.language).lowercase()
                    name.contains(q) || summary.scope.normalizedCode.lowercase().contains(q)
                }
            }
        }
    }

    val globalFraction = if (globalTotals.total <= 0) 0f else (globalTotals.been.toFloat() / globalTotals.total).coerceIn(0f, 1f)

    Column(
        modifier = modifier.fillMaxWidth().testTag("stamp-album-hub"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero banner with deduplicated totals + catalogue edition
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_ALBUM_TITLE),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    AlbumEditionInfo(catalogue.version, "stamp-album-hub-edition")
                }
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_ALBUM_SUBTITLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${strings.text(UiTextWorld.EXPLORE_ALBUM_INKED_OF, strings.integer(globalTotals.been.toLong()), strings.integer(globalTotals.total.toLong()))} · ${albumProgressLabel(globalTotals.been, globalTotals.total)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("stamp-album-global-totals"),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    if (globalFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(globalFraction)
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (globalTotals.total > 0 && globalTotals.been == globalTotals.total) AlbumGold else MaterialTheme.colorScheme.primary),
                        )
                    }
                }
                if (hasTransboundary) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_ALBUM_TRANSBOUNDARY_NOTE),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Completed Showcase strip (100% inked pages with Gold Seal)
        if (completedShowcase.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("stamp-album-completed-showcase"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_ALBUM_COMPLETED_SHOWCASE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = AlbumGold,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(completedShowcase, key = { "${it.scope.kind.routeSegment}-${it.scope.normalizedCode}" }) { summary ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = AlbumGoldSurface,
                            border = BorderStroke(1.dp, AlbumGold.copy(alpha = 0.75f)),
                            modifier = Modifier
                                .widthIn(min = 190.dp, max = 240.dp)
                                .clickable(role = Role.Button) {
                                    onAlbumRouteChanged(summary.scope.kind.routeSegment, summary.scope.normalizedCode)
                                }
                                .testTag("stamp-album-showcase-${summary.scope.kind.routeSegment}-${summary.scope.normalizedCode}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AlbumCoverEmblem(scope = summary.scope, coverPlace = summary.coverPlace, isComplete = true)
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = albumScopeTitle(summary.scope),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = AlbumGold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = strings.text(
                                            UiTextWorld.EXPLORE_ALBUM_INKED_OF,
                                            strings.integer(summary.inked.toLong()),
                                            strings.integer(summary.total.toLong()),
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Dimension switcher: Sets / Continents / Countries
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                AlbumScopeKind.SET to UiTextWorld.EXPLORE_ALBUM_SCOPE_SET,
                AlbumScopeKind.CONTINENT to UiTextWorld.EXPLORE_ALBUM_SCOPE_CONTINENT,
                AlbumScopeKind.COUNTRY to UiTextWorld.EXPLORE_ALBUM_SCOPE_COUNTRY,
            ).forEach { (kind, labelKey) ->
                FilterChip(
                    selected = browseKind == kind,
                    onClick = { browseKind = kind },
                    label = { Text(strings.text(labelKey)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("stamp-album-browse-${kind.routeSegment}"),
                )
            }
        }

        if (browseKind == AlbumScopeKind.COUNTRY) {
            OutlinedTextField(
                value = countrySearch,
                onValueChange = { countrySearch = it },
                singleLine = true,
                placeholder = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_SEARCH_COUNTRIES)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (countrySearch.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { countrySearch = "" },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Filled.Clear, contentDescription = strings.text(UiTextWorld.EXPLORE_ALBUM_CLEAR_FILTERS))
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth().testTag("stamp-album-country-search"),
            )
        }

        // Page index cards (2-column on wide desktop, 1-column on phone)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val twoColumns = maxWidth >= 680.dp
            if (twoColumns) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    visiblePages.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEach { summary ->
                                AlbumSummaryCard(
                                    summary = summary,
                                    onClick = {
                                        onAlbumRouteChanged(summary.scope.kind.routeSegment, summary.scope.normalizedCode)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Box(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    visiblePages.forEach { summary ->
                        AlbumSummaryCard(
                            summary = summary,
                            onClick = {
                                onAlbumRouteChanged(summary.scope.kind.routeSegment, summary.scope.normalizedCode)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** Keep the actual edition available on demand, without showing an opaque revision in the primary heading. */
@Composable
internal fun AlbumEditionInfo(edition: String, tag: String) {
    val strings = LocalUiStrings.current
    var expanded by remember(edition) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
        Text(
            if (expanded) strings.text(UiTextWorld.EXPLORE_ALBUM_EDITION, edition)
            else strings.text(UiTextWorld.EXPLORE_ALBUM_EDITION_LABEL),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun AlbumSummaryCard(
    summary: AlbumPageSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val borderColor = if (summary.isComplete) AlbumGold.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (summary.isComplete) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("stamp-album-card-${summary.scope.kind.routeSegment}-${summary.scope.normalizedCode}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumCoverEmblem(
                    scope = summary.scope,
                    coverPlace = summary.coverPlace,
                    isComplete = summary.isComplete,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = albumScopeTitle(summary.scope),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (summary.total == 0) strings.text(UiTextWorld.EXPLORE_ALBUM_EMPTY_PAGE)
                            else "${strings.text(UiTextWorld.EXPLORE_ALBUM_INKED_OF, strings.integer(summary.inked.toLong()), strings.integer(summary.total.toLong()))} · ${albumProgressLabel(summary.inked, summary.total)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (summary.isComplete) AlbumGold else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (summary.isComplete) {
                        GoldSealBadge()
                    } else if (summary.highestMilestone != null) {
                        Text(
                            text = milestoneLabel(summary.highestMilestone),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                if (summary.fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(summary.fraction)
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (summary.isComplete) AlbumGold else MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
    }
}

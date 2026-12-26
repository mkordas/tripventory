package io.tripventory.compose.explore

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.EraStops
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OverviewEraScrubber
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.labelKey
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreLedgerSnapshot
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreStats
import io.tripventory.shared.explore.FulfilledDream
import io.tripventory.shared.explore.LedgerBreakdownRow
import io.tripventory.shared.explore.OpenDream
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import io.tripventory.compose.art.InkState as ArtInkState

private const val INITIAL_FULFILLED_LIMIT = 6
private const val INITIAL_CATEGORY_LIMIT = 8

/**
 * Atlas ledger screen (`TV-887`, `#/explore/ledger`):
 * retrospective summary of inked share by rarity, continent, category, curated set, and UNESCO kind,
 * rarest inked place, fulfilled dreams, longest-waiting open dream, and integrated Time Machine scrubbing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AtlasLedger(
    viewModel: ExploreViewModel,
    api: TravelDataApi,
    placeCatalogue: PlaceOfflineCatalogue?,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    flights: LedgerFlights?,
    airports: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    airportCatalogueRefreshPending: Boolean,
    sharedStore: ExploreStateStore? = null,
    onOpenEntity: (String) -> Unit,
    onOpenMapAtYear: (Int?) -> Unit,
    onOpenVisits: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()

    val exploreStore = remember(sharedStore, accountNamespace, api, readCache, offlineOutbox) {
        sharedStore ?: ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()
    var storeInitialized by remember(exploreStore) { mutableStateOf(false) }
    LaunchedEffect(exploreSnapshot, storeInitialized) {
        if (storeInitialized) {
            viewModel.updateExploreSnapshot(exploreSnapshot)
        }
    }

    LaunchedEffect(placeCatalogue, strings.language.code, active) {
        if (active) {
            viewModel.loadCatalogue(placeCatalogue, strings.language.code)
        }
    }

    LaunchedEffect(exploreStore, active, countryPrefsVersion, uiState.catalogue?.version) {
        if (active) {
            val edition = uiState.catalogue?.version
            if (exploreStore.snapshot.value.serverRevision == null) {
                exploreStore.loadCached(expectedCatalogueEdition = edition)
            }
            storeInitialized = true
            exploreStore.refresh(expectedCatalogueEdition = edition)
        }
    }

    LaunchedEffect(active, exploreSnapshot.historyRevision) {
        if (active && exploreSnapshot.historyRevision != null) {
            exploreStore.ensureFullHistory()
        }
    }

    var showAllFulfilled by remember(accountNamespace) { mutableStateOf(false) }
    var showAllCategories by remember(accountNamespace) { mutableStateOf(false) }

    val places = uiState.catalogue?.places.orEmpty()
    val fullState = uiState.stateSnapshot.state
    val asOfDate = remember(accountNamespace) {
        Clock.System.now().toLocalDateTime(TimeZone.UTC).date
    }
    val eraYears = remember(places, fullState) { ExploreStats.eraYears(places, fullState) }
    val effectiveSelectedYear = uiState.timeMachineYear?.takeIf { it in eraYears }
    val ledger = remember(places, fullState, effectiveSelectedYear, asOfDate) {
        ExploreStats.snapshot(places, fullState, throughYear = effectiveSelectedYear, asOfDate = asOfDate)
    }

    val retryCatalogue: () -> Unit = {
        scope.launch {
            viewModel.loadCatalogue(placeCatalogue, strings.language.code, forceRefresh = true)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-ledger-screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (uiState.stateSnapshot.isStale && (uiState.stateSnapshot.serverRevision != null || uiState.stateSnapshot.lastError != null)) {
            val offline = uiState.stateSnapshot.freshness == ExploreFreshness.STALE_OFFLINE
            OfflineOrStaleNotice(
                offline = offline,
                lastUpdated = if (offline) null else (uiState.catalogueLoadedDate ?: uiState.catalogue?.version),
            )
        }
        if (uiState.stateKnown && uiState.stateSnapshot.historyLoading) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_LEDGER_HISTORY_LOADING),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("explore-ledger-history-loading"),
            )
        } else if (uiState.stateKnown && !uiState.stateSnapshot.historyLoaded && uiState.stateSnapshot.historyError != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TripventorySemanticColors.warning.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("explore-ledger-history-notice"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_LEDGER_HISTORY_PARTIAL),
                        style = MaterialTheme.typography.bodySmall,
                        color = TripventorySemanticColors.warning,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { scope.launch { exploreStore.ensureFullHistory(forceRetry = true) } },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-ledger-history-retry"),
                    ) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                }
            }
        }

        when {
            uiState.catalogue == null && uiState.catalogueLoading -> LoadingState(tag = "explore-ledger-loading")
            uiState.catalogue == null && uiState.catalogueError != null -> RetryState(
                error = UserFacingError(strings.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE)),
                onRetry = retryCatalogue,
            )
            !uiState.stateKnown -> LoadingState(tag = "explore-ledger-loading")
            else -> BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 840.dp
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LedgerHeaderCard(
                        catalogueEdition = uiState.catalogue?.version,
                        eraYears = eraYears,
                        selectedYear = effectiveSelectedYear,
                        uncertainBeenCount = ledger.uncertainBeenPlaceIds.size,
                        uncertainFulfilledCount = ledger.uncertainFulfilledDreamEpisodeIds.size,
                        onYearChange = viewModel::setTimeMachineYear,
                        onOpenVisits = onOpenVisits,
                        onOpenMap = {
                            focusManager.clearFocus(force = true)
                            onOpenMapAtYear(effectiveSelectedYear)
                        },
                    )

                    LedgerKpiSection(ledger = ledger, wide = wide)

                    if (active && flights != null) {
                        uiState.catalogue?.let {
                            LedgerFlyover(it.index, airports, flights, effectiveSelectedYear, airportCatalogueRefreshPending)
                        }
                    }

                    LedgerSpotlights(
                        rarestInked = ledger.rarestInked,
                        longestOpenDream = ledger.longestOpenDream,
                        wide = wide,
                        onOpenEntity = { id ->
                            focusManager.clearFocus(force = true)
                            onOpenEntity(id)
                        },
                    )

                    LedgerFulfilledCard(
                        fulfilled = ledger.fulfilledDreams,
                        uncertainFulfilledCount = ledger.uncertainFulfilledDreamEpisodeIds.size,
                        showAll = showAllFulfilled,
                        onToggleShowAll = { showAllFulfilled = !showAllFulfilled },
                        onOpenEntity = { id ->
                            focusManager.clearFocus(force = true)
                            onOpenEntity(id)
                        },
                    )

                    val rarityCard: @Composable (Modifier) -> Unit = { m ->
                        LedgerBreakdownCard(
                            title = strings.text(UiTextWorld.EXPLORE_LEDGER_BY_RARITY),
                            rows = ledger.byRarity,
                            labelFor = { code ->
                                runCatching { RarityTier.valueOf(code) }.getOrNull()
                                    ?.let { strings.text(it.labelKey()) } ?: code
                            },
                            unclassifiedCount = ledger.unclassifiedRarityCount,
                            showOverlapNote = false,
                            testTag = "explore-ledger-rarity",
                            modifier = m,
                        )
                    }
                    val continentCard: @Composable (Modifier) -> Unit = { m ->
                        LedgerBreakdownCard(
                            title = strings.text(UiTextWorld.EXPLORE_LEDGER_BY_CONTINENT),
                            rows = ledger.byContinent,
                            labelFor = { code -> strings.text("explore.continent_${code.lowercase()}") },
                            unclassifiedCount = 0,
                            showOverlapNote = true,
                            testTag = "explore-ledger-continent",
                            modifier = m,
                        )
                    }
                    val visibleCategories = if (showAllCategories || ledger.byCategory.size <= INITIAL_CATEGORY_LIMIT) {
                        ledger.byCategory
                    } else {
                        ledger.byCategory.take(INITIAL_CATEGORY_LIMIT)
                    }
                    val categoryCard: @Composable (Modifier) -> Unit = { m ->
                        LedgerBreakdownCard(
                            title = strings.text(UiTextWorld.EXPLORE_LEDGER_BY_CATEGORY),
                            rows = visibleCategories,
                            labelFor = { code -> strings.text(UiTextEntity.CATEGORY_PREFIX + code.lowercase()) },
                            unclassifiedCount = ledger.unclassifiedCategoryCount,
                            showOverlapNote = false,
                            testTag = "explore-ledger-category",
                            footer = if (ledger.byCategory.size > INITIAL_CATEGORY_LIMIT) {
                                {
                                    TextButton(
                                        onClick = { showAllCategories = !showAllCategories },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-ledger-category-toggle"),
                                    ) {
                                        Text(
                                            if (showAllCategories) {
                                                strings.text(UiTextWorld.EXPLORE_LEDGER_SHOW_LESS)
                                            } else {
                                                strings.text(UiTextWorld.EXPLORE_LEDGER_SHOW_ALL, strings.integer(ledger.byCategory.size.toLong()))
                                            }
                                        )
                                    }
                                }
                            } else null,
                            modifier = m,
                        )
                    }
                    val setsCard: @Composable (Modifier) -> Unit = { m ->
                        LedgerSetsAndUnescoCard(
                            unescoRows = ledger.byUnescoKind,
                            setRows = ledger.bySet,
                            modifier = m,
                        )
                    }

                    if (wide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rarityCard(Modifier.weight(1f))
                            continentCard(Modifier.weight(1f))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            categoryCard(Modifier.weight(1f))
                            setsCard(Modifier.weight(1f))
                        }
                    } else {
                        rarityCard(Modifier.fillMaxWidth())
                        continentCard(Modifier.fillMaxWidth())
                        categoryCard(Modifier.fillMaxWidth())
                        setsCard(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LedgerHeaderCard(
    catalogueEdition: String?,
    eraYears: List<Int>,
    selectedYear: Int?,
    uncertainBeenCount: Int,
    uncertainFulfilledCount: Int,
    onYearChange: (Int?) -> Unit,
    onOpenMap: () -> Unit,
    onOpenVisits: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().testTag("explore-ledger-header"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wideHeader = maxWidth >= 680.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                val titleBlock: @Composable (Modifier) -> Unit = { m ->
                    Column(modifier = m, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = strings.text(UiTextWorld.EXPLORE_LEDGER_TITLE),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            catalogueEdition?.let { edition ->
                                Text(
                                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_EDITION, edition),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_LEDGER_RETROSPECTIVE),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val openButton: @Composable () -> Unit = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = onOpenMap,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-ledger-open-map"),
                        ) {
                            Icon(
                                imageVector = io.tripventory.compose.TripventoryIcons.Public,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(strings.text(UiTextWorld.EXPLORE_LEDGER_OPEN_MAP))
                        }
                        TextButton(
                            onClick = onOpenVisits,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("overview-progress-visits"),
                        ) {
                            Icon(Icons.Filled.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.text(UiTextWorld.VISIT_HISTORY))
                        }
                    }
                }
                if (wideHeader) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        titleBlock(Modifier.weight(1f))
                        openButton()
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        titleBlock(Modifier.fillMaxWidth())
                        openButton()
                    }
                }
            }

            if (eraYears.isNotEmpty()) {
                OverviewEraScrubber(
                    stops = EraStops(eraYears),
                    through = selectedYear,
                    onThroughChange = onYearChange,
                    title = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_TITLE),
                    throughLabel = { y -> strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_THROUGH, y.toString()) },
                    hint = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_HINT),
                    tagPrefix = "explore-ledger-era",
                )
            } else {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (uncertainBeenCount > 0 || uncertainFulfilledCount > 0) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = TripventorySemanticColors.warning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth().testTag("explore-ledger-uncertain"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (uncertainBeenCount > 0) {
                            Text(
                                text = strings.text(
                                    ledgerPluralKey(
                                        count = uncertainBeenCount,
                                        languageCode = strings.language.code,
                                        one = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_ONE,
                                        few = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_FEW,
                                        many = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_MANY,
                                    ),
                                    strings.integer(uncertainBeenCount.toLong()),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = TripventorySemanticColors.warning,
                            )
                        }
                        if (uncertainFulfilledCount > 0) {
                            Text(
                                text = strings.text(
                                    ledgerPluralKey(
                                        count = uncertainFulfilledCount,
                                        languageCode = strings.language.code,
                                        one = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_ONE,
                                        few = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_FEW,
                                        many = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_MANY,
                                    ),
                                    strings.integer(uncertainFulfilledCount.toLong()),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = TripventorySemanticColors.warning,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LedgerKpiSection(ledger: ExploreLedgerSnapshot, wide: Boolean) {
    val strings = LocalUiStrings.current
    val activeContinents = ledger.byContinent.count { it.inked > 0 }
    val cards = listOf(
        Triple(
            strings.text(UiTextWorld.EXPLORE_LEDGER_KPI_INKED),
            "${strings.integer(ledger.inkedCount.toLong())} / ${strings.integer(ledger.totalPlaces.toLong())}",
            "${strings.decimal(ledger.inkedSharePercent, 1)}%",
        ),
        Triple(
            strings.text(UiTextWorld.EXPLORE_LEDGER_KPI_FULFILLED),
            strings.integer(ledger.fulfilledDreams.size.toLong()),
            null,
        ),
        Triple(
            strings.text(UiTextWorld.EXPLORE_LEDGER_KPI_OPEN_DREAMS),
            strings.integer(ledger.openWantPlaceIds.size.toLong()),
            null,
        ),
        Triple(
            strings.text(UiTextWorld.EXPLORE_LEDGER_KPI_CONTINENTS),
            "${strings.integer(activeContinents.toLong())} / ${strings.integer(ledger.byContinent.size.toLong())}",
            null,
        ),
    )

    Column(modifier = Modifier.fillMaxWidth().testTag("explore-ledger-kpis"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                cards.forEachIndexed { idx, (label, value, detail) ->
                    LedgerKpiTile(label, value, detail, "explore-ledger-kpi-$idx", Modifier.weight(1f))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LedgerKpiTile(cards[0].first, cards[0].second, cards[0].third, "explore-ledger-kpi-0", Modifier.weight(1f))
                LedgerKpiTile(cards[1].first, cards[1].second, cards[1].third, "explore-ledger-kpi-1", Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LedgerKpiTile(cards[2].first, cards[2].second, cards[2].third, "explore-ledger-kpi-2", Modifier.weight(1f))
                LedgerKpiTile(cards[3].first, cards[3].second, cards[3].third, "explore-ledger-kpi-3", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LedgerKpiTile(label: String, value: String, detail: String?, tag: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier.testTag(tag),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 2)
            detail?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = TripventorySemanticColors.success)
            }
        }
    }
}

@Composable
private fun LedgerSpotlights(
    rarestInked: ExplorePlace?,
    longestOpenDream: OpenDream?,
    wide: Boolean,
    onOpenEntity: (String) -> Unit,
) {
    val rarestCard: @Composable (Modifier) -> Unit = { m ->
        RarestInkedCard(rarestInked, onOpenEntity, m)
    }
    val dreamCard: @Composable (Modifier) -> Unit = { m ->
        LongestOpenDreamCard(longestOpenDream, onOpenEntity, m)
    }
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            rarestCard(Modifier.weight(1f))
            dreamCard(Modifier.weight(1f))
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rarestCard(Modifier.fillMaxWidth())
            dreamCard(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RarestInkedCard(place: ExplorePlace?, onOpenEntity: (String) -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.testTag("explore-ledger-rarest"),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_LEDGER_RAREST),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (place == null) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_RAREST_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onOpenEntity(place.id) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LedgerPlaceArt(place, ArtInkState.INKED)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            place.rarity?.let { RarityBadge(it) }
                            val countryText = place.countryIso3.joinToString(" · ") { TerritoryNames.nameFor(it, strings.language) }
                            if (countryText.isNotEmpty()) {
                                Text(countryText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LongestOpenDreamCard(dream: OpenDream?, onOpenEntity: (String) -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.testTag("explore-ledger-longest-dream"),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_LEDGER_LONGEST_DREAM),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (dream == null) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_LONGEST_DREAM_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onOpenEntity(dream.place.id) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LedgerPlaceArt(dream.place, if (dream.isGoAgain) ArtInkState.GO_AGAIN else ArtInkState.WANT)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(dream.place.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val detail = buildList {
                            add(strings.text(UiTextWorld.EXPLORE_DREAM_MAP_WANTED_ON, strings.date(dream.wantedOn.toString())))
                            dream.waitingDays?.let { days ->
                                add(
                                    strings.text(
                                        ledgerPluralKey(
                                            count = days,
                                            languageCode = strings.language.code,
                                            one = UiTextWorld.EXPLORE_LEDGER_WAITING_ONE,
                                            few = UiTextWorld.EXPLORE_LEDGER_WAITING_FEW,
                                            many = UiTextWorld.EXPLORE_LEDGER_WAITING_MANY,
                                        ),
                                        strings.integer(days.toLong()),
                                    )
                                )
                            }
                            if (dream.isGoAgain) add(strings.text(UiTextWorld.EXPLORE_STATE_GO_AGAIN))
                        }.joinToString(" · ")
                        Text(detail, style = MaterialTheme.typography.labelSmall, color = TripventorySemanticColors.warning)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LedgerFulfilledCard(
    fulfilled: List<FulfilledDream>,
    uncertainFulfilledCount: Int,
    showAll: Boolean,
    onToggleShowAll: () -> Unit,
    onOpenEntity: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val visible = if (showAll || fulfilled.size <= INITIAL_FULFILLED_LIMIT) fulfilled else fulfilled.take(INITIAL_FULFILLED_LIMIT)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().testTag("explore-ledger-fulfilled"),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "${strings.text(UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED)} · ${strings.integer(fulfilled.size.toLong())}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (fulfilled.isEmpty()) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_FULFILLED_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                visible.forEach { dream ->
                    val durationDays = dream.durationDays
                    val fulfilledOn = dream.fulfilledOn
                    val caption = when {
                        durationDays != null && fulfilledOn != null -> strings.text(
                            ledgerPluralKey(
                                count = durationDays,
                                languageCode = strings.language.code,
                                one = UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_ONE,
                                few = UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_FEW,
                                many = UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_MANY,
                            ),
                            strings.integer(durationDays.toLong()),
                            strings.date(fulfilledOn.toString()),
                        )
                        fulfilledOn != null -> strings.text(
                            UiTextWorld.EXPLORE_LEDGER_FULFILLED_PARTIAL,
                            strings.date(fulfilledOn.toString()),
                            strings.text(precisionLabelKey(dream.precision)),
                        )
                        else -> strings.text(UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_NO_DURATION)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { onOpenEntity(dream.place.id) }
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LedgerPlaceArt(dream.place, ArtInkState.INKED)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(dream.place.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (fulfilled.size > INITIAL_FULFILLED_LIMIT) {
                    TextButton(
                        onClick = onToggleShowAll,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-ledger-fulfilled-toggle"),
                    ) {
                        Text(
                            if (showAll) {
                                strings.text(UiTextWorld.EXPLORE_LEDGER_SHOW_LESS)
                            } else {
                                strings.text(UiTextWorld.EXPLORE_LEDGER_SHOW_ALL, strings.integer(fulfilled.size.toLong()))
                            }
                        )
                    }
                }
            }
            if (uncertainFulfilledCount > 0) {
                Text(
                    text = strings.text(
                        ledgerPluralKey(
                            count = uncertainFulfilledCount,
                            languageCode = strings.language.code,
                            one = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_ONE,
                            few = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_FEW,
                            many = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_FULFILLED_MANY,
                        ),
                        strings.integer(uncertainFulfilledCount.toLong()),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = TripventorySemanticColors.warning,
                )
            }
        }
    }
}

@Composable
private fun LedgerBreakdownCard(
    title: String,
    rows: List<LedgerBreakdownRow>,
    labelFor: @Composable (String) -> String,
    unclassifiedCount: Int,
    showOverlapNote: Boolean,
    testTag: String,
    footer: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.testTag(testTag),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (showOverlapNote && rows.isNotEmpty()) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_OVERLAP_NOTE),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            rows.forEach { row ->
                LedgerProgressRow(label = labelFor(row.code), row = row)
            }
            if (unclassifiedCount > 0) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_UNCLASSIFIED_NOTE, strings.integer(unclassifiedCount.toLong())),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            footer?.invoke()
        }
    }
}

@Composable
private fun LedgerSetsAndUnescoCard(
    unescoRows: List<LedgerBreakdownRow>,
    setRows: List<LedgerBreakdownRow>,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
        modifier = modifier.testTag("explore-ledger-sets"),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextWorld.EXPLORE_LEDGER_BY_SETS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (unescoRows.isNotEmpty() || setRows.isNotEmpty()) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_OVERLAP_NOTE),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            unescoRows.forEach { row ->
                val kind = runCatching { UnescoKind.valueOf(row.code) }.getOrNull()
                if (kind != null) {
                    val progressText = ledgerRowProgressText(strings, row)
                    Column(
                        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            UnescoKindLabel(kind)
                            Text(progressText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        LedgerProgressBar(row)
                    }
                }
            }
            setRows.forEach { row ->
                LedgerProgressRow(label = setDisplayName(row.code), row = row)
            }
        }
    }
}

@Composable
private fun ledgerRowProgressText(strings: io.tripventory.compose.UiStrings, row: LedgerBreakdownRow): String {
    val base = strings.text(
        UiTextWorld.EXPLORE_LEDGER_ROW_PROGRESS,
        strings.integer(row.inked.toLong()),
        strings.integer(row.total.toLong()),
        strings.decimal(row.sharePercent, 0),
    )
    return if (row.uncertain > 0) {
        "$base · " + strings.text(UiTextWorld.EXPLORE_LEDGER_ROW_UNCERTAIN, strings.integer(row.uncertain.toLong()))
    } else {
        base
    }
}

@Composable
private fun LedgerProgressRow(label: String, row: LedgerBreakdownRow) {
    val strings = LocalUiStrings.current
    val progressText = ledgerRowProgressText(strings, row)
    Column(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "$label: $progressText"
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(progressText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LedgerProgressBar(row)
    }
}

@Composable
private fun LedgerProgressBar(row: LedgerBreakdownRow) {
    val fraction = if (row.total == 0) 0f else (row.inked.toFloat() / row.total.toFloat()).coerceIn(0f, 1f)
    Box(
        modifier = Modifier.fillMaxWidth().height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier.fillMaxWidth(fraction).height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(TripventorySemanticColors.success),
            )
        }
    }
}

@Composable
private fun LedgerPlaceArt(place: ExplorePlace, state: ArtInkState) {
    val category = CollectibleCategory.fromPlaceCode(place.categoryCode)
        ?: place.unescoKind?.emblem()
        ?: CollectibleCategory.LANDMARK
    PlaceArt(
        artKey = place.artKey,
        category = category,
        state = state,
        size = 44.dp,
        rarity = place.rarity,
    )
}

private fun precisionLabelKey(precision: EvidencePrecision): String = when (precision) {
    EvidencePrecision.EXACT_INSTANT, EvidencePrecision.EXACT_DAY -> UiTextWorld.EXPLORE_PRECISION_EXACT_DAY
    EvidencePrecision.DATE_RANGE -> UiTextWorld.EXPLORE_PRECISION_DATE_RANGE
    EvidencePrecision.MONTH -> UiTextWorld.EXPLORE_PRECISION_MONTH
    EvidencePrecision.YEAR -> UiTextWorld.EXPLORE_PRECISION_YEAR
    EvidencePrecision.UNKNOWN -> UiTextWorld.EXPLORE_PRECISION_UNKNOWN
}

internal fun ledgerPluralKey(
    count: Int,
    languageCode: String,
    one: String,
    few: String,
    many: String,
): String = when (languageCode) {
    "pl" -> when {
        count == 1 -> one
        count % 10 in 2..4 && count % 100 !in 12..14 -> few
        else -> many
    }
    else -> if (count == 1) one else many
}

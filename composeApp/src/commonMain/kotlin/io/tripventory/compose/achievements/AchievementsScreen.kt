package io.tripventory.compose.achievements

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.labelKey
import io.tripventory.compose.wrapped.WrappedOpenAction
import io.tripventory.compose.wrapped.WrappedStudioScreen
import io.tripventory.compose.wrapped.loadWrappedInput
import io.tripventory.compose.wrapped.worldmarkPrivateScopes
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.TpScoreDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer


/** Achievements (`#/achievements`): `TP` banner, Multi-Domain Rarity Vault, filterable Trophy Cabinet and the `Epic..Mythic` unlock toast. */
@Composable
internal fun AchievementsScreen(api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String = "local", airportCatalogue: AirportOfflineCatalogue? = null, aircraftTypeApi: io.tripventory.compose.AircraftTypeApi? = null, journey: io.tripventory.shared.domain.wrapped.WrappedRange? = null, worldmark: Boolean = false,
    onWrappedVisibilityChanged: (Boolean) -> Unit = {},
    onWrappedOpenedByUser: () -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    exportController: io.tripventory.compose.motion.export.WrappedMotionExportController? = null,
    exploreStore: io.tripventory.compose.explore.ExploreStateStore? = null,
    story: io.tripventory.shared.domain.wrapped.WrappedStoryLaunch? = null,
    onStoryClosed: () -> Unit = {},
    filmOwnerCurrent: () -> Boolean = { true },
    highlightKeys: List<String>? = null,
    onOpenCollections: () -> Unit = {},
    onOpenEntity: (String) -> Unit = {},
) {
    // All screen state AND its coroutine scope belong to the same account. Disposing this key
    // cancels pending Wrapped loads, even if the new account happens to have identical inputs.
    AccountScopedAchievements(accountNamespace) {
        AccountAchievementsScreen(api, readCache, accountNamespace, airportCatalogue, aircraftTypeApi,
            journey, worldmark, onWrappedVisibilityChanged, onWrappedOpenedByUser, placeCatalogue, exportController, exploreStore,
            story, onStoryClosed, filmOwnerCurrent, highlightKeys, onOpenCollections, onOpenEntity)
    }
}

/** Keeps the real screen's effects, remember state and child playback in one disposable account subtree. */
@Composable
internal fun AccountScopedAchievements(accountNamespace: String, content: @Composable () -> Unit) {
    val revealSession = io.tripventory.compose.imports.LocalConfirmedChangeRevealSession.current
    key(accountNamespace, revealSession) { content() }
}

@Composable
private fun AccountAchievementsScreen(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String,
    airportCatalogue: AirportOfflineCatalogue?, aircraftTypeApi: io.tripventory.compose.AircraftTypeApi?,
    journey: io.tripventory.shared.domain.wrapped.WrappedRange?, worldmark: Boolean,
    onWrappedVisibilityChanged: (Boolean) -> Unit,
    onWrappedOpenedByUser: () -> Unit,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
    exportController: io.tripventory.compose.motion.export.WrappedMotionExportController?,
    exploreStore: io.tripventory.compose.explore.ExploreStateStore?,
    story: io.tripventory.shared.domain.wrapped.WrappedStoryLaunch?,
    onStoryClosed: () -> Unit,
    filmOwnerCurrent: () -> Boolean,
    highlightKeys: List<String>?,
    onOpenCollections: () -> Unit,
    onOpenEntity: (String) -> Unit,
) {
    val revealSession = io.tripventory.compose.imports.LocalConfirmedChangeRevealSession.current
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val language = strings.language.code
    val achievementsKey = OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
    val privateFrame = privateHistoryFrame(readCache, worldmarkPrivateScopes)
    val screenStamp = readCache.privateReadRevocations.value
    fun currentPrivate() = revealSession?.reviewCurrent() != false && worldmarkPrivateScopes.all {
        !readCache.privateReadDenied(it) && screenStamp.currentFor(readCache.privateReadRevocations.value, it)
    }
    var data by remember(accountNamespace, readCache, language, privateFrame.key) {
        val cached = readCache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer())
        mutableStateOf(
            if (cached == null || cached.checklistLanguage == language) cached
            else cached.copy(families = cached.families.map { it.copy(checklist = emptyList()) })
        )
    }
    var failed by remember(accountNamespace, readCache, privateFrame.key) { mutableStateOf(privateFrame.denied) }
    // A refresh that failed while saved data is on screen: the data stays, flagged as possibly out of date.
    var refreshFailed by remember(accountNamespace) { mutableStateOf(false) }
    // True until the first network answer: a saved copy shown meanwhile is not proof of an empty cabinet.
    var fetched by remember(accountNamespace) { mutableStateOf(false) }
    var wrappedFailed by remember(accountNamespace) { mutableStateOf(false) }
    var toasts by remember(accountNamespace, readCache, privateFrame.key) { mutableStateOf<List<Trophy>>(emptyList()) }
    var filter by remember { mutableStateOf<RarityTier?>(null) }
    var wrapped by remember(accountNamespace, readCache, privateFrame.key) { mutableStateOf<WrappedInput?>(null) }
    var preparingWrapped by remember { mutableStateOf(false) }

    suspend fun load(explicitRetry: Boolean = false) {
        if (revealSession?.reviewCurrent() == false && !explicitRetry) {
            if (data == null || !currentPrivate()) failed = true
            return
        }
        if (OfflineMode.disconnected.value || worldmarkPrivateScopes.filterNot { it == achievementsKey }.any(readCache::privateReadDenied)) {
            if (data == null || !currentPrivate()) failed = true
            return
        }
        val epoch = revealSession?.cabinetReadEpoch()
        val scopedApi = if (revealSession != null) revealSession.scopedApi(api) else api
        if (scopedApi == null || (revealSession != null && epoch == null)) {
            if (data == null || !currentPrivate()) failed = true
            return
        }
        val stamp = readCache.privateReadRevocations.value
        val attempt = readCache.beginPrivateRead(achievementsKey)
        fun current() = (revealSession == null || (epoch != null && revealSession.cabinetReadCurrent(epoch))) && readCache.currentPrivateRead(achievementsKey, attempt) && worldmarkPrivateScopes.all {
            stamp.currentFor(readCache.privateReadRevocations.value, it)
        }
        if (!current()) return
        cancellableRunCatching { scopedApi.achievements() }
            .onSuccess { dto ->
                if (!current()) return@onSuccess
                fetched = true
                if (dto == null) { if (data == null || !currentPrivate()) failed = true else refreshFailed = true; return@onSuccess }
                val fresh = dto.copy(checklistLanguage = language)
                val granted = if (revealSession != null && epoch != null) {
                    revealSession.grantCabinetRead(epoch, readCache, attempt, fresh, ::current)
                } else readCache.grantWrappedAchievements(attempt, fresh, ::current)
                if (!current()) return@onSuccess
                if (!granted) {
                    if (data == null || !currentPrivate()) failed = true
                    else refreshFailed = true
                    return@onSuccess
                }
                failed = false
                refreshFailed = false
                val seen = readCache.load(OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS, ListSerializer(String.serializer()))?.toSet()
                val batchUnlocks = revealSession?.batch?.suppressionKeys(accountNamespace).orEmpty()
                toasts = AchievementsLogic.newHighUnlocks(seen, dto.families)
                    .filter { toast -> toast.key !in batchUnlocks }
                // A stale pre-import response must not erase the committed batch's suppression
                // receipt. Store actual unlocked keys plus pending batch keys; only acknowledge
                // the intersection when the cache confirms a successful write.
                val actualUnlocked = AchievementsLogic.unlockedKeys(dto.families)
                suspend fun storeSeen(keys: Set<String>): Boolean {
                    if (!current()) return false
                    val serializer = ListSerializer(String.serializer())
                    val sorted = keys.sorted()
                    val key = OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS
                    if (readCache.save(key, serializer, sorted) != io.tripventory.shared.offline.store.LocalWriteResult.Stored) return false
                    // On Wasm, the synchronous write alone does not prove persistence. A
                    // batch receipt is acknowledged only after the exact queued copy drains.
                    return batchUnlocks.isEmpty() || (cancellableRunCatching {
                        kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                            readCache.confirmsPersisted(key, serializer, sorted)
                        }
                    }.getOrNull() == true && current())
                }
                if (revealSession != null) revealSession.batch.publishCabinetSeen(accountNamespace, actualUnlocked, ::storeSeen)
                else storeSeen(actualUnlocked)
                if (!current()) return@onSuccess
                data = dto
            }
            .onFailure {
                if (!current()) return@onFailure
                if (isAuthoritativeDenial(it)) {
                    data = null; wrapped = null; toasts = emptyList()
                    if (revealSession != null) revealSession.denyCabinet(fallbackCache = readCache, expectedEpoch = epoch)
                    else readCache.resolvePrivateRead(achievementsKey, attempt, false, listOf(achievementsKey))
                }
                fetched = true; if (data == null || !currentPrivate()) failed = true else refreshFailed = true
            }
    }
    LaunchedEffect(api, accountNamespace, language, readCache, privateFrame.key, privateFrame.denied) {
        if (!privateFrame.denied) load()
    }

    // A journey link (#/achievements?wrapped=from..to) opens the Studio on that range as soon as the data is ready.
    // The link is used once: after Back, the normal Open button starts on All time again.
    var pendingJourney by remember(journey) { mutableStateOf(journey) }
    var pendingWorldmark by remember(worldmark) { mutableStateOf(worldmark) }
    var pendingStory by remember(story) { mutableStateOf(story) }
    LaunchedEffect(pendingJourney, pendingWorldmark, pendingStory, data, privateFrame.key, privateFrame.denied) {
        // The Worldmark deep link is a snapshot of the local history and must not wait for a network request.
        val dto = data ?: AchievementsDto().takeIf { pendingWorldmark }
        if (currentPrivate() && (pendingJourney != null || pendingWorldmark || pendingStory != null) && dto != null && wrapped == null) {
            cancellableRunCatching { loadWrappedInput(dto, readCache, airportCatalogue, if (pendingWorldmark) null else aircraftTypeApi) }
                .onSuccess { if (currentPrivate()) wrapped = it }
                .onFailure { wrappedFailed = true; pendingJourney = null; pendingWorldmark = false; pendingStory = null }
        }
    }
    wrapped?.takeIf { currentPrivate() }?.let {
        val openedInput = it
        val openFilmCurrent = remember(openedInput, filmOwnerCurrent, privateFrame.key) {
            { wrapped === openedInput && currentPrivate() && filmOwnerCurrent() }
        }
        val filmProjection = io.tripventory.compose.wrapped.film.rememberTravelFilms(readCache, airportCatalogue, openFilmCurrent)
        // Keep the unrelated global capture action out of the studio while retaining sync-conflict access.
        DisposableEffect(accountNamespace) {
            onWrappedVisibilityChanged(true)
            onDispose { onWrappedVisibilityChanged(false) }
        }
        val closeStudio = {
            wrapped = null; pendingJourney = null; pendingWorldmark = false
            if (pendingStory != null) { pendingStory = null; onStoryClosed() }
        }
        io.tripventory.compose.PlatformBackHandler(enabled = true, onBack = closeStudio)
        WrappedStudioScreen(
            it, api, onBack = closeStudio, initialRange = pendingJourney ?: pendingStory?.let { launch ->
                val from = launch.from; val to = launch.to
                if (from != null && to != null) io.tripventory.shared.domain.wrapped.WrappedRange.parse(from, to) else null
            },
            initialKind = if (pendingWorldmark) io.tripventory.shared.domain.wrapped.WrappedSlideKind.WORLDMARK else null,
            placeCatalogue = placeCatalogue,
            accountNamespace = accountNamespace,
            hostExportController = exportController,
            exploreStore = exploreStore,
            initialStory = pendingStory,
            travelFilms = filmProjection?.visible(readCache),
            filmSourceCurrent = { filmProjection?.visible(readCache) != null },
            filmCanSave = { filmProjection?.visible(readCache) != null },
        )
        return
    }
    Column(Modifier.fillMaxWidth().testTag("achievements-page"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        toasts.firstOrNull()?.takeIf { currentPrivate() }?.let { trophy ->
            Card(
                Modifier.fillMaxWidth().testTag("achievement-toast"),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer)
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        strings.text(UiTextAchievements.TOAST, strings.text(trophy.family.titleKey), strings.text(trophy.tier.tier.labelKey())),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { toasts = toasts.drop(1) }) { Text(strings.text(UiText.DISMISS)) }
                }
            }
        }
        val dto = data.takeIf { currentPrivate() }
        when (AchievementsStates.resolve(dto?.families?.size, loading = !failed, failed = failed)) {
            ScreenStateKind.ERROR -> RetryState(UserFacingError(strings.text(UiTextAchievements.LOAD_FAILED)), onRetry = { scope.launch { failed = false; load(explicitRetry = true) } })
            ScreenStateKind.LOADING, ScreenStateKind.UNKNOWN -> LoadingState(tag = "achievements-loading")
            else -> if (dto != null) {
                val openWrapped: () -> Unit = {
                    scope.launch {
                        if (!currentPrivate()) return@launch
                        preparingWrapped = true
                        wrappedFailed = false
                        cancellableRunCatching { loadWrappedInput(dto, readCache, airportCatalogue, aircraftTypeApi) }
                            .onSuccess { if (currentPrivate()) { wrapped = it; onWrappedOpenedByUser() } }
                            .onFailure { wrappedFailed = true }
                        preparingWrapped = false
                    }
                }
                var selectedFamilyId by remember(accountNamespace) { mutableStateOf<String?>(null) }
                val session = revealSession?.batch?.snapshot(accountNamespace)
                val requestedKeys = highlightKeys ?: session?.keys
                val currentCabinet = session?.overflow == true ||
                    (requestedKeys != null && requestedKeys.size > io.tripventory.compose.imports.BATCH_REVIEW_KEY_LIMIT)
                var reviewStatuses by remember(revealSession, requestedKeys, dto, privateFrame.key) {
                    mutableStateOf<Map<String, io.tripventory.shared.api.DiscoveryReviewStatus>>(emptyMap())
                }
                var reviewLabels by remember(revealSession, requestedKeys, dto, privateFrame.key) {
                    mutableStateOf<Map<String, io.tripventory.compose.imports.DiscoveryLabel>>(emptyMap())
                }
                androidx.compose.runtime.LaunchedEffect(api, revealSession, requestedKeys, dto, privateFrame.key) {
                    reviewStatuses = emptyMap()
                    reviewLabels = emptyMap()
                    if (!currentCabinet && !requestedKeys.isNullOrEmpty() && currentPrivate()) {
                        val owner = revealSession ?: return@LaunchedEffect
                        val reviewEpoch = owner.cabinetReadEpoch() ?: return@LaunchedEffect
                        if (!owner.reviewCurrent(reviewEpoch)) return@LaunchedEffect
                        val scopedApi = owner.scopedApi(api) ?: return@LaunchedEffect
                        val response = cancellableRunCatching { scopedApi.revalidateConfirmedChange(requestedKeys) }
                        if (!currentPrivate() || !owner.reviewCurrent(reviewEpoch)) return@LaunchedEffect
                        if (response.exceptionOrNull()?.let { isAuthoritativeDenial(it) } == true) {
                            data = null; wrapped = null; toasts = emptyList()
                            failed = true
                            owner.denyCabinet(fallbackCache = readCache, expectedEpoch = reviewEpoch)
                            return@LaunchedEffect
                        }
                        reviewStatuses = response.getOrNull()?.statuses.orEmpty()
                        val confirmed = requestedKeys.mapNotNull(io.tripventory.compose.imports.ConfirmedChangeRevealLogic::parseKey)
                            .filter { reviewStatuses[it.key] == io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT }
                        val labels = cancellableRunCatching {
                            io.tripventory.compose.imports.loadDiscoveryLabels(scopedApi,
                                io.tripventory.shared.api.ConfirmedChangeDto(discoveries = confirmed),
                                strings.text(io.tripventory.compose.UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP),
                                strings.text(io.tripventory.compose.UiTextImportCleanup.WORLD_REVEAL_KIND_SET),
                                strings.text(io.tripventory.compose.UiTextImportCleanup.WORLD_REVEAL_KIND_TROPHY),
                                strings.text(io.tripventory.compose.UiTextImportCleanup.WORLD_REVEAL_KIND_PLACE),
                                titleForFamily = { key -> strings.text(key) },
                                titleForSet = { key, name -> key?.let { strings.text(it).takeIf { text -> text != it } } ?: name })
                        }
                        if (!currentPrivate() || !owner.reviewCurrent(reviewEpoch)) return@LaunchedEffect
                        val deniedLabel = labels.exceptionOrNull() as? io.tripventory.compose.imports.DiscoveryLabelDenied
                        if (deniedLabel != null) {
                            if (deniedLabel.kind == io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER) {
                                data = null; wrapped = null; toasts = emptyList()
                                failed = true
                                owner.denyCabinet(fallbackCache = readCache, expectedEpoch = reviewEpoch)
                                return@LaunchedEffect
                            }
                            reviewStatuses = reviewStatuses + deniedLabel.keys.associateWith {
                                io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN
                            }
                        }
                        reviewLabels = labels.getOrDefault(emptyMap())
                    }
                }
                val highlights = if (currentCabinet) emptyList() else
                    io.tripventory.compose.imports.ConfirmedChangeRevealLogic.authoritativeHighlights(requestedKeys.orEmpty(), reviewStatuses)
                var explanationKey by remember(revealSession, requestedKeys) { mutableStateOf<String?>(null) }
                var explaining by remember(revealSession, requestedKeys) { mutableStateOf(false) }
                fun openHighlight(highlight: io.tripventory.compose.imports.CabinetHighlight) {
                    if (!currentPrivate() || revealSession?.reviewCurrent() != true || !highlight.present || explaining) return
                    explaining = true
                    scope.launch {
                        try {
                            val owner = revealSession ?: return@launch
                            val reviewEpoch = owner.cabinetReadEpoch() ?: return@launch
                            if (!owner.reviewCurrent(reviewEpoch)) return@launch
                            val scoped = owner.scopedApi(api) ?: return@launch
                            val latest = cancellableRunCatching { scoped.revalidateConfirmedChange(listOf(highlight.key)) }
                            if (!currentPrivate() || !owner.reviewCurrent(reviewEpoch)) return@launch
                            if (latest.exceptionOrNull()?.let { isAuthoritativeDenial(it) } == true) {
                                data = null; wrapped = null; toasts = emptyList()
                                failed = true
                                owner.denyCabinet(fallbackCache = readCache, expectedEpoch = reviewEpoch)
                                return@launch
                            }
                            val status = latest.getOrNull()?.statuses?.get(highlight.key)
                                ?: io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN
                            reviewStatuses = reviewStatuses + (highlight.key to status)
                            if (status != io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT) return@launch
                            when (highlight.kind) {
                                io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER -> selectedFamilyId = highlight.refId
                                io.tripventory.shared.api.DiscoveryKind.FIRST_ITEM,
                                io.tripventory.shared.api.DiscoveryKind.SET_COMPLETED -> explanationKey = highlight.key
                                io.tripventory.shared.api.DiscoveryKind.NEW_ENTITY -> onOpenEntity(highlight.refId)
                            }
                        } finally { explaining = false }
                    }
                }
                androidx.compose.runtime.LaunchedEffect(accountNamespace, dto, highlights, reviewStatuses) {
                    if (reviewStatuses.isEmpty()) return@LaunchedEffect
                    revealSession?.batch?.consumeFamily(accountNamespace)?.let { familyId ->
                        highlights.firstOrNull { it.present && it.kind == io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER &&
                            it.refId == familyId }?.let(::openHighlight)
                    }
                }
                OfflineOrStaleNotice(offline = refreshFailed, lastUpdated = null)
                if (session != null || highlightKeys != null) {
                    BatchReviewHighlights(
                        highlights = highlights,
                        currentCabinet = currentCabinet || requestedKeys.isNullOrEmpty(),
                        dto = dto,
                        labels = reviewLabels,
                        explanationKey = explanationKey,
                        explaining = explaining,
                        onWhy = { highlight -> openHighlight(highlight) },
                    )
                }
                TpBanner(dto, preparingWrapped, openWrapped) { selectedFamilyId = it }
                if (wrappedFailed) RetryState(UserFacingError(strings.text(UiTextWrapped.OPEN_FAILED)), onRetry = openWrapped)
                if (dto.families.isEmpty()) { if (fetched && !refreshFailed) EmptyState(Modifier.testTag("achievements-empty")) } else TrophyCabinet(
                    dto = dto,
                    filter = filter,
                    api = api,
                    readCache = readCache,
                    airportCatalogue = airportCatalogue,
                    selectedFamilyId = selectedFamilyId,
                    onSelectFamily = { selectedFamilyId = it },
                    onFilter = { filter = it },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TpBanner(
    dto: AchievementsDto,
    preparingWrapped: Boolean,
    openWrapped: () -> Unit,
    onSelectFamily: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val gold = TripventorySemanticColors.achievement
    val scheme = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().testTag("achievements-banner"),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, gold.copy(alpha = 0.32f)),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.linearGradient(listOf(scheme.surfaceContainerHigh, scheme.background)))
                .drawBehind { drawFlightGlobe(gold, scheme.primary) }
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(48.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ScoreMedallion(dto.totalTp)
                    Column(Modifier.align(Alignment.CenterVertically)) {
                        Text(strings.text(UiTextAchievements.TP_LABEL), color = gold, style = MaterialTheme.typography.labelLarge)
                        Text(
                            strings.integer(dto.totalTp.total.toLong()),
                            style = tabularStyle(MaterialTheme.typography.displaySmall),
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.testTag("achievements-tp"),
                        )
                    }
                }
                FlowRow(
                    Modifier.align(Alignment.CenterVertically),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ScoreSource(scheme.primary, strings.text("achievements.collection"), dto.totalTp.entityTp)
                    ScoreSource(gold, strings.text("achievements.trophies"), dto.totalTp.trophyTp)
                }
            }
            dto.explorerRank?.let { rank ->
                Text(
                    strings.text(UiTextAchievements.RANK, strings.text(UiTextAchievements.rankName(rank))),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("achievements-rank"),
                )
            }
        }
    }
    val vault = remember(dto.families) { AchievementsLogic.vault(dto.families) }
    var vaultExpanded by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (vault.isNotEmpty()) {
            TrophyDisclosure(strings.text(UiTextAchievements.VAULT_TITLE), "achievement-vault-toggle", vaultExpanded) {
                vaultExpanded = !vaultExpanded
            }
        }
        WrappedOpenAction(
            title = strings.text(if (preparingWrapped) UiTextWrapped.LOADING else UiTextWrapped.TITLE),
            enabled = !preparingWrapped, onClick = openWrapped,
            modifier = Modifier.testTag("wrapped-open"),
        )
    }
    if (vault.isNotEmpty() && vaultExpanded) RarityVaultSection(vault, onSelectFamily = onSelectFamily)
}

@Composable
private fun TrophyDisclosure(label: String, tag: String, expanded: Boolean, toggle: () -> Unit) {
    val strings = LocalUiStrings.current
    TextButton(
        onClick = toggle,
        contentPadding = PaddingValues(horizontal = 4.dp),
        modifier = Modifier.testTag(tag).semantics {
            stateDescription = strings.text(if (expanded) UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS else UiTextEntity.SET_SHOW_MORE)
        },
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
    }
}

/** Decorative globe and a departure arc, clipped to the edge of the score card. */
internal fun DrawScope.drawFlightGlobe(gold: Color, blue: Color) {
    val wide = size.width > 920.dp.toPx()
    val r = (if (wide) 108.dp else 96.dp).toPx()
    val c = Offset(size.width - r * (if (wide) 0.68f else -0.22f), r * 0.92f)
    val line = blue.copy(alpha = if (wide) 0.30f else 0.16f)
    drawCircle(Brush.radialGradient(listOf(blue.copy(alpha = 0.24f), Color.Transparent), c, r * 1.5f), r * 1.5f, c)
    rotate(-23f, c) {
        for (i in 1..5) {
            val x = r * i / 5f
            drawOval(line, c - Offset(x, r), Size(2*x, 2*r), style = Stroke(1.dp.toPx()))
        }
        for (i in -4..4) {
            val y = i * r / 5f
            val x = kotlin.math.sqrt(r*r - y*y)
            drawLine(line, c + Offset(-x, y), c + Offset(x, y), 1.dp.toPx())
        }
    }
    val start = c - Offset(1.37f*r, 0.10f*r)
    val end = c - Offset(0.52f*r, 0.66f*r)
    val ink = gold.copy(alpha = if (wide) 1f else 0.72f)
    drawPath(Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(start.x + r*0.25f, end.y + r*0.16f, end.x, end.y)
    }, ink, style = Stroke(1.5.dp.toPx()))
    drawCircle(ink, 3.dp.toPx(), start)
    drawCircle(ink, 7.dp.toPx(), start, style = Stroke(1.dp.toPx()))
    val u = r / 100f
    rotate(-15f, end) {
        drawPath(Path().apply {
            moveTo(end.x + 17*u, end.y)
            quadraticTo(end.x + 16*u, end.y - 2*u, end.x + 7*u, end.y - 2*u)
            for ((x,y) in listOf(1 to -12, -2 to -12, 1 to -2, -6 to -2, -9 to -6, -11 to -6,
                -9 to 0, -11 to 6, -9 to 6, -6 to 2, 1 to 2, -2 to 12, 1 to 12, 7 to 2)) {
                lineTo(end.x + x*u, end.y + y*u)
            }
            quadraticTo(end.x + 16*u, end.y + 2*u, end.x + 17*u, end.y)
            close()
        }, ink)
    }
}

@Composable
private fun ScoreSource(color: Color, label: String, points: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${LocalUiStrings.current.integer(points.toLong())} TP", style = tabularStyle(MaterialTheme.typography.titleSmall))
    }
}

@Composable
private fun ScoreMedallion(score: TpScoreDto) {
    val gold = TripventorySemanticColors.achievement
    val blue = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(72.dp)) {
            drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.22f), Color.Transparent)))
            val stroke = Stroke(width = 3.dp.toPx())
            drawCircle(track, style = stroke)
            if (score.total > 0) {
                val share = 360f * score.entityTp / score.total
                drawArc(blue, -90f, share, false, style = stroke)
                drawArc(gold, share - 90f, 360f - share, false, style = stroke)
            }
        }
        Canvas(Modifier.size(56.dp)) { drawGoldCup() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrophyCabinet(
    dto: AchievementsDto,
    filter: RarityTier?,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    airportCatalogue: AirportOfflineCatalogue?,
    selectedFamilyId: String?,
    onSelectFamily: (String?) -> Unit,
    onFilter: (RarityTier?) -> Unit,
) {
    val strings = LocalUiStrings.current
    var progress by remember { mutableStateOf(CabinetProgress.ALL) }
    var domain by remember { mutableStateOf<VaultDomain?>(null) }
    var visibleCount by remember(domain, filter, progress) { mutableStateOf(24) }
    val groups = remember(dto.families, filter, progress, domain) {
        AchievementsLogic.cabinetGroups(
            AchievementsLogic.cabinet(dto.families, filter, progress)
                .filter { domain == null || AchievementsLogic.domainOf(it.family.familyId) == domain }
        )
    }
    val allGroups = remember(dto.families) {
        AchievementsLogic.cabinetGroups(AchievementsLogic.cabinet(dto.families, null, CabinetProgress.ALL))
    }
    val selectedGroup = selectedFamilyId?.let { id ->
        groups.firstOrNull { it.primary.family.familyId == id }
            ?: allGroups.firstOrNull { it.primary.family.familyId == id }
    }
    if (selectedGroup != null) {
        // Dialog text lives in a separate layout tree from the page selection root on Web.
        DisableSelection {
            TrophyDetailDialog(
                group = selectedGroup,
                api = api,
                readCache = readCache,
                airportCatalogue = airportCatalogue,
                onDismiss = { onSelectFamily(null) },
            )
        }
    }

    var filtersExpanded by remember { mutableStateOf(false) }
    val active = listOfNotNull(
        progress.takeUnless { it == CabinetProgress.ALL }?.labelKey,
        domain?.labelKey, filter?.labelKey(),
    )
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp).testTag("trophy-cabinet"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(UiTextAchievements.CABINET_TITLE), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val filters = strings.text("explore.filters")
            TrophyDisclosure(
                if (active.isEmpty()) filters else "$filters (${active.size})",
                "cabinet-filters-toggle", filtersExpanded,
            ) { filtersExpanded = !filtersExpanded }
        }
        if (active.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(active.joinToString(" · ") { strings.text(it) }, modifier = Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        domain = null
                        progress = CabinetProgress.ALL
                        onFilter(null)
                    },
                    modifier = Modifier.testTag("cabinet-clear")
                ) {
                    Text(strings.text("explore.album_clear_filters"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (filtersExpanded) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CabinetProgress.entries.forEach { phase ->
                    FilterChip(
                        selected = progress == phase,
                        onClick = { progress = phase },
                        label = { Text(strings.text(phase.labelKey), style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.testTag("cabinet-filter-${phase.name.lowercase()}"),
                    )
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = domain == null,
                    onClick = { domain = null },
                    label = { Text(strings.text(UiTextAchievements.FILTER_ALL), style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.testTag("cabinet-domain-all"),
                )
                VaultDomain.entries.forEach { choice ->
                    FilterChip(
                        selected = domain == choice,
                        onClick = { domain = choice },
                        label = { Text(strings.text(choice.labelKey), style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.testTag("cabinet-domain-${choice.name.lowercase()}"),
                    )
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filter == null, onClick = { onFilter(null) },
                    label = { Text(strings.text("achievements.filter_any_rarity"), style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.testTag("cabinet-filter-any-rarity")
                )
                RarityTier.entries.forEach { tier ->
                    FilterChip(
                        selected = filter == tier, onClick = { onFilter(tier) },
                        label = { Text(strings.text(tier.labelKey()), style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.testTag("cabinet-filter-${tier.name.lowercase()}")
                    )
                }
            }
        }
        if (groups.isEmpty()) {
            Text(strings.text("achievements.filter_empty"), style = MaterialTheme.typography.bodySmall)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scaledWidth = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = when {
                    scaledWidth >= 920.dp -> 5
                    scaledWidth >= 720.dp -> 4
                    scaledWidth >= 520.dp -> 3
                    scaledWidth >= 300.dp -> 2
                    else -> 1
                }
                val gap = if (columns >= 4) 16.dp else 12.dp
                val shown = groups.take(visibleCount)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    shown.chunked(columns).forEach { rowGroups ->
                        Row(
                            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            rowGroups.forEach { group ->
                                val familyId = group.primary.family.familyId
                                key(familyId) {
                                    Column(Modifier.weight(1f).fillMaxHeight().testTag("trophy-family-$familyId")) {
                                        TrophyCard(
                                            trophy = group.primary,
                                            modifier = Modifier.fillMaxWidth().weight(1f),
                                            onClick = { onSelectFamily(familyId) },
                                            fillHeight = true,
                                        )
                                        io.tripventory.compose.wrapped.MotionShareAction(
                                            visible = io.tripventory.shared.domain.motion.MotionShareEligibility.trophy(group.primary.tier.unlocked),
                                            labelKey = io.tripventory.compose.wrapped.MotionShareLabels.TROPHY,
                                            testTag = "trophy-share-$familyId",
                                            launch = io.tripventory.compose.wrapped.trophyStory(familyId),
                                        )
                                    }
                                }
                            }
                            repeat(columns - rowGroups.size) {
                                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        if (groups.size > visibleCount) {
            TextButton(onClick = { visibleCount += 24 }, modifier = Modifier.testTag("cabinet-more")) {
                Text(strings.text("explore.set_show_more", groups.size - visibleCount))
            }
        }
        if (domain == null && filter == null && progress == CabinetProgress.ALL) {
            val untracked = AchievementsLogic.untrackedCount(dto.families)
            if (untracked > 0) {
                Text(
                    strings.text(UiTextAchievements.UNTRACKED, untracked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("cabinet-untracked"),
                )
            }
        }
    }
}

// Polished gold, drawn on a 64-unit grid so the fine rim stays sharp at any density.
private fun DrawScope.drawGoldCup() = scale(size.minDimension / 64f, pivot = Offset.Zero) {
    val light = Color(0xFFFFF3C6)
    val gold = Color(0xFFEAC176)
    val shade = Color(0xFF986029)
    fun metal(left: Float, right: Float) = Brush.horizontalGradient(
        listOf(shade, gold, light, gold, Color(0xFFB87A35), shade, gold, light), left, right,
    )
    val handles = Path().apply {
        moveTo(16f, 14f)
        cubicTo(-4f, 6f, 6f, 32f, 23f, 33f)
        moveTo(48f, 14f)
        cubicTo(68f, 6f, 58f, 32f, 41f, 33f)
    }
    drawPath(handles, Brush.verticalGradient(listOf(light, shade, gold), 12f, 32f), style = Stroke(3f))
    drawPath(Path().apply {
        moveTo(26f, 36f)
        cubicTo(32f, 42f, 30f, 49f, 20f, 51f)
        lineTo(44f, 51f)
        cubicTo(34f, 49f, 32f, 42f, 38f, 36f)
        close()
    }, metal(25f, 39f))
    drawPath(Path().apply {
        moveTo(14f, 9f)
        cubicTo(15f, 26f, 19f, 35f, 32f, 40f)
        cubicTo(45f, 35f, 49f, 26f, 50f, 9f)
        close()
    }, metal(14f, 50f))
    drawOval(gold, Offset(13f, 5f), Size(38f, 8f))
    drawOval(Brush.verticalGradient(listOf(shade, Color(0xFF613412)), 6f, 12f), Offset(15f, 6f), Size(34f, 5f))
    drawOval(light, Offset(13f, 5f), Size(38f, 8f), style = Stroke(0.9f))
    drawRect(metal(27f, 37f), Offset(27f, 39f), Size(10f, 2f))
    drawRect(metal(19f, 45f), Offset(19f, 51f), Size(26f, 2f))
    drawRect(Color(0xFF394257), Offset(18f, 53f), Size(28f, 5f))
    drawRect(metal(24f, 40f), Offset(24f, 54f), Size(16f, 3f))
    drawRect(metal(16f, 48f), Offset(16f, 58f), Size(32f, 2f))
}

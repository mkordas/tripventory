package io.tripventory.compose.achievements

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CardDetailsDisclosure
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.wrapped.WrappedOpenAction
import io.tripventory.compose.wrapped.WrappedStudioScreen
import io.tripventory.compose.wrapped.loadWrappedInput
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.labelKey
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer


/** Achievements (`#/achievements`): `TP` banner, Multi-Domain Rarity Vault, filterable Trophy Cabinet and the `Epic..Mythic` unlock toast. */
@Composable
internal fun AchievementsScreen(api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String = "local", airportCatalogue: AirportOfflineCatalogue? = null, aircraftTypeApi: io.tripventory.compose.AircraftTypeApi? = null, journey: io.tripventory.shared.domain.wrapped.WrappedRange? = null, worldmark: Boolean = false,
    onWrappedVisibilityChanged: (Boolean) -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
) {
    // All screen state AND its coroutine scope belong to the same account. Disposing this key
    // cancels pending Wrapped loads, even if the new account happens to have identical inputs.
    AccountScopedAchievements(accountNamespace) {
        AccountAchievementsScreen(api, readCache, accountNamespace, airportCatalogue, aircraftTypeApi,
            journey, worldmark, onWrappedVisibilityChanged, placeCatalogue)
    }
}

/** Keeps the real screen's effects, remember state and child playback in one disposable account subtree. */
@Composable
internal fun AccountScopedAchievements(accountNamespace: String, content: @Composable () -> Unit) {
    key(accountNamespace) { content() }
}

@Composable
private fun AccountAchievementsScreen(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String,
    airportCatalogue: AirportOfflineCatalogue?, aircraftTypeApi: io.tripventory.compose.AircraftTypeApi?,
    journey: io.tripventory.shared.domain.wrapped.WrappedRange?, worldmark: Boolean,
    onWrappedVisibilityChanged: (Boolean) -> Unit,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var data by remember(accountNamespace, readCache) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
    }
    var failed by remember(accountNamespace) { mutableStateOf(false) }
    // A refresh that failed while saved data is on screen: the data stays, flagged as possibly out of date.
    var refreshFailed by remember(accountNamespace) { mutableStateOf(false) }
    // True until the first network answer: a saved copy shown meanwhile is not proof of an empty cabinet.
    var fetched by remember(accountNamespace) { mutableStateOf(false) }
    var wrappedFailed by remember(accountNamespace) { mutableStateOf(false) }
    var toasts by remember(accountNamespace) { mutableStateOf<List<Trophy>>(emptyList()) }
    var filter by remember { mutableStateOf<RarityTier?>(null) }
    var wrapped by remember(accountNamespace) { mutableStateOf<WrappedInput?>(null) }
    var preparingWrapped by remember { mutableStateOf(false) }

    suspend fun load() {
        cancellableRunCatching { api.achievements() }
            .onSuccess { dto ->
                fetched = true
                if (dto == null) { if (data == null) failed = true else refreshFailed = true; return@onSuccess }
                failed = false
                refreshFailed = false
                readCache.save(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer(), dto)
                val seen = readCache.load(OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS, ListSerializer(String.serializer()))?.toSet()
                toasts = AchievementsLogic.newHighUnlocks(seen, dto.families)
                // Remember what was shown so a trophy is announced once; the first load only seeds the baseline.
                readCache.save(OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS, ListSerializer(String.serializer()), AchievementsLogic.unlockedKeys(dto.families).sorted())
                data = dto
            }
            .onFailure { fetched = true; if (data == null) failed = true else refreshFailed = true }
    }
    LaunchedEffect(api, accountNamespace) { load() }

    // A journey link (#/achievements?wrapped=from..to) opens the Studio on that range as soon as the data is ready.
    // The link is used once: after Back, the normal Open button starts on All time again.
    var pendingJourney by remember(journey) { mutableStateOf(journey) }
    var pendingWorldmark by remember(worldmark) { mutableStateOf(worldmark) }
    LaunchedEffect(pendingJourney, pendingWorldmark, data) {
        // The Worldmark deep link is a snapshot of the local history and must not wait for a network request.
        val dto = data ?: AchievementsDto().takeIf { pendingWorldmark }
        if ((pendingJourney != null || pendingWorldmark) && dto != null && wrapped == null) {
            cancellableRunCatching { loadWrappedInput(dto, readCache, airportCatalogue, if (pendingWorldmark) null else aircraftTypeApi) }
                .onSuccess { wrapped = it }
                .onFailure { wrappedFailed = true; pendingJourney = null; pendingWorldmark = false }
        }
    }
    wrapped?.let {
        // Keep the unrelated global capture action out of the studio while retaining sync-conflict access.
        DisposableEffect(accountNamespace) {
            onWrappedVisibilityChanged(true)
            onDispose { onWrappedVisibilityChanged(false) }
        }
        WrappedStudioScreen(
            it, api, onBack = { wrapped = null; pendingJourney = null; pendingWorldmark = false }, initialRange = pendingJourney,
            initialKind = if (pendingWorldmark) io.tripventory.shared.domain.wrapped.WrappedSlideKind.WORLDMARK else null,
            placeCatalogue = placeCatalogue
        )
        return
    }
    Column(Modifier.fillMaxWidth().testTag("achievements-page"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        toasts.firstOrNull()?.let { trophy ->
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
        val dto = data
        when (AchievementsStates.resolve(dto?.families?.size, loading = !failed, failed = failed)) {
            ScreenStateKind.ERROR -> RetryState(UserFacingError(strings.text(UiTextAchievements.LOAD_FAILED)), onRetry = { scope.launch { failed = false; load() } })
            ScreenStateKind.LOADING, ScreenStateKind.UNKNOWN -> LoadingState(tag = "achievements-loading")
            else -> if (dto != null) {
                val openWrapped: () -> Unit = {
                    scope.launch {
                        preparingWrapped = true
                        wrappedFailed = false
                        cancellableRunCatching { loadWrappedInput(dto, readCache, airportCatalogue, aircraftTypeApi) }
                            .onSuccess { wrapped = it }
                            .onFailure { wrappedFailed = true }
                        preparingWrapped = false
                    }
                }
                OfflineOrStaleNotice(offline = refreshFailed, lastUpdated = null)
                TpBanner(dto, preparingWrapped, openWrapped)
                if (wrappedFailed) RetryState(UserFacingError(strings.text(UiTextWrapped.OPEN_FAILED)), onRetry = openWrapped)
                val vault = remember(dto.families) { AchievementsLogic.vault(dto.families) }
                if (vault.isNotEmpty()) {
                    CardDetailsDisclosure("achievement-vault", "achievement-vault-toggle", strings.text(UiTextAchievements.VAULT_TITLE)) {
                        RarityVaultSection(vault)
                    }
                }
                if (dto.families.isEmpty()) { if (fetched && !refreshFailed) EmptyState(Modifier.testTag("achievements-empty")) } else TrophyCabinet(dto, filter) { filter = it }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TpBanner(dto: AchievementsDto, preparingWrapped: Boolean, openWrapped: () -> Unit) {
    val strings = LocalUiStrings.current
    Card(Modifier.fillMaxWidth().testTag("achievements-banner"), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.padding(end = 8.dp)) {
                    Text(strings.text(UiTextAchievements.TP_LABEL), style = MaterialTheme.typography.labelLarge)
                    Text(
                        strings.integer(dto.totalTp.total.toLong()),
                        style = tabularStyle(MaterialTheme.typography.displaySmall),
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.testTag("achievements-tp"),
                    )
                }
                WrappedOpenAction(
                    title = strings.text(if (preparingWrapped) UiTextWrapped.LOADING else UiTextWrapped.OPEN),
                    enabled = !preparingWrapped, onClick = openWrapped,
                    modifier = Modifier.testTag("wrapped-open"),
                )
            }
            Text(
                strings.text(
                    UiTextAchievements.TP_BREAKDOWN,
                    strings.integer(dto.totalTp.entityTp.toLong()),
                    strings.integer(dto.totalTp.trophyTp.toLong()),
                ),
                style = tabularStyle(MaterialTheme.typography.bodySmall),
            )
            // The rank comes from total TP (OD-14); with no TP there is no rank yet.
            Text(
                dto.explorerRank?.let { strings.text(UiTextAchievements.RANK, strings.text(UiTextAchievements.rankName(it))) } ?: strings.text(UiTextAchievements.RANK_PENDING),
                modifier = Modifier.testTag("achievements-rank")
            )
        }
    }
}

@Composable
private fun TrophyCabinet(dto: AchievementsDto, filter: RarityTier?, onFilter: (RarityTier?) -> Unit) {
    val strings = LocalUiStrings.current
    var progress by remember { mutableStateOf(CabinetProgress.ALL) }
    var domain by remember { mutableStateOf<VaultDomain?>(null) }
    var visibleCount by remember(domain, filter, progress) { mutableStateOf(24) }
    var selectedFamilyId by remember { mutableStateOf<String?>(null) }
    val groups = remember(dto.families, filter, progress, domain) {
        AchievementsLogic.cabinetGroups(
            AchievementsLogic.cabinet(dto.families, filter, progress)
                .filter { domain == null || AchievementsLogic.domainOf(it.family.familyId) == domain }
        )
    }
    val selectedGroup = selectedFamilyId?.let { id -> groups.firstOrNull { it.primary.family.familyId == id } }
    if (selectedGroup != null) {
        TrophyDetailDialog(
            group = selectedGroup,
            onDismiss = { selectedFamilyId = null },
        )
    }

    Column(Modifier.fillMaxWidth().testTag("trophy-cabinet"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(strings.text(UiTextAchievements.CABINET_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        // Compact segmented progress selector
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 1.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CabinetProgress.entries.forEach { phase ->
                FilterChip(
                    selected = progress == phase,
                    onClick = { progress = phase },
                    label = { Text(strings.text(phase.labelKey), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("cabinet-filter-${phase.name.lowercase()}"),
                )
            }
        }
        // Compact domain filter pills
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = domain == null,
                onClick = { domain = null },
                label = { Text(strings.text(UiTextAchievements.FILTER_ALL), style = MaterialTheme.typography.labelMedium) },
                modifier = Modifier.testTag("cabinet-domain-all"),
            )
            VaultDomain.entries.forEach { choice ->
                FilterChip(
                    selected = domain == choice,
                    onClick = { domain = choice },
                    label = { Text(strings.text(choice.labelKey), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("cabinet-domain-${choice.name.lowercase()}"),
                )
            }
        }
        CardDetailsDisclosure(
            "cabinet-rarity", "cabinet-rarity-toggle",
            filter?.let { strings.text(it.labelKey()) } ?: strings.text("achievements.filter_rarity")
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = filter == null, onClick = { onFilter(null) },
                    label = { Text(strings.text("achievements.filter_any_rarity"), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("cabinet-filter-any-rarity")
                )
                RarityTier.entries.forEach { tier ->
                    FilterChip(
                        selected = filter == tier, onClick = { onFilter(tier) },
                        label = { Text(strings.text(tier.labelKey()), style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("cabinet-filter-${tier.name.lowercase()}")
                    )
                }
            }
        }
        if (groups.isEmpty()) {
            Text(strings.text("achievements.filter_empty"), style = MaterialTheme.typography.bodySmall)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val twoColumns = maxWidth >= 720.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                val shown = groups.take(visibleCount)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (twoColumns) {
                        shown.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { group ->
                                    val familyId = group.primary.family.familyId
                                    key(familyId) {
                                        Column(Modifier.weight(1f).testTag("trophy-family-$familyId")) {
                                            TrophyCard(
                                                trophy = group.primary,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = { selectedFamilyId = familyId },
                                            )
                                        }
                                    }
                                }
                                if (pair.size == 1) {
                                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        shown.forEach { group ->
                            val familyId = group.primary.family.familyId
                            key(familyId) {
                                Column(Modifier.fillMaxWidth().testTag("trophy-family-$familyId")) {
                                    TrophyCard(
                                        trophy = group.primary,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { selectedFamilyId = familyId },
                                    )
                                }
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

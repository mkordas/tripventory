package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.explore.entityKindLabel
import io.tripventory.compose.explore.UnescoKindLabel
import io.tripventory.compose.explore.unescoKind
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.api.RarestFindsDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
internal data class RarestFindsCache(val language: String, val fetchedAt: String, val result: RarestFindsDto)

internal data class RarestFindsState(
    val cached: RarestFindsCache? = null,
    val fresh: Boolean = false,
    val loading: Boolean = true,
    val failed: Boolean = false
)

/** Hoisted above the lazy list: scrolling, changing the recap year or recomposition never reloads this lifetime shelf. */
@Composable
internal fun rememberRarestFinds(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    languageTag: String,
    enabled: Boolean,
    refreshKey: Any?
): RarestFindsState {
    var authorizationRejected by remember(accountNamespace, readCache) { mutableStateOf(false) }
    var state by remember(api, accountNamespace, languageTag, readCache) { mutableStateOf(RarestFindsState()) }
    LaunchedEffect(api, readCache, accountNamespace, languageTag, enabled, refreshKey) {
        if (!enabled) return@LaunchedEffect
        // A failed authorization invalidates this session's cached data, even if the storage
        // removal is deferred. Do not re-read it after a retry in the same session.
        val cached = (state.cached ?: if (!authorizationRejected) readCache.load(
            OfflineReadCache.KEY_RAREST_FINDS, RarestFindsCache.serializer()
        ) else null)?.takeIf { it.language == languageTag }
        state = RarestFindsState(cached = cached, loading = true)
        val response = cancellableRunCatching { api.rarestFinds() }
        val fresh = response.getOrNull()
        if (fresh != null) {
            val next = RarestFindsCache(languageTag, Clock.System.now().toString(), fresh)
            readCache.save(OfflineReadCache.KEY_RAREST_FINDS, RarestFindsCache.serializer(), next)
            state = RarestFindsState(cached = next, fresh = true, loading = false)
        } else {
            // Authentication failures must not expose a previous response as a valid current collection.
            val status = (response.exceptionOrNull() as? ApiCallException)?.statusCode
            val rejected = status == 401 || status == 403
            if (rejected) authorizationRejected = true
            state = RarestFindsState(cached = cached.takeUnless { rejected }, loading = false, failed = true)
            if (rejected) runCatching { readCache.remove(OfflineReadCache.KEY_RAREST_FINDS) }
        }
    }
    return state
}

@Composable
internal fun OverviewRarestFindsBand(
    state: RarestFindsState,
    pendingEdits: Boolean,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val finds = state.cached?.result?.items.orEmpty()
    // A verified empty collection is not a reason to take up space. An unknown result is not a verified empty collection.
    if (finds.isEmpty() && !state.failed && (!state.loading || state.cached != null)) return
    Column(
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (finds.isNotEmpty()) {
            if (!state.fresh) {
                state.cached?.let {
                    Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_INCOMPLETE, strings.date(it.fetchedAt)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (pendingEdits) {
                Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_PENDING), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                // A gallery of three trophies stays a full row on wide screens and a full-width list on phones.
                // Keep enough text width for localized names, UNESCO labels and evidence.
                val columns = when {
                    scale > 1.3f -> 1
                    maxWidth >= 840.dp && finds.size == 3 -> 3
                    maxWidth >= 580.dp && finds.size >= 2 && finds.size % 2 == 0 -> 2
                    else -> 1
                }
                val stackedArtwork = maxWidth < 280.dp || scale > 1.5f
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    finds.chunked(columns).forEach { group ->
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            group.forEach { find ->
                                key(find.geoEntityId) {
                                    RarestFindTile(find, Modifier.weight(1f).fillMaxHeight(), stackedArtwork = stackedArtwork, onOpen = onOpen)
                                }
                            }
                            repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        } else if (state.loading) {
            LoadingState(tag = "overview-rarest-finds-loading")
        } else {
            Text(strings.text(UiTextWorld.OVERVIEW_RARITY_VAULT_UNAVAILABLE), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.failed) {
            TextButton(onClick = { focus.clearFocus(force = true); onRetry() },
                modifier = Modifier.testTag("overview-rarest-finds-retry")) {
                Text(strings.text(UiTextEntity.RETRY))
            }
        }
    }
}

@Composable
private fun RarestFindTile(find: RarestFindDto, modifier: Modifier, stackedArtwork: Boolean, onOpen: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    Surface(
        onClick = {
            focusManager.clearFocus(force = true)
            onOpen(find.geoEntityId)
        },
        modifier = modifier.testTag("overview-rarest-find-${find.geoEntityId}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, find.tier.accent().copy(alpha = 0.22f))
    ) {
        if (!stackedArtwork) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RarestFindArtwork(find)
                Column(Modifier.weight(1f)) { RarestFindText(find) }
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RarestFindArtwork(find)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                RarestFindText(find)
            }
        }
    }
}

@Composable
private fun RarestFindArtwork(find: RarestFindDto) {
    Box(
        Modifier.size(64.dp).background(find.tier.accent().copy(alpha = 0.09f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center
    ) {
        when (find.kind) {
            RarestFindKind.COUNTRY -> {
                // Flag artwork is a fixed-size glyph, not body text; keep the full flag at large text settings.
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                    CountryFlag(
                        CountryItemDto(find.geoEntityId, find.name, mapKey = find.flagMapKey.orEmpty(),
                            flagEmoji = find.flagEmoji, flagAssetKey = find.flagAssetKey, visited = true),
                        Modifier.size(52.dp, 40.dp), emojiSize = 30.sp
                    )
                }
            }
            RarestFindKind.AIRPORT -> Icon(StatIcons.FlightTakeoff, contentDescription = null,
                tint = find.tier.accent(), modifier = Modifier.size(36.dp))
            RarestFindKind.SIGHT -> PlaceArt(
                artKey = find.artKey,
                category = CollectibleCategory.fromPlaceCode(find.categoryCode) ?: CollectibleCategory.LANDMARK,
                state = InkState.INKED, size = 60.dp
            )
        }
    }
}

@Composable
private fun RarestFindText(find: RarestFindDto) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(listOfNotNull(find.airportCode, find.name).distinct().joinToString(" · "),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (find.kind == RarestFindKind.SIGHT) {
            Text(entityKindLabel("ATTRACTION", find.categoryCode, strings),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val heritageKind = unescoKind(find.unescoKind)
        if (heritageKind != null) UnescoKindLabel(heritageKind)
        else if (find.isUnesco) Text("UNESCO", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RarityBadge(find.tier)
            if (find.kind == RarestFindKind.AIRPORT) {
                airportCountryLabel(find)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (find.airportExplanation.isEstimatedRarityExplanation()) AirportEstimateLabel()
        if (find.vaulted) GoldenCrest()
        rarityEvidence(find, strings).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun airportCountryLabel(find: RarestFindDto): String? =
    find.airportCountryName?.trim()?.takeIf { it.isNotEmpty() }

/** Localized evidence from the very facts used by the server's canonical rarity evaluator. */
internal fun rarityEvidence(find: RarestFindDto, strings: UiStrings): List<String> = buildList {
    when (find.kind) {
        RarestFindKind.COUNTRY -> find.annualVolume?.let { add(strings.visitorsLine(it)) }
        RarestFindKind.AIRPORT -> Unit
        RarestFindKind.SIGHT -> {
            find.annualVolume?.let { count ->
                add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_SIGHT_VISITORS, strings.integer(count), find.visitorSource.orEmpty()))
            }
            find.countryRarity?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_COUNTRY_RARITY, strings.text(it.labelKey()))) }
            find.hubDistanceKm?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_HUB, strings.integer(it))) }
            find.elevationMeters?.let { add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_ALTITUDE, strings.integer(it.toLong()))) }
            if (find.roadlessIsland) add(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_ROADLESS))
        }
    }
}

package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.ListSerializer

/** One account-scoped catalogue read supplies the map's pins and its compact lifetime progress control. */
internal data class OverviewSightsState(
    val sights: List<SightCatalogItemDto>? = null,
    val loadError: Boolean = false,
    val retry: () -> Unit = {}
)

@Composable
internal fun rememberOverviewSights(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    languageTag: String,
    accountNamespace: String,
    refreshKey: Any?,
    enabled: Boolean = true
): OverviewSightsState {
    val serializer = ListSerializer(SightCatalogItemDto.serializer())
    val key = OfflineReadCache.KEY_TOP_SIGHTS
    val privateFrame = privateHistoryFrame(readCache, listOf(key))
    val disconnected by OfflineMode.disconnected.collectAsState()
    var sights by remember(accountNamespace, readCache, languageTag, privateFrame.key) {
        mutableStateOf(readCache.load(key, serializer).takeUnless { readCache.privateReadDenied(key) })
    }
    var loadError by remember(accountNamespace, readCache, languageTag) { mutableStateOf(false) }
    var retryTick by remember(accountNamespace, readCache) { mutableIntStateOf(0) }

    LaunchedEffect(api, accountNamespace, readCache, languageTag, refreshKey, retryTick, enabled, disconnected) {
        if (!enabled) return@LaunchedEffect
        loadError = false
        if (disconnected) {
            if (readCache.privateReadDenied(key)) sights = null
            loadError = sights == null
            return@LaunchedEffect
        }
        val attempt = readCache.beginPrivateRead(key)
        val result = cancellableRunCatching { api.listTopSights() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!readCache.currentPrivateRead(key, attempt)) {
            // A newer authority attempt owns the source. Never present an older
            // count as the result of this refresh; an explicit retry can recover.
            sights = null
            loadError = true
            return@LaunchedEffect
        }
        val fresh = result.getOrNull()
        if (fresh != null) {
            val sorted = fresh.sortedBy(SightCatalogItemDto::rank)
            if (!readCache.grantTopSights(attempt, sorted) ||
                !readCache.currentPrivateRead(key, attempt) || readCache.privateReadDenied(key)) {
                sights = null
                loadError = true
                return@LaunchedEffect
            }
            sights = sorted
        } else if (isAuthoritativeDenial(result.exceptionOrNull())) {
            sights = null
            readCache.resolvePrivateRead(key, attempt, false, listOf(key))
        }
        loadError = result.isFailure && sights == null
    }
    return OverviewSightsState(sights.takeUnless { privateFrame.denied }, loadError || privateFrame.denied, retry = { retryTick++ })
}

/** A single action in the map card, not a second dashboard section. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewSightsMapControl(state: OverviewSightsState, lifetimeOutsidePeriod: Boolean) {
    val strings = LocalUiStrings.current
    val disconnected = OfflineMode.disconnected.collectAsState().value
    val sights = state.sights
    val focus = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    var showVisitedOnly by remember { mutableStateOf(false) }
    val visitedSights = remember(sights) { sights.orEmpty().filter(SightCatalogItemDto::visited) }

    if (state.loadError) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                strings.text(if (disconnected) UiText.STATE_NO_COPY else UiTextWorld.HOME_COLLECTIONS_ERROR),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!disconnected) TextButton(onClick = state.retry) { Text(strings.text(UiTextWorld.DASHBOARD_RETRY)) }
        }
    } else if (sights != null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            TextButton(
                onClick = { focus.clearFocus(force = true); expanded = true },
                modifier = Modifier.fillMaxWidth().testTag("home-sights-browse-all"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                val title: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(strings.text(UiTextWorld.HOME_TOP_SIGHTS_TITLE), style = MaterialTheme.typography.labelLarge)
                        // The button already announces the localized collected/total count.
                        // Keep the decorative graphic without a duplicate raw fractional value.
                        Box(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { visitedSights.size.toFloat() / sights.size.coerceAtLeast(1) },
                                drawStopIndicator = {},
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (lifetimeOutsidePeriod) {
                            Text(strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val progress: @Composable () -> Unit = {
                    Text(
                        strings.text(UiTextWorld.HOME_SIGHTS_PROGRESS, visitedSights.size.toString(), sights.size.toString()),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("home-sights-progress")
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (LocalDensity.current.fontScale > 1.3f) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            title()
                            progress()
                        }
                    } else {
                        Column(Modifier.weight(1f)) { title() }
                        progress()
                    }
                    Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    LaunchedEffect(sights == null) {
        if (sights == null) expanded = false
    }
    val quickActions = LocalPlaceQuickActions.current
    var selectedSight by remember { mutableStateOf<SightCatalogItemDto?>(null) }
    val activeSight = selectedSight
    if (expanded && activeSight != null && quickActions != null) {
        UnvisitedPlaceActionDialog(
            target = PlaceActionTarget.Sight(
                entityId = activeSight.geoEntityId,
                name = activeSight.name,
                subtitle = activeSight.countryName,
                artKey = activeSight.illustrationAssetKey,
                categoryCode = activeSight.categoryCode,
            ),
            actions = quickActions,
            onDismiss = { selectedSight = null },
            onNavigateAway = {
                selectedSight = null
                expanded = false
            },
        )
    } else if (expanded && sights != null) {
        val visibleSights = if (showVisitedOnly) visitedSights else sights
        androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(strings.text(UiTextWorld.HOME_SIGHTS_DIALOG_TITLE)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !showVisitedOnly,
                            onClick = { showVisitedOnly = false },
                            label = { Text(strings.text(UiTextWorld.HOME_SIGHTS_FILTER_ALL)) }
                        )
                        FilterChip(
                            selected = showVisitedOnly,
                            onClick = { showVisitedOnly = true },
                            label = { Text(strings.text(UiTextWorld.HOME_SIGHTS_FILTER_VISITED)) }
                        )
                    }
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        visibleSights.forEach { sight ->
                            SightCatalogDialogRow(
                                sight = sight,
                                strings = strings,
                                onClick = quickActions?.let { qa ->
                                    {
                                        focus.clearFocus(force = true)
                                        if (sight.visited) {
                                            expanded = false
                                            qa.onOpenEntityCard(sight.geoEntityId, false)
                                        } else {
                                            selectedSight = sight
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { focus.clearFocus(force = true); expanded = false }) {
                    Text(strings.text(UiTextWorld.COUNTRY_CLOSE))
                }
            }
        ) }
    }
}

@Composable
private fun SightCatalogDialogRow(
    sight: SightCatalogItemDto,
    strings: UiStrings,
    onClick: (() -> Unit)? = null,
) {
    val categoryLabel = when (sight.categoryCode) {
        "NATURAL" -> strings.text(UiTextWorld.HOME_SIGHTS_CATEGORY_NATURAL)
        else -> strings.text(UiTextWorld.HOME_SIGHTS_CATEGORY_CULTURAL)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth().let {
            if (onClick != null) it.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick) else it
        }.testTag("home-sight-row-${sight.geoEntityId}")
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "#${sight.rank} · ${sight.name}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (sight.visited) {
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = strings.text(UiText.VISITED),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (onClick != null) {
                    Icon(
                        Icons.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val meta = listOfNotNull(sight.countryName, categoryLabel).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            val description = sight.shortDescription.orEmpty()
            if (description.isNotBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Like [runCatching] but never swallows coroutine cancellation. */
internal inline fun <T> cancellableRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(error)
    }

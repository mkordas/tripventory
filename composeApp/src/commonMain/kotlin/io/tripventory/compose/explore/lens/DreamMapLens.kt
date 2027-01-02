package io.tripventory.compose.explore.lens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.explore.emblem
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.FulfilmentStatus
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceProjection
import io.tripventory.compose.art.InkState as ArtInkState
import kotlinx.datetime.LocalDate

internal data class DreamMapPlace(
    val place: ExplorePlace,
    val projection: PlaceProjection,
    val wantedOn: LocalDate?,
    val isNearest: Boolean,
)

internal data class DreamMapCountryGroup(
    val countryCodes: List<String>,
    val wants: List<DreamMapPlace>,
    val goAgain: List<DreamMapPlace>,
)

internal data class DreamMapFulfilledPlace(
    val place: ExplorePlace,
    val wantedOn: LocalDate?,
    val fulfilledOn: LocalDate?,
    val durationDays: Int?,
)

internal data class DreamMapModel(
    val groups: List<DreamMapCountryGroup>,
    val fulfilled: List<DreamMapFulfilledPlace>,
) {
    val openCount: Int get() = groups.sumOf { it.wants.size + it.goAgain.size }
    val isEmpty: Boolean get() = groups.isEmpty() && fulfilled.isEmpty()
}

internal fun dreamMapModel(
    places: List<ExplorePlace>?,
    state: ExploreState,
    stateKnown: Boolean,
    origin: GeoPoint?,
    visibleIds: Set<String>? = null,
): DreamMapModel {
    if (places == null || !stateKnown) return DreamMapModel(emptyList(), emptyList())

    val open = mutableListOf<DreamMapPlace>()
    val fulfilled = mutableListOf<DreamMapFulfilledPlace>()
    for (place in places) {
        if (visibleIds != null && place.id !in visibleIds) continue
        val projection = state.project(place.id)
        when (projection.inkState) {
            InkState.WANT, InkState.GO_AGAIN -> open += DreamMapPlace(
                place = place,
                projection = projection,
                wantedOn = projection.openWantedOn,
                isNearest = false,
            )
            else -> {
                val fulfilment = projection.fulfilment as? FulfilmentStatus.Fulfilled ?: continue
                val wantedOn = state.wantEpisodesByPlace[place.id]
                    ?.firstOrNull { it.episodeId == fulfilment.episodeId }
                    ?.wantedOn
                fulfilled += DreamMapFulfilledPlace(
                    place = place,
                    wantedOn = wantedOn,
                    fulfilledOn = fulfilment.fulfilledOn,
                    durationDays = fulfilment.durationDays,
                )
            }
        }
    }

    val nearest = origin?.let { knownOrigin ->
        open.asSequence()
            .filter { it.place.isMappable }
            .map { it to distanceMeters(it.place, knownOrigin) }
            .minWithOrNull(compareBy<Pair<DreamMapPlace, Double>> { it.second }.thenBy { it.first.place.id })
            ?.first
    }
    if (nearest != null) {
        val nearestIndex = open.indexOfFirst { it.place.id == nearest.place.id }
        if (nearestIndex >= 0) {
            open[nearestIndex] = open[nearestIndex].copy(isNearest = true)
        }
    }

    val waitingOrder = compareBy<DreamMapPlace> { it.wantedOn?.toEpochDays() ?: Long.MAX_VALUE }
        .thenBy { it.place.prominence }
        .thenBy { it.place.id }
    val grouped = open
        .groupBy { it.place.countryIso3.map { code -> code.trim().uppercase() }.distinct().sorted() }
        .map { (codes, places) ->
            DreamMapCountryGroup(
                countryCodes = codes,
                wants = places.filter { it.projection.inkState == InkState.WANT }.sortedWith(waitingOrder),
                goAgain = places.filter { it.projection.inkState == InkState.GO_AGAIN }.sortedWith(waitingOrder),
            )
        }
        .sortedWith(compareBy<DreamMapCountryGroup> { it.countryCodes.joinToString("+") })

    val fulfilledOrder = compareByDescending<DreamMapFulfilledPlace> { it.fulfilledOn?.toEpochDays() ?: Long.MIN_VALUE }
        .thenBy { it.place.prominence }
        .thenBy { it.place.id }
    return DreamMapModel(grouped, fulfilled.sortedWith(fulfilledOrder))
}

private fun distanceMeters(place: ExplorePlace, origin: GeoPoint): Double {
    val points = buildList {
        place.primaryPoint?.let(::add)
        place.componentPoints.filter { it.isValid }.forEach(::add)
    }
    return points.minOf { Geodesic.distanceMeters(origin, it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DreamMapLens(
    uiState: io.tripventory.compose.explore.ExploreUiState,
    origin: GeoPoint,
    onOpenPlace: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val catalogue = uiState.catalogue
    val state = uiState.effectiveExploreState
    val visibleIds = remember(uiState.query.filter, catalogue, state) {
        catalogue?.index
            ?.query(
                ExploreQuery(filter = uiState.query.filter.copy(status = io.tripventory.shared.explore.ExploreStatusFilter.ALL)),
                state,
            )
            ?.ids
            ?.toSet()
    }
    val model = remember(catalogue?.places, state, uiState.stateKnown, origin, visibleIds) {
        dreamMapModel(catalogue?.places, state, uiState.stateKnown, origin, visibleIds)
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("explore-dream-map-list"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (uiState.stateSnapshot.isStale) {
            val offline = uiState.stateSnapshot.freshness == io.tripventory.compose.explore.ExploreFreshness.STALE_OFFLINE
            OfflineOrStaleNotice(
                offline = offline,
                lastUpdated = if (offline) null else (uiState.catalogueLoadedDate ?: catalogue?.version),
            )
        }
        when {
            catalogue == null && uiState.catalogueLoading -> LoadingState(tag = "explore-dream-map-loading")
            catalogue == null && (uiState.catalogueError != null || uiState.catalogueOffline) -> RetryState(
                recoverableRead = true,
                error = UserFacingError(strings.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE)),
                onRetry = onRetryCatalogue,
            )
            !uiState.stateKnown -> LoadingState(tag = "explore-dream-map-loading")
            model.isEmpty -> EmptyState()
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                model.groups.forEach { group ->
                    item(key = "country-${group.countryCodes.joinToString("+")}") {
                        Text(
                            text = countryName(group.countryCodes),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().testTag("explore-dream-map-country"),
                        )
                    }
                    group.wants.takeIf { it.isNotEmpty() }?.let { wants ->
                        item(key = "want-heading-${group.countryCodes.joinToString("+")}") {
                            SectionHeading(strings.text(UiTextWorld.EXPLORE_DREAM_MAP_OPEN))
                        }
                        items(wants, key = { "want-${it.place.id}" }) { row ->
                            DreamMapPlaceRow(row, onOpenPlace)
                        }
                    }
                    group.goAgain.takeIf { it.isNotEmpty() }?.let { goAgain ->
                        item(key = "go-again-heading-${group.countryCodes.joinToString("+")}") {
                            SectionHeading(strings.text(UiTextWorld.EXPLORE_DREAM_MAP_GO_AGAIN))
                        }
                        items(goAgain, key = { "go-again-${it.place.id}" }) { row ->
                            DreamMapPlaceRow(row, onOpenPlace)
                        }
                    }
                }
                if (model.fulfilled.isNotEmpty()) {
                    item(key = "fulfilled-heading") {
                        SectionHeading(strings.text(UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED))
                    }
                    items(model.fulfilled, key = { "fulfilled-${it.place.id}" }) { row ->
                        DreamMapFulfilledRow(row, onOpenPlace)
                    }
                }
            }
        }
    }

}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("explore-dream-map-heading"),
    )
}

@Composable
private fun countryName(codes: List<String>): String {
    val strings = LocalUiStrings.current
    if (codes.isEmpty()) return strings.text(UiTextWorld.EXPLORE_DREAM_MAP_UNKNOWN_COUNTRY)
    return codes.joinToString(" · ") { TerritoryNames.nameFor(it, strings.language) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DreamMapPlaceRow(
    row: DreamMapPlace,
    onOpenPlace: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val stateLabel = strings.text(
        if (row.projection.inkState == InkState.GO_AGAIN) {
            UiTextWorld.EXPLORE_STATE_GO_AGAIN
        } else {
            UiTextWorld.EXPLORE_STATE_WANT
        },
    )
    val stateColor = if (row.projection.inkState == InkState.GO_AGAIN) {
        TripventorySemanticColors.success
    } else {
        TripventorySemanticColors.warning
    }
    val wantedText = row.wantedOn?.let { strings.text(UiTextWorld.EXPLORE_DREAM_MAP_WANTED_ON, strings.date(it.toString())) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) {
                    focusManager.clearFocus(force = true)
                    onOpenPlace(row.place.id)
                }
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DreamMapArt(row.place, row.projection.inkState)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = row.place.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("explore-dream-map-place-${row.place.id}"),
                )
                val unescoKind = row.place.unescoKind
                if (unescoKind != null) io.tripventory.compose.explore.UnescoKindLabel(unescoKind)
                else io.tripventory.compose.explore.UnescoAttractionMetadata(row.place.categoryCode, row.place.setCodes, row.place.artKey)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = stateColor,
                    )
                    if (row.isNearest) {
                        Text(
                            text = strings.text(UiTextWorld.EXPLORE_DREAM_MAP_NEAREST),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("explore-dream-map-nearest-${row.place.id}"),
                        )
                    }
                    wantedText?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            IconButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onOpenPlace(row.place.id)
                },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "${strings.text(UiTextWorld.EXPLORE_OPEN_PLACE)}: ${row.place.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DreamMapFulfilledRow(
    row: DreamMapFulfilledPlace,
    onOpenPlace: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val caption = row.durationDays?.let { days ->
        strings.text(
            fulfilledDurationKey(days, strings.language.code),
            strings.integer(days.toLong()),
            row.fulfilledOn?.let { date -> strings.date(date.toString()) } ?: "",
        )
    } ?: strings.text(UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_NO_DURATION)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) {
                    focusManager.clearFocus(force = true)
                    onOpenPlace(row.place.id)
                }
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DreamMapArt(row.place, InkState.INKED)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = row.place.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("explore-dream-map-fulfilled-${row.place.id}"),
                )
                val unescoKind = row.place.unescoKind
                if (unescoKind != null) io.tripventory.compose.explore.UnescoKindLabel(unescoKind)
                else io.tripventory.compose.explore.UnescoAttractionMetadata(row.place.categoryCode, row.place.setCodes, row.place.artKey)
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onOpenPlace(row.place.id)
                },
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "${strings.text(UiTextWorld.EXPLORE_OPEN_PLACE)}: ${row.place.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DreamMapArt(place: ExplorePlace, inkState: InkState) {
    val category = CollectibleCategory.fromPlaceCode(place.categoryCode)
        ?: place.unescoKind?.emblem()
        ?: CollectibleCategory.LANDMARK
    PlaceArt(
        artKey = place.artKey,
        category = category,
        state = when (inkState) {
            InkState.GHOST -> ArtInkState.GHOST
            InkState.WANT -> ArtInkState.WANT
            InkState.INKED -> ArtInkState.INKED
            InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
        },
        size = 44.dp,
        rarity = place.rarity,
    )
}

private fun fulfilledDurationKey(days: Int, languageCode: String): String = when (languageCode) {
    "pl" -> when {
        days == 1 -> UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_ONE
        days % 10 in 2..4 && days % 100 !in 12..14 -> UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_FEW
        else -> UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_MANY
    }
    else -> when (days) {
        1 -> UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_ONE
        else -> UiTextWorld.EXPLORE_DREAM_MAP_FULFILLED_MANY
    }
}

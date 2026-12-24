package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.rememberOpenMapPoint
import io.tripventory.compose.art.InkState as ArtInkState
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.InkState
import kotlin.math.roundToLong

internal fun previewCountryNames(
    detail: EntityDetailDto?,
    countryIso3: List<String> = emptyList(),
    countryNamesByIso3: Map<String, String> = emptyMap(),
): List<String> {
    val sides = detail?.countrySides.orEmpty().map { it.name }.filter(String::isNotBlank)
    if (sides.isNotEmpty()) return sides.distinct()
    val countries = countryIso3.mapNotNull { countryNamesByIso3[it.uppercase()] }.distinct()
    if (countries.isNotEmpty()) return countries
    return listOfNotNull(detail?.ancestors?.firstOrNull {
        it.entityType in setOf("TERRITORIAL_UNIT", "COUNTRY") && it.name.isNotBlank()
    }?.name)
}

internal fun primaryPreviewSet(place: ExplorePlace, detail: EntityDetailDto?): String? {
    val codes = detail?.sets.orEmpty().map { it.collectionCode }.ifEmpty { place.setCodes }
    return codes.firstOrNull { it == "WORLD_ICONS_250" }
        ?: codes.firstOrNull { it.isNotBlank() && it != "WORLD_UNESCO" && it != "UNESCO_SITES" }
}

internal fun previewDistanceKm(
    origin: GeoPoint,
    place: ExplorePlace,
    bounds: GeoBounds?,
): Double? {
    val primary = place.primaryPoint
    val anchor = primary ?: place.componentPoints.firstOrNull { point ->
        point.isValid && (bounds == null || bounds.contains(point.lat, point.lon))
    } ?: return null
    if (!origin.isValid) return null
    return Geodesic.distanceMeters(origin, anchor) / 1_000.0
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExplorePlacePreview(
    place: ExplorePlace,
    detail: EntityDetailDto?,
    snapshot: ExploreStoreSnapshot,
    countryNamesByIso3: Map<String, String>,
    distanceKm: Double?,
    onOpenCollection: (String) -> Unit,
    onRetryDetail: (() -> Unit)?,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val session = LocalExploreActions.current
    val openMap = rememberOpenMapPoint()
    val mapPoint = remember(place) { place.primaryPoint ?: place.componentPoints.firstOrNull { it.isValid } }
    val utcMonth = remember { currentUtcMonth() }
    val stateKnown = snapshot.serverRevision != null
    val inkState = snapshot.state.inkStateOf(place.id)
    val actionModel = remember(snapshot, place.id, place.canRecordVisit, session) {
        session?.takeIf { place.canRecordVisit && stateKnown && !snapshot.editionMismatch }?.model(snapshot, place.id)
    }
    val canonicalArtKey = detail?.artKey?.takeIf { it.isNotBlank() } ?: place.artKey
    val countryNames = remember(place, detail, countryNamesByIso3) {
        previewCountryNames(detail, place.countryIso3, countryNamesByIso3)
    }
    val categoryCode = place.categoryCode?.takeIf {
        it in setOf("LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT", "CANYON", "CAPE")
    }
    val category = categoryCode?.let { strings.text(UiTextEntity.CATEGORY_PREFIX + it.lowercase()) }
    val placeContext = countryNames + listOfNotNull(category?.takeUnless {
        place.name.equals(it, ignoreCase = true) || place.name.startsWith("$it ", ignoreCase = true)
    })
    val collectionCode = remember(place, detail) {
        primaryPreviewSet(place, detail)
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 340.dp)
            .heightIn(max = 320.dp)
            .testTag("explore-marker-preview-${place.id}"),
    ) {
        // Keep scroll position across refreshes of one card, but never inherit it
        // when tapping another marker or cycling a stack of overlapping markers.
        val scroll = key(place.id) { rememberScrollState() }
        val scrollThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        // A clickable ancestor merges the country, component count and title on Wasm.
        // Keep a keyboard-accessible action below and extend its hit area to unhandled taps.
        val openPlace by rememberUpdatedState(onOpen)
        Column(
            Modifier.fillMaxWidth()
                .pointerInput(place.id) { detectTapGestures { openPlace() } }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .drawWithContent {
                        drawContent()
                        val maxScroll = scroll.maxValue
                        if (maxScroll in 1 until Int.MAX_VALUE && size.height >= 20.dp.toPx()) {
                            // Draw within the horizontal padding.
                            val x = if (layoutDirection == LayoutDirection.Ltr) size.width + 5.dp.toPx() else -5.dp.toPx()
                            val track = size.height - 4.dp.toPx()
                            val thumb = (track * size.height / (size.height + maxScroll))
                                .coerceIn(16.dp.toPx(), track)
                            val top = 2.dp.toPx() + (track - thumb) * scroll.value.toFloat() / maxScroll
                            drawLine(scrollThumbColor, Offset(x, top), Offset(x, top + thumb), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    var artReady by remember(place.id, canonicalArtKey) { mutableStateOf(false) }
                    val artState = when (inkState) {
                        InkState.WANT -> ArtInkState.WANT
                        InkState.INKED -> ArtInkState.INKED
                        InkState.GO_AGAIN -> ArtInkState.GO_AGAIN
                        InkState.GHOST -> ArtInkState.GHOST
                    }
                    val previewTag = if (artReady) "-art-ready-${artState.name.lowercase()}" else ""
                    CollectionArtwork(
                        artKey = canonicalArtKey,
                        categoryCode = place.categoryCode,
                        kind = place.unescoKind,
                        visited = inkState == InkState.INKED || inkState == InkState.GO_AGAIN,
                        onPublishedArt = { artReady = it },
                        artInkState = artState,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = place.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("explore-preview-name-$previewTag"),
                        )
                        if (placeContext.isNotEmpty()) {
                            Text(
                                text = placeContext.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (place.componentCount > 1) {
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_COMPONENTS_COUNT, place.componentCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("explore-preview-components-${place.id}"),
                            )
                        }
                        distanceKm?.let {
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_DISTANCE_FROM_MAP_CENTER, strings.integer(it.roundToLong())),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("explore-preview-meta-${place.id}"),
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpen,
                        modifier = Modifier.size(48.dp).testTag("explore-preview-open-${place.id}"),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = strings.text(UiTextWorld.EXPLORE_OPEN_PLACE),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp).testTag("explore-preview-close-${place.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = strings.text(UiText.DISMISS),
                        )
                    }
                }

                val rarity = place.rarity
                val hasBadges = place.unescoKind != null || rarity != null || place.publishedScore != null
                if (hasBadges || collectionCode != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (hasBadges) {
                            Row(
                                modifier = Modifier.heightIn(min = if (collectionCode == null) 0.dp else 48.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                place.unescoKind?.let { kind -> UnescoKindLabel(kind) }
                                rarity?.let { RarityBadge(it) }
                                place.publishedScore?.let { SightScoreBadge(it.score) }
                            }
                        }
                        collectionCode?.let { code ->
                            TextButton(
                                onClick = { onOpenCollection(code) },
                                modifier = Modifier.testTag("explore-preview-sets-${place.id}"),
                            ) { Text(setDisplayName(code), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        mapPoint?.let { point ->
                            TextButton(
                                onClick = { openMap(point.lat, point.lon, place.name) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-preview-open-maps-${place.id}"),
                            ) {
                                Icon(
                                    imageVector = StatIcons.Place,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp).padding(end = 2.dp),
                                )
                                Text(strings.text(UiTextEntity.OPEN_IN_MAPS), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (mapPoint != null) {
                    TextButton(
                        onClick = { openMap(mapPoint.lat, mapPoint.lon, place.name) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-preview-open-maps-${place.id}"),
                    ) {
                        Icon(
                            imageVector = StatIcons.Place,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp).padding(end = 2.dp),
                        )
                        Text(strings.text(UiTextEntity.OPEN_IN_MAPS), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                ExploreExperiencePillRow(
                    experience = place.experience,
                    currentUtcMonth = utcMonth,
                    tagPrefix = "explore-preview-experience-${place.id}",
                    modifier = Modifier.padding(top = 2.dp).testTag("explore-preview-experience-pills-${place.id}"),
                )
                if (onRetryDetail != null) {
                    Text(
                        text = strings.text(UiTextEntity.LOAD_FAILED),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(
                        onClick = onRetryDetail,
                        modifier = Modifier.testTag("explore-preview-retry-${place.id}"),
                    ) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
                }

                if (session != null && actionModel != null) {
                    PlaceActions(
                        model = actionModel,
                        placeId = place.id,
                        placeName = place.name,
                        enabled = !session.busy,
                        detailed = false,
                        modifier = Modifier.fillMaxWidth(),
                        onBeen = { session.been(place.id) },
                        onWant = { session.launch { session.want(place.id, actionModel.wantAction) } },
                        onLink = { evidenceId ->
                            session.launch { session.want(place.id, io.tripventory.shared.api.WantAction.LINK, evidenceId = evidenceId) }
                        },
                        onUnlink = { session.launch { session.want(place.id, io.tripventory.shared.api.WantAction.UNLINK) } },
                        onDeleteHistory = { episodeId ->
                            session.launch { session.want(place.id, io.tripventory.shared.api.WantAction.DELETE_HISTORY, episodeId = episodeId) }
                        },
                        onRetryConflict = { conflictId -> session.launch { session.retry(conflictId) } },
                        onDiscardConflict = { conflictId -> session.launch { session.discard(conflictId) } },
                    )
                }
            }
        }
    }
}

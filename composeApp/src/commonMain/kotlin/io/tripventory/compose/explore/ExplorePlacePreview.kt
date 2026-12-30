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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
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
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.rememberOpenMapPoint
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.compose.art.InkState as ArtInkState
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.domain.RarityTier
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

internal fun placeImpactRequiresCountrySide(impact: PlaceImpactDto?, placeId: String): Boolean =
    impact?.places.orEmpty().any { it.placeId == placeId && it.requiresCountrySide && it.selectedCountrySideIds.isEmpty() }

internal fun placeImpactMatchesSelection(impact: PlaceImpactDto?, placeId: String, selectedIds: Set<String>): Boolean =
    impact?.places.orEmpty().any { it.placeId == placeId && it.selectedCountrySideIds.toSet() == selectedIds }

internal fun placeImpactAllowsCountrySides(impact: PlaceImpactDto?, placeId: String): Boolean =
    impact?.places.orEmpty().any { it.placeId == placeId && !it.alreadyBeen && it.availableCountrySideIds.size > 1 }

internal fun placeImpactAlreadyBeen(impact: PlaceImpactDto?, placeId: String): Boolean =
    impact?.places.orEmpty().any { it.placeId == placeId && it.alreadyBeen }

internal fun placeImpactShowsUnavailableFamilies(impact: PlaceImpactDto?, placeId: String): Boolean =
    impact?.places.orEmpty().any { it.placeId == placeId && !it.alreadyBeen } &&
        impact?.travelPoints?.resolved == false &&
        !placeImpactRequiresCountrySide(impact, placeId)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExplorePlacePreview(
    place: ExplorePlace,
    detail: EntityDetailDto?,
    impact: PlaceImpactDto?,
    impactEligible: Boolean,
    selectedCountrySideIds: Set<String>,
    snapshot: ExploreStoreSnapshot,
    countryNamesByIso3: Map<String, String>,
    distanceKm: Double?,
    onOpenCollection: (String) -> Unit,
    onRetryDetail: (() -> Unit)?,
    onToggleCountrySide: (String) -> Unit,
    onRetryImpact: (() -> Unit)?,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val session = LocalExploreActions.current
    val openMap = rememberOpenMapPoint()
    val mapPoint = remember(place) { place.primaryPoint ?: place.componentPoints.firstOrNull { it.isValid } }
    val serialGeometry = remember(place, detail) { previewSerialNavigationGeometry(place, detail?.takeIf { it.entityType == "ATTRACTION" }?.geometry) }
    val serialDeclared = place.componentCount > 1 || serialGeometry != null
    val canNavigate = previewNavigationAvailable(place, serialGeometry)
    val navigationText = if (serialGeometry != null) UiTextSightMap.CHOOSE_POINT else UiTextEntity.OPEN_IN_MAPS
    var pointViewerGeometry by remember(place.id) { mutableStateOf<EntityGeometryDto?>(null) }
    val locate = rememberOneShotLocation()
    fun navigatePoint() {
        if (serialGeometry != null) pointViewerGeometry = serialGeometry
        else if (!serialDeclared) mapPoint?.let { openMap(it.lat, it.lon, place.name) }
    }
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
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                maxLines = 1,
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

                // The primary actions stay visible without scrolling the compact phone card.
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

                // Show the actionable visit impact before supplementary catalogue badges.
                PlaceImpactSection(
                    place = place,
                    detail = detail,
                    impact = impact,
                    impactEligible = impactEligible,
                    selectedCountrySideIds = selectedCountrySideIds,
                    onToggleCountrySide = onToggleCountrySide,
                    onRetryImpact = onRetryImpact,
                )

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
                        if (canNavigate) {
                            TextButton(
                                onClick = ::navigatePoint,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-preview-map-link-${place.id}"),
                            ) {
                                Icon(
                                    imageVector = ExploreIcons.Map,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp).padding(end = 2.dp),
                                )
                                Text(strings.text(navigationText), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (canNavigate) {
                    TextButton(
                        onClick = ::navigatePoint,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-preview-map-link-${place.id}"),
                    ) {
                        Icon(
                            imageVector = ExploreIcons.Map,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp).padding(end = 2.dp),
                        )
                        Text(strings.text(navigationText), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            }
        }
    }
    pointViewerGeometry?.let { geometry ->
        val shape = remember(geometry) { sightShape(geometry) }
        val points = remember(geometry) { sightNavigationPoints(geometry) }
        DisableSelection {
            SightMapViewer(
                name = place.name, shape = shape, points = points,
                locate = locate, openMap = openMap,
                canCopy = detail?.let { canCopyCatalogueCoordinate(it.entityType, it.lifecycleStatus) } == true,
                onClose = { pointViewerGeometry = null },
            )
        }
    }
}

/** Prefer authoritative detail, otherwise only genuine catalogue components (never the stand-in). */
internal fun previewSerialNavigationGeometry(place: ExplorePlace, geometry: EntityGeometryDto?): EntityGeometryDto? {
    if (geometry != null && sightNavigationPoints(geometry).size > 1) return geometry
    val components = place.componentPoints.filter { it.isValid }.distinct()
    return if (components.size > 1) EntityGeometryDto(
        points = emptyList(), outlines = emptyList(),
        components = components.map { GeoPointDto(it.lat, it.lon) },
    ) else null
}

internal fun previewNavigationAvailable(place: ExplorePlace, serialGeometry: EntityGeometryDto?): Boolean =
    serialGeometry != null || (place.componentCount <= 1 && place.isMappable)

@Composable
private fun PlaceImpactSection(
    place: ExplorePlace,
    detail: EntityDetailDto?,
    impact: PlaceImpactDto?,
    impactEligible: Boolean,
    selectedCountrySideIds: Set<String>,
    onToggleCountrySide: (String) -> Unit,
    onRetryImpact: (() -> Unit)?,
) {
    val strings = LocalUiStrings.current
    var showDetails by remember(place.id, impactEligible) { mutableStateOf(false) }
    val actualImpact = impact?.takeIf { response -> response.places.any { it.placeId == place.id } }
    if (!impactEligible) return
    // Keep the bottom-anchored card's disclosure footprint stable as the asynchronous result arrives.
    val sameSelection = placeImpactMatchesSelection(actualImpact, place.id, selectedCountrySideIds)
    val delta = actualImpact?.travelPoints?.totalDelta?.takeIf {
        sameSelection && !placeImpactAlreadyBeen(actualImpact, place.id) && !placeImpactRequiresCountrySide(actualImpact, place.id)
    }
    // A compact 48dp disclosure stays within the docked marker card. The
    // potentially long country/collection/trophy preview belongs in a dedicated,
    // scrollable dialog instead of squeezing the map or making a nested list.
    TextButton(
        onClick = { showDetails = true },
        enabled = actualImpact != null || onRetryImpact != null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("explore-preview-impact-${place.id}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_TITLE),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            // Reserve the same width before and after the prediction; neither the
            // title nor the adjacent navigation control may jump when TP appears.
            Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
                if (delta != null) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_TP, delta),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }

    if (showDetails) {
        // The global selection container belongs to the underlying canvas, not this dialog root.
        DisableSelection {
            AlertDialog(
                onDismissRequest = { showDetails = false },
                modifier = Modifier.testTag("explore-preview-impact-dialog-${place.id}"),
                title = { Text(strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_TITLE)) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_HYPOTHETICAL),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (actualImpact != null) {
                            PlaceImpactDetails(place, detail, actualImpact, selectedCountrySideIds, onToggleCountrySide, onRetryImpact)
                        } else if (onRetryImpact != null) {
                            Text(strings.text(UiTextEntity.LOAD_FAILED), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = onRetryImpact, modifier = Modifier.testTag("explore-preview-impact-retry-${place.id}")) {
                                Text(strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_RETRY))
                            }
                        } else {
                            Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showDetails = false }, modifier = Modifier.heightIn(min = 48.dp).testTag("explore-preview-impact-close-${place.id}")) {
                        Text(strings.text(UiText.DISMISS))
                    }
                }
            )
        }
    }
}

@Composable
private fun PlaceImpactDetails(
    place: ExplorePlace,
    detail: EntityDetailDto?,
    impact: PlaceImpactDto,
    selectedCountrySideIds: Set<String>,
    onToggleCountrySide: (String) -> Unit,
    onRetryImpact: (() -> Unit)?,
) {
    val strings = LocalUiStrings.current
    val placeImpact = impact.places.firstOrNull { it.placeId == place.id } ?: return
    if (placeImpactAlreadyBeen(impact, place.id)) {
        Text(
            text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_ALREADY_BEEN),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    if (placeImpactAllowsCountrySides(impact, place.id)) {
        Text(
            text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_SELECT_SIDES),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        detail?.countrySides?.filter { it.id in placeImpact.availableCountrySideIds }
            ?.takeIf { it.size > 1 }?.let { sides ->
                CountrySideTicks(sides, selectedCountrySideIds, onToggleCountrySide)
            }
    }
    // Keep side choices available across requests, but never render a prediction for the old choice.
    if (!placeImpactMatchesSelection(impact, place.id, selectedCountrySideIds)) {
        Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    if (placeImpactRequiresCountrySide(impact, place.id)) return
    if (placeImpactShowsUnavailableFamilies(impact, place.id)) {
        Text(
            text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_UNAVAILABLE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val totalDelta = impact.travelPoints.totalDelta
    val knownEntityDelta = impact.travelPoints.entityDelta
    if (totalDelta != null || knownEntityDelta != null) {
        Text(
            text = if (totalDelta != null) strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_TP, totalDelta)
            else strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_ENTITY_TP, requireNotNull(knownEntityDelta)),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("explore-preview-impact-tp-${place.id}"),
        )
    }
    impact.setProgress.forEach { set ->
        val total = set.total
        val code = set.systemCode
        if (total != null && code != null && set.afterCollected != set.beforeCollected) {
            Text(
                text = strings.text(
                    UiTextWorld.EXPLORE_PLACE_IMPACT_SET,
                    setDisplayName(code),
                    set.beforeCollected,
                    set.afterCollected,
                    total,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
    impact.newlyUnlockedTrophyTiers.forEach { trophy ->
        Row(
            modifier = Modifier.fillMaxWidth().testTag("explore-preview-impact-trophy-${trophy.familyId}-${trophy.tier}"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RarityTier.entries.firstOrNull { it.name == trophy.tier }?.let { RarityBadge(it) }
            Text(
                text = strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_TROPHY, strings.text(trophy.titleKey)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (onRetryImpact != null) {
        TextButton(
            onClick = onRetryImpact,
            modifier = Modifier.testTag("explore-preview-impact-retry-${place.id}"),
        ) { Text(strings.text(UiTextWorld.EXPLORE_PLACE_IMPACT_RETRY)) }
    }
}

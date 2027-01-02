package io.tripventory.compose.explore.lens

import io.tripventory.compose.explore.UnescoBadge
import io.tripventory.compose.explore.PlaceScoreTag
import io.tripventory.compose.explore.ExploreToolButton
import io.tripventory.compose.explore.ExplorePillRow
import io.tripventory.compose.explore.ExplorePill
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.StatIcons
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.Hit
import io.tripventory.shared.explore.InkState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class AroundMeSession(
    val id: Int,
    val origin: GeoPoint? = null,
    val locationResolved: Boolean = false,
    val radiusIndex: Int = 0,
    /** A fresh device fix is on its way while the previous origin stays usable. */
    val refreshing: Boolean = false,
) {
    /** The lens button returns to the traveller first; only a map already there switches the lens off. */
    fun shouldReturn(mapCenter: GeoPoint, zoom: Double, homeZoom: Double = aroundMeZoom(radiusIndex)): Boolean {
        val home = origin?.takeIf { it.isValid } ?: return false
        val drift = Geodesic.distanceMeters(home, mapCenter)
        val radius = aroundMeRadiiMeters[radiusIndex.coerceIn(0, aroundMeRadiiMeters.lastIndex)]
        return drift > radius * 0.05 || locationResolved && abs(zoom - homeZoom) > 0.5
    }

    /** A deliberate radius change uses the visible map centre only for an already active fallback. */
    fun withRadius(index: Int, visibleMapCenter: GeoPoint?): AroundMeSession {
        val fallbackCenter = visibleMapCenter?.takeIf { it.isValid && origin != null && !locationResolved }
        return copy(radiusIndex = index, origin = fallbackCenter ?: origin)
    }
}

internal val aroundMeRadiiMeters = doubleArrayOf(10_000.0, 25_000.0, 50_000.0, 100_000.0, 250_000.0)

internal fun aroundMeEligibleIds(index: ExploreIndex?, filter: ExploreFilter, state: ExploreState): Set<String> =
    index?.query(ExploreQuery(bounds = null, filter = filter), state)?.ids?.toHashSet().orEmpty()

internal fun aroundMeHits(
    index: ExploreIndex?,
    filter: ExploreFilter,
    state: ExploreState,
    origin: GeoPoint?,
    radiusMeters: Double,
): List<Hit> {
    if (index == null || origin == null || !origin.isValid) return emptyList()
    return aroundMeHits(index, aroundMeEligibleIds(index, filter, state), origin, radiusMeters)
}

internal fun aroundMeHits(
    index: ExploreIndex?,
    eligibleIds: Set<String>,
    origin: GeoPoint?,
    radiusMeters: Double,
): List<Hit> {
    if (index == null || origin == null || !origin.isValid || eligibleIds.isEmpty()) return emptyList()
    return index.within(origin, radiusMeters).filter { it.placeId in eligibleIds }
}

internal fun nearestUncollectedPlaceId(
    hits: List<Hit>,
    state: ExploreState?,
): String? {
    if (state == null) return null
    return hits.filter { state.inkStateOf(it.placeId).let { status -> status == InkState.GHOST || status == InkState.WANT } }
        .minByOrNull { it.distanceMeters }
        ?.placeId
}

internal fun nextAroundMeRadiusIndex(current: Int): Int? =
    (current + 1).takeIf { it < aroundMeRadiiMeters.size }

internal fun aroundMeZoom(radiusIndex: Int): Double = when (radiusIndex) {
    0 -> 11.0
    1 -> 10.0
    2 -> 9.0
    3 -> 8.0
    else -> 7.0
}

/** Fits the whole search ring in [camera]'s viewport instead of cropping it on a narrow phone. */
internal fun aroundMeZoom(radiusIndex: Int, origin: GeoPoint, camera: MapCameraState): Double {
    val preferred = aroundMeZoom(radiusIndex)
    val side = minOf(camera.viewportSize.width, camera.viewportSize.height).toDouble()
    val groundMeters = 2.0 * PI * Geodesic.EARTH_RADIUS_M * cos(origin.lat * DEG_TO_RAD)
    if (side <= 0.0 || groundMeters <= 0.0) return preferred
    val worldPxAtZoomZero = camera.worldSizePx / 2.0.pow(camera.zoom)
    val ringMeters = 2.0 * aroundMeRadiiMeters[radiusIndex.coerceIn(0, aroundMeRadiiMeters.lastIndex)] * 1.12
    return minOf(preferred, log2(side / ringMeters * groundMeters / worldPxAtZoomZero)).coerceAtLeast(4.0)
}

@Composable
internal fun AroundMeLensChip(
    selected: Boolean,
    onToggle: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val label = strings.text(UiTextWorld.EXPLORE_LENS_AROUND)
    val tagged = modifier.testTag("explore-lens-around")
    if (compact) ExploreToolButton(TripventoryIcons.MyLocation, label, selected, onToggle, tagged)
    else ExplorePill(label, selected, onToggle, tagged, icon = TripventoryIcons.MyLocation)
}

@Composable
internal fun AroundMeResults(
    session: AroundMeSession,
    index: ExploreIndex?,
    filter: ExploreFilter,
    state: ExploreState,
    stateKnown: Boolean,
    onRadiusChange: (Int) -> Unit,
    onSelectPlace: (String) -> Unit,
    onOpenPlace: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val radiusMeters = aroundMeRadiiMeters[session.radiusIndex.coerceIn(0, aroundMeRadiiMeters.lastIndex)]
    val hasValidOrigin = session.origin?.isValid == true
    // A move or radius change affects geometry, not global catalogue eligibility.
    val eligibleIds = remember(index, filter, state, hasValidOrigin) {
        if (hasValidOrigin) aroundMeEligibleIds(index, filter, state) else emptySet()
    }
    val hits = remember(index, eligibleIds, session.origin, radiusMeters) {
        aroundMeHits(index, eligibleIds, session.origin, radiusMeters)
    }
    val knownState = state.takeIf { stateKnown }
    // History can become known without changing the existing lazy rows or their distances.
    // Observe the live badge selection in each item instead of capturing a plain value.
    val nearestUncollected = rememberUpdatedState(
        remember(hits, knownState) { nearestUncollectedPlaceId(hits, knownState) }
    )

    Column(
        modifier = modifier.fillMaxWidth().testTag("explore-around-results"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (session.origin == null || !session.locationResolved) {
            Text(
                strings.text(
                    if (session.origin == null) UiTextWorld.EXPLORE_LENS_AROUND_LOCATING
                    else UiTextWorld.EXPLORE_LENS_AROUND_MAP
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (session.origin == null) Modifier else Modifier.testTag("explore-around-source"),
            )
        }
        RadiusPicker(session.radiusIndex, onRadiusChange)

        if (session.origin != null && hits.isEmpty()) {
            val nextIndex = nextAroundMeRadiusIndex(session.radiusIndex)
            if (nextIndex != null) {
                val nextRadius = aroundMeRadiiMeters[nextIndex]
                TextButton(
                    onClick = { onRadiusChange(nextIndex) },
                    modifier = Modifier.testTag("explore-around-next-radius"),
                ) {
                    Text(strings.text(UiTextWorld.EXPLORE_LENS_AROUND_NEXT, strings.decimal(nextRadius / 1_000.0, 0)))
                }
            } else {
                Text(
                    strings.text(UiTextWorld.EXPLORE_LENS_AROUND_EMPTY),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("explore-around-empty"),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(hits, key = { it.placeId }) { hit ->
                    AroundMePlaceRow(
                        place = index?.findById(hit.placeId),
                        hit = hit,
                        isNearestUncollected = hit.placeId == nearestUncollected.value,
                        ink = state.inkStateOf(hit.placeId),
                        onSelect = { onSelectPlace(hit.placeId) },
                        onOpen = { onOpenPlace(hit.placeId) },
                    )
                }
            }
        }
    }
}

/** One segmented control: the five radii are alternatives, not five separate filters. */
@Composable
private fun RadiusPicker(selectedIndex: Int, onRadiusChange: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val radii: @Composable (Modifier) -> Unit = { segment ->
        aroundMeRadiiMeters.forEachIndexed { radiusIndex, radius ->
            val selected = radiusIndex == selectedIndex
            Surface(
                selected = selected,
                onClick = { onRadiusChange(radiusIndex) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) colors.primaryContainer else Color.Transparent,
                contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.7f)) else null,
                modifier = segment.semantics { role = Role.Checkbox }.testTag("explore-around-radius-$radiusIndex"),
            ) {
                Box(Modifier.heightIn(min = 36.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    Text(
                        strings.text(UiTextWorld.EXPLORE_LENS_RADIUS, strings.decimal(radius / 1_000.0, 0)),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
    if (LocalDensity.current.fontScale > 1.2f) {
        ExplorePillRow { radii(Modifier) }
    } else {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(40.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)))
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) { radii(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun AroundMePlaceRow(
    place: ExplorePlace?,
    hit: Hit,
    isNearestUncollected: Boolean,
    ink: InkState,
    onSelect: () -> Unit,
    onOpen: () -> Unit,
) {
    if (place == null) return
    val strings = LocalUiStrings.current
    val kilometers = hit.distanceMeters / 1_000.0
    val distance = if (hit.distanceMeters < 50.0) {
        // At this precision a short, GPS-sensitive bearing looks more certain than it is.
        strings.integer(hit.distanceMeters.roundToInt().toLong()) + "\u00A0m"
    } else {
        strings.text(
            UiTextWorld.EXPLORE_LENS_AROUND_DISTANCE,
            strings.decimal(kilometers, if (kilometers < 10.0) 1 else 0),
            compassPoint(hit.initialBearingDegrees),
            strings.decimal(hit.initialBearingDegrees, 0),
        )
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        onClick = {
            onSelect()
            onOpen()
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("explore-around-place-${hit.placeId}")
            .semantics { contentDescription = distance },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CollectionArtwork(
                artKey = place.artKey, categoryCode = place.categoryCode, kind = place.unescoKind,
                visited = ink == InkState.INKED || ink == InkState.GO_AGAIN, artInkState = io.tripventory.compose.art.InkState.valueOf(ink.name),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    place.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (place.unescoKind != null || place.publishedScore != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        place.unescoKind?.let { UnescoBadge(it, place.id, named = true) }
                        place.publishedScore?.let { PlaceScoreTag(it.score, place.id) }
                    }
                }
                if (isNearestUncollected) {
                    Text(
                        strings.text(UiTextWorld.EXPLORE_LENS_AROUND_NEAREST),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hit.distanceMeters >= 50.0) Icon(
                    StatIcons.Navigation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp).rotate(hit.initialBearingDegrees.toFloat()),
                )
                Text(
                    if (hit.distanceMeters < 50.0) distance
                    else strings.text(UiTextWorld.EXPLORE_LENS_RADIUS, strings.decimal(kilometers, if (kilometers < 10.0) 1 else 0)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun AroundMeRing(
    origin: GeoPoint?,
    radiusMeters: Double,
    camera: MapCameraState,
    modifier: Modifier = Modifier,
    /** Marks a real device fix. A map-centre fallback is not the traveller's position. */
    showPosition: Boolean = false,
) {
    val accent = MaterialTheme.colorScheme.primary
    if (origin == null || !origin.isValid || !radiusMeters.isFinite() || radiusMeters <= 0.0) return
    val points = remember(origin, radiusMeters) {
        (0..RING_SEGMENTS).map { index ->
            geodesicDestination(origin, index * 360.0 / RING_SEGMENTS, radiusMeters)
        }
    }
    Canvas(modifier = modifier.fillMaxSize().clipToBounds()) {
        val project = camera.projector()
        val path = Path()
        var previous: androidx.compose.ui.geometry.Offset? = null
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        points.forEachIndexed { index, point ->
            val position = project(point)
            left = minOf(left, position.x)
            right = maxOf(right, position.x)
            top = minOf(top, position.y)
            bottom = maxOf(bottom, position.y)
            if (index == 0) path.moveTo(position.x, position.y) else {
                val prior = previous
                if (prior == null || abs(position.x - prior.x) <= size.width * 0.5f) {
                    path.lineTo(position.x, position.y)
                } else {
                    path.moveTo(position.x, position.y)
                }
            }
            previous = position
        }
        // At world zoom the real radius can be smaller than the outline. Mark its origin,
        // rather than magnifying the search area or pretending the ring has a visible extent.
        if (maxOf(right - left, bottom - top) < 4.dp.toPx()) {
            drawCircle(color = accent, radius = 2.dp.toPx(), center = project(origin))
        } else {
            drawPath(path = path, color = accent.copy(alpha = 0.07f))
            drawPath(path = path, color = accent.copy(alpha = 0.7f), style = Stroke(
                width = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
            ))
        }
        if (showPosition) {
            val here = project(origin)
            drawCircle(accent.copy(alpha = 0.2f), 14.dp.toPx(), here)
            drawCircle(Color.White, 7.dp.toPx(), here)
            drawCircle(accent, 5.dp.toPx(), here)
        }
    }
}

private const val RING_SEGMENTS = 96
private const val DEG_TO_RAD = PI / 180.0
private const val RAD_TO_DEG = 180.0 / PI

internal fun compassPoint(bearingDegrees: Double): String {
    val points = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val normalized = ((bearingDegrees % 360.0) + 360.0) % 360.0
    return points[(normalized / 45.0).roundToInt() % points.size]
}

internal fun geodesicDestination(
    origin: GeoPoint,
    bearingDegrees: Double,
    distanceMeters: Double,
): GeoPoint {
    val angularDistance = distanceMeters / Geodesic.EARTH_RADIUS_M
    val bearing = bearingDegrees * DEG_TO_RAD
    val phi1 = origin.lat * DEG_TO_RAD
    val sinPhi1 = sin(phi1)
    val cosPhi1 = cos(phi1)
    val sinDelta = sin(angularDistance)
    val cosDelta = cos(angularDistance)
    val sinPhi2 = (sinPhi1 * cosDelta + cosPhi1 * sinDelta * cos(bearing)).coerceIn(-1.0, 1.0)
    val longitudeDelta = atan2(
        sin(bearing) * sinDelta * cosPhi1,
        cosDelta - sinPhi1 * sinPhi2,
    )
    return GeoPoint(asin(sinPhi2) * RAD_TO_DEG, Geodesic.normalizeLon(origin.lon + longitudeDelta * RAD_TO_DEG))
}

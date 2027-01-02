package io.tripventory.compose.founder

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.map.FlightRouteViewport
import io.tripventory.compose.map.UnwrappedPoint
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.unwrapLongitudes
import io.tripventory.shared.api.FounderPointDto
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/** The founder's mark. It stands in for a portrait until he approves one. */
@Composable
internal fun FounderMonogram(size: Dp, modifier: Modifier = Modifier) {
    val gold = MaterialTheme.colorScheme.tertiary
    // The initials belong to the drawing, so they keep its size when the reader enlarges text.
    val letters = with(LocalDensity.current) { (size * 0.36f).toSp() }
    Box(
        modifier.size(size).background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
            .border(BorderStroke(if (size < 32.dp) 1.dp else 1.5.dp, Brush.linearGradient(listOf(gold, gold.copy(alpha = 0.35f)))), CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text("MK", color = gold, fontSize = letters, lineHeight = letters, fontWeight = FontWeight.SemiBold, letterSpacing = letters * 0.04f, maxLines = 1, softWrap = false)
    }
}

/** A hairline that fades out, used once under a title. */
@Composable
internal fun FounderRule(modifier: Modifier = Modifier) {
    val gold = MaterialTheme.colorScheme.tertiary
    Spacer(modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(gold.copy(alpha = 0.7f), gold.copy(alpha = 0f)))))
}

/**
 * A still picture of the offline atlas. Without [points] it shows the world with [fills] by country key.
 * With points it frames them, and [connected] draws the route in order. Assistive technology skips it: the same content is always in text beside it.
 */
@Composable
internal fun FounderAtlas(
    modifier: Modifier = Modifier,
    fills: Map<String, Color> = emptyMap(),
    points: List<FounderPointDto> = emptyList(),
    connected: Boolean = false,
    labels: List<String> = emptyList(),
    /** Makes the world view touchable: called with the key of the tapped country. */
    onPick: ((String?) -> Unit)? = null,
) {
    val fillsNow by rememberUpdatedState(fills)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    var rings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (rings.isEmpty()) rings = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrDefault(emptyList()) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    // Read only while drawing. The platform's reduced-motion setting makes it immediate.
    val reveal = animateFloatAsState(if (shown) 1f else 0f, tween(900, easing = FastOutSlowInEasing), label = "founder-atlas")
    val land = MaterialTheme.colorScheme.surfaceContainerHighest
    val ocean = MaterialTheme.colorScheme.primary
    val border = MaterialTheme.colorScheme.surfaceContainerLowest
    val gold = MaterialTheme.colorScheme.tertiary
    val pick by rememberUpdatedState(onPick)
    val touch = if (onPick == null) Modifier else Modifier.pointerInput(rings) {
        detectTapGestures { at -> pick?.invoke(countryAt(rings, fillsNow, at, size.width.toFloat(), size.height.toFloat())) }
    }
    Spacer(modifier.clipToBounds().clearAndSetSemantics {}.then(touch).drawWithCache {
        val picture = atlasPicture(rings, fills, points, size.width, size.height, close = labels.isNotEmpty())
        val hairline = Stroke(0.6.dp.toPx(), join = StrokeJoin.Round)
        val glow = Brush.radialGradient(listOf(ocean.copy(alpha = 0.13f), ocean.copy(alpha = 0.02f)), Offset(size.width * 0.5f, size.height * 0.35f), max(size.width, size.height) * 0.65f)
        val dots = if (points.size > 12) 2.5.dp.toPx() else 3.5.dp.toPx()
        val route = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.cornerPathEffect(10.dp.toPx()))
        val names = placedLabels(labels.map { measurer.measure(it, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (size.width * 0.45f).toInt().coerceAtLeast(1))) },
            picture.stops, size, 9.dp.toPx())
        onDrawBehind {
            drawRect(border)
            drawRect(glow)
            drawPath(picture.land, land)
            drawPath(picture.land, border, style = hairline)
            drawPath(picture.grid, ocean, alpha = 0.16f, style = hairline)
            val alpha = reveal.value
            picture.filled.forEach { (color, path) ->
                drawPath(path, color, alpha = alpha)
                drawPath(path, border, alpha = alpha, style = hairline)
            }
            picture.specks.forEach { (color, at) -> drawCircle(color, 1.6.dp.toPx(), at, alpha = alpha) }
            if (connected) drawPath(picture.route, gold, alpha = 0.85f * alpha, style = route)
            picture.stops.forEachIndexed { index, at ->
                drawCircle(gold, dots * 2.4f, at, alpha = 0.16f * alpha)
                drawCircle(border, dots + 1.5.dp.toPx(), at, alpha = alpha)
                if (connected && index == 0) drawCircle(gold, dots, at, alpha = alpha, style = Stroke(1.75.dp.toPx())) else drawCircle(gold, dots, at, alpha = alpha)
            }
            names.forEach { (text, at) ->
                drawRoundRect(border, at - Offset(5.dp.toPx(), 1.dp.toPx()), Size(text.size.width + 10.dp.toPx(), text.size.height + 2.dp.toPx()), CornerRadius(6.dp.toPx()), alpha = 0.8f * alpha)
                drawText(text, topLeft = at, alpha = alpha)
            }
        }
    })
}

/** Puts each name beside its point and leaves out a name that would cover another one. The list under the map has them all. */
private fun placedLabels(texts: List<TextLayoutResult>, stops: List<Offset>, size: Size, gap: Float): List<Pair<TextLayoutResult, Offset>> {
    val taken = mutableListOf<Rect>()
    return texts.zip(stops).mapNotNull { (text, at) ->
        val width = text.size.width.toFloat()
        val height = text.size.height.toFloat()
        listOf(Offset(at.x + gap, at.y - height / 2), Offset(at.x - gap - width, at.y - height / 2), Offset(at.x - width / 2, at.y - gap - height), Offset(at.x - width / 2, at.y + gap))
            .firstOrNull { spot ->
                val box = Rect(spot, Size(width, height)).inflate(gap / 2)
                box.left >= 0 && box.top >= 0 && box.right <= size.width && box.bottom <= size.height && taken.none(box::overlaps) && stops.none { it != at && box.contains(it) }
            }?.let { spot -> taken += Rect(spot, Size(width, height)).inflate(gap / 2); text to spot }
    }
}

private class AtlasPicture(
    val land: Path,
    val grid: Path,
    val filled: List<Pair<Color, Path>>,
    /** Countries too small to see as an area. */
    val specks: List<Pair<Color, Offset>>,
    val route: Path,
    val stops: List<Offset>,
)

private fun atlasPicture(rings: List<WorldMapRing>, fills: Map<String, Color>, points: List<FounderPointDto>, width: Float, height: Float, close: Boolean): AtlasPicture {
    val stops = unwrapLongitudes(points.map { GeoCoordinate(it.latitude, it.longitude) })
    val baseHeight = width / WorldMapProjection.ASPECT_RATIO
    val view = if (stops.isEmpty()) inhabitedWorld(width, height, baseHeight) else FlightRouteViewport.fitProjected(
        framed(stops, close).map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) }, width, height, maxZoom = 400f)
    fun place(longitude: Double, latitude: Double): Offset {
        val (x, y) = WorldMapProjection.projectUnwrapped(longitude, latitude)
        return Offset(x * width * view.zoom + view.translateX, y * baseHeight * view.zoom + view.translateY)
    }
    val land = Path()
    val filled = linkedMapOf<Color, Path>()
    val largest = hashMapOf<String, Pair<Float, Offset>>()
    // A route across the 180° line continues on a second copy of the land.
    val turns = if (stops.isEmpty()) listOf(0.0) else listOf(-360.0, 0.0, 360.0)
    for (ring in rings) {
        if (!WorldMapData.isVisibleKey(ring.countryKey, includeDisputedOverlays = ring.countryKey in fills)) continue
        val color = fills[ring.countryKey]
        for (turn in turns) {
            if (!visible(ring, turn, width, height, ::place)) continue
            (if (color == null) land else filled.getOrPut(color) { Path() }).addRing(ring, turn, width * view.zoom, ::place)
        }
        if (color != null) {
            val from = place(ring.minLon.toDouble(), ring.maxLat.toDouble())
            val to = place(ring.maxLon.toDouble(), ring.minLat.toDouble())
            val span = max(abs(to.x - from.x), abs(to.y - from.y))
            if (span > (largest[ring.countryKey]?.first ?: -1f)) largest[ring.countryKey] = span to (from + to) / 2f
        }
    }
    val marks = stops.map { place(it.longitude, it.latitude) }
    val route = Path().apply { marks.forEachIndexed { index, at -> if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) } }
    return AtlasPicture(land, grid(stops, 360.0 / view.zoom, ::place), filled.toList(), largest.filterValues { it.first < SPECK }.map { (key, value) -> fills.getValue(key) to value.second }, route, marks)
}

private const val SPECK = 4f

/** The country under a touch in the world view. A country too small to hit directly is found near its dot. */
private fun countryAt(rings: List<WorldMapRing>, fills: Map<String, Color>, at: Offset, width: Float, height: Float): String? {
    val baseHeight = width / WorldMapProjection.ASPECT_RATIO
    val view = inhabitedWorld(width, height, baseHeight)
    fun place(longitude: Double, latitude: Double): Offset {
        val (x, y) = WorldMapProjection.projectUnwrapped(longitude, latitude)
        return Offset(x * width * view.zoom + view.translateX, y * baseHeight * view.zoom + view.translateY)
    }
    val shown = rings.filter { it.countryKey in fills }
    val direct = WorldMapProjection.unproject((at.x - view.translateX) / (width * view.zoom), (at.y - view.translateY) / (baseHeight * view.zoom))
        ?.let { (longitude, latitude) -> WorldMapData.countriesAt(longitude, latitude).firstOrNull { it in fills } }
    if (direct != null) return direct
    return shown.map { it.countryKey to (place((it.minLon + it.maxLon) / 2.0, (it.minLat + it.maxLat) / 2.0) - at).getDistance() }
        .minByOrNull { it.second }?.takeIf { it.second < TOUCH_REACH * width }?.first
}

/** Share of the picture's width around a touch that still counts as the nearest country. */
private const val TOUCH_REACH = 0.03f

/** Width to height of the world without Antarctica. */
internal const val ATLAS_WORLD_RATIO = 2.35f

/** Fills the picture with the land people live on. */
private fun inhabitedWorld(width: Float, height: Float, baseHeight: Float): FlightRouteViewport {
    val (left, top) = WorldMapProjection.project(-170.0, 80.0).let { (_, y) -> WorldMapProjection.project(-170.0, 30.0).first * width to y * baseHeight }
    val right = WorldMapProjection.project(179.0, 0.0).first * width
    val bottom = WorldMapProjection.project(0.0, -56.0).second * baseHeight
    val zoom = minOf(width / (right - left), height / (bottom - top)) * 0.98f
    return FlightRouteViewport(zoom, width / 2 - (left + right) / 2 * zoom, height / 2 - (top + bottom) / 2 * zoom)
}

/** A cover keeps a coast or a border in sight. A [close] map, where names say where it is, gives the route more room. */
private fun framed(stops: List<UnwrappedPoint>, close: Boolean): List<UnwrappedPoint> {
    val latitude = (stops.minOf { it.latitude } + stops.maxOf { it.latitude }) / 2
    val longitude = (stops.minOf { it.longitude } + stops.maxOf { it.longitude }) / 2
    val reach = if (close) 0.15 else 1.6
    return stops + listOf(UnwrappedPoint(latitude - reach, longitude - reach * 1.6), UnwrappedPoint(latitude + reach, longitude + reach * 1.6))
}

/** A faint grid of meridians and parallels around the middle of a framed route. A world view needs none. */
private fun grid(stops: List<UnwrappedPoint>, degreesAcross: Double, place: (Double, Double) -> Offset): Path = Path().apply {
    if (stops.isEmpty() || degreesAcross > 90) return@apply
    val step = GRID_STEPS.firstOrNull { it >= degreesAcross / 8 } ?: GRID_STEPS.last()
    fun nearest(value: Double) = round(value / step) * step
    val latitude = nearest((stops.minOf { it.latitude } + stops.maxOf { it.latitude }) / 2)
    val longitude = nearest((stops.minOf { it.longitude } + stops.maxOf { it.longitude }) / 2)
    fun line(from: Offset, to: Offset) { moveTo(from.x, from.y); lineTo(to.x, to.y) }
    for (index in -GRID_LINES..GRID_LINES) {
        val parallel = latitude + index * step
        if (parallel in -90.0..90.0) line(place(longitude - GRID_LINES * step, parallel), place(longitude + GRID_LINES * step, parallel))
        for (row in -GRID_LINES until GRID_LINES) line(
            place(longitude + index * step, (latitude + row * step).coerceIn(-90.0, 90.0)), place(longitude + index * step, (latitude + (row + 1) * step).coerceIn(-90.0, 90.0)))
    }
}

private val GRID_STEPS = listOf(0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0, 15.0, 30.0)
private const val GRID_LINES = 8

private inline fun visible(ring: WorldMapRing, turn: Double, width: Float, height: Float, place: (Double, Double) -> Offset): Boolean {
    var left = Float.MAX_VALUE; var right = -Float.MAX_VALUE; var top = Float.MAX_VALUE; var bottom = -Float.MAX_VALUE
    // The projection is widest at the equator, so a ring across it also needs that row.
    val rows = if (ring.minLat < 0 && ring.maxLat > 0) floatArrayOf(ring.minLat, 0f, ring.maxLat) else floatArrayOf(ring.minLat, ring.maxLat)
    for (latitude in rows) for (longitude in floatArrayOf(ring.minLon, ring.maxLon)) {
        val at = place(longitude + turn, latitude.toDouble())
        left = minOf(left, at.x); right = maxOf(right, at.x); top = minOf(top, at.y); bottom = maxOf(bottom, at.y)
    }
    return right >= 0f && left <= width && bottom >= 0f && top <= height
}

/** Skips vertices closer than half a pixel: the outlines carry far more detail than a small picture shows. */
private inline fun Path.addRing(ring: WorldMapRing, turn: Double, worldWidth: Float, place: (Double, Double) -> Offset) {
    var last: Offset? = null
    val points = ring.coordinates
    for (index in 0 until points.size - 1 step 2) {
        val at = place(points[index] + turn, points[index + 1].toDouble())
        val previous = last
        when {
            previous == null || abs(at.x - previous.x) > worldWidth * 0.45f -> moveTo(at.x, at.y)
            abs(at.x - previous.x) < 0.5f && abs(at.y - previous.y) < 0.5f -> continue
            else -> lineTo(at.x, at.y)
        }
        last = at
    }
    close()
}

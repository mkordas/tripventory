package io.tripventory.compose.mappamundi

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.compose.explore.map.atlasPaletteFor
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.shared.mappamundi.MappaMeasure
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val HEIGHT = 0.30f
private const val RISE_MILLIS = 900f
private const val STORY_MILLIS = 8_000f
private const val SPIN = 7f
private const val REST_TILT = 18f

/** View direction and zoom of the globe. */
internal class GlobeOrbit {
    var lon by mutableFloatStateOf(10f)
        private set
    var lat by mutableFloatStateOf(REST_TILT)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var size by mutableStateOf(IntSize.Zero)
    val radius get() = minOf(size.width, size.height) * 0.39f * zoom

    fun turn(toLon: Float, toLat: Float) {
        lon = ((toLon + 540f) % 360f + 360f) % 360f - 180f
        lat = toLat.coerceIn(-75f, 75f)
    }

    fun drag(delta: Offset) {
        if (radius > 0f) turn(lon - delta.x / radius * 57.3f, lat + delta.y / radius * 57.3f)
    }

    /** Moves a share of the remaining way, the short way round. */
    fun approach(toLon: Float, toLat: Float, share: Float) {
        val gap = ((toLon - lon + 540f) % 360f + 360f) % 360f - 180f
        turn(lon + gap * share, lat + (toLat - lat) * share)
    }

    fun zoomBy(factor: Float) { zoom = (zoom * factor).coerceIn(1f, 8f) }
    fun reset() { zoom = 1f; lat = REST_TILT }
}

/** Orthographic projection for one frame, in globe radii: x right, y down, z towards the viewer. */
internal class GlobeView(lon: Float, lat: Float) {
    private val front = GlobeVector.of(lat.toDouble(), lon.toDouble())
    private val east = GlobeVector.of(0.0, lon + 90.0)
    private val north = GlobeVector.of(lat + 90.0, lon.toDouble())

    fun x(v: GlobeVector) = (v dot east).toFloat()
    fun y(v: GlobeVector) = -(v dot north).toFloat()
    fun z(v: GlobeVector) = (v dot front).toFloat()

    /** The point on the near side under (x, y), or null beyond the edge. */
    fun pick(x: Float, y: Float): GlobeVector? {
        val square = x * x + y * y
        if (square > 1f) return null
        return east * x.toDouble() + north * -y.toDouble() + front * sqrt(1.0 - square)
    }

    /** Project an original ring into view coordinates, then clip its shorter great-circle edges. */
    fun outline(ring: FloatArray, includeWalls: Boolean = false): GlobeClippedRing? {
        val ex = east.x.toFloat(); val ey = east.y.toFloat(); val ez = east.z.toFloat()
        val nx = north.x.toFloat(); val ny = north.y.toFloat(); val nz = north.z.toFloat()
        val fx = front.x.toFloat(); val fy = front.y.toFloat(); val fz = front.z.toFloat()
        // Most rings are wholly on the back of the globe. Do not allocate or
        // project their x/y coordinates merely to discard them.
        if ((ring.indices step 3).none { ring[it] * fx + ring[it + 1] * fy + ring[it + 2] * fz > 0f }) return null
        val projected = FloatArray(ring.size)
        for (i in ring.indices step 3) {
            projected[i] = ring[i] * ex + ring[i + 1] * ey + ring[i + 2] * ez
            projected[i + 1] = -(ring[i] * nx + ring[i + 1] * ny + ring[i + 2] * nz)
            projected[i + 2] = ring[i] * fx + ring[i + 1] * fy + ring[i + 2] * fz
        }
        return clipGlobeRing(projected, includeWalls)
    }
}

private fun Path.add(points: FloatArray, scale: Float = 1f) {
    moveTo(points[0] * scale, points[1] * scale)
    for (i in 2 until points.size step 2) lineTo(points[i] * scale, points[i + 1] * scale)
    close()
}

/** The complement is an independent nonzero-fill contour, never a connector stroke. */
internal fun Path.addGlobeRing(ring: GlobeClippedRing, scale: Float = 1f) {
    add(ring.roof, scale)
    ring.complement?.let { add(it, scale) }
}

/** The complement corrects fill only. Its full limb must not be painted as a geographic coast. */
internal fun Path.addGlobeRingStroke(ring: GlobeClippedRing, scale: Float = 1f) {
    if (ring.complement == null) {
        add(ring.roof, scale)
    } else {
        for (i in ring.wallEdges.indices step 4) {
            moveTo(ring.wallEdges[i] * scale, ring.wallEdges[i + 1] * scale)
            lineTo(ring.wallEdges[i + 2] * scale, ring.wallEdges[i + 3] * scale)
        }
    }
}

/** One quad per edge from the ground to the top, all wound the same way so that they fill as one solid. */
private fun Path.addWalls(edges: FloatArray, up: Float) {
    for (i in edges.indices step 4) {
        val ax = edges[i]; val ay = edges[i + 1]
        val bx = edges[i + 2]; val by = edges[i + 3]
        val turn = ax * by - bx * ay
        if (turn == 0f) continue
        moveTo(ax, ay)
        if (turn > 0f) { lineTo(bx, by); lineTo(bx * up, by * up); lineTo(ax * up, ay * up) }
        else { lineTo(ax * up, ay * up); lineTo(bx * up, by * up); lineTo(bx, by) }
        close()
    }
}

private class GlobeCountry(val key: String, val rings: List<FloatArray>, val center: GlobeVector, val lon: Float, val lat: Float)

/** Unit vectors of every outline, thinned to what a globe can show. */
private class GlobeLand(world: MappaWorld, visited: Set<String>) {
    val others: List<FloatArray>
    val countries: Map<String, GlobeCountry>

    init {
        fun vectors(ring: FloatArray, detail: Float): FloatArray {
            val out = ArrayList<Float>(ring.size)
            var lastLon = Float.NaN
            var lastLat = Float.NaN
            for (i in ring.indices step 2) {
                if (ring.size > 24 && !lastLon.isNaN() && abs(ring[i] - lastLon) + abs(ring[i + 1] - lastLat) < detail) continue
                lastLon = ring[i]
                lastLat = ring[i + 1]
                val v = GlobeVector.of(lastLat.toDouble(), lastLon.toDouble())
                out += v.x.toFloat(); out += v.y.toFloat(); out += v.z.toFloat()
            }
            return out.toFloatArray()
        }
        val usable = world.rings.filter { it.coordinates.size >= 6 }
        others = usable.filter { it.countryKey !in visited && it.spanDegrees > 0.4f }.map { vectors(it.coordinates, 0.7f) }.filter { it.size >= 9 }
        countries = usable.filter { it.countryKey in visited }.groupBy { it.countryKey }.mapValues { (key, rings) ->
            val main = rings.maxBy { it.spanDegrees }
            val lon = (main.minLon + main.maxLon) / 2
            val lat = (main.minLat + main.maxLat) / 2
            GlobeCountry(key, rings.map { vectors(it.coordinates, 0.3f) }.filter { it.size >= 9 },
                GlobeVector.of(lat.toDouble(), lon.toDouble()), lon, lat)
        }
    }
}

/** When each country rises: by first known year, undated ones last. */
internal class GlobeStory(marks: List<MappaMark>) {
    val order: List<MappaMark> = marks.sortedWith(compareBy({ it.country.mappa?.firstYear ?: Int.MAX_VALUE }, { it.country.key }))
    private val step = if (order.isEmpty()) 0f else (STORY_MILLIS / order.size).coerceIn(40f, 900f)
    private val index = order.withIndex().associate { it.value.country.key to it.index }
    val length = if (order.isEmpty()) 0f else step * (order.size - 1) + RISE_MILLIS

    fun rise(key: String, clock: Float): Float =
        FastOutSlowInEasing.transform(((clock - index.getValue(key) * step) / RISE_MILLIS).coerceIn(0f, 1f))

    fun current(clock: Float): MappaMark? =
        if (clock >= length || order.isEmpty()) null else order[(clock / step).toInt().coerceIn(0, order.lastIndex)]
}

/** The story only depends on the country identity and first known year, not the chosen measure or geometry. */
@Composable
internal fun rememberGlobeStory(marks: List<MappaMark>): GlobeStory {
    val chronology = remember(marks) { marks.associate { it.country.key to it.country.mappa?.firstYear } }
    return remember(chronology) { GlobeStory(marks) }
}

/** Membership/world owns the clock, while corrections only update the story's order. */
@Composable
internal fun rememberGlobeClock(owner: Any, story: GlobeStory, reduced: Boolean): MutableFloatState =
    remember(owner) { mutableFloatStateOf(if (reduced) story.length else 0f) }

/** Visited countries stand above a sunlit Earth; their height is proportional to the chosen measure. */
@Composable
internal fun MappaGlobe(
    world: MappaWorld,
    marks: List<MappaMark>,
    measure: MappaMeasure,
    labels: Map<String, String>,
    values: Map<String, String>,
    showLand: Boolean,
    selected: String?,
    orbit: GlobeOrbit,
    aspect: Float,
    onSelect: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
    val keys = remember(marks) { marks.mapTo(hashSetOf()) { it.country.key } }
    val land = remember(world, keys) { GlobeLand(world, keys) }
    val story = rememberGlobeStory(marks)
    val art = rememberMappaArt(world, marks, values)
    // A correction can reorder the chronology without restarting a paused/completed story.
    // Membership/world changes still start a new clock.
    val clock = rememberGlobeClock(land, story, reduced)
    var playing by remember { mutableStateOf(!reduced) }
    var touched by remember { mutableStateOf(false) }
    val foreground = rememberMotionAppLifecycle()

    // Heights glide from the previous measure instead of replaying the whole story.
    val heights = remember(marks, measure) {
        val top = marks.maxOfOrNull { measure.value(requireNotNull(it.country.mappa)) }?.takeIf { it > 0 }
        marks.associate { it.country.key to if (top == null) 0f else HEIGHT * measure.value(requireNotNull(it.country.mappa)) / top }
    }
    val blend = remember { Animatable(1f) }
    val memory = remember { HeightMemory() }
    remember(heights) { memory.next(heights) }
    LaunchedEffect(heights) {
        if (memory.fresh || reduced) blend.snapTo(1f) else { blend.snapTo(0f); blend.animateTo(1f, tween(600)) }
        memory.fresh = false
    }

    LaunchedEffect(story, reduced, land) {
        if (!reduced) return@LaunchedEffect
        clock.floatValue = story.length
        story.order.maxByOrNull { heights[it.country.key] ?: 0f }?.let { mark ->
            land.countries[mark.country.key]?.let { orbit.turn(it.lon, it.lat * 0.5f) }
        }
    }
    LaunchedEffect(selected, reduced) {
        val goal = land.countries[selected] ?: return@LaunchedEffect
        if (reduced) return@LaunchedEffect orbit.turn(goal.lon, goal.lat - 12f)
        repeat(45) { withFrameNanos { orbit.approach(goal.lon, goal.lat - 12f, 0.12f) } }
    }
    val moving = playing && !reduced && !touched && selected == null && foreground.current.inForeground
    LaunchedEffect(moving, story, land) {
        if (!moving) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val seconds = ((now - last) / 1e9f).coerceIn(0f, 0.1f)
            last = now
            val goal = story.current(clock.floatValue)?.let { land.countries[it.country.key] }
            if (clock.floatValue < story.length) clock.floatValue += seconds * 1000
            if (goal != null) orbit.approach(goal.lon, goal.lat * 0.5f, 1 - exp(-seconds * 2.4f))
            else orbit.approach(orbit.lon + SPIN * seconds, REST_TILT, 1f - exp(-seconds)).also { orbit.turn(orbit.lon + SPIN * seconds, orbit.lat) }
        }
    }

    val theme = MaterialTheme.colorScheme
    val light = remember(theme) { GlobeLight(theme.background) }
    val select by rememberUpdatedState(onSelect)
    val target = with(LocalDensity.current) { 24.dp.roundToPx() }
    fun height(key: String) = memory.at(key, blend.value) * story.rise(key, clock.floatValue)

    Box(Modifier.fillMaxWidth().aspectRatio(aspect).clipToBounds().onSizeChanged { orbit.size = it }.testTag("mappa-canvas")
        .pointerInput(orbit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                touched = true
                do {
                    val event = awaitPointerEvent()
                    orbit.zoomBy(event.calculateZoom())
                    orbit.drag(event.calculatePan())
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                touched = false
            }
        }
        .pointerInput(orbit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    if (event.type != PointerEventType.Scroll || change.scrollDelta.y == 0f) continue
                    orbit.zoomBy(if (change.scrollDelta.y < 0f) 1.2f else 1f / 1.2f)
                    change.consume()
                }
            }
        }
        .pointerInput(land, world, story) {
            detectTapGestures { point ->
                val view = GlobeView(orbit.lon, orbit.lat)
                val at = (point - Offset(orbit.size.width / 2f, orbit.size.height / 2f)) / orbit.radius
                val spot = view.pick(at.x, at.y)?.toCoordinate()
                val inside = spot?.let { p ->
                    world.rings.lastOrNull { it.countryKey in keys && it.coordinates.encloses(p.longitude.toFloat(), p.latitude.toFloat()) }?.countryKey
                }
                // A tall or tiny country is also reachable by its raised top.
                val hit = land.countries.values.filter { view.z(it.center) > 0f }.map {
                    val up = 1f + height(it.key)
                    it.key to (Offset(view.x(it.center), view.y(it.center)) * up - at).getDistance() * orbit.radius
                }.filter { it.second <= target }.minByOrNull { it.second }?.first
                (inside ?: hit)?.let(select)
            }
        }) {
        Canvas(Modifier.matchParentSize()) {
            val view = GlobeView(orbit.lon, orbit.lat)
            val radius = orbit.radius
            withTransform({
                translate(size.width / 2f, size.height / 2f)
                scale(radius, radius, pivot = Offset.Zero)
            }) {
                with(light) { sphere() }
                if (showLand) {
                    val path = Path()
                    val coast = Path()
                    land.others.forEach { ring ->
                        view.outline(ring)?.let {
                            path.addGlobeRing(it)
                            coast.addGlobeRingStroke(it)
                        }
                    }
                    drawPath(path, light.land)
                    drawPath(coast, light.coast, style = Stroke(0.6.dp.toPx() / radius))
                }
            }
            // Far countries first, so nearer ones stand in front.
            val ordered = marks.mapNotNull { land.countries[it.country.key] }.sortedBy { view.z(it.center) }
            for (country in ordered) {
                val ink = art.items.getValue(country.key).ink
                tower(view, country, ink, height(country.key), (heights[country.key] ?: 0f) > 0f,
                    story.rise(country.key, clock.floatValue), radius,
                    if (selected == country.key) theme.onSurface else null)
            }
            withTransform({
                translate(size.width / 2f, size.height / 2f)
                scale(radius, radius, pivot = Offset.Zero)
            }) { with(light) { air() } }
            val taken = mutableListOf<Rect>()
            for (country in ordered.sortedByDescending { if (it.key == selected) 9f else height(it.key) }) {
                if (view.z(country.center) < 0.25f || story.rise(country.key, clock.floatValue) < 0.7f) continue
                val name = art.items.getValue(country.key).smallName
                val up = (1f + height(country.key)) * radius
                val top = Offset(size.width / 2f + view.x(country.center) * up, size.height / 2f + view.y(country.center) * up)
                val box = Rect(top - Offset(name.size.width / 2f, name.size.height / 2f), Size(name.size.width.toFloat(), name.size.height.toFloat()))
                if (taken.any { it.overlaps(box) }) continue
                taken += box.inflate(6.dp.toPx())
                drawText(name, color = theme.onSurface, topLeft = box.topLeft, shadow = Shadow(theme.background, Offset(0f, 1f), 8f))
            }
        }
        val year by remember(story, clock) { derivedStateOf { story.current(clock.floatValue)?.country?.mappa?.firstYear } }
        year?.let {
            Text("$it", Modifier.align(Alignment.TopStart).padding(horizontal = 18.dp, vertical = 4.dp).testTag("mappa-year"),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        }
        // While the globe turns by itself, the list below is the stable way to pick a country.
        if (!moving) land.countries.values.forEach { country ->
            val view = GlobeView(orbit.lon, orbit.lat)
            if (view.z(country.center) <= 0f) return@forEach
            Box(Modifier.offset {
                val up = (1f + height(country.key)) * orbit.radius
                IntOffset((orbit.size.width / 2f + view.x(country.center) * up).roundToInt() - target,
                    (orbit.size.height / 2f + view.y(country.center) * up).roundToInt() - target)
            }.size(48.dp).testTag("mappa-circle-${country.key}").semantics {
                contentDescription = labels.getValue(country.key)
                role = Role.Button
                onClick { select(country.key); true }
            })
        }
        if (!reduced && marks.isNotEmpty()) Row(Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp)) {
            AtlasButton(Icons.Default.Refresh, strings.text("motion.replay"), "mappa-replay") { clock.floatValue = 0f; playing = true }
            AtlasButton(if (playing) TripventoryIcons.Pause else Icons.Default.PlayArrow,
                strings.text(if (playing) "motion.pause" else "motion.play"), "mappa-spin") { playing = !playing }
        }
    }
}

internal class HeightMemory {
    var fresh = true
    private var from = emptyMap<String, Float>()
    private var to = emptyMap<String, Float>()

    fun next(heights: Map<String, Float>) { from = to; to = heights }
    fun at(key: String, t: Float): Float {
        val end = to[key] ?: 0f
        return if (fresh) end else (from[key] ?: end).let { it + (end - it) * t }
    }
}

/** A solid block: the outline on the ground, walls straight up from the centre of the Earth, and a lit roof. */
private fun DrawScope.tower(
    view: GlobeView, country: GlobeCountry, ink: MappaInk, height: Float, targetPositive: Boolean,
    rise: Float, radius: Float, outline: Color?,
) {
    if (rise <= 0f) return
    val outlines = country.rings.mapNotNull { view.outline(it, includeWalls = true) }
    val x = view.x(country.center)
    val y = view.y(country.center)
    val z = view.z(country.center)
    // Sun from the upper left, in front of the globe.
    val sun = (0.45f - 0.38f * x - 0.42f * y + 0.35f * z).coerceIn(0.25f, 1f)
    val up = 1f + height
    val side = lerp(ink.side, Color.Black, 0.45f - 0.3f * sun)
    val top = lerp(ink.side, ink.color, sun)
    // Microstates get a pin of their own, since their outline is below a pixel.
    val pin = z > 0f && country.rings.sumOf { it.size } < 3 * 24
    withTransform({
        translate(size.width / 2f, size.height / 2f)
        scale(radius, radius, pivot = Offset.Zero)
    }) {
        val dot = 3.dp.toPx() / radius
        if (height * radius > 1f) {
            val walls = Path()
            outlines.forEach { walls.addWalls(it.wallEdges, up) }
            drawPath(walls, side, alpha = rise)
            if (pin) drawLine(side, Offset(x, y), Offset(x, y) * up, dot * 2, StrokeCap.Round, alpha = rise)
        }
        val roof = Path()
        outlines.forEach { roof.addGlobeRing(it, up) }
        val coast = if (outlines.none { it.complement != null }) roof else Path().apply {
            outlines.forEach { addGlobeRingStroke(it, up) }
        }
        drawGlobeRoof(
            roof, top, outline ?: ink.edge, height, targetPositive, rise,
            if (outline != null) 1f else 0.35f + 0.55f * sun,
            (if (outline != null) 2.dp else 0.9.dp).toPx() / radius,
            if (pin) Offset(x, y) * up else null, dot, coast,
        )
    }
}

/** Only a genuinely zero target at its settled zero height is a hollow footprint/pin.
 * An incoming positive measure can fill its flat footprint before extrusion starts;
 * an outgoing positive height stays filled until its existing blend reaches zero.
 */
internal fun DrawScope.drawGlobeRoof(
    roof: Path, top: Color, edge: Color, height: Float, targetPositive: Boolean, rise: Float, edgeAlpha: Float,
    strokeWidth: Float, pinCenter: Offset? = null, pinRadius: Float = 0f, edgePath: Path = roof,
) {
    val stroke = Stroke(strokeWidth)
    if (targetPositive || height > 0f) {
        drawPath(roof, top, alpha = rise)
        if (pinCenter != null) drawCircle(top, pinRadius, pinCenter, alpha = rise)
    } else if (pinCenter != null) {
        drawCircle(edge, pinRadius, pinCenter, alpha = edgeAlpha, style = stroke)
    }
    drawPath(edgePath, edge, alpha = edgeAlpha, style = stroke)
}

/** Sea, sunlight and atmosphere in globe radii. */
private class GlobeLight(background: Color) {
    private val palette = atlasPaletteFor(darkTheme = true)
    private val sky = palette.graticule.copy(alpha = 1f)
    val land = lerp(palette.unvisitedLand, palette.oceanTop, 0.15f)
    val coast = palette.border.copy(alpha = 0.6f)
    private val glow = Brush.radialGradient(
        0f to sky.copy(alpha = 0.5f), 0.80f to sky.copy(alpha = 0.40f), 0.85f to sky.copy(alpha = 0.15f), 0.91f to sky.copy(alpha = 0.04f), 0.96f to Color.Transparent,
        center = Offset(-0.03f, -0.04f), radius = 1.25f
    )
    private val sea = Brush.radialGradient(
        0f to lerp(palette.oceanTop, sky, 0.42f), 0.45f to lerp(palette.oceanTop, sky, 0.14f), 1f to palette.oceanBottom,
        center = Offset(-0.42f, -0.48f), radius = 1.55f
    )
    private val night = Brush.radialGradient(
        0f to Color.Transparent, 0.62f to Color.Transparent, 1f to background.copy(alpha = 0.55f),
        center = Offset(-0.42f, -0.48f), radius = 1.66f
    )
    private val rim = Brush.radialGradient(
        0f to Color.Transparent, 0.90f to Color.Transparent, 1f to sky.copy(alpha = 0.26f), center = Offset.Zero, radius = 1f
    )

    fun DrawScope.sphere() {
        drawCircle(glow, 1.22f, Offset.Zero)
        drawCircle(sea, 1f, Offset.Zero)
    }

    fun DrawScope.air() {
        drawCircle(night, 1f, Offset.Zero)
        drawCircle(rim, 1f, Offset.Zero)
    }
}

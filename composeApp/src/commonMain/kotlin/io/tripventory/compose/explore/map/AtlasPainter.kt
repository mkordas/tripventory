package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.flight.journey.buildUnitAircraftPath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Inks of the drawn layers, a night version of the app colours: the sea lies below `background`, lines and quiet names are greys of
 * `outline`, names are near `onSurface`. The green, amber and gold of the app are left to what belongs to the traveller. The painted
 * relief has its own colours in `scripts/atlas/build-relief.py`.
 */
internal object AtlasInk {
    val sea = Color(0xFF071321)
    val coast = Color(0x94839FB3)
    val lake = Color(0xFF0F2A40)
    val water = Color(0xFF39788C)
    val ice = Color(0x1ECFE2F5)
    val reef = Color(0xFF26676B)
    val town = Color(0x1FE9B878)
    val road = Color(0xFF6F6B6C)
    val roadEdge = Color(0x660A1119)
    val rail = Color(0x4077899C)
    val border = Color(0xD07F8FA9)
    val borderHalo = Color(0x52060D18)
    val region = Color(0x8C465A70)
    val calm = Color(0xFF142130)
    val grid = Color(0x0CA9C4DE)
    val visited = Color(0x3334D399)
    val visitedLine = Color(0x8034D399)
    val text = Color(0xFFEDF3F7)
    val minorText = Color(0xFFAFBFCE)
    val halo = Color(0xE6081320)
    val seaText = Color(0xFF7995AA)
    val landText = Color(0xFF9AA6B2)
    val capital = Color(0xFFFFE1AB)
    val airport = Color(0xFF8FA6BC)
    val runway = Color(0xFFCBD6E2)
    val runwayEdge = Color(0xD9081320)
}

/** Water as it looks from a boat: clear blue, lowland green, alpine emerald, rock flour, silt, loess, blackwater, salt. */
internal val WaterTone.ink: Color
    get() = when (this) {
        WaterTone.BLUE -> Color(0xFF4C8FBA)
        WaterTone.GREEN -> Color(0xFF5E9C86)
        WaterTone.EMERALD -> Color(0xFF2FB39A)
        WaterTone.MILKY -> Color(0xFF7FB3B5)
        WaterTone.SILT -> Color(0xFFA98D60)
        WaterTone.OCHRE -> Color(0xFFB4794F)
        WaterTone.TEA -> Color(0xFF9A5E42)
        WaterTone.ROSE -> Color(0xFFB9747E)
    }

/** The same water at night, as the map draws it: calm enough to lie behind the names. Strong tones keep more of themselves. */
internal val WaterTone.calm: Color
    get() = when (this) {
        WaterTone.BLUE, WaterTone.GREEN -> lerp(AtlasInk.water, ink, 0.3f)
        else -> lerp(AtlasInk.water, ink, 0.72f)
    }

/** A visited water keeps its colour and only catches more light. */
internal val WaterTone.lit: Color get() = lerp(ink, Color(0xFFF6F8F4), 0.38f)

/** Where the world lies on the screen in this frame. Places are kept in Double until the last step, so high zooms do not shake. */
internal class AtlasFrame(val world: Double, val zoom: Double, val left: Double, val top: Double, val width: Float, val height: Float) {
    constructor(camera: MapCameraState, width: Float = camera.viewportSize.width.toFloat(), height: Float = camera.viewportSize.height.toFloat()) : this(
        camera.worldSizePx, camera.zoom,
        MapCameraState.lonToMercatorX(camera.center.lon) * camera.worldSizePx - width / 2.0,
        MapCameraState.latToMercatorY(camera.center.lat) * camera.worldSizePx - height / 2.0, width, height,
    )

    /** Metres on the ground under one dp in the middle of the view. */
    fun metresPerDp(density: Float): Double = EQUATOR_M * cos(MapCameraState.mercatorYToLat(((top + height / 2) / world).coerceIn(0.0, 1.0)) * PI / 180) * density / world

    fun x(unit: Double, copy: Int): Float = ((unit + copy) * world - left).toFloat()
    fun y(unit: Double): Float = (unit * world - top).toFloat()
    fun side(key: AtlasKey): Float = (world / key.kind.grid).toFloat()
    fun origin(key: AtlasKey, copy: Int) = Offset(x(key.column.toDouble() / key.kind.grid, copy), y(key.row.toDouble() / key.kind.grid))
    fun tiles(kind: AtlasKind): List<Pair<AtlasKey, Int>> = visibleAtlasTiles(world, left, top, kind, width, height)

    /** Copies of the world in this frame, 0 for the one with longitudes from -180 to 180. */
    fun copies(): List<Int> = (floor(left / world).toInt()..floor((left + width) / world).toInt()).toList()
}

/** Draws the tile, or the matching part of a coarser one that is already there. Edges fall on whole pixels, so tiles leave no seams. */
private fun DrawScope.drawPicture(frame: AtlasFrame, store: AtlasTiles, key: AtlasKey, copy: Int, blend: BlendMode, standIns: List<AtlasKind>) {
    if (store.absent(key) && key.kind == AtlasKind.LAND) return
    var image: ImageBitmap? = store.picture(key)
    var part = Rect(0f, 0f, 1f, 1f)
    if (image == null) for (kind in standIns) {
        if (kind.grid > key.kind.grid) continue
        val span = key.kind.grid / kind.grid
        val parent = store.picture(AtlasKey(kind, key.column / span, key.row / span)) ?: continue
        image = parent
        val step = 1f / span
        part = Rect(Offset(key.column % span * step, key.row % span * step), Size(step, step))
        break
    }
    val picture = image ?: return
    val from = frame.origin(key, copy)
    val side = frame.side(key)
    val l = from.x.roundToInt()
    val t = from.y.roundToInt()
    drawImage(
        image = picture,
        srcOffset = IntOffset((part.left * picture.width).roundToInt(), (part.top * picture.height).roundToInt()),
        srcSize = IntSize((part.width * picture.width).roundToInt().coerceAtLeast(1), (part.height * picture.height).roundToInt().coerceAtLeast(1)),
        dstOffset = IntOffset(l, t),
        dstSize = IntSize((from.x + side).roundToInt() - l, (from.y + side).roundToInt() - t),
        blendMode = blend, filterQuality = FilterQuality.Low,
    )
}

/** One tile on the screen. [unit] is a screen pixel in the steps of the tile, [seen] the part of it in view. */
private class TileView(val unit: Float, private val seen: Rect, density: Float) {
    val detail = atlasDetail(unit * density)

    inline fun paths(parts: List<AtlasPart>, draw: (Path) -> Unit) {
        for (part in parts) if (sees(part)) draw(part.path(detail))
    }

    // A line along the edge has a box without an area, which Rect.overlaps would miss.
    fun sees(part: AtlasPart) = part.box.let { it.left <= seen.right && it.right >= seen.left && it.top <= seen.bottom && it.bottom >= seen.top }
}

/** The part of a drawing in view when it lies at [from] and is enlarged by [scale], with room for the widest line. */
private fun DrawScope.seen(from: Offset, scale: Float): Rect {
    val room = 12.dp.toPx()
    return Rect((-room - from.x) / scale, (-room - from.y) / scale, (size.width + room - from.x) / scale, (size.height + room - from.y) / scale)
}

/** Runs [draw] in the steps of one tile. */
private inline fun DrawScope.inTile(frame: AtlasFrame, key: AtlasKey, copy: Int, cut: Boolean, crossinline draw: DrawScope.(TileView) -> Unit) {
    val from = frame.origin(key, copy)
    val side = frame.side(key)
    val scale = side / ATLAS_TILE_EXTENT
    val view = TileView(1f / scale, seen(from, scale), density)
    val body: DrawScope.() -> Unit = {
        withTransform({
            translate(from.x, from.y)
            scale(scale, scale, pivot = Offset.Zero)
        }) { draw(view) }
    }
    // Cut on whole pixels, as the pictures are, or both neighbours would leave half a pixel and a seam.
    if (cut) clipRect(round(from.x), round(from.y), round(from.x + side), round(from.y + side), block = body) else body()
}

/** Coasts and borders have tens of thousands of corners. Rounding each is slow and cannot be seen on a fine line, only on a [wide] one. */
private fun pen(width: Float, wide: Boolean = false) =
    if (wide) Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round) else Stroke(width, cap = StrokeCap.Butt, join = StrokeJoin.Bevel)

internal fun DrawScope.drawAtlasGround(frame: AtlasFrame, store: AtlasTiles, plan: AtlasPlan, tint: DrawScope.() -> Unit) {
    drawRect(AtlasInk.sea)
    val worlds = AtlasKind.entries.filter { it.picture && it != AtlasKind.SEA && it != AtlasKind.LAND }.reversed()
    val coasts = if (plan.near) frame.tiles(AtlasKind.LINES_NEAR) else emptyList()
    // Until every coast in view is read, the whole-world picture stands in, so nothing is ever half drawn.
    if (!plan.near || coasts.any { (key, _) -> store.lines(key) == null && !store.absent(key) }) {
        val kind = if (plan.near) AtlasKind.WORLD_8 else plan.world
        for ((key, copy) in frame.tiles(kind)) drawPicture(frame, store, key, copy, BlendMode.SrcOver, worlds)
        tint()
        return
    }
    for ((key, copy) in frame.tiles(AtlasKind.SEA)) {
        drawPicture(frame, store, key, copy, BlendMode.SrcOver, worlds)
    }
    val px = density
    // Everything drawn with SrcAtop stays on the land: the relief, the visited countries, towns and ice end exactly at the coast.
    val townAlpha = ((frame.zoom - 5.6) / 2.4).coerceIn(0.0, 1.0).toFloat()
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(Offset.Zero, size), Paint())
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = false) { view -> view.paths(shape.fill) { drawPath(it, AtlasInk.landText) } }
    }
    for ((key, copy) in frame.tiles(AtlasKind.LAND)) drawPicture(frame, store, key, copy, BlendMode.SrcAtop, worlds)
    // Close by, a picture of two kilometres a pixel would be fog. It sinks into graphite and leaves the stage to the lines.
    val calm = ((frame.zoom - 6.8) / 2.4).coerceIn(0.0, 0.86).toFloat()
    if (calm > 0f) drawRect(AtlasInk.calm, alpha = calm, blendMode = BlendMode.SrcAtop)
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) when (shape.layer) {
        AtlasLayer.ICE -> inTile(frame, key, copy, cut = true) { view -> view.paths(shape.fill) { drawPath(it, AtlasInk.ice, blendMode = BlendMode.SrcAtop) } }
        // From afar the painted lights say it all; close by they blur, and the built-up area takes over.
        AtlasLayer.TOWN -> if (townAlpha > 0f) inTile(frame, key, copy, cut = true) { view ->
            view.paths(shape.fill) { drawPath(it, AtlasInk.town, townAlpha, blendMode = BlendMode.SrcAtop) }
        }
        else -> Unit
    }
    tint()
    canvas.restore()
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = true) { view ->
            view.paths(shape.line) { drawPath(it, AtlasInk.coast, style = pen(0.6f * px * view.unit)) }
        }
    }
}

private const val EQUATOR_M = 40_075_016.7

/**
 * Strength of a river, 0 to 1. The smaller the river, the closer one must look, and it comes up over most of a zoom step instead of
 * popping in. This is only about attention: [riverWidth] says how wide a river is.
 */
internal fun riverPresence(rank: Int, zoom: Double): Float {
    val appears = 1.5 + rank / 1.6
    val grown = ((zoom - appears) / 0.9).coerceIn(0.0, 1.0)
    return (grown * (if (rank <= 3) 0.95 else 0.8)).toFloat()
}

/**
 * Width of a river on the screen, in dp. Close by it is the true one. From afar a true river would be thinner than a hair, so a
 * symbol takes over that still grows with the river: a power of the width, as in the law the width itself comes from.
 */
internal fun riverWidth(widthM: Float, zoom: Double, metresPerDp: Double): Float {
    val symbol = (0.24 + 0.08 * zoom) * (widthM / 30.0).pow(0.38)
    return hypot(widthM / metresPerDp, symbol).coerceAtLeast(0.35).toFloat()
}

internal fun showsLake(rank: Int, zoom: Double): Boolean = rank <= (zoom - 0.6) * 1.5
internal fun showsRoad(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 5.2; 1 -> 6.4; else -> 7.4 }

internal fun DrawScope.drawAtlasLines(frame: AtlasFrame, store: AtlasTiles, kind: AtlasKind) {
    val zoom = frame.zoom
    val px = density
    val tiles = frame.tiles(kind).mapNotNull { (key, copy) -> store.lines(key)?.let { Triple(key, copy, it) } }
    val near = kind == AtlasKind.LINES_NEAR
    fun pass(layer: AtlasLayer, draw: DrawScope.(AtlasShape, TileView, Float) -> Unit) {
        for ((key, copy, shapes) in tiles) if (shapes.any { it.layer == layer }) inTile(frame, key, copy, cut = true) { view ->
            for (shape in shapes) if (shape.layer == layer) draw(shape, view, px * view.unit)
        }
    }
    val growth = (0.5 + zoom / 9.0).toFloat().coerceAtMost(1.9f)
    if (near) pass(AtlasLayer.REEF) { shape, view, dp -> view.paths(shape.line) { drawPath(it, AtlasInk.reef, style = pen(0.8f * dp)) } }
    val metres = frame.metresPerDp(density)
    pass(AtlasLayer.RIVER) { shape, view, dp ->
        val presence = riverPresence(shape.rank, zoom)
        if (presence > 0f) {
            val width = riverWidth(shape.widthM, zoom, metres)
            view.paths(shape.line) { drawPath(it, shape.tone.calm, presence, pen(width * dp, wide = width > 2f)) }
        }
    }
    val regions = ((zoom - 5.3) / 0.8).coerceIn(0.0, 1.0).toFloat()
    if (regions > 0f) pass(AtlasLayer.REGION) { shape, view, dp -> view.paths(shape.line) { drawPath(it, AtlasInk.region, regions, style = pen(0.7f * dp)) } }
    pass(AtlasLayer.LAKE) { shape, view, dp ->
        if (showsLake(shape.rank, zoom)) {
            // Far away the lakes are already in the picture; there only the shore line is added.
            if (near) view.paths(shape.fill) { drawPath(it, lerp(AtlasInk.lake, shape.tone.ink, 0.22f)) }
            view.paths(shape.line) { drawPath(it, shape.tone.calm, alpha = if (near) 0.75f else 0.35f, style = pen(0.5f * dp)) }
        }
    }
    if (near && zoom >= 7.0) pass(AtlasLayer.RAIL) { shape, view, dp -> view.paths(shape.line) { drawPath(it, AtlasInk.rail, style = pen(0.7f * dp)) } }
    if (near) {
        val roadAlpha = ((zoom - 4.2) / 3.2).coerceIn(0.35, 0.9).toFloat()
        if (zoom >= 7.0) pass(AtlasLayer.ROAD) { shape, view, dp -> if (showsRoad(shape.rank, zoom)) view.paths(shape.line) { drawPath(it, AtlasInk.roadEdge, style = pen((1.8f - 0.4f * shape.rank) * growth * dp)) } }
        pass(AtlasLayer.ROAD) { shape, view, dp -> if (showsRoad(shape.rank, zoom)) view.paths(shape.line) { drawPath(it, AtlasInk.road, roadAlpha, pen((0.95f - 0.24f * shape.rank) * growth * dp)) } }
    }
    pass(AtlasLayer.BORDER) { shape, view, dp ->
        // A line that is not agreed upon is fainter, never missing and never equal to an agreed border.
        val weight = if (shape.rank == 0) 1f else 0.45f
        if (zoom >= 6.0) view.paths(shape.line) { drawPath(it, AtlasInk.borderHalo, weight, pen(2.8f * dp)) }
        view.paths(shape.line) { drawPath(it, AtlasInk.border, weight, pen((if (near) 1f else 0.65f) * dp)) }
    }
}

/** Dp added to the width, and the strength there. */
private val GLOW = listOf(5f to 0.10f, 2.4f to 0.24f)

/** Dark seam around a visited course, in dp, that sets it apart from a bare GPS line and keeps crossing routes readable. */
private const val SEAM = 1.5f

/** Lights up the rivers and lakes the traveller has visited, along their whole course. */
internal fun DrawScope.drawVisitedWaters(frame: AtlasFrame, waters: List<AtlasWater>, visited: Set<String>, copies: List<Int>) {
    if (visited.isEmpty()) return
    val lit = waters.filter { water -> water.ids.any { it in visited } }
    if (lit.isEmpty()) return
    val scale = (frame.world / ATLAS_WATER_UNITS).toFloat()
    val unit = density / scale
    val metres = frame.metresPerDp(density)
    val shore = (0.7 + frame.zoom * 0.16).toFloat().coerceAtMost(2f)
    for (copy in copies) withTransform({
        translate(frame.x(0.0, copy), frame.y(0.0))
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        val view = TileView(1f / scale, seen(Offset(frame.x(0.0, copy), frame.y(0.0)), scale), density)
        for (water in lit) {
            val reaches = water.reaches.filter { view.sees(it.part) }.map { it to it.part.path(view.detail) }
            val body = water.tone.ink
            val light = water.tone.lit
            // All light first: the brighter course on top hides the joints between the widths.
            fun width(reach: AtlasReach) = if (water.lake) shore else riverWidth(reach.widthM, frame.zoom, metres) * 1.1f + 0.4f
            for ((reach, path) in reaches) {
                if (water.lake) drawPath(path, body, 0.35f)
                for ((spread, alpha) in GLOW) drawPath(path, body, alpha, Stroke((width(reach) + spread) * unit, join = StrokeJoin.Round))
            }
            for ((reach, path) in reaches) drawPath(path, AtlasInk.halo, 0.55f, pen((width(reach) + SEAM) * unit, wide = true))
            // A band of the water's own colour with a fine bright thread in it: neither a bare GPS line nor a dashed or golden flight.
            for ((reach, path) in reaches) drawPath(path, body, style = pen(width(reach) * unit, wide = true))
            for ((reach, path) in reaches) drawPath(path, light, style = pen(width(reach) * 0.42f * unit, wide = true))
            for ((x, y) in water.points) {
                for ((spread, alpha) in GLOW) drawCircle(body, (3f + spread) * unit, Offset(x, y), alpha)
                drawCircle(light, 3f * unit, Offset(x, y))
            }
        }
    }
}

/** Least weight (eight times the binary logarithm of the population) of a city that is named at this zoom. */
internal fun cityWeightAt(zoom: Double): Int = (186 - (zoom - 3.0) * 13).roundToInt()

internal fun showsCity(city: AtlasCity, zoom: Double): Boolean =
    city.weight >= cityWeightAt(zoom) || city.capital && zoom >= 3.4 && city.weight >= cityWeightAt(zoom) - 30

/** Close enough for a runway to have a direction. From here it stands for its airport. */
private const val RUNWAYS_FROM = 9.0

internal fun showsAirport(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 6.2; 1 -> 7.4; 2 -> 8.8; else -> 9.8 }

/** Places names one after another and never over each other. */
internal class AtlasLettering(private val measurer: TextMeasurer, private val font: FontFamily?, private val size: Size, taken: List<Rect>) {
    private val taken = taken.toMutableList()

    fun free(rect: Rect): Boolean = rect.left >= 0f && rect.top >= 0f && rect.right <= size.width && rect.bottom <= size.height && taken.none { it.overlaps(rect) }
    fun take(rect: Rect) { taken += rect }

    fun DrawScope.write(text: String, style: TextStyle, color: Color, place: (Size) -> List<Offset>, pad: Float = 2.dp.toPx()): Boolean {
        val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
        val box = Size(layout.size.width.toFloat(), layout.size.height.toFloat())
        val at = place(box).firstOrNull { free(Rect(it, box).inflate(pad)) } ?: return false
        drawText(layout, AtlasInk.halo, at, drawStyle = Stroke(1.9.dp.toPx(), join = StrokeJoin.Round), alpha = 0.8f)
        drawText(layout, color, at)
        take(Rect(at, box).inflate(pad))
        return true
    }

    private val said = HashSet<String>()

    /** Names of seas, or of ranges, deserts and islands. Each name once: a second North Atlantic or a second half of a range adds nothing. */
    fun DrawScope.names(frame: AtlasFrame, labels: List<AtlasLabel>, language: String, copies: List<Int>, water: Boolean) {
        val dp = density
        var written = 0
        for (label in labels) if ((label.kind <= 1) == water) {
            if (written >= 26) break
            val wide = (label.size * frame.world / dp).toFloat()
            // A name belongs to a view that shows a good part of the place, not to a corner of it.
            if (wide < (if (label.kind == 4) 46f else 74f) || wide > (if (label.kind == 0) 2600f else 1100f)) continue
            if (label.rank > frame.zoom * 1.25) continue
            val name = label.name.of(language)
            if (name in said) continue
            val style = TextStyle(
                fontFamily = font,
                fontSize = (if (label.kind == 0) 15 else if (wide > 260f) 13 else 11).sp,
                fontStyle = if (water) FontStyle.Italic else FontStyle.Normal, fontWeight = FontWeight.Medium,
                letterSpacing = (if (label.kind == 0) 2.2 else if (wide > 260f) 1.3 else 0.5).sp,
            )
            for (copy in copies) {
                val x = frame.x(label.x.toDouble(), copy)
                val y = frame.y(label.y.toDouble())
                if (x < 0f || y < 0f || x > size.width || y > size.height) continue
                if (write(name, style, if (water) AtlasInk.seaText else AtlasInk.landText, { listOf(Offset(x - it.width / 2, y - it.height / 2)) }, 5.dp.toPx())) {
                    written++
                    said += name
                    break
                }
            }
        }
    }

    fun DrawScope.places(frame: AtlasFrame, store: AtlasStore, language: String) {
        val zoom = frame.zoom
        val tiles = frame.tiles(AtlasKind.POINTS).mapNotNull { (key, copy) -> store.points(key)?.let { Triple(key, copy, it) } }
        fun spot(key: AtlasKey, copy: Int, x: Float, y: Float): Offset {
            val from = frame.origin(key, copy)
            val scale = frame.side(key) / ATLAS_TILE_EXTENT
            return Offset(from.x + x * scale, from.y + y * scale)
        }
        fun inside(p: Offset, margin: Float = 0f) = p.x in -margin..size.width + margin && p.y in -margin..size.height + margin
        if (zoom >= RUNWAYS_FROM) for ((key, copy, points) in tiles) for (strip in points.runways) {
            val a = spot(key, copy, strip.x, strip.y)
            val b = spot(key, copy, strip.endX, strip.endY)
            if (!inside(a, 200f) && !inside(b, 200f)) continue
            val metre = frame.world / 40_075_017.0 / kotlin.math.cos(MapCameraState.mercatorYToLat((key.row + strip.y / ATLAS_TILE_EXTENT.toDouble()) / 16) * kotlin.math.PI / 180)
            val width = (strip.widthM * metre).toFloat().coerceAtLeast(1.3.dp.toPx())
            drawLine(AtlasInk.runwayEdge, a, b, width + 2.dp.toPx(), StrokeCap.Square)
            drawLine(AtlasInk.runway, a, b, width, StrokeCap.Butt)
        }
        val halo = 1.1.dp.toPx()
        // Capitals come first in every tile, then the rest by weight; over several tiles the order is restored here.
        val cities = tiles.flatMap { (key, copy, points) ->
            points.cities.asSequence().dropWhile { it.capital && !showsCity(it, zoom) }.takeWhile { it.capital || it.weight >= cityWeightAt(zoom) }
                .filter { showsCity(it, zoom) }.map { it to spot(key, copy, it.x, it.y) }.filter { inside(it.second) }.toList()
        }.sortedWith(compareByDescending<Pair<AtlasCity, Offset>> { it.first.capital }.thenByDescending { it.first.weight })
        var written = 0
        fun cities(cities: List<Pair<AtlasCity, Offset>>) {
            for ((city, at) in cities) {
                if (written >= 48) return
                val dot = (if (city.capital) 3.3f else if (city.weight > 150) 2.1f else 1.6f).dp.toPx()
                val mark = Rect(at, dot + halo)
                if (!free(mark)) continue
                val style = TextStyle(
                fontFamily = font,
                    fontSize = (if (city.capital) 13.0 else (9.5 + (city.weight - 88) / 30.0).coerceIn(10.0, 12.5)).sp,
                    fontWeight = if (city.capital) FontWeight.SemiBold else if (city.weight > 132) FontWeight.Medium else FontWeight.Normal,
                )
                val gap = dot + 3.dp.toPx()
                val fits = write(city.name.of(language), style, if (city.capital || city.weight > 132) AtlasInk.text else AtlasInk.minorText, { box ->
                    listOf(
                        Offset(at.x + gap, at.y - box.height / 2), Offset(at.x - gap - box.width, at.y - box.height / 2),
                        Offset(at.x - box.width / 2, at.y - gap - box.height), Offset(at.x - box.width / 2, at.y + gap),
                    )
                })
                if (!fits) continue
                written++
                take(mark)
                drawCircle(AtlasInk.halo, dot + halo, at)
                if (city.capital) {
                    drawCircle(AtlasInk.capital, dot - 0.6.dp.toPx(), at, style = Stroke(1.2.dp.toPx()))
                    drawCircle(AtlasInk.capital, dot * 0.34f, at)
                } else drawCircle(if (city.weight > 132) AtlasInk.text else AtlasInk.minorText, dot, at)
            }
        }
        fun airports(ranks: IntRange) {
            for ((key, copy, points) in tiles) for (airport in points.airports) {
                if (airport.rank !in ranks || !showsAirport(airport.rank, zoom)) continue
                val at = spot(key, copy, airport.x, airport.y)
                if (!inside(at)) continue
                val r = (if (airport.rank == 0) 4.4f else if (airport.rank == 1) 3.8f else 1.3f).dp.toPx()
                if (!free(Rect(at, r))) continue
                take(Rect(at, r))
                // Close by, the drawn runways say more than a sign on top of them.
                if (zoom < RUNWAYS_FROM) {
                    if (airport.rank <= 1) drawPlane(at, r) else drawCircle(AtlasInk.airport, r, at)
                }
                if (airport.code.isNotEmpty() && zoom >= 7.4) {
                    write(airport.code, TextStyle(fontFamily = font, fontSize = 9.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp), AtlasInk.airport, { box ->
                        listOf(
                            Offset(at.x + r + 3.dp.toPx(), at.y - box.height / 2), Offset(at.x - box.width / 2, at.y + r + 1.dp.toPx()),
                            Offset(at.x - r - 3.dp.toPx() - box.width, at.y - box.height / 2), Offset(at.x - box.width / 2, at.y - r - 1.dp.toPx() - box.height),
                        )
                    })
                }
            }
        }
        // An airport with flights matters more than a suburb, a big city more than an airport.
        val (major, minor) = cities.partition { it.first.capital || it.first.weight >= minOf(132, cityWeightAt(zoom) + 10) }
        cities(major)
        airports(0..1)
        cities(minor)
        airports(2..3)
        for ((key, copy, points) in tiles) for (peak in points.peaks) {
            if (zoom < 5.0 + peak.rank * 0.35) continue
            val at = spot(key, copy, peak.x, peak.y)
            val r = 3.4.dp.toPx()
            if (!inside(at) || !free(Rect(at, r))) continue
            val fits = write("${peak.name.of(language)} ${peak.elevationM} m", TextStyle(fontFamily = font, fontSize = 10.sp, fontWeight = FontWeight.Medium), AtlasInk.landText, { box ->
                listOf(Offset(at.x + r + 3.dp.toPx(), at.y - box.height / 2), Offset(at.x - box.width / 2, at.y + r + 1.dp.toPx()))
            })
            if (!fits) continue
            take(Rect(at, r))
            drawPath(Path().apply { moveTo(at.x, at.y - r); lineTo(at.x + r, at.y + r * 0.8f); lineTo(at.x - r, at.y + r * 0.8f); close() }, AtlasInk.landText)
        }
    }
}

/** The aircraft of the flight map, small and quiet, heading north-east. */
private val plane by lazy { buildUnitAircraftPath() }

private fun DrawScope.drawPlane(at: Offset, r: Float) = withTransform({
    translate(at.x, at.y)
    rotate(45f, Offset.Zero)
    scale(r, r, Offset.Zero)
}) {
    drawPath(plane, AtlasInk.halo, 0.8f, Stroke(1.6.dp.toPx() / r, join = StrokeJoin.Round))
    drawPath(plane, AtlasInk.airport)
}

/** Fine meridians and parallels over the sea and a darker rim give the far view its depth. */
internal fun DrawScope.drawAtlasGrid(frame: AtlasFrame, copies: List<Int>) {
    val fade = ((4.6 - frame.zoom) / 1.4).coerceIn(0.0, 1.0).toFloat()
    if (fade == 0f) return
    val width = 0.7.dp.toPx()
    for (lat in -75..75 step 15) {
        val y = frame.y(MapCameraState.latToMercatorY(lat.toDouble()))
        if (y in -width..size.height + width) drawLine(AtlasInk.grid, Offset(0f, y), Offset(size.width, y), width, alpha = if (lat == 0) 1f else fade)
    }
    for (copy in copies) for (lon in -180 until 180 step 15) {
        val x = frame.x(MapCameraState.lonToMercatorX(lon.toDouble()), copy)
        if (x in -width..size.width + width) drawLine(AtlasInk.grid, Offset(x, 0f), Offset(x, size.height), width, alpha = fade)
    }
}

internal fun DrawScope.drawAtlasRim() = drawRect(
    Brush.radialGradient(0.62f to Color.Transparent, 1f to Color(0x66020710), center = center, radius = size.maxDimension * 0.72f),
)

/** The flat colour of visited countries covers the relief from afar and gives way to it close by. */
internal fun visitedTintAlpha(zoom: Double): Float = (1.0 - (zoom - 5.0) / 3.5).coerceIn(0.12, 1.0).pow(1.2).toFloat()

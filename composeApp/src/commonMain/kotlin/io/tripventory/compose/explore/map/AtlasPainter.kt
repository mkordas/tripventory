package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.CornerRadius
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/** Inks of the drawn layers, made for the one dark theme of the app. The painted relief has its own colours. */
internal object AtlasInk {
    val sea = Color(0xFF07131F)
    val shallows = Color(0xFF4FB3D9)
    val coast = Color(0xCC86C9E0)
    val lake = Color(0xFF11304A)
    val ice = Color(0x24CFE2F5)
    val reef = Color(0xFF2F8F8C)
    val town = Color(0x38E8B568)
    val road = Color(0x9EBA8A54)
    val roadEdge = Color(0x730A1017)
    val rail = Color(0x528FA0B5)
    val border = Color(0xB8B7BACF)
    val borderHalo = Color(0x1F9DA3CC)
    val region = Color(0x4A9AA9BF)
    val calm = Color(0xFF17232B)
    val grid = Color(0x0FA9D4EE)
    val visited = Color(0x3D2BC48E)
    val visitedLine = Color(0xB36FE3B6)
    val text = Color(0xFFF1EFE8)
    val halo = Color(0xE6060D16)
    val seaText = Color(0xFF79AECB)
    val landText = Color(0xFFBDB39B)
    val gold = Color(0xFFF0C878)
    val airport = Color(0xFF9CC4F2)
    val runway = Color(0xFFF4F7FC)
    val runwayEdge = Color(0xD9060D16)
}

/** Water as it looks from a boat, calmed for the dark map: clear blue, lowland green, alpine emerald, rock flour, silt, loess, blackwater, salt. */
internal val WaterTone.ink: Color
    get() = when (this) {
        WaterTone.BLUE -> Color(0xFF4F8DB5)
        WaterTone.GREEN -> Color(0xFF6BA88C)
        WaterTone.EMERALD -> Color(0xFF35B595)
        WaterTone.MILKY -> Color(0xFF7FB3B5)
        WaterTone.SILT -> Color(0xFFA48A5C)
        WaterTone.OCHRE -> Color(0xFFBF8E3C)
        WaterTone.TEA -> Color(0xFF96583A)
        WaterTone.ROSE -> Color(0xFFB9747E)
    }

/** A visited water keeps its colour and only catches more light. */
internal val WaterTone.lit: Color get() = lerp(ink, Color(0xFFF6F8F4), 0.22f)

/** Where the world lies on the screen in this frame. Places are kept in Double until the last step, so high zooms do not shake. */
internal class AtlasFrame(val camera: MapCameraState, val width: Float, val height: Float) {
    val world: Double = camera.worldSizePx
    val zoom: Double = camera.zoom
    private val left = MapCameraState.lonToMercatorX(camera.center.lon) * world - width / 2.0
    private val top = MapCameraState.latToMercatorY(camera.center.lat) * world - height / 2.0

    /** Metres on the ground under one dp in the middle of the view. */
    fun metresPerDp(density: Float): Double = EQUATOR_M * cos(camera.center.lat * PI / 180) * density / world

    fun x(unit: Double, copy: Int): Float = ((unit + copy) * world - left).toFloat()
    fun y(unit: Double): Float = (unit * world - top).toFloat()
    fun side(key: AtlasKey): Float = (world / key.kind.grid).toFloat()
    fun origin(key: AtlasKey, copy: Int) = Offset(x(key.column.toDouble() / key.kind.grid, copy), y(key.row.toDouble() / key.kind.grid))
    fun tiles(kind: AtlasKind): List<Pair<AtlasKey, Int>> = visibleAtlasTiles(camera, kind, width, height)
}

/** Draws the tile, or the matching part of a coarser one that is already there. Edges fall on whole pixels, so tiles leave no seams. */
private fun DrawScope.drawPicture(frame: AtlasFrame, store: AtlasStore, key: AtlasKey, copy: Int, blend: BlendMode, standIns: List<AtlasKind>) {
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

/** Runs [draw] in the steps of one tile. [draw] gets the length of one screen pixel in those steps. */
private inline fun DrawScope.inTile(frame: AtlasFrame, key: AtlasKey, copy: Int, cut: Boolean, crossinline draw: DrawScope.(Float) -> Unit) {
    val from = frame.origin(key, copy)
    val side = frame.side(key)
    val scale = side / ATLAS_TILE_EXTENT
    val body: DrawScope.() -> Unit = {
        withTransform({
            translate(from.x, from.y)
            scale(scale, scale, pivot = Offset.Zero)
        }) { draw(1f / scale) }
    }
    if (cut) clipRect(from.x, from.y, from.x + side, from.y + side, block = body) else body()
}

private fun round(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal fun DrawScope.drawAtlasGround(frame: AtlasFrame, store: AtlasStore, plan: AtlasPlan, tint: DrawScope.() -> Unit) {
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
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = true) { unit ->
            for ((width, alpha) in SHALLOWS) drawPath(shape.line, AtlasInk.shallows, alpha, round(width * px * unit))
        }
    }
    // Everything drawn with SrcAtop stays on the land: the relief, the visited countries, towns and ice end exactly at the coast.
    val townAlpha = ((frame.zoom - 5.0) / 3.0).coerceIn(0.0, 1.0).toFloat()
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(Offset.Zero, size), Paint())
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = false) { drawPath(checkNotNull(shape.fill), AtlasInk.landText) }
    }
    for ((key, copy) in frame.tiles(AtlasKind.LAND)) drawPicture(frame, store, key, copy, BlendMode.SrcAtop, worlds)
    // Close by, a picture of two kilometres a pixel would be fog. It sinks into graphite and leaves the stage to the lines.
    val calm = ((frame.zoom - 6.8) / 2.4).coerceIn(0.0, 0.86).toFloat()
    if (calm > 0f) drawRect(AtlasInk.calm, alpha = calm, blendMode = BlendMode.SrcAtop)
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) when (shape.layer) {
        AtlasLayer.ICE -> inTile(frame, key, copy, cut = true) { drawPath(checkNotNull(shape.fill), AtlasInk.ice, blendMode = BlendMode.SrcAtop) }
        // From afar the painted lights say it all; close by they blur, and the built-up area takes over.
        AtlasLayer.TOWN -> inTile(frame, key, copy, cut = true) { drawPath(checkNotNull(shape.fill), AtlasInk.town, townAlpha, blendMode = BlendMode.SrcAtop) }
        else -> Unit
    }
    tint()
    canvas.restore()
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = true) { unit -> drawPath(shape.line, AtlasInk.coast, style = round(0.8f * px * unit)) }
    }
}

private val SHALLOWS = listOf(18f to 0.05f, 12f to 0.06f, 7f to 0.09f, 3.4f to 0.16f)

private const val EQUATOR_M = 40_075_016.7

/** Lines from the widest view that shows them. The smaller the river, the closer one must look. */
internal fun showsRiver(rank: Int, zoom: Double): Boolean = rank <= (zoom - 1.0) * 1.6

/**
 * Width of a river on the screen, in dp. Close by it is the true one. From afar a true river would be thinner than a hair, so a
 * symbol takes over that still grows with the river: a power of the width, as in the law the width itself comes from.
 */
internal fun riverWidth(widthM: Float, zoom: Double, metresPerDp: Double): Float {
    val symbol = (0.24 + 0.095 * zoom) * (widthM / 30.0).pow(0.38)
    return hypot(widthM / metresPerDp, symbol).coerceAtLeast(0.35).toFloat()
}

internal fun showsLake(rank: Int, zoom: Double): Boolean = rank <= (zoom - 0.6) * 1.5
internal fun showsRoad(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 5.2; 1 -> 6.4; else -> 7.4 }

internal fun DrawScope.drawAtlasLines(frame: AtlasFrame, store: AtlasStore, kind: AtlasKind) {
    val zoom = frame.zoom
    val px = density
    val tiles = frame.tiles(kind).mapNotNull { (key, copy) -> store.lines(key)?.let { Triple(key, copy, it) } }
    val near = kind == AtlasKind.LINES_NEAR
    fun pass(layer: AtlasLayer, draw: DrawScope.(AtlasShape, Float) -> Unit) {
        for ((key, copy, shapes) in tiles) if (shapes.any { it.layer == layer }) inTile(frame, key, copy, cut = true) { unit ->
            for (shape in shapes) if (shape.layer == layer) draw(shape, px * unit)
        }
    }
    val growth = (0.5 + zoom / 9.0).toFloat().coerceAtMost(1.9f)
    if (near) pass(AtlasLayer.REEF) { shape, dp -> drawPath(shape.line, AtlasInk.reef, style = round(0.8f * dp)) }
    val metres = frame.metresPerDp(density)
    pass(AtlasLayer.RIVER) { shape, dp ->
        if (showsRiver(shape.rank, zoom)) drawPath(shape.line, shape.tone.ink, style = round(riverWidth(shape.widthM, zoom, metres) * dp))
    }
    pass(AtlasLayer.LAKE) { shape, dp ->
        if (showsLake(shape.rank, zoom)) {
            // Far away the lakes are already in the picture; there only the shore line is added.
            if (near) drawPath(checkNotNull(shape.fill), lerp(AtlasInk.lake, shape.tone.ink, 0.3f))
            drawPath(shape.line, shape.tone.ink, alpha = if (near) 0.9f else 0.45f, style = round(0.55f * dp))
        }
    }
    if (near && zoom >= 7.0) pass(AtlasLayer.RAIL) { shape, dp -> drawPath(shape.line, AtlasInk.rail, style = round(0.7f * dp)) }
    if (near) {
        val roadAlpha = ((zoom - 4.2) / 3.2).coerceIn(0.35, 1.0).toFloat()
        pass(AtlasLayer.ROAD) { shape, dp -> if (showsRoad(shape.rank, zoom)) drawPath(shape.line, AtlasInk.roadEdge, style = round((2.2f - 0.45f * shape.rank) * growth * dp)) }
        pass(AtlasLayer.ROAD) { shape, dp -> if (showsRoad(shape.rank, zoom)) drawPath(shape.line, AtlasInk.road, roadAlpha, round((1.15f - 0.28f * shape.rank) * growth * dp)) }
    }
    if (zoom >= 4.4) pass(AtlasLayer.REGION) { shape, dp -> drawPath(shape.line, AtlasInk.region, style = round(0.7f * dp)) }
    pass(AtlasLayer.BORDER) { shape, dp ->
        // A line that is not agreed upon is fainter, never missing and never equal to an agreed border.
        val weight = if (shape.rank == 0) 1f else 0.45f
        drawPath(shape.line, AtlasInk.borderHalo, weight, round((if (near) 4f else 2.4f) * dp))
        drawPath(shape.line, AtlasInk.border, weight, round((if (near) 1.1f else 0.7f) * dp))
    }
}

/** Dp added to the width, and the strength there. */
private val GLOW = listOf(7f to 0.12f, 4.2f to 0.20f, 1.8f to 0.42f)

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
        for (water in lit) {
            val body = water.tone.ink
            val light = water.tone.lit
            // All light first: the brighter course on top hides the joints between the widths.
            for (reach in water.reaches) {
                val width = if (water.lake) shore else riverWidth(reach.widthM, frame.zoom, metres) * 1.25f + 0.5f
                if (water.lake) drawPath(reach.path, body, 0.35f)
                for ((spread, alpha) in GLOW) drawPath(reach.path, body, alpha, Stroke((width + spread) * unit, join = StrokeJoin.Round))
            }
            for (reach in water.reaches) {
                val width = if (water.lake) shore else riverWidth(reach.widthM, frame.zoom, metres) * 1.25f + 0.5f
                drawPath(reach.path, light, style = round(width * unit))
            }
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

internal fun showsAirport(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 5.6; 1 -> 7.2; 2 -> 8.4; else -> 9.6 }

/** Places names one after another and never over each other. */
internal class AtlasLettering(private val measurer: TextMeasurer, private val font: FontFamily?, private val size: Size, taken: List<Rect>) {
    private val taken = taken.toMutableList()

    fun free(rect: Rect): Boolean = rect.left >= 0f && rect.top >= 0f && rect.right <= size.width && rect.bottom <= size.height && taken.none { it.overlaps(rect) }
    fun take(rect: Rect) { taken += rect }

    fun DrawScope.write(text: String, style: TextStyle, color: Color, place: (Size) -> List<Offset>, pad: Float = 2.dp.toPx()): Boolean {
        val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
        val box = Size(layout.size.width.toFloat(), layout.size.height.toFloat())
        val at = place(box).firstOrNull { free(Rect(it, box).inflate(pad)) } ?: return false
        drawText(layout, AtlasInk.halo, at, drawStyle = Stroke(3.dp.toPx(), join = StrokeJoin.Round), alpha = 0.72f)
        drawText(layout, color, at)
        take(Rect(at, box).inflate(pad))
        return true
    }

    fun DrawScope.names(frame: AtlasFrame, labels: List<AtlasLabel>, language: String, copies: List<Int>) {
        val dp = density
        var written = 0
        for (label in labels) {
            if (written >= 26) break
            val wide = (label.size * frame.world / dp).toFloat()
            val water = label.kind <= 1
            // A name belongs to a view that shows a good part of the place, not to a corner of it.
            if (wide < (if (label.kind == 4) 46f else 74f) || wide > (if (label.kind == 0) 2600f else 1100f)) continue
            if (label.rank > frame.zoom * 1.25) continue
            val name = label.name.of(language)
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
                if (write(name, style, if (water) AtlasInk.seaText else AtlasInk.landText, { listOf(Offset(x - it.width / 2, y - it.height / 2)) }, 5.dp.toPx())) written++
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
        if (zoom >= 8.0) for ((key, copy, points) in tiles) for (strip in points.runways) {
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
                val dot = (if (city.capital) 3.1f else if (city.weight > 150) 2.5f else 1.9f).dp.toPx()
                val mark = Rect(at, dot + halo)
                if (!free(mark)) continue
                val style = TextStyle(
                fontFamily = font,
                    fontSize = (if (city.capital) 13.0 else (9.5 + (city.weight - 88) / 30.0).coerceIn(10.5, 13.0)).sp,
                    fontWeight = if (city.capital) FontWeight.Bold else FontWeight.Medium,
                )
                val gap = dot + 3.dp.toPx()
                val fits = write(city.name.of(language), style, AtlasInk.text, { box ->
                    listOf(
                        Offset(at.x + gap, at.y - box.height / 2), Offset(at.x - gap - box.width, at.y - box.height / 2),
                        Offset(at.x - box.width / 2, at.y - gap - box.height), Offset(at.x - box.width / 2, at.y + gap),
                    )
                })
                if (!fits) continue
                written++
                take(mark)
                drawCircle(AtlasInk.halo, dot + halo, at)
                drawCircle(if (city.capital) AtlasInk.gold else AtlasInk.text, dot, at)
                if (city.capital) drawCircle(AtlasInk.halo, dot * 0.36f, at)
            }
        }
        fun airports(ranks: IntRange) {
            for ((key, copy, points) in tiles) for (airport in points.airports) {
                if (airport.rank !in ranks || !showsAirport(airport.rank, zoom)) continue
                val at = spot(key, copy, airport.x, airport.y)
                if (!inside(at)) continue
                val r = (if (airport.rank <= 1) 3.6f else 2f).dp.toPx()
                if (!free(Rect(at, r))) continue
                take(Rect(at, r))
                // Close by, the drawn runways say more than a sign on top of them.
                if (zoom < 10.5) {
                    drawCircle(AtlasInk.halo, r + halo, at)
                    drawCircle(AtlasInk.airport, r, at)
                    if (airport.rank <= 1) drawPlane(at, r * 1.25f, AtlasInk.halo)
                }
                if (airport.code.isNotEmpty() && zoom >= 6.8) {
                    write(airport.code, TextStyle(fontFamily = font, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp), AtlasInk.airport, { box ->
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

private fun DrawScope.drawPlane(at: Offset, r: Float, color: Color) {
    drawRoundRect(color, Offset(at.x - r * 0.11f, at.y - r * 0.62f), Size(r * 0.22f, r * 1.2f), CornerRadius(r * 0.1f))
    drawPath(
        Path().apply {
            moveTo(at.x, at.y - r * 0.2f); lineTo(at.x + r * 0.62f, at.y + r * 0.2f); lineTo(at.x, at.y + r * 0.08f); lineTo(at.x - r * 0.62f, at.y + r * 0.2f); close()
            moveTo(at.x, at.y + r * 0.35f); lineTo(at.x + r * 0.28f, at.y + r * 0.6f); lineTo(at.x - r * 0.28f, at.y + r * 0.6f); close()
        },
        color,
    )
}

/** Fine meridians and parallels over the sea and a darker rim give the far view its depth. */
internal fun DrawScope.drawAtlasGrid(frame: AtlasFrame, copies: List<Int>) {
    val fade = ((4.6 - frame.zoom) / 1.4).coerceIn(0.0, 1.0).toFloat()
    if (fade == 0f) return
    val width = 0.7.dp.toPx()
    for (lat in -75..75 step 15) {
        val y = frame.y(MapCameraState.latToMercatorY(lat.toDouble()))
        if (y in 0f..size.height) drawLine(AtlasInk.grid, Offset(0f, y), Offset(size.width, y), width, alpha = if (lat == 0) 1f else fade)
    }
    for (copy in copies) for (lon in -180 until 180 step 15) {
        val x = frame.x(MapCameraState.lonToMercatorX(lon.toDouble()), copy)
        if (x in 0f..size.width) drawLine(AtlasInk.grid, Offset(x, 0f), Offset(x, size.height), width, alpha = fade)
    }
}

internal fun DrawScope.drawAtlasRim() = drawRect(
    Brush.radialGradient(0.62f to Color.Transparent, 1f to Color(0x66020710), center = center, radius = size.maxDimension * 0.72f),
)

/** The flat colour of visited countries covers the relief from afar and gives way to it close by. */
internal fun visitedTintAlpha(zoom: Double): Float = (1.0 - (zoom - 5.0) / 3.5).coerceIn(0.12, 1.0).pow(1.2).toFloat()

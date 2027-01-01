package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow
import kotlin.math.roundToInt

/** Inks of the drawn layers. The painted relief has its own colours; [picture] turns them into the dark theme. */
internal class AtlasInk(
    val picture: ColorFilter?,
    val sea: Color, val shallows: Color, val coast: Color,
    val river: Color, val lake: Color, val ice: Color, val reef: Color,
    val town: Color, val townGlow: Color?,
    val road: Color, val roadEdge: Color, val rail: Color,
    val border: Color, val borderHalo: Color, val region: Color,
    val visited: Color, val visitedLine: Color, val visitedWater: Color, val visitedWaterGlow: Color,
    val text: Color, val halo: Color, val seaText: Color, val landText: Color, val capital: Color,
    val airport: Color, val runway: Color, val runwayEdge: Color,
)

/**
 * Night colours from the day pictures: one matrix, fitted by least squares to a dark painting of the same relief. It can tell
 * land from sea because land has more red than blue and the sea the other way round.
 */
private val NightPicture = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.976f, -0.527f, 0.061f, 0f, -29.3f,
            0.945f, -0.449f, 0.041f, 0f, -19.0f,
            0.835f, -0.394f, 0.179f, 0f, -23.6f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

internal fun atlasInkFor(dark: Boolean): AtlasInk = if (dark) {
    AtlasInk(
        picture = NightPicture,
        sea = Color(0xFF0A1A2E), shallows = Color(0xFF6FB4D6), coast = Color(0xB373B4D2),
        river = Color(0xFF4C86AC), lake = Color(0xFF1C3C58), ice = Color(0x40CFE6F5), reef = Color(0xFF3E9C95),
        town = Color(0xB3FFCB7A), townGlow = Color(0x40FFB04A),
        road = Color(0xB3E0A860), roadEdge = Color(0x80101820), rail = Color(0x66B9C4D2),
        border = Color(0xD9C9D6EA), borderHalo = Color(0x3396AFDC), region = Color(0x5CA9BAD2),
        visited = Color(0x6B2FBF86), visitedLine = Color(0xFF6CD6AA), visitedWater = Color(0xFF7FF0E4), visitedWaterGlow = Color(0x5522D3C5),
        text = Color(0xFFEDF2F8), halo = Color(0xD90B1420), seaText = Color(0xFF8FC0DD), landText = Color(0xFFC9BFA6), capital = Color(0xFFFF8A94),
        airport = Color(0xFF8FB8FF), runway = Color(0xFFF2F6FC), runwayEdge = Color(0xCC0B1420),
    )
} else {
    AtlasInk(
        picture = null,
        sea = Color(0xFF79B2D1), shallows = Color(0xFFE8F8FA), coast = Color(0xCC4F86A4),
        river = Color(0xFF5F9DC4), lake = Color(0xFFA6D1E2), ice = Color(0x8CFBFDFF), reef = Color(0xFF45A9A0),
        town = Color(0x66B0786C), townGlow = null,
        road = Color(0xE0DD9A4E), roadEdge = Color(0xB3FFFFFF), rail = Color(0x736B6670),
        border = Color(0xE0704C6C), borderHalo = Color(0x2E7A5476), region = Color(0x667A6A7A),
        visited = Color(0x5C2FA377), visitedLine = Color(0xFF207552), visitedWater = Color(0xFF0B8F8A), visitedWaterGlow = Color(0x6614C9BE),
        text = Color(0xFF2C2936), halo = Color(0xE0FFFFFF), seaText = Color(0xFF2F6C91), landText = Color(0xFF6E5A40), capital = Color(0xFFB8283F),
        airport = Color(0xFF2F5FB3), runway = Color(0xFF2B2F38), runwayEdge = Color(0xE6FFFFFF),
    )
}

/** Where the world lies on the screen in this frame. Places are kept in Double until the last step, so high zooms do not shake. */
internal class AtlasFrame(val camera: MapCameraState, val width: Float, val height: Float) {
    val world: Double = camera.worldSizePx
    val zoom: Double = camera.zoom
    private val left = MapCameraState.lonToMercatorX(camera.center.lon) * world - width / 2.0
    private val top = MapCameraState.latToMercatorY(camera.center.lat) * world - height / 2.0

    fun x(unit: Double, copy: Int): Float = ((unit + copy) * world - left).toFloat()
    fun y(unit: Double): Float = (unit * world - top).toFloat()
    fun side(key: AtlasKey): Float = (world / key.kind.grid).toFloat()
    fun origin(key: AtlasKey, copy: Int) = Offset(x(key.column.toDouble() / key.kind.grid, copy), y(key.row.toDouble() / key.kind.grid))
    fun tiles(kind: AtlasKind): List<Pair<AtlasKey, Int>> = visibleAtlasTiles(camera, kind, width, height)
}

/** Draws the tile, or the matching part of a coarser one that is already there. Edges fall on whole pixels, so tiles leave no seams. */
private fun DrawScope.drawPicture(frame: AtlasFrame, store: AtlasStore, key: AtlasKey, copy: Int, ink: AtlasInk, blend: BlendMode, standIns: List<AtlasKind>) {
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
        colorFilter = ink.picture, blendMode = blend, filterQuality = FilterQuality.Low,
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

internal fun DrawScope.drawAtlasGround(frame: AtlasFrame, store: AtlasStore, plan: AtlasPlan, ink: AtlasInk, tint: DrawScope.() -> Unit) {
    drawRect(ink.sea)
    val worlds = AtlasKind.entries.filter { it.picture && it != AtlasKind.SEA && it != AtlasKind.LAND }.reversed()
    val coasts = if (plan.near) frame.tiles(AtlasKind.LINES_NEAR) else emptyList()
    // Until every coast in view is read, the whole-world picture stands in, so nothing is ever half drawn.
    if (!plan.near || coasts.any { (key, _) -> store.lines(key) == null && !store.absent(key) }) {
        val kind = if (plan.near) AtlasKind.WORLD_8 else plan.world
        for ((key, copy) in frame.tiles(kind)) drawPicture(frame, store, key, copy, ink, BlendMode.SrcOver, worlds)
        tint()
        return
    }
    for ((key, copy) in frame.tiles(AtlasKind.SEA)) {
        drawPicture(frame, store, key, copy, ink, BlendMode.SrcOver, worlds)
    }
    val px = density
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = true) { unit ->
            for ((width, alpha) in SHALLOWS) drawPath(shape.line, ink.shallows, alpha, round(width * px * unit))
        }
    }
    // Everything drawn with SrcAtop stays on the land: the relief, the visited countries, towns and ice end exactly at the coast.
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(Offset.Zero, size), Paint())
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = false) { drawPath(checkNotNull(shape.fill), ink.landText) }
    }
    for ((key, copy) in frame.tiles(AtlasKind.LAND)) drawPicture(frame, store, key, copy, ink, BlendMode.SrcAtop, worlds)
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) when (shape.layer) {
        AtlasLayer.ICE -> inTile(frame, key, copy, cut = true) { drawPath(checkNotNull(shape.fill), ink.ice, blendMode = BlendMode.SrcAtop) }
        AtlasLayer.TOWN -> inTile(frame, key, copy, cut = true) { unit ->
            ink.townGlow?.let { drawPath(shape.line, it, style = round(5f * px * unit), blendMode = BlendMode.SrcAtop) }
            drawPath(checkNotNull(shape.fill), ink.town, blendMode = BlendMode.SrcAtop)
        }
        else -> Unit
    }
    tint()
    canvas.restore()
    for ((key, copy) in coasts) for (shape in store.lines(key).orEmpty()) if (shape.layer == AtlasLayer.LAND) {
        inTile(frame, key, copy, cut = true) { unit -> drawPath(shape.line, ink.coast, style = round(0.8f * px * unit)) }
    }
}

private val SHALLOWS = listOf(11f to 0.13f, 6.5f to 0.18f, 3f to 0.28f)

/** Lines from the widest view that shows them. The smaller the river, the closer one must look. */
internal fun showsRiver(rank: Int, zoom: Double): Boolean = rank <= (zoom - 1.0) * 1.6
internal fun showsLake(rank: Int, zoom: Double): Boolean = rank <= (zoom - 0.6) * 1.5
internal fun showsRoad(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 5.2; 1 -> 6.4; else -> 7.4 }

internal fun DrawScope.drawAtlasLines(frame: AtlasFrame, store: AtlasStore, kind: AtlasKind, ink: AtlasInk) {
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
    if (near) pass(AtlasLayer.REEF) { shape, dp -> drawPath(shape.line, ink.reef, style = round(0.8f * dp)) }
    pass(AtlasLayer.RIVER) { shape, dp ->
        if (showsRiver(shape.rank, zoom)) {
            drawPath(shape.line, ink.river, style = round(((2.3f - 0.17f * shape.rank) * growth * 0.8f).coerceAtLeast(0.45f) * dp))
        }
    }
    pass(AtlasLayer.LAKE) { shape, dp ->
        if (showsLake(shape.rank, zoom)) {
            // Far away the lakes are already in the picture; there only the shore line is added.
            if (near) drawPath(checkNotNull(shape.fill), ink.lake)
            drawPath(shape.line, ink.river, alpha = if (near) 1f else 0.6f, style = round(0.55f * dp))
        }
    }
    if (near && zoom >= 7.0) pass(AtlasLayer.RAIL) { shape, dp -> drawPath(shape.line, ink.rail, style = round(0.7f * dp)) }
    if (near) {
        pass(AtlasLayer.ROAD) { shape, dp -> if (showsRoad(shape.rank, zoom)) drawPath(shape.line, ink.roadEdge, style = round((2.5f - 0.5f * shape.rank) * growth * dp)) }
        pass(AtlasLayer.ROAD) { shape, dp -> if (showsRoad(shape.rank, zoom)) drawPath(shape.line, ink.road, style = round((1.3f - 0.3f * shape.rank) * growth * dp)) }
    }
    if (zoom >= 4.4) pass(AtlasLayer.REGION) { shape, dp -> drawPath(shape.line, ink.region, style = round(0.7f * dp)) }
    pass(AtlasLayer.BORDER) { shape, dp ->
        // A line that is not agreed upon is fainter, never missing and never equal to an agreed border.
        val weight = if (shape.rank == 0) 1f else 0.45f
        drawPath(shape.line, ink.borderHalo, weight, round((if (near) 4f else 2.4f) * dp))
        drawPath(shape.line, ink.border, weight, round((if (near) 1.1f else 0.7f) * dp))
    }
}

/** Lights up the rivers and lakes the traveller has visited, along their whole course. */
internal fun DrawScope.drawVisitedWaters(frame: AtlasFrame, waters: List<AtlasWater>, visited: Set<String>, ink: AtlasInk, copies: List<Int>) {
    if (visited.isEmpty()) return
    val lit = waters.filter { water -> water.ids.any { it in visited } }
    if (lit.isEmpty()) return
    val scale = (frame.world / ATLAS_WATER_UNITS).toFloat()
    val unit = density / scale
    val width = (1.1 + frame.zoom * 0.28).toFloat().coerceAtMost(3.4f)
    for (copy in copies) withTransform({
        translate(frame.x(0.0, copy), frame.y(0.0))
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        for (water in lit) {
            water.path?.let { path ->
                if (water.lake) drawPath(path, ink.visitedWaterGlow)
                drawPath(path, ink.visitedWaterGlow, style = round(width * 3.4f * unit))
                drawPath(path, ink.visitedWater, style = round(width * (if (water.lake) 0.6f else 1f) * unit))
            }
            for ((x, y) in water.points) {
                drawCircle(ink.visitedWaterGlow, 7f * unit, Offset(x, y))
                drawCircle(ink.visitedWater, 3f * unit, Offset(x, y))
            }
        }
    }
}

/** Least weight (eight times the binary logarithm of the population) of a city that is named at this zoom. */
internal fun cityWeightAt(zoom: Double): Int = (186 - (zoom - 3.0) * 13).roundToInt()

internal fun showsCity(city: AtlasCity, zoom: Double): Boolean =
    city.weight >= cityWeightAt(zoom) || city.capital && zoom >= 3.4 && city.weight >= cityWeightAt(zoom) - 30

internal fun showsAirport(rank: Int, zoom: Double): Boolean = zoom >= when (rank) { 0 -> 5.4; 1 -> 6.8; 2 -> 8.2; else -> 9.4 }

/** Places names one after another and never over each other. */
internal class AtlasLettering(private val measurer: TextMeasurer, private val ink: AtlasInk, private val size: Size, taken: List<Rect>) {
    private val taken = taken.toMutableList()

    fun free(rect: Rect): Boolean = rect.left >= 0f && rect.top >= 0f && rect.right <= size.width && rect.bottom <= size.height && taken.none { it.overlaps(rect) }
    fun take(rect: Rect) { taken += rect }

    fun DrawScope.write(text: String, style: TextStyle, color: Color, place: (Size) -> List<Offset>, pad: Float = 2.dp.toPx()): Boolean {
        val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
        val box = Size(layout.size.width.toFloat(), layout.size.height.toFloat())
        val at = place(box).firstOrNull { free(Rect(it, box).inflate(pad)) } ?: return false
        drawText(layout, ink.halo, at, drawStyle = Stroke(2.6.dp.toPx(), join = StrokeJoin.Round))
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
                fontSize = (if (label.kind == 0) 15 else if (wide > 260f) 13 else 11).sp,
                fontStyle = if (water) FontStyle.Italic else FontStyle.Normal, fontWeight = FontWeight.Medium,
                letterSpacing = (if (label.kind == 0) 2.2 else if (wide > 260f) 1.3 else 0.5).sp,
            )
            for (copy in copies) {
                val x = frame.x(label.x.toDouble(), copy)
                val y = frame.y(label.y.toDouble())
                if (x < 0f || y < 0f || x > size.width || y > size.height) continue
                if (write(name, style, if (water) ink.seaText else ink.landText, { listOf(Offset(x - it.width / 2, y - it.height / 2)) }, 5.dp.toPx())) written++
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
            drawLine(ink.runwayEdge, a, b, width + 2.dp.toPx(), StrokeCap.Square)
            drawLine(ink.runway, a, b, width, StrokeCap.Butt)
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
                    fontSize = (if (city.capital) 13.0 else (9.5 + (city.weight - 88) / 30.0).coerceIn(10.5, 13.0)).sp,
                    fontWeight = if (city.capital) FontWeight.Bold else FontWeight.Medium,
                )
                val gap = dot + 3.dp.toPx()
                val fits = write(city.name.of(language), style, ink.text, { box ->
                    listOf(
                        Offset(at.x + gap, at.y - box.height / 2), Offset(at.x - gap - box.width, at.y - box.height / 2),
                        Offset(at.x - box.width / 2, at.y - gap - box.height), Offset(at.x - box.width / 2, at.y + gap),
                    )
                })
                if (!fits) continue
                written++
                take(mark)
                drawCircle(ink.halo, dot + halo, at)
                drawCircle(if (city.capital) ink.capital else ink.text, dot, at)
                if (city.capital) drawCircle(ink.halo, dot * 0.36f, at)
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
                    drawCircle(ink.halo, r + halo, at)
                    drawCircle(ink.airport, r, at)
                    if (airport.rank <= 1) drawPlane(at, r * 1.25f, ink.halo)
                }
                if (airport.code.isNotEmpty() && zoom >= 6.4) {
                    write(airport.code, TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp), ink.airport, { box ->
                        listOf(
                            Offset(at.x + r + 3.dp.toPx(), at.y - box.height / 2), Offset(at.x - box.width / 2, at.y + r + 1.dp.toPx()),
                            Offset(at.x - r - 3.dp.toPx() - box.width, at.y - box.height / 2), Offset(at.x - box.width / 2, at.y - r - 1.dp.toPx() - box.height),
                        )
                    })
                }
            }
        }
        // An airport with flights matters more than a suburb, a big city more than an airport.
        val (major, minor) = cities.partition { it.first.capital || it.first.weight >= cityWeightAt(zoom) + 10 }
        cities(major)
        airports(0..1)
        cities(minor)
        airports(2..3)
        for ((key, copy, points) in tiles) for (peak in points.peaks) {
            if (zoom < 5.0 + peak.rank * 0.35) continue
            val at = spot(key, copy, peak.x, peak.y)
            val r = 3.4.dp.toPx()
            if (!inside(at) || !free(Rect(at, r))) continue
            val fits = write("${peak.name.of(language)} ${peak.elevationM} m", TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium), ink.landText, { box ->
                listOf(Offset(at.x + r + 3.dp.toPx(), at.y - box.height / 2), Offset(at.x - box.width / 2, at.y + r + 1.dp.toPx()))
            })
            if (!fits) continue
            take(Rect(at, r))
            drawPath(Path().apply { moveTo(at.x, at.y - r); lineTo(at.x + r, at.y + r * 0.8f); lineTo(at.x - r, at.y + r * 0.8f); close() }, ink.landText)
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

/** The flat colour of visited countries covers the relief from afar and gives way to it close by. */
internal fun visitedTintAlpha(zoom: Double): Float = (1.0 - (zoom - 5.0) / 3.5).coerceIn(0.12, 1.0).pow(1.2).toFloat()

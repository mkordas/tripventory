package io.tripventory.compose.map

import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle
import kotlin.math.*

internal data class AtlasHub(val code: String, val point: Offset, val traffic: Int)
internal data class Ink(val width: Float, val alpha: Float)

// The local count includes the line itself. Sparse stretches keep a contrast floor even on very large maps.
internal fun corridorInk(count: Int, local: Int, frequency: Int, zoom: Float): Ink {
    val load = ln(max(1, count).toFloat()) / 7f
    val crowd = max(0f, (local - 1) / zoom)
    val weight = min(1f, ln(max(1, frequency).toFloat()) / 4f)
    return Ink(
        (1.38f - .51f * load - .14f * ln(1 + crowd) + .17f * weight + .10f * ln(zoom)).coerceIn(.52f, 1.65f),
        ((.82f - .27f * load + .08f * weight) / (1 + .26f * crowd.pow(.8f))).coerceIn(.025f, .9f)
    )
}

/** Coordinates are in unzoomed canvas pixels. The spatial index is shared by drawing and picking. */
internal class AtlasNetwork(map: FlightRouteMap?, private val width: Float, private val height: Float, private val dp: Float) {
    private val cell = 18 * dp
    private fun key(p: Offset) = (p.y / cell).toInt() * 65536 + (p.x / cell).toInt()
    private fun project(c: GeoCoordinate): Offset {
        val (x, y) = WorldMapProjection.project(c.longitude, c.latitude)
        return Offset(x * width, y * height)
    }
    private class Edge(val a: Offset, val b: Offset, val route: FlightRoute)
    private val index = mutableMapOf<Int, MutableList<Edge>>()
    private class Line(val route: FlightRoute, val paths: Map<Int, Path>) {
        val key = route.atlasKey()
    }
    private data class Band(val style: FlightRouteStyle, val frequency: Int, val density: Int)
    private class Batch(val band: Band, val path: Path) {
        val bounds = path.getBounds()
    }
    private val batches: List<Batch>
    private val detail: List<Batch>
    private var styleZoom = 0f
    private val inks = mutableMapOf<Int, Ink>()
    private val lines: List<Line>
    val hubs: List<AtlasHub>

    init {
        val routes = map?.routes.orEmpty()
        val traffic = mutableMapOf<String, Int>()
        val counts = mutableMapOf<Int, Int>()
        val edges = routes.map { route ->
            for (code in listOf(route.originIata, route.destinationIata)) {
                traffic[code] = (traffic[code] ?: 0) + route.flightCount
            }
            val cells = mutableSetOf<Int>()
            val parts = mutableListOf<Edge>()
            route.segments.forEach { segment ->
                val points = segment.map(::project)
                for (j in 1 until points.size) {
                    val a = points[j - 1]
                    val b = points[j]
                    // Subdivide long projected steps so even near-polar stretches enter the hit index.
                    val steps = ceil((b - a).getDistance() / cell).toInt().coerceAtLeast(1)
                    var from = a
                    for (i in 1..steps) {
                        val to = if (i == steps) b else a + (b - a) * (i.toFloat() / steps)
                        val edge = Edge(from, to, route)
                        val k = key((from + to) / 2f)
                        cells.add(k)
                        index.getOrPut(k) { mutableListOf() }.add(edge)
                        parts.add(edge)
                        from = to
                    }
                }
            }
            cells.forEach { counts[it] = (counts[it] ?: 0) + 1 }
            parts
        }
        val tiles = mutableMapOf<Int, MutableMap<Band, Path>>()
        lines = routes.mapIndexed { i, route ->
            val frequency = 1 shl log2(route.flightCount.coerceIn(1, 64).toFloat()).toInt()
            var priorTile = -1
            val paths = mutableMapOf<Int, Path>()
            var last: Offset? = null
            var previous = -1
            for (edge in edges[i]) {
                val n = counts.getValue(key((edge.a + edge.b) / 2f))
                val bucket = 1 shl log2(n.toFloat()).toInt()
                val path = paths.getOrPut(bucket) { Path() }
                if (previous != bucket || last != edge.a) path.moveTo(edge.a.x, edge.a.y)
                path.lineTo(edge.b.x, edge.b.y)
                // Separate the zoomed pass into roughly 90 dp tiles. Each edge belongs to one
                // tile and retains its exact endpoints even when it straddles the tile boundary.
                val mid = (edge.a + edge.b) / 2f
                val tile = (mid.y / (5 * cell)).toInt() * 65536 + (mid.x / (5 * cell)).toInt()
                val band = Band(route.style, frequency, bucket)
                val part = tiles.getOrPut(tile) { mutableMapOf() }.getOrPut(band) { Path() }
                if (priorTile != tile || previous != bucket || last != edge.a) part.moveTo(edge.a.x, edge.a.y)
                part.lineTo(edge.b.x, edge.b.y)
                priorTile = tile
                previous = bucket
                last = edge.b
            }
            Line(route, paths)
        }
        // A shared stroke also bounds overdraw where many similar corridors converge.
        // Keep individual paths for the highlight pass and for the short history transition.
        val grouped = mutableMapOf<Band, Path>()
        for (line in lines) {
            val frequency = 1 shl log2(line.route.flightCount.coerceIn(1, 64).toFloat()).toInt()
            for ((density, path) in line.paths) {
                val band = Band(line.route.style, frequency, density)
                grouped.getOrPut(band) { Path() }.addPath(path)
            }
        }
        detail = tiles.values.flatMap { tile -> tile.map { (band, path) -> Batch(band, path) } }
        batches = grouped.map { (band, path) -> Batch(band, path) }
        hubs = map?.airports.orEmpty().map { (code, c) -> AtlasHub(code, project(c), traffic[code] ?: 0) }
            .sortedByDescending { it.traffic }
    }

    fun nearest(point: Offset, radius: Float): FlightRoute? {
        var best = radius * radius
        var result: FlightRoute? = null
        val center = key(point)
        for (dy in -1..1) for (dx in -1..1) {
            for (e in index[center + dy * 65536 + dx].orEmpty()) {
                val d = FlightRouteHitTest.distanceSquared(point.x, point.y, e.a.x, e.a.y, e.b.x, e.b.y)
                if (d <= best) { best = d; result = e.route }
            }
        }
        return result
    }

    fun visibleHubs(zoom: Float, selected: String?): List<AtlasHub> {
        val occupied = mutableMapOf<Int, MutableList<AtlasHub>>()
        val step = (if (width / dp < 500) 7f else 5.5f) * dp / zoom
        val visible = mutableListOf<AtlasHub>()
        for (hub in hubs) {
            val k = (hub.point.y / step).toInt() * 65536 + (hub.point.x / step).toInt()
            var blocked = false
            for (dy in -1..1) for (dx in -1..1) {
                val others = occupied[k + dx + dy * 65536] ?: continue
                if (others.any { (it.point - hub.point).getDistanceSquared() < step * step }) blocked = true
            }
            if (!blocked || hub.code == selected) {
                occupied.getOrPut(k) { mutableListOf() }.add(hub)
                visible.add(hub)
            }
        }
        return visible
    }

    fun draw(scope: DrawScope, zoom: Float, selected: FlightRoute?, focus: Set<String>,
             previous: Set<String>, progress: Float, viewport: androidx.compose.ui.geometry.Rect?) = with(scope) {
        if (styleZoom != zoom) {
            inks.clear()
            styleZoom = zoom
        }
        val unit = dp / zoom
        val planned = PathEffect.dashPathEffect(floatArrayOf(5 * unit, 3 * unit))
        val tentative = PathEffect.dashPathEffect(floatArrayOf(unit, 3 * unit))
        val focused = selected != null || focus.isNotEmpty()
        fun stroke(path: Path, style: FlightRouteStyle, frequency: Int, density: Int, accent: Boolean, reveal: Float) {
            if (reveal <= 0f) return
            val color = when (style) {
                FlightRouteStyle.COMPLETED -> champagne
                FlightRouteStyle.PLANNED -> Color(0xFFA8CBFF)
                FlightRouteStyle.UNCONFIRMED -> Color(0xFFE6A56D)
            }
            val effect = when (style) {
                FlightRouteStyle.COMPLETED -> null
                FlightRouteStyle.PLANNED -> planned
                FlightRouteStyle.UNCONFIRMED -> tentative
            }
            val ink = inks.getOrPut(density * 64 + frequency.coerceAtMost(55)) {
                corridorInk(lines.size, density, frequency, zoom)
            }
            val opacity = when {
                accent && selected != null -> 1f
                accent -> min(.98f, ink.alpha * 1.7f)
                focused -> ink.alpha * .19f
                else -> ink.alpha
            }
            val weight = if (accent && selected != null) 2.25f else ink.width * (if (accent) 1.5f else 1f)
            drawPath(path, color, alpha = opacity * reveal, style = Stroke(weight * unit, pathEffect = effect))
        }
        fun paint(line: Line, accent: Boolean) {
            val reveal = if (progress >= 1f || line.key in previous) 1f else progress
            line.paths.forEach { (density, path) ->
                stroke(path, line.route.style, line.route.flightCount, density, accent, reveal)
            }
        }
        if (progress == 1f || previous.isEmpty()) {
            for (batch in if (zoom >= 3 && viewport != null) detail else batches) {
                if (viewport != null && !batch.bounds.overlaps(viewport)) continue
                val band = batch.band
                stroke(batch.path, band.style, band.frequency, band.density, false, progress)
            }
        } else {
            lines.forEach { paint(it, false) }
        }
        if (focused) for (line in lines) {
            val r = line.route
            if (r === selected || r.originIata in focus || r.destinationIata in focus) paint(line, true)
        }
    }
}

internal val champagne = Color(0xFFFFDB9D)
internal fun FlightRoute.atlasKey() = minOf(originIata, destinationIata) + ":" + maxOf(originIata, destinationIata) + style

internal fun DrawScope.drawAtlasHubs(hubs: List<AtlasHub>, focus: Set<String>, selected: FlightRoute?, zoom: Float,
    viewport: androidx.compose.ui.geometry.Rect?, measurer: androidx.compose.ui.text.TextMeasurer, style: androidx.compose.ui.text.TextStyle) {
    val unit = density / zoom
    val labels = mutableListOf<androidx.compose.ui.geometry.Rect>()
    for (hub in hubs) {
        if (viewport != null && !viewport.contains(hub.point)) continue
        val active = hub.code in focus || selected?.originIata == hub.code || selected?.destinationIata == hub.code
        val radius = if (active) 2.8f else min(1.75f, .86f + .15f * ln(hub.traffic.toFloat() + 1))
        drawCircle(Color(0xFFFFF3DB), radius * unit, hub.point, alpha = if (!active && (focus.isNotEmpty() || selected != null)) .4f else .9f)
        if (!active && zoom < 3.5f) continue
        val label = measurer.measure(hub.code, style)
        val at = hub.point + Offset(4 * unit, -label.size.height / (2 * zoom))
        val bounds = androidx.compose.ui.geometry.Rect(at, androidx.compose.ui.geometry.Size(label.size.width / zoom, label.size.height / zoom)).inflate(2 * unit)
        if (labels.any { it.overlaps(bounds) }) continue
        labels.add(bounds)
        drawRect(Color(0xE0102034), bounds.topLeft, bounds.size)
        withTransform({ scale(1 / zoom, 1 / zoom, at) }) { drawText(label, topLeft = at) }
    }
}

/** Repeated taps at a shared anchor reveal each collected sight, including exact coordinate ties. */
internal fun nextLandmark(candidates: List<Pair<CollectedLandmarkPin, Float>>, current: CollectedLandmarkPin?): CollectedLandmarkPin? {
    val nearest = candidates.minByOrNull { it.second } ?: return null
    val tied = candidates.filter { it.second == nearest.second }
    val index = tied.indexOfFirst { it.first.geoEntityId == current?.geoEntityId }
    return tied[(index + 1) % tied.size].first
}

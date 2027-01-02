package io.tripventory.compose.motion.map

import io.tripventory.compose.map.FlightRouteViewport
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.framingRings
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry

/**
 * Pure, clock-free model of one geographic motion frame (TV-505). Everything is a function of
 * ([MotionMapSpec], progress permille, viewport size), so seeking to any frame is exact. It reads only the pinned
 * offline atlas rings handed in by the caller and invents no geometry: a country without rings degrades to its
 * approved point or to a text-only entry, never to a made-up border.
 */
internal enum class MotionMapAudience {
    /** Personal aggregate: country-level highlights only; no pins, no route traces, no names when redacted. */
    PERSONAL_AGGREGATE,

    /** Public editorial or illustrative data: pins and route traces are allowed. */
    PUBLIC_EDITORIAL,
}

/**
 * One country (or explicitly selected territory side, OD-15) to fill. [key] is the exact territory key of the atlas,
 * so a transboundary sight passes the chosen country-side key and a split territory simply owns several rings.
 */
internal data class MotionMapCountry(
    val key: String,
    /** Already-localized display text; null for redacted or unnamed subjects. */
    val label: String? = null,
    /** Approved fallback point used only when the atlas has no outline for [key]. */
    val fallbackPoint: GeoCoordinate? = null,
)

internal data class MotionMapPin(val id: String, val coordinate: GeoCoordinate, val label: String? = null)

internal data class MotionMapRoute(val id: String, val origin: GeoCoordinate, val destination: GeoCoordinate)

internal data class MotionMapSpec(
    val audience: MotionMapAudience,
    /** Fill order is the list order. */
    val countries: List<MotionMapCountry>,
    val pins: List<MotionMapPin> = emptyList(),
    val routes: List<MotionMapRoute> = emptyList(),
    /** Redacted names: no labels at all and nothing that could identify a place beyond the country fill. */
    val redactNames: Boolean = false,
    /** Fit the camera to the filled countries; false keeps the whole world. */
    val fitToCountries: Boolean = true,
)

internal data class MotionMapFill(val key: String, val alphaPermille: Int, val ringIndices: List<Int>)

internal enum class MotionMapFallback { POINT, TEXT }

internal data class MotionMapFallbackEntry(val key: String, val kind: MotionMapFallback, val alphaPermille: Int, val point: Pair<Float, Float>?)

internal data class MotionMapPlacedLabel(val id: String, val text: String, val x: Float, val y: Float, val width: Float, val height: Float, val truncated: Boolean)

internal data class MotionMapTrace(val id: String, val strokes: List<List<Pair<Float, Float>>>)

internal data class MotionMapFrame(
    val viewport: FlightRouteViewport,
    val fills: List<MotionMapFill>,
    val fallbacks: List<MotionMapFallbackEntry>,
    val pins: List<Pair<String, Pair<Float, Float>>>,
    val traces: List<MotionMapTrace>,
    val labels: List<MotionMapPlacedLabel>,
    val droppedPins: Int,
    val droppedRoutes: Int,
) {
    /** Stable one-line-per-element text form used by frame goldens. */
    fun signature(): String = buildString {
        append("zoom=").append(fmt(viewport.zoom)).append(" tx=").append(fmt(viewport.translateX)).append(" ty=").append(fmt(viewport.translateY)).append('\n')
        fills.forEach { append("fill ").append(it.key).append(' ').append(it.alphaPermille).append(" rings=").append(it.ringIndices.size).append('\n') }
        fallbacks.forEach { append("fallback ").append(it.key).append(' ').append(it.kind).append(' ').append(it.alphaPermille).append('\n') }
        pins.forEach { append("pin ").append(it.first).append('\n') }
        traces.forEach { append("trace ").append(it.id).append(" points=").append(it.strokes.sumOf { s -> s.size }).append('\n') }
        labels.forEach { append("label ").append(it.id).append(" '").append(it.text).append("'\n") }
    }

    private fun fmt(v: Float): String = ((v * 100f).toInt() / 100f).toString()
}

internal object MotionMapModel {
    const val CAMERA_END_PERMILLE = 300
    const val MIN_FIT_SPAN_DEGREES = 6.0
    private const val CHAR_WIDTH_FACTOR = 0.56f
    private const val LABEL_HEIGHT_FACTOR = 1.25f
    private const val MIN_LABEL_CHARS = 3

    /** Rings by atlas key, in atlas order; index into [rings] is stable and is what [MotionMapFill.ringIndices] refers to. */
    private fun index(rings: List<WorldMapRing>): Map<String, List<Int>> {
        val map = LinkedHashMap<String, MutableList<Int>>()
        rings.forEachIndexed { i, r -> map.getOrPut(r.countryKey) { mutableListOf() }.add(i) }
        return map
    }

    fun frame(
        spec: MotionMapSpec,
        rings: List<WorldMapRing>,
        progressPermille: Int,
        viewportWidth: Float,
        viewportHeight: Float,
        labelPx: Float = 14f,
        offsetPinLabels: Boolean = false,
    ): MotionMapFrame {
        val p = progressPermille.coerceIn(0, 1000)
        val byKey = index(rings)
        val personal = spec.audience == MotionMapAudience.PERSONAL_AGGREGATE
        val allowDetail = !personal && !spec.redactNames
        val countries = spec.countries.distinctBy { it.key }

        val target = if (spec.fitToCountries) targetViewport(countries, byKey, rings, viewportWidth, viewportHeight) else WORLD
        val cameraT = smoothstep((p * 1000 / CAMERA_END_PERMILLE).coerceAtMost(1000))
        val viewport = lerp(WORLD, target, cameraT)

        // Sequential fills: country i owns an equal slice of the fill window that follows the camera move.
        val n = countries.size.coerceAtLeast(1)
        val window = 1000 - CAMERA_END_PERMILLE
        val fills = ArrayList<MotionMapFill>()
        val fallbacks = ArrayList<MotionMapFallbackEntry>()
        val alphas = HashMap<String, Int>()
        countries.forEachIndexed { i, c ->
            val start = CAMERA_END_PERMILLE + window * i / n
            val end = CAMERA_END_PERMILLE + window * (i + 1) / n
            val alpha = ((p - start) * 1000 / (end - start).coerceAtLeast(1)).coerceIn(0, 1000)
            if (alpha == 0) return@forEachIndexed
            alphas[c.key] = alpha
            val ringIdx = byKey[c.key]
            if (ringIdx != null) {
                fills += MotionMapFill(c.key, alpha, ringIdx)
            } else if (c.fallbackPoint != null && !spec.redactNames) {
                fallbacks += MotionMapFallbackEntry(c.key, MotionMapFallback.POINT, alpha, WorldMapProjection.project(c.fallbackPoint.longitude, c.fallbackPoint.latitude))
            } else {
                fallbacks += MotionMapFallbackEntry(c.key, MotionMapFallback.TEXT, alpha, null)
            }
        }

        val pins = if (allowDetail) spec.pins.map { it.id to WorldMapProjection.project(it.coordinate.longitude, it.coordinate.latitude) } else emptyList()
        val routeProgress = if (p <= CAMERA_END_PERMILLE) 0 else
            (p - CAMERA_END_PERMILLE) * 1000 / (1000 - CAMERA_END_PERMILLE)
        val traces = if (allowDetail) spec.routes.map { trace(it, routeProgress) } else emptyList()

        val candidates = ArrayList<Candidate>()
        if (!spec.redactNames) {
            countries.forEachIndexed { i, c ->
                val text = c.label ?: return@forEachIndexed
                val anchor = alphas[c.key]?.let { anchorOf(c, byKey[c.key], rings) } ?: return@forEachIndexed
                candidates += Candidate("country:${c.key}", text, anchor, rank = i)
            }
            if (allowDetail) spec.pins.forEachIndexed { i, pin ->
                val text = pin.label ?: return@forEachIndexed
                candidates += Candidate("pin:${pin.id}", text, WorldMapProjection.project(pin.coordinate.longitude, pin.coordinate.latitude), rank = countries.size + i)
            }
        }
        val labels = placeLabels(candidates, viewport, viewportWidth, viewportHeight, labelPx, if (offsetPinLabels) pins.map { it.second } else null)

        return MotionMapFrame(
            viewport, fills, fallbacks, pins, traces, labels,
            droppedPins = if (allowDetail) 0 else spec.pins.size,
            droppedRoutes = if (allowDetail) 0 else spec.routes.size,
        )
    }

    private val WORLD = FlightRouteViewport(1f, 0f, 0f)

    private fun smoothstep(permille: Int): Int {
        val t = permille.coerceIn(0, 1000)
        return (t.toLong() * t * (3000 - 2 * t) / 1_000_000L).toInt()
    }

    private fun lerp(a: FlightRouteViewport, b: FlightRouteViewport, permille: Int): FlightRouteViewport {
        val t = permille / 1000f
        return FlightRouteViewport(a.zoom + (b.zoom - a.zoom) * t, a.translateX + (b.translateX - a.translateX) * t, a.translateY + (b.translateY - a.translateY) * t)
    }

    private fun targetViewport(countries: List<MotionMapCountry>, byKey: Map<String, List<Int>>, rings: List<WorldMapRing>, w: Float, h: Float): FlightRouteViewport {
        val used = countries.flatMap { country -> framingRings(byKey[country.key].orEmpty().map { rings[it] }) }
        val points = ArrayList<GeoCoordinate>()
        for (c in countries) if (byKey[c.key] == null) c.fallbackPoint?.let { points += it }
        if (used.isEmpty() && points.isEmpty()) return WORLD
        val intervals = used.map { it.minLon.toDouble() to it.maxLon.toDouble() } + points.map { it.longitude to it.longitude }
        val (west, east) = minimalLongitudeArc(intervals)
        val minLat = minOf(used.minOfOrNull { it.minLat.toDouble() } ?: 90.0, points.minOfOrNull { it.latitude } ?: 90.0)
        val maxLat = maxOf(used.maxOfOrNull { it.maxLat.toDouble() } ?: -90.0, points.maxOfOrNull { it.latitude } ?: -90.0)
        // Tiny countries: never zoom past a readable minimum extent around their centre.
        val lonPad = ((MIN_FIT_SPAN_DEGREES - (east - west)) / 2.0).coerceAtLeast(0.0)
        val latPad = ((MIN_FIT_SPAN_DEGREES - (maxLat - minLat)) / 2.0).coerceAtLeast(0.0)
        val corners = listOf(
            WorldMapProjection.projectUnwrapped(west - lonPad, (minLat - latPad).coerceAtLeast(-90.0)),
            WorldMapProjection.projectUnwrapped(east + lonPad, (maxLat + latPad).coerceAtMost(90.0)),
        )
        return FlightRouteViewport.fitProjected(corners, w, h)
    }

    /**
     * Shortest arc of longitudes covering every interval, as (west, east) with east possibly above 180 so a group that
     * straddles the antimeridian (Fiji, Chukotka) stays compact. Found by cutting the circle at its widest empty gap.
     */
    internal fun minimalLongitudeArc(intervals: List<Pair<Double, Double>>): Pair<Double, Double> {
        if (intervals.isEmpty()) return 0.0 to 0.0
        val merged = ArrayList<Pair<Double, Double>>()
        for (iv in intervals.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && iv.first <= last.second) merged[merged.lastIndex] = last.first to maxOf(last.second, iv.second) else merged += iv
        }
        var bestGap = merged.first().first + 360.0 - merged.last().second
        var cut = -1
        for (i in 0 until merged.lastIndex) {
            val gap = merged[i + 1].first - merged[i].second
            if (gap > bestGap) { bestGap = gap; cut = i }
        }
        if (cut < 0) return merged.first().first to merged.last().second
        return merged[cut + 1].first to merged[cut].second + 360.0
    }

    internal fun trace(route: MotionMapRoute, progressPermille: Int): MotionMapTrace {
        val segments = FlightRouteGeometry.segments(route.origin, route.destination)
        val total = segments.sumOf { it.size }
        val routeProgress = progressPermille.coerceIn(0, 1000)
        var remaining = total * routeProgress / 1000
        val strokes = ArrayList<List<Pair<Float, Float>>>()
        for (seg in segments) {
            if (remaining <= 0) break
            val take = minOf(seg.size, remaining)
            remaining -= take
            strokes += seg.take(take).map { WorldMapProjection.project(it.longitude, it.latitude) }
        }
        return MotionMapTrace(route.id, strokes)
    }

    private fun anchorOf(c: MotionMapCountry, idx: List<Int>?, rings: List<WorldMapRing>): Pair<Float, Float>? {
        if (idx == null) return c.fallbackPoint?.let { WorldMapProjection.project(it.longitude, it.latitude) }
        // Largest ring wins so an overseas fragment never steals the label from the mainland.
        val main = idx.map { rings[it] }.maxByOrNull { it.spanDegrees } ?: return null
        return WorldMapProjection.project(((main.minLon + main.maxLon) / 2f).toDouble(), ((main.minLat + main.maxLat) / 2f).toDouble())
    }

    private class Candidate(val id: String, val text: String, val anchor: Pair<Float, Float>, val rank: Int)

    private fun placeLabels(
        candidates: List<Candidate>,
        v: FlightRouteViewport,
        w: Float,
        h: Float,
        px: Float,
        avoidPins: List<Pair<Float, Float>>?,
    ): List<MotionMapPlacedLabel> {
        val baseW = w
        val baseH = w / WorldMapProjection.ASPECT_RATIO
        val placed = ArrayList<MotionMapPlacedLabel>()
        val charW = px * if (avoidPins != null) 0.68f else CHAR_WIDTH_FACTOR
        val height = px * if (avoidPins != null) 1.4f else LABEL_HEIGHT_FACTOR
        val padding = if (avoidPins != null) px * 0.55f else 0f
        val pinGap = if (avoidPins != null) px * 0.4f else 0f
        val obstacles = avoidPins.orEmpty().map { (x, y) ->
            (x * baseW * v.zoom + v.translateX) to (y * baseH * v.zoom + v.translateY)
        }
        val maxWidth = w * 0.4f
        // Deterministic ranking: fill order, then id.
        for (c in candidates.sortedWith(compareBy({ it.rank }, { it.id }))) {
            val cx = c.anchor.first * baseW * v.zoom + v.translateX
            val cy = c.anchor.second * baseH * v.zoom + v.translateY
            if (cx < 0f || cx > w || cy < 0f || cy > h) continue
            val maxChars = ((maxWidth - padding) / charW).toInt()
            var text = c.text
            var truncated = false
            if (text.length > maxChars) {
                if (maxChars < MIN_LABEL_CHARS) continue
                text = text.take(maxChars - 1).trimEnd() + "…"
                truncated = true
            }
            val width = text.length * charW + padding
            if (width > w || height > h) continue
            val positions = if (avoidPins == null) {
                listOf((cx - width / 2f) to (cy - height / 2f))
            } else {
                listOf(
                    (cx + pinGap) to (cy - height / 2f),
                    (cx - pinGap - width) to (cy - height / 2f),
                    (cx - width / 2f) to (cy - pinGap - height),
                    (cx - width / 2f) to (cy + pinGap),
                    (cx + pinGap) to (cy + pinGap),
                    (cx - pinGap - width) to (cy - pinGap - height),
                )
            }
            val position = positions.asSequence().map { (x, y) ->
                x.coerceIn(0f, w - width) to y.coerceIn(0f, h - height)
            }.firstOrNull { (x, y) ->
                placed.none { o -> x < o.x + o.width + pinGap && o.x < x + width + pinGap &&
                    y < o.y + o.height + pinGap && o.y < y + height + pinGap } &&
                    obstacles.none { (px, py) -> px >= x - pinGap / 2 && px <= x + width + pinGap / 2 &&
                        py >= y - pinGap / 2 && py <= y + height + pinGap / 2 }
            } ?: continue
            placed += MotionMapPlacedLabel(c.id, text, position.first, position.second, width, height, truncated)
        }
        return placed
    }
}

package io.tripventory.compose.mappamundi

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.map.atlasPaletteFor
import kotlin.math.sqrt

private fun path(outlines: List<FloatArray>) = Path().apply {
    for (outline in outlines) {
        moveTo(outline[0], outline[1])
        for (i in 2 until outline.size step 2) lineTo(outline[i], outline[i + 1])
        close()
    }
}

/** The Equal Earth outline of the globe. */
private val globe by lazy {
    Path().apply {
        for (lat in -90..90 step 3) equalEarth(180.0, lat.toDouble()).let { (x, y) ->
            if (lat == -90) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
        }
        for (lat in 90 downTo -90 step 3) equalEarth(-180.0, lat.toDouble()).let { (x, y) -> lineTo(x.toFloat(), y.toFloat()) }
        close()
    }
}

private val graticule by lazy {
    Path().apply {
        for (lon in -150..150 step 30) for (lat in -90..90 step 5) equalEarth(lon.toDouble(), lat.toDouble()).let { (x, y) ->
            if (lat == -90) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
        }
        for (lat in -60..60 step 30) {
            val (left, y) = equalEarth(-180.0, lat.toDouble())
            moveTo(left.toFloat(), y.toFloat())
            lineTo(equalEarth(180.0, lat.toDouble()).first.toFloat(), y.toFloat())
        }
    }
}

/** Colours and unit-space brushes of one continent. Sizes are applied by transform, so shaders stay cached. */
internal class MappaInk(val color: Color, deep: Color) {
    val body = Brush.linearGradient(
        listOf(lerp(color, Color.White, 0.16f), color, lerp(deep, color, 0.80f)), start = Offset(-0.7f, -0.8f), end = Offset(0.7f, 0.8f)
    )
    val disc = Brush.linearGradient(
        listOf(lerp(deep, color, 0.56f), lerp(deep, color, 0.38f)), start = Offset(-0.6f, -0.8f), end = Offset(0.6f, 0.8f)
    )
    val side = lerp(deep, color, 0.42f)
    val edge = lerp(color, Color.White, 0.55f)
    val land = lerp(color, Color.White, 0.42f)
}

internal class MarkArt(
    val ink: MappaInk, val shape: MappaShape?, val path: Path?,
    val name: TextLayoutResult, val smallName: TextLayoutResult, val stackedName: TextLayoutResult?, val value: TextLayoutResult?,
)

/** The complete caption must fit both the country's label room and the actual drawing viewport. */
internal fun floatingCaptionFits(center: Offset, room: Float, width: Float, height: Float, viewport: Size): Boolean {
    val halfWidth = width / 2f
    val halfHeight = height / 2f
    return halfHeight < room && halfWidth <= sqrt(room * room - halfHeight * halfHeight) &&
        center.x - halfWidth >= 0f && center.x + halfWidth <= viewport.width &&
        center.y - halfHeight >= 0f && center.y + halfHeight <= viewport.height
}

/**
 * Prefer the richest readable caption, not a barely visible longer one. The
 * selected caption keeps its actual geometry fade and the common entry fade.
 * Candidates are requested lazily in rich-to-short order, never remeasured.
 */
internal inline fun <T : Any> preferredBubbleCaption(
    settled: Float,
    candidate: (Int) -> T?,
    reveal: (T) -> Float,
): T? {
    var fallback: T? = null
    var bestReveal = -1f
    for (index in 0..3) {
        val label = candidate(index) ?: continue
        val alpha = reveal(label)
        if (alpha >= settled * 0.85f) return label
        if (alpha > bestReveal) {
            fallback = label
            bestReveal = alpha
        }
    }
    return fallback
}

/** Everything the map needs, prepared once per layout. Drawing reads only the pose and the camera. */
internal class MappaArt private constructor(
    private val land: Path, private val coarseLand: Path, private val dots: List<Offset>, val items: Map<String, MarkArt>,
    private val sea: Brush, private val colors: Colors,
) {
    private class Colors(val line: Color, val land: Color, val coast: Color, val dot: Color, val text: Color, val shade: Color)

    /** [calm] fades the real map to a quiet memory of itself while its countries float above it. */
    fun DrawScope.drawWorld(origin: Offset, unit: Float, calm: Float, unvisited: Boolean) {
        val hairline = 1.dp.toPx() / unit
        withTransform({
            translate(origin.x, origin.y)
            scale(unit, unit, pivot = Offset.Zero)
        }) {
            drawPath(globe, sea)
            drawPath(graticule, colors.line, style = Stroke(hairline * 0.7f))
            val coast = if (unit <= COARSE_SCALE) coarseLand else land
            val rest = if (unvisited) 0.55f else 0.85f
            drawPath(coast, colors.land, alpha = 1f - rest * calm)
            drawPath(coast, colors.coast, alpha = 1f - rest * calm, style = Stroke(hairline * 0.6f))
            drawPath(globe, colors.line.copy(alpha = 0.42f), style = Stroke(hairline * 1.2f))
        }
        if (unvisited) dots.forEach { drawCircle(colors.dot, 1.dp.toPx(), origin + it * unit, alpha = 1f - 0.4f * calm) }
    }

    fun DrawScope.drawMarks(marks: List<MappaMark>, poses: List<MappaPose>, selected: String?, origin: Offset, unit: Float) {
        marks.forEachIndexed { i, mark ->
            val item = items.getValue(mark.country.key)
            val pose = poses[i]
            val center = origin + pose.center * unit
            val radius = pose.radius * unit
            val active = selected == mark.country.key
            if (radius <= 0f && mark.radius <= 0f) {
                drawCircle(if (active) colors.text else item.ink.color, 3.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
            } else country(item, pose, center, radius, unit, active)
        }
    }

    /** This overlay uses the actual viewport when selecting label positions, even during a cached pan. */
    fun DrawScope.drawFloatingLabels(marks: List<MappaMark>, poses: List<MappaPose>, origin: Offset, unit: Float) {
        val settled = poses.minOfOrNull { it.lift }?.let { ((it - 0.8f) / 0.2f).coerceIn(0f, 1f) } ?: return
        if (settled > 0f) floatingLabels(marks, poses, origin, unit, settled)
    }

    private fun DrawScope.country(item: MarkArt, pose: MappaPose, center: Offset, radius: Float, unit: Float, active: Boolean) {
        val label = if (pose.bubble < 1f) null else label(item, radius, ((pose.lift - 0.6f) / 0.4f).coerceIn(0f, 1f))
        if (pose.bubble > 0f && radius > 0f) {
            val plain = radius < 9.dp.toPx() && pose.lift == 1f
            withTransform({
                translate(center.x, center.y)
                scale(radius, radius, pivot = Offset.Zero)
            }) {
                if (plain) drawCircle(item.ink.color, 1f, Offset.Zero, alpha = pose.bubble)
                else drawCircle(item.ink.disc, 1f, Offset.Zero, alpha = pose.bubble)
            }
            val line = if (active) 2.5.dp.toPx() else 1.dp.toPx()
            drawCircle(if (active) colors.text else item.ink.color, (radius - line / 2).coerceAtLeast(0f), center,
                alpha = pose.bubble * if (active) 1f else 0.75f, style = Stroke(line))
            if (plain) return
        }
        outline(item, pose, center, radius, label?.reveal ?: 0f, unit, active)
        if (label != null) {
            var y = center.y + label.top
            for (line in label.lines) {
                drawText(line, color = colors.text, topLeft = Offset(center.x - line.size.width / 2f, y), alpha = label.reveal)
                y += line.size.height
            }
        }
    }

    /** The country itself: flat on the real map at first, then a thin slab with a lit edge or a bubble's emblem. */
    private fun DrawScope.outline(item: MarkArt, pose: MappaPose, center: Offset, radius: Float, caption: Float, unit: Float, active: Boolean) {
        val back = item.shape?.toWorld ?: return
        val path = item.path ?: return
        val lift = pose.lift
        val rest = 1f - lift
        val size = radius * (1f + (0.72f - 0.21f * caption - 1f) * pose.bubble)
        val matrix = Matrix()
        matrix.values[Matrix.ScaleX] = unit * back.xx * rest + size * lift
        matrix.values[Matrix.SkewX] = unit * back.xy * rest
        matrix.values[Matrix.ScaleY] = unit * back.yy * rest + size * lift
        val x = center.x + unit * (back.xx * back.mx + back.xy * back.my) * rest
        val y = center.y + unit * back.yy * back.my * rest - radius * 0.28f * caption
        val scale = matrix.values[Matrix.ScaleY]
        if (scale <= 0f) return
        fun at(drop: Float, block: DrawScope.() -> Unit) = withTransform({
            translate(x, y + drop)
            transform(matrix)
        }) { block() }
        val float = lift * (1f - pose.bubble)
        val slab = minOf(5.dp.toPx(), scale * 0.10f) * float
        if (slab > 0.5f) {
            at(slab * 2.2f) { drawPath(path, colors.shade, alpha = 0.45f) }
            val layers = (slab / 1.dp.toPx()).toInt().coerceAtLeast(1)
            for (layer in layers downTo 1) at(slab * layer / layers) { drawPath(path, item.ink.side) }
        }
        at(0f) {
            drawPath(path, item.ink.body)
            if (pose.bubble > 0f) drawPath(path, item.ink.land, alpha = pose.bubble)
            if (pose.bubble < 1f) {
                val width = (if (active) 2.5.dp else 0.9.dp).toPx() / scale
                drawPath(path, if (active) colors.text else item.ink.edge, alpha = 1f - pose.bubble,
                    style = Stroke(width, join = StrokeJoin.Round))
            }
        }
    }

    private class Label(val lines: List<TextLayoutResult>, val top: Float, val reveal: Float)

    /** The richest caption that fits under a bubble's emblem. It fades in over a short range while zooming. */
    private fun DrawScope.label(item: MarkArt, radius: Float, settled: Float): Label? {
        if (settled == 0f) return null
        val margin = 3.dp.toPx()
        fun fit(lines: List<TextLayoutResult>, start: Float = 0.24f): Label? {
            val height = lines.sumOf { it.size.height }
            val top = radius * start
            // Each line needs the chord at its lower edge.
            var y = top
            var spare = Float.POSITIVE_INFINITY
            for (line in lines) {
                y += line.size.height
                if (y >= radius) return null
                spare = minOf(spare, sqrt(radius * radius - y * y) - line.size.width / 2f - margin)
            }
            if (spare <= 1.dp.toPx() || height > radius * 0.68f) return null
            return Label(lines, top, ((spare - 1.dp.toPx()) / 1.dp.toPx()).coerceIn(0f, 1f) * settled)
        }
        return preferredBubbleCaption(settled, candidate = { index ->
            when (index) {
                0 -> item.value?.let { fit(listOf(item.name, it)) }
                1 -> fit(listOf(item.name))
                2 -> fit(listOf(item.smallName))
                else -> item.stackedName?.let { fit(listOf(it), 0.16f) }
            }
        }, reveal = { it.reveal })
    }

    /** Names sit inside an outline's roomiest part, or just outside where nothing else is in the way. */
    private fun DrawScope.floatingLabels(marks: List<MappaMark>, poses: List<MappaPose>, origin: Offset, unit: Float, alpha: Float) {
        val shown = marks.indices.filter { poses[it].bubble < 0.5f && poses[it].radius * unit > 9.dp.toPx() }
            .sortedByDescending { poses[it].radius }
        val taken = mutableListOf<Rect>()
        for (i in shown) {
            val item = items.getValue(marks[i].country.key)
            val shape = item.shape ?: continue
            val radius = poses[i].radius * unit
            val center = origin + poses[i].center * unit
            val room = shape.lobes[2] * radius - 1.dp.toPx()
            val middle = center + Offset(shape.lobes[0], shape.lobes[1]) * radius
            fun fits(lines: List<TextLayoutResult>): Boolean =
                floatingCaptionFits(middle, room, lines.maxOf { it.size.width }.toFloat(),
                    lines.sumOf { it.size.height }.toFloat(), size)
            val inside = listOfNotNull(
                item.value?.let { listOf(item.name, it) }, listOf(item.name), listOf(item.smallName), item.stackedName?.let { listOf(it) }
            ).firstOrNull(::fits)
            if (inside != null) {
                var y = middle.y - inside.sumOf { it.size.height } / 2f
                for (line in inside) {
                    drawText(line, color = colors.shade, topLeft = Offset(middle.x - line.size.width / 2f, y), alpha = alpha)
                    y += line.size.height
                }
                continue
            }
            val text = item.smallName
            val gap = 4.dp.toPx()
            val spot = listOf(center.y + shape.bottom * radius + gap * 1.8f, center.y + shape.top * radius - gap - text.size.height)
                .map { Rect(Offset(center.x - text.size.width / 2f, it), Size(text.size.width.toFloat(), text.size.height.toFloat())) }
                .firstOrNull { box -> box.left >= 0f && box.top >= 0f && box.right <= size.width && box.bottom <= size.height &&
                    taken.none { it.overlaps(box) } && marks.indices.none { covers(marks[it], poses[it], origin, unit, box) } }
                ?: continue
            taken += spot.inflate(gap)
            drawText(text, color = colors.text, topLeft = spot.topLeft, alpha = alpha * 0.92f,
                shadow = Shadow(colors.shade, Offset(0f, 1f), 6f))
        }
    }

    private fun covers(mark: MappaMark, pose: MappaPose, origin: Offset, unit: Float, box: Rect): Boolean {
        val lobes = items.getValue(mark.country.key).shape?.lobes ?: return false
        val radius = pose.radius * unit
        val center = origin + pose.center * unit
        if (center.x + radius < box.left || center.x - radius > box.right || center.y + radius < box.top || center.y - radius > box.bottom) return false
        for (i in lobes.indices step 3) {
            val x = center.x + lobes[i] * radius
            val y = center.y + lobes[i + 1] * radius
            val r = lobes[i + 2] * radius
            val dx = x - x.coerceIn(box.left, box.right)
            val dy = y - y.coerceIn(box.top, box.bottom)
            if (dx * dx + dy * dy < r * r) return true
        }
        return false
    }

    companion object {
        fun create(
            world: MappaWorld, marks: List<MappaMark>, inks: Map<String, MappaInk>, neutral: MappaInk,
            background: Color, text: Color, measure: (String, TextStyle) -> TextLayoutResult,
            type: Typography, values: Map<String, String>,
        ): MappaArt {
            val palette = atlasPaletteFor(darkTheme = true)
            val visited = marks.mapTo(hashSetOf()) { it.country.key }
            return MappaArt(
                land = path(world.outlines), coarseLand = path(world.outlines.map { it.coarse() }),
                dots = world.anchors.filterKeys { it !in visited }.values.map { Offset(it.x.toFloat(), it.y.toFloat()) },
                items = marks.associate { mark ->
                    val shape = world.shapes[mark.country.key]
                    val name = mark.country.name
                    val small = type.labelSmall.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    mark.country.key to MarkArt(
                        inks[mark.country.mappa?.continent] ?: neutral,
                        shape, shape?.let { path(it.outlines) },
                        measure(name, type.titleSmall.copy(fontWeight = FontWeight.Bold)), measure(name, small),
                        if (name.count { it == ' ' } == 1) measure(name.replace(' ', '\n'), small) else null,
                        values[mark.country.key]?.let { measure(it, type.labelSmall) }
                    )
                },
                sea = Brush.radialGradient(
                    listOf(lerp(palette.oceanTop, palette.graticule.copy(alpha = 1f), 0.16f), palette.oceanTop, palette.oceanBottom),
                    center = Offset(1f, 0.32f), radius = 1.05f
                ),
                colors = Colors(
                    line = palette.graticule, land = palette.unvisitedLand.copy(alpha = 0.72f),
                    coast = palette.border.copy(alpha = 0.55f), dot = text.copy(alpha = 0.5f), text = text, shade = background
                )
            )
        }
    }
}

@Composable
internal fun rememberMappaArt(world: MappaWorld, marks: List<MappaMark>, values: Map<String, String>): MappaArt {
    val theme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val palette = continentColors()
    val measurer = rememberTextMeasurer(cacheSize = 0)
    return remember(world, marks, values, theme, type, measurer) {
        val deep = atlasPaletteFor(darkTheme = true).oceanBottom
        MappaArt.create(
            world, marks, palette.mapValues { MappaInk(it.value, deep) }, MappaInk(theme.secondary, deep),
            theme.background, theme.onSurface,
            { text, style -> measurer.measure(text, style, softWrap = false) }, type, values
        )
    }
}

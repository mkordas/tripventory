package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.tripventory.compose.UiTextYearMap
import io.tripventory.compose.globe.GlobeFlag
import io.tripventory.compose.globe.drawGlobeFlag
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.shared.domain.wrapped.YearMapCountry
import io.tripventory.shared.domain.wrapped.YearMapStatus
import io.tripventory.shared.domain.wrapped.YearMapTimeline
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws any moment of "My year on the map" from its absolute time. The preview, the cover and the MP4 all call [draw], in
 * units of a picture 1080 wide and 1920 high. Nothing here knows more than the already redacted film.
 */
internal class YearMapPainter(
    private val script: YearMapScript, private val words: YearMapWords, private val measurer: TextMeasurer, private val fonts: TravelFilmFonts,
    private val mark: ImageBitmap?,
) {
    private val film = script.film
    private val timeline = script.timeline
    private val geometry = script.geometry
    private val scope = CanvasDrawScope()
    private val year = YearMapDigits.cut(film.year, 42f, 396f, 996f, 34f)
    /** The widest stroke must carry every edge past the corners of the picture. */
    private val most = (maxOf(year.pivot.getDistance(), (Offset(W, H) - year.pivot).getDistance(), (Offset(W, 0f) - year.pivot).getDistance(),
        (Offset(0f, H) - year.pivot).getDistance()) * 1.05f) / year.radius
    /** Paper with the year cut out of it, far larger than the picture, so it still covers when it is small. */
    private val paper = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(-W, -H, 2 * W, 2 * H)); addPath(year.path) }
    private val texts = HashMap<String, TextLayoutResult>()
    private val starts = timeline.moments.mapTo(hashSetOf()) { it.settledMicros }
    /** In a quick row each country flashes once with its name, so the eye finds it. */
    private val called = timeline.moments.filter { timeline.brisk || it.again }.groupBy({ it.country.key }, { it.settledMicros - 120_000 })

    fun draw(canvas: Canvas, target: Size, micros: Long, reduced: Boolean = false) {
        // Text is set in units of the picture, so every size of the output has the same lines.
        scope.draw(Density(1f, 1f), LayoutDirection.Ltr, canvas, target) { picture(micros, reduced) }
    }

    /** The standing last picture as an image of its own, at the size that Instagram shows. */
    fun cover(micros: Long): ImageBitmap = ImageBitmap(W.toInt(), H.toInt()).also { draw(Canvas(it), Size(W, H), micros) }

    fun DrawScope.picture(micros: Long, reduced: Boolean) {
        scale(size.width / W, size.height / H, Offset.Zero) {
            val camera = script.camera(micros, reduced)
            val opened = if (reduced) 1f else script.opened(micros, most)
            val cover = coverShare(micros, reduced)
            drawMap(camera, micros, cover)
            drawWords(micros)
            if (reduced) { if (cover > 0f) drawPaper(1f, cover) }
            else if (opened < most) { drawPaper(opened, 1f); drawLoopLine(camera, micros) }
            if (cover > 0f) drawOpening(if (reduced) cover else openingWords(micros))
        }
    }

    /** 1 while the year shows its finished map, in the first and the last picture; 0 while the story runs. */
    private fun coverShare(micros: Long, reduced: Boolean): Float = max(1 - ramp(micros, timeline.openMicros - 650_000, 550_000), ramp(micros, timeline.closeMicros, if (reduced) 450_000 else 250_000))
    private fun openingWords(micros: Long): Float = max(1 - ramp(micros, 620_000, 260_000), ramp(micros, timeline.totalMicros - 260_000, 260_000))

    // region Map

    private fun DrawScope.drawMap(camera: YearMapCamera, micros: Long, cover: Float) {
        drawRect(Brush.verticalGradient(listOf(lerp(P.inkLight, P.windowTop, cover), lerp(P.ocean, P.windowTop, cover), lerp(P.ink, P.windowBottom, cover)), 0f, H), size = PICTURE)
        val matrix = camera.matrix()
        // Light lies over the region that the film is about: where the camera looks, and over the countries of the year on the whole world.
        val lit = lerp(Offset(540f, camera.focusY.toFloat()), yearCenter?.let(matrix::map) ?: Offset(540f, camera.focusY.toFloat()), worldly(camera))
        val pixel = (1 / camera.scale).toFloat()
        val close = ((camera.scale - script.world.scale) / 900).coerceIn(0.0, 1.0).toFloat()
        val view = visible(matrix)
        val world = geometry.world(camera.scale, view)
        withTransform({ transform(matrix) }) {
            drawPath(geometry.graticule, P.graticule.copy(alpha = 0.10f), style = Stroke(1.6f * pixel))
            // Relief: a shadow away from the light, a lit coast towards it.
            translate((2.5f + 7 * close) * pixel, (3.5f + 10 * close) * pixel) { for (tile in world) drawPath(tile.path, Color.Black.copy(alpha = 0.34f)) }
            for (tile in world) drawPath(tile.outline, P.coast.copy(alpha = 0.75f), style = Stroke((1.4f + 3.2f * close) * pixel, join = StrokeJoin.Round))
            for (tile in world) drawPath(tile.path, lerp(P.land, P.windowLand, cover))
            for (tile in world) drawPath(tile.outline, P.ink.copy(alpha = 0.42f + 0.15f * close), style = Stroke((0.7f + 0.7f * close) * pixel, join = StrokeJoin.Round))
        }
        // It falls on the land and the sea alike, so a coast does not drown where the picture is brightest. Only its own circle is painted.
        val glow = Rect(lit, LIGHT).intersect(Rect(Offset.Zero, PICTURE))
        if (!glow.isEmpty) drawRect(Brush.radialGradient(0f to P.light.copy(alpha = 0.31f), 0.35f to P.light.copy(alpha = 0.155f), 1f to Color.Transparent, center = lit, radius = LIGHT), glow.topLeft, glow.size)
        withTransform({ transform(matrix) }) {
            // From afar a soft light lifts the smaller countries of the year off the quiet land around them; a large one needs none.
            for (land in geometry.order) {
                val country = byKey.getValue(land.key)
                if (!country.status.inYear || close > 0.6f || land.piece * camera.scale > 110) continue
                drawPath(land.shape(camera.scale).outline, color(country.status).copy(alpha = 0.26f * (1 - close / 0.6f) * fill(country, micros, cover)), style = Stroke(16f * pixel, join = StrokeJoin.Round))
            }
            for (land in geometry.order) if (land.bounds.overlaps(view)) drawCountry(land, land.shape(camera.scale), pixel, close, micros, cover)
        }
        drawMarks(matrix, camera, micros, cover)
        drawStamps(matrix, camera, micros)
    }

    private val byKey = film.countries.associateBy { it.key }
    private val yearCenter: Offset? = film.visited.mapNotNull { geometry.lands[it.key]?.center }.takeIf { it.isNotEmpty() }?.let { all -> Offset(all.map { it.x }.average().toFloat(), all.map { it.y }.average().toFloat()) }
    private fun worldly(camera: YearMapCamera): Float = (1 - (camera.scale / script.world.scale - 1) / 1.2).coerceIn(0.0, 1.0).toFloat()

    private fun fill(country: YearMapCountry, micros: Long, cover: Float): Float =
        if (!country.status.inYear) 1f else max(cover, timeline.fill(country.key, micros))

    private fun DrawScope.drawCountry(land: YearMapLand, shape: YearMapShape, pixel: Float, close: Float, micros: Long, cover: Float) {
        val country = byKey.getValue(land.key)
        val color = color(country.status)
        val amount = fill(country, micros, cover)
        if (amount <= 0f) return
        if (cover > 0f || amount >= 1f) drawPath(shape.path, color.copy(alpha = if (cover > 0f) max(cover, timeline.fill(country.key, micros)).coerceIn(0f, 1f).let { if (country.status.inYear) it else 1f } else 1f))
        else {
            // The colour runs in from the coast: a growing edge, kept inside the country.
            val reach = min(land.bounds.width, land.bounds.height) * 0.62f
            clipPath(shape.path) {
                drawPath(shape.path, color.copy(alpha = 0.25f * soft(amount)))
                drawPath(shape.path, color, style = Stroke(2 * reach * soft(amount), join = StrokeJoin.Round))
            }
        }
        pulse(country, micros).takeIf { it > 0f }?.let { drawPath(shape.path, Color.White.copy(alpha = 0.38f * it)) }
        // Borders between coloured neighbours. Each kind also has an edge of its own, which stays on the poster and in a grey copy:
        // a light one inside a return, a dashed dark one inside a visit without certain history, a thin light one around the past.
        drawPath(shape.outline, P.ink.copy(alpha = 0.62f * amount), style = Stroke((1.1f + 1.3f * close) * pixel, join = StrokeJoin.Round))
        when (country.status) {
            // Never so wide that it fills a narrow country.
            YearMapStatus.RETURN -> clipPath(shape.path) { drawPath(shape.outline, P.returningEdge.copy(alpha = amount), style = Stroke(min(3.4f + 8f * close, max(3.4f, land.piece / pixel * 0.04f)) * pixel, join = StrokeJoin.Round)) }
            YearMapStatus.VISITED -> clipPath(shape.path) {
                val dash = (4f + 12f * close) * pixel
                drawPath(shape.outline, P.ink.copy(alpha = 0.85f * amount), style = Stroke((3.4f + 8f * close) * pixel, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))))
            }
            YearMapStatus.EARLIER -> drawPath(shape.outline, P.earlierEdge.copy(alpha = 0.55f), style = Stroke((0.8f + 1.2f * close) * pixel, join = StrokeJoin.Round))
            YearMapStatus.NEW -> Unit
        }
    }

    private fun pulse(country: YearMapCountry, micros: Long): Float {
        fun glow(start: Long?, length: Float) = start?.let { sin(((micros - it) / length).coerceIn(0f, 1f) * PI).toFloat() } ?: 0f
        return max(glow(timeline.pulses[country.key], 620_000f), called[country.key]?.maxOf { glow(it, if (timeline.brisk) 480_000f else 900_000f) } ?: 0f)
    }

    private class Mark(val country: YearMapCountry, val at: Offset, val shown: Float, var r: Float)

    /**
     * Islands and very small countries get a mark at their true place; the land itself is never enlarged. Marks that would touch
     * become smaller instead of moving, so crowded islands stay apart and where they are.
     */
    private fun DrawScope.drawMarks(matrix: Matrix, camera: YearMapCamera, micros: Long, cover: Float) {
        val marks = geometry.order.mapNotNull { land ->
            val country = byKey.getValue(land.key)
            val limit = if (country.status.inYear) 26f else 8f
            val shown = (1 - (land.piece * camera.scale.toFloat() - limit) / limit).coerceIn(0f, 1f) * fill(country, micros, cover)
            if (shown <= 0f) null else Mark(country, matrix.map(land.center), shown, if (country.status.inYear) 15f + 4f * pulse(country, micros) else 5.5f)
        }
        for (i in marks.indices) for (j in 0 until i) {
            val (a, b) = marks[i] to marks[j]
            val space = (a.at - b.at).getDistance() - 3f
            if (space < a.r + b.r) {
                // The past gives way to the year.
                val least = { m: Mark -> if (m.country.status.inYear) 6.5f else 2.5f }
                val share = space * a.r / (a.r + b.r)
                a.r = min(a.r, max(share, least(a))); b.r = min(b.r, max(space - share, least(b)))
            }
        }
        for (mark in marks.sortedBy { it.country.status.inYear }) {
            val r = mark.r
            drawCircle(P.ink.copy(alpha = 0.72f * mark.shown), r + 2.4f, mark.at)
            drawSign(mark.at, r, mark.country.status, mark.shown)
        }
    }

    /** The signs of the map and of the words: new is a ring around a full point, a return a full point with a light edge, an uncertain visit an open ring. */
    private fun DrawScope.drawSign(at: Offset, r: Float, status: YearMapStatus, alpha: Float) {
        val color = color(status).copy(alpha = alpha)
        val line = (r * 0.22f).coerceAtLeast(1.4f)
        when (status) {
            YearMapStatus.NEW -> { drawCircle(color, r - line / 2, at, style = Stroke(line)); drawCircle(color, r * 0.52f, at) }
            YearMapStatus.RETURN -> { drawCircle(color, r, at); drawCircle(P.returningEdge.copy(alpha = alpha), r - line / 2, at, style = Stroke(line)) }
            YearMapStatus.VISITED -> drawCircle(color, r - line, at, style = Stroke(line * 2))
            YearMapStatus.EARLIER -> drawCircle(P.earlierEdge.copy(alpha = alpha), r * 0.55f, at)
        }
    }

    /** One press of a stamp around a first visit; gold only for a milestone that was really reached. */
    private fun DrawScope.drawStamps(matrix: Matrix, camera: YearMapCamera, micros: Long) {
        for (moment in timeline.moments) {
            val start = moment.settledMicros - 60_000
            val land = geometry.lands[moment.country.key] ?: continue
            val gone = 1 - ramp(micros, moment.endMicros - 80_000, 220_000)
            if (moment.country.status != YearMapStatus.NEW) {
                // No stamp for a return. Among large neighbours a very small one still needs a pointer: one plain, thin ring.
                val seen = soft(ramp(micros, start, YearMapTimeline.STAMP)) * gone
                if ((timeline.brisk || moment.again) && seen > 0f && land.piece * camera.scale < 52) {
                    drawCircle(P.ink.copy(alpha = 0.7f * seen), 46f, matrix.map(land.center), style = Stroke(13f))
                    drawCircle(P.returningEdge.copy(alpha = seen), 46f, matrix.map(land.center), style = Stroke(5f))
                }
                continue
            }
            stamp(matrix.map(land.center), stampRadius(land, camera), ramp(micros, start, YearMapTimeline.STAMP), gone, if (film.milestone?.key == moment.country.key) P.milestone else P.freshEdge)
        }
        film.milestone?.let { m ->
            val land = geometry.lands[m.key] ?: return@let
            val start = milestoneStart
            stamp(matrix.map(land.center), stampRadius(land, camera).coerceIn(34f, 150f), ramp(micros, start, YearMapTimeline.STAMP), 1 - ramp(micros, timeline.finaleMicros - 420_000, 220_000), P.milestone)
        }
    }

    private fun stampRadius(land: YearMapLand, camera: YearMapCamera): Float =
        ((if (land.small) land.body else land.main).let { Offset(it.width, it.height) }.getDistance() * camera.scale.toFloat() / 2 * 0.92f + 26f).coerceIn(64f, 282f)

    private fun DrawScope.stamp(at: Offset, radius: Float, pressed: Float, left: Float, color: Color) {
        val alpha = soft(pressed) * left
        if (alpha <= 0f) return
        val r = radius * (1.22f - 0.22f * soft(pressed))
        drawCircle(color.copy(alpha = 0.95f * alpha), r, at, style = Stroke(6.5f))
        drawCircle(color.copy(alpha = 0.55f * alpha), r - 15f, at, style = Stroke(2.2f))
    }

    private val milestoneStart get() = timeline.overviewMicros + 1_000_000L

    private fun visible(matrix: Matrix): Rect {
        val back = Matrix(matrix.values.copyOf()).apply { invert() }
        return back.map(Rect(-20f, -20f, W + 20f, H + 20f))
    }

    private fun color(status: YearMapStatus) = when (status) {
        YearMapStatus.NEW -> P.fresh
        YearMapStatus.RETURN -> P.returning
        YearMapStatus.VISITED -> P.visited
        YearMapStatus.EARLIER -> P.earlier
    }

    // endregion
    // region Paper

    private fun DrawScope.drawPaper(opened: Float, alpha: Float) {
        // The point inside the widest stroke stays in place while everything around it leaves the picture.
        withTransform({ scale(opened, opened, year.pivot) }) {
            val near = (1 - (opened - 1) / 2.5f).coerceIn(0f, 1f)
            if (near > 0f) clipPath(year.path) {
                // The thickness of the paper: a soft shadow along the edge that faces the light.
                for (i in 1..7) translate(1.6f * i, 2.2f * i) { drawPath(paper, Color.Black.copy(alpha = 0.085f * near * alpha)) }
            }
            drawPath(paper, Brush.verticalGradient(listOf(P.inkLight, P.ink, P.ink), 0f, H), alpha)
            if (near > 0f) drawPath(year.path, P.returningEdge.copy(alpha = 0.34f * near * alpha), style = Stroke(2f))
        }
    }

    /**
     * The coast that leaves the year: the outline of the first country of the film, drawn over the paper as well. It is the same
     * geometry under the same camera, so it becomes the real coast when the paper opens, and returns to the year in the end.
     */
    private fun DrawScope.drawLoopLine(camera: YearMapCamera, micros: Long) {
        val land = timeline.moments.firstOrNull()?.let { geometry.lands[it.country.key] } ?: return
        val (edge, glow) = if (timeline.moments.first().country.status == YearMapStatus.RETURN) P.returningEdge to P.returning else P.freshEdge to P.fresh
        val alpha = max(1 - ramp(micros, timeline.openMicros - 250_000, 250_000), ramp(micros, timeline.closeMicros + 180_000, 200_000))
        if (alpha <= 0f) return
        val matrix = camera.matrix()
        val pixel = (1 / camera.scale).toFloat()
        withTransform({ transform(matrix) }) {
            drawPath(land.coast, glow.copy(alpha = 0.22f * alpha), style = Stroke(13f * pixel, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(land.coast, edge.copy(alpha = alpha), style = Stroke(4.2f * pixel, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    private fun DrawScope.drawOpening(alpha: Float) = center(text(words.opening(film), 62f, FontWeight.Bold, P.type, WIDTH), 330f, alpha)

    // endregion
    // region Words

    private fun DrawScope.drawWords(micros: Long) {
        val open = min(ramp(micros, timeline.openMicros - 200_000, 300_000), 1 - ramp(micros, timeline.closeMicros, 320_000))
        if (open <= 0f) return
        val finale = ramp(micros, timeline.finaleMicros, 420_000)
        // The words leave first; only the map goes back into the year.
        val closing = 1 - ramp(micros, timeline.closeMicros, 180_000)
        // Quiet ground for the words, top and bottom; the map stays clean between them.
// In a quick row coloured countries of the same region may lie right behind the words, so the ground reaches below the month.
        val (deep, reach) = if (timeline.brisk) 0.80f to TOP_SHADE + 60f else 0.58f to TOP_SHADE
        drawRect(Brush.verticalGradient(0f to P.ink.copy(alpha = 0.94f * open), deep to P.ink.copy(alpha = 0.74f * open), 1f to Color.Transparent, startY = 0f, endY = reach), size = Size(W, reach))
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.19f to P.ink.copy(alpha = 0.74f * open), 1f to P.ink.copy(alpha = 0.97f * open), startY = BOTTOM_SHADE, endY = H), Offset(0f, BOTTOM_SHADE), Size(W, H - BOTTOM_SHADE))
        drawFigure(micros, open * closing, soft(finale))
        for (moment in timeline.moments) {
            // In a quick row a name changes in the same frame as the figure; two names never lie over each other.
            val alpha = if (!timeline.brisk) min(ramp(micros, moment.settledMicros + 120_000, 180_000), 1 - ramp(micros, moment.endMicros - 40_000, 160_000))
                else if (micros < moment.settledMicros) 0f else min(0.5f + ramp(micros, moment.settledMicros, 120_000), if (moment.endMicros in starts) (if (micros < moment.endMicros) 1f else 0f) else 1 - ramp(micros, moment.endMicros - 140_000, 140_000)).coerceAtMost(1f)
            if (alpha > 0f) drawName(moment.country, alpha)
        }
        drawDiscovery(micros)
        if (finale > 0f) drawPoster(finale * closing)
    }

    /** The running figure. It becomes the middle of the poster and only makes room for the others there. */
    private fun DrawScope.drawFigure(micros: Long, alpha: Float, arrived: Float) {
        val n = timeline.countAt(micros).let { if (micros >= timeline.finaleMicros) film.inYear else it }
        // The count begins with the first country, never with a zero.
        if (n == 0) return
        val shown = alpha * ramp(micros, if (film.figuresOnly) timeline.openMicros else timeline.reveals.values.min() + timeline.fillMicros, 160_000)
        val size = 1 + (poster.size - 1) * arrived
        withTransform({
            translate((poster.middle.x - 540f) * arrived, (poster.middle.y - FIGURE) * arrived)
            scale(size, size, Offset(540f, FIGURE))
        }) {
            center(figure(n.toString(), 250f, P.type), FIGURE, shown)
            center(text(words.noun(n), LABEL, FontWeight.Bold, P.type, WIDTH), FIGURE + 60f, shown)
            center(text(words.thisYear, LABEL, FontWeight.Bold, P.type, WIDTH), FIGURE + 112f, shown)
        }
    }

    private fun DrawScope.drawName(country: YearMapCountry, alpha: Float) {
        val flag = GlobeFlag.of(country.flagEmoji, country.key, null)
        val label = words.status(country.status)?.let { text(it, 44f, FontWeight.Bold, color(country.status), WIDTH) }
        val flagWidth = if (flag != null) 92f else 0f
        val labelWidth = if (label != null) 42f + label.size.width else 0f
        val space = if (flag != null && label != null) 28f else 0f
        var x = 540f - (flagWidth + space + labelWidth) / 2
        if (flag != null) { drawGlobeFlag(flag, Rect(x, 252f, x + 92f, 321f), measurer, fonts.flags, alpha); x += flagWidth + space }
        if (label != null) {
            drawSign(Offset(x + 14f, 286f), 14f, country.status, alpha)
            put(label, x + 42f, 302f, alpha)
        }
        name(words.country(country.key), alpha)
        country.month?.let { center(text(words.month(it), 48f, FontWeight.Medium, if (timeline.brisk) P.type else P.quietType, WIDTH), 504f, alpha) }
    }

    /** Long names of territories take two lines instead of shrinking until nobody can read them. */
    private fun DrawScope.name(value: String, alpha: Float) {
        val one = fitted(value, NAME_SIZES, WIDTH)
        if (one.layoutInput.style.fontSize.value >= NAME_SIZES.last() * 0.9f || ' ' !in value) { center(one, 436f, alpha); return }
        val cuts = value.indices.filter { value[it] == ' ' }
        val cut = cuts.minBy { kotlin.math.abs(it - value.length / 2) }
        center(fitted(value.substring(0, cut), listOf(64f, 56f, 48f), WIDTH), 388f, alpha)
        center(fitted(value.substring(cut + 1), listOf(64f, 56f, 48f), WIDTH), 452f, alpha)
    }

    /** One true highlight while the whole pattern shows: a round number of countries, or the month with the most first visits. */
    private fun DrawScope.drawDiscovery(micros: Long) {
        val alpha = min(ramp(micros, milestoneStart, 220_000), 1 - ramp(micros, timeline.finaleMicros - 420_000, 220_000))
        if (alpha <= 0f) return
        val milestone = film.milestone
        val (small, large, color) = when {
            milestone != null -> Triple(words.text(UiTextYearMap.MILESTONE, milestone.number), words.country(milestone.key), P.milestone)
            film.peakMonth != null -> Triple(words.text(UiTextYearMap.PEAK), words.month(film.peakMonth!!), P.fresh)
            else -> return
        }
        center(text(small, 54f, FontWeight.Bold, color, WIDTH), 306f, alpha)
        name(large, alpha)
    }

    /** Where the figures of the last picture stand. Everything is measured before anything is placed, so the group is centred as a whole. */
    private class Poster(val middle: Offset, val size: Float, val stacked: Boolean, val sides: List<Pair<YearMapFigure, Float>>)

    private val poster: Poster by lazy {
        val all = words.figures(film)
        val main = all.first()
        val left = all.firstOrNull { it.role == YearMapFigure.Role.NEW }
        val right = all.firstOrNull { it.role == YearMapFigure.Role.TOTAL }
        val mainWidth = maxOf(figure(main.shown, 250f, P.type).size.width, text(words.noun(main.value), LABEL, FontWeight.Bold, P.type, WIDTH).size.width, text(words.thisYear, LABEL, FontWeight.Bold, P.type, WIDTH).size.width).toFloat()
        fun side(f: YearMapFigure?) = f?.let { max(figure(it.shown, SIDE, P.type).size.width, text(it.label, LABEL, FontWeight.Medium, P.quietType, WIDTH).size.width).toFloat() } ?: 0f
        val (l, r) = side(left) to side(right)
        when {
            left == null && right == null -> Poster(Offset(540f, FIGURE), 1f, false, emptyList())
            else -> {
                // With both neighbours the main figure keeps the middle; with one the pair shares it.
                val both = left != null && right != null
                val step = mainWidth / 2 + GAP + max(l, r) / 2
                val extent = if (both) 2 * step + max(l, r) else mainWidth + GAP + l + r
                val size = min(1f, ROOM / extent)
                if (size < 0.72f) Poster(Offset(540f, 1200f), 0.84f, true, listOfNotNull(left, right).map { it to 0f })
                else {
                    val x = if (both) 540f else if (left != null) 540f + (l + GAP) / 2 * size else 540f - (r + GAP) / 2 * size
                    Poster(Offset(x, FIGURE), size, false, listOfNotNull(left?.let { it to x - step * size }, right?.let { it to x + step * size }))
                }
            }
        }
    }

    /** The whole world beside a region: where on Earth the year happened. Drawn from the same outlines and with the same signs. */
    private fun DrawScope.drawInset(alpha: Float) {
        val box = Rect(112f, 926f, 364f, 1058f)
        val edge = CornerRadius(18f)
        val clip = Path().apply { addRoundRect(RoundRect(box, edge)) }
        val scale = (box.width - 14f) / (2 * YearMapProjection.HALF_WIDTH)
        val matrix = Matrix().apply { translate(box.center.x, box.center.y + 0.30f * scale); scale(scale, scale) }
        drawPath(clip, P.ink.copy(alpha = 0.92f * alpha))
        clipPath(clip) {
            withTransform({ transform(matrix) }) {
                for (tile in geometry.world(0.0, Rect(-9f, -9f, 9f, 9f))) drawPath(tile.path, P.coast.copy(alpha = 0.62f * alpha))
                for (land in geometry.order) drawPath(land.shape(0.0).path, color(byKey.getValue(land.key).status).copy(alpha = alpha))
            }
            yearCenter?.let { drawCircle(P.type.copy(alpha = alpha), 15f, matrix.map(it), style = Stroke(3f)) }
        }
        drawRoundRect(P.light.copy(alpha = 0.55f * alpha), box.topLeft, box.size, edge, style = Stroke(2f))
    }

    /** Where the figures with their labels stand on the last picture, for checks of collisions and margins. */
    internal fun posterBoxes(): List<Rect> {
        val all = words.figures(film)
        fun label(value: String, weight: FontWeight) = text(value, LABEL, weight, P.type, WIDTH).size.width.toFloat()
        fun box(x: Float, baseline: Float, width: Float, high: Float, low: Float) = Rect(x - width / 2, baseline - high, x + width / 2, baseline + low)
        val main = all.first()
        val k = poster.size
        val wide = maxOf(figure(main.shown, 250f, P.type).size.width.toFloat(), label(words.noun(main.value), FontWeight.Bold), label(words.thisYear, FontWeight.Bold))
        val first = box(poster.middle.x, poster.middle.y, wide * k, 180f * k, 124f * k)
        if (!poster.stacked) return listOf(first) + poster.sides.map { (f, x) -> box(x, FIGURE, max(figure(f.shown, SIDE, P.type).size.width.toFloat(), label(f.label, FontWeight.Medium)) * k, 98f * k, 72f * k) }
        val widths = poster.sides.map { (f, _) -> figure(f.shown, 84f, P.type).size.width + 14f + text(f.label, 44f, FontWeight.Medium, P.type, WIDTH).size.width }
        val fit = min(1f, ROOM / (widths.sum() + 56f * (widths.size - 1)))
        var x = 540f - (widths.sum() + 56f * (widths.size - 1)) / 2 * fit
        return listOf(first) + widths.map { w -> Rect(x, ROW - 62f, x + w * fit, ROW + 14f).also { x += (w + 56f) * fit } }
    }

    private fun DrawScope.drawPoster(alpha: Float) {
        if (script.regional) drawInset(alpha)
        // "2027 so far" is longer than a year and still has to say so in full. Its top stays inside a 4:5 crop of the cover.
        val head = words.year(film)
        center(if (film.ongoing) fitted(head, listOf(112f, 96f, 80f, 66f), WIDTH) else figure(head, 166f, P.type), 426f, alpha)
        center(text(words.text(if (film.onlyReturns) UiTextYearMap.RETURNS_TITLE else UiTextYearMap.TITLE), 48f, FontWeight.Medium, P.quietType, WIDTH), 486f, alpha)
        fun ink(f: YearMapFigure) = if (f.role == YearMapFigure.Role.NEW) P.fresh else P.type
        fun quiet(f: YearMapFigure) = if (f.role == YearMapFigure.Role.NEW) P.fresh else P.quietType
        if (poster.stacked) {
            val parts = poster.sides.map { (f, _) -> figure(f.shown, 84f, ink(f)) to text(f.label, 44f, FontWeight.Medium, quiet(f), WIDTH) }
            val wide = parts.sumOf { (n, t) -> n.size.width + 14 + t.size.width } + 56f * (parts.size - 1)
            val fit = min(1f, ROOM / wide)
            var x = 540f - wide / 2
            withTransform({ scale(fit, fit, Offset(540f, ROW)) }) {
                for ((n, t) in parts) {
                    put(n, x, ROW, alpha); x += n.size.width + 14f
                    put(t, x, ROW, alpha); x += t.size.width + 56f
                }
            }
        } else for ((f, x) in poster.sides) withTransform({ scale(poster.size, poster.size, Offset(x, FIGURE)) }) {
            center(figure(f.shown, SIDE, ink(f)), FIGURE, alpha, x)
            center(text(f.label, LABEL, FontWeight.Medium, quiet(f), WIDTH), FIGURE + 60f, alpha, x)
        }
        val name = measured("sign") { measurer.measure(TravelFilmPainter.WORDMARK, TextStyle(color = P.type, fontSize = 44.sp, fontWeight = FontWeight.Black, fontFamily = fonts.display, letterSpacing = (-0.03f).em), softWrap = false, density = UNIT) }
        val start = 540f - (62f + 16f + name.size.width) / 2
        mark?.let { drawImage(it, dstOffset = IntOffset(start.toInt(), 1440), dstSize = IntSize(62, 59), alpha = alpha, filterQuality = FilterQuality.High) }
        put(name, start + 78f, 1486f, alpha)
    }

    // endregion
    // region Type

    private fun measured(key: String, make: () -> TextLayoutResult): TextLayoutResult = texts.getOrPut(key, make)

    private fun text(value: String, size: Float, weight: FontWeight, color: Color, width: Float): TextLayoutResult = texts.getOrPut("$value|$size|${weight.weight}|${color.value}") {
        measurer.measure(value, TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text, letterSpacing = (-0.01f).em),
            TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = width.toInt()), density = UNIT)
    }

    /** Figures of one width, so a running number does not shake. */
    private fun figure(value: String, size: Float, color: Color): TextLayoutResult = texts.getOrPut("#$value|$size|${color.value}") {
        measurer.measure(value, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.Black, fontFamily = fonts.display, letterSpacing = (-0.03f).em,
            fontFeatureSettings = "tnum"), softWrap = false, maxLines = 1, density = UNIT)
    }

    /** The largest listed size at which the whole [value] fits on one line; long names of countries become smaller, never cut. */
    private fun fitted(value: String, sizes: List<Float>, width: Float): TextLayoutResult = texts.getOrPut("~$value|$width") {
        fun at(size: Float) = measurer.measure(value, TextStyle(color = P.type, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, fontFamily = fonts.text, letterSpacing = (-0.03f).em),
            softWrap = false, maxLines = 1, density = UNIT)
        sizes.map(::at).firstOrNull { it.size.width <= width } ?: at(sizes.last()).let { at(sizes.last() * width / it.size.width * 0.99f) }
    }

    private fun DrawScope.center(text: TextLayoutResult, y: Float, alpha: Float, x: Float = 540f) = put(text, x - text.size.width / 2f, y, alpha)

    /** [y] is the baseline. */
    private fun DrawScope.put(text: TextLayoutResult, x: Float, y: Float, alpha: Float) {
        if (alpha > 0f) drawText(text, topLeft = Offset(x, y - text.firstBaseline), alpha = alpha.coerceAtMost(1f))
    }

    // endregion

    companion object {
        const val W = 1080f
        const val H = 1920f
        /** The scaled scope still reports the size of the output, so full rectangles name their own. */
        private val PICTURE = Size(W, H)
        private const val WIDTH = 832f
        private const val TOP_SHADE = 595f
        private const val BOTTOM_SHADE = 1018f
        private const val LIGHT = 820f
        /** The figures stay this wide, so the buttons of Reels on the right leave them free. */
        private const val ROOM = 760f
        private const val GAP = 50f
        /** Baseline of the running figure, from the first country to the poster. */
        private const val FIGURE = 1280f
        /** Baseline of the second row, when the figures do not fit beside each other. */
        private const val ROW = 1392f
        private const val SIDE = 136f
        private const val LABEL = 46f
        private val NAME_SIZES = listOf(128f, 110f, 94f, 78f)
        private val UNIT = Density(1f, 1f)
        private val P = YearMapPalette

        private fun ramp(micros: Long, start: Long, length: Long): Float = ((micros - start).toFloat() / length).coerceIn(0f, 1f)
        private fun soft(t: Float): Float = 1 - (1 - t) * (1 - t) * (1 - t)
    }
}

package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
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
import io.tripventory.compose.wrapped.palette
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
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
            drawWords(camera, micros, reduced)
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
        // Seen through the year, the map is brighter: the figures have to read at the size of a thumbnail.
        drawRect(Brush.verticalGradient(listOf(lerp(SEA_TOP, COVER_TOP, cover), lerp(SEA_MIDDLE, COVER_MIDDLE, cover), lerp(SEA_BOTTOM, COVER_BOTTOM, cover)), 0f, H), size = PICTURE)
        // Light from the side, as on a printed atlas lying at a window.
        drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), Offset(140f, 420f), 1100f), size = PICTURE)
        val matrix = camera.matrix()
        val pixel = (1 / camera.scale).toFloat()
        val close = ((camera.scale - script.world.scale) / 900).coerceIn(0.0, 1.0).toFloat()
        val view = visible(matrix)
        withTransform({ transform(matrix) }) {
            drawPath(geometry.graticule, Color.White.copy(alpha = 0.055f), style = Stroke(1.6f * pixel))
            // Relief: a shadow away from the light, a lit coast towards it.
            translate((2.5f + 7 * close) * pixel, (3.5f + 10 * close) * pixel) { drawPath(geometry.world, Color.Black.copy(alpha = 0.30f)) }
            drawPath(geometry.worldOutline, COAST.copy(alpha = 0.55f), style = Stroke((1.4f + 3.2f * close) * pixel, join = StrokeJoin.Round))
            drawPath(geometry.world, lerp(LAND, COVER_LAND, cover))
            drawPath(geometry.worldOutline, SEA_BOTTOM.copy(alpha = 0.30f + 0.15f * close), style = Stroke((0.7f + 0.7f * close) * pixel, join = StrokeJoin.Round))
            for (land in geometry.order) if (land.bounds.overlaps(view)) drawCountry(land, pixel, close, micros, cover)
        }
        for (land in geometry.order) drawSmall(land, matrix, camera, micros, cover)
        drawStamps(matrix, camera, micros)
    }

    private val byKey = film.countries.associateBy { it.key }

    private fun fill(country: YearMapCountry, micros: Long, cover: Float): Float =
        if (!country.status.inYear) 1f else max(cover, timeline.fill(country.key, micros))

    private fun DrawScope.drawCountry(land: YearMapLand, pixel: Float, close: Float, micros: Long, cover: Float) {
        val country = byKey.getValue(land.key)
        val color = color(country.status)
        val amount = fill(country, micros, cover)
        if (amount <= 0f) return
        if (cover > 0f || amount >= 1f) drawPath(land.path, color.copy(alpha = if (cover > 0f) max(cover, timeline.fill(country.key, micros)).coerceIn(0f, 1f).let { if (country.status.inYear) it else 1f } else 1f))
        else {
            // The colour runs in from the coast: a growing edge, kept inside the country.
            val reach = min(land.bounds.width, land.bounds.height) * 0.62f
            clipPath(land.path) {
                drawPath(land.path, color.copy(alpha = 0.25f * soft(amount)))
                drawPath(land.path, color, style = Stroke(2 * reach * soft(amount), join = StrokeJoin.Round))
            }
        }
        pulse(country, micros).takeIf { it > 0f }?.let { drawPath(land.path, Color.White.copy(alpha = 0.38f * it)) }
        // Borders between coloured neighbours, and a second line for a return: the two kinds differ without their colours too.
        drawPath(land.outline, SEA_BOTTOM.copy(alpha = 0.55f * amount), style = Stroke((0.9f + 1.1f * close) * pixel, join = StrokeJoin.Round))
        if (country.status == YearMapStatus.RETURN) clipPath(land.path) {
            drawPath(land.outline, RETURN_EDGE.copy(alpha = amount), style = Stroke((2.4f + 8f * close) * pixel, join = StrokeJoin.Round))
        }
    }

    private fun pulse(country: YearMapCountry, micros: Long): Float =
        timeline.pulses[country.key]?.let { sin(((micros - it) / 620_000f).coerceIn(0f, 1f) * PI).toFloat() } ?: 0f

    /** Islands and very small countries get a ring at their true place; the land itself is never enlarged. */
    private fun DrawScope.drawSmall(land: YearMapLand, matrix: Matrix, camera: YearMapCamera, micros: Long, cover: Float) {
        val country = byKey.getValue(land.key)
        val across = land.piece * camera.scale.toFloat()
        val limit = if (country.status.inYear) 15f else 8f
        val small = (1 - (across - limit) / limit).coerceIn(0f, 1f) * fill(country, micros, cover)
        if (small <= 0f) return
        val at = matrix.map(land.center)
        val color = color(country.status)
        val r = if (country.status.inYear) 11f + 4f * pulse(country, micros) else 5.5f
        drawCircle(SEA_BOTTOM.copy(alpha = 0.55f * small), r + 2.2f, at)
        if (country.status == YearMapStatus.RETURN) drawCircle(RETURN_EDGE.copy(alpha = small), r + 1.5f, at, style = Stroke(1.6f))
        drawCircle(color.copy(alpha = small), if (country.status.inYear) r - 3.4f else 2.4f, at)
        if (country.status != YearMapStatus.RETURN) drawCircle(color.copy(alpha = small), r - 0.5f, at, style = Stroke(2f))
    }

    /** One press of a stamp around a first visit; gold only for a milestone that was really reached. */
    private fun DrawScope.drawStamps(matrix: Matrix, camera: YearMapCamera, micros: Long) {
        for (moment in timeline.moments) {
            if (moment.country.status == YearMapStatus.RETURN) continue
            val start = moment.settledMicros - 60_000
            val land = geometry.lands[moment.country.key] ?: continue
            val gone = 1 - ramp(micros, moment.endMicros - 80_000, 220_000)
            stamp(matrix.map(land.center), stampRadius(land, camera), ramp(micros, start, YearMapTimeline.STAMP), gone, if (film.milestone?.key == moment.country.key) GOLD else NEW_EDGE)
        }
        film.milestone?.let { m ->
            val land = geometry.lands[m.key] ?: return@let
            val start = milestoneStart
            stamp(matrix.map(land.center), stampRadius(land, camera).coerceIn(34f, 150f), ramp(micros, start, YearMapTimeline.STAMP), 1 - ramp(micros, timeline.finaleMicros - 420_000, 220_000), GOLD)
        }
    }

    private fun stampRadius(land: YearMapLand, camera: YearMapCamera): Float =
        (Offset(land.main.width, land.main.height).getDistance() * camera.scale.toFloat() / 2 * 0.92f + 26f).coerceIn(64f, 340f)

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
        YearMapStatus.NEW -> NEW
        YearMapStatus.RETURN -> RETURN
        YearMapStatus.VISITED -> VISITED
        YearMapStatus.EARLIER -> EARLIER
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
            drawPath(paper, Brush.verticalGradient(listOf(PAPER_TOP, PAPER_BOTTOM), 0f, H), alpha)
            if (near > 0f) drawPath(year.path, Color.White.copy(alpha = 0.16f * near * alpha), style = Stroke(1.6f))
        }
    }

    /**
     * The coast that leaves the year: the outline of the first country of the film, drawn over the paper as well. It is the same
     * geometry under the same camera, so it becomes the real coast when the paper opens, and returns to the year in the end.
     */
    private fun DrawScope.drawLoopLine(camera: YearMapCamera, micros: Long) {
        val land = timeline.moments.firstOrNull()?.let { geometry.lands[it.country.key] } ?: return
        val (edge, glow) = if (timeline.moments.first().country.status == YearMapStatus.RETURN) RETURN_EDGE to RETURN else NEW_EDGE to NEW
        val alpha = max(1 - ramp(micros, timeline.openMicros - 250_000, 250_000), ramp(micros, timeline.closeMicros + 180_000, 200_000))
        if (alpha <= 0f) return
        val matrix = camera.matrix()
        val pixel = (1 / camera.scale).toFloat()
        withTransform({ transform(matrix) }) {
            drawPath(land.coast, glow.copy(alpha = 0.22f * alpha), style = Stroke(13f * pixel, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(land.coast, edge.copy(alpha = alpha), style = Stroke(4.2f * pixel, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    private fun DrawScope.drawOpening(alpha: Float) {
        put(text(words.opening(film), 62f, FontWeight.Bold, INK, WIDTH), LEFT, 330f, alpha)
    }

    // endregion
    // region Words

    private fun DrawScope.drawWords(camera: YearMapCamera, micros: Long, reduced: Boolean) {
        val open = min(ramp(micros, timeline.openMicros - 200_000, 300_000), 1 - ramp(micros, timeline.closeMicros, 320_000))
        if (open <= 0f) return
        val finale = ramp(micros, timeline.finaleMicros, 380_000)
        // The words leave first; only the map goes back into the year.
        val closing = 1 - ramp(micros, timeline.closeMicros, 180_000)
        // Quiet ground for the words, top and bottom; the map stays clean between them.
        drawRect(Brush.verticalGradient(0f to SEA_BOTTOM.copy(alpha = 0.78f * open), 0.17f to SEA_BOTTOM.copy(alpha = 0.62f * open), 0.33f to Color.Transparent, startY = 0f, endY = H), size = PICTURE)
        drawRect(Brush.verticalGradient(0.52f to Color.Transparent, 0.63f to SEA_BOTTOM.copy(alpha = 0.72f * open), 1f to SEA_BOTTOM.copy(alpha = 0.95f * open), startY = 0f, endY = H), size = PICTURE)
        drawFigure(micros, open * closing)
        for (moment in timeline.moments) {
            val alpha = min(ramp(micros, moment.settledMicros + 120_000, 180_000), 1 - ramp(micros, moment.endMicros - 40_000, 160_000))
            if (alpha > 0f) drawName(moment.country, alpha)
        }
        drawDiscovery(micros)
        if (finale > 0f) drawPoster(finale * closing)
    }

    private fun DrawScope.drawFigure(micros: Long, alpha: Float) {
        val n = timeline.countAt(micros).let { if (micros >= timeline.finaleMicros) film.inYear else it }
        // The count begins with the first country, never with a zero.
        if (n == 0) return
        val shown = alpha * ramp(micros, if (film.figuresOnly) timeline.openMicros else timeline.reveals.values.min() + YearMapTimeline.FILL, 160_000)
        put(figure(n.toString(), 226f, INK), LEFT - 8f, FIGURE, shown)
        put(text(words.countries(n), 52f, FontWeight.Bold, INK, WIDTH), LEFT, FIGURE + 70f, shown)
    }

    private fun DrawScope.drawName(country: YearMapCountry, alpha: Float) {
        val name = fitted(words.country(country.key), listOf(132f, 112f, 94f, 78f), WIDTH)
        var x = LEFT
        GlobeFlag.of(country.flagEmoji, country.key, null)?.let {
            drawGlobeFlag(it, Rect(LEFT, 268f, LEFT + 96f, 340f), measurer, fonts.flags, alpha)
            x += 96f + 26f
        }
        val color = if (country.status == YearMapStatus.NEW) NEW else RETURN
        words.status(country.status)?.let { status ->
            val label = text(status, 42f, FontWeight.Bold, color, WIDTH)
            drawSwatch(Offset(x + 13f, 304f), country.status, alpha)
            put(label, x + 40f, 319f, alpha)
        }
        put(name, LEFT - 4f, 470f, alpha)
        country.month?.let { put(text(words.month(it), 50f, FontWeight.Medium, INK_QUIET, WIDTH), LEFT, 544f, alpha) }
    }

    /** New is a filled mark with a ring, a return a mark with a light edge: the same signs as on the map. */
    private fun DrawScope.drawSwatch(at: Offset, status: YearMapStatus, alpha: Float) {
        if (status == YearMapStatus.NEW) {
            drawCircle(NEW.copy(alpha = alpha), 7f, at)
            drawCircle(NEW.copy(alpha = alpha), 13f, at, style = Stroke(3f))
        } else {
            drawCircle(RETURN.copy(alpha = alpha), 11f, at)
            drawCircle(RETURN_EDGE.copy(alpha = alpha), 12f, at, style = Stroke(3f))
        }
    }

    /** One true highlight while the whole pattern shows: a round number of countries, or the month with the most first visits. */
    private fun DrawScope.drawDiscovery(micros: Long) {
        val alpha = min(ramp(micros, milestoneStart, 220_000), 1 - ramp(micros, timeline.finaleMicros - 420_000, 220_000))
        if (alpha <= 0f) return
        val milestone = film.milestone
        val (small, large, color) = when {
            milestone != null -> Triple(words.text(UiTextYearMap.MILESTONE, milestone.number), words.country(milestone.key), GOLD)
            film.peakMonth != null -> Triple(words.text(UiTextYearMap.PEAK), words.month(film.peakMonth!!), NEW)
            else -> return
        }
        put(text(small, 54f, FontWeight.Bold, color, WIDTH), LEFT, 330f, alpha)
        put(fitted(large, listOf(132f, 112f, 94f, 78f), WIDTH), LEFT - 4f, 470f, alpha)
    }

    private fun DrawScope.drawPoster(alpha: Float) {
        // "2027 so far" is longer than a year and still has to say so in full.
        val head = words.year(film)
        put(if (film.ongoing) fitted(head, listOf(112f, 96f, 80f, 66f), WIDTH) else figure(head, 176f, INK), LEFT - 6f, 400f, alpha)
        put(text(words.text(if (film.onlyReturns) UiTextYearMap.RETURNS_TITLE else UiTextYearMap.TITLE), 46f, FontWeight.Medium, INK_QUIET, WIDTH), LEFT, 468f, alpha)
        var x = LEFT
        words.figures(film).drop(1).forEachIndexed { i, (n, label) ->
            val fresh = i == 0 && film.newCount != null && film.newCount!! > 0
            val number = figure(n.toString(), 96f, if (fresh) NEW else INK)
            put(number, x, STATS, alpha)
            val word = text(label, 44f, FontWeight.Medium, if (fresh) NEW else INK_QUIET, 400f)
            put(word, x + number.size.width + 16f, STATS, alpha)
            x += number.size.width + 16f + word.size.width + 64f
        }
        mark?.let { drawImage(it, dstOffset = IntOffset(LEFT.toInt(), 1445), dstSize = IntSize(50, 48), alpha = alpha, filterQuality = FilterQuality.High) }
        put(text("Tripventory", 36f, FontWeight.Bold, INK_QUIET, 400f), LEFT + 64f, 1483f, alpha)
    }

    // endregion
    // region Type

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
        fun at(size: Float) = measurer.measure(value, TextStyle(color = INK, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, fontFamily = fonts.text, letterSpacing = (-0.03f).em),
            softWrap = false, maxLines = 1, density = UNIT)
        sizes.map(::at).firstOrNull { it.size.width <= width } ?: at(sizes.last()).let { at(sizes.last() * width / it.size.width * 0.99f) }
    }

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
        private const val LEFT = 84f
        private const val WIDTH = 832f
        /** Baseline of the running figure. It never moves, from the first country to the poster. */
        private const val FIGURE = 1232f
        private const val STATS = 1410f
        private val UNIT = Density(1f, 1f)

        private val YEAR = WrappedSlideKind.YEAR_PASSPORT.palette()
        private val SEA_TOP = lerp(YEAR.bottom, YEAR.top, 0.25f)
        private val SEA_MIDDLE = lerp(YEAR.bottom, YEAR.top, 0.55f)
        private val SEA_BOTTOM = lerp(YEAR.top, WrappedSlideKind.WORLDMARK.palette().top, 0.45f)
        private val LAND = Color(0xFF226F79)
        private val COVER_TOP = Color(0xFF0F5F6B)
        private val COVER_MIDDLE = Color(0xFF0D5663)
        private val COVER_BOTTOM = Color(0xFF0B4A5C)
        private val COVER_LAND = Color(0xFF3BA3A6)
        private val COAST = Color(0xFF6FC3C4)
        private val NEW = YEAR.accent
        private val NEW_EDGE = Color(0xFFC9FFF5)
        private val RETURN = Color(0xFF6EA8FF)
        private val RETURN_EDGE = Color(0xFFD9E8FF)
        private val VISITED = Color(0xFF9ADCF0)
        private val EARLIER = Color(0xFF7D99AB)
        private val GOLD = WrappedSlideKind.ATLAS_COVER.palette().accent
        private val PAPER_TOP = Color(0xFF05202B)
        private val PAPER_BOTTOM = Color(0xFF03141D)
        private val INK = Color(0xFFF4FBFA)
        private val INK_QUIET = Color(0xFFBBD3D6)

        private fun ramp(micros: Long, start: Long, length: Long): Float = ((micros - start).toFloat() / length).coerceIn(0f, 1f)
        private fun soft(t: Float): Float = 1 - (1 - t) * (1 - t) * (1 - t)
    }
}

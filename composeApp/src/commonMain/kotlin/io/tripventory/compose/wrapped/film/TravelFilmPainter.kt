package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.tripventory.compose.globe.GlobeCameraTimeline
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.globe.GlobeFilmPainter
import io.tripventory.compose.globe.GlobeImagery
import io.tripventory.compose.globe.GlobePalette
import io.tripventory.compose.globe.GlobeRenderer
import io.tripventory.compose.globe.GlobeScene
import io.tripventory.compose.globe.GlobeStage
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.GlobeTangentFrame
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.compose.globe.globePalette
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import kotlin.math.roundToLong

/** [display] is the heavy face of large figures and headlines; [text] carries everything small. */
internal class TravelFilmFonts(val text: FontFamily, val display: FontFamily)

/** The display face has one non-breaking space; narrower ones would come from whatever font a device has. */
internal fun displayText(text: String): String = text.replace('\u202F', '\u00A0').replace('\u2009', '\u00A0')

/** `≈` marks a great-circle figure, as everywhere else in Tripventory. */
internal fun travelFilmKm(km: Double, estimated: Boolean, locale: String): String =
    (if (estimated) "≈ " else "") + MotionNumberFormat.format(km.roundToLong(), locale) + " km"

/** White type and coloured light on an almost black sky. Borders are only hinted at: at night the cities draw the map. */
internal fun travelFilmPalette(): GlobePalette = globePalette().copy(
    space = Color(0xFF03050B), night = Color(0xFF03050B), brand = Color(0xFF1F7DFF), ink = Color.White, border = Color(0x2EBFD2EE), graticule = Color.Transparent,
)

/**
 * Draws any frame of a film at any size. The picture is laid out once on a 360 × 640 dp frame and scaled, so the preview on a
 * phone and the exported 1080 × 1920 frame are the same composition: words on the upper left, the Earth rising from below.
 */
internal class TravelFilmPainter(
    private val script: TravelFilmScript,
    private val words: TravelFilmWords,
    private val renderer: GlobeRenderer,
    private val imagery: GlobeImagery?,
    private val measurer: TextMeasurer,
    private val fonts: TravelFilmFonts,
    private val closeUp: GlobeImagery.CloseUp? = null,
    /** Instagram name without its @. */
    private val signature: String? = null,
) {
    private val timeline = script.timeline
    private val timing = timeline.timing
    private val story = TravelFilmStory.of(script.film, words)
    private val kind = script.film.highlight?.kind
    /** The camera stands still over one airport or route, or far away; a country name would change without a reason. */
    private val naming = kind != TravelFilmHighlightKind.TOP_AIRPORT && kind != TravelFilmHighlightKind.TOP_ROUTE && kind != TravelFilmHighlightKind.DISTANCE
    private val palette = travelFilmPalette()
    private val canvasScope = CanvasDrawScope()
    private val vehicles = GlobeFilmPainter()

    fun DrawScope.drawFrame(frame: Int, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        val target = size
        drawIntoCanvas { canvas -> draw(canvas, target, frame, detail, reduced) }
    }

    fun draw(canvas: Canvas, target: Size, frame: Int, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        val micros = timeline.microsAt(frame)
        drawGlobe(canvas, target, micros, detail, reduced)
        drawOver(canvas, target, micros, reduced)
    }

    /** The Earth with its routes, and the large type that stands in the sky behind it. */
    fun drawGlobe(canvas: Canvas, target: Size, micros: Long, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        canvasScope.draw(Density(target.width / WIDTH, 1f), LayoutDirection.Ltr, canvas, target) {
            val view = view(target, micros, reduced)
            val stage = GlobeStage(script.sunAt(view, micros, reduced), closeUp) {
                drawOpening(micros, reduced)
                drawHero(micros, reduced, behind = true)
            }
            with(renderer) {
                // The outlines are simplified for a view of the world; close up the city lights are the better map.
                val outlines = if (imagery == null) 1f else ((view.pose.range - 0.22) / 0.4).coerceIn(0.0, 1.0).toFloat()
                draw(view, GlobeScene(film = script.layerAt(micros, reduced)), palette.copy(border = palette.border.copy(alpha = palette.border.alpha * outlines)), detail, null, style = GlobeStyle.SATELLITE, imagery = imagery, stage = stage)
            }
        }
    }

    /** The vehicle and the small text; these stay sharp whatever the camera does. */
    fun drawOver(canvas: Canvas, target: Size, micros: Long, reduced: Boolean = false) {
        canvasScope.draw(Density(target.width / WIDTH, 1f), LayoutDirection.Ltr, canvas, target) {
            val view = view(target, micros, reduced)
            script.layerAt(micros, reduced).traveller?.let { with(vehicles) { drawTraveller(view, it, palette) } }
            drawShade(micros)
            drawJourneyText(view, micros)
            drawHero(micros, reduced, behind = false)
            if (micros > timeline.journeyEndMicros) drawFinale(view, micros, reduced)
        }
    }

    fun view(target: Size, micros: Long, reduced: Boolean = false): GlobeView = script.view(target, micros, reduced)

    // region Text

    private fun style(size: Float, weight: FontWeight, color: Color, shadow: Boolean = true) = TextStyle(
        color = color, fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text,
        shadow = if (shadow) Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), blurRadius = size * 0.6f) else null,
    )

    /** The largest listed size at which [text] fits; the smallest one ends with an ellipsis. */
    private fun DrawScope.fitted(text: String, sizes: List<Float>, width: Float, weight: FontWeight = FontWeight.Bold, color: Color = Color.White, lines: Int = 1): TextLayoutResult {
        val box = Constraints(maxWidth = width.dp.roundToPx())
        for (size in sizes) {
            val result = measurer.measure(text, style(size, weight, color), TextOverflow.Ellipsis, maxLines = lines, constraints = box, density = this)
            if (!result.hasVisualOverflow || size == sizes.last()) return result
        }
        error("No text size")
    }

    /** Large type, set tightly. [steady] gives every digit one width, so a running number does not shake. */
    private fun DrawScope.display(text: String, size: Float, steady: Boolean = false, color: Color = Color.White): TextLayoutResult = display(AnnotatedString(text), size, steady, color)

    private fun DrawScope.display(text: AnnotatedString, size: Float, steady: Boolean = false, color: Color = Color.White): TextLayoutResult =
        measurer.measure(text, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.Black, fontFamily = fonts.display, letterSpacing = TRACKING.em,
            fontFeatureSettings = if (steady) "tnum" else null), maxLines = 1, softWrap = false, density = this)

    /** Size at which [text] is [width] dp wide, but never larger than [most]. */
    private fun DrawScope.displaySize(text: AnnotatedString, width: Float, most: Float): Float =
        minOf(most, 100f * width / (display(text, 100f).size.width / density))

    /** [y] is the baseline in dp. */
    private fun DrawScope.put(text: TextLayoutResult, y: Float, alpha: Float, x: Float = LEFT) {
        if (alpha > 0f) drawText(text, topLeft = Offset(x.dp.toPx(), y.dp.toPx() - text.firstBaseline), alpha = alpha)
    }

    private fun ease(t: Float): Float = GlobeCameraTimeline.ease(t.toDouble()).toFloat()

    /** Quiet ground for the words while the Earth fills the whole picture. */
    private fun DrawScope.drawShade(micros: Long) {
        val journey = (1 - script.camera.settled(micros.toDouble())).toFloat()
        val strength = if (naming) journey else 0f
        if (strength > 0f) drawRect(Brush.verticalGradient(0f to palette.space.copy(alpha = 0.72f * strength), 0.20f to palette.space.copy(alpha = 0.50f * strength), 0.40f to Color.Transparent))
        drawRect(Brush.verticalGradient(0.60f to Color.Transparent, 0.80f to palette.space.copy(alpha = 0.30f + 0.32f * strength), 1f to palette.space.copy(alpha = 0.78f)))
    }

    private class Opening(val size: Float, val words: List<Triple<TextLayoutResult, Float, Int>>)

    private var opening: Opening? = null

    /** The first words, as large as they can be: broken into lines by hand, so every word can rise on its own. */
    private fun DrawScope.opening(): Opening = opening ?: run {
        val parts = story.opening.split(' ')
        fun set(size: Float): Pair<Opening, Int> {
            val space = size * 0.22f
            var x = 0f
            var line = 0
            var widest = 0f
            val placed = parts.map { part ->
                val text = display(part, size)
                val width = text.size.width / density
                if (x > 0 && x + width > TYPE_WIDTH) { x = 0f; line++ }
                widest = maxOf(widest, x + width)
                Triple(text, x, line).also { x += width + space }
            }
            return Opening(size, placed) to if (widest > TYPE_WIDTH) 99 else line + 1
        }
        OPENING_SIZES.map(::set).let { all -> all.firstOrNull { (it, lines) -> lines * it.size <= OPENING_HEIGHT } ?: all.last() }.first
    }.also { opening = it }

    private fun DrawScope.drawOpening(micros: Long, reduced: Boolean) {
        val until = timeline.globeMicros
        if (micros >= until) return
        val leaving = 1 - ease((micros - timing.titleMicros).toFloat() / timing.toGlobeMicros)
        if (kind != null) put(fitted(script.film.year.toString(), listOf(15f), TYPE_WIDTH), TOP + 10, leaving)
        val set = opening()
        val top = if (kind == null) TOP - 6 else TOP + 18
        set.words.forEachIndexed { i, (text, x, line) ->
            val t = if (reduced) 1f else ease((micros + 330_000 - 90_000f * i) / 480_000f)
            put(text, top + set.size * (0.82f + 0.96f * line) + 26 * (1 - t), t * leaving, LEFT + x - set.size * BEARING)
        }
    }

    // endregion
    // region Journey

    private fun DrawScope.drawJourneyText(view: GlobeView, micros: Long) {
        val current = timeline.beatAt(micros)
        if (timeline.pace >= 1.0 || current?.named != false) for (beat in listOfNotNull(current, timeline.beats.getOrNull((current?.index ?: -1) + 1))) {
            if (!beat.leg.hasRoute) drawPlace(listOfNotNull(beat.leg.from.name, beat.leg.to.name).joinToString(" – "), timeline.fade(micros, beat.startMicros, beat.labelEndMicros))
            else if (timeline.names(beat.leg.from)) beat.originLabelMicros?.let { (from, until) -> drawCode(view, beat.leg.from, beat.leg, timeline.fade(micros, from, until)) }
        }
        val span = timeline.countryAt(micros)
        if (naming && span != null) words.country(span.point)?.let { name ->
            val size = displaySize(AnnotatedString(name), TYPE_WIDTH, 44f)
            put(display(name, size), COUNTRY_LINE, timeline.fade(micros, span.startMicros, span.endMicros), LEFT - size * BEARING)
        }
        val beat = timeline.labelAt(micros) ?: return
        val alpha = timeline.fade(micros, beat.labelStartMicros, beat.labelEndMicros)
        if (!timeline.names(beat.leg.to)) return
        drawCode(view, beat.leg.to, timeline.beats.getOrNull(beat.index + 1)?.leg, alpha)
        // Only a year and a month add up kilometres flight by flight; the other stories count something else.
        val km = beat.leg.distanceKm?.takeIf { kind == null || kind == TravelFilmHighlightKind.PEAK_MONTH }?.let { travelFilmKm(it, beat.leg.distanceEstimated, words.locale) }
        if (naming && beat.leg.hasRoute) drawPlace(listOfNotNull(beat.leg.to.name, km).joinToString(" · "), alpha)
    }

    private fun DrawScope.drawPlace(text: String, alpha: Float) {
        if (alpha > 0f && text.isNotEmpty()) put(fitted(text, listOf(16f, 14f, 12.5f), TYPE_WIDTH), COUNTRY_LINE - 42, alpha)
    }

    private fun code(point: TravelFilmPoint): String? = point.code ?: point.name

    /** The airport code beside its light, on the side that the next journey does not cross. */
    private fun DrawScope.drawCode(view: GlobeView, point: TravelFilmPoint, leaving: TravelFilmLeg?, alpha: Float) {
        val position = point.vector() ?: return
        if (alpha <= 0f || !view.isVisible(position)) return
        val at = view.project(position) ?: return
        // The camera brings the place into the picture first; a name that waits at the edge would point at nothing.
        val bottom = (if (naming) CODES_BOTTOM else SIGN_LINE).dp.toPx()
        val inside = minOf(at.x, size.width - at.x, at.y - (CODES_TOP - 30).dp.toPx(), bottom - at.y) / 24.dp.toPx()
        if (inside <= 0f) return
        val text = fitted(code(point) ?: return, listOf(15f), 200f)
        val southward = leaving?.takeIf { it.hasRoute }?.let { leg ->
            val from = leg.from.vector() ?: return@let null
            val to = leg.to.vector() ?: return@let null
            GlobeTangentFrame(from).north dot (GlobeVector.slerp(from, to, 0.02) - from).normalized()
        } ?: 0.0
        val edge = LEFT.dp.toPx()
        val x = (at.x - text.size.width / 2).coerceIn(edge, (size.width - edge - text.size.width).coerceAtLeast(edge))
        val y = (if (southward < -0.25) at.y - 20.dp.toPx() - text.size.height else at.y + 20.dp.toPx()).coerceIn(CODES_TOP.dp.toPx(), bottom - text.size.height)
        drawText(text, topLeft = Offset(x, y), alpha = alpha * inside.coerceAtMost(1f))
    }

    // endregion
    // region The figure

    private fun DrawScope.heroSize(): Float = displaySize(hero(story.hero), TYPE_WIDTH, if (story.codes.isEmpty()) HERO_SIZE else HERO_SIZE_WITH_CODES)
    /** The sign of an estimate belongs to the figure, but it is smaller and quieter. */
    private fun hero(value: String): AnnotatedString = buildAnnotatedString {
        if (story.approximate) withStyle(SpanStyle(fontSize = 0.55.em, color = Color.White.copy(alpha = 0.6f))) { append("≈\u00A0") }
        append(displayText(value))
    }

    /**
     * One figure tells the story. It counts along with the journeys and then grows into the answer. While the camera travels it stands
     * in front of the Earth; the answer stands behind it, so arcs and the horizon may cross it.
     */
    private fun DrawScope.drawHero(micros: Long, reduced: Boolean, behind: Boolean) {
        val shown = if (reduced) (if (micros >= timeline.globeMicros) 1f else 0f) else ((micros - timeline.globeMicros + 150_000) / 300_000f).coerceIn(0f, 1f)
        if (shown <= 0f) return
        if (!behind) put(fitted(story.headline, HEADLINE_SIZES, HEADLINE_WIDTH), HEAD, shown)
        val grown = grown(micros, reduced)
        val alpha = if (behind) (if (grown > 0f) 1f else 0f) else shown * (1 - grown)
        if (alpha <= 0f) return
        val large = heroSize()
        // A long number is almost as large while it runs; a short one starts small and leaves the picture to the Earth.
        val small = minOf(RUNNING_SIZE, large)
        val counting = grown == 0f
        val text = display(hero(if (counting) script.counter(story, micros, words) else story.hero), if (counting) small else large, steady = counting)
        val scale = if (counting) 1f else (small + (large - small) * grown) / large
        val size = if (counting) small else large * scale
        val baseline = (HEAD + 9 + size * CAP).dp.toPx()
        val left = (LEFT - size * BEARING).dp.toPx()
        withTransform({ translate(left, baseline); scale(scale, scale, Offset.Zero) }) { drawText(text, topLeft = Offset(0f, -text.firstBaseline), alpha = alpha) }
        if (behind) return
        put(fitted(script.caption(story, micros, words), LINE_SIZES, TYPE_WIDTH), under(size), alpha)
    }

    /** The first line below a figure of [size]. A comma hangs below the line, so the words make room for it. */
    private fun under(size: Float) = HEAD + 9 + size * (CAP + 0.05f + if (story.hero.any { it in ",." }) 0.09f else 0f) + 21

    /** 0 while the figure runs, 1 once it is the answer. */
    private fun grown(micros: Long, reduced: Boolean): Float =
        if (reduced) (if (micros >= timeline.journeyEndMicros + timing.labelMinMicros) 1f else 0f)
        else ease((micros - timeline.journeyEndMicros - timing.zoomOutMicros * 0.15f) / (timing.zoomOutMicros * 0.70f))

    // endregion
    // region Finale

    private class Placed(val node: TravelFilmScript.Node, val offset: Offset)

    /** Codes that fit around the last picture without covering each other, the busiest places first. Worked out once in dp. */
    private var placed: List<Placed>? = null

    private fun DrawScope.finaleCodes(target: Size, floor: Float): List<Placed> = placed ?: run {
        val views = listOf(timeline.finaleMicros, timeline.totalMicros).map { view(target, it) }
        val names = script.nodes.withIndex().filter { code(it.value.point) != null && timeline.names(it.value.point) }
            .sortedWith(compareBy({ -it.value.visits }, { it.index })).map { it.value }.distinctBy { code(it.point) }
        val out = ArrayList<Placed>()
        val taken = views.map { view -> script.nodes.mapNotNullTo(ArrayList()) { n -> n.position.takeIf(view::isVisible)?.let(view::project)?.let { androidx.compose.ui.geometry.Rect(it, 2.dp.toPx()) } } }
        val gap = 7.dp.toPx()
        for (node in names) {
            if (out.size == MAX_FINALE_CODES) break
            val at = views.map { view -> node.position.takeIf(view::isVisible)?.let(view::project) }
            if (at.any { it == null }) continue
            val box = finaleCode(node).size.let { Size(it.width.toFloat(), it.height.toFloat()) }
            val offset = listOf(Offset(gap, -box.height / 2), Offset(-gap - box.width, -box.height / 2), Offset(-box.width / 2, gap * 0.8f), Offset(-box.width / 2, -gap * 0.8f - box.height))
                .firstOrNull { o ->
                    views.indices.all { i ->
                        val rect = androidx.compose.ui.geometry.Rect(at[i]!! + o, box)
                        rect.left > 8.dp.toPx() && rect.right < size.width - 8.dp.toPx() && rect.top > floor.dp.toPx() && rect.bottom < (if (signature == null) SIGN_LINE + 20 else SIGN_LINE - 16).dp.toPx() && taken[i].none { it.overlaps(rect) }
                    }
                } ?: continue
            views.indices.forEach { i -> taken[i] += androidx.compose.ui.geometry.Rect(at[i]!! + offset, box).inflate(2.dp.toPx()) }
            out += Placed(node, offset / density)
        }
        out.also { placed = it }
    }

    private fun DrawScope.finaleCode(node: TravelFilmScript.Node) = fitted(code(node.point).orEmpty(), listOf(if (script.nodes.size > 8) 11f else 13f), 110f)

    private fun DrawScope.drawFinale(view: GlobeView, micros: Long, reduced: Boolean) {
        fun appear(after: Long) = if (reduced) grown(micros, true) else ease((micros - (timeline.finaleMicros - 420_000 + after)) / 420_000f)
        var y = under(heroSize())
        story.lines.forEachIndexed { i, line ->
            val alpha = appear(110_000L * i)
            val rise = if (reduced) 0f else 8 * (1 - alpha)
            val text = if (i == 0) fitted(line, LINE_SIZES, TYPE_WIDTH) else fitted(line, SMALL_SIZES, TYPE_WIDTH, FontWeight.Medium, MUTED)
            put(text, y + rise, alpha)
            y += 21
        }
        drawCodes(y + 8, reduced, ::appear)
        val signed = appear(330_000)
        if (!reduced) for (item in finaleCodes(this.size, y)) {
            val at = view.project(item.node.position) ?: continue
            drawText(finaleCode(item.node), topLeft = at + item.offset * density, alpha = appear(0) * 0.92f)
        }
        display(WORDMARK, 14.5f).let { put(it, HEAD, signed, WIDTH - LEFT - it.size.width / density) }
        signature?.let { name ->
            val text = fitted("@$name", listOf(15f, 13f, 11f), TYPE_WIDTH)
            put(text, SIGN_LINE, signed)
        }
    }

    /** New airports as a block of type, in the order of the first flight there. What does not fit is counted, not squeezed in. */
    private fun DrawScope.drawCodes(top: Float, reduced: Boolean, appear: (Long) -> Float) {
        if (story.codes.isEmpty()) return
        // Some small airports have a code of four letters.
        val columns = if (story.codes.any { it.length > 3 }) CODE_COLUMNS - 1 else CODE_COLUMNS
        val fits = columns * CODE_ROWS
        val shown = if (story.codes.size <= fits) story.codes else story.codes.take(fits - 1) + "+${story.codes.size - fits + 1}"
        shown.forEachIndexed { i, code ->
            val alpha = appear(200_000L + 35_000L * i)
            val tint = CODE_TINTS[i % CODE_TINTS.size]
            put(display(code, 24f, color = tint), top + 24 + 29 * (i / columns) + if (reduced) 0f else 10 * (1 - alpha), alpha, LEFT + (TYPE_WIDTH + 10) / columns * (i % columns))
        }
    }

    // endregion

    companion object {
        const val WIDTH = 360f
        /** Reels covers the top 12 % and the bottom 22 %; words stay between them. */
        const val TOP = 80f
        const val LEFT = 20f
        const val TYPE_WIDTH = 320f
        /** The wordmark of the last picture stands at the other end of this line. */
        const val HEADLINE_WIDTH = 234f
        const val WORDMARK = "tripventory"
        /** Baseline of the small headline above the figure. */
        private const val HEAD = 92f
        private const val COUNTRY_LINE = 484f
        private const val SIGN_LINE = 490f
        private const val CODES_TOP = 178f
        private const val CODES_BOTTOM = 420f
        private const val RUNNING_SIZE = 60f
        private const val HERO_SIZE = 158f
        private const val HERO_SIZE_WITH_CODES = 118f
        private const val OPENING_HEIGHT = 190f
        val OPENING_SIZES = listOf(66f, 60f, 54f, 48f, 42f, 36f, 30f)
        val HEADLINE_SIZES = listOf(15f, 14f, 13f, 12f, 11f)
        val LINE_SIZES = listOf(17f, 15.5f, 14f, 12.5f)
        val SMALL_SIZES = listOf(13.5f, 12.5f, 11.5f)
        private const val MAX_FINALE_CODES = 14
        private const val CODE_COLUMNS = 5
        private const val CODE_ROWS = 4
        private const val TRACKING = -0.045f
        /** Capital height and side bearing of the display face, as parts of its size. */
        private const val CAP = 0.71f
        private const val BEARING = 0.04f
        private val MUTED = Color(0xFFD3DCEC)
        private val CODE_TINTS = listOf(Color.White, Color(0xFF8FEFFF), Color(0xFF9CB8FF), Color(0xFFC3A8FF))
    }
}

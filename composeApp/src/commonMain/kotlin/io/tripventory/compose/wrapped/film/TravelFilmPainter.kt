package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.luminance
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
import io.tripventory.compose.aircraft.AircraftCast
import io.tripventory.compose.globe.GlobeCameraTimeline
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.globe.GlobeFilmPainter
import io.tripventory.compose.globe.GlobeFlag
import io.tripventory.compose.globe.GlobeImagery
import io.tripventory.compose.globe.GlobeCoasts
import io.tripventory.compose.globe.GlobeCraft
import io.tripventory.compose.globe.GlobeRenderer
import io.tripventory.compose.globe.GlobeScene
import io.tripventory.compose.globe.GlobeStage
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.GlobeTangentFrame
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.compose.globe.drawGlobeFlag
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmLook
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
import kotlin.math.abs
import kotlin.math.roundToLong

/** [display] is the heavy face of large figures and headlines; [text] carries everything small, and [flags] the bundled flag glyphs. */
internal class TravelFilmFonts(val text: FontFamily, val display: FontFamily, val flags: FontFamily)

internal val TravelFilmTheme.style: GlobeStyle get() = when (this) {
    TravelFilmTheme.NIGHT -> GlobeStyle.NIGHT
    TravelFilmTheme.DAY -> GlobeStyle.DAY
    TravelFilmTheme.SUNSET -> GlobeStyle.SUNSET
}

internal fun TravelFilmPoint.flag(): GlobeFlag? = GlobeFlag.of(flagEmoji, countryKey, flagAssetKey)

/** The display face has one non-breaking space; narrower ones would come from whatever font a device has. */
internal fun displayText(text: String): String = text.replace('\u202F', '\u00A0').replace('\u2009', '\u00A0')

/** `≈` marks a great-circle figure, as everywhere else in Tripventory. */
internal fun travelFilmKm(km: Double, estimated: Boolean, locale: String): String =
    (if (estimated) "≈ " else "") + MotionNumberFormat.format(km.roundToLong(), locale) + " km"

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
    private val look: TravelFilmLook = TravelFilmLook(),
    private val coasts: GlobeCoasts? = null,
    private val craft: GlobeCraft? = null,
    /** Prepared aircraft take precedence over the existing generic craft pictures. */
    cast: AircraftCast = AircraftCast.EMPTY,
) {
    private val actors = cast.actors()
    private val timeline = script.timeline
    private val timing = timeline.timing
    private val story = TravelFilmStory.of(script.film, words)
    private val kind = script.film.highlight?.kind
    /** The camera stands still over one airport or route, or far away; a country name would change without a reason. */
    private val naming = kind != TravelFilmHighlightKind.TOP_AIRPORT && kind != TravelFilmHighlightKind.TOP_ROUTE && kind != TravelFilmHighlightKind.DISTANCE
    private val theme = checkNotNull(look.theme.style.theme)
    private val palette = theme.palette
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
            val stage = GlobeStage(script.sunAt(view, micros, reduced, theme), closeUp, theme.light, coasts) {
                drawOpening(micros, reduced)
                drawHero(micros, reduced, behind = true)
            }
            with(renderer) {
                // The outlines are simplified for a view of the world; close up the city lights are the better map.
                val outlines = if (imagery == null) 1f else ((view.pose.range - 0.22) / 0.4).coerceIn(0.0, 1.0).toFloat()
                draw(view, GlobeScene(film = script.layerAt(micros, reduced)), palette.copy(border = palette.border.copy(alpha = palette.border.alpha * outlines)), detail, null, style = look.theme.style, imagery = imagery, stage = stage)
            }
        }
    }

    /** The vehicle and the small text; these stay sharp whatever the camera does. */
    fun drawOver(canvas: Canvas, target: Size, micros: Long, reduced: Boolean = false) {
        canvasScope.draw(Density(target.width / WIDTH, 1f), LayoutDirection.Ltr, canvas, target) {
            val view = view(target, micros, reduced)
            script.layerAt(micros, reduced).traveller?.let { with(vehicles) { drawTraveller(view, it, palette, craft, actor = it.aircraft?.let(actors::get)) } }
            drawShade(micros)
            drawJourneyText(view, micros)
            drawHero(micros, reduced, behind = false)
            if (micros > timeline.journeyEndMicros) drawFinale(view, micros, reduced)
        }
    }

    fun view(target: Size, micros: Long, reduced: Boolean = false): GlobeView = script.view(target, micros, reduced)

    // region Text

    private fun style(size: Float, weight: FontWeight, color: Color) = TextStyle(
        color = color, fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text,
        // White words lie on the Earth and need a dark edge; dark ones stand on a bright sky.
        shadow = if (color.luminance() > 0.5f) Shadow(palette.night.copy(alpha = 0.75f), Offset(0f, 1f), blurRadius = size * 0.6f)
            else Shadow(palette.space.copy(alpha = 0.9f), Offset.Zero, blurRadius = size * 0.5f),
    )

    /** The largest listed size at which [text] fits; the smallest one ends with an ellipsis. */
    private fun DrawScope.fitted(text: String, sizes: List<Float>, width: Float, weight: FontWeight = FontWeight.Bold, color: Color = palette.ink, lines: Int = 1): TextLayoutResult {
        val box = Constraints(maxWidth = width.dp.roundToPx())
        for (size in sizes) {
            val result = measurer.measure(text, style(size, weight, color), TextOverflow.Ellipsis, maxLines = lines, constraints = box, density = this)
            if (!result.hasVisualOverflow || size == sizes.last()) return result
        }
        error("No text size")
    }

    /** Large type, set tightly. [steady] gives every digit one width, so a running number does not shake. */
    private fun DrawScope.display(text: String, size: Float, steady: Boolean = false, color: Color = palette.type): TextLayoutResult = display(AnnotatedString(text), size, steady, color)

    private fun DrawScope.display(text: AnnotatedString, size: Float, steady: Boolean = false, color: Color = palette.type): TextLayoutResult =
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
        // A sunlit Earth needs less of a shadow under its words.
        val shade = if (palette.bright) 0.7f else 1f
        if (strength > 0f) drawRect(Brush.verticalGradient(0f to palette.space.copy(alpha = 0.72f * strength), 0.20f to palette.space.copy(alpha = 0.50f * strength), 0.40f to Color.Transparent))
        drawRect(Brush.verticalGradient(0.60f to Color.Transparent, 0.80f to palette.night.copy(alpha = (0.30f + 0.32f * strength) * shade), 1f to palette.night.copy(alpha = 0.78f * shade)))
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
        if (kind != null) put(fitted(script.film.year.toString(), listOf(15f), TYPE_WIDTH, color = palette.type), TOP + 10, leaving)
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
        var unknown = 0f
        if (timeline.pace >= 1.0 || current?.named != false) for (beat in listOfNotNull(current, timeline.beats.getOrNull((current?.index ?: -1) + 1))) {
            if (!beat.leg.hasRoute) timeline.fade(micros, beat.startMicros, beat.labelEndMicros).let {
                drawPlace(listOfNotNull(beat.leg.from.name, beat.leg.to.name).joinToString(" – "), it)
                // Below this line the country of the previous place would seem to belong to it.
                unknown = maxOf(unknown, it)
            }
            else if (timeline.names(beat.leg.from)) beat.originLabelMicros?.let { (from, until) -> drawCode(view, beat.leg.from, beat.leg, timeline.fade(micros, from, until)) }
        }
        // A crossing is about exactly these two places, so both stay named until it arrives.
        current?.takeIf { naming && it.named && it.leg.crossing && it.leg.hasRoute && micros < it.labelStartMicros }?.let { ride ->
            val seen = timeline.fade(micros, ride.startMicros, ride.labelStartMicros)
            // The motorcycle stands upright, so a name above it needs more room.
            val rider = ride.leg.kind == TravelFilmKind.MOTORCYCLE
            drawCode(view, ride.leg.from, ride.leg, seen, below = isLower(view, ride.leg.from, ride.leg.to), rider = rider)
            drawCode(view, ride.leg.to, null, seen, below = !isLower(view, ride.leg.from, ride.leg.to), rider = rider)
        }
        val span = timeline.countryAt(micros)
        if (naming && span != null) words.country(span.point)?.let { name ->
            val flag = flag(span.point)
            val room = if (flag == null) TYPE_WIDTH else TYPE_WIDTH - 54
            val single = displaySize(AnnotatedString(name), room, 44f)
            // A long name in one line would be the smallest type on the screen.
            val lines = if (single < TWO_LINES_BELOW) halves(name) else listOf(name)
            val size = if (lines.size == 1) single else lines.minOf { displaySize(AnnotatedString(it), room, LINE_OF_TWO) }
            val lowest = if (lines.size == 1) COUNTRY_LINE else COUNTRY_LINE + 18
            val pitch = size * 1.02f
            val alpha = timeline.fade(micros, span.startMicros, span.endMicros) * (1 - unknown)
            if (flag != null) drawFlag(flag, LEFT + 21, lowest - (pitch * (lines.size - 1) + size * CAP) / 2, 42f, alpha)
            lines.forEachIndexed { i, line ->
                put(display(line, size, color = palette.ink), lowest - pitch * (lines.lastIndex - i), alpha, LEFT + (if (flag == null) 0f else 54f) - size * BEARING)
            }
        }
        val beat = timeline.labelAt(micros) ?: return
        val alpha = timeline.fade(micros, beat.labelStartMicros, beat.labelEndMicros)
        if (!timeline.names(beat.leg.to)) return
        val leaving = timeline.beats.getOrNull(beat.index + 1)?.leg
        // The crossing that starts here already names both of its shores.
        if (current == null || current.index == beat.index || !current.named || !current.leg.crossing || !current.leg.hasRoute)
            drawCode(view, beat.leg.to, leaving, alpha, below = if (beat.leg.crossing) !isLower(view, beat.leg.from, beat.leg.to) else null, rider = beat.leg.kind == TravelFilmKind.MOTORCYCLE || leaving?.kind == TravelFilmKind.MOTORCYCLE)
        // Only a year and a month add up kilometres flight by flight; the other stories count something else.
        val km = beat.leg.shownKm?.takeIf { kind == null || kind == TravelFilmHighlightKind.PEAK_MONTH }?.let { travelFilmKm(it, beat.leg.distanceEstimated, words.locale) }
        // Never above the name of another country.
        val elsewhere = span != null && span.point.countryKey != beat.leg.to.countryKey
        if (naming && beat.leg.hasRoute && !elsewhere) drawPlace(listOfNotNull(beat.leg.to.name, km).joinToString(" · "), alpha)
    }

    /** Two lines of about the same length, or one when there is nowhere to break. */
    private fun halves(name: String): List<String> = name.indices.filter { name[it] == ' ' }.minByOrNull { abs(it - name.length / 2) }
        ?.let { listOf(name.substring(0, it), name.substring(it + 1)) } ?: listOf(name)

    private fun DrawScope.drawPlace(text: String, alpha: Float) {
        if (alpha > 0f && text.isNotEmpty()) put(fitted(text, listOf(16f, 14f, 12.5f), TYPE_WIDTH), COUNTRY_LINE - 42, alpha)
    }

    private fun code(point: TravelFilmPoint): String? = point.code ?: point.name

    private fun flag(point: TravelFilmPoint): GlobeFlag? = if (look.flags) point.flag() else null

    /** All measures in dp; [x] and [y] are the middle. */
    private fun DrawScope.drawFlag(flag: GlobeFlag, x: Float, y: Float, width: Float, alpha: Float) {
        val box = Size(width, width * 0.7f) * density
        drawGlobeFlag(flag, androidx.compose.ui.geometry.Rect(Offset(x * density - box.width / 2, y * density - box.height / 2), box), measurer, fonts.flags, alpha)
    }

    /** The two names of a crossing stand on its outer sides, so they never cover each other. */
    private fun isLower(view: GlobeView, place: TravelFilmPoint, other: TravelFilmPoint): Boolean {
        val a = place.vector()?.let(view::project) ?: return true
        val b = other.vector()?.let(view::project) ?: return true
        return a.y >= b.y
    }

    /** The airport code beside its light, on the side that the next journey does not cross. */
    private fun DrawScope.drawCode(view: GlobeView, point: TravelFilmPoint, leaving: TravelFilmLeg?, alpha: Float, below: Boolean? = null, rider: Boolean = false) {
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
        val flag = flag(point)
        val lead = if (flag == null) 0f else 15 * (FLAG + FLAG_GAP) * density
        val wide = text.size.width + lead
        val x = (at.x - wide / 2).coerceIn(edge, (size.width - edge - wide).coerceAtLeast(edge))
        val y = (if (!(below ?: (southward >= -0.25))) at.y - (if (rider) 38 else 20).dp.toPx() - text.size.height else at.y + 20.dp.toPx()).coerceIn(CODES_TOP.dp.toPx(), bottom - text.size.height)
        val seen = alpha * inside.coerceAtMost(1f)
        if (flag != null) drawFlag(flag, x / density + 15 * FLAG / 2, (y + text.size.height / 2) / density, 15 * FLAG, seen)
        drawText(text, topLeft = Offset(x + lead, y), alpha = seen)
    }

    // endregion
    // region The figure

    private fun DrawScope.heroSize(): Float = displaySize(hero(story.hero), TYPE_WIDTH, if (story.codes.isEmpty()) HERO_SIZE else HERO_SIZE_WITH_CODES)
    /** The sign of an estimate belongs to the figure, but it is smaller and quieter. */
    private fun hero(value: String): AnnotatedString = buildAnnotatedString {
        if (story.approximate) withStyle(SpanStyle(fontSize = 0.55.em, color = palette.type.copy(alpha = 0.6f))) { append("≈\u00A0") }
        append(displayText(value))
    }

    /**
     * One figure tells the story. It counts along with the journeys and then grows into the answer. While the camera travels it stands
     * in front of the Earth; the answer stands behind it, so arcs and the horizon may cross it.
     */
    private fun DrawScope.drawHero(micros: Long, reduced: Boolean, behind: Boolean) {
        val shown = if (reduced) (if (micros >= timeline.globeMicros) 1f else 0f) else ((micros - timeline.globeMicros + 150_000) / 300_000f).coerceIn(0f, 1f)
        if (shown <= 0f) return
        if (!behind) put(fitted(story.headline, HEADLINE_SIZES, HEADLINE_WIDTH, color = palette.type), HEAD, shown)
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
        put(fitted(script.caption(story, micros, words), LINE_SIZES, TYPE_WIDTH, color = palette.type), under(size), alpha)
    }

    /** The first line below a figure of [size]. A comma hangs below the line, so the words make room for it. */
    private fun under(size: Float) = HEAD + 9 + size * (CAP + 0.05f + if (story.hero.any { it in ",." }) 0.09f else 0f) + 21

    /** 0 while the figure runs, 1 once it is the answer. */
    private fun grown(micros: Long, reduced: Boolean): Float =
        if (reduced) (if (micros >= timeline.journeyEndMicros + timing.labelMinMicros) 1f else 0f)
        else ease((micros - timeline.journeyEndMicros - timing.zoomOutMicros * 0.15f) / (timing.zoomOutMicros * 0.70f))

    // endregion
    // region Finale

    private class Placed(val node: TravelFilmScript.Node, val offset: Offset, /** In dp at the end of the film. */ val box: androidx.compose.ui.geometry.Rect)

    /** Codes that fit around the last picture without covering each other, the busiest places first. Worked out once in dp for each kind of motion. */
    private val placed = HashMap<Boolean, List<Placed>>()

    private fun DrawScope.finaleCodes(target: Size, floor: Float, reduced: Boolean): List<Placed> = placed[reduced] ?: run {
        // The globe may turn while it comes to rest. The two names of one flight go where they stand at the end; many names must never meet on the way.
        val views = listOfNotNull(timeline.finaleMicros.takeIf { kind?.oneFlight != true }, timeline.totalMicros).map { view(target, it, reduced) }
        val candidates = script.nodes.withIndex().filter { code(it.value.point) != null && timeline.names(it.value.point) }
            .sortedWith(compareBy({ -it.value.visits }, { it.index })).map { it.value }.distinctBy { code(it.point) }
        val out = ArrayList<Placed>()
        val names = views.map { ArrayList<androidx.compose.ui.geometry.Rect>() }
        val marks = views.map { view -> script.nodes.mapNotNullTo(ArrayList()) { n -> n.position.takeIf(view::isVisible)?.let(view::project)?.let { androidx.compose.ui.geometry.Rect(it, 2.dp.toPx()) } } }
        val gap = 7.dp.toPx()
        for (node in candidates) {
            if (out.size == MAX_FINALE_CODES) break
            val at = views.map { view -> node.position.takeIf(view::isVisible)?.let(view::project) }
            if (at.any { it == null }) continue
            val box = finaleCode(node).size.let { Size(it.width + finaleLead(node), it.height.toFloat()) }
            fun fits(o: Offset, wide: Float, high: Float) = views.indices.all { i ->
                val rect = androidx.compose.ui.geometry.Rect(at[i]!! + o, box)
                val free = androidx.compose.ui.geometry.Rect(rect.left - wide, rect.top - high, rect.right + wide, rect.bottom + high)
                rect.left > 8.dp.toPx() && rect.right < size.width - 8.dp.toPx() && rect.top > floor.dp.toPx() && rect.bottom < (if (signature == null) SIGN_LINE + 20 else SIGN_LINE - 16).dp.toPx() &&
                    marks[i].none { it.overlaps(rect) } && names[i].none { it.overlaps(free) }
            }
            // Beside the place, then farther out with a thin line to it. The two names of one flight may stand closer rather than be missing.
            val near = around(box, gap)
            val offset = near.firstOrNull { fits(it, 12.dp.toPx(), 6.dp.toPx()) } ?: around(box, 24.dp.toPx()).firstOrNull { fits(it, 12.dp.toPx(), 6.dp.toPx()) }
                ?: near.takeIf { kind?.oneFlight == true }?.firstOrNull { fits(it, 2.dp.toPx(), 2.dp.toPx()) } ?: continue
            views.indices.forEach { i -> names[i] += androidx.compose.ui.geometry.Rect(at[i]!! + offset, box) }
            val end = (at.last()!! + offset) / density
            out += Placed(node, offset / density, androidx.compose.ui.geometry.Rect(end, box / density))
        }
        out.also { placed[reduced] = it }
    }

    /** Places for a name around a point, at the given distance: right, left, below, above and the four corners. */
    private fun around(box: Size, gap: Float): List<Offset> {
        val xs = listOf(gap, -gap - box.width)
        val slope = gap * 0.7f
        return xs.map { Offset(it, -box.height / 2) } + listOf(Offset(-box.width / 2, gap * 0.8f), Offset(-box.width / 2, -gap * 0.8f - box.height)) +
            listOf(-slope - box.height, slope).flatMap { y -> listOf(Offset(slope, y), Offset(-slope - box.width, y)) }
    }

    /** The names of the last picture, once it was drawn. */
    val finaleNames: List<String> get() = placed.values.firstOrNull().orEmpty().mapNotNull { code(it.node.point) }

    val finaleBoxes: List<androidx.compose.ui.geometry.Rect> get() = placed.values.firstOrNull().orEmpty().map { it.box }

    private fun DrawScope.finaleCode(node: TravelFilmScript.Node) = fitted(code(node.point).orEmpty(), listOf(finaleSize), 110f)
    private val finaleSize = if (script.nodes.size > 8) 11f else 13f
    private fun DrawScope.finaleLead(node: TravelFilmScript.Node) = if (flag(node.point) == null) 0f else finaleSize * (FLAG + FLAG_GAP) * density

    private fun DrawScope.drawFinale(view: GlobeView, micros: Long, reduced: Boolean) {
        fun appear(after: Long) = if (reduced) grown(micros, true) else ease((micros - (timeline.finaleMicros - 420_000 + after)) / 420_000f)
        var y = under(heroSize())
        story.lines.forEachIndexed { i, line ->
            val alpha = appear(110_000L * i)
            val rise = if (reduced) 0f else 8 * (1 - alpha)
            val text = if (i == 0) fitted(line, LINE_SIZES, TYPE_WIDTH, color = palette.type) else fitted(line, SMALL_SIZES, TYPE_WIDTH, FontWeight.Medium, palette.quietType)
            val place = script.film.highlight?.places?.firstOrNull()?.takeIf { i == 0 && kind == TravelFilmHighlightKind.TOP_AIRPORT }?.let(::flag)
            if (place != null) drawFlag(place, LEFT + 12, y + rise - 6, 24f, alpha)
            put(text, y + rise, alpha, if (place == null) LEFT else LEFT + 32)
            y += 21
        }
        drawCodes(y + 8, reduced, ::appear)
        val signed = appear(330_000)
        for (item in finaleCodes(this.size, y, reduced)) {
            val at = view.project(item.node.position) ?: continue
            val text = finaleCode(item.node)
            val corner = at + item.offset * density
            val lead = Offset(at.x.coerceIn(corner.x, corner.x + finaleLead(item.node) + text.size.width), at.y.coerceIn(corner.y, corner.y + text.size.height))
            val far = lead - at
            if (far.getDistance() > 14 * density) drawLine(palette.ink.copy(alpha = 0.5f * appear(0)), at + far * (5 * density / far.getDistance()), lead - far * (3 * density / far.getDistance()), 1 * density)
            flag(item.node.point)?.let { drawFlag(it, corner.x / density + finaleSize * FLAG / 2, (corner.y + text.size.height / 2) / density, finaleSize * FLAG, appear(0)) }
            drawText(text, topLeft = corner + Offset(finaleLead(item.node), 0f), alpha = appear(0) * 0.92f)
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
        val flags = script.film.highlight?.places.orEmpty().filter { it.code != null }.map(::flag)
        val columns = if (story.codes.any { it.length > 3 } || flags.any { it != null }) CODE_COLUMNS - 1 else CODE_COLUMNS
        val fits = columns * CODE_ROWS
        val shown = if (story.codes.size <= fits) story.codes else story.codes.take(fits - 1) + "+${story.codes.size - fits + 1}"
        shown.forEachIndexed { i, code ->
            val alpha = appear(200_000L + 35_000L * i)
            val tint = palette.tints[i % palette.tints.size]
            val x = LEFT + (TYPE_WIDTH + 10) / columns * (i % columns)
            val y = top + 24 + 29 * (i / columns) + if (reduced) 0f else 10 * (1 - alpha)
            val flag = flags.getOrNull(i)?.takeIf { shown.size == story.codes.size || i < shown.lastIndex }
            if (flag != null) drawFlag(flag, x + 11, y - 7.5f, 22f, alpha)
            put(display(code, if (flag == null) 24f else 20f, color = tint), y, alpha, if (flag == null) x else x + 27)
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
        private const val TWO_LINES_BELOW = 27f
        private const val LINE_OF_TWO = 27f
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
        /** Width of a flag beside a word, and the gap after it, as parts of the size of the word. */
        private const val FLAG = 1.36f
        private const val FLAG_GAP = 0.42f
    }
}

package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CUSTOM_FLAGS
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.countryFlagArtworkKey
import io.tripventory.compose.drawCustomFlag
import io.tripventory.compose.globe.GlobeCameraPose
import io.tripventory.compose.globe.GlobeCameraTimeline
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.globe.GlobeFilmPainter
import io.tripventory.compose.globe.GlobeImagery
import io.tripventory.compose.globe.GlobePalette
import io.tripventory.compose.globe.GlobeRenderer
import io.tripventory.compose.globe.GlobeScene
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.GlobeTangentFrame
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.compose.globe.GlobeViewport
import io.tripventory.compose.globe.globePalette
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmStats
import kotlin.math.roundToLong

internal class TravelFilmFonts(val text: FontFamily, val flags: FontFamily)

/** `≈` marks a great-circle figure, as everywhere else in Tripventory. */
internal fun travelFilmKm(km: Double, estimated: Boolean, locale: String): String =
    (if (estimated) "≈ " else "") + MotionNumberFormat.format(km.roundToLong(), locale) + " km"

/** Vivid routes on an almost black sky; the globe itself is the app's own satellite style. */
internal fun travelFilmPalette(): GlobePalette = globePalette().copy(
    space = Color(0xFF03050B), night = Color(0xFF03050B), brand = Color(0xFF1F7DFF), ink = Color.White, border = Color(0x66BFD2DE),
)

/**
 * Draws any frame of a film at any size. The picture is laid out once on a 360 × 640 dp frame and scaled, so the preview on a
 * phone and the exported 1080 × 1920 frame are the same composition.
 */
internal class TravelFilmPainter(
    private val script: TravelFilmScript,
    private val words: TravelFilmWords,
    private val renderer: GlobeRenderer,
    private val imagery: GlobeImagery?,
    private val measurer: TextMeasurer,
    private val fonts: TravelFilmFonts,
) {
    private val timeline = script.timeline
    private val timing = timeline.timing
    /** Null for the film of the whole year, which keeps its own words. */
    private val story = TravelFilmStory.of(script.film, words)
    private val kind = story?.kind
    /** The camera stands still over one airport or route, or far away; a country name would change without a reason. */
    private val naming = kind != TravelFilmHighlightKind.TOP_AIRPORT && kind != TravelFilmHighlightKind.TOP_ROUTE && kind != TravelFilmHighlightKind.DISTANCE
    private val palette = travelFilmPalette()
    private val canvasScope = CanvasDrawScope()
    private val vehicles = GlobeFilmPainter()
    private val clip = Path()

    fun DrawScope.drawFrame(frame: Int, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        val target = size
        drawIntoCanvas { canvas -> draw(canvas, target, frame, detail, reduced) }
    }

    fun draw(canvas: Canvas, target: Size, frame: Int, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        val micros = timeline.microsAt(frame)
        drawGlobe(canvas, target, micros, detail, reduced)
        drawOver(canvas, target, micros, reduced)
    }

    /** The Earth with its routes: everything that moves with the camera. */
    fun drawGlobe(canvas: Canvas, target: Size, micros: Long, detail: GlobeDetail = GlobeDetail.FINE, reduced: Boolean = false) {
        canvasScope.draw(Density(target.width / WIDTH, 1f), LayoutDirection.Ltr, canvas, target) {
            val view = view(target, micros, reduced)
            with(renderer) {
                draw(view, GlobeScene(film = script.layerAt(micros, reduced)), palette, detail, null, style = GlobeStyle.SATELLITE, imagery = imagery)
            }
        }
    }

    /** The vehicle and all text; these stay sharp whatever the camera does. */
    fun drawOver(canvas: Canvas, target: Size, micros: Long, reduced: Boolean = false) {
        canvasScope.draw(Density(target.width / WIDTH, 1f), LayoutDirection.Ltr, canvas, target) {
            val view = view(target, micros, reduced)
            script.layerAt(micros, reduced).traveller?.let { with(vehicles) { drawTraveller(view, it, palette) } }
            drawShade(micros)
            if (micros < timeline.globeMicros) drawTitle(micros, reduced)
            if (kind != TravelFilmHighlightKind.DISTANCE) drawJourneyText(view, micros)
            story?.let { drawTicker(it, micros) }
            if (micros > timeline.journeyEndMicros) drawFinale(view, micros, reduced)
        }
    }

    /** Where the globe sits: slightly above the middle, and higher still once the figures of the finale appear. */
    fun view(target: Size, micros: Long, reduced: Boolean = false): GlobeView {
        val end = if (reduced) (if (micros >= timeline.journeyEndMicros + timing.labelMinMicros) 1.0 else 0.0)
            else GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros).toDouble() / timing.zoomOutMicros)
        return view(target, if (reduced) script.camera.steadyPoseAt(micros) else script.camera.poseAt(micros.toDouble()), end)
    }

    private fun view(target: Size, pose: GlobeCameraPose, end: Double): GlobeView {
        val middle = (JOURNEY_CENTRE + ((if (story == null) FINALE_CENTRE else STORY_FINALE_CENTRE) - JOURNEY_CENTRE) * end).toFloat() * target.height
        val half = minOf(middle, target.height - middle)
        return GlobeViewport(target, Rect(0f, middle - half, target.width, middle + half)).view(pose)
    }

    // region Text

    private fun style(size: Float, weight: FontWeight = FontWeight.Bold, color: Color = Color.White, shadow: Boolean = true) = TextStyle(
        color = color, fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text, textAlign = TextAlign.Center,
        shadow = if (shadow) Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), blurRadius = size * 0.55f) else null,
    )

    /** The largest listed size at which [text] fits; the smallest one ends with an ellipsis. */
    private fun DrawScope.fitted(text: String, sizes: List<Float>, width: Float, lines: Int = 1, weight: FontWeight = FontWeight.Bold, color: Color = Color.White): TextLayoutResult {
        val box = Constraints(maxWidth = width.dp.roundToPx())
        for (size in sizes) {
            val result = measurer.measure(AnnotatedString(text), style(size, weight, color), TextOverflow.Ellipsis, maxLines = lines, constraints = box, density = this)
            if (!result.hasVisualOverflow || size == sizes.last()) return result
        }
        error("No text size")
    }

    private fun DrawScope.centred(text: TextLayoutResult, y: Float, alpha: Float, x: Float = WIDTH / 2) {
        if (alpha <= 0f) return
        drawText(text, topLeft = Offset(x.dp.toPx() - text.size.width / 2f, y.dp.toPx() - text.size.height / 2f), alpha = alpha)
    }

    private fun DrawScope.drawShade(micros: Long) {
        val strength = ((micros - timeline.globeMicros + 200_000) / 300_000f).coerceIn(0f, 1f)
        drawRect(Brush.verticalGradient(0.52f to Color.Transparent, 0.70f to palette.space.copy(alpha = 0.42f * strength), 1f to palette.space.copy(alpha = 0.80f * strength)))
        // A highlight has its running figure at the top, where the globe may show bright ice.
        if (story != null) drawRect(Brush.verticalGradient(0f to palette.space.copy(alpha = 0.55f * strength), 0.18f to palette.space.copy(alpha = 0.42f * strength), 0.30f to Color.Transparent))
    }

    private fun DrawScope.drawTitle(micros: Long, reduced: Boolean) {
        val leaving = ((micros - timing.titleMicros).toFloat() / timing.toGlobeMicros).coerceIn(0f, 1f)
        val alpha = 1 - leaving * leaving * (3 - 2 * leaving)
        drawRect(palette.space.copy(alpha = 0.72f * alpha))
        val grow = if (reduced) 1f else 1f + 0.05f * micros / timeline.globeMicros
        scale(grow, Offset(size.width / 2, size.height * 0.47f)) {
            val swept = if (reduced) 1f else GlobeCameraTimeline.ease(micros / 1_000_000.0).toFloat()
            val from = Offset(92.dp.toPx(), 246.dp.toPx())
            val to = Offset(268.dp.toPx(), 246.dp.toPx())
            val bend = Offset(180.dp.toPx(), 158.dp.toPx())
            fun at(t: Float) = from * ((1 - t) * (1 - t)) + bend * (2 * t * (1 - t)) + to * (t * t)
            val line = Path().apply { moveTo(from.x, from.y); for (i in 1..40) at(swept * i / 40).let { lineTo(it.x, it.y) } }
            for ((width, strength) in listOf(8f to 0.14f, 4f to 0.28f, 1.8f to 1f)) {
                drawPath(line, palette.brand.copy(alpha = strength * alpha), style = androidx.compose.ui.graphics.drawscope.Stroke(width.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            for (end in listOf(from, at(swept))) drawCircle(Color.White.copy(alpha = alpha), 3.dp.toPx(), end)
            centred(fitted(story?.headline ?: words.text(UiTextTravelFilm.TITLE), listOf(28f, 24f, 20f, 17f), if (story == null) TEXT_WIDTH else STORY_TITLE_WIDTH, lines = if (story == null) 2 else 1), 268f, alpha)
            val year = script.film.year.toString()
            centred(fitted(story?.opening ?: year, listOf(92f, 76f, 62f, 52f, 44f, 36f), 320f, weight = FontWeight.ExtraBold), 334f, alpha)
            if (story != null && story.opening != year) centred(fitted(year, listOf(20f), TEXT_WIDTH, color = MUTED), 390f, alpha)
        }
    }

    private fun DrawScope.drawJourneyText(view: GlobeView, micros: Long) {
        // The country stands on a fixed line and grows upwards; the distance keeps clear of it.
        val span = timeline.countryAt(micros)
        val country = span?.takeIf { naming }?.let { words.country(it.point) }?.let { countryText(it) }
        val floor = COUNTRY_BOTTOM.dp.toPx() - (country?.size?.height ?: countryText("X").size.height)
        if (country != null) {
            drawText(country, topLeft = Offset((size.width - country.size.width) / 2f, floor), alpha = timeline.fade(micros, span.startMicros, span.endMicros))
        }
        val current = timeline.beatAt(micros)
        if (timeline.pace >= 1.0 || current?.named != false) for (beat in listOfNotNull(current, timeline.beats.getOrNull((current?.index ?: -1) + 1))) {
            if (!beat.leg.hasRoute) unplacedNames(beat.leg, floor, timeline.fade(micros, beat.startMicros, beat.labelEndMicros))
            else if (timeline.names(beat.leg.from)) beat.originLabelMicros?.let { (from, until) -> placeLabel(view, beat.leg.from, beat.leg, timeline.fade(micros, from, until)) }
        }
        val beat = timeline.labelAt(micros) ?: return
        val alpha = timeline.fade(micros, beat.labelStartMicros, beat.labelEndMicros)
        if (timeline.names(beat.leg.to)) placeLabel(view, beat.leg.to, timeline.beats.getOrNull(beat.index + 1)?.leg, alpha)
        // Only a year and a month add up kilometres flight by flight; the other stories count something else.
        if (!beat.leg.hasRoute || (kind != null && kind != TravelFilmHighlightKind.PEAK_MONTH)) return
        // The picture tells the story only. Gaps in the data and the meaning of the lines are explained beside the player.
        val km = distance(beat.leg.distanceKm ?: return, beat.leg.distanceEstimated)
        drawText(km, topLeft = Offset((size.width - km.size.width) / 2f, floor - 2.dp.toPx() - km.size.height), alpha = alpha)
    }

    /** One line whenever it stays large enough to read at a glance; long names take two. */
    private fun DrawScope.countryText(name: String): TextLayoutResult =
        fitted(name, listOf(40f, 36f, 32f, 29f), COUNTRY_WIDTH, weight = FontWeight.ExtraBold).takeUnless { it.hasVisualOverflow }
            ?: fitted(name, listOf(29f, 26f, 23f), COUNTRY_WIDTH, lines = 2, weight = FontWeight.ExtraBold)

    private fun DrawScope.distance(km: Double, estimated: Boolean): TextLayoutResult {
        val number = "+" + km.roundToLong().let { if (it < 10_000) it.toString() else MotionNumberFormat.format(it, words.locale) }
        val text = buildAnnotatedString {
            if (estimated) withStyle(SpanStyle(fontSize = 25.sp)) { append("≈ ") }
            append(number)
            withStyle(SpanStyle(fontSize = 17.sp)) { append(" km") }
        }
        return measurer.measure(text, style(36f, FontWeight.ExtraBold), maxLines = 1, softWrap = false, density = this)
    }

    /** A journey that cannot be drawn on the globe still gets its turn, with the names that are known. */
    private fun DrawScope.unplacedNames(leg: TravelFilmLeg, floor: Float, alpha: Float) {
        if (alpha <= 0f) return
        val names = listOfNotNull(leg.from.name, leg.to.name).ifEmpty { return }
        val route = fitted(names.joinToString(" – "), listOf(17f, 15f, 13f), TEXT_WIDTH, lines = 2)
        val pad = 14.dp.toPx()
        val box = Size(route.size.width + pad * 2, route.size.height + pad * 1.2f)
        val top = Offset((size.width - box.width) / 2, floor - 6.dp.toPx() - box.height)
        drawRoundRect(palette.space.copy(alpha = 0.72f * alpha), top, box, CornerRadius(14.dp.toPx()))
        drawText(route, topLeft = Offset((size.width - route.size.width) / 2, top.y + pad * 0.6f), alpha = alpha)
    }

    /** Pinned to its place, on the side that the next journey does not cross, and moving with the globe. Near an edge it slides along the frame instead of leaving it. */
    private fun DrawScope.placeLabel(view: GlobeView, point: TravelFilmPoint, leaving: TravelFilmLeg?, alpha: Float) {
        val name = point.title ?: return
        val position = point.vector() ?: return
        if (alpha <= 0f || !view.isVisible(position)) return
        val at = view.project(position) ?: return
        val label = label(name, point, 16f)
        val x = (at.x - label.box.width / 2).coerceIn(EDGE.dp.toPx(), (size.width - EDGE.dp.toPx() - label.box.width).coerceAtLeast(EDGE.dp.toPx()))
        val southward = leaving?.takeIf { it.hasRoute }?.let { leg ->
            val from = leg.from.vector() ?: return@let null
            val to = leg.to.vector() ?: return@let null
            GlobeTangentFrame(from).north dot (GlobeVector.slerp(from, to, 0.02) - from).normalized()
        } ?: 0.0
        val wanted = if (southward < -0.25) at.y - 26.dp.toPx() - label.box.height else at.y + 26.dp.toPx()
        val y = wanted.coerceIn((if (story == null) TOP else STORY_TOP).dp.toPx(), LABEL_BOTTOM.dp.toPx() - label.box.height)
        drawLabel(label, Offset(x, y), alpha)
    }

    private class Label(val text: TextLayoutResult, val point: TravelFilmPoint, val box: Size, val flag: Size, val pad: Offset)

    private fun DrawScope.label(name: String, point: TravelFilmPoint, size: Float): Label {
        val text = fitted(name, listOf(size, size * 0.86f), 210f, color = Color.White)
        val flag = if (hasFlag(point)) Size(size * 1.36f, size * 0.95f) * density else Size.Zero
        val pad = Offset(size * 0.6f, size * 0.3f) * density
        val space = if (flag.width > 0) size * 0.42f * density else 0f
        return Label(text, point, Size(text.size.width + flag.width + space + pad.x * 2, text.size.height + pad.y * 2), flag, pad)
    }

    private fun DrawScope.drawLabel(label: Label, at: Offset, alpha: Float) {
        drawRoundRect(palette.space.copy(alpha = 0.62f * alpha), at, label.box, CornerRadius(label.box.height / 2))
        if (label.flag.width > 0) drawFlag(label.point, Rect(Offset(at.x + label.pad.x, at.y + (label.box.height - label.flag.height) / 2), label.flag), alpha)
        drawText(label.text, topLeft = Offset(at.x + label.box.width - label.pad.x - label.text.size.width, at.y + label.pad.y), alpha = alpha)
    }

    private fun artwork(point: TravelFilmPoint) = countryFlagArtworkKey(point.countryKey, point.flagAssetKey)?.takeIf { it in CUSTOM_FLAGS }
    private fun hasFlag(point: TravelFilmPoint) = artwork(point) != null || point.flagEmoji != null

    private fun DrawScope.drawFlag(point: TravelFilmPoint, box: Rect, alpha: Float) {
        val key = artwork(point)
        if (key != null) {
            clip.reset()
            clip.addRoundRect(androidx.compose.ui.geometry.RoundRect(box, CornerRadius(box.height * 0.16f)))
            drawIntoCanvas { canvas ->
                canvas.saveLayer(box, androidx.compose.ui.graphics.Paint().apply { this.alpha = alpha })
                clipPath(clip) { inset(box.left, box.top, size.width - box.right, size.height - box.bottom) { drawCustomFlag(key) } }
                canvas.restore()
            }
            return
        }
        // Bundled flag glyphs: the same picture on every platform, whatever emoji font the device has.
        val glyph = measurer.measure(point.flagEmoji ?: return, TextStyle(fontSize = (box.width / density / 1.17f).sp, fontFamily = fonts.flags), softWrap = false, density = this)
        drawText(glyph, topLeft = Offset(box.center.x - glyph.size.width / 2f, box.center.y - glyph.size.height / 2f), alpha = alpha)
    }

    // endregion
    // region Finale

    private class Placed(val node: TravelFilmScript.Node, val offset: Offset)

    /** Names that fit around the final globe without covering each other, the busiest places first. Worked out once in dp. */
    private var placed: List<Placed>? = null

    private fun DrawScope.finaleLabels(target: Size): List<Placed> = placed ?: run {
        val views = listOf(timeline.finaleMicros, timeline.totalMicros).map { t ->
            view(target, script.camera.poseAt(t.toDouble()), 1.0)
        }
        val names = script.nodes.withIndex().filter { it.value.point.name != null && timeline.names(it.value.point) }
            .sortedWith(compareBy({ -it.value.visits }, { it.index })).map { it.value }.distinctBy { it.point.title to it.point.countryKey }
        val out = ArrayList<Placed>()
        val taken = views.map { ArrayList<Rect>() }
        for (node in names) {
            if (out.size == MAX_FINALE_LABELS) break
            val at = views.map { view -> node.position.takeIf { view.isVisible(it) && (it dot view.eyeDirection) > 0.36 }?.let(view::project) }
            if (at.any { it == null }) continue
            val box = label(node.point.title ?: continue, node.point, FINALE_LABEL).box
            val gap = 7.dp.toPx()
            val offset = listOf(Offset(gap, -box.height / 2), Offset(-gap - box.width, -box.height / 2), Offset(-box.width / 2, gap), Offset(-box.width / 2, -gap - box.height),
                Offset(gap * 0.6f, gap * 0.6f), Offset(gap * 0.6f, -gap * 0.6f - box.height), Offset(-gap * 0.6f - box.width, gap * 0.6f), Offset(-gap * 0.6f - box.width, -gap * 0.6f - box.height))
                .firstOrNull { o ->
                    views.indices.all { i ->
                        val rect = Rect(at[i]!! + o, box)
                        rect.left > 8.dp.toPx() && rect.right < size.width - 8.dp.toPx() && taken[i].none { it.overlaps(rect.inflate(2.dp.toPx())) }
                    }
                } ?: continue
            views.indices.forEach { i -> taken[i] += Rect(at[i]!! + offset, box) }
            out += Placed(node, offset / density)
        }
        out.also { placed = it }
    }

    private fun DrawScope.drawFinale(view: GlobeView, micros: Long, reduced: Boolean) {
        fun appear(after: Long) = if (reduced) (if (micros >= timeline.journeyEndMicros + timing.labelMaxMicros) 1f else 0f)
            else ((micros - (timeline.finaleMicros - 350_000 + after)) / 300_000f).coerceIn(0f, 1f)
        val labels = appear(0)
        if (labels > 0f && !reduced) for (item in finaleLabels(size)) {
            val at = view.project(item.node.position) ?: continue
            drawLabel(label(item.node.point.title ?: continue, item.node.point, FINALE_LABEL), at + item.offset * density, labels)
        }
        if (story != null) return drawStoryFinale(story, ::appear)
        centred(fitted("${words.text(UiTextTravelFilm.TITLE)} ${script.film.year}", listOf(19f, 17f, 15f), TEXT_WIDTH + 30), TOP + 2f, labels)
        val rows = travelFilmFigures(script.stats, words)
        val heights = if (rows.size == 1) listOf(420f) else listOf(400f, 447f)
        rows.forEachIndexed { r, row -> drawFigures(row, heights[r], appear(120_000L * r)) }
    }

    private fun DrawScope.drawFigures(row: List<Pair<String, String>>, y: Float, alpha: Float, sizes: List<Float> = listOf(28f, 25f, 22f, 19f, 16f), captionDrop: Float = 15f) {
        val width = STATS_WIDTH / row.size
        // One size for the whole row: a longer number must not look less important.
        val size = sizes.firstOrNull { s -> row.all { !fitted(it.first, listOf(s), width - 6, weight = FontWeight.ExtraBold).hasVisualOverflow } } ?: sizes.last()
        row.forEachIndexed { i, (value, caption) ->
            val x = WIDTH / 2 - STATS_WIDTH / 2 + width * (i + 0.5f)
            centred(fitted(value, listOf(size), width - 6, weight = FontWeight.ExtraBold), y - 8, alpha, x)
            centred(fitted(caption, listOf(10.5f, 9.5f, 8.5f), width - 6, lines = 2, weight = FontWeight.Medium, color = MUTED), y + captionDrop, alpha, x)
        }
    }

    /** What the highlight counts, running with the journey and gone before the answer appears. */
    private fun DrawScope.drawTicker(story: TravelFilmStory, micros: Long) {
        val alpha = timeline.fade(micros, timeline.globeMicros, timeline.journeyEndMicros + timing.labelMinMicros, 250_000)
        if (alpha <= 0f) return
        val total = script.film.legs.size
        val value = when (story.kind) {
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.DISTANCE ->
                travelFilmKm(script.kmAt(micros), script.stats.air?.estimated == true, words.locale)
            TravelFilmHighlightKind.NEW_PLACES -> MotionNumberFormat.format(script.newPlacesAt(micros).toLong(), words.locale)
            else -> "${(timeline.beatAt(micros)?.index ?: 0) + 1} / $total"
        }
        // Digits of one width, so a running number does not shake.
        val number = measurer.measure(value, style(30f, FontWeight.ExtraBold).copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, density = this)
        centred(fitted(story.tickerCaption, listOf(14f, 12f), TEXT_WIDTH, color = MUTED), TOP + 8, alpha)
        centred(number, TOP + 34, alpha)
    }

    private fun DrawScope.drawStoryFinale(story: TravelFilmStory, appear: (Long) -> Float) {
        centred(fitted(story.headline, listOf(20f, 18f, 16f, 14f), TEXT_WIDTH + 40), TOP + 4, appear(0))
        centred(fitted(script.film.year.toString(), listOf(13f), TEXT_WIDTH, color = MUTED), TOP + 26, appear(0))
        val pair = story.figures.mapNotNull { (value, noun) -> noun?.let { value to it } }
        if (pair.isNotEmpty()) drawFigures(pair, 400f, appear(120_000), listOf(38f, 32f, 26f, 20f), captionDrop = 26f)
        else centred(fitted(story.figures.single().first, listOf(46f, 40f, 34f, 29f, 24f), STATS_WIDTH, weight = FontWeight.ExtraBold), 402f, appear(120_000))
        story.secondary?.let { drawSecondary(it, story.ends, 444f, appear(240_000)) }
        story.detail?.let { centred(fitted(it, listOf(12.5f, 11.5f, 10.5f), STATS_WIDTH, weight = FontWeight.Medium, color = MUTED), 466f, appear(240_000)) }
        drawFlagRow(story.flags, 456f, appear(240_000))
        story.caption?.let { centred(fitted(it, CAPTION_SIZES, CAPTION_WIDTH, weight = FontWeight.Medium), 489f, appear(480_000)) }
    }

    private fun DrawScope.drawSecondary(text: String, ends: Pair<TravelFilmPoint, TravelFilmPoint>?, y: Float, alpha: Float) {
        val flags = ends?.takeIf { hasFlag(it.first) && hasFlag(it.second) }
        val line = fitted(text, listOf(18f, 16f, 14f, 12f), if (flags == null) STATS_WIDTH else STATS_WIDTH - 56, weight = FontWeight.Bold)
        centred(line, y, alpha)
        if (flags == null || alpha <= 0f) return
        val flag = Size(22f, 15.4f) * density
        val top = y.dp.toPx() - flag.height / 2
        val edge = line.size.width / 2 + 6.dp.toPx()
        drawFlag(flags.first, Rect(Offset(size.width / 2 - edge - flag.width, top), flag), alpha)
        drawFlag(flags.second, Rect(Offset(size.width / 2 + edge, top), flag), alpha)
    }

    /** Flags in the order of the first flight there; what does not fit is counted, not squeezed in. */
    private fun DrawScope.drawFlagRow(points: List<TravelFilmPoint>, y: Float, alpha: Float) {
        val all = points.filter(::hasFlag)
        if (all.isEmpty() || alpha <= 0f) return
        val shown = if (all.size <= MAX_FLAGS) all else all.take(MAX_FLAGS - 1)
        val more = (points.size - shown.size).takeIf { it > 0 }?.let { fitted("+$it", listOf(12f), 40f, color = MUTED) }
        val flag = Size(24f, 16.8f) * density
        val gap = 7.dp.toPx()
        val width = shown.size * flag.width + (shown.size - 1) * gap + (more?.let { gap + it.size.width } ?: 0f)
        var x = (size.width - width) / 2
        for (point in shown) {
            drawFlag(point, Rect(Offset(x, y.dp.toPx() - flag.height / 2), flag), alpha)
            x += flag.width + gap
        }
        more?.let { drawText(it, topLeft = Offset(x, y.dp.toPx() - it.size.height / 2f), alpha = alpha) }
    }

    // endregion

    companion object {
        const val WIDTH = 360f
        const val HEIGHT = 640f
        const val JOURNEY_CENTRE = 0.44
        const val FINALE_CENTRE = 0.363
        const val STORY_FINALE_CENTRE = 0.374
        /** Reels covers the top 12 % and the bottom 22 %; words stay between them. */
        const val TOP = 80f
        const val LABEL_BOTTOM = 366f
        const val COUNTRY_BOTTOM = 494f
        const val COUNTRY_WIDTH = 292f
        const val EDGE = 14f
        const val TEXT_WIDTH = 252f
        const val STORY_TITLE_WIDTH = 304f
        const val STATS_WIDTH = 288f
        const val FINALE_LABEL = 9.5f
        const val MAX_FINALE_LABELS = 12
        /** Place labels of a highlight stay below its running figure. */
        const val STORY_TOP = 136f
        const val MAX_FLAGS = 9
        const val CAPTION_WIDTH = 304f
        val CAPTION_SIZES = listOf(13.5f, 12.5f, 11.5f)
        val MUTED = Color(0xFFC6D0E2)
    }
}

/** An unknown total is left out. The panel beside the player says when a total misses some journeys. */
private fun travelFilmFigures(stats: TravelFilmStats, words: TravelFilmWords): List<List<Pair<String, String>>> {
    fun count(n: Int) = MotionNumberFormat.format(n.toLong(), words.locale)
    val counts = listOfNotNull(
        (count(stats.flights) to words.count(UiTextTravelFilm.STAT_FLIGHTS, stats.flights)).takeIf { stats.flights > 0 },
        (count(stats.ferries) to words.count(UiTextTravelFilm.STAT_FERRIES, stats.ferries)).takeIf { stats.ferries > 0 },
        (count(stats.routePlaces) to words.count(UiTextTravelFilm.STAT_PLACES, stats.routePlaces)).takeIf { stats.routePlaces > 0 },
    )
    val distances = listOfNotNull(
        stats.air?.let { travelFilmKm(it.km, it.estimated, words.locale) to words.text(UiTextTravelFilm.STAT_AIR) },
        stats.sea?.let { travelFilmKm(it.km, it.estimated, words.locale) to words.text(UiTextTravelFilm.STAT_SEA) },
    )
    return if (counts.size + distances.size <= 3) listOf(counts + distances) else listOf(counts, distances)
}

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
import io.tripventory.shared.domain.wrapped.TravelFilmKind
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
            drawJourneyText(view, micros)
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
        val middle = (JOURNEY_CENTRE + (FINALE_CENTRE - JOURNEY_CENTRE) * end).toFloat() * target.height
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
            centred(fitted(words.text(UiTextTravelFilm.TITLE), listOf(28f, 24f, 20f, 17f), TEXT_WIDTH, lines = 2), 268f, alpha)
            centred(fitted(script.film.year.toString(), listOf(92f), 320f, weight = FontWeight.ExtraBold), 334f, alpha)
        }
    }

    private fun DrawScope.drawJourneyText(view: GlobeView, micros: Long) {
        // The country stands on a fixed line and grows upwards; the distance keeps clear of it.
        val span = timeline.countryAt(micros)
        val country = span?.let { words.country(it.point) }?.let { countryText(it) }
        val floor = COUNTRY_BOTTOM.dp.toPx() - (country?.size?.height ?: countryText("X").size.height)
        if (country != null) {
            drawText(country, topLeft = Offset((size.width - country.size.width) / 2f, floor), alpha = timeline.fade(micros, span.startMicros, span.endMicros))
        }
        val current = timeline.beatAt(micros)
        if (timeline.pace == 1.0 || current?.named != false) for (beat in listOfNotNull(current, timeline.beats.getOrNull((current?.index ?: -1) + 1))) {
            if (!beat.leg.hasRoute) incomplete(beat.leg, floor, timeline.fade(micros, beat.startMicros, beat.labelEndMicros))
            else beat.originLabelMicros?.let { (from, until) -> placeLabel(view, beat.leg.from, beat.leg, timeline.fade(micros, from, until)) }
        }
        val beat = timeline.labelAt(micros) ?: return
        val alpha = timeline.fade(micros, beat.labelStartMicros, beat.labelEndMicros)
        placeLabel(view, beat.leg.to, timeline.beats.getOrNull(beat.index + 1)?.leg, alpha)
        if (!beat.leg.hasRoute) return
        val estimate = beat.leg.kind == TravelFilmKind.FERRY && beat.leg.track.size < 2
        var bottom = floor - 2.dp.toPx()
        fun above(text: TextLayoutResult) {
            bottom -= text.size.height
            drawText(text, topLeft = Offset((size.width - text.size.width) / 2f, bottom), alpha = alpha)
        }
        if (estimate) above(fitted(words.text(UiTextTravelFilm.ROUTE_ESTIMATED), listOf(12f, 10.5f), TEXT_WIDTH, weight = FontWeight.Medium))
        above(beat.leg.distanceKm?.let { distance(it, beat.leg.distanceEstimated) }
            ?: fitted(words.text(UiTextTravelFilm.DISTANCE_UNKNOWN), listOf(15f, 13f), TEXT_WIDTH))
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

    private fun DrawScope.incomplete(leg: TravelFilmLeg, floor: Float, alpha: Float) {
        if (alpha <= 0f) return
        val route = fitted("${leg.from.name ?: "?"} – ${leg.to.name ?: "?"}", listOf(17f, 15f, 13f), TEXT_WIDTH, lines = 2)
        val note = fitted(words.noRoute(leg).orEmpty(), listOf(12f, 11f), TEXT_WIDTH, lines = 2, weight = FontWeight.Medium)
        val pad = 14.dp.toPx()
        val box = Size(maxOf(route.size.width, note.size.width) + pad * 2, route.size.height + note.size.height + pad * 1.3f)
        val top = Offset((size.width - box.width) / 2, floor - 6.dp.toPx() - box.height)
        drawRoundRect(palette.space.copy(alpha = 0.72f * alpha), top, box, CornerRadius(14.dp.toPx()))
        drawText(route, topLeft = Offset((size.width - route.size.width) / 2, top.y + pad * 0.6f), alpha = alpha)
        drawText(note, topLeft = Offset((size.width - note.size.width) / 2, top.y + pad * 0.7f + route.size.height), alpha = alpha)
    }

    /** Pinned to its place, on the side that the next journey does not cross, and moving with the globe. Near an edge it slides along the frame instead of leaving it. */
    private fun DrawScope.placeLabel(view: GlobeView, point: TravelFilmPoint, leaving: TravelFilmLeg?, alpha: Float) {
        val name = point.name ?: return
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
        val y = wanted.coerceIn(TOP.dp.toPx(), LABEL_BOTTOM.dp.toPx() - label.box.height)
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
        val names = script.nodes.withIndex().filter { it.value.point.name != null }
            .sortedWith(compareBy({ -it.value.visits }, { it.index })).map { it.value }.distinctBy { it.point.name to it.point.countryKey }
        val out = ArrayList<Placed>()
        val taken = views.map { ArrayList<Rect>() }
        for (node in names) {
            if (out.size == MAX_FINALE_LABELS) break
            val at = views.map { view -> node.position.takeIf { view.isVisible(it) && (it dot view.eyeDirection) > 0.36 }?.let(view::project) }
            if (at.any { it == null }) continue
            val box = label(node.point.name ?: continue, node.point, FINALE_LABEL).box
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
            drawLabel(label(item.node.point.name ?: continue, item.node.point, FINALE_LABEL), at + item.offset * density, labels)
        }
        centred(fitted("${words.text(UiTextTravelFilm.TITLE)} ${script.film.year}", listOf(19f, 17f, 15f), TEXT_WIDTH + 30), TOP + 2f, labels)
        val rows = figures(script.stats)
        val heights = if (rows.size == 1) listOf(420f) else listOf(400f, 447f)
        rows.forEachIndexed { r, row ->
            val alpha = appear(120_000L * r)
            val width = STATS_WIDTH / row.size
            // One size for the whole row: a longer number must not look less important.
            val size = listOf(28f, 25f, 22f, 19f, 16f).let { sizes ->
                sizes.firstOrNull { s -> row.all { !fitted(it.first, listOf(s), width - 6, weight = FontWeight.ExtraBold).hasVisualOverflow } } ?: sizes.last()
            }
            row.forEachIndexed { i, (value, caption) ->
                val x = WIDTH / 2 - STATS_WIDTH / 2 + width * (i + 0.5f)
                centred(fitted(value, listOf(size), width - 6, weight = FontWeight.ExtraBold), heights[r] - 8, alpha, x)
                centred(fitted(caption, listOf(10.5f, 9.5f, 8.5f), width - 6, lines = 2, weight = FontWeight.Medium, color = MUTED), heights[r] + 15, alpha, x)
            }
        }
        val notes = listOfNotNull(
            words.text(UiTextTravelFilm.NOTE_INCOMPLETE, script.film.incompleteLegs).takeIf { script.film.incompleteLegs > 0 },
            words.text(UiTextTravelFilm.NOTE_FERRY).takeIf { script.film.estimatedCrossings },
        )
        if (notes.isNotEmpty()) centred(fitted(notes.joinToString(" "), listOf(9.5f, 8.5f), STATS_WIDTH, lines = 2, weight = FontWeight.Medium, color = MUTED), 485f, appear(240_000))
    }

    /** True figures only. An unknown total is left out, a partial one says so in its caption. */
    private fun figures(stats: TravelFilmStats): List<List<Pair<String, String>>> {
        fun count(n: Int) = MotionNumberFormat.format(n.toLong(), words.locale)
        fun caption(text: String, complete: Boolean) = text.let { if (complete) it else words.text(UiTextTravelFilm.STAT_PARTIAL, it) }
        val counts = listOfNotNull(
            (count(stats.flights) to words.count(UiTextTravelFilm.STAT_FLIGHTS, stats.flights)).takeIf { stats.flights > 0 },
            (count(stats.ferries) to words.count(UiTextTravelFilm.STAT_FERRIES, stats.ferries)).takeIf { stats.ferries > 0 },
            (count(stats.routePlaces) to caption(words.count(UiTextTravelFilm.STAT_PLACES, stats.routePlaces), stats.routePlacesComplete)).takeIf { stats.routePlaces > 0 },
        )
        val distances = listOfNotNull(
            stats.air?.let { travelFilmKm(it.km, it.estimated, words.locale) to caption(words.text(UiTextTravelFilm.STAT_AIR), it.complete) },
            stats.sea?.let { travelFilmKm(it.km, it.estimated, words.locale) to caption(words.text(UiTextTravelFilm.STAT_SEA), it.complete) },
        )
        return if (counts.size + distances.size <= 3) listOf(counts + distances) else listOf(counts, distances)
    }

    // endregion

    companion object {
        const val WIDTH = 360f
        const val HEIGHT = 640f
        const val JOURNEY_CENTRE = 0.44
        const val FINALE_CENTRE = 0.363
        /** Reels covers the top 12 % and the bottom 22 %; words stay between them. */
        const val TOP = 80f
        const val LABEL_BOTTOM = 366f
        const val COUNTRY_BOTTOM = 494f
        const val COUNTRY_WIDTH = 292f
        const val EDGE = 14f
        const val TEXT_WIDTH = 252f
        const val STATS_WIDTH = 288f
        const val FINALE_LABEL = 9.5f
        const val MAX_FINALE_LABELS = 12
        val MUTED = Color(0xFFC6D0E2)
    }
}

package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.globe.GlobeFlag
import io.tripventory.compose.globe.drawGlobeFlag
import io.tripventory.compose.globe.isoFlagEmoji
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.compose.wrapped.film.FilmGround
import io.tripventory.compose.wrapped.film.FilmPanes
import io.tripventory.compose.wrapped.film.FilmType
import io.tripventory.compose.wrapped.film.TravelFilmFonts
import io.tripventory.compose.wrapped.film.YearMapCamera
import io.tripventory.compose.wrapped.film.YearMapDigits
import io.tripventory.compose.wrapped.film.YearMapLand
import io.tripventory.shared.domain.timeline.TimelineFigure
import io.tripventory.shared.domain.timeline.TimelineHookKind
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelinePlanner
import io.tripventory.shared.domain.timeline.TimelineRecordKind
import io.tripventory.shared.domain.timeline.TimelineScene
import io.tripventory.shared.domain.timeline.TimelineSceneKind
import io.tripventory.shared.domain.timeline.TimelineShot
import io.tripventory.shared.domain.timeline.TimelineShotRole
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws any frame of the film of a Google Timeline. The preview, the covers and the MP4 all call [draw]. It stands on the
 * same map, paper and type as "My year on the map" and knows nothing beyond the plan.
 */
internal class TimelineFilmPainter(
    private val script: TimelineFilmScript, private val words: TimelineWords, private val firstMonth: (String) -> Int?,
    private val measurer: TextMeasurer, private val fonts: TravelFilmFonts, private val mark: ImageBitmap?,
    /** A photo of the person by its number, already upright and no larger than the picture needs. */
    private val photo: (String) -> ImageBitmap? = { null },
) {
    private val plan = script.plan
    private val geometry = script.geometry
    private val type = FilmType(measurer, fonts)
    private val icons = TimelineIcons()
    private val photos = TimelinePhotoLayer(plan, photo)
    private val scope = CanvasDrawScope()
    private val kept = FilmPanes()
    private var panes: FilmPanes? = null
    /** One year in full, or the first over the last when the history spans several. */
    private val several = plan.years?.let { it.first != it.last } == true
    private val cut = YearMapDigits.cut(plan.years?.let { if (several) it.first % 100 * 100 + it.last % 100 else it.first } ?: 0, 42f, 396f, 996f, 34f)
    private val most = listOf(Offset.Zero, Offset(W, H), Offset(W, 0f), Offset(0f, H)).maxOf { (it - cut.pivot).getDistance() } * 1.05f / cut.radius
    private val paper = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(-W, -H, 2 * W, 2 * H)); addPath(cut.path) }
    private val reveals = plan.reveals.associate { it.key to it.frame }
    private val intro = plan.shots.first().end
    private val finale = plan.shots.last().start

    fun draw(canvas: Canvas, target: Size, frame: Int, reduced: Boolean = false) =
        scope.draw(Density(1f, 1f), LayoutDirection.Ltr, canvas, target) { picture(frame, reduced) }

    /** The same picture in full size for a film, where most of the light is painted only once. */
    fun film(canvas: Canvas, frame: Int) { panes = kept; try { draw(canvas, PICTURE, frame) } finally { panes = null } }

    fun cover(frame: Int): ImageBitmap = ImageBitmap(W.toInt(), H.toInt()).also { draw(Canvas(it), Size(W, H), frame) }

    /** 1080 × 1350 with the words and figures set again for it, not a crop that cuts them. */
    fun portrait(frame: Int): ImageBitmap = ImageBitmap(W.toInt(), 1350).also { image ->
        scope.draw(Density(1f, 1f), LayoutDirection.Ltr, Canvas(image), Size(W, 1350f)) {
            val shot = plan.shotAt(frame)
            withTransform({ translate(0f, -270f) }) { map(script.camera(frame), frame, 0f, shot) }
            with(FilmGround) { drawWordShade(1f, .8f, 460f, 760f) }
            withTransform({ translate(0f, -150f) }) { if (shot.role == TimelineShotRole.FINALE) heading(1f) else caption(shot, frame, 1f) }
            withTransform({ translate(0f, -190f) }) { figures(frame, 1f, if (shot.role == TimelineShotRole.FINALE) 1f else 0f) }
            with(type) { signature(mark, 1f, 1286f) }
        }
    }

    fun DrawScope.picture(frame: Int, reduced: Boolean) {
        scale(size.width / W, size.height / H, Offset.Zero) {
            val shot = plan.shotAt(frame)
            val opened = if (reduced) 1f else script.opened(frame, most)
            val cover = max(1 - ramp(frame, intro - 18, 16), ramp(frame, script.closeFrame, 8))
            map(script.camera(frame, reduced), frame, cover, shot)
            val shown = photos.shown(shot, frame, script)
            words(frame, shot, 1 - shown)
            if (shown > 0f) with(photos) { drawPhoto(shot, shown, script.camera(frame, reduced), script) }
            if (reduced) { if (cover > 0f) with(FilmGround) { drawCutPaper(cut, paper, 1f, cover) } }
            else if (opened < most) with(FilmGround) { drawCutPaper(cut, paper, opened, 1f) }
            val said = if (reduced) cover else max(1 - ramp(frame, intro - 24, 9), ramp(frame, plan.frames - 8, 8))
            if (cover > 0f) opening(said)
        }
    }

    // region Map

    private fun DrawScope.map(camera: YearMapCamera, frame: Int, cover: Float, shot: TimelineShot) {
        val matrix = camera.matrix()
        val pixel = (1 / camera.scale).toFloat()
        val close = FilmGround.closeness(camera.scale, script.world.scale)
        val view = FilmGround.visible(matrix)
        val lit = Offset(540f, camera.focusY.toFloat())
        with(FilmGround) { drawGround(geometry, camera.scale, matrix, view, close, cover, lit, panes) }
        withTransform({ transform(matrix) }) {
            for (land in geometry.order) if (land.bounds.overlaps(view)) country(land, camera.scale, pixel, close, frame, cover)
        }
        // So close the simplified coast would be a lie: a plain sheet stands there instead, and only the recorded way is drawn.
        val sheet = ((camera.scale - 45_000) / 110_000).coerceIn(0.0, 1.0).toFloat()
        if (sheet > 0f) { drawRect(P.land.copy(alpha = sheet), size = PICTURE); grid(camera, sheet) }
        marks(matrix, camera, frame, cover)
        if (shot.role == TimelineShotRole.SCENE) scene(shot.scene!!, shot, matrix, camera, frame, sheet)
        if (shot.role == TimelineShotRole.OPENING && plan.hook.points.size in 1..12) for (p in script.ways.getValue("hook")) spot(matrix.map(p), 1f, .8f)
    }

    private fun fill(key: String, frame: Int, cover: Float): Float {
        // The opening shows a promise of the map, without moving the count.
        val promised = if (plan.hook.kind != TimelineHookKind.MAP && plan.hook.countries.isNotEmpty() && key !in plan.hook.countries && frame < intro) 0f else cover
        return max(promised, reveals[key]?.let { soft(ramp(frame, it, 16)) } ?: 0f)
    }

    private fun DrawScope.country(land: YearMapLand, scale: Double, pixel: Float, close: Float, frame: Int, cover: Float) {
        val amount = fill(land.key, frame, cover)
        if (amount <= 0f) return
        val shape = land.shape(scale)
        val home = land.key in plan.home
        val color = if (home) P.earlier else P.returning
        if (amount >= 1f || cover > 0f) drawPath(shape.path, color.copy(alpha = amount))
        else clipPath(shape.path) {
            // The colour runs in from the coast, as on the map of the year.
            drawPath(shape.path, color.copy(alpha = .25f * amount))
            drawPath(shape.path, color, style = Stroke(min(land.bounds.width, land.bounds.height) * 1.24f * amount, join = StrokeJoin.Round))
        }
        val pulse = pulse(land.key, frame)
        if (pulse > 0f) drawPath(shape.path, Color.White.copy(alpha = .3f * pulse))
        drawPath(shape.outline, P.ink.copy(alpha = .62f * amount), style = Stroke((1.1f + 1.3f * close) * pixel, join = StrokeJoin.Round))
        if (home) drawPath(shape.outline, P.earlierEdge.copy(alpha = .55f * amount), style = Stroke((.8f + 1.2f * close) * pixel, join = StrokeJoin.Round))
        else clipPath(shape.path) { drawPath(shape.outline, P.returningEdge.copy(alpha = amount), style = Stroke(min(3.4f + 8f * close, max(3.4f, land.piece / pixel * .04f)) * pixel, join = StrokeJoin.Round)) }
    }

    /** One breath of light when a country arrives, and a fainter one when the film comes back to it. */
    private fun pulse(key: String, frame: Int): Float {
        fun glow(start: Int, strength: Float) = sin(((frame - start) / 26f).coerceIn(0f, 1f) * PI).toFloat() * strength
        val first = reveals[key] ?: return 0f
        return max(glow(first + 8, 1f), plan.shots.filter { it.role == TimelineShotRole.SCENE && key in it.countries && it.start > first }.maxOfOrNull { glow(it.start + 12, .55f) } ?: 0f)
    }

    /** Very small countries get a mark at their true place; marks that would touch become smaller instead of moving. */
    private fun DrawScope.marks(matrix: Matrix, camera: YearMapCamera, frame: Int, cover: Float) {
        class Mark(val at: Offset, val shown: Float, var r: Float, val home: Boolean)
        val marks = geometry.order.mapNotNull { land ->
            val shown = (1 - (land.piece * camera.scale.toFloat() - 26f) / 26f).coerceIn(0f, 1f) * fill(land.key, frame, cover)
            if (shown <= 0f) null else Mark(matrix.map(land.center), shown, 15f + 4f * pulse(land.key, frame), land.key in plan.home)
        }
        for (i in marks.indices) for (j in 0 until i) {
            val (a, b) = marks[i] to marks[j]
            val space = (a.at - b.at).getDistance() - 3f
            if (space < a.r + b.r) { val share = space * a.r / (a.r + b.r); a.r = min(a.r, max(share, 6.5f)); b.r = min(b.r, max(space - share, 6.5f)) }
        }
        for (m in marks) {
            drawCircle(P.ink.copy(alpha = .72f * m.shown), m.r + 2.4f, m.at)
            drawCircle((if (m.home) P.earlier else P.returning).copy(alpha = m.shown), m.r, m.at)
            drawCircle((if (m.home) P.earlierEdge else P.returningEdge).copy(alpha = m.shown), m.r - m.r * .11f, m.at, style = Stroke((m.r * .22f).coerceAtLeast(1.4f)))
        }
    }

    private fun DrawScope.spot(at: Offset, alpha: Float, size: Float = 1f) {
        drawCircle(P.ink.copy(alpha = .7f * alpha), 20f * size, at)
        drawCircle(P.milestone.copy(alpha = alpha), 15f * size, at)
        drawCircle(P.type.copy(alpha = alpha), 6f * size, at)
    }

    private fun DrawScope.scene(scene: TimelineScene, shot: TimelineShot, matrix: Matrix, camera: YearMapCamera, frame: Int, sheet: Float) {
        val way = script.ways.getValue(scene.id)
        val arrive = soft(ramp(frame, shot.start + shot.frames / 5, 12)) * (1 - ramp(frame, shot.end - 4, 4))
        if (way.isEmpty() || arrive <= 0f) return
        val points = way.map(matrix::map)
        val run = ((frame - shot.start - shot.frames * .22f) / (shot.frames * .62f)).coerceIn(0f, 1f)
        when {
            scene.traced -> trace(points, scene.modes.firstOrNull(), run, arrive, camera, sheet)
            scene.kind == TimelineSceneKind.RECORD && scene.record == TimelineRecordKind.FARTHEST_PAIR -> {
                // A measured distance and not a flight: a dotted line, and nobody moves along it.
                drawLine(P.milestone.copy(alpha = .85f * arrive), points[0], points[0] + (points[1] - points[0]) * soft(run), 5f, StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(2f, 16f)))
                points.forEach { spot(it, arrive) }
            }
            scene.kind == TimelineSceneKind.DAY -> {
                val reached = (run * points.size).toInt()
                points.forEachIndexed { i, p -> if (i <= reached) spot(p, arrive * if (i == reached) 1f else .6f, if (i == reached) 1.1f else .8f) }
            }
            scene.kind == TimelineSceneKind.RETURN -> {
                // Same place, same picture: only the ring of the second visit joins the first.
                spot(points[0], arrive)
                drawCircle(P.returningEdge.copy(alpha = arrive), 40f, points[0], style = Stroke(4f))
                val again = soft(ramp(frame, shot.start + shot.frames / 2, 14)) * arrive
                if (again > 0f) drawCircle(P.milestone.copy(alpha = again), 40f + 26f * again, points[0], style = Stroke(5f))
            }
            else -> {
                points.take(12).forEach { p ->
                    spot(p, arrive)
                    val ring = ramp(frame, shot.start + shot.frames / 5, 22)
                    if (ring < 1f) drawCircle(P.milestone.copy(alpha = .8f * (1 - ring)), 20f + 70f * soft(ring), p, style = Stroke(4f))
                }
                // Two ends and a sign of the ship between them. Without a recorded way there is no line and nothing moves.
                val ship = scene.modes.firstOrNull()
                if (scene.kind == TimelineSceneKind.CROSSING && points.size == 2 && plan.transport && ship != null) with(icons) { drawBadge(ship, (points[0] + points[1]) / 2f, 40f, arrive, 1f) }
            }
        }
    }

    private val measure = PathMeasure()

    /** The recorded way grows with the distance covered. The last piece of it is where the traveller is. */
    private fun DrawScope.trace(points: List<Offset>, mode: TimelineMode?, run: Float, alpha: Float, camera: YearMapCamera, sheet: Float) {
        // Points closer than a pixel and a half cannot be seen and only make the direction shake.
        val kept = ArrayList<Offset>()
        points.forEachIndexed { i, p -> if (kept.isEmpty() || i == points.lastIndex || (p - kept.last()).getDistance() > 1.5f) kept += p }
        val path = Path().apply { kept.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else { val a = kept[i - 1]; quadraticTo(a.x, a.y, (a.x + p.x) / 2, (a.y + p.y) / 2) } }; lineTo(kept.last().x, kept.last().y) }
        measure.setPath(path, false)
        val e = run * run * (3 - 2 * run)
        val at = measure.length * e
        val shown = Path().also { measure.getSegment(0f, at, it, true) }
        drawPath(path, P.type.copy(alpha = .16f * alpha), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(shown, P.ink.copy(alpha = .6f * alpha), style = Stroke(14f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(shown, P.milestone.copy(alpha = alpha), style = Stroke(7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (at > 0f) {
            val here = measure.getPosition(at)
            // The heading looks a little back and ahead, so a noisy fix does not spin the vehicle.
            val a = measure.getPosition(max(0f, at - 34f)); val b = measure.getPosition(min(measure.length, at + 34f))
            if (mode != null) with(icons) { drawOnWay(mode, here, atan2(b.y - a.y, b.x - a.x), alpha) } else spot(here, alpha)
        }
        if (sheet > .5f) ruler(camera, alpha)
    }

    /** A quiet net in real kilometres, so a way without a coast still has a scale. */
    private fun DrawScope.grid(camera: YearMapCamera, alpha: Float) {
        val km = metres(camera) * 1000
        val step = listOf(.5f, 1f, 2f, 5f, 10f, 20f).firstOrNull { it * km >= 110f } ?: return
        var x = 540f % (step * km); while (x < W) { drawLine(P.graticule.copy(alpha = .1f * alpha), Offset(x, 0f), Offset(x, H), 1.6f); x += step * km }
        var y = MIDDLE % (step * km); while (y < H) { drawLine(P.graticule.copy(alpha = .1f * alpha), Offset(0f, y), Offset(W, y), 1.6f); y += step * km }
    }
    private fun metres(camera: YearMapCamera): Float {
        val m = camera.matrix(); val p = io.tripventory.compose.wrapped.film.YearMapProjection
        // One thousandth of a degree of latitude, measured where the camera looks. Doubles: the difference is tiny.
        return (abs(p.y((camera.lat + .01) * p.RAD) - p.y((camera.lat - .01) * p.RAD)) * m.values[Matrix.ScaleY] / (.02 * 111_195)).toFloat()
    }
    private fun DrawScope.ruler(camera: YearMapCamera, alpha: Float) {
        val km = metres(camera) * 1000
        val n = listOf(20, 10, 5, 2, 1).firstOrNull { it * km <= 260f } ?: return
        drawLine(P.quietType.copy(alpha = alpha), Offset(130f, 1052f), Offset(130f + n * km, 1052f), 4f, StrokeCap.Round)
        with(type) { put(text("$n km", 32f, FontWeight.Medium, P.quietType, 300f), 130f, 1036f, alpha) }
    }

    // endregion
    // region Words

    private fun DrawScope.opening(alpha: Float) = with(type) {
        if (alpha <= 0f) return@with
        val value = words.hook(plan.hook)
        val one = text(value, 62f, FontWeight.Bold, P.type, 2_000f)
        if (one.size.width <= FilmType.WIDTH) center(one, 330f, alpha)
        else {
            val at = value.indices.filter { value[it] == ' ' }.minByOrNull { abs(it - value.length / 2) }
            if (at == null) center(fitted(value, listOf(56f, 48f), FilmType.WIDTH), 330f, alpha)
            else { center(text(value.take(at), 58f, FontWeight.Bold, P.type, FilmType.WIDTH), 274f, alpha); center(text(value.drop(at + 1), 58f, FontWeight.Bold, P.type, FilmType.WIDTH), 342f, alpha) }
        }
        if (several) center(text(words.range(plan), 48f, FontWeight.Medium, P.quietType, FilmType.WIDTH), 1546f, alpha)
    }

    private fun DrawScope.words(frame: Int, shot: TimelineShot, room: Float) {
        val open = min(ramp(frame, intro - 8, 9), 1 - ramp(frame, script.closeFrame, 9))
        if (open <= 0f) return
        with(FilmGround) { drawWordShade(open, .86f, 595f, 1018f, panes) }
        val closing = open * (1 - ramp(frame, script.closeFrame, 5))
        figures(frame, closing * room, if (shot.role == TimelineShotRole.FINALE) soft(ramp(frame, finale, 13)) else 0f)
        // A name is there from the first frames of its picture to the last ones, so it keeps its full time.
        val alpha = min(ramp(frame, shot.start, 4), if (shot.role == TimelineShotRole.FINALE) 1f else 1 - ramp(frame, shot.end - 3, 3)) * closing
        when (shot.role) {
            TimelineShotRole.FINALE -> { heading(alpha); with(type) { signature(mark, alpha) } }
            TimelineShotRole.OPENING -> Unit
            else -> caption(shot, frame, alpha, room)
        }
    }

    private fun DrawScope.caption(shot: TimelineShot, frame: Int, alpha: Float, room: Float = 1f) {
        when (shot.role) {
            TimelineShotRole.NAMES -> if (shot.countries.size == 1) {
                val key = shot.countries.single()
                label(listOf(key), null, alpha)
                with(type) { name(words.country(key), alpha); firstMonth(key)?.let { center(text(words.date(it, plan), 48f, FontWeight.Medium, P.quietType, FilmType.WIDTH), 504f, alpha) } }
            } else {
                label(shot.countries.take(6), null, alpha)
                with(type) {
                    name("+${shot.countries.size} ${words.figure(TimelineFigure(io.tripventory.shared.domain.timeline.TimelineFigureKind.COUNTRIES, shot.countries.size))}", alpha)
                    center(text(shot.countries.take(3).joinToString(" · ", transform = words::country) + if (shot.countries.size > 3) " …" else "", 44f, FontWeight.Medium, P.quietType, FilmType.WIDTH), 504f, alpha)
                }
            }
            TimelineShotRole.SCENE -> {
                val scene = shot.scene!!
                val said = words.caption(scene, plan, script.kind(scene))
                val flags = scene.countries.take(if (scene.record == TimelineRecordKind.COUNTRIES_WEEK) 6 else 2)
                label(flags, said.label, alpha)
                with(type) {
                    name(said.title, alpha)
                    if (scene.kind == TimelineSceneKind.RETURN && scene.monthBefore != null) {
                        // The dates change in place while the picture stands still.
                        val (before, after) = said.detail!!.split(" → ").let { it.first() to it.last() }
                        val turn = ramp(frame, shot.start + shot.frames / 2, 8)
                        center(text(if (turn < .5f) before else after, 48f, FontWeight.Medium, P.quietType, FilmType.WIDTH), 504f, alpha * abs(turn * 2 - 1))
                    } else said.detail?.let { center(fittedQuiet(it), 504f, alpha) }
                }
                strip(scene, shot, frame, alpha * room)
            }
            TimelineShotRole.SWEEP -> sweep(shot, frame, alpha)
            else -> Unit
        }
    }

    private fun fittedQuiet(value: String) = listOf(48f, 42f, 36f).map { type.text(value, it, FontWeight.Medium, P.quietType, 2_000f) }.firstOrNull { it.size.width <= FilmType.WIDTH } ?: type.text(value, 36f, FontWeight.Medium, P.quietType, FilmType.WIDTH)

    /** Flags with a word beside them, over the name. */
    private fun DrawScope.label(keys: List<String>, value: String?, alpha: Float) {
        val flags = keys.mapNotNull { GlobeFlag.of(isoFlagEmoji(it), it, null) }
        val word = value?.let { type.text(it, 44f, FontWeight.Bold, P.returningEdge, if (flags.size > 2) 500f else 700f) }
        val flagsWidth = if (flags.isEmpty()) 0f else flags.size * 104f - 12f
        val space = if (flags.isNotEmpty() && word != null) 28f else 0f
        var x = 540f - (flagsWidth + space + (word?.size?.width ?: 0)) / 2
        for (flag in flags) { drawGlobeFlag(flag, Rect(x, 252f, x + 92f, 321f), measurer, fonts.flags, alpha); x += 104f }
        word?.let { with(type) { put(it, 540f - (flagsWidth + space + it.size.width) / 2 + flagsWidth + space, 302f, alpha) } }
    }

    /** One badge per way of moving, lit in the order of the day. */
    private fun DrawScope.strip(scene: TimelineScene, shot: TimelineShot, frame: Int, alpha: Float) {
        if (!plan.transport || scene.kind != TimelineSceneKind.DAY || scene.modes.isEmpty()) return
        val run = ((frame - shot.start - shot.frames * .22f) / (shot.frames * .62f)).coerceIn(0f, 1f)
        val step = 104f
        val from = 540f - step * (scene.modes.size - 1) / 2
        if (scene.modes.size > 1) drawLine(P.coast.copy(alpha = .8f * alpha), Offset(from, STRIP), Offset(from + step * (scene.modes.size - 1), STRIP), 4f)
        scene.modes.forEachIndexed { i, mode ->
            val lit = if (scene.modes.size == 1) 1f else soft(((run * scene.modes.size - i) * 2.5f).coerceIn(0f, 1f))
            with(icons) { drawBadge(mode, Offset(from + step * i, STRIP), 36f + 4f * lit, alpha, lit) }
        }
    }

    /** The months run by while the rest of the map fills up. */
    private fun DrawScope.sweep(shot: TimelineShot, frame: Int, alpha: Float) {
        // A flag belongs to the month its country arrived in and leaves with it.
        val recent = plan.reveals.filter { it.frame in maxOf(shot.start, frame - 30)..frame }.takeLast(5)
        recent.lastOrNull()?.let { label(recent.map { it.key }, null, alpha * (1 - ramp(frame, it.frame + 22, 8))) }
        with(type) {
            val first = plan.firstMonth; val last = plan.lastMonth
            if (first != null && last != null) {
                val at = TimelinePlanner.monthAt(shot, frame, first, last)
                name(words.month(at), alpha)
                center(figure("${at / 12}", 56f, P.quietType), 512f, alpha)
            } else name(words.text("timeline.scene.whole"), alpha)
        }
    }

    private fun DrawScope.heading(alpha: Float) = with(type) {
        val range = words.range(plan)
        center(if (several) fitted(range, listOf(132f, 112f, 96f), FilmType.WIDTH) else figure(range, 166f, P.type), 426f, alpha)
        center(text(words.text("timeline.title"), 48f, FontWeight.Medium, P.quietType, FilmType.WIDTH), 486f, alpha)
    }

    /** The running count, which the last picture joins with at most two more figures. */
    private fun DrawScope.figures(frame: Int, alpha: Float, arrived: Float) = with(type) {
        val n = if (frame >= finale) plan.countries.size else plan.counter(frame)
        if (n == 0) return@with
        val main = figure(n.toString(), 250f, P.type)
        val noun = text(words.figure(TimelineFigure(io.tripventory.shared.domain.timeline.TimelineFigureKind.COUNTRIES, n)), LABEL, FontWeight.Bold, P.type, FilmType.WIDTH)
        val sides = plan.figures.drop(1).map { figure(it.value.toString(), SIDE, P.type) to text(words.figure(it), LABEL, FontWeight.Medium, P.quietType, 400f) }
        val wide = max(main.size.width, noun.size.width).toFloat()
        val widths = sides.map { max(it.first.size.width, it.second.size.width).toFloat() }
        val room = wide + widths.sumOf { it + 50.0 }.toFloat()
        val fit = 1 - (1 - min(1f, 790f / room)) * arrived
        // Left, middle, right; with one more figure the pair shares the middle.
        val left = widths.getOrNull(0) ?: 0f; val right = widths.getOrNull(1) ?: 0f
        val shift = if (widths.size == 2) (left - right) / 2 else if (widths.size == 1) (left + 50f) / 2 else 0f
        withTransform({ scale(fit, fit, Offset(540f, FIGURE)) }) {
            val x = 540f + shift * arrived
            center(main, FIGURE, alpha, x); center(noun, FIGURE + 60f, alpha, x)
            sides.forEachIndexed { i, (value, label) ->
                val at = if (i == 0) x - wide / 2 - 50f - left / 2 else x + wide / 2 + 50f + right / 2
                center(value, FIGURE, alpha * arrived, at); center(label, FIGURE + 60f, alpha * arrived, at)
            }
        }
    }

    // endregion

    companion object {
        private const val W = FilmGround.W
        private const val H = FilmGround.H
        private val PICTURE = FilmGround.PICTURE
        private val P = YearMapPalette
        private const val FIGURE = 1280f
        private const val SIDE = 136f
        private const val LABEL = 46f
        private const val STRIP = 1030f
        private const val MIDDLE = 806f
        private fun ramp(frame: Int, start: Int, length: Int): Float = ((frame - start).toFloat() / length).coerceIn(0f, 1f)
        private fun soft(t: Float): Float = 1 - (1 - t) * (1 - t) * (1 - t)
    }
}

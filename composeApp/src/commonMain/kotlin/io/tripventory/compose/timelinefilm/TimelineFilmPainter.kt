package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.compose.wrapped.film.FilmType
import io.tripventory.compose.wrapped.film.TravelFilmFonts
import io.tripventory.shared.domain.timeline.TimelineLength
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelineTitle
import io.tripventory.shared.domain.timeline.TimelineVector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the film stands on besides the plan. It is read once and shared by every painter. */
internal class TimelineScenery(val globe: TimelineGlobe, val models: TimelineModels)

/**
 * Draws any frame of the film of a Google Timeline: one line, one year. The preview, the covers and the MP4 all call [draw].
 * Its type, its colours and its signature are those of "My year on the map", and it knows nothing beyond the plan.
 */
internal class TimelineFilmPainter(
    private val plan: TimelinePlan, scenery: TimelineScenery, private val words: TimelineWords,
    measurer: TextMeasurer, fonts: TravelFilmFonts, private val mark: ImageBitmap?,
) {
    private val globe = scenery.globe
    private val board = scenery.models.Board()
    private val type = FilmType(measurer, fonts)
    private val scope = CanvasDrawScope()
    private val last = plan.run - 1.0

    fun draw(canvas: Canvas, target: Size, frame: Int, reduced: Boolean = false) =
        scope.draw(Density(1f, 1f), LayoutDirection.Ltr, canvas, target) { picture(frame.toDouble(), reduced) }

    /** Picture [shot] of a film in full size. There are enough of them for a calm eye, so each one stays sharp. */
    fun film(canvas: Canvas, shot: Int) = scope.draw(Density(1f, 1f), LayoutDirection.Ltr, canvas, PICTURE) { picture(shot / TimelineLength.PICTURES.toDouble(), false) }

    fun cover(frame: Int): ImageBitmap = ImageBitmap(FILM_WIDTH, FILM_HEIGHT).also { draw(Canvas(it), PICTURE, frame) }

    /** 1080 × 1350 with the words and figures set again for it, not a crop that cuts them. */
    fun portrait(frame: Int): ImageBitmap = ImageBitmap(FILM_WIDTH, 1350).also { image ->
        scope.draw(Density(1f, 1f), LayoutDirection.Ltr, Canvas(image), Size(W, 1350f)) { translate(0f, -210f) { picture(frame.toDouble(), true) } }
    }

    /** [reduced] stands still where the film would fly: for people who asked their device for less movement. */
    fun DrawScope.picture(frame: Double, reduced: Boolean) {
        scale(size.width / W, size.width / W, Offset.Zero) {
            val f = frame - TimelinePlan.HOOK - TimelinePlan.REWIND
            when {
                f < 0 -> opening(frame, reduced)
                frame < plan.finale -> { ground(f, reduced); hud(f) }
                frame < plan.end -> if (plan.moon) moon(frame - plan.finale) else laps(frame - plan.finale, reduced)
                else -> closing(frame - plan.end, reduced)
            }
        }
    }

    // region The line

    private val start = TimelineVector.of(38.0, 16.0)
    private fun eye(f: Double, reduced: Boolean): TimelineEye {
        val b = if (reduced) 1.0 else ease(f / 24); val height = WIDE * (1 - b) + plan.height(f) * b
        val near = ((.85 - height) / .6).coerceIn(0.0, 1.0)
        return TimelineEye(start * (1 - b) + plan.look(f) * b, height, (.14 + .4 * near) * b)
    }

    private fun DrawScope.ground(f: Double, reduced: Boolean = false) {
        val eye = eye(f, reduced)
        with(globe) { drawSky(eye); drawEarth(eye) }
        line(eye, f, 1f, 0f, true)
    }

    /** Everything travelled so far with one pen. The newest journey has the colour of what carried it. */
    private fun DrawScope.line(eye: TimelineEye, f: Double, dim: Float, bright: Float, hot: Boolean) {
        val (now, share) = plan.at(f)
        val old = Path(); val fresh = ArrayList<Triple<Path, TimelineMode?, Int>>()
        for (i in 0..now) {
            val s = plan.spans[i]
            val own = hot && s.trip == plan.spans[now].trip && now - i < 9
            val path = if (own) Path() else old
            val until = if (i == now) s.passed(share) else s.points.lastIndex
            var on = false; var x = 0f; var y = 0f
            fun put(p: TimelineVector, end: Boolean) {
                if (!eye.sees(p)) { on = false; return }
                val at = eye.project(p)
                if (at.x !in -3_000f..4_000f || at.y !in -3_000f..5_000f) { on = false; return }
                // What is closer than a pixel and a half cannot be seen and only costs time.
                if (!plan.journey.preserveRouteGeometry && on && !end && abs(at.x - x) + abs(at.y - y) < 1.5f) return
                if (on) path.lineTo(at.x, at.y) else path.moveTo(at.x, at.y)
                on = true; x = at.x; y = at.y
            }
            for (k in 0..until) put(s.points[k], k == until && i != now)
            if (i == now) put(s.at(share), true)
            for (side in s.sides) {
                val part = if (i < now) 1.0 else ((share - side.from) / (side.to - side.from)).coerceIn(0.0, 1.0)
                if (part <= 0) continue
                on = false; val n = part * side.points.lastIndex
                for (k in 0..n.toInt()) put(side.points[k], k == side.points.lastIndex)
                if (n < side.points.lastIndex) n.toInt().let { k -> put(side.points[k] + (side.points[k + 1] - side.points[k]) * (n - k), true) }
            }
            if (own) fresh += Triple(path, s.mode, now - i)
        }
        fun glow(path: Path, color: Color, alpha: Float, width: Float, effect: PathEffect? = null) = drawPath(path, color.copy(alpha = (alpha * dim).coerceIn(0f, 1f)), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect), blendMode = BlendMode.Screen)
        glow(old, P.returning, .05f + .05f * bright, 15f); glow(old, P.returning, .09f + .09f * bright, 8f); glow(old, OLD, .5f + .32f * bright, 2.2f + .5f * bright)
        for ((path, mode, age) in fresh) {
            val k = 1 - age / 14f; val color = color(mode); val dash = DASH[mode]
            glow(path, color, .06f * k, 27f); glow(path, color, .11f * k, 16f); glow(path, color, .24f * k, 8.5f)
            if (dash != null) glow(path, color, .35f * k, 2f)
            glow(path, color, k, if (dash != null) 4.6f else 3.7f, dash?.let { PathEffect.dashPathEffect(it) })
        }
    }

    private fun DrawScope.light(at: Offset, size: Float, alpha: Float) {
        drawCircle(Brush.radialGradient(0f to P.milestone.copy(alpha = .62f * alpha), .35f to P.milestone.copy(alpha = .18f * alpha), 1f to Color.Transparent, center = at, radius = 70f * size), 70f * size, at, blendMode = BlendMode.Screen)
        drawCircle(Color(0xFFFFFAEC).copy(alpha = alpha), 7.5f * size, at)
    }

    /** Where the way goes on the screen, seen over the length of a vehicle. */
    private fun way(f: Double): Offset {
        val (i, u) = plan.at(f); val s = plan.spans[i]; val eye = eye(f, false)
        val r = if (s.plane) .06 else (70 * plan.height(f) / TimelineEye.FOCAL / max(s.length, 1e-9)).coerceIn(.004, .5)
        return eye.project(s.at(min(1.0, u + r))) - eye.project(s.at(max(0.0, u - r)))
    }

    /** Which way every ride points and how well it is seen, frame by frame. */
    internal class Ride(run: Int) { val heading = DoubleArray(run); val seen = DoubleArray(run) }

    /**
     * A vehicle keeps to the main direction of its road instead of following each bend. Where the road turns back, it goes
     * and comes again facing the other way, and the light runs on alone: a car spinning on the spot is worse than none.
     */
    internal val rides: Ride by lazy {
        val out = Ride(plan.run)
        for (c in plan.carriers) {
            val n = c.to - c.from; if (c.mode == null || n < 1) continue
            val ways = List(n) { i -> way((c.from + i).toDouble()).let { d -> d.getDistance().let { if (it < 1f) Offset.Zero else d / it } } }
            val sigma = if (c.mode == TimelineMode.FLIGHT) 3.0 else min(16.0, max(8.0, n * .24)); val reach = (sigma * 2.5).toInt()
            val soft = (n * .2).coerceIn(1.5, 5.0)
            val angle = DoubleArray(n); val sure = DoubleArray(n)
            for (i in 0 until n) {
                var sum = Offset.Zero; var all = 0.0
                for (j in max(0, i - reach)..min(n - 1, i + reach)) { val w = exp(-(i - j) * (i - j) / (2 * sigma * sigma)); sum += ways[j] * w.toFloat(); all += w }
                val a = atan2(sum.y.toDouble(), sum.x.toDouble())
                angle[i] = if (i == 0) a else angle[i - 1] + (a - angle[i - 1]).let { it - 2 * PI * floor((it + PI) / (2 * PI)) }
                sure[i] = sum.getDistance() / all
            }
            val clear = DoubleArray(n) { i ->
                val turn = (max(0, i - 1)..min(n - 1, i + 1)).maxOf { abs(angle[min(n - 1, it + 1)] - angle[max(0, it - 1)]) / 2 }
                if (c.mode == TimelineMode.FLIGHT) 1.0 else (if (plan.arrived((c.from + i).toDouble())) 0.0 else 1.0) * ease((sure[i] - .08) / .16) * (1 - ease((turn - TURN) / TURN))
            }
            var k = 0
            while (k < n) { var e = k; while (e < n && clear[e] > .2) e++; if (e - k < SHORTEST && c.mode != TimelineMode.FLIGHT) clear.fill(0.0, k, e); k = e + 1 }
            for (i in 0 until n) {
                var sum = 0.0; var all = 0.0
                for (j in -4..4) { val w = exp(-j * j / 6.0); sum += w * clear[(i + j).coerceIn(0, n - 1)]; all += w }
                out.heading[c.from + i] = angle[i]
                out.seen[c.from + i] = min(clear[i] * .5 + .5, 1.0) * sum / all * min(ease((i + 1) / soft), ease((n - i) / soft)) * if (clear[i] < .05) 0.0 else 1.0
            }
        }
        out
    }

    private fun DrawScope.ride(f: Double, eye: TimelineEye) {
        val tip = plan.tip(f)
        if (!eye.sees(tip)) return
        val at = eye.project(tip); val carrier = plan.carrier(f); val mode = carrier.mode
        if (mode == null) { light(at, .8f, .8f); return }
        fun between(of: DoubleArray, f: Double): Double { val x = f.coerceIn(carrier.from.toDouble(), carrier.to - 1.0); val k = x.toInt(); return of[k] + (of[min(k + 1, carrier.to - 1)] - of[k]) * (x - k) }
        val seen = between(rides.seen, f).toFloat()
        light(at, .8f, .8f - .3f * seen)
        // Only an aircraft leans into its turn. Everything else stands on the ground.
        val lean = if (mode == TimelineMode.FLIGHT) ((between(rides.heading, f + 3) - between(rides.heading, f - 3)) * .8).coerceIn(-.3, .3) else 0.0
        if (seen > .01f) with(board) { drawRide(mode, carrier.km, at, between(rides.heading, f), lean, seen, .9f + .1f * seen) }
    }

    // endregion
    // region Words

    private fun DrawScope.shade(alpha: Float = 1f) {
        drawRect(Brush.verticalGradient(0f to P.ink.copy(alpha = .92f * alpha), .5f to P.ink.copy(alpha = .6f * alpha), 1f to Color.Transparent, startY = 0f, endY = 620f), size = Size(W, 620f))
        drawRect(Brush.verticalGradient(0f to Color.Transparent, .55f to P.ink.copy(alpha = .72f * alpha), 1f to P.ink.copy(alpha = .95f * alpha), startY = 1_120f, endY = H), Offset(0f, 1_120f), Size(W, H - 1_120f))
    }

    private fun DrawScope.hud(f: Double) {
        val eye = eye(f, false)
        shade()
        var held = Float.NaN
        for (label in plan.labels) {
            if (f < label.from || f > label.to || !eye.sees(label.at * 1.001)) continue
            val at = eye.project(label.at); val alpha = (min(1.0, (f - label.from + 1) / 4) * min(1.0, (label.to - f + 1) / 7)).toFloat()
            if (at.x !in 40f..1_020f || at.y !in 520f..1_220f || abs(at.y - held) < 56f) continue
            held = at.y
            drawCircle(P.type.copy(alpha = alpha), 5f, at)
            with(type) { text(words.place(label.town), 46f, FontWeight.Bold, P.type, 600f).let { shadowed(it.size.width.toFloat(), at, alpha) { x, y, a, c -> put(text(words.place(label.town), 46f, FontWeight.Bold, c, 600f), x, y, a) } } }
        }
        // Whoever travels drives over the places, not under them.
        ride(f, eye)
        with(type) { center(text(words.month(plan.month(f)), 46f, FontWeight.Bold, P.returningEdge, FilmType.WIDTH), 300f, .95f) }
        for (t in plan.titles) if (f >= t.from - 1 && f <= t.to + 1) title(t, min(ease((f - t.from + 1) / 3), if (t.to < plan.run) 1 - ease((f - t.to + 3) / 3) else 1.0).toFloat())
        number(plan.kilometres(f), 1_400f, 1f)
    }

    private inline fun shadowed(width: Float, at: Offset, alpha: Float, put: (Float, Float, Float, Color) -> Unit) {
        val x = if (at.x + 60 + width < W) at.x + 46 else at.x - 50 - width; val y = at.y + 62
        put(x + 2, y + 3, .7f * alpha, P.ink); put(x, y, alpha, P.type)
    }

    private fun DrawScope.title(t: TimelineTitle, alpha: Float) = with(type) {
        val names = t.town?.let { listOf(words.place(it)) } ?: t.lands.map(words::land)
        val whole = names.joinToString(" · ")
        val one = fitted(whole, listOf(110f, 98f, 86f, 74f, 62f), FilmType.WIDTH)
        if (names.size < 2 || one.layoutInput.style.fontSize.value >= 74f) center(one, 420f, alpha)
        else {
            val cut = (1 until names.size).minBy { k -> max(names.take(k).sumOf { it.length + 3 }, names.drop(k).sumOf { it.length + 3 }) }
            val lines = listOf(names.take(cut), names.drop(cut)).map { it.joinToString(" · ") }
            // Both lines in the size that the longer one needs.
            val size = lines.minOf { fitted(it, listOf(84f, 74f, 64f, 54f), FilmType.WIDTH).layoutInput.style.fontSize.value }
            lines.forEachIndexed { i, line -> center(fitted(line, listOf(size), FilmType.WIDTH), 392f + 88 * i, alpha) }
        }
    }

    /** Digits keep their places, so the number runs and never jumps. */
    private fun DrawScope.number(km: Double, baseline: Float, alpha: Float, size: Float = 150f) = with(type) {
        val digits = km.toLong().toString(); val wide = ('0'..'9').maxOf { figure("$it", size, P.type).size.width }.toFloat(); val gap = size * .2f
        val unit = text("km", size * .34f, FontWeight.Bold, P.returningEdge, 300f)
        val gaps = (digits.length - 1) / 3
        var x = 540f - (digits.length * wide + gaps * gap + size * .16f + unit.size.width) / 2
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) x += gap
            val d = figure("$c", size, P.type); put(d, x + (wide - d.size.width) / 2, baseline, alpha); x += wide
        }
        put(unit, x + size * .16f, baseline, alpha * .9f)
    }

    // endregion
    // region Beginning and end

    private fun turned(f: Double) = TimelineVector.of(20 + 5 * sin(f / 70), 12 + f * .42)

    private fun DrawScope.opening(frame: Double, reduced: Boolean) {
        val z = if (reduced) 0.0 else ease((frame - TimelinePlan.HOOK + 6) / (TimelinePlan.REWIND + 4.0))
        val eye = TimelineEye(turned(if (reduced) 0.0 else frame) * (1 - z) + start * z, WIDE, 0.0)
        with(globe) { drawSky(eye); drawEarth(eye) }
        if (frame < TimelinePlan.HOOK || reduced) line(eye, last, 1f, 1f, false)
        else {
            // The whole year runs back to its first day.
            val back = (1 - Math01.pow(ease((frame - TimelinePlan.HOOK) / TimelinePlan.REWIND), .8)) * plan.run
            line(eye, back, 1f, 1f, false)
            plan.tip(back).let { if (eye.sees(it)) light(eye.project(it), 1f, 1f) }
        }
        shade()
        val out = if (reduced) 1f else 1 - ease((frame - TimelinePlan.HOOK + 4) / 10).toFloat()
        with(type) {
            center(fitted(words.text("timeline.film.year", plan.year), TITLE, FilmType.WIDTH), 390f, out)
            center(text(words.text("timeline.film.line"), 92f, FontWeight.ExtraBold, P.milestone, FilmType.WIDTH), 500f, out * if (reduced) 1f else ease((frame - 16) / 8).toFloat())
        }
    }

    /** The whole way wound round the earth, every turn a little farther out. Answers its tip when the eye sees it. */
    private fun DrawScope.winding(eye: TimelineEye, share: Double, front: Boolean, alpha: Float = 1f): Pair<Offset, Offset>? {
        val whole = plan.laps * 2 * PI; val n = (share * plan.laps * 90).toInt() + 2
        val path = Path(); var on = false; var tip: Offset? = null; var before = Offset.Zero; val points = ArrayList<Offset>(2)
        for (i in 0 until n) {
            val t = share * whole * i / (n - 1); val r = 1.05 + .30 * t / max(whole, 2 * PI); val lean = .42 + .05 * t / (2 * PI); val node = .5 * t / (2 * PI)
            val x = cos(t); val y = sin(t) * cos(lean); val p = TimelineVector(x * cos(node) - y * sin(node), x * sin(node) + y * cos(node), sin(t) * sin(lean)) * r
            val at = eye.project(p); val seen = eye.sees(p); val near = (p dot eye.toward) > 0
            if (seen && (near == front)) { if (on) path.lineTo(at.x, at.y) else path.moveTo(at.x, at.y); on = true } else { if (on && seen) path.lineTo(at.x, at.y); on = false }
            if (i == max(0, n - 4)) before = at
            if (i == n - 1 && seen && near) tip = at
        }
        for ((width, a) in listOf(30f to .06f, 20f to .10f, 11f to .2f, 5f to if (front) 1f else .55f)) drawPath(path, P.milestone.copy(alpha = a * alpha), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Screen)
        points.clear()
        return tip?.let { it to it - before }
    }

    private fun DrawScope.laps(f: Double, reduced: Boolean) {
        val z = if (reduced) 1.0 else ease(f / 18.0)
        val eye = TimelineEye(plan.look(last) * (1 - z) + TimelineVector.of(22.0, 20 + f * .3) * z, plan.height(last) * (1 - z) + 4.3 * z, 0.0)
        val share = if (reduced) 1.0 else ease((f - 10) / 62.0)
        with(globe) { drawSky(eye) }
        if (share > 0) winding(eye, share, false)
        with(globe) { drawEarth(eye) }
        line(eye, last, (1 - .45 * z).toFloat(), 1f, false)
        if (share > 0) winding(eye, share, true)?.let { (at, way) -> if (share < .995) with(board) { drawRide(TimelineMode.FLIGHT, 9_500.0, at, atan2(way.y.toDouble(), way.x.toDouble()), 0.0, 1f, .72f) } }
        shade(.9f)
        val said = if (reduced) 1f else (ease((f - 8) / 8) * (1 - ease((f - TimelinePlan.FINALE + 6) / 6))).toFloat()
        with(type) {
            center(figure(words.times(share * plan.laps), 150f, P.milestone), 400f, said)
            center(text(words.text("timeline.film.around"), 62f, FontWeight.ExtraBold, P.type, FilmType.WIDTH), 488f, said)
        }
        number(plan.km, 1_400f, 1f)
    }

    /** Only for a year that really was as long as the way to the Moon. */
    private fun DrawScope.moon(f: Double) {
        val z = ease(f / 26.0)
        val eye = TimelineEye(plan.look(last) * (1 - z) + TimelineVector.of(22.0, 20 + f * .3) * z, exp(ln(plan.height(last)) * (1 - z) + ln(24.0) * z), 0.0, (540 - 230 * z).toFloat(), (TimelineEye.MIDDLE + 260 * z).toFloat())
        with(globe) { drawSky(eye); drawEarth(eye) }
        line(eye, last, (1 - .7 * z).toFloat(), 1f, false)
        val target = Offset(720f, 680f); val alpha = z.toFloat()
        drawCircle(Brush.radialGradient(.45f to P.returningEdge.copy(alpha = .3f * alpha), 1f to Color.Transparent, center = target, radius = 250f), 250f, target, blendMode = BlendMode.Screen)
        drawCircle(Brush.radialGradient(0f to Color(0xFFECEEF6), .55f to Color(0xFFA8B0CC), 1f to Color(0xFF3E4870), center = target - Offset(50f, 50f), radius = 230f), 130f, target, alpha)
        for ((x, y, r) in listOf(Triple(-.35f, -.3f, .3f), Triple(.3f, -.1f, .27f), Triple(-.1f, .1f, .2f), Triple(-.5f, .25f, .18f), Triple(.52f, .38f, .1f))) drawCircle(Color(0xFF46507A).copy(alpha = .28f * alpha), r * 130, target + Offset(x, y) * 130f)
        val share = ease((f - 14) / 54.0)
        if (share > 0) {
            val a = Offset(310f, 1_050f); val b = target + Offset(-84f, 100f); val path = Path(); var tip = a
            for (i in 0..60) { val t = share * i / 60; val u = (1 - t).toFloat(); val v = t.toFloat(); tip = a * (u * u * u) + Offset(260f, 860f) * (3 * u * u * v) + Offset(540f, 980f) * (3 * u * v * v) + b * (v * v * v); if (i == 0) path.moveTo(tip.x, tip.y) else path.lineTo(tip.x, tip.y) }
            for ((width, k) in listOf(30f to .06f, 20f to .10f, 11f to .2f, 5f to 1f)) drawPath(path, P.milestone.copy(alpha = k), style = Stroke(width, cap = StrokeCap.Round), blendMode = BlendMode.Screen)
            light(tip, 1f, 1f)
        }
        shade(.9f)
        val said = (ease((f - 14) / 8) * (1 - ease((f - TimelinePlan.FINALE + 6) / 6))).toFloat()
        with(type) {
            center(figure(words.times(share * plan.km / TimelinePlan.MOON), 150f, P.milestone), 400f, said)
            center(text(words.text("timeline.film.moon"), 62f, FontWeight.ExtraBold, P.type, FilmType.WIDTH), 488f, said)
        }
        number(plan.km, 1_400f, 1f)
    }

    private fun DrawScope.closing(f: Double, reduced: Boolean) {
        val z = if (reduced) 1.0 else ease(f / 20.0); val from = if (plan.moon) 24.0 else 4.3
        val eye = TimelineEye(TimelineVector.of(22.0, 20 + (TimelinePlan.FINALE + f) * .3), exp(ln(from) * (1 - z) + ln(WIDE) * z), 0.0,
            if (plan.moon) (310 + 230 * z).toFloat() else 540f, if (plan.moon) (TimelineEye.MIDDLE + 260 * (1 - z)).toFloat() else TimelineEye.MIDDLE)
        with(globe) { drawSky(eye); drawEarth(eye) }
        line(eye, last, (.55 + .45 * z).toFloat(), 1f, false)
        if (z < 1 && !plan.moon) winding(eye, 1.0, true, (1 - z).toFloat())
        shade()
        val out = if (reduced) 1f else 1 - ease((f - TimelinePlan.END + 8) / 8).toFloat()
        fun come(at: Int) = out * if (reduced) 1f else ease((f - at) / 10).toFloat()
        with(type) {
            center(fitted(words.text("timeline.film.year", plan.year).trimEnd('.'), TITLE, FilmType.WIDTH), 410f, come(6))
            number(plan.km, 1_330f, out, 160f)
            center(text(words.distance(plan), 48f, FontWeight.Bold, P.returningEdge, FilmType.WIDTH), 1_402f, come(12))
            signature(mark, come(16))
        }
    }

    // endregion

    private object Math01 { fun pow(a: Double, b: Double) = exp(b * ln(max(a, 1e-9))) }

    companion object {
        private const val W = FilmType.W
        private const val H = FilmType.H
        private const val WIDE = 3.6
        /** The fastest turn of a vehicle that is still shown, in radians for a frame of the plan, and its shortest appearance. */
        internal const val TURN = .1
        private const val SHORTEST = 8
        private val PICTURE = Size(W, H)
        private val P = YearMapPalette
        private val OLD = Color(0xFF9EB0FC)
        private val TITLE = listOf(112f, 100f, 88f, 76f)
        private val DASH = mapOf(TimelineMode.TRAIN to floatArrayOf(11f, 7f), TimelineMode.FERRY to floatArrayOf(2f, 11f), TimelineMode.WALK to floatArrayOf(.1f, 8f), TimelineMode.SKI to floatArrayOf(.1f, 8f), TimelineMode.BIKE to floatArrayOf(5f, 7f))
        private fun color(mode: TimelineMode?) = when (mode) {
            TimelineMode.CAR, TimelineMode.BUS, TimelineMode.MOTORCYCLE -> Color(0xFFFF8F70)
            TimelineMode.TRAIN, TimelineMode.SUBWAY, TimelineMode.TRAM -> Color(0xFFC496FF)
            TimelineMode.FERRY -> Color(0xFF5CD0FF)
            TimelineMode.WALK, TimelineMode.RUN, TimelineMode.BIKE -> Color(0xFF70ECB2)
            TimelineMode.SKI -> Color(0xFFECF4FF)
            else -> YearMapPalette.milestone
        }
        private fun ease(x: Double): Double { val t = x.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
    }
}

package io.tripventory.compose.globe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * A film route. Between two ends it is a raised great-circle arc, or a raised line above the given ground track when a flight goes
 * around closed airspace; a recorded track stays on the surface it was recorded on.
 * Heights are only visual and never stand for altitude.
 *
 * @param lift scales the arc, so repeated journeys between the same places fan out instead of hiding each other.
 */
@Immutable
internal class GlobeArc private constructor(private val from: GlobeVector, private val to: GlobeVector, private val peak: Double,
                                            private val track: List<GlobeVector>, val dashed: Boolean) {
    private val lengths: DoubleArray = DoubleArray(track.size).also { sum ->
        for (i in 1 until track.size) sum[i] = sum[i - 1] + GlobeVector.angle(track[i - 1], track[i])
    }
    val angle: Double = if (track.isEmpty()) GlobeVector.angle(from, to) else lengths.last()
    private val steps = ceil(angle / STEP).toInt().coerceIn(10, 120)
    /** Where along the route each point lies; the bends of a track are always among them. */
    private val fractions: List<Double> =
        if (track.isEmpty()) List(steps + 1) { it.toDouble() / steps }
        else if (peak == 0.0) lengths.map { it / angle }
        else (List(steps + 1) { it.toDouble() / steps } + lengths.map { it / angle }).distinct().sorted()
    val points: List<GlobeVector> = fractions.map(::at)

    fun at(progress: Double): GlobeVector {
        val t = progress.coerceIn(0.0, 1.0)
        if (track.isEmpty()) return GlobeVector.slerp(from, to, t) * (SURFACE + peak * 4 * t * (1 - t))
        val goal = angle * t
        val next = lengths.indexOfFirst { it >= goal }.coerceAtLeast(1)
        val span = lengths[next] - lengths[next - 1]
        val ground = GlobeVector.slerp(track[next - 1], track[next], if (span <= 0) 0.0 else (goal - lengths[next - 1]) / span)
        return ground * (SURFACE + peak * 4 * t * (1 - t))
    }

    /** Points of the part already travelled, ending exactly at [progress]. */
    fun until(progress: Double): List<GlobeVector> {
        if (progress >= 1.0) return points
        if (progress <= 0.0) return emptyList()
        val whole = fractions.count { it < progress }
        return points.take(whole) + at(progress)
    }

    /** Unit direction of travel at [progress]. */
    fun direction(progress: Double): GlobeVector {
        val a = at((progress - 0.01).coerceIn(0.0, 0.98))
        val b = at((progress + 0.01).coerceIn(0.02, 1.0))
        return (b - a).normalized()
    }

    companion object {
        private const val STEP = 0.028
        /** Less than a kilometre: from low above an island even a few would lift its routes off the shore. */
        private const val SURFACE = 1.0001

        private fun peak(angle: Double, lift: Double) = min(0.16, angle * 0.17) * lift

        fun between(from: GlobeVector, to: GlobeVector, lift: Double = 1.0, dashed: Boolean = false): GlobeArc {
            val angle = GlobeVector.angle(from, to)
            return GlobeArc(from, to, peak(angle, lift), emptyList(), dashed)
        }

        /** An estimated flight over the given ground track. */
        fun along(track: List<GlobeVector>, lift: Double = 1.0): GlobeArc =
            GlobeArc(track.first(), track.last(), peak(track.zipWithNext(GlobeVector::angle).sum(), lift), track, dashed = false)

        fun recorded(track: List<GlobeVector>): GlobeArc = GlobeArc(track.first(), track.last(), 0.0, track, dashed = false)
    }
}

internal enum class GlobeTravellerKind { PLANE, SHIP, CAR, HELICOPTER }

/** The white silhouette on the active route. [direction] is a tangent of the route, not a compass heading. */
@Immutable
internal data class GlobeTraveller(val position: GlobeVector, val direction: GlobeVector, val kind: GlobeTravellerKind, val alpha: Float = 1f,
                                   /** Angle of a turning rotor in radians. */ val rotor: Float = 0f,
                                   /** Length of the route in radians. A crossing between two near islands gets a smaller vehicle, so its line stays in sight. */
                                   val route: Double = 1.0)

/** A ring that opens around a place; [age] runs from 0 to 1. */
@Immutable
internal data class GlobePulse(val position: GlobeVector, val age: Float)

/** One moment of a film: finished [arcs] stay on the globe while [active] is still being drawn. */
@Immutable
internal data class GlobeFilmLayer(
    val arcs: List<GlobeArc>,
    val active: GlobeArc? = null,
    val progress: Double = 0.0,
    val nodes: List<GlobeVector> = emptyList(),
    val pulses: List<GlobePulse> = emptyList(),
    val traveller: GlobeTraveller? = null,
    /** Film time for the lights that keep travelling along finished arcs; null keeps them still and hidden. */
    val seconds: Double? = null,
)

/**
 * @param exposure brightness of the sunlit ground; 1 leaves the pictures as they are.
 * @param sunlight colour of the sunlit ground.
 * @param air colour of the air where the Sun is up.
 */
@Immutable
internal class GlobeStageLight(val exposure: Float = 1f, val sunlight: Color = Color.White, val air: Color = Color(0xFF3D94FF))

/**
 * How a film lights the globe.
 *
 * @param islands coasts drawn over the picture when the camera is low.
 * @param sun direction to the staged Sun.
 * @param backdrop drawn on the sky behind the Earth, so large type can rise from behind the horizon.
 */
internal class GlobeStage(val sun: GlobeVector, val closeUp: GlobeImagery.CloseUp? = null, val light: GlobeStageLight = GlobeStageLight(),
                          val islands: GlobeIslands? = null, val backdrop: (DrawScope.() -> Unit)? = null)

/** Draws film routes over the shared globe. Raised arcs need their own horizon test: they can stand above the limb. */
internal class GlobeFilmPainter {
    private val current = Path()
    private val shape = Path()

    fun DrawScope.drawFilm(view: GlobeView, film: GlobeFilmLayer, palette: GlobePalette) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        // A full year has many lines: each of them is quieter, so the picture stays a globe and not a ball of wool.
        val calm = (14f / film.arcs.size.coerceAtLeast(1)).pow(0.45f).coerceIn(0.32f, 1f)
        film.arcs.forEachIndexed { i, arc -> drawArc(view, arc, arc.points, i, calm, 1f, dash.takeIf { arc.dashed }, palette) }
        film.active?.let { arc ->
            val i = film.arcs.size
            drawArc(view, arc, arc.until(film.progress), i, 1f, 1.5f, dash.takeIf { arc.dashed }, palette)
            // The fresh end of the line is white-hot and cools down behind the vehicle.
            val tail = (0..COMET).map { arc.at((film.progress - (COMET - it) * 0.018).coerceAtLeast(0.0)) }
            for (k in 0 until COMET) drawLight(view, tail[k], tail[k + 1], Color.White.copy(alpha = 0.10f + 0.80f * (k + 1) / COMET), 1.2f + 1.8f * (k + 1) / COMET)
        }
        film.seconds?.let { seconds ->
            val step = (film.arcs.size + MAX_LIGHTS - 1) / MAX_LIGHTS
            for (i in film.arcs.indices) if (step == 0 || i % step == 0) {
                val arc = film.arcs[i]
                // Every line has its own rhythm, taken from its number, so a frame depends only on its moment.
                val pace = (0.34 / (0.35 + arc.angle)).coerceIn(0.16, 0.7)
                val at = (seconds * pace + i * 0.618).mod(1.0) * 1.25 - 0.1
                val length = (0.05 / (0.25 + arc.angle)).coerceIn(0.03, 0.14)
                for (k in 0 until TRAIL) {
                    val from = at - length * (TRAIL - k) / TRAIL
                    val to = at - length * (TRAIL - k - 1) / TRAIL
                    if (from >= 0 && to <= 1) drawLight(view, arc.at(from), arc.at(to), Color.White.copy(alpha = 0.85f * (k + 1) / TRAIL * calm), 0.7f + 1.5f * (k + 1) / TRAIL)
                }
            }
        }
        for (node in film.nodes) {
            if (!view.isVisible(node)) continue
            val at = view.project(node) ?: continue
            // The places of a full year stand close together; bright ones would melt into a blot over the short lines between them.
            val glow = (4 + 5 * calm).dp.toPx()
            drawCircle(Brush.radialGradient(listOf(palette.glow.copy(alpha = 0.55f * calm.pow(0.6f)), Color.Transparent), at, glow), glow, at, blendMode = if (palette.additive) BlendMode.Plus else BlendMode.SrcOver)
            if (palette.bright) drawCircle(palette.brand, 3.4.dp.toPx(), at)
            drawCircle(palette.ink, 1.7.dp.toPx(), at)
        }
        for (pulse in film.pulses) {
            if (!view.isVisible(pulse.position)) continue
            val at = view.project(pulse.position) ?: continue
            val left = 1 - pulse.age
            drawCircle(palette.ink.copy(alpha = 0.85f * left * left), (4 + 26 * pulse.age).dp.toPx(), at, style = Stroke((0.4f + 1.2f * left).dp.toPx()))
            drawCircle(palette.ink.copy(alpha = left), (2.3f + 2.2f * left).dp.toPx(), at)
        }
    }

    /** One glowing line: soft light around a bright core, blue where it starts and icy or violet where it ends. */
    private fun DrawScope.drawArc(view: GlobeView, arc: GlobeArc, points: List<GlobeVector>, index: Int, strength: Float, weight: Float, effect: PathEffect?, palette: GlobePalette) {
        if (points.size < 2) return
        current.reset()
        append(view, points, current)
        if (current.isEmpty) return
        val from = view.project(points.first()) ?: return
        val to = view.project(arc.at(1.0)) ?: return
        val (start, end) = palette.arcs[index % palette.arcs.size]
        val blend = if (palette.additive) BlendMode.Plus else BlendMode.SrcOver
        fun brush(alpha: Float, white: Float): Brush {
            val a = lerp(start, Color.White, white).copy(alpha = alpha)
            val b = lerp(end, Color.White, white).copy(alpha = alpha)
            return if ((to - from).getDistance() < 1f) SolidColor(b) else Brush.linearGradient(listOf(a, b), from, to)
        }
        // Hundreds of lines glow together anyway; the wide soft light of each would only cost time.
        for ((width, alpha) in if (index > MANY) GLOW.takeLast(1) else GLOW) drawPath(current, brush(alpha * strength, 0f), style = line(width * weight, effect.takeIf { width < 4f }), blendMode = blend)
        // Painted lines need a body and a light edge of their own; glowing ones need only a bright core.
        if (palette.additive) drawPath(current, brush(0.62f + 0.38f * strength, 0.38f), style = line(1.15f * weight, effect), blendMode = blend)
        else {
            drawPath(current, Color.White.copy(alpha = 0.55f * strength), style = line(3.4f * weight, effect))
            drawPath(current, brush(0.70f + 0.30f * strength, 0f), style = line(2f * weight, effect))
        }
    }

    private fun DrawScope.drawLight(view: GlobeView, from: GlobeVector, to: GlobeVector, color: Color, width: Float) {
        if (!view.isVisible(from) || !view.isVisible(to)) return
        drawLine(color, view.project(from) ?: return, view.project(to) ?: return, width.dp.toPx(), StrokeCap.Round, blendMode = BlendMode.Plus)
    }

    private fun DrawScope.line(width: Float, effect: PathEffect?) =
        Stroke(width.dp.toPx(), cap = if (effect == null) StrokeCap.Round else StrokeCap.Butt, join = StrokeJoin.Round, pathEffect = effect)

    private fun append(view: GlobeView, points: List<GlobeVector>, path: Path) {
        var before: GlobeVector? = null
        var drawing = false
        for (point in points) {
            val visible = view.isVisible(point)
            val last = before
            if (last != null && visible != drawing) {
                // The line meets the horizon between two samples; a short bisection keeps its end still from frame to frame.
                var seen = if (visible) point else last
                var hidden = if (visible) last else point
                repeat(6) { val mid = (seen + hidden) * 0.5; if (view.isVisible(mid)) seen = mid else hidden = mid }
                view.project(seen)?.let { if (visible) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
            }
            if (visible) view.project(point)?.let { if (last == null) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
            drawing = visible
            before = point
        }
    }

    /** Separate from the globe, so the vehicle stays sharp over a picture blurred by the camera. */
    fun DrawScope.drawTraveller(view: GlobeView, traveller: GlobeTraveller, palette: GlobePalette) {
        val position = traveller.position
        if (traveller.alpha <= 0f || !view.isVisible(position)) return
        val at = view.project(position) ?: return
        val sizePx = when (traveller.kind) { GlobeTravellerKind.PLANE -> 34; GlobeTravellerKind.SHIP -> 32; GlobeTravellerKind.CAR -> 27; GlobeTravellerKind.HELICOPTER -> 46 }.dp.toPx()
            .let { full -> (traveller.route * view.focalPx / view.depth(position) * 0.6).toFloat().coerceIn(full * (if (traveller.kind == GlobeTravellerKind.HELICOPTER) 0.9f else SMALLEST), full) }
        drawCircle(Brush.radialGradient(listOf(palette.glow.copy(alpha = 0.24f * traveller.alpha), Color.Transparent), at, sizePx), sizePx, at, blendMode = BlendMode.Plus)
        val up = position.normalized()
        val forward = (traveller.direction - up * (traveller.direction dot up)).normalized()
        val right = forward cross up
        val scale = sizePx * view.depth(position) / view.focalPx
        // The silhouette lies flat along the route, so it always points where the journey goes.
        fun place(x: Float, y: Float): Offset? = view.project(position + (right * x.toDouble() + forward * y.toDouble()) * scale)
        fun fill(outline: FloatArray, color: Color, grow: Float = 0f) {
            shape.reset()
            for (i in outline.indices step 2) {
                val p = place(outline[i], outline[i + 1]) ?: return
                if (i == 0) shape.moveTo(p.x, p.y) else shape.lineTo(p.x, p.y)
            }
            shape.close()
            val tint = color.copy(alpha = color.alpha * traveller.alpha)
            if (grow > 0f) drawPath(shape, tint, style = Stroke(grow, join = StrokeJoin.Round))
            else { drawPath(shape, tint); drawPath(shape, tint, style = Stroke(0.8.dp.toPx(), join = StrokeJoin.Round)) }
        }
        when (traveller.kind) {
            GlobeTravellerKind.PLANE -> {
                fill(PLANE, palette.night.copy(alpha = 0.40f), 1.6.dp.toPx())
                fill(PLANE, Color.White)
            }
            GlobeTravellerKind.SHIP -> {
                for (side in listOf(-1f, 1f)) {
                    val a = place(side * 0.17f, -0.30f)
                    val b = place(side * 0.42f, -0.92f)
                    if (a != null && b != null) drawLine(Color.White.copy(alpha = 0.55f * traveller.alpha), a, b, 1.4.dp.toPx(), StrokeCap.Round)
                }
                fill(HULL, palette.night.copy(alpha = 0.55f), 3.dp.toPx())
                fill(HULL, Color.White)
                for (deck in DECKS) fill(deck, palette.oceanDeep)
            }
            GlobeTravellerKind.CAR -> {
                fill(CAR, palette.night.copy(alpha = 0.55f), 3.dp.toPx())
                fill(CAR, Color.White)
                for (pane in PANES) fill(pane, palette.oceanDeep)
            }
            GlobeTravellerKind.HELICOPTER -> {
                fill(HELICOPTER, palette.night.copy(alpha = 0.50f), 2.6.dp.toPx())
                fill(HELICOPTER, Color.White)
                fill(CANOPY, palette.oceanDeep)
                // The disc shows where the blades are when they are too fast to see.
                fill(FloatArray(48) { i -> (if (i % 2 == 0) cos(i / 2 * PI / 12) * ROTOR else sin(i / 2 * PI / 12) * ROTOR + HUB).toFloat() }, Color.White.copy(alpha = 0.12f))
                for (blade in 0..1) {
                    val angle = traveller.rotor + blade * PI.toFloat() / 2
                    val a = place(cos(angle) * ROTOR.toFloat(), sin(angle) * ROTOR.toFloat() + HUB.toFloat())
                    val b = place(-cos(angle) * ROTOR.toFloat(), -sin(angle) * ROTOR.toFloat() + HUB.toFloat())
                    if (a != null && b != null) {
                        drawLine(palette.night.copy(alpha = 0.40f * traveller.alpha), a, b, 2.dp.toPx(), StrokeCap.Round)
                        drawLine(Color.White.copy(alpha = 0.75f * traveller.alpha), a, b, 1.1.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }

    private companion object {
        val GLOW = listOf(11f to 0.06f, 6f to 0.13f, 3f to 0.28f)
        const val COMET = 8
        const val SMALLEST = 0.6f
        const val TRAIL = 4
        const val MAX_LIGHTS = 28
        const val MANY = 60

        /** Mirrors the right half (nose to tail) of an outline that points along +y. */
        fun mirrored(vararg half: Float): FloatArray {
            val right = half.toList().chunked(2)
            return (right + right.reversed().map { (x, y) -> listOf(-x, y) }).flatten().toFloatArray()
        }

        val PLANE = mirrored(
            0.0f, 0.50f, 0.030f, 0.470f, 0.050f, 0.41f, 0.056f, 0.34f, 0.056f, 0.16f,
            0.17f, 0.065f, 0.172f, 0.115f, 0.215f, 0.115f, 0.218f, 0.025f, 0.485f, -0.185f, 0.50f, -0.245f, 0.27f, -0.165f, 0.056f, -0.115f,
            0.044f, -0.33f, 0.185f, -0.435f, 0.19f, -0.485f, 0.035f, -0.445f, 0.0f, -0.48f,
        )
        val HULL = mirrored(0.0f, 0.62f, 0.07f, 0.50f, 0.13f, 0.34f, 0.165f, 0.14f, 0.17f, -0.36f, 0.14f, -0.44f)
        val CAR = mirrored(0.0f, 0.50f, 0.13f, 0.485f, 0.195f, 0.43f, 0.215f, 0.33f, 0.215f, -0.38f, 0.19f, -0.47f, 0.12f, -0.50f, 0.0f, -0.50f)
        val PANES = listOf(
            mirrored(0.0f, 0.235f, 0.12f, 0.215f, 0.165f, 0.17f, 0.135f, 0.05f, 0.0f, 0.065f),
            mirrored(0.0f, -0.27f, 0.13f, -0.255f, 0.155f, -0.36f, 0.0f, -0.385f),
        )
        /** Radius of the main rotor and its place on the body. */
        const val ROTOR = 0.52
        const val HUB = 0.10
        val HELICOPTER = mirrored(
            0.0f, 0.44f, 0.09f, 0.41f, 0.155f, 0.32f, 0.18f, 0.17f, 0.165f, 0.0f, 0.10f, -0.12f, 0.048f, -0.20f, 0.036f, -0.48f,
            0.15f, -0.50f, 0.15f, -0.57f, 0.034f, -0.59f, 0.026f, -0.68f, 0.0f, -0.69f,
        )
        val CANOPY = mirrored(0.0f, 0.385f, 0.07f, 0.36f, 0.115f, 0.28f, 0.10f, 0.21f, 0.0f, 0.195f)
        val DECKS = listOf(
            mirrored(0.075f, 0.23f, 0.10f, 0.12f),
            mirrored(0.10f, 0.04f, 0.10f, -0.05f),
            mirrored(0.10f, -0.13f, 0.10f, -0.32f),
        )
    }
}

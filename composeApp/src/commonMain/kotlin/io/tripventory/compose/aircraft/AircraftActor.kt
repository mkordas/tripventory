package io.tripventory.compose.aircraft

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * An aircraft that moves over the globe, in a film or on a flight map. Mesh, words and marks are ready before the first frame. A frame only rasterises them again,
 * and not even that while the aircraft keeps its angle. The picture depends on the arguments alone, so every worker of an export draws the same one.
 * An actor belongs to one thread.
 */
internal class AircraftActor(paint: AircraftPaint, private val raster: AircraftRasterizer) {
    private val paint = paint.copy()
    private val airframe = paint.mesh.airframe
    /** How much larger or smaller than a narrow-body it appears. Less than in reality, so that a small aircraft stays readable. */
    val relativeSize: Float = sqrt(airframe.size / 38f).coerceIn(0.72f, 1.36f)

    private var pixels = IntArray(0)
    private var front: AircraftSurface? = null
    private var back: AircraftSurface? = null
    private var pose = 0L
    /** Pictures made so far, for tests. */
    var drawn = 0
        private set

    /**
     * The aircraft at [side] pixels; its nose points to [heading] on the screen, in degrees against the clock from the right.
     * [elevation] is the height of the camera above its wings, [bank] its lean to the left and [turn] the angle of its propellers.
     */
    fun picture(side: Int, heading: Float, elevation: Float, bank: Float, turn: Float): ImageBitmap {
        fun step(value: Float, size: Float) = (value / size).roundToInt()
        val h = step(heading, STEP); val e = step(elevation, STEP); val b = step(bank, STEP); val t = if (paint.mesh.hubs.isEmpty()) 0 else step(turn, 0.05f)
        val wanted = (((side * 1441L + h + 720) * 401 + e) * 401 + b + 200) * 131 + t.mod(131)
        front?.let { if (pose == wanted) return it.image }
        // Two surfaces take turns, because the system may still be showing the last one.
        val surface = back?.takeIf { it.image.width == side } ?: AircraftSurface(side, side)
        if (pixels.size != side * side) pixels = IntArray(side * side)
        val lift = e * STEP * PI.toFloat() / 180
        // The nose must point to [heading] after the camera has flattened the circle it turns in.
        val on = h * STEP * PI.toFloat() / 180
        val yaw = -atan2(sin(on) / sin(lift).coerceAtLeast(0.05f), kotlin.math.cos(on)) * 180 / PI.toFloat()
        val view = AircraftView.orbit(yaw, e * STEP).banked(b * STEP)
        raster.draw(paint, view, raster.steady(paint.mesh, side / 2f, side / 2f, side / (airframe.size * SPACE), view), pixels, side, side, 2, t * 0.05f)
        surface.write(pixels)
        back = front
        front = surface
        pose = wanted
        drawn++
        return surface.image
    }

    /** Draws the aircraft over the globe with its nose along [direction]. [size] is the length of a narrow-body in pixels. */
    fun DrawScope.draw(view: GlobeView, position: GlobeVector, direction: GlobeVector, size: Float, bank: Float = 0f, turn: Float = 0f, alpha: Float = 1f) {
        val at = view.project(position) ?: return
        val up = position.normalized()
        val forward = (direction - up * (direction dot up)).normalized()
        val across = (forward dot view.right).toFloat(); val along = (forward dot view.up).toFloat()
        if (abs(across) + abs(along) < 1e-5f) return
        // From straight above nobody could tell the airline. The camera of the aircraft therefore never climbs above [HIGHEST], while its course on the map stays exact.
        val seen = asin((up dot (view.eye - position).normalized()).coerceIn(-1.0, 1.0)).toFloat() * 180 / PI.toFloat()
        val side = (size * relativeSize * SPACE).roundToInt().coerceIn(8, 1_600)
        val image = picture(side, atan2(along, across) * 180 / PI.toFloat(), seen.coerceIn(LOWEST, HIGHEST), bank, turn)
        translate(at.x - side / 2f, at.y - side / 2f) { drawImage(image, dstSize = IntSize(side, side), alpha = alpha, filterQuality = FilterQuality.Low) }
    }

    companion object {
        /** Side of the picture in lengths of the aircraft: it can turn without touching the edge. */
        private const val SPACE = 1.24f
        /** Angles are rounded to this many degrees, far below what can be seen, so a straight course needs one picture. */
        private const val STEP = 0.25f
        private const val LOWEST = 14f
        private const val HIGHEST = 33f
    }
}

/** The aircraft of a film or a journey, prepared before the first frame. */
internal class AircraftCast(private val paints: Map<String, AircraftPaint>) {
    val size: Int get() = paints.size

    /** Actors for one thread. They share one rasteriser. */
    fun actors(): Map<String, AircraftActor> {
        val raster = AircraftRasterizer()
        return paints.mapValues { AircraftActor(it.value, raster) }
    }

    companion object {
        val EMPTY = AircraftCast(emptyMap())
        /** Enough for an aircraft as large as a film or a map shows it. */
        const val DETAIL = 2

        suspend fun prepare(studio: AircraftStudio, looks: Map<String, AircraftAppearance>): AircraftCast =
            AircraftCast(looks.mapValues { (_, look) -> studio.paint(look, DETAIL) })
    }
}

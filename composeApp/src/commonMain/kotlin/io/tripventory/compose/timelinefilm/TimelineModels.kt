package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.shared.domain.timeline.TimelineCraft
import io.tripventory.shared.domain.timeline.TimelineMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** A small solid model: points, their normals, their paint and triangles. Written by `scripts/craft/export-mesh.py`. */
internal class TimelineModel(val at: FloatArray, val normals: FloatArray, val paints: IntArray, val faces: IntArray)

internal class TimelineModels private constructor(private val models: Map<String, TimelineModel>) {
    val names: Set<String> get() = models.keys

    /** How a painter keeps its drawing board. Each painter has its own: films are drawn side by side. */
    inner class Board {
        private val sheets = List(3) { ImageBitmap(SHEET, SHEET) }
        private var turn = 0
        private val raster = TimelineRaster(SHEET)

        /** [heading] is the way on the screen, 0 to the right and a quarter turn down. */
        fun DrawScope.drawRide(mode: TimelineMode, km: Double, at: Offset, heading: Double, bank: Double, alpha: Float, pop: Float) {
            val name = TimelineCraft.of(mode, km)
            val model = models[name] ?: return
            val size = (SIZES[name] ?: 122f) * pop
            val person = name == "walk" || name == "ski" || name == "bike"
            val sheet = sheets[turn].also { turn = (turn + 1) % sheets.size }
            val side = size * ROOM
            solid(raster, model, heading, bank, if (person) 34.0 else 50.0, size / side, if (mode == TimelineMode.FLIGHT) .22 else .08)
            sheet.replacePixels(raster.picture())
            val lift = if (mode == TimelineMode.FLIGHT) 0f else size * .1f; val fall = if (mode == TimelineMode.FLIGHT) 14f else 2f
            // Between whole pixels too, or a slow ride would tremble.
            fun put(x: Float, y: Float, alpha: Float, tint: ColorFilter?) = withTransform({ translate(x - side / 2, y - side / 2); scale(side / SHEET, side / SHEET, Offset.Zero) }) { drawImage(sheet, IntOffset.Zero, IntSize(SHEET, SHEET), alpha = alpha, colorFilter = tint, filterQuality = FilterQuality.Medium) }
// A soft shadow, wider than the model.
            for (i in 0 until 10) { val a = i * PI / 5; val r = if (i % 2 == 0) 5f else 2.5f; put(at.x + fall * .9f + r * cos(a).toFloat(), at.y + fall + 2f - lift + r * sin(a).toFloat(), .065f * alpha, SHADE) }
            put(at.x, at.y - lift, alpha, null)
        }
    }

    /** Turns and lights the model. Everything faces the same light, whichever way it goes. [share] is its length in the sheet. */
    private fun solid(raster: TimelineRaster, m: TimelineModel, heading: Double, bank: Double, elevation: Double, share: Float, deep: Double) {
        val e = elevation * PI / 180; val se = sin(e); val ce = cos(e)
        var gx = cos(heading); var gy = -sin(heading) / se
        hypot(gx, gy).let { gx /= it; gy /= it }
        // Axes of the model on the ground of the picture: right, ahead and up, leaning into the turn.
        val cb = cos(bank); val sb = sin(bank)
        val rx = gy * cb; val ry = -gx * cb; val rz = -sb; val ux = gy * sb; val uy = -gx * sb
        val n = m.paints.size; val middle = raster.size / 2; val px = raster.size * share
        val depth = FloatArray(n); val xs = FloatArray(n); val ys = FloatArray(n); val colors = FloatArray(n * 3)
        for (i in 0 until n) {
            val x = m.at[i * 3]; val y = m.at[i * 3 + 1]; val z = m.at[i * 3 + 2]
            val wx = x * rx + y * gx + z * ux; val wy = x * ry + y * gy + z * uy; val wz = x * rz + z * cb
            val d = -wy * ce + wz * se; val near = 1 / (1 - d * deep)
            depth[i] = (d * near).toFloat(); xs[i] = (middle + wx * near * px).toFloat(); ys[i] = (middle - (wy * se + wz * ce) * near * px).toFloat()
            val a = m.normals[i * 3]; val b = m.normals[i * 3 + 1]; val c = m.normals[i * 3 + 2]
            val nx = a * rx + b * gx + c * ux; val my = a * ry + b * gy + c * uy; val mz = a * rz + c * cb
            val ny = my * se + mz * ce; val nz = -my * ce + mz * se
            val base = PAINT[m.paints[i]]
            val lamp = m.paints[i] == LAMP
            val lit = if (lamp) 1.0 else .56 + .56 * max(0.0, nx * -.452 + ny * .623 + nz * .643)
            val shine = if (lamp) 0.0 else max(0.0, nx * -.249 + ny * .344 + nz * .906).pow(28) * .45
            val rim = if (lamp) 0.0 else (1 - kotlin.math.abs(nz)).coerceIn(0.0, 1.0).pow(3) * .28
            colors[i * 3] = (base.red * lit + shine + .47 * rim).coerceIn(0.0, 1.0).toFloat()
            colors[i * 3 + 1] = (base.green * lit + shine * .98 + .59 * rim).coerceIn(0.0, 1.0).toFloat()
            colors[i * 3 + 2] = (base.blue * lit + shine * .94 + rim).coerceIn(0.0, 1.0).toFloat()
        }
        raster.clear()
        for (k in 0 until m.faces.size / 3) raster.triangle(xs, ys, depth, colors, m.faces[k * 3], m.faces[k * 3 + 1], m.faces[k * 3 + 2])
    }

    companion object {
        private const val SHEET = 380
        private const val ROOM = 1.7f
        private const val LAMP = 11
        private val SHADE = ColorFilter.tint(YearMapPalette.ink)
        /** Length of a model in a picture 1080 wide. People are smaller than aircraft, but not as small as in life. */
private val SIZES = mapOf("dhc6" to 84f, "atr72" to 96f, "b737" to 106f, "a320" to 110f, "a330" to 126f, "b787" to 132f, "a350" to 138f,
            "car" to 74f, "bus" to 84f, "train" to 120f, "ferry" to 96f, "walk" to 72f, "bike" to 70f, "ski" to 70f)
        /** In the order of the script: white, wing, edge, accent, glass, dark, red, green, skin, jacket, orange, light, steel, tyre, blades. */
        private val PAINT = listOf(Color(0xFFEEF2FC), Color(0xFFB0BCD6), Color(0xFFE2EAF8), YearMapPalette.returning, Color(0xFF161E3A), Color(0xFF28304A), Color(0xFFF04646), Color(0xFF46E682),
            Color(0xFFECBC9C), YearMapPalette.milestone, Color(0xFFFF8A4A), Color(0xFFFFF6D6), Color(0xFF96A2BE), Color(0xFF1E2232), Color(0xFFC8D6FF))

        suspend fun load(): TimelineModels = parse(readBundledResourceBytes("files/timeline/craft.bin"))

        fun parse(b: ByteArray): TimelineModels {
            var at = 0
            fun u8() = b[at++].toInt() and 255
            fun u16() = u8() shl 8 or u8()
            check(List(4) { u8().toChar() }.joinToString("") == "TVC1") { "Not a model file" }
            return TimelineModels(buildMap {
                repeat(u8()) {
                    val name = List(u8()) { u8().toChar() }.joinToString("")
                    val n = u16(); val t = u16()
                    val points = FloatArray(n * 3); val normals = FloatArray(n * 3); val paints = IntArray(n)
                    for (i in 0 until n) { for (k in 0..2) points[i * 3 + k] = u16().toShort() / 20_000f; for (k in 0..2) normals[i * 3 + k] = b[at++] / 127f; paints[i] = u8() }
                    put(name, TimelineModel(points, normals, paints, IntArray(t * 3) { u16() }))
                }
            })
        }
    }
}

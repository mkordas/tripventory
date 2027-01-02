package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlin.math.roundToInt
import kotlin.math.sin

/** A small solid model: points, their normals, their paint and triangles. Written by `scripts/craft/export-mesh.py`. */
internal class TimelineModel(val at: FloatArray, val normals: FloatArray, val paints: IntArray, val faces: IntArray)

internal class TimelineModels private constructor(private val models: Map<String, TimelineModel>) {
    val names: Set<String> get() = models.keys

    /** How a painter keeps its drawing board. Each painter has its own: films are drawn side by side. */
    inner class Board {
        private val sheets = List(3) { ImageBitmap(SHEET, SHEET) }
        private var turn = 0
        private val clear = Paint().apply { blendMode = BlendMode.Clear }
        private val ink = Paint().apply { isAntiAlias = true }

        /** [heading] is the way on the screen, 0 to the right and a quarter turn down. */
        fun DrawScope.drawRide(mode: TimelineMode, km: Double, at: Offset, heading: Double, bank: Double, alpha: Float, pop: Float) {
            val name = TimelineCraft.of(mode, km)
            val model = models[name] ?: return
            val size = (SIZES[name] ?: 122f) * pop
            val person = name == "walk" || name == "ski" || name == "bike"
            val sheet = sheets[turn].also { turn = (turn + 1) % sheets.size }
            val side = size * ROOM
            val scale = SHEET / side
            val canvas = Canvas(sheet)
            canvas.drawRect(0f, 0f, SHEET.toFloat(), SHEET.toFloat(), clear)
            canvas.drawVertices(solid(model, heading, bank, if (person) 34.0 else 50.0, size * scale), BlendMode.Dst, ink)
            val lift = if (mode == TimelineMode.FLIGHT) 0f else size * .1f; val fall = if (mode == TimelineMode.FLIGHT) 20f else 3f
            fun put(x: Float, y: Float, alpha: Float, tint: ColorFilter?) = drawImage(sheet, IntOffset.Zero, IntSize(SHEET, SHEET), IntOffset((x - side / 2).roundToInt(), (y - side / 2).roundToInt()), IntSize(side.roundToInt(), side.roundToInt()), alpha, colorFilter = tint, filterQuality = FilterQuality.Medium)
            for (i in 1..3) put(at.x + fall * .9f + i, at.y + fall + 2f * i - lift, .15f * alpha, SHADE)
            put(at.x, at.y - lift, alpha, null)
        }
    }

    /** Turns, lights and sorts the model. Everything faces the same light, whichever way it goes. */
    private fun solid(m: TimelineModel, heading: Double, bank: Double, elevation: Double, px: Float): Vertices {
        val e = elevation * PI / 180; val se = sin(e); val ce = cos(e)
        var gx = cos(heading); var gy = -sin(heading) / se
        hypot(gx, gy).let { gx /= it; gy /= it }
        // Axes of the model on the ground of the picture: right, ahead and up, leaning into the turn.
        val cb = cos(bank); val sb = sin(bank)
        val rx = gy * cb; val ry = -gx * cb; val rz = -sb; val ux = gy * sb; val uy = -gx * sb
        val n = m.paints.size
        val depth = FloatArray(n); val xs = FloatArray(n); val ys = FloatArray(n); val colors = ArrayList<Color>(n)
        for (i in 0 until n) {
            val x = m.at[i * 3]; val y = m.at[i * 3 + 1]; val z = m.at[i * 3 + 2]
            val wx = x * rx + y * gx + z * ux; val wy = x * ry + y * gy + z * uy; val wz = x * rz + z * cb
            val d = -wy * ce + wz * se; val near = 1 / (1 - d * .22)
            depth[i] = d.toFloat(); xs[i] = (SHEET / 2 + wx * near * px).toFloat(); ys[i] = (SHEET / 2 - (wy * se + wz * ce) * near * px).toFloat()
            val a = m.normals[i * 3]; val b = m.normals[i * 3 + 1]; val c = m.normals[i * 3 + 2]
            val nx = a * rx + b * gx + c * ux; val my = a * ry + b * gy + c * uy; val mz = a * rz + c * cb
            val ny = my * se + mz * ce; val nz = -my * ce + mz * se
            val base = PAINT[m.paints[i]]
            if (m.paints[i] == LAMP) { colors += base; continue }
            val lit = .56 + .56 * max(0.0, nx * -.452 + ny * .623 + nz * .643)
            val shine = max(0.0, nx * -.249 + ny * .344 + nz * .906).pow(28) * .45
            val rim = (1 - kotlin.math.abs(nz)).coerceIn(0.0, 1.0).pow(3) * .28
            colors += Color((base.red * lit + shine + .47 * rim).coerceIn(0.0, 1.0).toFloat(), (base.green * lit + shine * .98 + .59 * rim).coerceIn(0.0, 1.0).toFloat(), (base.blue * lit + shine * .94 + rim).coerceIn(0.0, 1.0).toFloat())
        }
        val f = m.faces
        val order = (0 until f.size / 3).filter { k -> val a = f[k * 3]; val b = f[k * 3 + 1]; val c = f[k * 3 + 2]; (xs[b] - xs[a]) * (ys[c] - ys[a]) - (xs[c] - xs[a]) * (ys[b] - ys[a]) < 0 }
            .sortedBy { k -> depth[f[k * 3]] + depth[f[k * 3 + 1]] + depth[f[k * 3 + 2]] }
        val positions = List(n) { Offset(xs[it], ys[it]) }
        return Vertices(VertexMode.Triangles, positions, positions, colors, ArrayList<Int>(order.size * 3).apply { for (k in order) { add(f[k * 3]); add(f[k * 3 + 1]); add(f[k * 3 + 2]) } })
    }

    companion object {
        private const val SHEET = 720
        private const val ROOM = 1.7f
        private const val LAMP = 11
        private val SHADE = ColorFilter.tint(YearMapPalette.ink)
        /** Length of a model in a picture 1080 wide. People are smaller than aircraft, but not as small as in life. */
        private val SIZES = mapOf("dhc6" to 128f, "atr72" to 150f, "b737" to 164f, "a320" to 170f, "a330" to 196f, "b787" to 206f, "a350" to 214f,
            "car" to 122f, "bus" to 128f, "train" to 176f, "ferry" to 140f, "walk" to 112f, "bike" to 108f, "ski" to 108f)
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

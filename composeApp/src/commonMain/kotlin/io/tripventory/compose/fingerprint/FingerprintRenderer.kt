package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.PointMode
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the piece sits: [radius] pixels around the centre hold a fingerprint of any size. */
internal data class FingerprintViewport(val centreX: Float, val centreY: Float, val radius: Float, val density: Float = 1f)

/** A held outline is shown at this share of the radius. */
private const val FRONT_SCALE = 0.74f
private const val PERSPECTIVE = 0.2f

/**
 * Turns a pose into lit wire. One instance keeps its buffers, so a moving picture allocates almost nothing;
 * it must not be shared between threads.
 */
internal class FingerprintRenderer(val layout: FingerprintLayout) {
    private val mesh = WireMesh()
    private var sx = FloatArray(1024)
    private var sy = FloatArray(1024)
    private var wx = FloatArray(1024)
    private var wy = FloatArray(1024)
    private var wz = FloatArray(1024)
    private var alpha = FloatArray(1024)
    private var part = FloatArray(1024)

    /** Screen point of every vertex drawn last time, for touch: layer index with its polyline range. */
    private var pickX = FloatArray(0)
    private var pickY = FloatArray(0)
    private var pickLayer = IntArray(0)
    private var pickCount = 0

    /** Points sent to the canvas by the last [draw]; tests and the performance report read it. */
    var drawnPoints = 0
        private set

    /**
     * @param quality pixels a simplified outline may stray from its exact course: small at rest, larger while moving.
     * @param weight multiplies the wire width; exports for print use more.
     */
    fun draw(
        canvas: Canvas,
        pose: FingerprintPose,
        view: FingerprintViewport,
        material: FingerprintMaterial = FingerprintMaterial.CHAMPAGNE,
        quality: Float = REST_QUALITY,
        weight: Float = 1f,
        pick: Boolean = false,
    ) {
        drawnPoints = 0
        pickCount = 0
        val join = pose.arrival?.join
        if (layout.size == 0 || join == null && pose.count <= 0f || pose.presence <= 0f) return
        val shown = if (join != null) layout.size else min(kotlin.math.ceil(pose.count).toInt(), layout.size)
        val counted = max(1f, if (join == null) shown.toFloat() else pose.count)
        val state = State(pose, view, material, wireWidth(view, pose, counted) * weight, shown, counted, quality)
        mesh.begin()
        // The first country is the top of the stack; what is held up comes last.
        for (layer in shown - 1 downTo 0) if (state.front(layer) <= 0f) outline(state, layer, pick)
        for (layer in 0 until shown) if (state.front(layer) > 0f) outline(state, layer, pick)
        // Light adds up where outlines cross; ink stays one colour.
        mesh.flush(canvas, glow = material.gloss > 0f)
        drawnPoints = mesh.points
    }

    /** Middle of a country on the screen, top to bottom, as last drawn with `pick`. */
    fun middle(layer: Int): Float {
        var low = Float.MAX_VALUE; var high = -Float.MAX_VALUE
        for (i in 0 until pickCount) if (pickLayer[i] == layer) { low = min(low, pickY[i]); high = max(high, pickY[i]) }
        return (low + high) / 2
    }

    /** Index of the country closest to a point of the last frame drawn with `pick`, or -1 beyond [reach] pixels. */
    fun hit(x: Float, y: Float, reach: Float): Int {
        var best = reach * reach
        var result = -1
        for (i in 1 until pickCount) {
            if (pickLayer[i] != pickLayer[i - 1]) continue
            val ax = pickX[i - 1]; val ay = pickY[i - 1]
            val dx = pickX[i] - ax; val dy = pickY[i] - ay
            val length = dx * dx + dy * dy
            val t = if (length > 0f) (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0f, 1f) else 0f
            val ex = ax + dx * t - x; val ey = ay + dy * t - y
            val d = ex * ex + ey * ey
            if (d < best) { best = d; result = pickLayer[i] }
        }
        return result
    }

    private inner class State(
        val pose: FingerprintPose, val view: FingerprintViewport, val material: FingerprintMaterial, val width: Float, val shown: Int,
        /** Countries in the stack; a fraction while newcomers find their places. */
        val counted: Float, val quality: Float,
    ) {
        val arrival = pose.arrival
        val room = arrival?.room ?: 1f
        val gathered = arrival?.let { it.join.gathered(it.at) } ?: 0f
        val cosYaw = cos(pose.yaw); val sinYaw = sin(pose.yaw)
        val cosTilt = cos(pose.tilt); val sinTilt = sin(pose.tilt)
        val solid = (pose.tilt / FingerprintPose.SIDE).coerceIn(0f, 1f)
        val extent = layout.extent(if (arrival == null) max(1f, pose.count) else counted)
        val scale = view.radius * pose.zoom * (1f - 0.08f * solid)
        val cx = view.centreX + pose.panX
        val cy = view.centreY + pose.panY

        /** Place in the order, on its way from the former one to the present one while newcomers arrive. */
        fun place(layer: Int): Float {
            val was = arrival?.join?.earlier(layer) ?: -1
            return if (was < 0) layer.toFloat() else mix(was.toFloat(), layer.toFloat(), room)
        }

        fun front(layer: Int): Float {
            val held = if (layer == pose.focus) pose.focusAmount else 0f
            val j = arrival?.join?.arriving(layer) ?: -1
            return if (j >= 0) max(held, 1f - arrival!!.join.settle(j, arrival.at)) else held
        }
    }

    private fun wireWidth(view: FingerprintViewport, pose: FingerprintPose, counted: Float): Float {
        // A few countries make bold strokes, two hundred a fine engraving; zooming in thickens it only a little.
        val spacing = view.radius * 2 / (counted + 3)
        val zoom = sqrt(pose.zoom)
        return (spacing * 0.3f * zoom).coerceIn(0.62f * view.density, 1.9f * view.density * min(zoom, 1.6f)) *
            max(1f, view.radius / view.density / 340f).let { if (it > 1f) sqrt(it) else 1f }
    }

    private fun outline(state: State, index: Int, pick: Boolean) {
        val layer = layout.layers[index]
        val pose = state.pose
        val arrival = state.arrival
        val join = arrival?.join
        val newcomer = join?.arriving(index) ?: -1
        val front = state.front(index)
        val drop = if (newcomer >= 0) join!!.drop(newcomer, arrival.at) else 1f
        val emerging = if (join == null && index == state.shown - 1) (pose.count - (state.shown - 1)).coerceIn(0f, 1f) else 1f
        val trace = ease(min(1f, min(drop, emerging) * 1.15f))
        if (trace <= 0f) return
        val place = state.place(index)
        val scale = FingerprintLayout.size(place) / state.extent
        val contact = arrival?.let { it.join.ripple(it.at) } ?: -1f
        // The wave runs from the newest country to the first and fades on the way.
        val wave = if (contact in 0f..1f) {
            val away = (state.shown - 1 - index) / max(6f, state.shown * 0.55f) - contact * 1.25f
            exp(-away * away * 60f) * (1f - contact)
        } else 0f
        val height = FingerprintLayout.height(place, state.counted) + wave * 0.035f
        // The country that has just landed is the brightest of the newcomers.
        val fresh = if (newcomer < 0 || join!!.newcomers.size == 1) 1f else exp(-max(0f, state.gathered - newcomer - 1f) / 2f)
        val shine = if (newcomer >= 0) join!!.shine(arrival.at) * (1f - front) * min(1f, 3.5f / sqrt(join.newcomers.size.toFloat())) else 0f
        val dimmed = if (pose.focus in layout.layers.indices && index != pose.focus) 1f - 0.68f * pose.focusAmount else 1f
        val hushed = if (join == null || newcomer >= 0) 1f else 1f - 0.5f * join.hush(arrival.at)
        val age = if (state.counted <= 1f) 1f else min(1f, place / (state.counted - 1f))
        // Many crossing lines stay readable when the later, larger ones step back.
        val crossing = if (state.counted > 1f) 1.45f - 0.8f * sqrt(age) else 1f
        val tone = dimmed * hushed * mix(mix(crossing, 1.3f, shine), 1f, front) * (1f - state.solid * 0.2f * (1f - age))
        val lift = if (index == pose.focus) pose.focusAmount * 0.3f else front * 0.24f * fresh + 0.12f * shine
        val many = (4f / sqrt(state.counted)).coerceIn(0.45f, 1f)
        val waiting = if (newcomer < 0) 1f else if (join!!.newcomers.size < 2) 1f else mix((2.2f / sqrt(max(1f, state.gathered))).coerceIn(0.13f, 0.85f), 1f, fresh)
        val strength = pose.presence * min(1f, emerging * 3f) * smooth(drop * 3f) * mix(mix(many, 1f, 0.7f * shine), waiting, front)
        val persp = PERSPECTIVE * state.solid
        // Newcomers fall from close to the eye onto their stack, which draws together before it goes.
        val near = if (newcomer < 0) 1f else join!!.size(newcomer) * (1f + 0.4f * (1f - ease(drop))) * (1f - 0.1f * join.press(arrival.at))
        val frontScale = FRONT_SCALE * state.view.radius * near
        val lines = layout.lines(index, state.quality / max(scale * state.view.radius * pose.zoom, if (front > 0f) frontScale else 0f))
        for (c in layer.contours.indices) {
            val contour = layer.contours[c]
            val vertices = lines[c]
            val n = vertices.size
            reserve(n + 1)
            for (i in 0 until n) {
                val v = vertices[i]
                val ux = layout.shape[2 * v]; val uy = layout.shape[2 * v + 1]
                val rx = (ux * state.cosYaw - uy * state.sinYaw) * scale
                val ry = (ux * state.sinYaw + uy * state.cosYaw) * scale
                // Seen from above the height has no effect at all.
                val vy = ry * state.cosTilt - height * state.sinTilt
                val vz = ry * state.sinTilt + height * state.cosTilt
                val k = state.scale / (1f - persp * vz)
                val x3 = state.cx + rx * k
                val y3 = state.cy + vy * k
                sx[i] = mix(x3, state.view.centreX + ux * frontScale, front)
                sy[i] = mix(y3, state.view.centreY + uy * frontScale, front)
                wx[i] = rx; wy[i] = vy; wz[i] = vz * (1f - front)
                alpha[i] = if (layout.seam[v]) 0f else strength
                part[i] = (v - contour.first).toFloat() / contour.size
            }
            sx[n] = sx[0]; sy[n] = sy[0]; wx[n] = wx[0]; wy[n] = wy[0]; wz[n] = wz[0]; alpha[n] = alpha[0]; part[n] = 1f
            if (pick) remember(index, n + 1)
            emit(state, n, trace, if (trace < 1f) (if (newcomer >= 0) 0.9f else 0.6f) else 0f, tone, wave, lift, front * fresh + 0.5f * shine, if (index == state.shown - 1) pose.sheen else -1f)
        }
    }

    private fun emit(state: State, n: Int, trace: Float, glow: Float, layerTone: Float, wave: Float, lift: Float, front: Float, sheen: Float) {
        val material = state.material
        val view = state.view
        val width = state.width * (1f + 0.55f * front) * (1f - 0.35f * (1f - front))
        // Bends finer than the wire itself would fold its edges over each other.
        val step = max(1f, width) * 0.8f
        var lastX = 0f
        var lastY = 0f
        var started = false
        mesh.lift()
        for (i in 0..n) {
            // Slightly past the end, so a closed line overlaps its own start.
            if (part[i] > trace + 1e-4f && !(i == n && trace >= 1f)) { mesh.lift(); break }
            if (started && i < n && hypot(sx[i] - lastX, sy[i] - lastY) < step) continue
            var ahead = if (i < n) i + 1 else 1
            while (ahead < n && hypot(sx[ahead] - sx[i], sy[ahead] - sy[i]) < step) ahead++
            var behind = if (i > 0) i - 1 else n - 1
            if (!started) while (behind > 0 && hypot(sx[behind] - sx[i], sy[behind] - sy[i]) < step) behind--
            val backX = if (started) lastX else sx[behind]
            val backY = if (started) lastY else sy[behind]
            lastX = sx[i]; lastY = sy[i]; started = true
            val a = if (i > 0) i - 1 else n - 1
            val b = if (i < n) i + 1 else 1
            val tx = wx[b] - wx[a]; val ty = wy[b] - wy[a]; val tz = wz[b] - wz[a]
            val length = sqrt(tx * tx + ty * ty + tz * tz) + 1e-9f
            // Highlight of a thin metal wire: strong where it runs across the light, soft along it.
            val along = (tx * LIGHT_X + ty * LIGHT_Y) / length
            val across = max(0f, 1f - along * along)
            val gleam = across * across * sqrt(sqrt(across))
            val toLight = ((sx[i] - view.centreX) * LIGHT_X + (sy[i] - view.centreY) * LIGHT_Y) / view.radius
            val lit = 0.5f + 0.5f * (toLight * 1.7f / (1f + abs(toLight * 1.7f)))
            var tone = (material.ambient + material.gloss * gleam * (0.5f + 0.5f * lit)) * layerTone + lift
            tone += wave * 0.5f
            val tip = (trace - part[i])
            if (glow > 0f && trace < 1f && tip >= 0f) tone += glow * exp(-tip * 22f)
            if (sheen >= 0f) {
                val apart = abs(part[i] - sheen).let { min(it, 1f - it) }
                tone += 0.8f * exp(-apart * apart * 500f) * min(1f, min(sheen, 1f - sheen) * 8f)
            }
            // Dark metal is thin air on a dark page: fade it as well as darkening it.
            val opacity = alpha[i] * (if (material.gloss == 0f) 0.55f + 0.45f * layerTone else 1f)
            mesh.point(sx[i], sy[i], sx[ahead] - backX, sy[ahead] - backY, width * (1f + 0.35f * min(1f, wave)),
                opacity, material.rgb(tone.coerceIn(0f, 1f)))
        }
        mesh.lift()
    }

    private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

    private fun reserve(n: Int) {
        if (sx.size >= n) return
        val size = max(n, sx.size * 2)
        sx = FloatArray(size); sy = FloatArray(size); wx = FloatArray(size)
        wy = FloatArray(size); wz = FloatArray(size); alpha = FloatArray(size); part = FloatArray(size)
    }

    private fun remember(layer: Int, n: Int) {
        val needed = pickCount + n + 1
        if (pickX.size < needed) {
            val size = max(needed, pickX.size * 2)
            pickX = pickX.copyOf(size); pickY = pickY.copyOf(size); pickLayer = pickLayer.copyOf(size)
        }
        for (i in 0 until n) { pickX[pickCount] = sx[i]; pickY[pickCount] = sy[i]; pickLayer[pickCount] = layer; pickCount++ }
        // A break, so two contours of one country are not joined.
        pickX[pickCount] = sx[n - 1]; pickY[pickCount] = sy[n - 1]; pickLayer[pickCount] = -1; pickCount++
    }

    companion object {
        const val REST_QUALITY = 0.16f
        const val MOVING_QUALITY = 0.8f
        const val ECONOMY_QUALITY = 1.1f
        private val LIGHT_X = cos(-0.9076f)
        private val LIGHT_Y = sin(-0.9076f)
    }
}

/** Collects soft-edged polylines as triangles: opaque core, transparent rim, one colour per point. */
private class WireMesh {
    private class Chunk {
        val positions = FloatArray(POINTS * 8)
        val colours = IntArray(POINTS * 4)
        val indices = ShortArray(POINTS * 18)
        var points = 0
        var used = 0
    }

    private val chunks = ArrayList<Chunk>()
    private var current = 0
    private var joined = false
    var points = 0
        private set

    fun begin() {
        chunks.forEach { it.points = 0; it.used = 0 }
        current = 0
        joined = false
        points = 0
        if (chunks.isEmpty()) chunks += Chunk()
    }

    fun lift() { joined = false }

    fun point(x: Float, y: Float, tx: Float, ty: Float, width: Float, opacity: Float, rgb: Int) {
        val length = hypot(tx, ty)
        val nx = if (length > 1e-6f) -ty / length else 0f
        val ny = if (length > 1e-6f) tx / length else 0f
        // Thinner than a pixel: keep one pixel and lower the opacity instead of breaking up.
        val core = max(0f, width / 2 - 0.5f)
        val rim = max(width, 1f) / 2 + 0.5f
        val a = (opacity * min(width, 1f) * 255f).toInt().coerceIn(0, 255)
        row(x - nx * rim, y - ny * rim, x - nx * core, y - ny * core, x + nx * core, y + ny * core, x + nx * rim, y + ny * rim, rgb, (a shl 24) or rgb)
    }

    private fun row(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, rimColour: Int, solid: Int) {
        var chunk = chunks[current]
        if (chunk.points == POINTS) {
            val last = chunk
            current++
            if (current == chunks.size) chunks += Chunk()
            chunk = chunks[current]
            if (joined) {
                last.positions.copyInto(chunk.positions, 0, (POINTS - 1) * 8, POINTS * 8)
                last.colours.copyInto(chunk.colours, 0, (POINTS - 1) * 4, POINTS * 4)
                chunk.points = 1
            }
        }
        val p = chunk.points * 8
        val c = chunk.points * 4
        val out = chunk.positions
        out[p] = x0; out[p + 1] = y0; out[p + 2] = x1; out[p + 3] = y1; out[p + 4] = x2; out[p + 5] = y2; out[p + 6] = x3; out[p + 7] = y3
        chunk.colours[c] = rimColour; chunk.colours[c + 1] = solid; chunk.colours[c + 2] = solid; chunk.colours[c + 3] = rimColour
        if (joined) {
            val i = chunk.indices
            var u = chunk.used
            for (strip in 0 until 3) {
                val q = c + strip
                i[u++] = (q - 4).toShort(); i[u++] = (q - 3).toShort(); i[u++] = q.toShort()
                i[u++] = (q - 3).toShort(); i[u++] = q.toShort(); i[u++] = (q + 1).toShort()
            }
            chunk.used = u
        }
        chunk.points++
        points++
        joined = true
    }

    fun flush(canvas: Canvas, glow: Boolean) {
        for (n in 0..current) {
            val chunk = chunks[n]
            if (chunk.used == 0) continue
            chunk.indices.fill(0, chunk.used, chunk.indices.size)
            if (!canvas.drawColourMesh(chunk.positions, chunk.colours, chunk.indices, glow)) lines(canvas, chunk)
        }
    }

    /** Older Android: the same wire as plain lines, grouped by colour so that it stays affordable. */
    private fun lines(canvas: Canvas, chunk: Chunk) {
        val groups = HashMap<Int, ArrayList<Float>>()
        var i = 0
        while (i < chunk.used) {
            val b = (chunk.indices[i + 2].toInt() and 0xFFFF)
            val a = b - 4
            val c = chunk.colours[b + 1]
            // Four bits per channel are enough to group by; the first colour of a group stands for it.
            groups.getOrPut(c and 0xF0F0F0F0.toInt()) { ArrayList() }.apply {
                add((chunk.positions[2 * a + 2] + chunk.positions[2 * a + 4]) / 2); add((chunk.positions[2 * a + 3] + chunk.positions[2 * a + 5]) / 2)
                add((chunk.positions[2 * b + 2] + chunk.positions[2 * b + 4]) / 2); add((chunk.positions[2 * b + 3] + chunk.positions[2 * b + 5]) / 2)
            }
            i += 18
        }
        val width = hypot(chunk.positions[6] - chunk.positions[0], chunk.positions[7] - chunk.positions[1]) - 1f
        val paint = Paint().apply { style = PaintingStyle.Stroke; isAntiAlias = true; strokeWidth = max(1f, width) }
        groups.forEach { (key, points) ->
            paint.color = Color(key or 0x080808)
            canvas.drawRawPoints(PointMode.Lines, points.toFloatArray(), paint)
        }
    }

    private companion object {
        /** Arrays go to the canvas whole, on the Web value by value: small chunks keep the unused end short. */
        const val POINTS = 1024
    }
}

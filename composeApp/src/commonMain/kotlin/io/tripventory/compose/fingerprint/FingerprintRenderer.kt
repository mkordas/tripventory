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

/** A country's true outline is held up at this share of the radius. */
private const val FRONT_SCALE = 0.74f
private const val PERSPECTIVE = 0.24f

/**
 * Turns a pose into lit wire. One instance keeps its buffers, so a moving picture allocates almost nothing;
 * it must not be shared between threads.
 */
internal class FingerprintRenderer(val layout: FingerprintLayout) {
    private val mesh = WireMesh()
    private val pile by lazy { FingerprintPile(layout) }
    private var sx = FloatArray(1024)
    private var sy = FloatArray(1024)
    private var depth = FloatArray(1024)
    private var wx = FloatArray(1024)
    private var wy = FloatArray(1024)
    private var wz = FloatArray(1024)
    private var alpha = FloatArray(1024)
    private var part = FloatArray(1024)
    private val identity = arrayOfNulls<Array<IntArray>>(layout.size)

    /** Screen point of every vertex drawn last time, for touch: layer index with its polyline range. */
    private var pickX = FloatArray(0)
    private var pickY = FloatArray(0)
    private var pickLayer = IntArray(0)
    private var pickCount = 0

    /** Points sent to the canvas by the last [draw]; tests and the performance report read it. */
    var drawnPoints = 0
        private set

    /**
     * @param quality pixels a simplified ring may stray from its exact course: small at rest, larger while moving.
     * @param solid gives the sculpture dark walls between its wires; off for transparent backgrounds.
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
        solid: Boolean = true,
    ) {
        drawnPoints = 0
        pickCount = 0
        if (layout.size == 0 || pose.count <= 0f || pose.presence <= 0f) return
        val join = pose.arrival?.join
        val room = pose.arrival?.room ?: 1f
        val frame = if (join == null) layout.frame(max(pose.count, 1f)) else frame(join, room)
        val perUnit = view.radius * pose.zoom / frame.extent
        val shown = if (pose.arrival != null) layout.size else min(kotlin.math.ceil(pose.count).toInt(), layout.size)
        val counted = if (join == null) shown.toFloat() else pose.count
        val width = wireWidth(view, pose, counted) * weight
        val pileExtent = if (pose.pile <= 0f) 1f else if (join == null || join.before == 0) pile.extent(pose.count)
            else mix(join.previousPile.extent(join.before.toFloat()), pile.extent(join.total.toFloat()), room)
        val state = State(pose, view, frame, material, width, shown, counted, pileExtent, quality / (view.radius * pose.zoom), room)
        val level = FingerprintLayout.TOLERANCES.indexOfLast { it * perUnit <= quality }.coerceAtLeast(0)
        mesh.begin()
        val tilted = pose.tilt > 0.02f && pose.pile < 0.5f
        // The first country is the top of the pile of true outlines.
        val order = if (pose.pile >= 0.5f) (0 until shown).reversed() else 0 until shown
        // Painter's order: the far wall from the foot up, then the near wall over it, then whatever is held in front.
        val walls = tilted && solid && material.gloss > 0f && frame.openness < 0.99f && pose.pile <= 0f
        // The walls are smooth and dark, so movement needs far fewer ribs.
        val ribs = if (quality >= ECONOMY_QUALITY) 4 else if (quality >= MOVING_QUALITY) 2 else 1
        for (layer in order) {
            if (walls && layer > 0) walls(state, layer, -1, ribs)
            if (state.front(layer) < 0.02f) ring(state, layer, level, if (tilted) -1 else 0, pick)
        }
        if (tilted) for (layer in 0 until shown) {
            if (walls && layer > 0) walls(state, layer, 1, ribs)
            if (state.front(layer) < 0.02f) ring(state, layer, level, 1, false)
        }
        // Closed rings lie side by side and would only burn out; crossing outlines glint.
        val glow = pose.pile > 0.5f && material.gloss > 0f
        // So does a stack of newcomers, until each of them has become a ring.
        val stack = join != null && join.newcomers.size > 1 && material.gloss > 0f && !glow
        for (layer in 0 until shown) if (state.front(layer) >= 0.02f) ring(state, layer, 0, 0, pick, if (stack) 1f - smooth(state.front(layer) * 1.4f) else 1f)
        mesh.flush(canvas, glow)
        drawnPoints = mesh.points
        if (stack) {
            mesh.begin()
            for (layer in join!!.newcomers) if (state.front(layer) >= 0.02f) ring(state, layer, 0, 0, false, smooth(state.front(layer) * 1.4f))
            mesh.flush(canvas, glow = true)
            drawnPoints += mesh.points
        }
    }

    /** The former piece and the new one differ in size and centre; the picture moves from one to the other. */
    private fun frame(join: FingerprintJoin, room: Float): FingerprintFrame {
        val b = layout.frame(join.total.toFloat())
        if (join.before == 0) return b
        val a = join.previous.frame(join.before.toFloat())
        return FingerprintFrame(mix(a.centreX, b.centreX, room), mix(a.centreY, b.centreY, room), mix(a.extent, b.extent, room), mix(a.openness, b.openness, room))
    }

    /** Index of the ring closest to a point of the last frame drawn with `pick`, or -1 beyond [reach] pixels. */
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

    private class State(
        val pose: FingerprintPose, val view: FingerprintViewport, val frame: FingerprintFrame,
        val material: FingerprintMaterial, val width: Float, val shown: Int, val counted: Float,
        /** Size of the pile of true outlines, and how far its lines may stray, in the same unit. */
        val pileExtent: Float, val pileError: Float,
        /** 0 while the older rings are where they were before newcomers, 1 where they belong now. */
        val room: Float,
    ) {
        val gathered = pose.arrival?.let { it.join.gathered(it.at) } ?: 0f
        val cosYaw = cos(pose.yaw); val sinYaw = sin(pose.yaw)
        val cosTilt = cos(pose.tilt); val sinTilt = sin(pose.tilt)
        val solid = (pose.tilt / FingerprintMode.SCULPTURE.tilt).coerceIn(0f, 1f)
        val scale = view.radius * pose.zoom * (1f - 0.06f * solid)
        val cx = view.centreX + pose.panX
        val cy = view.centreY + pose.panY

        fun front(layer: Int): Float {
            val held = if (layer == pose.focus) pose.focusAmount else 0f
            val arrival = pose.arrival
            val place = arrival?.join?.arriving(layer) ?: -1
            val arriving = if (place >= 0) 1f - arrival!!.join.settle(place, arrival.at) else 0f
            return max(held, arriving)
        }
    }

    private fun wireWidth(view: FingerprintViewport, pose: FingerprintPose, shown: Float): Float {
        // A few countries make bold strokes, two hundred a fine engraving; zooming in thickens it only a little.
        val spacing = view.radius * 2 / (shown + 3)
        val zoom = sqrt(pose.zoom)
        return (spacing * 0.3f * zoom).coerceIn(0.62f * view.density, 1.9f * view.density * min(zoom, 1.6f)) *
            max(1f, view.radius / view.density / 340f).let { if (it > 1f) sqrt(it) else 1f }
    }

    /**
     * @param side -1 draws only the far half, 1 only the near half, 0 all of it.
     * @param share of its strength, for a line that is drawn twice.
     */
    private fun ring(state: State, index: Int, level: Int, side: Int, pick: Boolean, share: Float = 1f) {
        val layer = layout.layers[index]
        val pose = state.pose
        val frame = state.frame
        if (share <= 0f) return
        val join = pose.arrival?.join
        val place = join?.arriving(index) ?: -1
        val arrival = pose.arrival?.takeIf { place >= 0 }
        // Where an older ring was before the newcomers, as an offset between the vertices of the two pieces.
        val was = join?.earlier(index) ?: -1
        val moves = was >= 0 && state.room < 1f && join!!.previous !== layout
        val drop = if (arrival != null) join!!.drop(place, arrival.at) else 1f
        val front = state.front(index)
        val open = frame.openness
        val radius = if (moves) mix(join!!.previous.layers[was].radius, layer.radius, state.room) else layer.radius
        val trueScale = radius * FingerprintLayout.OPEN_SCALE
        val inverse = 1f / frame.extent
        val contact = pose.arrival?.let { it.join.ripple(it.at) } ?: -1f
        // The wave runs from the newest ring towards the centre and fades on the way.
        val wave = if (contact in 0f..1f) {
            val away = (state.shown - 1 - index) / max(6f, state.shown * 0.55f) - contact * 1.25f
            exp(-away * away * 60f) * (1f - contact)
        } else 0f
        val piled = pose.pile
        val pileScale = if (piled <= 0f) 0f else pile.scale(index, state.pileExtent)
            .let { if (moves) mix(join!!.previousPile.scale(was, state.pileExtent), it, state.room) else it }
        val pileHeight = if (piled <= 0f) 0f else pile.height(index, state.pileExtent)
            .let { if (moves) mix(join!!.previousPile.height(was, state.pileExtent), it, state.room) else it }
        val height = mix(fingerprintHeight(radius, frame.extent), pileHeight, piled) + wave * 0.035f
        val emerging = if (join == null && index == state.shown - 1) (pose.count - (state.shown - 1)).coerceIn(0f, 1f) else 1f
        val trace = if (arrival != null) ease(drop * 1.15f) else ease(min(1f, emerging * 1.15f))
        if (trace <= 0f) return
        val dimmed = if (pose.focus in layout.layers.indices && index != pose.focus) 1f - 0.68f * pose.focusAmount else 1f
        val held = if (join == null || arrival != null) 1f else 1f - 0.62f * join.hush(pose.arrival.at)
        val settledAge = if (state.shown <= 1) 1f else index / (state.shown - 1f)
        val age = if (was < 0) settledAge else mix(if (join!!.before <= 1) 1f else was / (join.before - 1f), settledAge, state.room)
        // The country that has just landed is the brightest one of the stack.
        val fresh = if (arrival == null || join!!.newcomers.size == 1) 1f else exp(-max(0f, state.gathered - place - 1f) / 2f)
        val depthTone = 1f - state.solid * 0.34f * (1f - age)
        val lift = if (index == pose.focus) pose.focusAmount * 0.3f else front * 0.24f * fresh
        // Many crossing lines stay readable when the later, larger ones step back.
        val pileTone = 1f + piled * (1f - front) * (if (state.counted > 1f) 0.45f * smooth(piled * 2f - 1f) - 0.8f * sqrt(age) else 0f)
        val layerTone = depthTone * dimmed * pileTone * (if (arrival != null) 1f else held)
        val crowd = if (arrival == null || join!!.newcomers.size < 2) 1f else mix(1f, mix((2.2f / sqrt(max(1f, state.gathered))).coerceIn(0.13f, 0.85f), 1f, fresh), front)
        val strength = pose.presence * share * crowd * smooth(drop * 3f) * (if (arrival == null) min(1f, emerging * 3f) else 1f) *
            // The glow begins as strong as the plain wire it replaces.
            (if (piled > 0.5f && state.material.gloss > 0f && front <= 0f) mix(0.5f, 1f, smooth(piled * 2f - 1f)) else 1f) *
            mix(1f, (4f / sqrt(state.counted)).coerceIn(0.45f, 1f), piled * (1f - lift.coerceIn(0f, 0.24f) / 0.24f))
        val persp = PERSPECTIVE * state.solid
        val exact = level == 0 || open > 0f || front > 0f
        val lines = if (arrival != null && front >= 0.02f) pile.lines(index, state.pileError * pose.zoom / FRONT_SCALE) else if (piled > 0f && front <= 0f) pile.lines(index, state.pileExtent, state.pileError) else if (exact) exactIndices(index)
            else if (moves && state.room < 0.5f) formerDetail(join!!, index, was)[level] else layer.detail[level]
        for (c in layer.contours.indices) {
            val contour = layer.contours[c]
            if (!contour.inArtwork && !moves && open <= 0f && front <= 0f && piled <= 0f) continue
            val vertices = lines[c]
            val n = vertices.size
            reserve(n + 1)
            // Newcomers fall from close to the eye onto the stack, which draws together before it sinks.
            val near = if (arrival == null) 1f else join!!.size(place) * (1f + 0.4f * (1f - ease(drop))) * (1f - 0.1f * join.press(arrival.at))
            val frontScale = FRONT_SCALE * state.view.radius * near / layer.outline.reach
            val offset = if (moves) 2 * (join!!.previous.layers[was].contours[c].first - contour.first) else 0
            val fx = state.view.centreX
            val fy = state.view.centreY
            for (i in 0 until n) {
                val v = vertices[i]
                val ux = layout.shape[2 * v]; val uy = layout.shape[2 * v + 1]
                var ax = layout.art[2 * v]; var ay = layout.art[2 * v + 1]
                if (moves) {
                    val art = join!!.previous.art
                    ax = mix(art[2 * v + offset], ax, state.room); ay = mix(art[2 * v + 1 + offset], ay, state.room)
                }
                val px = mix((ax + (ux * trueScale - ax) * open - frame.centreX) * inverse, (ux - layer.outline.middleX) * pileScale, piled)
                val py = mix((ay + (uy * trueScale - ay) * open - frame.centreY) * inverse, (uy - layer.outline.middleY) * pileScale, piled)
                val rx = px * state.cosYaw - py * state.sinYaw
                val ry = px * state.sinYaw + py * state.cosYaw
                // Seen from above the height has no effect at all: the fingerprint is the sculpture, looked at from the top.
                val vy = ry * state.cosTilt - height * state.sinTilt
                val vz = ry * state.sinTilt + height * state.cosTilt
                val k = 1f / (1f - persp * vz)
                val x3 = state.cx + rx * k * state.scale
                val y3 = state.cy + vy * k * state.scale
                val flat = front
                sx[i] = x3 + (fx + (ux - layer.outline.middleX) * frontScale - x3) * flat
                sy[i] = y3 + (fy + (uy - layer.outline.middleY) * frontScale - y3) * flat
                wx[i] = rx; wy[i] = vy; wz[i] = vz * (1f - flat)
                depth[i] = ry
                val bits = layout.hidden[v].toInt()
                val shape = max(piled, max(open, front))
                var a = strength
                val hidden = if (moves) mix((join!!.previous.hidden[v + offset / 2].toInt() and 1).toFloat(), (bits and 1).toFloat(), state.room) else (bits and 1).toFloat()
                if (hidden > 0f) a *= mix(1f, shape, hidden)
                if (bits and 2 != 0) a *= 1f - shape
                alpha[i] = a
                part[i] = (v - contour.first).toFloat() / contour.size
            }
            sx[n] = sx[0]; sy[n] = sy[0]; wx[n] = wx[0]; wy[n] = wy[0]; wz[n] = wz[0]; depth[n] = depth[0]; alpha[n] = alpha[0]; part[n] = 1f
            if (pick && (contour.inArtwork || front > 0f || piled > 0f)) remember(index, n + 1)
            emit(state, n, side, trace, if (trace < 1f) (if (arrival != null) 0.9f else 0.6f) else 0f, layerTone, wave, lift, front * fresh, if (index == state.shown - 1) pose.sheen else -1f)
        }
    }

    /** Dark metal between a ring and the one below it, so the near side of the vessel covers what is behind it. */
    private fun walls(state: State, index: Int, side: Int, stride: Int) {
        val arrival = state.pose.arrival ?: return wall(state, index, index - 1, side, stride, (state.pose.count - index).coerceIn(0f, 1f))
        val join = arrival.join
        // Only rings that have nearly arrived can hold a wall.
        val settled = smooth(1f - 2f * max(state.front(index), state.front(index - 1)))
        // Between two older rings the newcomers have not split the wall yet.
        val below = join.below(index)
        if (join.arriving(index) < 0 && below >= 0 && settled < 1f) wall(state, index, below, side, stride, 1f - settled)
        wall(state, index, index - 1, side, stride, settled)
    }

    private fun rim(state: State, index: Int, sample: Int): Float {
        val now = layout.layers[index].rim[sample]
        val join = state.pose.arrival?.join ?: return now
        val was = join.earlier(index)
        return if (was < 0) now else mix(join.previous.layers[was].rim[sample], now, state.room)
    }

    private fun wall(state: State, index: Int, under: Int, side: Int, stride: Int, grown: Float) {
        if (grown <= 0f) return
        val frame = state.frame
        val fade = state.solid * state.pose.presence * (1f - frame.openness) * grown * grown
        val age = index / max(1f, state.shown - 1f)
        val h1 = fingerprintHeight(radius(state, index), frame.extent)
        val h0 = fingerprintHeight(radius(state, under), frame.extent)
        val dimmed = if (state.pose.focus >= 0) 1f - 0.5f * state.pose.focusAmount else 1f
        mesh.lift()
        for (n in 0..FingerprintLayer.RIM_SAMPLES step stride) {
            val s = n % FingerprintLayer.RIM_SAMPLES
            val c = RIM_COS[s]; val d = RIM_SIN[s]
            val r0 = rim(state, under, s); val r1 = rim(state, index, s)
            val turn = c * state.sinYaw + d * state.cosYaw
            if (side < 0 && turn > 0.03f || side > 0 && turn < -0.03f) { mesh.lift(); continue }
            project(state, (r0 * c - frame.centreX) / frame.extent, (r0 * d - frame.centreY) / frame.extent, h0)
            val x0 = outX; val y0 = outY
            project(state, (r1 * c - frame.centreX) / frame.extent, (r1 * d - frame.centreY) / frame.extent, h1)
            val across = c * state.cosYaw - d * state.sinYaw
            // The inside catches the light opposite to it, the outside stays in shadow; the sides pass from one to the other.
            val inside = 0.09f + 0.21f * smooth(0.5f + 0.5f * across) * (0.35f + 0.65f * age)
            val outside = 0.01f + 0.07f * smooth(0.5f - 0.5f * across)
            val light = mix(inside, outside, smooth(0.5f + turn * 1.6f))
            mesh.wall(x0, y0, outX, outY, fade * (if (side < 0) 0.55f else 0.72f), state.material.rgb(light * dimmed))
        }
        mesh.lift()
    }

    private fun radius(state: State, index: Int): Float {
        val now = layout.layers[index].radius
        val join = state.pose.arrival?.join ?: return now
        val was = join.earlier(index)
        return if (was < 0) now else mix(join.previous.layers[was].radius, now, state.room)
    }

    private var outX = 0f
    private var outY = 0f

    private fun project(state: State, px: Float, py: Float, height: Float) {
        val ry = px * state.sinYaw + py * state.cosYaw
        val k = state.scale / (1f - PERSPECTIVE * state.solid * (ry * state.sinTilt + height * state.cosTilt))
        outX = state.cx + (px * state.cosYaw - py * state.sinYaw) * k
        outY = state.cy + (ry * state.cosTilt - height * state.sinTilt) * k
    }

    private fun emit(state: State, n: Int, side: Int, trace: Float, glow: Float, layerTone: Float, wave: Float, lift: Float, front: Float, sheen: Float) {
        val material = state.material
        val view = state.view
        val width = state.width * (1f + 0.55f * front) * (1f - 0.35f * state.pose.pile * (1f - front))
        // Bends finer than the wire itself would fold its edges over each other.
        val step = max(1f, width) * 0.8f
        var lastX = 0f
        var lastY = 0f
        var started = false
        mesh.lift()
        for (i in 0..n) {
            // Slightly past the end, so a closed ring overlaps its own start.
            if (part[i] > trace + 1e-4f && !(i == n && trace >= 1f)) { mesh.lift(); break }
            val near = depth[i]
            if (side != 0 && (if (side < 0) near > 0f else near <= 0f)) {
                // Keep one point of the other half, so the halves meet without a gap.
                val previous = if (i > 0) depth[i - 1] else depth[max(0, n - 1)]
                val next = if (i < n) depth[i + 1] else depth[min(1, n)]
                val joins = if (side < 0) previous <= 0f || next <= 0f else previous > 0f || next > 0f
                if (!joins) { mesh.lift(); started = false; continue }
            }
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
            // Outside of the near wall turns away from the light.
            val wall = 1f - 0.24f * state.solid * (1f - front) * smooth((near + 0.12f) * 3f)
            var tone = (material.ambient + material.gloss * gleam * (0.5f + 0.5f * lit)) * layerTone * wall + lift
            tone += wave * 0.5f
            val tip = (trace - part[i])
            if (glow > 0f && trace < 1f && tip >= 0f) tone += glow * exp(-tip * 22f)
            if (sheen >= 0f) {
                val apart = abs(part[i] - sheen).let { min(it, 1f - it) }
                tone += 0.8f * exp(-apart * apart * 500f) * min(1f, min(sheen, 1f - sheen) * 8f)
            }
            // Dark metal is thin air on a dark page: fade it as well as darkening it.
            val opacity = alpha[i] * (if (material.gloss == 0f) 0.55f + 0.45f * layerTone * wall else 1f)
            mesh.point(sx[i], sy[i], sx[ahead] - backX, sy[ahead] - backY, width * (1f + 0.35f * min(1f, wave)),
                opacity, material.rgb(tone.coerceIn(0f, 1f)))
        }
        mesh.lift()
    }

    private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

    private fun exactIndices(index: Int): Array<IntArray> = identity[index] ?: layout.layers[index].contours
        .map { c -> IntArray(c.size) { c.first + it } }.toTypedArray().also { identity[index] = it }

    private var formerJoin: FingerprintJoin? = null
    private var former = emptyArray<Array<Array<IntArray>>?>()

    /** The simplified lines of the former piece, as vertices of this one, so that a reveal starts without a jump. */
    private fun formerDetail(join: FingerprintJoin, index: Int, was: Int): Array<Array<IntArray>> {
        if (formerJoin !== join) { formerJoin = join; former = arrayOfNulls(layout.size) }
        return former[index] ?: join.previous.layers[was].let { old ->
            Array(old.detail.size) { level -> Array(old.contours.size) { c ->
                val shift = layout.layers[index].contours[c].first - old.contours[c].first
                old.detail[level][c].let { v -> IntArray(v.size) { v[it] + shift } }
            } }
        }.also { former[index] = it }
    }

    private fun reserve(n: Int) {
        if (sx.size >= n) return
        val size = max(n, sx.size * 2)
        sx = FloatArray(size); sy = FloatArray(size); depth = FloatArray(size); wx = FloatArray(size)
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
        const val MOVING_QUALITY = 0.5f
        const val ECONOMY_QUALITY = 1.1f
        private val RIM_COS = FloatArray(FingerprintLayer.RIM_SAMPLES) { cos(rimAngle(it)).toFloat() }
        private val RIM_SIN = FloatArray(FingerprintLayer.RIM_SAMPLES) { sin(rimAngle(it)).toFloat() }
        private fun rimAngle(sample: Int) = FingerprintGeometry.angle(sample * FingerprintGeometry.SAMPLES / FingerprintLayer.RIM_SAMPLES)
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

    /** One rib of a filled band from the lower ring to the upper one. */
    fun wall(x0: Float, y0: Float, x1: Float, y1: Float, opacity: Float, rgb: Int) {
        val colour = ((opacity * 255f).toInt().coerceIn(0, 255) shl 24) or rgb
        row(x0, y0, x0, y0, x1, y1, x1, y1, colour, colour)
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

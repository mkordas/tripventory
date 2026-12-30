package io.tripventory.compose.aircraft

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A mark, a word or a registration as pixels, with halved copies for small sizes. Straight (not premultiplied) ARGB; a [stencil], such as a word, keeps only how much it covers. */
internal class AircraftDecal(val width: Int, val height: Int, pixels: IntArray, private val stencil: Boolean = false) {
    private class Level(val width: Int, val height: Int, pixels: IntArray, stencil: Boolean) {
        private val colours = pixels.takeIf { !stencil }
        private val cover = if (stencil) ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() } else ByteArray(0)
        val bytes: Int get() = (colours?.size ?: 0) * 4 + cover.size

        operator fun get(i: Int): Int = colours?.get(i) ?: (cover[i].toInt() shl 24 or 0xFFFFFF)
    }

    private val levels: List<Level> = buildList {
        add(Level(width, height, pixels, stencil))
        while (last().width > 8 && last().height > 4) add(half(last()))
    }
    val bytes: Int get() = levels.sumOf { it.bytes }

    private fun half(from: Level): Level {
        val w = max(1, from.width / 2); val h = max(1, from.height / 2)
        return Level(w, h, IntArray(w * h) { i ->
            val x = i % w * 2; val y = i / w * 2
            var a = 0; var r = 0; var g = 0; var b = 0
            for (k in 0..3) {
                val p = from[min(y + k / 2, from.height - 1) * from.width + min(x + k % 2, from.width - 1)]
                val pa = p ushr 24
                a += pa; r += (p shr 16 and 255) * pa; g += (p shr 8 and 255) * pa; b += (p and 255) * pa
            }
            if (a == 0) 0 else (a / 4 shl 24) or (r / a shl 16) or (g / a shl 8) or (b / a)
        }, stencil)
    }

    /** Bilinear sample at [s], [t] in 0..1 as linear red, green, blue and alpha; [step] is the size of a pixel in the same measure of the width. */
    fun sample(s: Float, t: Float, step: Float, into: FloatArray) {
        into[3] = 0f
        if (s < 0f || s > 1f || t < 0f || t > 1f) return
        var at = 0
        var size = step * width
        while (size > 1.5f && at < levels.lastIndex) { size /= 2; at++ }
        val level = levels[at]
        val x = s * level.width - 0.5f; val y = t * level.height - 0.5f
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        var alpha = 0f; var red = 0f; var green = 0f; var blue = 0f
        for (k in 0..3) {
            val px = x0 + (k and 1); val py = y0 + (k shr 1)
            if (px < 0 || py < 0 || px >= level.width || py >= level.height) continue
            val p = level[py * level.width + px]
            val a = (p ushr 24) / 255f * (if (k and 1 == 0) 1 - fx else fx) * (if (k < 2) 1 - fy else fy)
            alpha += a
            red += LINEAR[p shr 16 and 255] * a; green += LINEAR[p shr 8 and 255] * a; blue += LINEAR[p and 255] * a
        }
        if (alpha <= 0f) return
        into[0] = red / alpha; into[1] = green / alpha; into[2] = blue / alpha; into[3] = alpha
    }
}

/** sRGB to linear light. A square is close enough and its inverse is one square root. */
internal val LINEAR = FloatArray(256) { (it / 255f) * (it / 255f) }

/** A decal placed on the body or on the fin: centre in metres, size in metres. */
internal class PlacedDecal(val decal: AircraftDecal, /** On the left side. */ val y: Float, val height: Float, val halfWidth: Float, val halfHeight: Float, val ink: Int?, val plate: Int?,
                           /** On the right side: words that follow each other change places, so that both sides read in the same order. */ val rightY: Float = y, turn: Float = 0f,
                           /** The colour that [ink] runs into at the bottom. */ val fade: Int? = null, /** See [LiveryMark.facing]. */ val facing: Int = 0) {
    val cos = cos(turn * PI.toFloat() / 180); val sin = sin(turn * PI.toFloat() / 180)
}

/**
 * A livery fitted to one airframe. [shade] gives the colour of a point of the surface from its part coordinates alone, so nothing is ever stretched over a mesh
 * and no texture is stored. The two sides are evaluated separately: words and marks read correctly on both.
 */
internal class AircraftPaint(val mesh: AircraftMesh, val livery: AircraftLivery, private val body: List<PlacedDecal>, private val fin: List<PlacedDecal>,
                             private val cowl: List<PlacedDecal> = emptyList(), private val tip: List<PlacedDecal> = emptyList()) {
    /** The same paint for another thread: evaluating a point leaves its result in the instance. */
    fun copy() = AircraftPaint(mesh, livery, body, fin, cowl, tip)

    private val a = mesh.airframe
    private val half = a.height / 2
    private val detail = mesh.detail

    // Result of the last call, in linear light.
    var red = 0f; var green = 0f; var blue = 0f
    /** 0 matt, 1 fresh paint. */
    var gloss = 1f
    /** 1 for bare metal, which mirrors its surroundings. */
    var metal = 0f

    private val sample = FloatArray(4)
    private val finMiddle = finMiddle(a)
    private val bodyLayers = livery.layers.filter { it.frame == LiveryFrame.BODY || it.frame == LiveryFrame.TAIL || it.frame == LiveryFrame.REAR }.toTypedArray()
    private val finLayers = livery.layers.filter { it.frame == LiveryFrame.TAIL || it.frame == LiveryFrame.FIN }.toTypedArray()
    private val engineLayers = livery.layers.filter { it.frame == LiveryFrame.ENGINE }.toTypedArray()
    private val tipLayers = livery.layers.filter { it.frame == LiveryFrame.TIP }.toTypedArray()
    private val girthScale = (PI / 2 * half).toFloat()
    private val glass = a.glass
    private val windowDark = 0.012f
    /** Where the nose reaches the middle of the cockpit glass: the windscreen starts here. */
    private val glassFront = AircraftGeometry.crown(a, (glass[2] + glass[3]) / 2 * half)
    private val firstWindow = if (a.doors[0] < 0.25f) a.doors[0] + (a.doorWide + 0.49f) / a.length else 0f

    private fun set(color: Int) { red = LINEAR[color shr 16 and 255]; green = LINEAR[color shr 8 and 255]; blue = LINEAR[color and 255] }
    private fun mix(color: Int, t: Float) {
        red += (LINEAR[color shr 16 and 255] - red) * t; green += (LINEAR[color shr 8 and 255] - green) * t; blue += (LINEAR[color and 255] - blue) * t
    }
    private fun mix(r: Float, g: Float, b: Float, t: Float) { red += (r - red) * t; green += (g - green) * t; blue += (b - blue) * t }
    private fun darken(t: Float) { red *= 1 - t; green *= 1 - t; blue *= 1 - t }

    /** [u], [v], [w] are the part coordinates of [AircraftGeometry], [x] is the distance from the middle of the aircraft and [px] the size of a sample in metres. */
    fun shade(part: Int, u: Float, v: Float, w: Float, x: Float, px: Float) {
        gloss = 1f
        metal = 0f
        val left = part and AircraftPart.LEFT != 0
        when (part and AircraftPart.MASK) {
            AircraftPart.BODY -> body(u, v, w, x, left, px)
            AircraftPart.FIN -> fin(u, v, w, left, px)
            AircraftPart.WING -> wing(u, v, left, px)
            AircraftPart.STAB -> { set(livery.wing); mix(livery.base, 0.45f); hinge(abs(v), 0.68f, px / a.stabRoot); gloss = 0.6f }
            AircraftPart.COWL -> { set(livery.engine); layers(engineLayers, u, w, px / 2.5f); if (detail >= 2) line(u - 0.36f, 0.006f, px / 4f, 0.45f); if (cowl.isNotEmpty()) cowl(u, v, px) }
            AircraftPart.LIP -> { set(0xC9CDD2); metal = 1f }
            AircraftPart.CORE -> { set(0x6E7074); metal = 0.7f }
            AircraftPart.FAN -> fan(u, v)
            AircraftPart.TIP -> { set(livery.tip); layers(tipLayers, u, v, 0.02f); if (tip.isNotEmpty() && u > 0f) tip(u, v, left, px) }
            AircraftPart.BLADE -> { set(0x26282C); if (u > 0.93f) set(0xE8E9EA); gloss = 0.5f }
            AircraftPart.PYLON -> { set(livery.wing); mix(livery.base, 0.5f); gloss = 0.6f }
            AircraftPart.STRUT -> { set(0xB9BEC4); metal = 0.4f }
            else -> { set(0x101114); gloss = 0.2f }
        }
    }

    // region Parts

    /** [around] runs from the top over the right side. Both sides of every engine carry the words. */
    private fun cowl(along: Float, around: Float, px: Float) {
        val e = a.engines[0]
        val left = around > 0.5f
        val height = (if (left) around - 0.75f else 0.25f - around) * PI.toFloat() * e.diameter
        for (decal in cowl) decal(decal, along * e.length, height, left, px)
    }

    /** The upper side of a wing turns into the inner face of its winglet, which is seen from the other side of the aircraft. */
    private fun tip(up: Float, chord: Float, left: Boolean, px: Float) {
        val along = a.tipSize * 0.92f * up.pow(1.15f) + abs(chord) * a.tipChord * (1 - 0.66f * up)
        for (decal in tip) decal(decal, along, a.tipSize * up.pow(1.35f), left == chord > 0, px)
    }

    private fun body(y: Float, girth: Float, z: Float, x: Float, left: Boolean, px: Float) {
        set(livery.base)
        val fx = y / a.length
        val fy = z / half
        livery.belly?.let { mix(it, cover((fy - livery.bellyLine) * half, px)) }
        val tx = (y - finMiddle) / a.finHeight
        val ty = (z - mesh.finRootZ) / a.finHeight
        for (layer in bodyLayers) if (layer.frame == LiveryFrame.BODY) layer(layer, fx, fy, px / half * 0.5f, 2 * a.length / a.height) else layer(layer, tx, ty, px / a.finHeight, 1f)
        val arc = girth * girthScale
        for (decal in body) decal(decal, y, arc, left, px)
        if (px > a.height * 0.09f) return
        // The outlet of the auxiliary power unit.
        if (a.outlet && y > a.length - a.height * 0.02f) { set(0x26282C); gloss = 0.2f; return }
        if (y < glass[1] * a.height * 1.25f) cockpit(y, z, fy, x, px)
        windows(y, fy, px)
        if (detail >= 1) doors(y, fy, px)
    }

    private fun windows(y: Float, fy: Float, px: Float) {
        val size = a.windowSize
        val pitch = a.windowPitch
        a.windows.forEachIndexed { row, level ->
            val range = if (row == a.windows.lastIndex && a.windows.size > 1) a.upperRange else a.windowRange
            // The middle of a window decides, so the last one of a row is never cut in half.
            val centre = (floor(y / pitch) + 0.5f) * pitch
            val at = centre / a.length
            if (at < max(range[0], if (row == 0 || a.upperRange[1] > 0.6f) firstWindow else 0f) || at > range[1]) return@forEachIndexed
            val off = abs((fy - level) * half)
            if (off > size * 0.9f + px) return@forEachIndexed
            var free = 1f
            if (row == 0 || a.windows.size > 1) for (door in a.doors) if (abs(centre - door * a.length) < a.doorWide + 0.30f) free = 0f
            if (free == 0f) return@forEachIndexed
            val tall = size * 0.62f
            val near = abs(y - centre)
            val wide = size * 0.42f
            // A rounded pane near by, an even grey line far away. Both have the same average, so no level of detail pops.
            val dx = max(0f, near - wide * 0.45f); val dy = max(0f, off - tall * 0.55f)
            val sharp = cover(sqrt(dx * dx + dy * dy) - wide * 0.55f, px)
            val far = cover(off - tall * 0.9f, px) * (2 * wide / pitch) * 0.85f
            val t = ((px - pitch * 0.28f) / (pitch * 0.35f)).coerceIn(0f, 1f)
            val c = sharp + (far - sharp) * t
            mix(windowDark, windowDark * 1.1f, windowDark * 1.35f, c * 0.92f)
            if (c > 0.5f) gloss = 1f
        }
    }

    private fun doors(y: Float, fy: Float, px: Float) {
        val strength = 0.40f * min(1f, 0.05f / px)
        if (strength < 0.05f) return
        for (deck in 0 until if (a.windows.size > 1 && a.upperRange[1] > 0.6f) 2 else 1) {
            val z = fy * half - (a.windows.getOrElse(deck) { 0.12f } * half - a.doorTall * 0.2f)
            for (door in a.doors) frame(y - door * a.length, z, a.doorWide, a.doorTall, px, strength)
        }
        if (a.exits.isNotEmpty()) {
            val z = fy * half - a.windows.getOrElse(0) { 0.12f } * half
            for (exit in a.exits) frame(y - exit * a.length, z, 0.27f, 0.52f, px, strength * 0.8f)
        }
    }

    /** The outline of a rounded rectangle. */
    private fun frame(y: Float, z: Float, wide: Float, tall: Float, px: Float, strength: Float) {
        if (abs(y) > wide + 0.2f || abs(z) > tall + 0.2f) return
        val dx = abs(y) - wide + 0.14f; val dy = abs(z) - tall + 0.14f
        val d = sqrt(max(dx, 0f) * max(dx, 0f) + max(dy, 0f) * max(dy, 0f)) + min(max(dx, dy), 0f) - 0.14f
        // The seam shows on any paint: dark on light, light on dark.
        val c = cover(abs(d) - 0.03f, px) * strength
        if (red + green + blue > 0.35f) darken(c) else mix(0.5f, 0.5f, 0.5f, c * 0.7f)
    }

    private fun cockpit(y: Float, z: Float, fy: Float, x: Float, px: Float) {
        val h = a.height
        val from = glassFront; val to = max(glass[1] * h * 0.86f, from + 0.30f * h)
        val lower = glass[2]; val upper = glass[3]
        // The rear edge leans, and the lower edge climbs a little towards the last pane.
        val along = ((y - from) / (to - from))
        val end = to + (fy - lower) * half * glass[4] * -1f
        val bottom = lower + 0.05f * max(0f, along) * (upper - lower)
        val roof = upper - (upper - lower) * 0.26f * max(0f, along - 0.55f) / 0.45f
        val d = max(max((bottom - fy) * half, (fy - roof) * half), y - end)
        if (a.mask) {
            val mask = cover(d - 0.16f, px)
            mix(0.006f, 0.006f, 0.008f, mask)
        }
        val inside = cover(d, px)
        if (inside <= 0f) return
        mix(0.010f, 0.013f, 0.018f, inside)
        gloss = 1.6f
        // Posts between the panes: one in the middle and the others spread along the side.
        val panes = glass[5].toInt()
        val post = 0.035f * min(1f, 0.06f / px) + 0.02f
        var line = cover(abs(x) - post, px)
        for (i in 1 until panes) {
            val at = from + (end - from) * (0.12f + 0.88f * i / panes) - (fy - lower) * half * 0.25f
            line = max(line, cover(abs(y - at) - post, px))
        }
        val strength = line * inside * min(1f, 0.09f / px)
        if (a.mask) mix(0.03f, 0.03f, 0.035f, strength) else mix(livery.base, strength * 0.85f)
    }

    private fun fin(y: Float, chord: Float, z: Float, left: Boolean, px: Float) {
        set(livery.tail)
        val tx = (y - finMiddle) / a.finHeight
        val ty = (z - mesh.finRootZ) / a.finHeight
        for (layer in finLayers) layer(layer, tx, ty, px / a.finHeight, 1f)
        for (decal in fin) decal(decal, y, z, left, px)
        if (detail >= 2) hinge(chord, 0.70f, px / a.finRoot)
    }

    private fun wing(span: Float, chord: Float, left: Boolean, px: Float) {
        set(livery.wing)
        gloss = 0.55f
        val c = abs(chord)
        if (detail == 0) return
        // The leading edge is bare metal; flaps and ailerons show as fine seams.
        val m = px / 5f
        val lead = cover(c - 0.045f, m)
        if (lead > 0f) { mix(0.62f, 0.64f, 0.67f, lead * 0.8f); metal = 0.55f * lead }
        if (chord > 0f && detail >= 2) {
            hinge(c, 0.73f, m)
            if (c > 0.73f) for (at in SEAMS) line(span - at, 0.0016f, px / a.halfSpan, 0.35f)
            // The walkway outline and the wing box.
            if (c in 0.16f..0.68f) { line(c - 0.17f, 0.004f, m, 0.10f); line(c - 0.66f, 0.004f, m, 0.10f) }
        }
        // Position lights: red on the left wing, green on the right one.
        if (detail >= 2 && c < 0.13f && span > a.lightFrom) { set(if (left) 0xFF3B30 else 0x22E07A); metal = 0f; gloss = 1.6f }
    }

    private fun fan(radius: Float, around: Float) {
        // Blades swept with the radius, a pale spinner with its spiral.
        if (radius < 0.30f) {
            val spiral = abs((around + radius * 1.6f) % 1f - 0.5f)
            set(if (spiral < 0.07f && radius > 0.06f && detail >= 2) 0xE6E8EA else 0x4A4D52)
            return
        }
        val blades = 22
        val phase = (around + radius * 0.10f) * blades
        val t = phase - floor(phase)
        val shine = if (detail >= 1) 0.035f + 0.13f * t * t else 0.07f
        val k = 1f - 0.5f * max(0f, radius - 0.8f) / 0.2f
        red = shine * k; green = shine * k; blue = shine * 1.08f * k
        metal = 0.25f
        gloss = 0.4f
    }

    private fun hinge(at: Float, where: Float, px: Float) = line(at - where, 0.004f, px, 0.28f)
    private fun line(d: Float, width: Float, px: Float, strength: Float) = darken(cover(abs(d) - width / 2, px) * strength * min(1f, width / px * 1.6f))

    // endregion
    // region Livery

    private fun decal(d: PlacedDecal, y: Float, height: Float, left: Boolean, px: Float) {
        var across = if (left) y - d.y else d.rightY - y
        var up = height - d.height
        if (d.sin != 0f) {
            // The leading edge climbs in the reading direction on the left side and falls on the right one.
            val s = if (left) d.sin else -d.sin
            val along = across * d.cos + up * s
            up = up * d.cos - across * s
            across = along
        }
        if (abs(across) > d.halfWidth || abs(up) > d.halfHeight) {
            if (d.plate == null || abs(across) > d.halfWidth * 1.15f || abs(up) > d.halfHeight * 1.15f) return
        }
        d.plate?.let {
            val dx = across / d.halfWidth; val dy = up / d.halfHeight
            mix(it, cover((sqrt(dx * dx + dy * dy) - 1.14f) * d.halfHeight, px))
        }
        d.decal.sample((if (d.facing == (if (left) -1 else 1)) -across else across) / (2 * d.halfWidth) + 0.5f, 0.5f - up / (2 * d.halfHeight), px / (2 * d.halfWidth), sample)
        val alpha = sample[3]
        if (alpha <= 0f) return
        if (d.ink != null && d.fade != null) {
            // Blended before the paint, so a half covered pixel does not turn darker.
            val t = (0.5f - up / (2 * d.halfHeight)).let { it * it * (3 - 2 * it) }
            fun part(shift: Int) = LINEAR[d.ink shr shift and 255] * (1 - t) + LINEAR[d.fade shr shift and 255] * t
            mix(part(16), part(8), part(0), alpha)
        } else if (d.ink != null) mix(d.ink, alpha) else mix(sample[0], sample[1], sample[2], alpha)
    }

    private fun layers(list: Array<LiveryLayer>, x: Float, y: Float, px: Float) { for (layer in list) layer(layer, x, y, px, 1f) }

    /** [aspect] tells how much longer a unit of x is than a unit of y, so that a disc on the body stays round. */
    private fun layer(l: LiveryLayer, x: Float, y: Float, px: Float, aspect: Float) {
        if (x < l.from || x > l.to || y < l.low || y > l.high) return
        val p = l.p
        fun q(i: Int) = if (i < p.size) p[i] else 0f
        // The distance is measured across the edge: a steep curve would otherwise look jagged.
        val c = when (l.shape) {
            LiveryShape.FILL -> 1f
            LiveryShape.BELOW, LiveryShape.ABOVE -> {
                val slope = (q(1) + 2 * q(2) * x) / aspect
                val d = (y - (p[0] + q(1) * x + q(2) * x * x)) / sqrt(1 + slope * slope)
                cover(if (l.shape == LiveryShape.BELOW) d else -d, px)
            }
            LiveryShape.AFT, LiveryShape.FORE -> {
                val slope = (q(1) + 2 * q(2) * y) * aspect
                val d = (p[0] + q(1) * y + q(2) * y * y - x) * aspect / sqrt(1 + slope * slope)
                cover(if (l.shape == LiveryShape.AFT) d else -d, px)
            }
            LiveryShape.BAND -> {
                val slope = (q(2) + 2 * q(3) * x) / aspect
                val width = if (p.size > 4) p[1] + (p[4] - p[1]) * ((x - l.from) / (l.to - l.from)) else p[1]
                cover(abs(y - (p[0] + q(2) * x + q(3) * x * x)) / sqrt(1 + slope * slope) - width / 2, px)
            }
            LiveryShape.POST -> {
                val slope = (q(2) + 2 * q(3) * y) * aspect
                cover((abs(x - (p[0] + q(2) * y + q(3) * y * y)) - p[1] / 2) * aspect / sqrt(1 + slope * slope), px)
            }
            LiveryShape.WAVE -> cover(y - (p[0] + p[1] * sin((x / p[2] + q(3)) * 2 * PI.toFloat()) + q(4) * x), px)
            LiveryShape.DISC -> { val dx = (x - p[0]) * aspect; val dy = y - p[1]; cover(sqrt(dx * dx + dy * dy) - p[2], px) }
            LiveryShape.RING -> { val dx = (x - p[0]) * aspect; val dy = y - p[1]; cover(abs(sqrt(dx * dx + dy * dy) - p[2]) - p[3] / 2, px) }
            LiveryShape.POLY -> polygon(l, x, y, px, aspect)
            LiveryShape.FADE -> { val t = (((if (q(2) > 0f) y else x) - p[0]) / (p[1] - p[0])).coerceIn(0f, 1f); t * t * (3 - 2 * t) }
            LiveryShape.STRIPES -> { val s = (x * aspect + y * p[2]) / sqrt(1 + p[2] * p[2]) / p[0] + q(3); val t = abs(s - floor(s) - 0.5f); cover((t - p[1] / 2) * p[0], px) }
            LiveryShape.DOTS -> {
                val gx = x * aspect / p[0]; val row = floor(y / p[0])
                val sx = gx + if (row.toInt() and 1 == 0) 0f else 0.5f
                val dx = (sx - floor(sx) - 0.5f) * p[0]; val dy = y - (row + 0.5f) * p[0]
                val shrink = if (p.size > 3) 1 - ((x - p[2]) / (p[3] - p[2])).coerceIn(0f, 1f) else 1f
                if (shrink <= 0.02f) 0f else cover(sqrt(dx * dx + dy * dy) - p[1] * shrink, px)
            }
            LiveryShape.MOSAIC -> {
                val gx = x * aspect / p[0]; val gy = y / p[0]
                val cx = floor(gx); val cy = floor(gy)
                val upper = if (gx - cx + gy - cy > 1) 1 else 0
                val hash = (cx.toInt() * 73 + cy.toInt() * 151 + upper * 37) and 0x7fffffff
                (hash % 7) / 6f * p[1]
            }
            LiveryShape.CHECK -> if ((floor(x * aspect / p[0]).toInt() + floor(y / p[0]).toInt()) and 1 == 0) 1f else 0f
        }
        if (c > 0f) mix(l.color, c * l.alpha)
    }

    /** Looks only at the edges near the sample's column: a long smooth shape has many, and every point of the body asks. */
    private fun polygon(l: LiveryLayer, x: Float, y: Float, px: Float, aspect: Float): Float {
        val reach = px * 0.5f
        val across = reach / aspect
        if (x < l.left - across || x > l.right + across || y < l.bottom - reach || y > l.top + reach) return 0f
        val p = l.p
        // A sample wider than a column would miss edges that lie further away.
        val near = if (across <= l.column) l.edges[((x - l.left) / l.column).toInt().coerceIn(0, LiveryLayer.COLUMNS - 1)] else null
        val count = near?.size ?: (p.size / 2)
        var inside = false
        var gap = Float.MAX_VALUE
        for (n in 0 until count) {
            val i = near?.get(n) ?: (n * 2)
            val j = if (i == 0) p.size - 2 else i - 2
            val ax = p[i]; val ay = p[i + 1]; val bx = p[j]; val by = p[j + 1]
            if ((ax > x) != (bx > x) && y < (by - ay) * (x - ax) / (bx - ax) + ay) inside = !inside
            if (min(ax, bx) - across <= x && x <= max(ax, bx) + across && min(ay, by) - reach <= y && y <= max(ay, by) + reach) {
                val ex = (bx - ax) * aspect; val ey = by - ay
                val rx = (ax - x) * aspect; val ry = ay - y
                val t = (-(rx * ex + ry * ey) / (ex * ex + ey * ey).coerceAtLeast(1e-9f)).coerceIn(0f, 1f)
                val dx = rx + ex * t; val dy = ry + ey * t
                gap = min(gap, dx * dx + dy * dy)
            }
        }
        if (gap >= reach * reach) return if (inside) 1f else 0f
        return cover(if (inside) -sqrt(gap) else sqrt(gap), px)
    }

    // endregion

    companion object {
        private val SEAMS = floatArrayOf(0.30f, 0.52f, 0.74f, 0.90f)

        /** Share of a sample of size [px] that lies inside a shape whose edge is [d] away; negative is inside. */
        fun cover(d: Float, px: Float): Float = (0.5f - d / px).coerceIn(0f, 1f)

        /** Middle of the fin at its foot, moved aft with the sweep, so that a mark placed at x = 0 sits in the middle of the fin at half height. */
        fun finMiddle(a: AircraftAirframe): Float {
            val sweep = tan(a.finSweep * PI.toFloat() / 180) * a.finHeight
            return a.finRootY + sweep * 0.5f + (a.finRoot + a.finTip) / 4
        }

        /** Height on the body, as an arc from its middle, of a level given as a share of the half height. */
        fun arc(a: AircraftAirframe, level: Float): Float = asin(level.coerceIn(-1f, 1f)) * a.height / 2
    }
}

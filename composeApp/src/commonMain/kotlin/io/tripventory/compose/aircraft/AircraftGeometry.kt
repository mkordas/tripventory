package io.tripventory.compose.aircraft

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Builds the mesh of an airframe from its parameters. Pure mathematics: the same airframe and detail always give the same mesh. */
internal object AircraftGeometry {
    fun build(airframe: AircraftAirframe, detail: Int): AircraftMesh = Builder(airframe, detail.coerceIn(0, 3)).build()

    private const val RAD = (PI / 180).toFloat()

    private fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Rises fast from 0 and arrives flat at 1. */
    private fun eased(x: Float): Float { val s = 1 - x.coerceIn(0f, 1f); return 1 - s * s }

    /** The outline of the body at one station: half width, upper and lower edge. */
    class Section(var half: Float = 0f, var top: Float = 0f, var bottom: Float = 0f, var crown: Float = 0f, var crownWidth: Float = 1f)

    fun section(a: AircraftAirframe, y: Float, into: Section): Section {
        val h = a.height / 2
        val noseLength = a.nose * a.height
        val coneLength = a.cone * a.height
        val tipZ = a.noseDrop * h
        val lines = a.lines
        var top = h
        var bottom = -h
        var half = a.width / 2
        if (y < noseLength) {
            val e = eased(y / noseLength)
            if (lines.isEmpty()) {
                top = tipZ + (h - tipZ) * e.pow(a.noseTop)
                bottom = tipZ - (h + tipZ) * e.pow(a.noseBelow)
                half *= e.pow(0.56f)
            }
            // The crown breaks where the windscreen stands on the nose, so its foot follows from the cockpit glass.
            if (a.brow > 0f) {
                val measured = lines.isNotEmpty()
                val foot = (if (measured) lines[0] else a.glass[0]) * a.height
                val z = (if (measured) lines[1] else a.glass[2]) * h
                val broken = if (y < foot) tipZ + (z - tipZ) * (y / foot).pow(if (measured) 0.55f else 0.62f)
                else z + (h - z) * (1 - (1 - (y - foot) / (noseLength - foot)).coerceIn(0f, 1f).pow(if (measured) lines[2] else 1.8f))
                top += (broken - top) * if (measured) 1f else a.brow
            }
        }
        if (lines.isNotEmpty()) {
            bottom = tipZ - (h + tipZ) * eased(y / (lines[3] * a.height)).pow(a.noseBelow)
            half *= eased(y / (lines[4] * a.height)).pow(lines[5])
        }
        val coneAt = a.length - coneLength
        if (y > coneAt) {
            val s = ((y - coneAt) / coneLength).coerceIn(0f, 1f)
            val endZ = a.coneRise * h
            val r = a.coneEnd * h
            if (lines.isEmpty()) {
                top = h - (h - endZ - r) * s.pow(2.4f)
                bottom = -h + (h + endZ - r) * (s.pow(1.55f) * 0.9f + 0.1f * s)
                half *= 1 - (1 - a.coneEnd) * s.pow(1.75f)
            } else {
                top = h - (h - endZ - r) * s.pow(lines[6])
                // A nearly straight keel still leaves the belly in a curve.
                bottom = -h + (h + endZ - r) * (if (lines[7] < 1.3f) (sqrt(s * s + 0.0144f) - 0.12f) / 0.887f else s).pow(lines[7])
                half *= 1 - (1 - lines[9]) * s.pow(lines[8])
            }
            // The last metre closes round.
            val close = ((a.length - y) / (r * 1.2f)).coerceIn(0f, 1f)
            val round = sqrt(1 - (1 - close) * (1 - close)).coerceAtLeast(0.05f)
            val mid = (top + bottom) / 2
            top = mid + (top - mid) * round
            bottom = mid + (bottom - mid) * round
            half *= round
        }
        // The fairing between the body and a wing that passes below or above it.
        if (a.fairing > 0f) {
            val from = a.length * a.wingAt - a.rootChord * 0.22f
            val to = a.length * a.wingAt + a.rootChord * 1.28f
            val swell = smooth(from, from + a.rootChord * 0.5f, y) * (1 - smooth(to - a.rootChord * 0.55f, to, y))
            if (a.wingZ > 0.4f) top += a.fairing * h * swell else bottom -= a.fairing * h * swell
        }
        into.crown = 0f
        into.crownWidth = 1f
        if (a.hump.isNotEmpty()) {
            val (rise, wide, from, to) = a.hump
            val ramp = a.hump[4]
            val s = y / a.length
            into.crown = rise * h * smooth(from, from + ramp * 0.62f, s) * (1 - smooth(to - ramp, to, s))
            into.crownWidth = wide
        }
        into.half = half
        into.top = top
        into.bottom = bottom
        return into
    }

    /** How far behind the nose the crown reaches the height [z]. */
    fun crown(a: AircraftAirframe, z: Float): Float {
        val probe = Section()
        var low = 0f; var high = a.nose * a.height
        repeat(16) {
            val y = (low + high) / 2
            section(a, y, probe)
            if (probe.top + probe.crown < z) low = y else high = y
        }
        return high
    }

    private class Builder(private val a: AircraftAirframe, private val detail: Int) {
        private var v = FloatArray(4_096 * AircraftMesh.STRIDE)
        private var vertexCount = 0
        private var index = ShortArray(12_288)
        private var parts = ByteArray(4_096)
        private var triangles = 0
        private val h = a.height / 2
        private val probe = Section()
        private val hubs = ArrayList<Float>()

        private fun pick(vararg n: Int) = n[detail]

        fun build(): AircraftMesh {
            if (a.finOnly) {
                fin()
                return mesh(vertexCount)
            }
            body()
            if (a.pods > 0f) both(::pod)
            both(::wing)
            if (detail >= 2) both(::tracks)
            if (a.stabSpan > 0f) both(::stab)
            fin()
            if (detail >= 1 && a.highTail && a.fins == 1) bullet()
            for (engine in a.engines) engine(engine)
            if (a.strut || a.fixedGear) both(::undercarriage)
            // Blades come last, so a turning propeller only touches the end of the buffer.
            val bladeStart = vertexCount
            for (engine in a.engines) if (engine.blades > 0) blades(engine)
            return mesh(bladeStart)
        }

        private fun mesh(bladeStart: Int): AircraftMesh {
            val hubCount = hubs.size / 4
            return AircraftMesh(a, detail, v.copyOf(vertexCount * AircraftMesh.STRIDE), index.copyOf(triangles * 3), parts.copyOf(triangles),
                hubs.toFloatArray(), bladeStart, if (hubCount == 0) 0 else (vertexCount - bladeStart) / hubCount, finBase())
        }

        // region Buffers

        private fun vertex(x: Float, y: Float, z: Float, u: Float, vv: Float, w: Float, shade: Float = 1f): Int {
            val o = vertexCount * AircraftMesh.STRIDE
            if (o + AircraftMesh.STRIDE > v.size) v = v.copyOf(v.size * 2)
            v[o] = x; v[o + 1] = y; v[o + 2] = z
            v[o + 6] = u; v[o + 7] = vv; v[o + 8] = w; v[o + 9] = shade
            return vertexCount++
        }

        private fun triangle(p: Int, q: Int, r: Int, part: Int) {
            if (p == q || q == r || p == r) return
            if (triangles * 3 + 3 > index.size) index = index.copyOf(index.size * 2)
            if (triangles + 1 > parts.size) parts = parts.copyOf(parts.size * 2)
            index[triangles * 3] = p.toShort(); index[triangles * 3 + 1] = q.toShort(); index[triangles * 3 + 2] = r.toShort()
            parts[triangles++] = part.toByte()
        }

        /**
         * Joins [rows] × [columns] vertices, starting at [start], and gives them smooth normals. [flip] turns the outside of the sheet over.
         * [closed]: the last column joins the first one and shares its normal.
         */
        private fun sheet(start: Int, rows: Int, columns: Int, flip: Boolean, closed: Boolean, part: (Int, Int) -> Int) {
            fun at(r: Int, c: Int) = start + r * columns + c
            for (r in 0 until rows - 1) for (c in 0 until columns - 1) {
                val p = at(r, c); val q = at(r + 1, c); val s = at(r + 1, c + 1); val t = at(r, c + 1)
                val kind = part(r, c)
                if (flip) { triangle(p, s, q, kind); triangle(p, t, s, kind) } else { triangle(p, q, s, kind); triangle(p, s, t, kind) }
            }
            for (r in 0 until rows) for (c in 0 until columns) {
                val left = if (c > 0) c - 1 else if (closed) columns - 2 else 0
                val right = if (c < columns - 1) c + 1 else if (closed) 1 else columns - 1
                normal(at(r, c), at(max(r - 1, 0), c), at(min(r + 1, rows - 1), c), at(r, left), at(r, right), flip)
            }
        }

        private fun normal(i: Int, before: Int, after: Int, left: Int, right: Int, flip: Boolean) {
            val s = AircraftMesh.STRIDE
            val ax = v[after * s] - v[before * s]; val ay = v[after * s + 1] - v[before * s + 1]; val az = v[after * s + 2] - v[before * s + 2]
            val bx = v[right * s] - v[left * s]; val by = v[right * s + 1] - v[left * s + 1]; val bz = v[right * s + 2] - v[left * s + 2]
            var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l < 1e-9f) return
            val k = (if (flip) -1 else 1) / l
            nx *= k; ny *= k; nz *= k
            v[i * s + 3] = nx; v[i * s + 4] = ny; v[i * s + 5] = nz
        }

        private fun both(part: (Float) -> Unit) { part(1f); part(-1f) }
        private fun side(x: Float) = if (x < 0) AircraftPart.LEFT else 0

        // endregion
        // region Body

        private fun body() {
            val around = pick(8, 16, 28, 44)
            val noseStations = pick(3, 6, 11, 18)
            val middle = pick(2, 5, 10, 16)
            val coneStations = pick(3, 6, 10, 16)
            val noseEnd = a.nose * a.height
            val coneAt = a.length - a.cone * a.height
            val ys = ArrayList<Float>()
            // Quadratic steps: close together where the nose is round.
            for (i in 0..noseStations) ys += noseEnd * (i.toFloat() / noseStations).pow(1.9f)
            // The break below the windscreen must be a station of its own.
            if (detail >= 1 && a.lines.isNotEmpty()) (a.lines[0] * a.height).let { foot -> ys[ys.indices.drop(1).minBy { abs(ys[it] - foot) }] = foot }
            for (i in 1..middle) ys += noseEnd + (coneAt - noseEnd) * i / middle
            for (i in 1..coneStations) ys += coneAt + (a.length - coneAt) * (1 - (1 - i.toFloat() / coneStations).pow(1.25f))
            val start = vertexCount
            for (y in ys) {
                val s = section(a, y, probe)
                val mid = bodyMiddle(s)
                for (c in 0..around) {
                    // From the crown over the right side to the keel and back over the left side.
                    val angle = PI.toFloat() * 2 * c / around
                    val up = cos(angle)
                    var x = sin(angle) * s.half
                    var z = mid + (if (up > 0) (s.top - mid) * up else (mid - s.bottom) * up)
                    if (s.crown > 0f && up > 0) {
                        z += s.crown * up.pow(0.8f)
                        x *= 1 + (s.crownWidth - 1) * smooth(0.12f, 0.75f, up) * min(1f, s.crown / (a.hump[0] * h))
                    }
                    vertex(x, y, z, y, 1 - 2 * abs(angle / PI.toFloat() - if (angle > PI) 2 else 0), z, bodyShade(y, z, abs(x)))
                }
            }
            sheet(start, ys.size, around + 1, flip = true, closed = true) { _, c -> AircraftPart.BODY or if (c >= around / 2) AircraftPart.LEFT else 0 }
        }

        private fun bodyMiddle(s: Section) = (s.top + s.bottom) / 2

        /** Darker where the wing meets the body; cheap occlusion that needs no second pass. */
        private fun bodyShade(y: Float, z: Float, x: Float): Float {
            val chord = (y - a.length * a.wingAt) / a.rootChord
            if (chord < -0.15f || chord > 1.15f || x < a.width * 0.2f) return 1f
            val along = smooth(-0.15f, 0.1f, chord) * (1 - smooth(0.9f, 1.15f, chord))
            val near = 1 - (abs(z - a.wingZ * h) / (h * 0.55f)).coerceAtMost(1f)
            return 1 - 0.30f * along * near
        }

        private fun top(y: Float): Float = section(a, y.coerceIn(0f, a.length), probe).let { it.top + it.crown }
        private fun middle(y: Float): Float = bodyMiddle(section(a, y.coerceIn(0f, a.length), probe))
        private fun half(y: Float): Float = section(a, y.coerceIn(0f, a.length), probe).half

        /** The fin stands in the body, so its foot is never seen from outside. */
        private fun finBase(): Float = top(a.finRootY + a.finRoot * 0.45f) - h * 0.10f

        /** Bulges at the side of a high-wing aircraft that hold its wheels. */
        private fun pod(side: Float) {
            val rows = pick(5, 7, 10, 12)
            val columns = pick(5, 7, 9, 11)
            val centre = a.length * a.wingAt + a.rootChord * 0.55f
            val long = a.pods * a.height
            val start = vertexCount
            for (r in 0 until rows) {
                val t = -1 + 2f * r / (rows - 1)
                val fat = (1 - t * t).coerceAtLeast(0f).pow(0.42f)
                val y = centre + t * long
                for (c in 0 until columns) {
                    val angle = PI.toFloat() * (1.12f * c / (columns - 1) - 0.10f)
                    val x = a.width * 0.24f + sin(angle) * a.width * 0.42f * fat
                    val z = -h * 0.66f - cos(angle) * h * 0.40f * fat
                    vertex(x * side, y, z, y, -0.7f, z, 0.93f)
                }
            }
            sheet(start, rows, columns, flip = side < 0, closed = false) { _, _ -> AircraftPart.BODY or side(side) }
        }

        /**
         * A slender body around the line from [from] to [to], [wide] and [tall] at its thickest place, which lies a little ahead of the middle.
         * [mark] writes the part coordinates of a vertex.
         */
        private inline fun spindle(x: Float, from: Float, to: Float, fromZ: Float, toZ: Float, wide: Float, tall: Float, part: Int, mark: (y: Float, z: Float) -> Triple<Float, Float, Float>) {
            val rows = pick(3, 4, 5, 8)
            val around = pick(4, 4, 6, 8)
            val start = vertexCount
            for (r in 0..rows) {
                val t = r.toFloat() / rows
                val fat = sin(PI.toFloat() * t.pow(0.85f)).coerceAtLeast(0.02f).pow(0.7f)
                val y = from + (to - from) * t
                for (c in 0..around) {
                    val angle = PI.toFloat() * 2 * c / around
                    val z = fromZ + (toZ - fromZ) * t + cos(angle) * tall * fat
                    val (u, v, w) = mark(y, z)
                    vertex(x + sin(angle) * wide * fat, y, z, u, v, w, 0.9f)
                }
            }
            sheet(start, rows + 1, around + 1, flip = true, closed = true) { _, c -> part or if (c >= around / 2) AircraftPart.LEFT else 0 }
        }

        /** The fairing where a high tailplane crosses the fin. */
        private fun bullet() {
            val z = finBase() + a.finHeight * a.stabZ
            val y = a.finRootY + tan(a.finSweep * RAD) * a.finHeight * a.stabZ
            spindle(0f, y - a.stabRoot * 0.32f, y + a.stabRoot * 1.12f, z, z, a.stabRoot * 0.055f, a.stabRoot * 0.065f, AircraftPart.FIN) { py, pz -> Triple(py, 0.5f, pz) }
        }

        // endregion
        // region Wing

        /** The fairings of the flap tracks: each hangs below the rear of the wing and reaches past its trailing edge. */
        private fun tracks(side: Float) {
            for (i in 0 until a.tracks) {
                val at = 0.24f + 0.44f * (i + 0.5f) / a.tracks
                val x = at * a.halfSpan
                val chord = chord(x)
                val z = wingZ(x)
                spindle(x * side, lead(x) + chord * 0.50f, lead(x) + chord * 1.17f, z - chord * 0.045f, z - chord * 0.010f, chord * 0.038f, chord * 0.052f, AircraftPart.WING) { _, _ -> Triple(at, -0.5f, 0f) }
            }
        }

        private class Station(val x: Float, val y: Float, val z: Float, val chord: Float, val thick: Float, /** Lean of the section from flat (0) to upright (1.57). */ val lean: Float = 0f)

        private fun lead(x: Float): Float {
            val root = a.width * 0.30f
            val kink = a.kinkAt * a.halfSpan
            val inner = min(x, kink) - root
            return a.length * a.wingAt + tan(a.sweep * RAD) * inner + tan(a.outerSweep * RAD) * max(0f, x - kink)
        }

        private fun chord(x: Float): Float {
            val root = a.width * 0.30f
            val kink = a.kinkAt * a.halfSpan
            return if (x < kink) a.rootChord + (a.kinkChord - a.rootChord) * ((x - root) / (kink - root)).coerceAtLeast(0f)
            else a.kinkChord + (a.tipChord - a.kinkChord) * (x - kink) / (a.halfSpan - kink)
        }

        private fun wingZ(x: Float): Float {
            val out = x - a.width * 0.30f
            return a.wingZ * h + tan(a.dihedral * RAD) * out + a.flex * out * out / a.halfSpan
        }

        private fun wingStation(x: Float, scale: Float = 1f) =
            Station(x, lead(x) + chord(x) * (1 - scale) * 0.75f, wingZ(x), chord(x) * scale, a.wingDepth * (1.18f - 0.45f * x / a.halfSpan))

        private fun wing(side: Float) {
            val root = a.width * 0.30f
            val half = a.halfSpan
            val spans = pick(2, 5, 9, 14)
            val stations = ArrayList<Station>()
            val end = when (a.tip) {
                AircraftTip.RAKED, AircraftTip.CURVED -> half * (1 - 0.075f)
                AircraftTip.SHARKLET, AircraftTip.BLENDED, AircraftTip.SPLIT, AircraftTip.FEATHER -> half - a.tipSize * 0.30f
                AircraftTip.CANTED, AircraftTip.TWIN -> half - a.tipSize * 0.22f
                else -> half
            }
            for (i in 0..spans) {
                val x = root + (end - root) * i / spans
                stations += wingStation(x)
            }
            // The kink must be a station of its own; otherwise coarse meshes cut its corner.
            val kink = a.kinkAt * half
            if (stations.none { abs(it.x - kink) < 0.02f * half }) {
                stations += wingStation(kink)
                stations.sortBy { it.x }
            }
            if (a.tip == AircraftTip.NONE || a.tip == AircraftTip.FENCE) stations += wingStation(end + 0.10f, 0.72f).let { Station(it.x, it.y, it.z, it.chord, it.thick * 0.3f) }
            foil(stations, side, AircraftPart.WING, half)
            tip(stations.last(), side)
        }

        /** A sheet around the sections of [stations], from the trailing edge over the upper side to the lower side. */
        private fun foil(stations: List<Station>, side: Float, part: Int, half: Float, height: Boolean = false, down: Boolean = false) {
            val cuts = when (detail) { 0 -> CHORD_0; 1 -> CHORD_1; 2 -> CHORD_2; else -> CHORD_3 }
            val columns = cuts.size * 2 - 1
            val start = vertexCount
            stations.forEachIndexed { row, s ->
                val nx = -sin(s.lean); val nz = cos(s.lean)
                for (c in 0 until columns) {
                    val upper = c < cuts.size
                    val at = cuts[if (upper) cuts.size - 1 - c else c - cuts.size + 1]
                    val t = 5 * s.thick * (0.2969f * sqrt(at) - 0.126f * at - 0.3516f * at * at + 0.2843f * at * at * at - 0.1036f * at * at * at * at)
                    val camber = 0.05f * s.thick / 0.12f * at * (1 - at)
                    val off = s.chord * (if (upper) camber + t else camber - t * 0.82f)
                    val shade = if (part == AircraftPart.WING) 1 - 0.32f * (1 - smooth(a.width * 0.34f, a.width * 0.34f + a.height * 0.7f, s.x)) else 1f
                    vertex((s.x + nx * off) * side, s.y + at * s.chord, s.z + nz * off,
                        if (height) row.toFloat() / (stations.size - 1) * (if (down) -1 else 1) else s.x / half, if (upper) at + 0.001f else -at - 0.001f, s.y + at * s.chord, shade)
                }
            }
            sheet(start, stations.size, columns, flip = side < 0, closed = false) { _, _ -> part or side(side) }
            // The end of the foil is closed by a fan, so a thick tip is never open.
            val last = start + (stations.size - 1) * columns
            for (c in 1 until columns / 2) {
                val p = last + c - 1; val q = last + c; val r = last + columns - 1 - c; val t = last + columns - c
                if (side > 0) { triangle(p, r, q, part or side(side)); triangle(p, t, r, part or side(side)) }
                else { triangle(p, q, r, part or side(side)); triangle(p, r, t, part or side(side)) }
            }
        }

        private fun tip(end: Station, side: Float) {
            val size = a.tipSize
            val steps = pick(2, 3, 6, 9)
            fun path(down: Boolean, points: (Float) -> Station) = foil(List(steps + 1) { points(it.toFloat() / steps) }, side, AircraftPart.TIP, 1f, height = true, down = down)
            /** Bends from the plane of the wing to [upright] degrees within the first part of the way. */
            fun blended(rise: Float, out: Float, upright: Float, back: Float, last: Float, from: Station = end, chordAt: Float = 1f, bend: Float = 0.4f) {
                val lean = upright * RAD
                path(rise < 0) { t ->
                    val turned = smooth(0f, bend, t)
                    Station(from.x + out * (t + 0.45f * sin(PI.toFloat() * min(1f, t)) * (1 - bend) * 0.4f), from.y + from.chord * (1 - chordAt) + back * t.pow(1.15f),
                        from.z + rise * (if (rise > 0) t.pow(1.35f) else t), from.chord * chordAt * (1 - t) + last * t, from.thick * 0.75f, lean * turned)
                }
            }
            when (a.tip) {
                AircraftTip.NONE -> Unit
                AircraftTip.FENCE -> {
                    val s = Station(end.x, end.y - end.chord * 0.05f, end.z, end.chord * 1.15f, 0.06f, 80 * RAD)
                    blended(size * 0.55f, 0.06f, 86f, size * 0.62f, end.chord * 0.42f, s, bend = 0.01f)
                    blended(-size * 0.45f, 0.06f, 94f, size * 0.55f, end.chord * 0.40f, s, bend = 0.01f)
                }
                AircraftTip.SHARKLET -> blended(size, size * 0.30f, 76f, size * 0.95f, end.chord * 0.34f)
                AircraftTip.BLENDED -> blended(size, size * 0.30f, 74f, size * 0.74f, end.chord * 0.36f)
                AircraftTip.SPLIT -> {
                    blended(size, size * 0.30f, 74f, size * 1.0f, end.chord * 0.24f)
                    blended(-size * 0.40f, size * 0.24f, 128f, size * 0.62f, end.chord * 0.12f, chordAt = 0.72f, bend = 0.1f)
                }
                AircraftTip.FEATHER -> {
                    blended(size, size * 0.30f, 70f, size * 0.82f, end.chord * 0.30f)
                    blended(-size * 0.44f, size * 0.34f, 126f, size * 0.60f, end.chord * 0.22f, chordAt = 0.74f, bend = 0.05f)
                }
                AircraftTip.CANTED -> blended(size, size * 0.24f, 72f, size * 0.98f, end.chord * 0.36f, bend = 0.12f)
                AircraftTip.TWIN -> {
                    blended(size, size * 0.24f, 72f, size * 0.95f, end.chord * 0.36f, bend = 0.08f)
                    blended(-size * 0.34f, size * 0.12f, 118f, size * 0.30f, end.chord * 0.25f, chordAt = 0.55f, bend = 0.05f)
                }
                AircraftTip.RAKED -> rakedTip(end, side, steps, 0f)
                AircraftTip.CURVED -> rakedTip(end, side, steps, a.tipSize)
            }
        }

        private fun rakedTip(end: Station, side: Float, steps: Int, rise: Float) {
            val out = a.halfSpan - end.x
            foil(List(steps + 1) {
                val t = it.toFloat() / steps
                Station(end.x + out * (if (rise > 0f) t - 0.12f * t * t else t), end.y + out * (tan(a.sweep * RAD) * t + 1.0f * t * t),
                    end.z + tan(a.dihedral * RAD) * out * t + a.flex * out * t + rise * t.pow(2.1f), end.chord * (1 - 0.86f * t.pow(1.35f)), end.thick * 0.8f, if (rise > 0f) 62 * RAD * t * t else 0f)
            }, side, AircraftPart.TIP, 1f, height = true)
        }

        // endregion
        // region Tail

        private fun stab(side: Float) {
            val finZ = finBase()
            val high = a.stabZ > 0f
            val rootY = if (high) a.finRootY + tan(a.finSweep * RAD) * a.finHeight * a.stabZ + (if (a.stabZ > 0.9f) -a.stabRoot * 0.12f else 0f) else a.length * a.stabAt
            val rootZ = if (high) finZ + a.finHeight * a.stabZ else middle(rootY + a.stabRoot * 0.5f) + h * 0.12f
            val rootX = if (high) 0f else half(rootY + a.stabRoot * 0.6f) * 0.5f
            val steps = pick(2, 2, 4, 6)
            val stations = List(steps + 1) {
                val t = it.toFloat() / steps
                val x = rootX + (a.stabSpan / 2 - rootX) * t
                Station(x, rootY + tan(a.stabSweep * RAD) * (x - rootX), rootZ + tan(a.stabDihedral * RAD) * (x - rootX), a.stabRoot + (a.stabTip - a.stabRoot) * t, 0.10f)
            }
            val last = stations.last()
            foil(stations + Station(last.x + 0.08f, last.y + last.chord * 0.2f, last.z, last.chord * 0.7f, 0.03f), side, AircraftPart.STAB, a.stabSpan / 2)
            if (a.fins >= 2) upright(rootX + (a.stabSpan / 2 - rootX) * (if (a.fins == 3) 0.92f else 1f), last.y - (a.finRoot - last.chord) * 0.5f, last.z - a.finHeight * 0.42f, side)
        }

        private fun fin() {
            if (a.fins == 1 || a.fins == 3) upright(0f, a.finRootY, finBase(), 0f)
        }

        /** Both skins of a fin. The trailing edge follows from the two chords, and the fillet lies ahead of the root. */
        private fun upright(x: Float, y: Float, z: Float, twin: Float) {
            val steps = pick(3, 5, 8, 12)
            val cuts = when (detail) { 0 -> CHORD_0; 1 -> CHORD_1; 2 -> CHORD_2; else -> CHORD_3 }
            val fillet = a.dorsal.takeIf { it.isNotEmpty() && twin == 0f }
            // The leading edge turns into the top in a curve, which needs rows of its own.
            val curved = detail >= 2 && twin == 0f && !a.highTail
            val heights = (0..steps).map { it.toFloat() / steps }.let { if (curved) it.filter { t -> t < 0.90f } + CORNER else it }
            for (skin in floatArrayOf(1f, -1f)) {
                val start = vertexCount
                for (r in 0..heights.size) {
                    val t = heights[min(r, heights.size - 1)]
                    val closing = r == heights.size
                    val height = a.finHeight * t
                    var from = y + tan(a.finSweep * RAD) * height
                    var chord = a.finRoot + (a.finTip - a.finRoot) * t
                    if (fillet != null && height < fillet[1]) {
                        val more = fillet[0] * (1 - height / fillet[1]).pow(fillet.getOrElse(2) { 1.7f })
                        from -= more
                        chord += more
                    }
                    val corner = if (curved) ((t - 0.92f) / 0.08f).coerceAtLeast(0f).let { it * it * chord * 0.26f } else 0f
                    from += corner
                    chord -= corner
                    if (closing) { from += chord * 0.12f; chord *= 0.84f }
                    for (at in cuts) {
                        val c = at
                        val fat = 5 * 0.10f * (0.2969f * sqrt(c) - 0.126f * c - 0.3516f * c * c + 0.2843f * c * c * c - 0.1036f * c * c * c * c) * min(chord, a.finRoot)
                        val px = x * (if (twin < 0) -1 else 1) + skin * (if (closing) 0f else fat)
                        val pz = z + height + if (closing) 0.10f else 0f
                        vertex(px, from + chord * c, pz, from + chord * c, c, pz, if (twin == 0f) 0.82f + 0.18f * smooth(0f, 0.22f, t) else 1f)
                    }
                }
                sheet(start, heights.size + 1, cuts.size, flip = skin > 0, closed = false) { _, _ -> AircraftPart.FIN or side(skin) }
            }
        }

        // endregion
        // region Engines

        private class Axis(val x: Float, val y: Float, val z: Float)

        /** Middle of the intake of an engine on the right side. */
        private fun axis(e: AircraftEngine): Axis = when (e.mount) {
            AircraftMount.WING, AircraftMount.OVERWING -> {
                val x = e.at * a.halfSpan
                Axis(x, lead(x) - e.length * e.ahead, wingZ(x) - e.diameter * e.drop)
            }
            AircraftMount.BOX -> { val x = e.at * a.halfSpan; Axis(x, a.length * a.wingAt + a.rootChord * e.ahead, wingZ(x) - e.diameter * e.drop) }
            AircraftMount.REAR -> { val y = a.length * e.at; Axis(half(y + e.length * 0.5f) + e.diameter * (0.62f + e.ahead), y, middle(y + e.length * 0.4f) + h * e.drop) }
            AircraftMount.FIN -> Axis(0f, a.length * e.at, finBase() + e.diameter * (0.5f + e.drop))
            AircraftMount.DUCT -> Axis(0f, a.length * e.at, top(a.length * e.at) + e.diameter * e.drop)
            AircraftMount.ROOF -> Axis(0f, a.length * e.at, top(a.length * e.at) + e.diameter * e.drop)
            AircraftMount.NOSE -> Axis(0f, 0f, a.noseDrop * h)
        }

        private fun engine(e: AircraftEngine) {
            val at = axis(e)
            val twin = e.mount == AircraftMount.WING || e.mount == AircraftMount.REAR || e.mount == AircraftMount.OVERWING || e.mount == AircraftMount.BOX
            for (side in if (twin) floatArrayOf(1f, -1f) else floatArrayOf(1f)) {
                val x = at.x * side
                when {
                    e.mount == AircraftMount.NOSE -> Unit
                    e.blades > 0 -> propNacelle(e, x, at.y, at.z, side)
                    e.mount == AircraftMount.BOX -> box(e, x, at.y, at.z, side)
                    e.mount == AircraftMount.DUCT -> duct(e, at)
                    else -> nacelle(e, x, at.y, at.z, side)
                }
                if (e.mount == AircraftMount.WING && e.blades == 0) pylon(e, x, at.y, at.z, side)
                if (e.mount == AircraftMount.REAR) rearPylon(e, at, side)
                if (e.mount == AircraftMount.ROOF) roofPylon(e, at)
            }
        }

        /** Turns a profile of (along, radius) pairs around the axis. */
        private fun turned(profile: FloatArray, e: AircraftEngine, x: Float, y: Float, z: Float, side: Float, part: Int, inward: Boolean = false, saw: Float = 0f, around: Int = pick(6, 10, 18, 28)) {
            val n = if (saw > 0f && detail >= 2) around / 4 * 4 else around
            val rows = profile.size / 2
            val start = vertexCount
            for (r in 0 until rows) for (c in 0..n) {
                val angle = PI.toFloat() * 2 * c / n
                val radius = profile[r * 2 + 1] * e.diameter / 2
                var dz = cos(angle) * radius
                if (e.flat && dz < 0) dz *= 0.86f
                val tooth = if (saw > 0f && r == rows - 1 && c % 2 == 0) saw * e.length else 0f
                vertex(x + sin(angle) * radius, y + profile[r * 2] * e.length + tooth, z + dz, profile[r * 2], c.toFloat() / n, dz / (e.diameter / 2),
                    if (inward) 0.55f else 0.92f + 0.08f * cos(angle).coerceAtMost(0f))
            }
            sheet(start, rows, n + 1, flip = !inward, closed = true) { _, _ -> part or side(side) }
        }

        private fun disc(e: AircraftEngine, x: Float, y: Float, z: Float, radius: Float, side: Float, part: Int, back: Boolean = false, cone: Float = 0f) {
            val n = pick(6, 10, 18, 28)
            val r = radius * e.diameter / 2
            val centre = vertex(x, y - cone, z, 0f, 0f, 0f, 1f)
            val start = vertexCount
            for (c in 0..n) {
                val angle = PI.toFloat() * 2 * c / n
                val dz = cos(angle) * r * if (e.flat && cos(angle) < 0) 0.86f else 1f
                vertex(x + sin(angle) * r, y, z + dz, 1f, c.toFloat() / n, 0f, 1f)
            }
            for (i in centre until vertexCount) { v[i * AircraftMesh.STRIDE + 4] = if (back) 1f else -1f }
            for (c in 0 until n) if (back) triangle(centre, start + c, start + c + 1, part or side(side)) else triangle(centre, start + c + 1, start + c, part or side(side))
        }

        private fun nacelle(e: AircraftEngine, x: Float, y: Float, z: Float, side: Float) {
            if (detail == 0) {
                // A few pixels wide: a cowl with an intake and a core.
                turned(floatArrayOf(0f, 0.9f, 0.3f, 1f, if (e.long) 1f else 0.68f, if (e.long) 0.6f else 0.8f), e, x, y, z, side, AircraftPart.COWL)
                disc(e, x, y + e.length * 0.02f, z, 0.88f, side, AircraftPart.FAN)
                if (!e.long) turned(floatArrayOf(0.62f, 0.66f, 1.03f, 0.04f), e, x, y, z, side, AircraftPart.CORE)
                return
            }
            val lip = floatArrayOf(0.10f, 0.80f, 0.03f, 0.81f, 0.0f, 0.87f, 0.012f, 0.925f, 0.05f, 0.965f)
            turned(lip.copyOf(6), e, x, y, z, side, AircraftPart.LIP, inward = true)
            turned(floatArrayOf(0.0f, 0.87f, 0.012f, 0.925f, 0.05f, 0.965f), e, x, y, z, side, AircraftPart.LIP)
            disc(e, x, y + e.length * 0.10f, z, 0.80f, side, AircraftPart.FAN)
            if (e.long) {
                turned(floatArrayOf(0.05f, 0.965f, 0.18f, 1f, 0.42f, 0.99f, 0.70f, 0.86f, 0.90f, 0.70f, 1f, 0.60f), e, x, y, z, side, AircraftPart.COWL)
                turned(floatArrayOf(1f, 0.60f, 0.93f, 0.55f), e, x, y, z, side, AircraftPart.DARK, inward = true)
                turned(floatArrayOf(0.93f, 0.40f, 1.0f, 0.28f, 1.10f, 0.05f), e, x, y, z, side, AircraftPart.CORE)
            } else {
                val tooth = if (e.chevrons) 0.022f else 0f
                turned(floatArrayOf(0.05f, 0.965f, 0.17f, 1f, 0.36f, 0.99f, 0.54f, 0.91f, 0.68f, 0.80f), e, x, y, z, side, AircraftPart.COWL, saw = tooth)
                turned(floatArrayOf(0.68f, 0.79f, 0.60f, 0.70f), e, x, y, z, side, AircraftPart.DARK, inward = true)
                turned(floatArrayOf(0.60f, 0.66f, 0.76f, 0.55f, 0.90f, 0.40f), e, x, y, z, side, AircraftPart.CORE, saw = tooth * 0.7f)
                turned(floatArrayOf(0.88f, 0.28f, 0.94f, 0.24f, 1.03f, 0.04f), e, x, y, z, side, AircraftPart.CORE)
            }
        }

        private fun box(e: AircraftEngine, x: Float, y: Float, z: Float, side: Float) {
            val wide = e.diameter * 1.02f
            val start = vertexCount
            val rows = floatArrayOf(0f, 0.05f, 0.75f, 1f)
            for (r in rows) for (c in 0..4) {
                val px = (if (c == 0 || c == 4) wide else if (c == 2) 0f else wide) * (if (c < 2) 1 else if (c == 2) 0 else -1)
                val pz = if (c == 0 || c == 4) e.diameter * 0.75f else -e.diameter * 0.5f * (if (r == 1f) 0.6f else 1f)
                vertex(x + px * side, y + r * e.length, z + pz, r, c / 4f, pz, 0.85f)
            }
            sheet(start, rows.size, 5, flip = side < 0, closed = false) { _, _ -> AircraftPart.COWL or side(side) }
            // The square intake.
            val face = vertexCount
            for (p in listOf(wide to e.diameter * 0.75f, wide to -e.diameter * 0.5f, -wide to -e.diameter * 0.5f, -wide to e.diameter * 0.75f)) {
                vertex(x + p.first * side * 0.97f, y + 0.02f, z + p.second * 0.95f, 1f, 0f, 0f)
                v[(vertexCount - 1) * AircraftMesh.STRIDE + 4] = -1f
            }
            for ((p, q, r) in listOf(Triple(0, 1, 2), Triple(0, 2, 3))) if (side > 0) triangle(face + p, face + q, face + r, AircraftPart.DARK) else triangle(face + p, face + r, face + q, AircraftPart.DARK)
        }

        /** The third engine of a trijet: an intake ahead of the fin, a fairing below it and the nozzle in the tail cone. */
        private fun duct(e: AircraftEngine, at: Axis) {
            val end = 0.98f
            nacelleShell(floatArrayOf(0f, 0.90f, 0.02f, 0.99f, 0.30f, 1.0f, 0.65f, 0.86f, end, 0.62f), e, at)
            disc(e, 0f, at.y + e.length * 0.05f, at.z, 0.84f, 1f, AircraftPart.FAN)
            turned(floatArrayOf(0.05f, 0.84f, 0.0f, 0.90f), e, 0f, at.y, at.z, 1f, AircraftPart.LIP, inward = true)
            // The nozzle at the very end of the body.
            val z = middle(a.length - a.height * 0.12f)
            val nozzle = AircraftEngine(AircraftMount.FIN, 1f, a.height * a.coneEnd * 1.12f, a.height * 0.16f, 0f, 0f, 0, 0f, true, false, false)
            turned(floatArrayOf(-0.6f, 0.94f, 0.7f, 0.98f), nozzle, 0f, a.length, z, 1f, AircraftPart.CORE)
            disc(nozzle, 0f, a.length + a.height * 0.10f, z, 0.95f, 1f, AircraftPart.DARK, back = true)
        }

        /** Sinks into the body towards its end, as the fairing of an S-duct does. */
        private fun nacelleShell(profile: FloatArray, e: AircraftEngine, at: Axis) {
            val n = pick(6, 10, 18, 28)
            val start = vertexCount
            for (r in 0 until profile.size / 2) {
                val y = at.y + profile[r * 2] * e.length
                val z = at.z + (middle(y) + h * 0.3f - at.z) * profile[r * 2].pow(1.5f)
                for (c in 0..n) {
                    val angle = PI.toFloat() * 2 * c / n
                    val radius = profile[r * 2 + 1] * e.diameter / 2
                    val pz = z + cos(angle) * radius
                    // Painted like the body, so a livery runs over it without a seam.
                    vertex(sin(angle) * radius, y, pz, y, 0.92f, pz, 0.95f)
                }
            }
            sheet(start, profile.size / 2, n + 1, flip = true, closed = true) { _, c -> AircraftPart.BODY or if (c >= n / 2) AircraftPart.LEFT else 0 }
        }

        private fun pylon(e: AircraftEngine, x: Float, y: Float, z: Float, side: Float) {
            val top = wingZ(abs(x))
            val wingLead = lead(abs(x))
            val wingChord = chord(abs(x))
            slab(side, listOf(
                floatArrayOf(x, y + e.length * 0.14f, z + e.diameter * 0.47f, x, min(y + e.length * 0.98f, wingLead + wingChord * 0.55f), z + e.diameter * 0.32f),
                floatArrayOf(x, y + e.length * 0.42f, z + e.diameter * 0.60f, x, (y + e.length * 0.98f + wingLead + wingChord * 0.60f) / 2, (z + e.diameter * 0.32f + top) / 2),
                floatArrayOf(x, wingLead + wingChord * 0.03f, top + 0.02f, x, wingLead + wingChord * 0.66f, top - 0.02f),
            ), e.diameter * 0.085f)
        }

        private fun rearPylon(e: AircraftEngine, at: Axis, side: Float) {
            val inner = half(at.y + e.length * 0.5f) * 0.7f
            val start = at.y + e.length * 0.28f
            val stations = listOf(
                Station(inner, start, at.z, e.length * 0.52f, 0.13f), Station(at.x, start + e.length * 0.03f, at.z, e.length * 0.46f, 0.13f))
            foil(stations, side, AircraftPart.PYLON, 1f)
        }

        private fun roofPylon(e: AircraftEngine, at: Axis) {
            val y = at.y + e.length * 0.25f
            slab(1f, listOf(floatArrayOf(0f, y, at.z - e.diameter * 0.75f, 0f, y + e.length * 0.6f, at.z - e.diameter * 0.75f),
                floatArrayOf(0f, y, at.z - e.diameter * 0.30f, 0f, y + e.length * 0.5f, at.z - e.diameter * 0.30f)), e.diameter * 0.16f)
        }

        /** A thin upright plate given by its edges from bottom to top: leading point, then trailing point. */
        private fun slab(side: Float, edges: List<FloatArray>, half: Float) {
            for (skin in floatArrayOf(1f, -1f)) {
                val start = vertexCount
                for (edge in edges) for (c in 0..3) {
                    val t = c / 3f
                    val fat = half * when (c) { 0 -> 0.12f; 1 -> 1f; 2 -> 0.9f; else -> 0.08f }
                    vertex(edge[0] + (edge[3] - edge[0]) * t + skin * fat, edge[1] + (edge[4] - edge[1]) * t, edge[2] + (edge[5] - edge[2]) * t, t, 0f, edge[2], 0.80f)
                }
                sheet(start, edges.size, 4, flip = skin > 0, closed = false) { _, _ -> AircraftPart.PYLON or side(side) }
            }
        }

        private fun propNacelle(e: AircraftEngine, x: Float, y: Float, z: Float, side: Float) {
            turned(floatArrayOf(0f, 0.42f, 0.04f, 0.62f, 0.14f, 0.90f, 0.34f, 1f, 0.62f, 0.90f, 0.86f, 0.50f, 1f, 0.08f), e, x, y, z, side, AircraftPart.COWL)
        }

        private fun blades(e: AircraftEngine) {
            val at = axis(e)
            for (side in if (e.mount == AircraftMount.NOSE) floatArrayOf(1f) else floatArrayOf(1f, -1f)) {
                val hub = Axis(at.x * side, at.y - 0.04f * e.length, at.z)
                hubs += listOf(hub.x, hub.y, hub.z, e.propeller / 2)
                // Spinner.
                val spinner = AircraftEngine(e.mount, 0f, e.diameter * 0.46f, e.diameter * 0.52f, 0f, 0f, 0, 0f, true, false, false)
                turned(floatArrayOf(-1f, 0.04f, -0.8f, 0.52f, -0.4f, 0.86f, 0.1f, 1f), spinner, hub.x, hub.y, hub.z, side, AircraftPart.STRUT, around = pick(6, 8, 12, 14))
                val steps = pick(2, 3, 5, 6)
                for (b in 0 until e.blades) {
                    val angle = PI.toFloat() * 2 * b / e.blades + 0.35f
                    val rx = sin(angle); val rz = cos(angle)
                    for (face in floatArrayOf(1f, -1f)) {
                        val start = vertexCount
                        for (r in 0..steps) {
                            val t = r.toFloat() / steps
                            val radius = e.diameter * 0.16f + (e.propeller / 2 - e.diameter * 0.16f) * t
                            val wide = e.propeller * 0.042f * (0.55f + 1.6f * t * (1.15f - t)) * (if (e.blades > 4) 1f else 1.1f)
                            val twist = (68 - 40 * t) * RAD
                            for (c in 0..2) {
                                val across = (c - 1) * wide
                                val bulge = if (c == 1) 0.018f * e.propeller * 0.3f * face else 0f
                                val along = across * sin(twist) + bulge * cos(twist)
                                val turn = across * cos(twist) - bulge * sin(twist)
                                vertex(hub.x + rx * radius + rz * turn, hub.y + along, hub.z + rz * radius - rx * turn, t, c / 2f, 0f, 1f)
                            }
                        }
                        sheet(start, steps + 1, 3, flip = face > 0, closed = false) { _, _ -> AircraftPart.BLADE }
                    }
                }
            }
        }

        // endregion

        /** Struts and wheels of aircraft that never retract them. */
        private fun undercarriage(side: Float) {
            fun rod(fx: Float, fy: Float, fz: Float, tx: Float, ty: Float, tz: Float, wide: Float, part: Int) {
                for (skin in floatArrayOf(1f, -1f)) {
                    val start = vertexCount
                    for (r in 0..1) for (c in 0..2) {
                        val t = r.toFloat()
                        vertex((fx + (tx - fx) * t + skin * (if (c == 1) wide * 0.4f else 0f) * 0.6f) * side, fy + (ty - fy) * t + (c - 1) * wide,
                            fz + (tz - fz) * t + skin * (if (c == 1) wide * 0.4f else 0f), t, 0f, 0f)
                    }
                    sheet(start, 2, 3, flip = (skin > 0) != (side > 0), closed = false) { _, _ -> part }
                }
            }
            val chordAt = a.length * a.wingAt + a.rootChord * 0.35f
            if (a.strut) rod(a.width * 0.45f, chordAt, -h * 0.75f, a.halfSpan * 0.48f, lead(a.halfSpan * 0.48f) + a.rootChord * 0.3f, wingZ(a.halfSpan * 0.48f), 0.10f, AircraftPart.STRUT)
            if (a.fixedGear) {
                val drop = -h - a.height * 0.42f
                val wide = a.width * 0.85f
                rod(a.width * 0.25f, chordAt + a.rootChord * 0.3f, -h * 0.85f, wide, chordAt + a.rootChord * 0.3f, drop, 0.08f, AircraftPart.STRUT)
                wheel(wide * side, chordAt + a.rootChord * 0.3f, drop, a.height * 0.17f, side)
                if (side > 0) {
                    val y = a.length * 0.12f
                    rod(0f, y, -h * 0.7f, 0f, y, drop, 0.07f, AircraftPart.STRUT)
                    wheel(0f, y, drop, a.height * 0.14f, 1f)
                }
            }
        }

        private fun wheel(x: Float, y: Float, z: Float, radius: Float, side: Float) {
            val n = pick(6, 8, 12, 16)
            val start = vertexCount
            for (r in 0..3) for (c in 0..n) {
                val angle = PI.toFloat() * 2 * c / n
                val rr = if (r == 0 || r == 3) radius * 0.1f else radius
                val px = x + (if (r < 2) -1 else 1) * radius * 0.28f
                vertex(px, y + sin(angle) * rr, z + cos(angle) * rr, 0f, 0f, 0f)
            }
            sheet(start, 4, n + 1, flip = false, closed = true) { _, _ -> AircraftPart.DARK or side(side) }
        }
    }

    private val CORNER = listOf(0.92f, 0.97f, 1f)
    private val CHORD_0 = floatArrayOf(0f, 0.25f, 1f)
    private val CHORD_1 = floatArrayOf(0f, 0.06f, 0.35f, 1f)
    private val CHORD_2 = floatArrayOf(0f, 0.015f, 0.09f, 0.32f, 0.68f, 1f)
    private val CHORD_3 = floatArrayOf(0f, 0.008f, 0.04f, 0.12f, 0.30f, 0.55f, 0.80f, 1f)
}

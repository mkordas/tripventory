package io.tripventory.compose.aircraft

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where the camera stands. The rows are the directions of the screen in the frame of the aircraft: to the right, up, and towards the viewer.
 * The frame of the aircraft is x right, y aft, z up.
 */
internal class AircraftView(val rx: Float, val ry: Float, val rz: Float, val ux: Float, val uy: Float, val uz: Float, val cx: Float, val cy: Float, val cz: Float) {
    /** The same camera with the aircraft leaning [degrees] to its left, as in a left turn. */
    fun banked(degrees: Float): AircraftView {
        if (degrees == 0f) return this
        val c = cos(degrees * PI.toFloat() / 180); val s = sin(degrees * PI.toFloat() / 180)
        return AircraftView(rx * c + rz * s, ry, rz * c - rx * s, ux * c + uz * s, uy, uz * c - ux * s, cx * c + cz * s, cy, cz * c - cx * s)
    }

    companion object {
        /**
         * An orbit around the aircraft. At [yaw] 0 the camera looks straight at the right side with the nose to the right; a positive yaw walks towards the nose.
         * [pitch] lifts the camera. Degrees.
         */
        fun orbit(yaw: Float, pitch: Float, roll: Float = 0f): AircraftView {
            val a = yaw * PI.toFloat() / 180; val p = pitch * PI.toFloat() / 180
            val cx = cos(a) * cos(p); val cy = -sin(a) * cos(p); val cz = sin(p)
            val rx = -sin(a); val ry = -cos(a)
            // up = z without its part along the camera
            val ux = -cos(a) * sin(p); val uy = sin(a) * sin(p); val uz = cos(p)
            if (roll == 0f) return AircraftView(rx, ry, 0f, ux, uy, uz, cx, cy, cz)
            val c = cos(roll * PI.toFloat() / 180); val s = sin(roll * PI.toFloat() / 180)
            return AircraftView(rx * c + ux * s, ry * c + uy * s, uz * s, ux * c - rx * s, uy * c - ry * s, uz * c, cx, cy, cz)
        }

        /** The pose of every still: the whole side with its titles, the fin with its mark, and a little of the top. */
        val STILL = orbit(yaw = 27f, pitch = 11f, roll = 5f)
    }
}

/** Where the aircraft lies in the frame. */
internal class AircraftFraming(val scale: Float, val x: Float, val y: Float)

/**
 * Draws an [AircraftPaint] into premultiplied pixels. It is a plain rasteriser on the processor: visibility first, then light and paint once for each visible sample.
 * One instance keeps its buffers and allocates nothing while it draws. It works through the picture in bands, so its memory does not grow with the picture,
 * and [step] lets a single-threaded platform breathe between two bands. An instance belongs to one thread at a time.
 */
internal class AircraftRasterizer(private val bandSamples: Int = 131_072) {
    private var sx = FloatArray(0); private var sy = FloatArray(0); private var sz = FloatArray(0)
    private var depth = FloatArray(0)
    private var ids = ShortArray(0)
    private var line = FloatArray(0)
    private val shadow = FloatArray(SHADOW * SHADOW)
    private var lx = FloatArray(0); private var ly = FloatArray(0); private var lz = FloatArray(0)
    private var spun = FloatArray(0)
    val bytes: Int get() = (sx.size * 6 + depth.size + line.size + shadow.size + spun.size) * 4 + ids.size * 2

    /** Fits the aircraft into a picture of [width] × [height] pixels with [margin] around it. */
    fun fit(mesh: AircraftMesh, view: AircraftView, width: Int, height: Int, margin: Float = 0.04f): AircraftFraming {
        var left = Float.MAX_VALUE; var right = -Float.MAX_VALUE; var top = Float.MAX_VALUE; var bottom = -Float.MAX_VALUE
        val v = mesh.vertices
        val far = far(mesh)
        val my = middle(mesh)
        for (i in 0 until mesh.bladeStart) {
            val o = i * AircraftMesh.STRIDE
            val x = v[o]; val y = v[o + 1] - my; val z = v[o + 2]
            val k = far / (far - (x * view.cx + y * view.cy + z * view.cz))
            val px = (x * view.rx + y * view.ry + z * view.rz) * k; val py = -(x * view.ux + y * view.uy + z * view.uz) * k
            left = min(left, px); right = max(right, px); top = min(top, py); bottom = max(bottom, py)
        }
        for (h in 0 until mesh.hubs.size / 4) {
            val r = mesh.hubs[h * 4 + 3]
            for (e in -1..1 step 2) {
                val x = mesh.hubs[h * 4]; val y = mesh.hubs[h * 4 + 1] - my; val z = mesh.hubs[h * 4 + 2] + r * e
                val k = far / (far - (x * view.cx + y * view.cy + z * view.cz))
                val py = -(x * view.ux + y * view.uy + z * view.uz) * k; val px = (x * view.rx + y * view.ry + z * view.rz) * k
                top = min(top, py); bottom = max(bottom, py); left = min(left, px - r * 0.12f * k); right = max(right, px + r * 0.12f * k)
            }
        }
        val scale = min(width * (1 - 2 * margin) / (right - left), height * (1 - 2 * margin) / (bottom - top))
        return AircraftFraming(scale, width / 2f - (left + right) / 2 * scale, height / 2f - (top + bottom) / 2 * scale)
    }

    /** Frames an aircraft that moves: its middle stays at ([x], [y]) and its size does not depend on the angle. */
    fun steady(mesh: AircraftMesh, x: Float, y: Float, scale: Float, view: AircraftView): AircraftFraming {
        val lift = mesh.airframe.height * 0.1f
        return AircraftFraming(scale, x - lift * view.rz * scale, y + lift * view.uz * scale)
    }

    private fun far(mesh: AircraftMesh) = mesh.airframe.size * 5f
    /** The point the camera turns around: the middle of the body. */
    private fun middle(mesh: AircraftMesh) = mesh.airframe.length * 0.49f

    /**
     * Draws into [out], which holds [width] × [height] premultiplied ARGB pixels and is overwritten. [samples] is the number of samples along one side of a pixel.
     * [turn] is the turn of the propellers in radians.
     */
    fun draw(paint: AircraftPaint, view: AircraftView, framing: AircraftFraming, out: IntArray, width: Int, height: Int, samples: Int, turn: Float = 0f) {
        begin(paint, view, framing, out, width, height, samples, turn)
        while (step()) Unit
    }

    private class Work(val paint: AircraftPaint, val view: AircraftView, val framing: AircraftFraming, val out: IntArray, val width: Int, val height: Int, val samples: Int, val vertices: FloatArray)

    private var work: Work? = null
    private var row = 0

    /** Starts a picture that [step] finishes band by band, for callers that share their thread with the interface. */
    fun begin(paint: AircraftPaint, view: AircraftView, framing: AircraftFraming, out: IntArray, width: Int, height: Int, samples: Int, turn: Float = 0f) {
        val mesh = paint.mesh
        val vertices = spin(mesh, turn)
        project(mesh, vertices, view, framing, samples)
        val shadows = mesh.detail >= 1
        if (shadows) shadowMap(mesh, vertices, view)
        val size = width * samples * bandRows(width, height, samples) * samples
        if (depth.size < size) { depth = FloatArray(size); ids = ShortArray(size) }
        if (line.size < width * 4) line = FloatArray(width * 4)
        work = Work(paint, view, framing, out, width, height, samples, vertices)
        row = 0
    }

    private fun bandRows(width: Int, height: Int, samples: Int) = max(1, min(height, bandSamples / (width * samples * samples)))

    /** Draws the next band and tells whether another one is left. */
    fun step(): Boolean {
        val job = work ?: return false
        val w = job.width * job.samples
        val count = min(bandRows(job.width, job.height, job.samples), job.height - row)
        depth.fill(-Float.MAX_VALUE, 0, w * count * job.samples)
        ids.fill(0, 0, w * count * job.samples)
        val mesh = job.paint.mesh
        visible(mesh, w, row * job.samples, count * job.samples)
        shadeBand(job.paint, job.vertices, job.view, job.out, job.width, row, count, job.samples, 1 / (job.framing.scale * job.samples), mesh.detail >= 1)
        row += count
        if (row < job.height) return true
        work = null
        return false
    }

    private fun spin(mesh: AircraftMesh, turn: Float): FloatArray {
        if (mesh.bladeVertices == 0 || turn == 0f) return mesh.vertices
        val v = mesh.vertices
        if (spun.size < v.size) spun = FloatArray(v.size)
        v.copyInto(spun)
        for (h in 0 until mesh.hubs.size / 4) {
            val hx = mesh.hubs[h * 4]; val hz = mesh.hubs[h * 4 + 2]
            val c = cos(turn); val s = sin(turn)
            for (i in 0 until mesh.bladeVertices) {
                val o = (mesh.bladeStart + h * mesh.bladeVertices + i) * AircraftMesh.STRIDE
                val x = v[o] - hx; val z = v[o + 2] - hz
                spun[o] = hx + x * c + z * s; spun[o + 2] = hz + z * c - x * s
                spun[o + 3] = v[o + 3] * c + v[o + 5] * s; spun[o + 5] = v[o + 5] * c - v[o + 3] * s
            }
        }
        return spun
    }

    private fun project(mesh: AircraftMesh, v: FloatArray, view: AircraftView, framing: AircraftFraming, samples: Int) {
        val n = mesh.vertexCount
        if (sx.size < n) { sx = FloatArray(n); sy = FloatArray(n); sz = FloatArray(n); lx = FloatArray(n); ly = FloatArray(n); lz = FloatArray(n) }
        val far = far(mesh); val my = middle(mesh)
        val scale = framing.scale * samples; val ox = framing.x * samples; val oy = framing.y * samples
        for (i in 0 until n) {
            val o = i * AircraftMesh.STRIDE
            val x = v[o]; val y = v[o + 1] - my; val z = v[o + 2]
            val d = x * view.cx + y * view.cy + z * view.cz
            val k = scale * far / (far - d)
            sx[i] = ox + (x * view.rx + y * view.ry + z * view.rz) * k
            sy[i] = oy - (x * view.ux + y * view.uy + z * view.uz) * k
            sz[i] = d
        }
    }

    /** Fills [depth] and [ids] for the sample rows [from] until [from] + [rows]. */
    private fun visible(mesh: AircraftMesh, width: Int, from: Int, rows: Int) {
        val index = mesh.indices
        for (t in 0 until mesh.triangleCount) {
            val a = index[t * 3].toInt() and 0xffff; val b = index[t * 3 + 1].toInt() and 0xffff; val c = index[t * 3 + 2].toInt() and 0xffff
            val ay = sy[a] - from; val by = sy[b] - from; val cy = sy[c] - from
            val y0 = max(0, ceil(min(ay, min(by, cy)) - 0.5f).toInt()); val y1 = min(rows - 1, floor(max(ay, max(by, cy)) - 0.5f).toInt())
            if (y0 > y1) continue
            val ax = sx[a]; val bx = sx[b]; val cx = sx[c]
            val area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            // Clockwise triangles look away from the camera.
            if (area <= 1e-6f) continue
            val x0 = max(0, ceil(min(ax, min(bx, cx)) - 0.5f).toInt()); val x1 = min(width - 1, floor(max(ax, max(bx, cx)) - 0.5f).toInt())
            if (x0 > x1) continue
            val inv = 1 / area
            val az = sz[a]
            val zx = ((sz[b] - az) * (cy - ay) - (sz[c] - az) * (by - ay)) * inv
            val zy = ((sz[c] - az) * (bx - ax) - (sz[b] - az) * (cx - ax)) * inv
            val id = (t + 1).toShort()
            for (y in y0..y1) {
                val py = y + 0.5f
                var lo = x0.toFloat(); var hi = x1.toFloat()
                // The span of the row that lies inside all three edges.
                var e = 0
                while (e < 3) {
                    val px: Float; val pY: Float; val qx: Float; val qY: Float
                    when (e) { 0 -> { px = ax; pY = ay; qx = bx; qY = by } 1 -> { px = bx; pY = by; qx = cx; qY = cy } else -> { px = cx; pY = cy; qx = ax; qY = ay } }
                    val dy = qY - pY
                    if (dy != 0f) {
                        val x = px + (py - pY) * (qx - px) / dy - 0.5f
                        if (dy < 0) lo = max(lo, x - 0.001f) else hi = min(hi, x + 0.001f)
                    } else if ((qx - px) * (py - pY) < 0) { hi = -1f }
                    e++
                }
                var x = ceil(lo).toInt()
                val end = floor(hi).toInt()
                if (x > end) continue
                var z = az + (x + 0.5f - ax) * zx + (py - ay) * zy
                var o = y * width + x
                while (x <= end) {
                    if (z > depth[o]) { depth[o] = z; ids[o] = id }
                    z += zx; o++; x++
                }
            }
        }
    }

    // region Light

    /** The key light stands above the shoulder of the viewer and moves with the camera, as in a studio. */
    private var kx = 0f; private var ky = 0f; private var kz = 0f
    private var ax = 0f; private var ay = 0f; private var az = 0f
    private var bx = 0f; private var by = 0f; private var bz = 0f
    private var lightScale = 1f

    private fun aim(view: AircraftView) {
        var x = view.cx * 0.55f - view.rx * 0.28f; var y = view.cy * 0.55f - view.ry * 0.28f; var z = view.cz * 0.55f - view.rz * 0.28f + 0.78f
        val l = 1 / sqrt(x * x + y * y + z * z)
        x *= l; y *= l; z *= l
        kx = x; ky = y; kz = z
        // Two axes across the light.
        val h = 1 / sqrt(x * x + y * y).coerceAtLeast(1e-4f)
        ax = -y * h; ay = x * h; az = 0f
        bx = -z * ay; by = z * ax; bz = x * ay - y * ax
    }

    private fun shadowMap(mesh: AircraftMesh, v: FloatArray, view: AircraftView) {
        aim(view)
        lightScale = SHADOW / (mesh.airframe.size * 1.25f)
        val my = middle(mesh)
        shadow.fill(-Float.MAX_VALUE)
        for (i in 0 until mesh.vertexCount) {
            val o = i * AircraftMesh.STRIDE
            val x = v[o]; val y = v[o + 1] - my; val z = v[o + 2]
            lx[i] = SHADOW / 2f + (x * ax + y * ay) * lightScale
            ly[i] = SHADOW / 2f + (x * bx + y * by + z * bz) * lightScale
            lz[i] = x * kx + y * ky + z * kz
        }
        val index = mesh.indices
        for (t in 0 until mesh.triangleCount) {
            val a = index[t * 3].toInt() and 0xffff; val b = index[t * 3 + 1].toInt() and 0xffff; val c = index[t * 3 + 2].toInt() and 0xffff
            val x0 = max(0, floor(min(lx[a], min(lx[b], lx[c]))).toInt()); val x1 = min(SHADOW - 1, ceil(max(lx[a], max(lx[b], lx[c]))).toInt())
            val y0 = max(0, floor(min(ly[a], min(ly[b], ly[c]))).toInt()); val y1 = min(SHADOW - 1, ceil(max(ly[a], max(ly[b], ly[c]))).toInt())
            val area = (lx[b] - lx[a]) * (ly[c] - ly[a]) - (ly[b] - ly[a]) * (lx[c] - lx[a])
            if (abs(area) < 1e-5f) continue
            val inv = 1 / area
            for (y in y0..y1) for (x in x0..x1) {
                val px = x + 0.5f; val py = y + 0.5f
                val wb = ((px - lx[a]) * (ly[c] - ly[a]) - (py - ly[a]) * (lx[c] - lx[a])) * inv
                val wc = ((lx[b] - lx[a]) * (py - ly[a]) - (ly[b] - ly[a]) * (px - lx[a])) * inv
                if (wb < 0f || wc < 0f || wb + wc > 1f) continue
                val z = lz[a] + (lz[b] - lz[a]) * wb + (lz[c] - lz[a]) * wc
                val o = y * SHADOW + x
                if (z > shadow[o]) shadow[o] = z
            }
        }
    }

    /** Share of the key light that reaches a point. */
    private fun lit(x: Float, y: Float, z: Float, bias: Float): Float {
        val u = SHADOW / 2f + (x * ax + y * ay) * lightScale - 0.5f; val v = SHADOW / 2f + (x * bx + y * by + z * bz) * lightScale - 0.5f
        val d = x * kx + y * ky + z * kz + bias
        val u0 = floor(u).toInt(); val v0 = floor(v).toInt()
        if (u0 < 1 || v0 < 1 || u0 >= SHADOW - 2 || v0 >= SHADOW - 2) return 1f
        val fu = u - u0; val fv = v - v0
        val o = v0 * SHADOW + u0
        // A tent over three by three texels: soft enough to hide the steps of a small map.
        var sum = 0f
        for (j in -1..2) {
            val wy = when (j) { -1 -> 1 - fv; 2 -> fv; else -> 1f }
            val row = o + j * SHADOW
            sum += wy * ((if (shadow[row - 1] > d) 0f else 1 - fu) + (if (shadow[row] > d) 0f else 1f) + (if (shadow[row + 1] > d) 0f else 1f) + (if (shadow[row + 2] > d) 0f else fu))
        }
        return sum / 9
    }

    // endregion

    private fun shadeBand(paint: AircraftPaint, v: FloatArray, view: AircraftView, out: IntArray, width: Int, top: Int, rows: Int, samples: Int, px: Float, shadows: Boolean) {
        val mesh = paint.mesh
        val my = middle(mesh)
        val index = mesh.indices; val parts = mesh.parts
        val w = width * samples
        val each = 1f / (samples * samples)
        if (!shadows) aim(view)
        // The half vector between the key light and the viewer.
        var hx = kx + view.cx; var hy = ky + view.cy; var hz = kz + view.cz
        val hl = 1 / sqrt(hx * hx + hy * hy + hz * hz); hx *= hl; hy *= hl; hz *= hl
        val bias = mesh.airframe.size * 0.010f
        for (row in 0 until rows) {
            line.fill(0f, 0, width * 4)
            for (s in 0 until samples) {
                val y = row * samples + s
                val py = top * samples + y + 0.5f
                var last = 0
                var a = 0; var b = 0; var c = 0; var part = 0
                var x0 = 0f; var y0 = 0f; var bdx = 0f; var bdy = 0f; var cdx = 0f; var cdy = 0f
                var o = y * w
                for (x in 0 until w) {
                    val id = ids[o++].toInt() and 0xffff
                    if (id == 0) continue
                    if (id != last) {
                        last = id
                        val t = id - 1
                        a = index[t * 3].toInt() and 0xffff; b = index[t * 3 + 1].toInt() and 0xffff; c = index[t * 3 + 2].toInt() and 0xffff
                        part = parts[t].toInt()
                        x0 = sx[a]; y0 = sy[a]
                        val e1x = sx[b] - x0; val e1y = sy[b] - y0; val e2x = sx[c] - x0; val e2y = sy[c] - y0
                        val inv = 1 / (e1x * e2y - e1y * e2x)
                        bdx = e2y * inv; bdy = -e2x * inv; cdx = -e1y * inv; cdy = e1x * inv
                        a *= AircraftMesh.STRIDE; b *= AircraftMesh.STRIDE; c *= AircraftMesh.STRIDE
                    }
                    val dx = x + 0.5f - x0; val dy = py - y0
                    val wb = dx * bdx + dy * bdy; val wc = dx * cdx + dy * cdy; val wa = 1 - wb - wc
                    val ox = v[a] * wa + v[b] * wb + v[c] * wc
                    var nx = v[a + 3] * wa + v[b + 3] * wb + v[c + 3] * wc
                    var ny = v[a + 4] * wa + v[b + 4] * wb + v[c + 4] * wc
                    var nz = v[a + 5] * wa + v[b + 5] * wb + v[c + 5] * wc
                    val nl = 1 / sqrt(nx * nx + ny * ny + nz * nz + 1e-9f)
                    nx *= nl; ny *= nl; nz *= nl
                    paint.shade(part, v[a + 6] * wa + v[b + 6] * wb + v[c + 6] * wc, v[a + 7] * wa + v[b + 7] * wb + v[c + 7] * wc, v[a + 8] * wa + v[b + 8] * wb + v[c + 8] * wc, ox, px)
                    val occlusion = v[a + 9] * wa + v[b + 9] * wb + v[c + 9] * wc
                    val nk = nx * kx + ny * ky + nz * kz
                    val shade = if (shadows && nk > 0f) lit(ox + nx * bias, v[a + 1] * wa + v[b + 1] * wb + v[c + 1] * wc - my + ny * bias, v[a + 2] * wa + v[b + 2] * wb + v[c + 2] * wc + nz * bias, bias * 0.6f) else 1f
                    val key = max(0f, nk) * shade
                    // Sky above, a dim floor below; the floor returns a little light, so a white belly never turns black.
                    val sky = 0.5f + 0.5f * nz
                    val ambient = (0.13f + 0.27f * sky) * occlusion
                    val nv = max(0f, nx * view.cx + ny * view.cy + nz * view.cz)
                    val edge = (1 - nv) * (1 - nv)
                    val fresnel = edge * edge * (1 - nv)
                    var h = max(0f, nx * hx + ny * hy + nz * hz)
                    h *= h; h *= h; h *= h; h *= h; h *= h
                    val gloss = paint.gloss
                    // A long soft box above: its reflection is what makes the body look round.
                    val rz = 2 * nv * nz - view.cz
                    val box = ((rz - 0.55f) * 3.2f).coerceIn(0f, 1f)
                    val mirror = 0.045f + 0.55f * fresnel
                    val metal = paint.metal
                    val light = ambient + 0.62f * key
                    // The same reflection looks far stronger on dark paint; at full strength navy letters would fade to lavender.
                    val depth = if (metal > 0f) 1f else 0.38f + 0.62f * min(1f, (paint.red + paint.green + paint.blue) * 0.8f)
                    val shine = depth * gloss * (h * 0.30f * shade + box * box * mirror * 0.9f + fresnel * 0.16f)
                    var r = paint.red * light * 1.01f; var g = paint.green * light; var bl = paint.blue * (light + ambient * 0.05f)
                    if (metal > 0f) {
                        // Metal shows its surroundings instead of its colour: bright above, dark at the horizon.
                        val m = 0.10f + 0.62f * ((rz + 0.35f) * 1.4f).coerceIn(0f, 1f) + h * 0.7f
                        r += (paint.red * m * 1.3f - r) * metal; g += (paint.green * m * 1.3f - g) * metal; bl += (paint.blue * m * 1.36f - bl) * metal
                    }
                    r += shine; g += shine; bl += shine * 1.04f
                    val q = (x / samples) * 4
                    line[q] += sqrt(min(r, 1f)); line[q + 1] += sqrt(min(g, 1f)); line[q + 2] += sqrt(min(bl, 1f)); line[q + 3] += 1f
                }
            }
            var o = (top + row) * width
            var q = 0
            for (x in 0 until width) {
                val n = line[q + 3]
                out[o++] = if (n == 0f) 0 else {
                    val k = 255f * each
                    ((n * k + 0.5f).toInt() shl 24) or ((line[q] * k + 0.5f).toInt() shl 16) or ((line[q + 1] * k + 0.5f).toInt() shl 8) or (line[q + 2] * k + 0.5f).toInt()
                }
                q += 4
            }
        }
    }

    private companion object {
        const val SHADOW = 288
    }
}

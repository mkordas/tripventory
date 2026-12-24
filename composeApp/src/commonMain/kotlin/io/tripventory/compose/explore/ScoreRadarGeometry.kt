package io.tripventory.compose.explore

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Transient pose of one radar. Only the draw phase reads these values, so moving the camera
 * redraws the chart's own layer without recomposition or layout.
 */
@Stable
internal class RadarCamera {
    var yaw by mutableFloatStateOf(DEFAULT_YAW)
        private set
    var pitch by mutableFloatStateOf(DEFAULT_PITCH)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set

    // Read only by the drawing layer; keyboard focus must not recompose the chart or its parent.
    var focused by mutableStateOf(false)

    val isCanonical: Boolean get() = yaw == DEFAULT_YAW && pitch == DEFAULT_PITCH && zoom == 1f

    /** Orients the sculpture, keeping its face towards the viewer. Returns true when the pose changed. */
    fun orient(newYaw: Float, newPitch: Float): Boolean {
        if (!newYaw.isFinite() || !newPitch.isFinite()) return false
        val tilt = hypot(newYaw, newPitch)
        val fit = if (tilt > MAX_TILT) MAX_TILT / tilt else 1f
        val nextYaw = newYaw * fit
        val nextPitch = newPitch * fit
        if (nextYaw == yaw && nextPitch == pitch) return false
        yaw = nextYaw
        pitch = nextPitch
        return true
    }

    /** A drag of one chart radius turns the sculpture by one radian, so the surface follows the pointer. */
    fun drag(dx: Float, dy: Float, radius: Float): Boolean =
        radius > 0f && orient(yaw + dx / radius, pitch - dy / radius)

    fun magnify(factor: Float, maxZoom: Float): Boolean {
        if (!factor.isFinite() || factor <= 0f) return false
        val next = (zoom * factor).coerceIn(MIN_ZOOM, maxZoom.coerceAtLeast(1f))
        if (next == zoom) return false
        zoom = next
        return true
    }

    fun reset() {
        yaw = DEFAULT_YAW
        pitch = DEFAULT_PITCH
        zoom = 1f
    }

    /** One step of the bounded return to the canonical pose. [progress] is 0..1. */
    fun returnFrom(fromYaw: Float, fromPitch: Float, fromZoom: Float, progress: Float) {
        if (progress >= 1f) return reset()
        val left = (1f - progress) * (1f - progress) * (1f - progress)
        yaw = DEFAULT_YAW + (fromYaw - DEFAULT_YAW) * left
        pitch = DEFAULT_PITCH + (fromPitch - DEFAULT_PITCH) * left
        zoom = 1f + (fromZoom - 1f) * left
    }

    companion object {
        /** Nearly front-facing: spokes lose at most about 6% of their length at rest. */
        const val DEFAULT_YAW = -0.20f
        const val DEFAULT_PITCH = 0.34f
        const val MAX_TILT = 0.90f
        const val MIN_ZOOM = 0.75f
        const val MAX_ZOOM = 1.8f
    }
}

/** Distance covered by inertia after [seconds]; it converges to `velocity * INERTIA_DECAY`. */
internal fun radarInertiaTravel(velocity: Float, seconds: Float): Float =
    velocity * RADAR_INERTIA_DECAY * (1f - exp(-seconds / RADAR_INERTIA_DECAY))

internal const val RADAR_VERTEX_HALO_DP = 7.5f
internal const val RADAR_INERTIA_DECAY = 0.11f
internal const val RADAR_SETTLE_SECONDS = 0.45f

/** Chart placement in pixels: a fixed resting size, and a fit that keeps every pose inside the canvas. */
internal class RadarViewport(private val width: Float, private val height: Float, val labelRadius: Float, density: Float) {
    // Fit the WHOLE mesh, including its shadow and rim, plus the widest screen-space vertex halo.
    val drawingInset = (RADAR_VERTEX_HALO_DP + 1f) * density
    private val inset = drawingInset
    /** Lets the top badge sit beside a magnified tip instead of on the crystal. */
    private val topInset = max(inset, labelRadius + 3f * density)
    val labelDistance = labelRadius + 6f * density
    val radius: Float
    val maxZoom: Float
    val centerX = width / 2f
    val centerY: Float

    init {
        val top = labelDistance + labelRadius + density
        val bottom = labelDistance * PENTAGON_BOTTOM + labelRadius + density
        val side = labelDistance * PENTAGON_SIDE + labelRadius + density
        val tall = (height - top - bottom) / (TOP_REACH + PENTAGON_BOTTOM)
        val wide = (width / 2f - side) / PENTAGON_SIDE
        radius = min(tall, wide).coerceAtLeast(1f)
        // Center the whole figure, labels included; a pentagon is taller above its axis than below.
        centerY = top + radius * TOP_REACH + (height - top - bottom - radius * (TOP_REACH + PENTAGON_BOTTOM)) / 2f
        maxZoom = minOf(
            (height - topInset - inset) / (radius * RESTING_HEIGHT),
            (width / 2f - inset) / (radius * PENTAGON_SIDE),
            RadarCamera.MAX_ZOOM,
        ).coerceAtLeast(1f)
    }

    /** Pixels per unit for the projected [mesh]; a steep pose is held back before any painted geometry can leave. */
    fun scale(mesh: RadarMesh, zoom: Float): Float = minOf(
        radius * zoom,
        (height - topInset - inset) / (mesh.bottom - mesh.top),
        (width - 2f * inset) / (mesh.right - mesh.left),
    )

    fun originX(mesh: RadarMesh, scale: Float): Float = fit(centerX, mesh.left * scale, mesh.right * scale, inset, width)

    fun originY(mesh: RadarMesh, scale: Float): Float = fit(centerY, mesh.top * scale, mesh.bottom * scale, topInset, height)

    /** The resting origin, moved only as far as needed to keep `from..to` around it inside `start..size - inset`. */
    private fun fit(origin: Float, from: Float, to: Float, start: Float, size: Float): Float {
        val low = start - from
        return origin.coerceIn(low, (size - inset - to).coerceAtLeast(low))
    }

    private companion object {
        /** Perspective lengthens the top spoke by at most 3%; its badge must not slide aside for that. */
        const val TOP_REACH = 1.03f
        const val PENTAGON_BOTTOM = 0.809017f
        const val PENTAGON_SIDE = 0.951057f
        /** Projected height of the unit pentagon in the canonical pose. */
        const val RESTING_HEIGHT = 1.72f
    }
}

/**
 * A cut crystal standing on the rating grid.
 *
 * The girdle (the outline with the five values) lies in the grid plane. A value therefore meets its
 * spoke at the exact ratio in every pose. Height, bevels and facets are decoration: they use the same
 * proportions for all scores and add no information.
 *
 * All buffers are allocated once per score. [project] only overwrites them.
 */
internal class RadarMesh(private val values: FloatArray) {
    val axes = values.size
    /** Alternates value vertices and edge midpoints, so that each axis owns the two facets beside its spoke. */
    val sectors = axes * 2

    val rim = 0
    val rimBase = axes
    val rings = axes * 2
    val girdle = rings + axes * INNER_RINGS
    val shoulder = girdle + sectors
    val table = shoulder + sectors
    val shadow = table + sectors
    val pointCount = shadow + axes

    private val px = FloatArray(pointCount)
    private val py = FloatArray(pointCount)
    private val pz = FloatArray(pointCount)

    /** Projected positions relative to the chart center, in chart radii; y points down. */
    val x = FloatArray(pointCount)
    val y = FloatArray(pointCount)

    val rimFace = sectors * 2
    val tableFace = rimFace + axes

    /** Bounds of every projected mesh point, including the rim base and displaced shadow. */
    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set

    // Unit normals: all bevels, all crown facets, the outward side of each rim edge, then the table.
    private val nx = FloatArray(tableFace + 1)
    private val ny = FloatArray(tableFace + 1)
    private val nz = FloatArray(tableFace + 1)

    /** Back-to-front sector order for the current pose. */
    val order = IntArray(sectors) { it }
    /** Lambert and highlight terms for every face, in the order of the normals. */
    val diffuse = FloatArray(nx.size)
    val specular = FloatArray(nx.size)

    init {
        require(axes >= 3 && values.all { it in 0f..1f })
        for (i in 0 until axes) {
            val angle = i * 2.0 * PI / axes
            val dx = sin(angle).toFloat()
            val dy = cos(angle).toFloat()
            point(rim + i, dx, dy, 0f)
            point(rimBase + i, dx, dy, -RIM_DEPTH)
            for (ring in 0 until INNER_RINGS) {
                val ratio = (ring + 1f) / (INNER_RINGS + 1f)
                point(rings + ring * axes + i, dx * ratio, dy * ratio, 0f)
            }
            point(girdle + i * 2, dx * values[i], dy * values[i], 0f)
            // The shadow falls away from the light, on the grid plane.
            point(shadow + i, dx * values[i] + SHADOW_X, dy * values[i] + SHADOW_Y, 0f)
        }
        // A near-zero profile must stay flat instead of becoming a spike. Ordinary scores share one height.
        val relief = min(1f, values.average().toFloat() / FULL_RELIEF_AT)
        for (i in 0 until axes) {
            val a = girdle + i * 2
            val b = girdle + (i * 2 + 2) % sectors
            point(a + 1, (px[a] + px[b]) / 2f, (py[a] + py[b]) / 2f, 0f)
        }
        for (k in 0 until sectors) {
            val height = if (k % 2 == 0) RIDGE_HEIGHT else VALLEY_HEIGHT
            point(shoulder + k, px[girdle + k] * SHOULDER, py[girdle + k] * SHOULDER, height * relief)
        }
        for (k in 0 until sectors) {
            point(table + k, px[girdle + k] * TABLE, py[girdle + k] * TABLE, TABLE_HEIGHT * relief)
        }
        for (k in 0 until sectors) {
            val next = (k + 1) % sectors
            normal(k, girdle + next, girdle + k, shoulder + k)
            normal(sectors + k, shoulder + next, shoulder + k, table + k)
        }
        for (i in 0 until axes) {
            val angle = (i + 0.5) * 2.0 * PI / axes
            nx[rimFace + i] = sin(angle).toFloat()
            ny[rimFace + i] = cos(angle).toFloat()
        }
        nz[tableFace] = 1f
    }

    private fun point(index: Int, x: Float, y: Float, z: Float) {
        px[index] = x
        py[index] = y
        pz[index] = z
    }

    private fun normal(face: Int, a: Int, b: Int, c: Int) {
        val ux = px[b] - px[a]
        val uy = py[b] - py[a]
        val uz = pz[b] - pz[a]
        val vx = px[c] - px[a]
        val vy = py[c] - py[a]
        val vz = pz[c] - pz[a]
        val cx = uy * vz - uz * vy
        val cy = uz * vx - ux * vz
        val cz = ux * vy - uy * vx
        val length = sqrt(cx * cx + cy * cy + cz * cz)
        if (length < 1e-7f) {
            nz[face] = 1f // Collapsed by a zero score: no visible area, keep it finite.
            return
        }
        nx[face] = cx / length
        ny[face] = cy / length
        nz[face] = cz / length
    }

    private var projectedYaw = Float.NaN
    private var projectedPitch = Float.NaN

    /** Projects every point and lights every face only when orientation changes. No allocation. */
    fun project(yaw: Float, pitch: Float) {
        if (yaw == projectedYaw && pitch == projectedPitch) return
        projectedYaw = yaw
        projectedPitch = pitch
        val sinYaw = sin(yaw)
        val cosYaw = cos(yaw)
        val sinPitch = sin(pitch)
        val cosPitch = cos(pitch)
        for (i in 0 until pointCount) {
            val x1 = px[i] * cosYaw + pz[i] * sinYaw
            val z1 = pz[i] * cosYaw - px[i] * sinYaw
            val y2 = py[i] * cosPitch + z1 * sinPitch
            val z2 = z1 * cosPitch - py[i] * sinPitch
            val scale = CAMERA_DISTANCE / (CAMERA_DISTANCE - z2)
            x[i] = x1 * scale
            y[i] = -y2 * scale
        }
        left = 0f
        top = 0f
        right = 0f
        bottom = 0f
        for (i in 0 until pointCount) {
            left = min(left, x[i])
            top = min(top, y[i])
            right = max(right, x[i])
            bottom = max(bottom, y[i])
        }
        // Rotate the light and viewer into object space once, instead of rotating every normal.
        fun toObjectX(vx: Float, vy: Float, vz: Float) = vx * cosYaw - (vz * cosPitch + vy * sinPitch) * sinYaw
        fun toObjectY(vy: Float, vz: Float) = vy * cosPitch - vz * sinPitch
        fun toObjectZ(vx: Float, vy: Float, vz: Float) = vx * sinYaw + (vz * cosPitch + vy * sinPitch) * cosYaw
        val lx = toObjectX(LIGHT_X, LIGHT_Y, LIGHT_Z)
        val ly = toObjectY(LIGHT_Y, LIGHT_Z)
        val lz = toObjectZ(LIGHT_X, LIGHT_Y, LIGHT_Z)
        val hx = toObjectX(HALF_X, HALF_Y, HALF_Z)
        val hy = toObjectY(HALF_Y, HALF_Z)
        val hz = toObjectZ(HALF_X, HALF_Y, HALF_Z)
        for (face in nx.indices) {
            diffuse[face] = (nx[face] * lx + ny[face] * ly + nz[face] * lz).coerceAtLeast(0f)
            val s = (nx[face] * hx + ny[face] * hy + nz[face] * hz).coerceAtLeast(0f)
            val s2 = s * s
            val s4 = s2 * s2
            val s8 = s4 * s4
            val s16 = s8 * s8
            specular[face] = s16 * s16
        }
        sortSectors(toObjectX(0f, 0f, 1f), toObjectY(0f, 1f))
    }

    /**
     * Sectors are separated by planes through the vertical axis. Walking from the sector opposite the
     * viewer around both sides is therefore an exact painter's order; no depth sort is needed.
     */
    private fun sortSectors(viewX: Float, viewY: Float) {
        val near = sectorTowards(viewX, viewY)
        val far = sectorTowards(-viewX, -viewY)
        var slot = 0
        order[slot++] = far
        var k = (far + 1) % sectors
        while (k != near && k != far) {
            order[slot++] = k
            k = (k + 1) % sectors
        }
        k = (far + sectors - 1) % sectors
        while (k != near && k != far && slot < sectors) {
            order[slot++] = k
            k = (k + sectors - 1) % sectors
        }
        if (slot < sectors) order[slot] = near
    }

    private fun sectorTowards(dx: Float, dy: Float): Int {
        // The edge midpoint direction depends on both values, so compare with the actual vertices.
        val step = 2f * PI.toFloat() / axes
        var angle = kotlin.math.atan2(dx, dy)
        if (angle < 0f) angle += 2f * PI.toFloat()
        val axis = (angle / step).toInt().coerceIn(0, axes - 1)
        val mid = girdle + axis * 2 + 1
        val pastMiddle = px[mid] * dy - py[mid] * dx < 0f
        return axis * 2 + if (pastMiddle) 1 else 0
    }

    /** True when the projected side of the grid slab below edge [edge] faces the viewer. */
    fun rimVisible(edge: Int): Boolean {
        val next = (edge + 1) % axes
        return facesViewer(rim + edge, rim + next, rimBase + next)
    }

    fun bevelVisible(sector: Int): Boolean {
        val next = (sector + 1) % sectors
        return facesViewer(girdle + next, girdle + sector, shoulder + sector)
    }

    fun crownVisible(sector: Int): Boolean =
        facesViewer(shoulder + (sector + 1) % sectors, shoulder + sector, table + sector)

    /** Counter-clockwise faces (seen from outside) face the viewer; y points down on screen. */
    private fun facesViewer(a: Int, b: Int, c: Int): Boolean =
        (x[b] - x[a]) * (y[c] - y[a]) - (y[b] - y[a]) * (x[c] - x[a]) < 0f

    companion object {
        const val INNER_RINGS = 3
        const val CAMERA_DISTANCE = 4.2f
        private const val RIM_DEPTH = 0.13f
        private const val SHOULDER = 0.80f
        private const val RIDGE_HEIGHT = 0.15f
        private const val VALLEY_HEIGHT = 0.12f
        private const val TABLE = 0.36f
        private const val TABLE_HEIGHT = 0.26f
        private const val FULL_RELIEF_AT = 0.35f
        private const val SHADOW_X = 0.05f
        private const val SHADOW_Y = -0.07f

        // Key light above the viewer's left shoulder, and the half vector between it and the viewer.
        private const val LIGHT_X = -0.48f
        private const val LIGHT_Y = 0.62f
        private const val LIGHT_Z = 0.62f
        private const val HALF_X = -0.267f
        private const val HALF_Y = 0.345f
        private const val HALF_Z = 0.900f
    }
}

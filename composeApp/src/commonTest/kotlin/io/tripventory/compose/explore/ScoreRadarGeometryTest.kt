package io.tripventory.compose.explore

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScoreRadarGeometryTest {
    private val typical = floatArrayOf(0.991f, 0.62f, 0.88f, 0.45f, 0.72f)
    private val profiles = listOf(
        typical,
        FloatArray(5) { 1f },
        FloatArray(5) { 0f },
        floatArrayOf(1f, 0f, 0f, 0f, 0f),
        floatArrayOf(1f, 0.05f, 1f, 0.05f, 1f),
        floatArrayOf(0.001f, 0.002f, 0f, 0.001f, 0.002f),
    )

    /** Every pose on a coarse grid, after the camera's own limits. */
    private fun poses(): List<RadarCamera> = (-6..6).flatMap { yaw ->
        (-6..6).map { pitch -> RadarCamera().apply { orient(yaw * 0.25f, pitch * 0.25f) } }
    }

    @Test
    fun `each value stays on its spoke at the exact ratio in every pose`() {
        for (values in profiles) {
            val mesh = RadarMesh(values)
            for (camera in poses()) {
                mesh.project(camera.yaw, camera.pitch)
                for (axis in 0 until mesh.axes) {
                    val angle = axis * 2 * PI / mesh.axes
                    // Independent projection of the flat chart's vertex: same direction, same ratio, grid plane.
                    val expected = projectFlat(
                        sin(angle) * values[axis], cos(angle) * values[axis], camera.yaw.toDouble(), camera.pitch.toDouble(),
                    )
                    val vertex = mesh.girdle + axis * 2
                    assertEquals(expected.first, mesh.x[vertex].toDouble(), 1e-4)
                    assertEquals(expected.second, mesh.y[vertex].toDouble(), 1e-4)
                    // Collinear with the drawn spoke.
                    val cross = mesh.x[mesh.rim + axis] * mesh.y[vertex] - mesh.y[mesh.rim + axis] * mesh.x[vertex]
                    assertEquals(0f, cross, 1e-4f)
                }
            }
        }
    }

    private fun projectFlat(x: Double, y: Double, yaw: Double, pitch: Double): Pair<Double, Double> {
        val x1 = x * cos(yaw)
        val z1 = -x * sin(yaw)
        val y2 = y * cos(pitch) + z1 * sin(pitch)
        val z2 = z1 * cos(pitch) - y * sin(pitch)
        val scale = RadarMesh.CAMERA_DISTANCE / (RadarMesh.CAMERA_DISTANCE - z2)
        return x1 * scale to -y2 * scale
    }

    @Test
    fun `resting pose keeps every full spoke close to its true length`() {
        val mesh = RadarMesh(FloatArray(5) { 1f })
        mesh.project(RadarCamera.DEFAULT_YAW, RadarCamera.DEFAULT_PITCH)
        for (axis in 0 until 5) {
            val length = hypot(mesh.x[mesh.rim + axis], mesh.y[mesh.rim + axis])
            assertTrue(length in 0.85f..1.10f, "Spoke $axis is $length")
        }
    }

    @Test
    fun `every pose of every profile is finite and orders each sector once`() {
        for (values in profiles) {
            val mesh = RadarMesh(values)
            for (camera in poses()) {
                mesh.project(camera.yaw, camera.pitch)
                assertEquals((0 until mesh.sectors).toList(), mesh.order.sorted())
                assertTrue(mesh.x.all { it.isFinite() } && mesh.y.all { it.isFinite() })
                assertTrue(mesh.diffuse.all { it in 0f..1.001f } && mesh.specular.all { it in 0f..1.02f })
            }
        }
    }

    @Test
    fun `painter order draws the side away from the viewer first`() {
        val mesh = RadarMesh(FloatArray(5) { 1f })
        // Top edge tilted away: the top sectors are the farthest, the bottom ones the nearest.
        mesh.project(0.01f, 0.8f)
        assertTrue(mesh.order.first() in setOf(0, 9), "Farthest first: ${mesh.order.toList()}")
        assertTrue(mesh.order.last() in setOf(4, 5), "Nearest last: ${mesh.order.toList()}")
    }

    @Test
    fun `camera is bounded and rejects invalid input`() {
        val camera = RadarCamera()
        camera.orient(50f, -80f)
        assertEquals(RadarCamera.MAX_TILT, hypot(camera.yaw, camera.pitch), 1e-4f)
        val yaw = camera.yaw
        assertFalse(camera.orient(Float.NaN, 0f))
        assertFalse(camera.magnify(Float.POSITIVE_INFINITY, 1.4f))
        assertFalse(camera.magnify(0f, 1.4f))
        assertFalse(camera.drag(10f, 0f, 0f))
        assertEquals(yaw, camera.yaw)
        camera.magnify(100f, 1.4f)
        assertEquals(1.4f, camera.zoom)
        camera.magnify(0.0001f, 1.4f)
        assertEquals(RadarCamera.MIN_ZOOM, camera.zoom)
        assertFalse(camera.isCanonical)
        camera.reset()
        assertTrue(camera.isCanonical)
    }

    @Test
    fun `reset path ends exactly at the canonical pose and never overshoots`() {
        val camera = RadarCamera()
        var previous = Float.MAX_VALUE
        for (step in 0..10) {
            camera.returnFrom(0.6f, -0.4f, 1.3f, step / 10f)
            val left = abs(camera.yaw - RadarCamera.DEFAULT_YAW)
            assertTrue(left <= previous)
            previous = left
        }
        assertTrue(camera.isCanonical)
    }

    @Test
    fun `inertia is bounded`() {
        assertEquals(0f, radarInertiaTravel(3f, 0f))
        assertTrue(radarInertiaTravel(3f, 100f) <= 3f * RADAR_INERTIA_DECAY + 1e-4f)
        // The hard stop leaves less than 2% of the travel, so there is no visible snap.
        assertTrue(radarInertiaTravel(3f, RADAR_SETTLE_SECONDS) > 0.98f * 3f * RADAR_INERTIA_DECAY)
    }

    @Test
    fun `figure and badges stay inside the canvas for all sizes poses and zoom levels`() {
        // width dp, height dp, label radius dp: 360 dp phone card, 390 dp phone, wide column, 200% text.
        for ((width, height, label) in listOf(
            Triple(272f, 208f, 12f), Triple(302f, 208f, 12f), Triple(420f, 248f, 12f), Triple(302f, 208f, 20f),
        )) {
            val viewport = RadarViewport(width, height, label, 1f)
            assertTrue(viewport.maxZoom >= 1.25f, "No room to magnify at $width x $height: ${viewport.maxZoom}")
            for (values in profiles) {
                val mesh = RadarMesh(values)
                for (camera in poses() + RadarCamera()) for (zoom in listOf(RadarCamera.MIN_ZOOM, 1f, viewport.maxZoom)) {
                    mesh.project(camera.yaw, camera.pitch)
                    val scale = viewport.scale(mesh, zoom)
                    val originX = viewport.originX(mesh, scale)
                    val originY = viewport.originY(mesh, scale)
                    // All actual geometry, including the displaced shadow, slab base, table and halo.
                    for (point in 0 until mesh.pointCount) {
                        val x = originX + mesh.x[point] * scale
                        val y = originY + mesh.y[point] * scale
                        val inset = RADAR_VERTEX_HALO_DP - 0.01f
                        assertTrue(x in inset..width - inset && y in inset..height - inset,
                            "Mesh point $point at $x,$y zoom $zoom for ${values.toList()}")
                    }
                    val badges = mutableListOf<Offset>()
                    for (axis in 0 until 5) {
                        val x = originX + mesh.x[mesh.rim + axis] * scale
                        val y = originY + mesh.y[mesh.rim + axis] * scale
                        assertTrue(x in 4f..width - 4f && y in 4f..height - 4f, "Tip $axis at $x,$y zoom $zoom")
                        val badge = labelAnchor(viewport, axis, x, y, originX, originY, width, height)
                        assertTrue(
                            badge.x - label >= 0f && badge.x + label <= width && badge.y - label >= 0f && badge.y + label <= height,
                            "Badge $axis at $badge zoom $zoom",
                        )
                        if (axis == 0 && zoom == 1f && label < 15f && camera.isCanonical) assertEquals(x, badge.x, 0.5f, "Badge 1 left its spoke at rest zoom")
                        assertTrue((badge - Offset(x, y)).getDistance() >= label + 3f, "Badge $axis covers its value")
                        assertTrue(badges.all { (it - badge).getDistance() >= label * 2f }, "Axis labels overlap")
                        badges += badge
                    }
                }
            }
        }
    }

    @Test
    fun `keyboard turns magnifies resets and does not consume unrelated keys`() {
        val camera = RadarCamera()
        assertTrue(camera.handleRadarKey(Key.DirectionRight, 1.4f))
        assertTrue(camera.yaw > RadarCamera.DEFAULT_YAW)
        assertTrue(camera.handleRadarKey(Key.DirectionUp, 1.4f))
        assertTrue(camera.pitch > RadarCamera.DEFAULT_PITCH)
        repeat(10) { assertTrue(camera.handleRadarKey(Key.Equals, 1.4f)) }
        assertEquals(1.4f, camera.zoom)
        assertTrue(camera.handleRadarKey(Key.Minus, 1.4f))
        assertTrue(camera.zoom < 1.4f)
        assertFalse(camera.handleRadarKey(Key.Tab, 1.4f))
        assertTrue(camera.handleRadarKey(Key.MoveHome, 1.4f))
        assertTrue(camera.isCanonical)
    }

    @Test
    fun `a chart without room for facets uses the flat fallback`() {
        val density = androidx.compose.ui.unit.Density(1f)
        assertTrue(RadarViewport(302f, 208f, 12f, 1f).supportsSculpture(density))
        assertFalse(RadarViewport(120f, 80f, 12f, 1f).supportsSculpture(density))
        assertFalse(RadarViewport(0f, 0f, 12f, 1f).supportsSculpture(density))
    }

    @Test
    fun `one finger belongs to the page unless it starts sideways`() {
        fun claim(x: Float, y: Float, pinch: Float = 0f, pointers: Int = 1, mouse: Boolean = false) =
            radarClaim(Offset(x, y), pinch, pointers, mouse, touchSlop = 18f)
        assertEquals(RadarClaim.UNDECIDED, claim(10f, 5f))
        assertEquals(RadarClaim.CHART, claim(20f, 5f))
        assertEquals(RadarClaim.PAGE, claim(5f, 20f))
        assertEquals(RadarClaim.PAGE, claim(20f, 19f), "A diagonal start must still scroll")
        assertEquals(RadarClaim.CHART, claim(0f, 5f, mouse = true))
        assertEquals(RadarClaim.UNDECIDED, claim(0f, 2f, mouse = true))
        assertEquals(RadarClaim.UNDECIDED, claim(0f, 0f, pinch = 10f, pointers = 2))
        assertEquals(RadarClaim.CHART, claim(0f, 0f, pinch = 20f, pointers = 2))
    }

    @Test
    fun `wheel steps are symmetric and calm for pixels and notches`() {
        assertEquals(1f, radarWheelFactor(-1f) * radarWheelFactor(1f), 1e-5f)
        assertTrue(radarWheelFactor(-120f) in 1.05f..1.15f)
        assertTrue(radarWheelFactor(120f) in 0.85f..0.95f)
    }
}

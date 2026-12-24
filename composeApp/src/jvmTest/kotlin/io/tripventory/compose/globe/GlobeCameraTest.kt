package io.tripventory.compose.globe

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobeCameraTest {
    private val phone = GlobeFrames.viewport(390, 560, 1f, top = 130, bottom = 60)
    private val places = listOf(0.0 to 0.0, 52.2 to 21.0, -36.8 to 174.8, 64.1 to -21.9, 89.0 to 10.0, -89.5 to -140.0, 10.0 to 180.0, 10.0 to -180.0)

    private fun near(expected: GlobeVector, actual: GlobeVector, radians: Double = 1e-6, message: String = "") =
        assertTrue(GlobeVector.angle(expected, actual) < radians, "$message expected ${expected.toCoordinate()} but was ${actual.toCoordinate()}")

    @Test
    fun coordinatesSurviveTheSphereIncludingPolesAndDateLine() {
        for ((lat, lon) in places) {
            val back = GlobeVector.of(lat, lon).toCoordinate()
            assertEquals(lat, back.latitude, 1e-9)
            assertTrue(abs(abs(lon) - abs(back.longitude)) < 1e-9, "$lon became ${back.longitude}")
        }
        near(GlobeVector.of(10.0, 180.0), GlobeVector.of(10.0, -180.0), message = "Both sides of the date line are one place.")
    }

    @Test
    fun projectionAndPickingAreInverseForEveryCamera() {
        for ((lat, lon) in places) for (tilt in listOf(0.0, 35.0, 68.0)) for (heading in listOf(0.0, 137.0, 300.0)) {
            val target = GlobeVector.of(lat, lon)
            val view = phone.view(GlobeCameraPose(target, 0.5, heading, tilt))
            val at = assertNotNull(view.project(target))
            assertTrue(hypot(at.x - view.opticalCenter.x, at.y - view.opticalCenter.y) < 0.01f, "The camera looks at its target.")
            near(target, assertNotNull(view.unproject(at)), 1e-5)
            val aside = Offset(at.x + 40, at.y + 30)
            val picked = assertNotNull(view.unproject(aside))
            val again = assertNotNull(view.project(picked))
            assertTrue((again - aside).getDistance() < 0.05f)
        }
    }

    @Test
    fun headingPointsUpAndNorthIsUpByDefault() {
        val target = GlobeVector.of(48.0, 11.0)
        val north = phone.view(GlobeCameraPose(target, 1.0))
        assertTrue(north.project(GlobeVector.of(50.0, 11.0))!!.y < north.opticalCenter.y)
        assertTrue(north.project(GlobeVector.of(48.0, 13.0))!!.x > north.opticalCenter.x, "East is on the right; the globe is not mirrored.")
        val east = phone.view(GlobeCameraPose(target, 1.0, headingDegrees = 90.0))
        assertTrue(east.project(GlobeVector.of(48.0, 13.0))!!.y < east.opticalCenter.y)
    }

    @Test
    fun farSideIsOccludedAndMissesAreNotPicked() {
        val view = phone.view(GlobeCameraPose(GlobeVector.of(0.0, 0.0), GlobeCameraPose.OVERVIEW_RANGE))
        assertTrue(view.isVisible(GlobeVector.of(0.0, 60.0)))
        assertFalse(view.isVisible(GlobeVector.of(0.0, 90.0)), "Perspective hides more than half of the Earth.")
        assertFalse(view.isVisible(GlobeVector.of(0.0, 180.0)))
        assertTrue(view.isVisible(GlobeVector.of(0.0, 80.0) * 1.3), "Something high above the limb is still in sight.")
        assertNull(view.unproject(Offset(0f, 0f)), "The sky is not a place.")
    }

    @Test
    fun fittingKeepsEveryPointInsideTheFreeArea() {
        val routes = mapOf(
            "short" to (GlobeFrames.KRK to GlobeFrames.CDG),
            "atlantic" to (GlobeFrames.LHR to GlobeFrames.JFK),
            "date line" to (GlobeFrames.AKL to GlobeFrames.LAX),
            "polar" to (GlobeFrames.HEL to GlobeFrames.NRT),
        )
        for ((name, ends) in routes) {
            val points = GlobeFrames.journey(ends.first, ends.second, 0.4).routes.flatMap { it.points }
            val view = phone.view(assertNotNull(GlobeFraming.fit(points, phone)))
            for (p in points) {
                assertTrue(view.isVisible(p), "$name leaves the visible hemisphere")
                assertTrue(phone.safe.contains(view.project(p)!!), "$name is covered by an overlay")
            }
        }
        assertNull(GlobeFraming.fit(emptyList(), phone))
        val still = GlobeFraming.fit(listOf(GlobeVector.of(50.0, 19.0), GlobeVector.of(50.0, 19.0)), phone)
        assertTrue(assertNotNull(still).range >= 0.16, "A circuit back to the same airport keeps regional context.")
    }

    @Test
    fun oppositeSidesOfTheEarthStillGetAPose() {
        val points = listOf(GlobeVector.of(40.0, -3.0), GlobeVector.of(-40.0, 177.0))
        val pose = assertNotNull(GlobeFraming.fit(points, phone))
        assertEquals(GlobeCameraPose.OVERVIEW_RANGE, pose.range)
        assertTrue(GlobeVector.slerp(points[0], points[1], 0.5).length in 0.999..1.001)
    }

    @Test
    fun timelineDependsOnlyOnTheTimestamp() {
        val a = GlobeCameraPose(GlobeVector.of(52.0, 21.0), 0.4, 350.0, 20.0)
        val b = GlobeCameraPose(GlobeVector.of(35.0, 139.0), 0.6, 10.0, 40.0)
        val timeline = GlobeCameraTimeline(listOf(GlobeCameraKey(4000, b), GlobeCameraKey(0, a, holdMillis = 500)))
        assertEquals(a, timeline.poseAt(-1))
        assertEquals(a, timeline.poseAt(500))
        assertEquals(b, timeline.poseAt(9000))
        val middle = timeline.poseAt(2250)
        assertEquals(middle, timeline.poseAt(2250))
        assertTrue(middle.range > b.range, "A long move rises to keep geography in view.")
        assertTrue(middle.headingDegrees > 350 || middle.headingDegrees < 10, "Heading turns through north, not all the way around.")
        var last = timeline.poseAt(500).target
        for (t in 516..4000 step 16) {
            val next = timeline.poseAt(t.toLong()).target
            assertTrue(GlobeVector.angle(last, next) < 0.03, "No jump at $t ms")
            last = next
        }
    }

    @Test
    fun filmIsAFunctionOfProgress() {
        val scene = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5)
        val overview = GlobeFrames.fitted(scene, phone)
        val film = GlobeRouteFilm(overview, 0.87)
        val at = scene.aircraft!!
        assertEquals(overview, film.poseAt(0.0, at.position, at.headingDegrees))
        assertEquals(overview, film.poseAt(1.0, at.position, at.headingDegrees))
        val middle = film.poseAt(0.5, at.position, at.headingDegrees)
        assertEquals(middle, film.poseAt(0.5, at.position, at.headingDegrees))
        assertTrue(middle.tiltDegrees > 55 && middle.range < overview.range)
    }

    private fun settle(camera: GlobeCameraState, aircraft: GlobeAircraft?, focus: List<GlobeVector>, dt: Double = 1.0 / 60, reduced: Boolean = false): Int {
        var frames = 0
        camera.wake()
        while (camera.isMoving) {
            camera.step(dt, aircraft, focus, reduced)
            assertTrue(++frames < 2000, "The camera must come to rest.")
        }
        return frames
    }

    @Test
    fun cameraComesToRestAndRespectsReducedMotion() {
        val scene = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.5)
        val focus = scene.routes.flatMap { it.points }
        val camera = GlobeCameraState().apply { updateViewport(phone) }
        assertFalse(camera.isReady)
        val opening = settle(camera, scene.aircraft, focus)
        assertTrue(opening > 20)
        assertEquals(GlobeFraming.fit(focus, phone), camera.pose)

        camera.select(GlobeCameraMode.CHASE)
        settle(camera, scene.aircraft, focus)
        near(scene.aircraft!!.position, camera.pose.target)
        assertEquals(GlobeFraming.CHASE_TILT, camera.pose.tiltDegrees, 0.01)

        val still = GlobeCameraState().apply { updateViewport(phone) }
        assertEquals(1, settle(still, scene.aircraft, focus, reduced = true), "Reduced motion goes straight to the result.")
        still.select(GlobeCameraMode.FOLLOW)
        assertEquals(1, settle(still, scene.aircraft, focus, reduced = true))
    }

    @Test
    fun trackingLandsOnTheSamePoseAtAnyFrameRate() {
        val scene = GlobeFrames.journey(GlobeFrames.AKL, GlobeFrames.LAX, 0.5)
        val focus = scene.routes.flatMap { it.points }
        val poses = listOf(1.0 / 120, 1.0 / 60, 1.0 / 24).map { dt ->
            GlobeCameraState().apply { updateViewport(phone); select(GlobeCameraMode.CHASE); settle(this, scene.aircraft, focus, dt) }.pose
        }
        assertTrue(poses.all { it == poses.first() })
    }

    @Test
    fun aHandAlwaysTakesOverButTrackingSurvivesZoom() {
        val scene = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.5)
        val focus = scene.routes.flatMap { it.points }
        val camera = GlobeCameraState().apply { updateViewport(phone) }
        assertFalse(camera.drag(10f, 0f), "Nothing to grab before the first frame.")
        settle(camera, scene.aircraft, focus)

        camera.select(GlobeCameraMode.FOLLOW)
        settle(camera, scene.aircraft, focus)
        assertFalse(camera.zoom(1.5))
        assertEquals(GlobeCameraMode.FOLLOW, camera.mode)
        assertTrue(camera.drag(-60f, 0f))
        assertEquals(GlobeCameraMode.FREE, camera.mode)
        val before = camera.pose
        assertTrue(before.target.toCoordinate().longitude > scene.aircraft!!.position.toCoordinate().longitude, "Dragging left reveals the east.")
        camera.release(Offset(-900f, 0f))
        settle(camera, scene.aircraft, focus)
        assertTrue(camera.pose.target != before.target, "A flick coasts and then stops.")

        camera.select(GlobeCameraMode.CHASE)
        settle(camera, scene.aircraft, focus)
        assertFalse(camera.drag(80f, 0f), "Around a chased aircraft a drag orbits.")
        settle(camera, scene.aircraft, focus)
        near(scene.aircraft!!.position, camera.pose.target)
        repeat(40) { camera.zoom(1.3) }
        settle(camera, scene.aircraft, focus)
        assertTrue(camera.pose.range >= GlobeCameraPose.MIN_RANGE)
    }

    @Test
    fun aircraftNeverSpinsAroundWhenItsHeadingPassesNorth() {
        val start = GlobeAircraft(GlobeVector.of(10.0, 10.0), 355.0)
        val camera = GlobeCameraState()
        camera.step(0.016, start, emptyList(), false)
        repeat(30) {
            camera.step(0.016, start.copy(headingDegrees = 5.0), emptyList(), false)
            val h = camera.aircraft!!.headingDegrees
            assertTrue(h >= 354.9 || h <= 5.1, "Heading went through $h")
        }
    }

    @Test
    fun zoomingTowardsAPointKeepsItUnderTheCursor() {
        val scene = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5)
        val camera = GlobeCameraState().apply { updateViewport(phone) }
        settle(camera, null, scene.routes.flatMap { it.points })
        camera.select(GlobeCameraMode.FREE)
        val cursor = Offset(phone.size.width * 0.62f, phone.size.height * 0.55f)
        val place = phone.view(camera.pose).unproject(cursor)!!
        repeat(5) { camera.zoom(1.2, cursor) }
        val now = phone.view(camera.pose).project(place)!!
        assertTrue((now - cursor).getDistance() < 45f, "Drifted ${(now - cursor).getDistance()} px")
    }

    @Test
    fun slowDevicesGetTheEconomyTierAndFastOnesDoNot() {
        val fast = GlobePace().apply {
            repeat(200) { record(1.0 / 60) }
            repeat(GlobePace.WINDOW - 1) { record(0.06) }
            resetWindow() // lifecycle discontinuity; the suspended interval is not recorded
            repeat(GlobePace.WINDOW) { record(1.0 / 60) }
        }
        assertEquals(GlobeDetail.MOVING, fast.detail, "A lifecycle discontinuity resets the partial sample window.")
        val slow = GlobePace().apply { repeat(GlobePace.WINDOW) { record(0.06) } }
        assertEquals(GlobeDetail.ECONOMY, slow.detail)
    }

    @Test
    fun verySlowMovingFramesActuallyReduceDetail() {
        val pace = GlobePace()
        repeat(GlobePace.WINDOW) { pace.record(0.25) }
        assertEquals(GlobeDetail.ECONOMY, pace.detail)
    }

    @Test
    fun genuinelySlowForegroundFramesOverOneSecondStillCount() {
        val pace = GlobePace()
        repeat(GlobePace.WINDOW) { pace.record(1.2) }
        assertEquals(GlobeDetail.ECONOMY, pace.detail)
        pace.resetWindow()
        assertEquals(GlobeDetail.ECONOMY, pace.detail)
    }

    @Test
    fun pauseRetiresInertiaAndResumesOnlyCurrentTrackingTarget() {
        val scene = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.5)
        val current = scene.aircraft!!
        val focus = scene.routes.flatMap { it.points }
        val camera = GlobeCameraState().apply { updateViewport(phone) }
        settle(camera, current, focus)
        camera.select(GlobeCameraMode.FREE)
        camera.drag(40f, 20f)
        camera.release(Offset(800f, 40f))
        camera.step(0.016, current, focus, false)
        val before = camera.pose
        camera.pauseMotion()
        assertFalse(camera.isMoving)
        camera.step(0.0, current, focus, true)
        settle(camera, current, focus)
        assertEquals(before, camera.pose, "A stale free-camera flick must never resume.")

        camera.select(GlobeCameraMode.CHASE)
        camera.step(0.016, current, focus, false)
        camera.pauseMotion()
        val latest = current.copy(position = GlobeVector.of(45.0, 15.0))
        camera.step(0.0, latest, focus, true)
        assertEquals(latest, camera.aircraft)
        near(latest.position, camera.pose.target)
        assertFalse(camera.isMoving)
    }

    @Test
    fun missingCoordinatesStillShowAnInteractiveEarth() {
        val camera = GlobeCameraState()
        camera.updateViewport(phone)
        camera.step(0.016, null, emptyList(), reducedMotion = true)
        assertTrue(camera.isReady)
        assertEquals(GlobeCameraPose.OVERVIEW_RANGE, camera.pose.range)
    }

    @Test
    fun overviewShowsFullDiscAndManualMovementLeavesOverview() {
        val camera = GlobeCameraState()
        val focus = listOf(GlobeVector.of(50.0, 19.0), GlobeVector.of(49.0, 2.0))
        camera.updateViewport(phone)
        camera.select(GlobeCameraMode.OVERVIEW)
        camera.step(0.016, null, focus, reducedMotion = true)
        assertEquals(GlobeCameraPose.OVERVIEW_RANGE, camera.pose.range)
        assertEquals(0.0, camera.pose.tiltDegrees)
        assertTrue(camera.drag(20f, 0f))
        assertEquals(GlobeCameraMode.FREE, camera.mode)
    }
}

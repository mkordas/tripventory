package io.tripventory.compose.fingerprint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FingerprintMotionTest {
    private val counts = listOf(0, 1, 2, 3, 5, 10, 15, 20, 30, 35, 50, 75, 100, 133, 150, 175, 200, 249)

    private fun FingerprintViewState.run(seconds: Float, each: (FingerprintPose, FingerprintPose) -> Unit = { _, _ -> }) {
        var t = 0f
        while (t < seconds) { val before = pose; step(1f / 60); each(before, pose); t += 1f / 60 }
    }
    private fun view(count: Int = 40) = FingerprintViewState(FingerprintMode.FINGERPRINT, count).apply { setClock(FingerprintClock.even(count), count) }

    @Test
    fun changingTheViewIsOneContinuousMovementOfTheSameObject() {
        val view = view()
        view.show(FingerprintMode.SCULPTURE)
        var largest = 0f
        var last = 0f
        var time = 0f
        view.run(4f) { before, after ->
            assertTrue(after.tilt >= before.tilt - 1e-4f, "never goes back")
            largest = max(largest, after.tilt - before.tilt)
            time += 1f / 60
            if (abs(after.tilt - FingerprintMode.SCULPTURE.tilt) > 0.02f) last = time
            assertEquals(40f, after.count)
        }
        assertTrue(largest < 0.045f, "no jump: $largest")
        assertTrue(last in 1.0f..1.8f, "takes $last seconds")
        assertEquals(FingerprintMode.SCULPTURE.tilt, view.pose.tilt, 1e-3f)
        assertFalse(view.isMoving, "a settled piece asks for no frames")
    }

    @Test
    fun aTransitionTurnsAroundHalfwayWithoutAJump() {
        val view = view()
        view.show(FingerprintMode.SCULPTURE)
        view.run(0.5f)
        val halfway = view.pose.tilt
        assertTrue(halfway > 0.1f)
        view.show(FingerprintMode.FINGERPRINT)
        view.run(3f) { before, after -> assertTrue(abs(after.tilt - before.tilt) < 0.05f) }
        assertEquals(0f, view.pose.tilt, 1e-3f)
    }

    @Test
    fun aFlickRunsOutAndADoubleTapComesHome() {
        val view = view()
        view.show(FingerprintMode.SCULPTURE); view.run(4f)
        view.touch(true); view.drag(40f, 0f, 200f); view.run(0.02f)
        val released = view.pose.yaw
        view.release(900f, 200f)
        view.run(0.3f)
        assertNotEquals(released, view.pose.yaw)
        view.run(6f)
        assertFalse(view.isMoving)
        view.reset(); view.run(4f)
        assertEquals(FingerprintMode.SCULPTURE.yaw, view.pose.yaw.mod((2 * PI).toFloat()), 0.01f)
    }

    @Test
    fun zoomKeepsThePointUnderTheFingersAndStaysWithinLimits() {
        val view = view()
        view.zoomBy(2f, 100f, 50f); view.run(0.05f)
        assertEquals(-100f, view.pose.panX, 1f)
        assertEquals(-50f, view.pose.panY, 1f)
        repeat(20) { view.zoomBy(2f) }
        view.run(0.05f)
        assertEquals(FingerprintPose.MAX_ZOOM, view.pose.zoom, 1e-3f)
    }

    @Test
    fun reducedMotionArrivesAtOnceAndNeverPlays() {
        val view = view().apply { reducedMotion = true }
        view.show(FingerprintMode.SCULPTURE); view.step(1f / 60)
        assertEquals(FingerprintMode.SCULPTURE.tilt, view.pose.tilt)
        view.togglePlay(); view.toggleTurning(); view.step(1f / 60)
        assertFalse(view.isMoving)
        assertEquals(40f, view.pose.count)
    }

    @Test
    fun playbackRunsBothWaysAndEndsToday() {
        val view = view()
        view.togglePlay()
        var previous = 0f
        view.run(1.5f) { _, after -> assertTrue(after.count >= previous); previous = after.count }
        assertTrue(view.playing && view.count < 40f)
        view.togglePlay()
        val paused = view.count
        view.run(0.5f)
        assertEquals(paused, view.count)
        view.seekCount(12); view.run(0.05f)
        assertEquals(12f, view.count, 0.01f)
        view.seekCount(3); view.run(0.05f)
        assertEquals(3f, view.count, 0.01f)
        view.seek(1f); view.run(0.05f)
        assertEquals(40f, view.count)
    }

    @Test
    fun changingThePaceKeepsTheSameCountriesInView() {
        val days = listOf(0, 10, 4000, 4010, 8000, 9000)
        val view = view(6)
        view.seekCount(3); view.run(0.05f)
        view.setClock(FingerprintClock.calendar(days), 6); view.run(0.05f)
        assertEquals(3f, view.count, 0.01f)
    }

    @Test
    fun clocksRevealEveryCountryInOrder() {
        for (n in counts.filter { it > 0 }) {
            for (clock in listOf(FingerprintClock.even(n), FingerprintClock.calendar(List(n) { i -> if (i < 2 && n > 3) null else i * i }))) {
                assertEquals(n.toFloat(), clock.count(1f))
                var last = -1f
                for (i in 0..500) { val c = clock.count(i / 500f); assertTrue(c >= last, "$n at $i"); last = c }
                for (k in 1..n) assertTrue(clock.count(clock.progress(k)) >= k - 0.001f, "$n: $k")
            }
        }
    }

    /** Plain rings are enough here: only the order counts. */
    private fun performance(total: Int, vararg newcomers: Int) =
        FingerprintPerformance(FingerprintJoin(FingerprintLayout.of(List(total) { FingerprintGeometry.placeholder("C$it") }), newcomers))

    @Test
    fun newCountriesSettleExactlyIntoTheResultingPiece() {
        for ((total, newcomers) in listOf(1 to intArrayOf(0), 2 to intArrayOf(1), 40 to intArrayOf(39), 40 to intArrayOf(5), 60 to IntArray(20) { it * 3 }, 133 to IntArray(100) { 33 + it })) {
            for (mode in FingerprintMode.entries) {
                val home = FingerprintPose.of(mode, total)
                val performance = performance(total, *newcomers)
                val end = performance.pose(performance.seconds, home)
                assertEquals(home.count, end.count, 1e-3f)
                assertEquals(home.tilt, end.tilt, 1e-4f); assertEquals(home.yaw, end.yaw, 1e-4f)
                val arrival = end.arrival!!
                assertEquals(newcomers.size, arrival.landed)
                assertEquals(1f, arrival.room, 1e-4f)
                for (j in newcomers.indices) assertEquals(1f, arrival.join.settle(j, performance.contact), 1e-4f)
            }
        }
    }

    @Test
    fun theMoreCountriesArriveTheFasterTheyFollowAndNobodyWaitsLong() {
        val sizes = listOf(1, 2, 5, 20, 60, 150, 240)
        val joins = sizes.map { n -> FingerprintJoin(FingerprintLayout.of(List(n + 1) { FingerprintGeometry.placeholder("C$it") }), IntArray(n) { it + 1 }) }
        assertTrue(joins.first().seconds < 4.2f)
        assertTrue(joins.all { it.seconds <= 6.5f }, "${joins.map { it.seconds }}")
        for ((less, more) in joins.zipWithNext()) assertTrue(more.seconds / more.newcomers.size < less.seconds / less.newcomers.size)
        for (join in joins.filter { it.newcomers.size > 2 }) {
            val gaps = (1 until join.newcomers.size).map { join.landing(it) - join.landing(it - 1) }
            gaps.zipWithNext().forEach { (a, b) -> assertTrue(b < a + 1e-4f, "each one follows faster") }
            for (j in join.newcomers.indices) assertEquals(1f, join.drop(j, join.landing(j)), 1e-3f)
        }
    }

    @Test
    fun aRevealMovesWithoutAJump() {
        for (newcomers in listOf(intArrayOf(59), IntArray(20) { it * 3 })) {
            val performance = performance(60, *newcomers); val home = FingerprintPose.of(FingerprintMode.FINGERPRINT, 60)
            var last = performance.pose(0f, home)
            for (i in 1..(performance.seconds * 60).toInt()) {
                val now = performance.pose(i / 60f, home)
                assertTrue(abs(now.tilt - last.tilt) < 0.04f && now.count - last.count in 0f..1.2f, "frame $i")
                last = now
            }
        }
    }

    @Test
    fun aRevealReportsItsContactOnceAndEnds() {
        val view = view()
        view.perform(performance(40, 39))
        var contacts = 0
        repeat(60 * 7) { if (view.step(1f / 60)) contacts++ }
        assertEquals(1, contacts)
        assertEquals(null, view.performance)
        assertFalse(view.isMoving)
        assertEquals(40f, view.count)
    }

    @Test
    fun touchingThePieceSkipsTheReveal() {
        val view = view()
        view.perform(performance(40, 39))
        view.run(1f)
        view.touch(true)
        assertEquals(null, view.performance)
        view.release(0f, 200f); view.run(4f)
        assertEquals(FingerprintPose.of(FingerprintMode.FINGERPRINT, 40), view.pose)
    }

    @Test
    fun theFilmIsShortContinuousAndHasNoCutWhereItRepeats() {
        for (n in counts.filter { it > 0 }) {
            val reel = FingerprintReel(n)
            assertTrue(reel.seconds in 10f..15f, "$n")
            val first = reel.pose(0f)
            val last = reel.pose(reel.seconds - 0.0005f)
            assertEquals(first.count, last.count, 0.05f, "$n")
            assertEquals(first.tilt, last.tilt, 0.01f)
            assertEquals(0f, abs(last.yaw - first.yaw).mod((2 * PI).toFloat()).let { minOf(it, (2 * PI).toFloat() - it) }, 0.01f)
            assertEquals(first.zoom, last.zoom, 0.01f)
            assertEquals(0f, reel.title(0f)); assertEquals(0f, reel.title(reel.seconds - 0.001f), 0.01f)
            var before = first
            for (i in 1 until (reel.seconds * 60).toInt()) {
                val now = reel.pose(i / 60f)
                assertTrue(abs(now.tilt - before.tilt) < 0.03f && abs(now.yaw - before.yaw) < 0.06f, "$n frame $i")
                before = now
            }
            assertEquals(n.toFloat(), reel.pose(reel.poster).count)
        }
    }

    @Test
    fun evolutionStagesGrowAndEndComplete() {
        for (n in 4..249) {
            val stages = fingerprintStages(n)
            assertEquals(4, stages.size)
            assertEquals(stages.distinct().sorted(), stages, "$n")
            assertEquals(n, stages.last())
        }
    }

    @Test
    fun newcomersStayHiddenUntilTheirReveal() {
        val home = FingerprintPose.of(FingerprintMode.FINGERPRINT, 40)
        for (newcomers in listOf(intArrayOf(39), intArrayOf(5, 20))) {
            val performance = performance(40, *newcomers); val before = performance.before(home)
            assertEquals(performance.pose(0f, home), before)
            assertEquals(40f - newcomers.size, before.count)
            assertEquals(0, before.arrival?.landed)
            for (j in newcomers.indices) assertEquals(0f, before.arrival!!.join.drop(j, 0f))
        }
    }

    @Test
    fun theOutlinesStayThemselvesWhenTheyAreTurnedAndLeadBackToTheRings() {
        val view = view()
        view.show(FingerprintMode.OUTLINES); view.run(4f)
        assertEquals(FingerprintPose.of(FingerprintMode.OUTLINES, 40), view.pose)
        view.touch(true); view.drag(20f, -200f, 200f); view.release(0f, 200f); view.run(4f)
        assertEquals(FingerprintMode.OUTLINES, view.mode)
        assertTrue(view.pose.tilt > 0.5f)
        view.show(FingerprintMode.FINGERPRINT); view.run(4f)
        assertEquals(0f, view.pose.pile); assertEquals(0f, view.pose.tilt)
    }
}

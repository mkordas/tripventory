package io.tripventory.shared.domain.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineRoadsTest {
    private val near = .00002
    private fun line(vararg corners: Pair<Double, Double>) = corners.toList().zipWithNext { a, b ->
        (0 until 60).map { val t = it / 60.0; TimelineVector.of(a.first + (b.first - a.first) * t, a.second + (b.second - a.second) * t) }
    }.flatten() + corners.last().let { TimelineVector.of(it.first, it.second) }
    private fun epochs(points: List<TimelineVector>) = LongArray(points.size) { 1_000L * it }
    private fun length(points: List<TimelineVector>) = points.zipWithNext { a, b -> (b - a).length }.sum()

    @Test fun aPlainRoadStaysAsItIs() {
        val road = line(45.0 to 15.0, 45.1 to 15.1, 45.2 to 15.1)
        assertNull(TimelineRoads.of(road, epochs(road), near))
    }

    @Test fun roadsDrivenAgainAreDrawnOnceAndTheEndsStay() {
        val base = 45.0 to 15.0; val far = 45.3 to 15.0; val side = 45.15 to 15.2; val crossing = 45.15 to 15.0
        val road = line(base, far, base, far, crossing, side, crossing, base, far, base)
        val roads = assertNotNull(TimelineRoads.of(road, epochs(road), near))
        assertTrue((roads.points.first() - road.first()).length < near && (roads.points.last() - road.last()).length < near)
        assertTrue(length(roads.points) < length(road) * .5)
        assertEquals(roads.points.size, roads.epochs.size)
        assertTrue(roads.epochs.toList().zipWithNext().all { (a, b) -> a <= b })
        // Nothing that was driven is missing, and nothing else is drawn.
        val drawn = roads.points + roads.sides.flatMap { it.points }
        assertTrue(road.all { p -> drawn.any { (it - p).length < near * 3 } })
        assertTrue(drawn.all { p -> road.any { (it - p).length < near * 3 } })
        assertTrue(roads.sides.all { it.from in 0.0..1.0 && it.to in it.from..1.0 && it.points.size > 1 })
    }

    @Test fun aRoundTripStaysRound() {
        val road = line(45.0 to 15.0, 45.2 to 15.0, 45.2 to 15.2, 45.0 to 15.2, 45.0 to 15.0).let { it + it.drop(1) + it.drop(1) }
        val points = assertNotNull(TimelineRoads.of(road, epochs(road), near)).points
        for (corner in listOf(45.2 to 15.0, 45.2 to 15.2, 45.0 to 15.2)) assertTrue(points.any { (it - TimelineVector.of(corner.first, corner.second)).length < near * 4 })
    }
}

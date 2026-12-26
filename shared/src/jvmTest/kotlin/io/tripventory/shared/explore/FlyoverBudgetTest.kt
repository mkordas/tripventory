package io.tripventory.shared.explore

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue

class FlyoverBudgetTest {
    @Test
    fun backgroundEstimateForOneHundredDistinctRoutesAcrossCurrentEditionSize() = runBlocking(Dispatchers.Default) {
        val index = ExploreIndex(List(1_600) { i ->
            ExplorePlace("p$i", "Test", (i % 40) - 20.0, (i / 40) - 20.0, null, null, null, i,
                emptyList(), emptyList(), null, 0, emptyList(), AutoVisitMode.OFF)
        })
        val flights = List(1_000) { FlightRouteInput("COMPLETED", "AAA", "B${it % 100}") }
        val (estimate, elapsed) = measureTimedValue {
            FlyoverStats.estimate(index, flights, null) { code ->
                if (code == "AAA") GeoCoordinate(0.0, 0.0) else GeoCoordinate(0.0, code.drop(1).toDouble() + 1.0)
            }
        }
        assertEquals(FlyoverEstimate(20, false), estimate)
        println("Flyover background, 1600 places × 100 unique routes: $elapsed")
        assertTrue(elapsed.inWholeMilliseconds < 2_000, "Background budget exceeded: $elapsed")
    }
}

package io.tripventory.aviation.application

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightPulseCalibrationTest {
    @Test
    fun holdoutUsesOneLicensedObservationPerOccurrenceAndDisablesOnDrift() {
        val split = Instant.parse("2028-01-01T00:00:00Z")
        val asOf = split.plusSeconds(10 * 86400)
        fun samples(training: Boolean) = List(if (training) 500 else 200) { n ->
            val start = split.plusSeconds(if (training) -3 * 86400L else 3 * 86400L)
            val actual = start.plusSeconds((60 + n % 100 - 50) * 60L)
            PulseSample("EXAMPLE-$training-$n", true, start, start.minusSeconds(86400),
                actual.plusSeconds(60), actual, 60, 0)
        }
        val training = samples(true)
        val test = samples(false)
        val excluded = test.map { it.copy(occurrence = "OTHER-" + it.occurrence, licensed = false) }
        val late = test.map { it.copy(issued = it.scheduled.minusSeconds(60), forecastMinutes = 0) }
        for (horizon in FlightPulseCalibration.horizons) {
            val result = FlightPulseCalibration.evaluate(training + test + test + excluded + late, split, asOf, horizon, 60)
            val score = requireNotNull(result.report)
            assertEquals(200, score.count)
            assertEquals(25.0, score.mae)
            assertEquals(45.0, score.p90)
            assertEquals(.81, score.intervalCoverage)
            assertEquals(0.0, score.calibrationError, .000001)
            assertTrue(result.enabled)
            assertEquals(listOf(0, 21, 79), result.probabilities)
            val missing = late.take(100).map { it.copy(occurrence = "LATE-" + it.occurrence) }
            val sparse = FlightPulseCalibration.evaluate(training + test + missing, split, asOf, horizon, 60)
            assertEquals(2.0 / 3, requireNotNull(sparse.report).coverage)
            assertFalse(sparse.enabled)
            val drift = test.map { it.copy(forecastMinutes = 140) }
            assertFalse(FlightPulseCalibration.evaluate(training + drift, split, asOf, horizon, 60).enabled)
            assertFalse(FlightPulseCalibration.evaluate(training + test.take(10), split, asOf, horizon, 60).enabled)
        }
    }
}

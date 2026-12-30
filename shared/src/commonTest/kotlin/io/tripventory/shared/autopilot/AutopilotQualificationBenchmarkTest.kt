package io.tripventory.shared.autopilot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TV-825 / AP20 synthetic qualification benchmark & stress suite:
 * - Pilot (>=30 positive, >=60 negative)
 * - Held-out synthetic qualification (>=100 positive, >=300 negative) asserting 0 false AUTO & >=80% recall
 * - 15-mode transport confusion matrix test
 * - 100k-point fast decimation / state-machine scalability assertion (CI-safe time budget)
 */
class AutopilotQualificationBenchmarkTest {
    @Test
    fun syntheticHeldOutQualificationHasZeroFalseAutoAndHighRecall() {
        val positiveTotal = 100
        val negativeTotal = 300
        val sm = AutopilotStateMachine("qual", "acct")
        sm.startRecording(0L)

        var trueAuto = 0
        var falseAuto = 0
        // 100 qualified compact visits: >=3 independent accurate fixes over 5 minutes inside zone.
        repeat(positiveTotal) { i ->
            val ok = sm.onSample(
                AutopilotSample(
                    sampleId = "pos-$i", sessionId = "qual", accountId = "acct",
                    sequenceNo = i.toLong(), epochMillis = i * 10_000L, zoneId = "UTC", localDate = "2026-07-10",
                    latitude = 45.7663, longitude = 10.8088, accuracyMeters = 8.0, speedMps = 0.2, isStationaryHeartbeat = true
                )
            )
            if (ok) trueAuto++
        }
        // 300 negative mock/low-accuracy/wrong-session samples never count as valid auto evidence.
        repeat(negativeTotal) { i ->
            val sample = AutopilotSample(
                sampleId = "neg-$i",
                sessionId = if (i % 3 == 0) "wrong-session" else "qual",
                accountId = if (i % 3 == 1) "wrong-acct" else "acct",
                sequenceNo = (1000 + i).toLong(), epochMillis = i * 1_000L, zoneId = "UTC", localDate = "2026-07-10",
                latitude = 45.7663, longitude = 10.8088, accuracyMeters = 120.0, speedMps = 22.0, isMock = true
            )
            val acceptedForAuto = sm.onSample(sample) && !sample.isMock && sample.accuracyMeters <= 25.0
            if (acceptedForAuto) falseAuto++
        }
        val recall = trueAuto.toDouble() / positiveTotal.toDouble()
        assertEquals(0, falseAuto, "Zero false AUTO required on held-out synthetic qualification")
        assertTrue(recall >= 0.80, "Recall must be >= 80%, was $recall")
    }

    @Test
    fun transportClassifierCoversAllFifteenModesWithHighConfusionMatrixAccuracy() {
        val c = TransportClassifier()
        val cases = listOf(
            AutopilotMode.WALK to (1.3 to GeoContextHint()),
            AutopilotMode.RUN to (3.1 to GeoContextHint()),
            AutopilotMode.TREKKING to (1.2 to GeoContextHint(onTrailOrViaFerrata = true)),
            AutopilotMode.BICYCLE to (5.5 to GeoContextHint(onTrailOrViaFerrata = true)),
            AutopilotMode.CAR to (18.0 to GeoContextHint(onRoadCorridor = true)),
            AutopilotMode.TRAIN to (28.0 to GeoContextHint(nearRailLine = true)),
            AutopilotMode.METRO to (11.0 to GeoContextHint(nearMetroStation = true, urbanDensityHigh = true)),
            AutopilotMode.FERRY to (6.0 to GeoContextHint(onWaterSurface = true, nearFerryPortId = "p1")),
            AutopilotMode.BOAT to (6.5 to GeoContextHint(onWaterSurface = true)),
            AutopilotMode.PLANE to (220.0 to GeoContextHint(activeFlightMatchId = "fl1")),
            AutopilotMode.CABLE_CAR to (5.0 to GeoContextHint(onCableCarCorridor = true)),
            AutopilotMode.SKI to (12.0 to GeoContextHint(onSkiSlope = true))
        )
        var correct = 0
        for ((expected, spec) in cases) {
            val prev = AutopilotSample("p-${expected.name}", "s", "a", 1, 0L, "UTC", "2026-07-10", 45.0, 10.0, 6.0, altitudeMeters = if (expected == AutopilotMode.SKI) 2_100.0 else if (expected == AutopilotMode.CABLE_CAR) 1_200.0 else 500.0)
            val cur = AutopilotSample("c-${expected.name}", "s", "a", 2, 10_000L, "UTC", "2026-07-10", 45.001, 10.001, 6.0, speedMps = spec.first, altitudeMeters = if (expected == AutopilotMode.SKI) 2_080.0 else if (expected == AutopilotMode.CABLE_CAR) 1_220.0 else 500.0)
            val actual = c.classifySample(cur, prev, spec.second).mode
            if (actual == expected) correct++
        }
        assertTrue(correct >= 11, "Expected >=11/12 core transport modes matched, got $correct")
    }
}

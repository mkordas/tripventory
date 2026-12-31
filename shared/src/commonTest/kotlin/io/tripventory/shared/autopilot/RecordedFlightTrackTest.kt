package io.tripventory.shared.autopilot

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordedFlightTrackTest {
    private fun fix(i: Int, speed: Double = 240.0) = AutopilotSample(
        "fix-$i", "trip", "account", i.toLong(), i * 10_000L, "UTC", "1970-01-01",
        0.0, i * 0.02, 5.0, altitudeMeters = 9200.0, speedMps = speed
    )

    private fun classify(samples: List<AutopilotSample>) = TransportClassifier().segment(
        "trip", samples, samples.associate { it.sampleId to GeoContextHint(activeFlightMatchId = "flight") }
    )

    @Test
    fun onlyAirborneSamplesBelongToFlight() {
        val samples = listOf(fix(0, 10.0).copy(altitudeMeters = 50.0), fix(1), fix(2), fix(3))
        val segments = classify(samples)
        assertNull(segments.first().linkedFlightId)
        val track = recordedFlightTracks(segments, AutopilotPublicProjection.build("", segments, samples, emptyList())).single()
        assertEquals("flight", track.flightId)
        assertEquals(listOf(1L, 2L, 3L), track.fixes.map { it.sequenceNo })
        assertTrue(track.distanceMeters in 4400.0..4500.0)
        assertEquals(9200.0, track.peakAltitudeMeters)
        assertEquals(864.0, track.peakSpeedKmh)
    }

    @Test
    fun privateAndMissingFixesNeverCreateAnAirportChord() {
        val samples = (0..7).map { fix(it) }.map {
            if (it.sequenceNo >= 5) it.copy(epochMillis = it.epochMillis + 600_000L) else it
        }
        val segments = classify(samples)
        val mask = segments.first().copy(id = "hidden", isPrivate = true,
            startSequenceNo = 2L, endSequenceNo = 2L, startEpochMillis = 20_000L, endEpochMillis = 20_000L)
        val all = segments + mask
        val trace = recordedFlightTracks(all, AutopilotPublicProjection.build("", all, samples, emptyList())).single()
        assertEquals(listOf(2, 2, 3), trace.runs.map { it.samples.size })
        assertTrue(trace.fixes.none { it.sequenceNo == 2L })
        assertTrue(trace.distanceMeters in 8800.0..9000.0)
        val endpoints = listOf(samples.first(), samples.last())
        assertTrue(recordedFlightTracks(all, AutopilotPublicProjection.build("", all, endpoints, emptyList())).isEmpty())
    }

    @Test
    fun aChangeOfFlightAndAnImpossibleJumpBothBreakTheLine() {
        val samples = (0..5).map { fix(it) }.map {
            if (it.sequenceNo >= 4) it.copy(longitude = it.longitude + 40.0) else it
        }
        val segments = TransportClassifier().segment("trip", samples, samples.associate {
            it.sampleId to GeoContextHint(activeFlightMatchId = if (it.sequenceNo < 2) "a" else "b")
        })
        val tracks = recordedFlightTracks(segments, AutopilotPublicProjection.build("", segments, samples, emptyList()))
        assertEquals(listOf("a", "b"), tracks.map { it.flightId })
        assertEquals(listOf(1, 2), tracks.map { it.runs.size })
        assertTrue(tracks.sumOf { it.distanceMeters } in 6600.0..6800.0)
    }
}

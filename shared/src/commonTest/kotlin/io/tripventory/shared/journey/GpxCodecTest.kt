package io.tripventory.shared.journey

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxCodecTest {
    private val t0 = 1_700_000_000_000L
    private fun min(m: Long) = t0 + m * 60_000L

    @Test
    fun roundTripKeepsCoordinatesTimesAndEscapesTheName() {
        val points = listOf(GpxPoint(48.8566, 2.3522, min(0), 35.0), GpxPoint(45.764, 4.8357, min(240)))
        val xml = GpxCodec.write("Paris & <Lyon>", points)
        assertTrue("Paris &amp; &lt;Lyon&gt;" in xml)
        assertEquals(points, GpxCodec.parse(xml).points)
    }

    @Test
    fun discontinuousTracksPreserveSegmentsAndDoNotInferDwellAcrossHiddenTime() {
        val points = listOf(
            GpxPoint(48.85, 2.35, min(0)),
            GpxPoint(48.85, 2.35, min(60), discontinuityBefore = true),
            GpxPoint(48.851, 2.35, min(61))
        )
        val xml = GpxCodec.write("Public route", points)
        assertEquals(2, Regex("<trkseg>").findAll(xml).count())
        val decoded = GpxCodec.parse(xml).points
        assertEquals(points, decoded)
        assertEquals(listOf(GpxSuggestionKind.START, GpxSuggestionKind.END), GpxCodec.suggestStops(decoded).map { it.kind })
    }

    @Test
    fun missingOrBadTimeStaysUnknownInsteadOfInventedNoon() {
        val xml = """<gpx><trk><trkseg><trkpt lat="1" lon="2"></trkpt><trkpt lat="3" lon="4"><time>nonsense</time></trkpt><trkpt lat="5" lon="6"/></trkseg></trk></gpx>"""
        val result = GpxCodec.parse(xml)
        assertEquals(3, result.points.size)
        assertTrue(result.points.all { it.timeMillis == null })
    }

    @Test
    fun invalidCoordinatesAreSkippedWithAWarning() {
        val xml = """<gpx><trkpt lat="95" lon="2"/><trkpt lat="x" lon="2"/><trkpt lat='10' lon='20'/></gpx>"""
        val result = GpxCodec.parse(xml)
        assertEquals(listOf(GpxPoint(10.0, 20.0)), result.points)
        assertEquals(1, result.warnings.size)
    }

    @Test
    fun rejectsDoctypeNonGpxAndEmptyFiles() {
        assertFailsWith<IllegalArgumentException> { GpxCodec.parse("""<!DOCTYPE x [<!ENTITY a "b">]><gpx><trkpt lat="1" lon="2"/></gpx>""") }
        assertFailsWith<IllegalArgumentException> { GpxCodec.parse("<kml/>") }
        assertFailsWith<IllegalArgumentException> { GpxCodec.parse("<gpx></gpx>") }
    }

    @Test
    fun routePointsAreReadOnlyWhenThereIsNoTrack() {
        assertEquals(1, GpxCodec.parse("""<gpx><rte><rtept lat="1" lon="2"/></rte></gpx>""").points.size)
        assertEquals(1, GpxCodec.parse("""<gpx><rte><rtept lat="1" lon="2"/></rte><trk><trkseg><trkpt lat="3" lon="4"/></trkseg></trk></gpx>""").points.size)
    }

    @Test
    fun dwellNeedsMoreThanTwentyMinutesWithinThreeKm() {
        val drive = GpxPoint(50.0, 14.0, min(0))
        val stay = (0..5).map { GpxPoint(50.5 + it * 0.001, 15.0, min(60L + it * 5)) } // 25 min, ~0.5 km
        val shortStop = (0..2).map { GpxPoint(51.0, 16.0 + it * 0.001, min(200L + it * 10)) } // exactly 20 min: not enough
        val end = GpxPoint(52.0, 17.0, min(400))
        val kinds = GpxCodec.suggestStops(listOf(drive) + stay + shortStop + end)
        assertEquals(listOf(GpxSuggestionKind.START, GpxSuggestionKind.DWELL, GpxSuggestionKind.END), kinds.map { it.kind })
        assertEquals(25L, kinds[1].dwellMinutes)
    }

    @Test
    fun denselySampledShortAndExactlyTwentyMinuteRunsHaveNoDwells() {
        val points = (0..1200).map { seconds ->
            GpxPoint(50.0 + (seconds % 20) * 0.00001, 14.0, t0 + seconds * 1000L)
        }
        val proposed = GpxCodec.suggestStops(points)
        assertEquals(listOf(GpxSuggestionKind.START, GpxSuggestionKind.END), proposed.map { it.kind })
        assertEquals(points.first().timeMillis, proposed.first().arrivedAtMillis)
        assertEquals(points.last().timeMillis, proposed.last().departedAtMillis)
    }

    @Test
    fun timeBoundKeepsUnorderedDwellBeforeSpatialBreakAndDoesNotCrossUntimedGap() {
        val points = listOf(
            GpxPoint(50.0, 14.0, min(0)),
            GpxPoint(50.0, 14.0, min(25)), // Valid dwell; the run's last timestamp is earlier.
            GpxPoint(51.0, 14.0, min(5)),
            GpxPoint(51.0, 14.0), // The 35-minute difference across this unknown point must not count.
            GpxPoint(51.0, 14.0, min(40)),
        )
        val proposed = GpxCodec.suggestStops(points)
        assertEquals(listOf(GpxSuggestionKind.DWELL, GpxSuggestionKind.END), proposed.map { it.kind })
        assertEquals(25L, proposed.first().dwellMinutes)
        assertEquals(min(40), proposed.last().arrivedAtMillis)
    }

    @Test
    fun stayFarBeyondThreeKmIsNotACluster() {
        val slow = (0..6).map { GpxPoint(50.0 + it * 0.05, 14.0, min(it * 10L)) } // ~5.5 km per step
        assertEquals(listOf(GpxSuggestionKind.START, GpxSuggestionKind.END), GpxCodec.suggestStops(slow).map { it.kind })
    }

    @Test
    fun pointsWithoutTimeNeverFormDwellsAndSinglePointHasOnlyAStart() {
        val untimed = (0..5).map { GpxPoint(50.0, 14.0) }
        assertEquals(2, GpxCodec.suggestStops(untimed).size)
        val single = GpxCodec.suggestStops(listOf(GpxPoint(1.0, 2.0)))
        assertEquals(1, single.size)
        assertNull(single.single().dwellMinutes)
    }

    @Test
    fun stayAtTheVeryStartOrEndIsNotProposedTwice() {
        val home = (0..5).map { GpxPoint(50.0, 14.0, min(it * 6L)) }
        val away = (0..5).map { GpxPoint(51.5, 16.0, min(200L + it * 6)) }
        assertEquals(listOf(GpxSuggestionKind.DWELL, GpxSuggestionKind.DWELL), GpxCodec.suggestStops(home + away).map { it.kind })
    }

    @Test
    fun attributeNamesAreMatchedWholeAndOversizedFilesAreRejected() {
        assertEquals(GpxPoint(5.0, 6.0), GpxCodec.parse("""<gpx><trkpt data-lat="1" lat="5" lon="6"/></gpx>""").points.single())
        val big = "<gpx>" + "<trkpt lat=\"1\" lon=\"2\"/>".repeat(GpxCodec.MAX_POINTS + 1) + "</gpx>"
        assertFailsWith<IllegalArgumentException> { GpxCodec.parse(big) }
    }
}

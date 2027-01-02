package io.tripventory.shared.domain.timeline

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineReadingTest {
    private fun read(text: String, piece: Int = Int.MAX_VALUE): TimelineFile = TimelineDecoder().run {
        val bytes = text.encodeToByteArray(); var at = 0
        while (at < bytes.size) { val n = minOf(piece, bytes.size - at); feed(bytes.copyOfRange(at, at + n)); at += n }
        finish()
    }
    private fun problem(text: String) = assertFailsWith<TimelineReadException> { read(text) }.problem

    @Test fun anyPieceSizeGivesTheSameRecords() {
        val text = TimelineSynthetic().apply {
            visit(TimelineSynthetic.at(2026, 3, 1), 90, 41.89, 12.48, id = "zażółć \\\" } ] \\\\")
            trail(TimelineSynthetic.at(2026, 3, 1, 15), 30, 41.89 to 12.48, 41.90 to 12.50)
            position(TimelineSynthetic.at(2026, 3, 1, 16), 41.9, 12.5)
        }.text()
        val whole = read(text)
        assertEquals(listOf(1, 0, 17), listOf(whole.visits.size, whole.moves.size, whole.samples.size))
        for (n in listOf(1, 2, 3, 7, 64, 1000)) { val f = read(text, n); assertEquals(whole.visits, f.visits); assertEquals(whole.fingerprint, f.fingerprint) }
    }

    @Test fun bothOrdersOfTheSectionsAreRead() {
        val example = TimelineDemo.export()
        val a = read(example.text()); val b = read(example.text(rawFirst = true))
        assertEquals(a.visits, b.visits); assertEquals(a.moves, b.moves); assertEquals(a.samples.size, b.samples.size)
    }

    @Test fun iosAndTakeoutFormsAreReadWithTheSameRules() {
        val ios = read("""[{"startTime":"2024-02-29T23:30:00.000+01:00","endTime":"2024-03-01T01:30:00.000+01:00","visit":{"hierarchyLevel":"0","probability":"0.9","topCandidate":{"placeLocation":"geo:41.900000,12.500000","placeID":"x","semanticType":"Unknown"}}},
            {"startTime":"2024-03-01T02:00:00.000+01:00","endTime":"2024-03-01T04:00:00.000+01:00","timelinePath":[{"point":"geo:41.9,12.5","durationMinutesOffsetFromStartTime":"30"}]},
            {"startTime":"2024-03-01T05:00:00+01:00","endTime":"2024-03-01T07:00:00+01:00","activity":{"start":"geo:41.9,12.5","end":"geo:45.0,9.0","topCandidate":{"type":"flying","probability":"0.8"}}}]""")
        assertEquals("2024-02-29", ios.visits.single().start.date.toString())
        assertEquals(TimelineMode.FLIGHT, ios.moves.single().mode)
        assertEquals(ios.visits.single().start.epoch + 3 * 3600, ios.samples.epoch(0))
        val old = read("""{"timelineObjects":[{"placeVisit":{"location":{"latitudeE7":419000000,"longitudeE7":4170000000,"name":"Rome"},"duration":{"startTimestampMs":"1709251200000","endTimestamp":"2024-03-01T05:00:00Z"},"childVisits":[{"location":{"latitudeE7":419100000,"longitudeE7":125000000},"duration":{"startTimestamp":"2024-03-01T01:00:00Z","endTimestamp":"2024-03-01T02:00:00Z"}}]}},
            {"activitySegment":{"startLocation":{"latitudeE7":1,"longitudeE7":1},"endLocation":{"latitudeE7":419000000,"longitudeE7":125000000},"duration":{"startTimestamp":"2024-03-01T01:00:00Z","endTimestamp":"2024-03-01T02:00:00Z"},"activityType":"IN_TRAIN","confidence":"HIGH"}}]}""")
        assertEquals(2, old.visits.size); assertEquals(-12.4967296, old.visits.first().lon, 1e-6)
        assertEquals(TimelineMode.TRAIN, old.moves.single().mode)
        assertEquals(2, read("""{"locations":[{"latitudeE7":419000000,"longitudeE7":125000000,"timestamp":"2024-03-01T01:00:00Z"},{"latitudeE7":419000000,"longitudeE7":125000000,"timestampMs":"1709251200000"}]}""").samples.size)
    }

    @Test fun allTwelveClassesAndNothingElseHaveAnIcon() {
        val classes = listOf("IN_PASSENGER_VEHICLE", "WALKING", "FLYING", "CYCLING", "IN_BUS", "SKIING", "IN_FERRY", "IN_SUBWAY", "IN_TRAIN", "MOTORCYCLING", "IN_TRAM", "RUNNING")
        assertEquals(TimelineMode.entries.toSet(), classes.map { TimelineMode.of(it) }.toSet())
        for (other in listOf("UNKNOWN_ACTIVITY_TYPE", "IN_GONDOLA_LIFT", null, "")) assertNull(TimelineMode.of(other))
    }

    @Test fun oneBadRecordDoesNotTakeTheFileWithIt() {
        val good = """{"startTime":"2026-03-01T10:00:00+01:00","endTime":"2026-03-01T12:00:00+01:00","visit":{"topCandidate":{"placeLocation":{"latLng":"41.9°, 12.5°"}}}}"""
        val bad = mapOf(
            TimelineReject.NO_TIME to good.replace("startTime", "x"), TimelineReject.BAD_TIME to good.replace("2026-03-01T10", "1970-03-01T10"),
            TimelineReject.NO_PLACE to good.replace("topCandidate", "x"), TimelineReject.BAD_PLACE to good.replace("41.9°", "141.9°"),
            TimelineReject.BACKWARDS to good.replace("2026-03-01T12", "2026-02-01T12"), TimelineReject.UNKNOWN to good.replace("visit", "x"), TimelineReject.UNREADABLE to good.replace("\"topCandidate\":", "\"topCandidate\" "),
        )
        val file = read("""{"semanticSegments":[${(bad.values + good).joinToString(",")}]}""")
        assertEquals(1, file.visits.size); assertEquals(bad.keys.associateWith { 1 }, file.rejected); assertEquals(8, file.records)
    }

    @Test fun whatIsNotATimelineHasItsOwnAnswer() {
        assertEquals(TimelineProblem.NOT_TIMELINE, problem("""{"a":[1,2]}"""))
        assertEquals(TimelineProblem.NOT_TIMELINE, problem("""[{"a":1}]"""))
        assertEquals(TimelineProblem.DAMAGED, problem("""{"semanticSegments":[{"startTime":"2026"""))
        assertTrue(problem("") in setOf(TimelineProblem.NOT_TIMELINE, TimelineProblem.DAMAGED))
    }

    @Test fun depthAndOversizedValuesAreRefusedWithoutReadingThemIntoMemory() {
        assertFailsWith<TimelineReadException> { read("{\"x\":" + "[".repeat(100_000)) }
        val big = "{\"note\":\"" + "x".repeat(40_000_000) + "\"}"
        val file = read("""{"semanticSegments":[$big,{"startTime":"2026-03-01T10:00:00+01:00","endTime":"2026-03-01T12:00:00+01:00","visit":{"topCandidate":{"placeLocation":{"latLng":"41.9°, 12.5°"}}}}]}""", 1 shl 16)
        assertEquals(1, file.visits.size); assertEquals(1, file.rejected[TimelineReject.OVERSIZED])
    }

    @Test fun unboundedPathOffsetCannotOverflowPackedTimeOrRecentPrivacyWindow() {
        val file = read("""[{"startTime":"2026-03-01T10:00:00+01:00","endTime":"2026-03-01T11:00:00+01:00","timelinePath":[{"point":"geo:41.9,12.5","durationMinutesOffsetFromStartTime":"1e300"},{"point":"geo:41.9,12.5","durationMinutesOffsetFromStartTime":"-1"},{"point":"geo:41.9,12.5","durationMinutesOffsetFromStartTime":"30"}]}]""")
        assertEquals(1,file.samples.size)
        assertEquals(2,file.rejected[TimelineReject.BAD_TIME])
    }

    @Test fun tooManySourcesCannotAliasPackedIndices() {
        val samples = List(TimelineInputLimits.MAX_FILES + 1) { n -> TimelineSamples(1).apply { add(TimelineMoment(1_750_000_000L),n.toDouble(),0.0,1.0) } }
        assertEquals(8,samples.first().merged(samples.drop(1).take(7)).size)
        assertEquals(TimelineProblem.TOO_LARGE,assertFailsWith<TimelineReadException> { samples.first().merged(samples.drop(1)) }.problem)
    }

    @Test fun semanticRecordAndSameSecondFloodFailClosed() {
        val bytes = TimelineSynthetic().apply {
            repeat(3) { visit(TimelineSynthetic.at(2026,3,it+1),90,41.89,12.48) }
        }.text().encodeToByteArray()
        assertEquals(TimelineProblem.TOO_LARGE,assertFailsWith<TimelineReadException> { TimelineDecoder(2).apply { feed(bytes); finish() } }.problem)
        val flood = TimelineSamples(1).apply {
            repeat(TimelineInputLimits.MAX_SAMPLES_PER_SECOND+1) { add(TimelineMoment(1_750_000_000L),41.0,12.0,1.0) }
        }
        assertEquals(TimelineProblem.TOO_LARGE,assertFailsWith<TimelineReadException> { flood.merged(emptyList()) }.problem)
    }

    @Test fun theLocalDayComesFromTheRecordAndNotFromTheReader() {
        assertEquals("2026-01-02", TimelineMoment.parse("2025-12-31T23:30:00-11:00", null)!!.let { TimelineMoment(it.epoch, 14 * 3600) }.date.toString())
        assertEquals("2025-12-31", TimelineMoment.parse("2025-12-31T23:30:00-11:00", null)!!.date.toString())
        // An hour that a clock change repeats stays two moments.
        assertEquals(3600, TimelineMoment.parse("2026-10-25T02:30:00+01:00", null)!!.epoch - TimelineMoment.parse("2026-10-25T02:30:00+02:00", null)!!.epoch)
    }
}
